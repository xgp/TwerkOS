package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosEventEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookDeliveryEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookEndpointEntity;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.ByteArrayEntity;
import org.apache.http.util.EntityUtils;
import org.keycloak.connections.httpclient.HttpClientProvider;
import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * Webhook endpoints and their delivery (NS-13).
 *
 * <p>Delivery is an outbox: {@link Events#emit} writes one WOS_WEBHOOK_DELIVERY row per subscribed
 * endpoint in the transaction of the write. {@link #deliverDue} (run on a timer) posts due rows,
 * signed as WorkOS signs ({@code WorkOS-Signature: t=<ms>, v1=<hex HMAC-SHA256 of "t.body">}), and
 * records the outcome. A failed attempt is rescheduled with back-off; because the schedule is in the
 * row, retries survive a restart.
 */
@JBossLog
public final class Webhooks {

  private static final long[] DEFAULT_RETRY = {5, 30, 120, 600, 3600, 14400, 43200};
  public static final int MAX_ATTEMPTS = 12;

  /** How much of a receiver's answer is kept for the delivery detail. */
  static final int RESPONSE_BYTES = 4096;

  /** A receiver gets 5 s to accept the connection and 10 s to answer; redirects are not followed. */
  private static final RequestConfig REQUEST =
      RequestConfig.custom()
          .setConnectTimeout(5_000)
          .setConnectionRequestTimeout(5_000)
          .setSocketTimeout(10_000)
          .setRedirectsEnabled(false)
          .build();

  private final Ctx ctx;

  public Webhooks(Ctx ctx) {
    this.ctx = ctx;
  }

  // ------------------------------------------------------------------ endpoints

  public WosWebhookEndpointEntity require(String id) {
    WosWebhookEndpointEntity e =
        id == null ? null : ctx.em.find(WosWebhookEndpointEntity.class, id);
    if (e == null || !ctx.realm.getId().equals(e.getRealmId()))
      throw WorkOSException.notFound("Webhook Endpoint", id);
    return e;
  }

  public Map<String, Object> json(WosWebhookEndpointEntity e) {
    Object events;
    try {
      events = Json.MAPPER.readValue(e.getEvents(), List.class);
    } catch (Exception x) {
      events = List.of();
    }
    return Json.obj()
        .with("object", "webhook_endpoint")
        .with("id", e.getId())
        .with("endpoint_url", e.getUrl())
        .with("secret", Crypto.decrypt(ctx.session, ctx.realm, e.getSecretEnc()))
        .with("status", e.getStatus())
        .with("events", events)
        .with("created_at", Json.iso(e.getCreatedAt()))
        .with("updated_at", Json.iso(e.getUpdatedAt()));
  }

  private void requireUrl(String url) {
    boolean http =
        "true".equalsIgnoreCase(ctx.realm.getAttribute(WorkOS.CONFIG_WEBHOOKS_ALLOW_HTTP));
    boolean ok = false;
    try {
      URI u = url == null ? null : URI.create(url);
      ok =
          u != null
              && u.getHost() != null
              && ("https".equals(u.getScheme()) || (http && "http".equals(u.getScheme())));
    } catch (Exception ignored) {
    }
    if (!ok)
      throw new WorkOSException(
          422,
          Json.obj()
              .with("message", "The `endpoint_url` must be an HTTPS URL")
              .with("code", "invalid_url"));
  }

  @SuppressWarnings("unchecked")
  private static List<String> requireEvents(Object o) {
    if (!(o instanceof List<?> l) || l.isEmpty())
      throw WorkOSException.invalidParameters(
          "events_array_required", "Events must be a non-empty array.");
    List<String> names = ((List<Object>) l).stream().map(String::valueOf).distinct().toList();
    for (String n : names)
      if (!Events.known(n))
        throw WorkOSException.invalidParameters(
            "unknown_event_type", "`" + n + "` is not a supported event type");
    return names;
  }

  private void requireUrlFree(String url, String selfId) {
    boolean taken =
        ctx.em
            .createQuery(
                "select w from WosWebhookEndpointEntity w where w.realmId = :r and w.url = :u",
                WosWebhookEndpointEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("u", url)
            .getResultStream()
            .anyMatch(w -> !w.getId().equals(selfId));
    if (taken)
      throw new WorkOSException(
          409,
          Json.obj()
              .with(
                  "message",
                  "A Webhook Endpoint with the endpoint url '" + url + "' already exists.")
              .with("code", "duplicate_endpoint"));
  }

  public Map<String, Object> create(Map<String, Object> b) {
    String url = Params.str(b, "endpoint_url");
    requireUrl(url);
    List<String> events = requireEvents(b.get("events"));
    requireUrlFree(url, null);
    WosWebhookEndpointEntity e = new WosWebhookEndpointEntity();
    e.setId(Ids.id("we"));
    e.setRealmId(ctx.realm.getId());
    e.setUrl(url);
    e.setSecretEnc(Crypto.encrypt(ctx.session, ctx.realm, Ids.base62(25)));
    e.setEvents(Json.write(events));
    e.setStatus("enabled");
    e.setCreatedAt(ctx.now());
    e.setUpdatedAt(ctx.now());
    ctx.em.persist(e);
    ctx.em.flush();
    return json(e);
  }

  public Map<String, Object> update(String id, Map<String, Object> b) {
    WosWebhookEndpointEntity e = require(id);
    if (b.get("endpoint_url") != null) {
      String url = Params.str(b, "endpoint_url");
      requireUrl(url);
      requireUrlFree(url, e.getId());
      e.setUrl(url);
    }
    if (b.containsKey("events")) e.setEvents(Json.write(requireEvents(b.get("events"))));
    if (b.get("status") != null) {
      String s = Params.str(b, "status");
      if (!"enabled".equals(s) && !"disabled".equals(s))
        throw WorkOSException.validation(
            "status", "status must be one of the following values: enabled, disabled");
      e.setStatus(s);
    }
    e.setUpdatedAt(ctx.now());
    return json(e);
  }

  /** Deletes an endpoint and its queued deliveries; a WorkOS not-found error when it does not exist. */
  public void delete(String id) {
    delete(require(id));
  }

  private void delete(WosWebhookEndpointEntity e) {
    ctx.em
        .createQuery("delete from WosWebhookDeliveryEntity d where d.endpointId = :e")
        .setParameter("e", e.getId())
        .executeUpdate();
    ctx.em.remove(e);
  }

  public Keyset.Source<WosWebhookEndpointEntity> source() {
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String id) {
        WosWebhookEndpointEntity e = ctx.em.find(WosWebhookEndpointEntity.class, id);
        return e == null || !ctx.realm.getId().equals(e.getRealmId())
            ? null
            : new Keyset.Key(e.getCreatedAt(), e.getId());
      }

      @Override
      public List<Keyset.Row<WosWebhookEndpointEntity>> fetch(
          Keyset.Key bound, boolean asc, int n) {
        Map<String, Object> p = new HashMap<>();
        p.put("r", ctx.realm.getId());
        List<Keyset.Row<WosWebhookEndpointEntity>> out = new ArrayList<>();
        for (Object[] r :
            Keyset.query(
                ctx.em,
                "select w from WosWebhookEndpointEntity w",
                "w.realmId = :r",
                "w.createdAt",
                "w.id",
                p,
                bound == null ? null : bound.t(),
                bound == null ? null : bound.id(),
                asc,
                n)) {
          WosWebhookEndpointEntity e = (WosWebhookEndpointEntity) r[0];
          out.add(new Keyset.Row<>(e, new Keyset.Key(e.getCreatedAt(), e.getId())));
        }
        return out;
      }
    };
  }

  // ------------------------------------------------------------------ admin UI (spec 9.2)

  /**
   * The endpoint as the admin UI shows it: the signing secret masked to its last four characters
   * (revealed only by {@link #secret}, which is audited).
   */
  Map<String, Object> dashboardJson(WosWebhookEndpointEntity e) {
    Map<String, Object> j = json(e);
    Object secret = j.remove("secret");
    String s = secret == null ? "" : String.valueOf(secret);
    j.put("secret_last4", s.length() <= 4 ? s : s.substring(s.length() - 4));
    return j;
  }

  /** The endpoint's signing secret. The caller records the reveal (admin event). */
  public String secret(String id) {
    return Crypto.decrypt(ctx.session, ctx.realm, require(id).getSecretEnc());
  }

  /** The admin UI's delivery states, from the outbox's. */
  static String state(WosWebhookDeliveryEntity d) {
    String s = d.getStatus();
    if ("delivered".equals(s)) return "delivered";
    if ("failed".equals(s)) return "failed";
    if ("cancelled".equals(s)) return "canceled";
    return d.getAttempts() == null || d.getAttempts() == 0 ? "scheduled" : "in_progress";
  }

  private static final Map<String, List<String>> STATES =
      Map.of(
          "delivered", List.of("delivered"),
          "failed", List.of("failed"),
          "canceled", List.of("cancelled"),
          "scheduled", List.of("pending"),
          "in_progress", List.of("pending"));

  WosWebhookDeliveryEntity requireDelivery(String endpointId, String id) {
    WosWebhookDeliveryEntity d =
        id == null ? null : ctx.em.find(WosWebhookDeliveryEntity.class, id);
    if (d == null
        || !ctx.realm.getId().equals(d.getRealmId())
        || !d.getEndpointId().equals(endpointId))
      throw WorkOSException.notFound("Webhook Delivery", id);
    return d;
  }

  /** The event JSON a delivery sends (null when its event is gone). */
  @SuppressWarnings("unchecked")
  Map<String, Object> requestBody(WosWebhookDeliveryEntity d) {
    if (Boolean.TRUE.equals(d.getTest()) && d.getPayload() != null)
      return Json.read(d.getPayload());
    WosEventEntity ev =
        d.getEventId() == null ? null : ctx.em.find(WosEventEntity.class, d.getEventId());
    return ev == null || !ctx.realm.getId().equals(ev.getRealmId()) ? null : Events.eventJson(ev);
  }

  Map<String, Object> deliveryJson(WosWebhookDeliveryEntity d) {
    Map<String, Object> body = requestBody(d);
    String name = d.getEventName();
    if (name == null && body != null) name = String.valueOf(body.get("event"));
    return Json.obj()
        .with("object", "webhook_delivery")
        .with("id", d.getId())
        .with("endpoint_id", d.getEndpointId())
        .with("event_id", body == null ? d.getEventId() : body.get("id"))
        .with("event", name)
        .with("test", Boolean.TRUE.equals(d.getTest()))
        .with("state", state(d))
        .with("attempt", d.getAttempts() == null ? 0 : d.getAttempts())
        .with("response_status", d.getLastStatus())
        .with("response_body", d.getResponseBody())
        .with("error", d.getLastError())
        .with("request_body", body)
        .with(
            "next_attempt_at",
            "pending".equals(d.getStatus()) ? Json.iso(d.getNextAttemptAt()) : null)
        .with("delivered_at", d.getDeliveredAt() == null ? null : Json.iso(d.getDeliveredAt()))
        .with("created_at", Json.iso(d.getCreatedAt()));
  }

  /**
   * The deliveries of an endpoint, newest first by default, filtered by state (admin UI names), event
   * name, live or test, and {@code q} (a delivery or event ID).
   */
  public Keyset.Source<Map<String, Object>> deliveries(
      String endpointId, List<String> states, List<String> events, Boolean test, String q) {
    require(endpointId);
    StringBuilder where = new StringBuilder("d.realmId = :r and d.endpointId = :e");
    Map<String, Object> p = new HashMap<>();
    p.put("r", ctx.realm.getId());
    p.put("e", endpointId);
    if (states != null && !states.isEmpty()) {
      List<String> raw = new ArrayList<>();
      for (String st : states) {
        if (!STATES.containsKey(st))
          throw WorkOSException.validation(
              "state", "state must be one of: scheduled, in_progress, delivered, failed, canceled");
        raw.addAll(STATES.get(st));
      }
      where.append(" and d.status in :st");
      p.put("st", raw);
      boolean scheduled = states.contains("scheduled"), progress = states.contains("in_progress");
      if (scheduled != progress) {
        where.append(
            scheduled
                ? " and (d.status <> 'pending' or coalesce(d.attempts, 0) = 0)"
                : " and (d.status <> 'pending' or coalesce(d.attempts, 0) > 0)");
      }
    }
    if (events != null && !events.isEmpty()) {
      where.append(" and d.eventName in :names");
      p.put("names", events);
    }
    if (test != null) {
      where.append(test ? " and d.test = true" : " and (d.test is null or d.test = false)");
    }
    if (q != null && !q.isBlank()) {
      where.append(" and (d.id = :q or d.eventId = :q)");
      p.put("q", q.trim());
    }
    String w = where.toString();
    Keyset.Source<WosWebhookDeliveryEntity> src =
        new Keyset.Source<>() {
          @Override
          public Keyset.Key cursor(String id) {
            WosWebhookDeliveryEntity d = ctx.em.find(WosWebhookDeliveryEntity.class, id);
            return d == null || !ctx.realm.getId().equals(d.getRealmId())
                ? null
                : new Keyset.Key(d.getCreatedAt(), d.getId());
          }

          @Override
          public List<Keyset.Row<WosWebhookDeliveryEntity>> fetch(
              Keyset.Key bound, boolean asc, int n) {
            List<Keyset.Row<WosWebhookDeliveryEntity>> out = new ArrayList<>();
            for (Object[] r :
                Keyset.query(
                    ctx.em,
                    "select d from WosWebhookDeliveryEntity d",
                    w,
                    "d.createdAt",
                    "d.id",
                    p,
                    bound == null ? null : bound.t(),
                    bound == null ? null : bound.id(),
                    asc,
                    n)) {
              WosWebhookDeliveryEntity d = (WosWebhookDeliveryEntity) r[0];
              out.add(new Keyset.Row<>(d, new Keyset.Key(d.getCreatedAt(), d.getId())));
            }
            return out;
          }
        };
    return Keyset.map(src, this::deliveryJson);
  }

  /** One delivery of the endpoint as the admin UI's JSON. */
  public Map<String, Object> delivery(String endpointId, String id) {
    require(endpointId);
    return deliveryJson(requireDelivery(endpointId, id));
  }

  /** The endpoints as the admin UI's JSON (secrets masked). */
  public Keyset.Source<Map<String, Object>> dashboardSource() {
    return Keyset.map(source(), this::dashboardJson);
  }

  /** One endpoint as the admin UI's JSON. */
  public Map<String, Object> dashboardGet(String id) {
    return dashboardJson(require(id));
  }

  private WosWebhookDeliveryEntity queue(
      WosWebhookEndpointEntity ep, String eventId, String name, String payload, boolean test) {
    if (!"enabled".equals(ep.getStatus()))
      throw new WorkOSException(
          409,
          Json.obj()
              .with("code", "endpoint_disabled")
              .with("message", "The endpoint is disabled. Enable it to send events to it."));
    WosWebhookDeliveryEntity d = new WosWebhookDeliveryEntity();
    d.setId(Ids.id("whd"));
    d.setRealmId(ctx.realm.getId());
    d.setEndpointId(ep.getId());
    d.setEventId(eventId);
    d.setEventName(name);
    d.setPayload(payload);
    d.setTest(test);
    d.setStatus("pending");
    d.setAttempts(0);
    d.setNextAttemptAt(ctx.now());
    d.setCreatedAt(ctx.now());
    ctx.em.persist(d);
    ctx.em.flush();
    return d;
  }

  /** Resend: a new delivery of the same event (or test payload) to the same endpoint. */
  public Map<String, Object> resend(String endpointId, String deliveryId) {
    WosWebhookEndpointEntity ep = require(endpointId);
    WosWebhookDeliveryEntity d = requireDelivery(endpointId, deliveryId);
    Map<String, Object> body = requestBody(d);
    if (body == null)
      throw new WorkOSException(
          409,
          Json.obj()
              .with("code", "event_gone")
              .with("message", "The event of this delivery is no longer kept."));
    return deliveryJson(
        queue(
            ep,
            d.getEventId(),
            String.valueOf(body.get("event")),
            Boolean.TRUE.equals(d.getTest()) ? d.getPayload() : null,
            Boolean.TRUE.equals(d.getTest())));
  }

  /** The event types the server produces, grouped by object, for the endpoint dialog. */
  public static Map<String, List<String>> eventTypes() {
    Map<String, List<String>> groups = new java.util.TreeMap<>();
    for (String t : new java.util.TreeSet<>(Events.TYPES)) {
      if (Events.EVENTS_API_ONLY.contains(t)) continue;
      groups.computeIfAbsent(t.substring(0, t.indexOf('.')), k -> new ArrayList<>()).add(t);
    }
    return groups;
  }

  private static final java.util.regex.Pattern SAMPLE_ID =
      java.util.regex.Pattern.compile("^([a-z_]+)_01HXEXAMPLE0+$");

  /**
   * A test event of this type: the synthetic sample payload ({@code
   * workos/webhook-samples.json}) with fresh IDs and times, as a full event object.
   */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> sample(String name, long now) {
    Map<String, Object> all = samples();
    if (name == null || !(all.get(name) instanceof Map<?, ?> entry))
      throw WorkOSException.validation("event", "Pick an event type this server produces");
    Map<String, String> ids = new HashMap<>();
    Object data = freshen(((Map<String, Object>) entry).get("data"), ids, Json.iso(now));
    return Json.obj()
        .with("object", "event")
        .with("id", Ids.id("event"))
        .with("event", name)
        .with("data", data)
        .with("created_at", Json.iso(now))
        .with("context", Map.of());
  }

  @SuppressWarnings("unchecked")
  private static Object freshen(Object o, Map<String, String> ids, String now) {
    if (o instanceof Map<?, ?> m) {
      Map<String, Object> out = new java.util.LinkedHashMap<>();
      ((Map<String, Object>) m).forEach((k, v) -> out.put(k, freshen(v, ids, now)));
      return out;
    }
    if (o instanceof List<?> l) return l.stream().map(x -> freshen(x, ids, now)).toList();
    if (o instanceof String s) {
      var m = SAMPLE_ID.matcher(s);
      if (m.matches()) return ids.computeIfAbsent(s, k -> Ids.id(m.group(1)));
      if (s.equals("2026-01-01T00:00:00.000Z")) return now;
    }
    return o;
  }

  private static volatile Map<String, Object> samples;

  private static Map<String, Object> samples() {
    if (samples == null)
      try (var in = Webhooks.class.getResourceAsStream("/workos/webhook-samples.json")) {
        samples = Json.read(new String(in.readAllBytes(), StandardCharsets.UTF_8));
      } catch (Exception e) {
        throw new IllegalStateException("workos/webhook-samples.json is missing", e);
      }
    return samples;
  }

  /** Sends a test event of this type to the endpoint, marked test (spec 9.2). */
  public Map<String, Object> sendTest(String endpointId, String name) {
    WosWebhookEndpointEntity ep = require(endpointId);
    Map<String, Object> ev = sample(name, ctx.now());
    return deliveryJson(queue(ep, null, name, Json.write(ev), true));
  }

  // ------------------------------------------------------------------ outbox worker

  /** Posts the deliveries that are due. One transaction; rows are locked so two nodes never post the same one. Returns how many were tried. */
  public static int deliverDue(KeycloakSession session) {
    EntityManager em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
    long now = System.currentTimeMillis();
    List<WosWebhookDeliveryEntity> due =
        em.createQuery(
                "select d from WosWebhookDeliveryEntity d where d.status = 'pending' and d.nextAttemptAt <= :now order by d.nextAttemptAt asc, d.id asc",
                WosWebhookDeliveryEntity.class)
            .setParameter("now", now)
            .setMaxResults(25)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setHint("jakarta.persistence.lock.timeout", -2)
            .getResultList(); // -2: skip locked
    for (WosWebhookDeliveryEntity d : due) {
      WosWebhookEndpointEntity ep = em.find(WosWebhookEndpointEntity.class, d.getEndpointId());
      // a test delivery has no event of the log
      WosEventEntity ev =
          d.getEventId() == null ? null : em.find(WosEventEntity.class, d.getEventId());
      RealmModel realm = session.realms().getRealm(d.getRealmId());
      boolean test = Boolean.TRUE.equals(d.getTest()) && d.getPayload() != null;
      if (ep == null
          || (ev == null && !test)
          || realm == null
          || !d.getRealmId().equals(ep.getRealmId())
          || (ev != null && !d.getRealmId().equals(ev.getRealmId()))) {
        d.setStatus("cancelled");
        continue;
      }
      if (!"enabled".equals(ep.getStatus())) {
        d.setStatus("cancelled");
        d.setLastError("endpoint disabled");
        continue;
      } // a disabled endpoint receives nothing
      String secret = Crypto.decrypt(session, realm, ep.getSecretEnc());
      String body = test ? d.getPayload() : Json.write(Events.eventJson(ev));
      long t = System.currentTimeMillis();
      d.setAttempts((d.getAttempts() == null ? 0 : d.getAttempts()) + 1);
      try {
        HttpPost post = new HttpPost(ep.getUrl());
        post.setConfig(REQUEST);
        post.setHeader("User-Agent", "TwerkOS-Webhooks/1.0");
        post.setHeader(
            "WorkOS-Signature",
            "t="
                + t
                + ", v1="
                + Crypto.hmacSha256Hex(secret == null ? "" : secret, t + "." + body));
        // exactly "application/json", as WorkOS sends it: no charset parameter
        ByteArrayEntity entity = new ByteArrayEntity(body.getBytes(StandardCharsets.UTF_8));
        entity.setContentType("application/json");
        post.setEntity(entity);
        // Keycloak's pooled client: truststore, proxy and connection limits come from the server
        int status;
        try (CloseableHttpResponse res =
            session.getProvider(HttpClientProvider.class).getHttpClient().execute(post)) {
          status = res.getStatusLine().getStatusCode();
          d.setResponseBody(head(res.getEntity()));
        }
        d.setLastStatus(status);
        d.setLastError(null);
        if (status >= 200 && status < 300) {
          d.setStatus("delivered");
          d.setDeliveredAt(System.currentTimeMillis());
          continue;
        }
      } catch (Exception e) {
        d.setLastStatus(null);
        d.setResponseBody(null);
        String m = e.getClass().getSimpleName() + ": " + e.getMessage();
        d.setLastError(m.substring(0, Math.min(500, m.length())));
      }
      if (d.getAttempts() >= MAX_ATTEMPTS) {
        d.setStatus("failed");
        continue;
      }
      d.setNextAttemptAt(System.currentTimeMillis() + retryDelay(realm, d.getAttempts()) * 1000);
      log.debugf(
          "Webhook delivery %s to %s failed (attempt %d, status %s, %s); next at +%ds",
          d.getId(),
          ep.getUrl(),
          d.getAttempts(),
          d.getLastStatus(),
          d.getLastError(),
          retryDelay(realm, d.getAttempts()));
    }
    return due.size();
  }

  /** The first 4 KB of a response body, as text; the rest is discarded unread. */
  private static String head(org.apache.http.HttpEntity entity) {
    if (entity == null) return null;
    try (java.io.InputStream in = entity.getContent()) {
      byte[] b = in.readNBytes(RESPONSE_BYTES);
      String text = new String(b, StandardCharsets.UTF_8);
      // a multi-byte character cut at the limit decodes as U+FFFD; the column holds 4096 characters
      return text.length() > RESPONSE_BYTES ? text.substring(0, RESPONSE_BYTES) : text;
    } catch (Exception e) {
      return null;
    } finally {
      EntityUtils.consumeQuietly(entity);
    }
  }

  static long retryDelay(RealmModel realm, int attempts) {
    long[] steps = DEFAULT_RETRY;
    String conf = realm.getAttribute(WorkOS.CONFIG_WEBHOOKS_RETRY_SECONDS);
    if (conf != null && !conf.isBlank())
      try {
        steps = Arrays.stream(conf.split(",")).mapToLong(x -> Long.parseLong(x.trim())).toArray();
      } catch (Exception ignored) {
      }
    return steps[Math.min(Math.max(attempts, 1), steps.length) - 1];
  }

  // ------------------------------------------------------------------ migration import

  /**
   * Creates or updates a webhook endpoint from a WorkOS endpoint, keeping its ID and its signing
   * secret (WorkOS lists it, D-70), disabled until cutover (plan O-2). Event types TwerkOS does not
   * emit are dropped.
   *
   * @return the event types dropped
   */
  public List<String> importEndpoint(Map<String, Object> w, boolean enabled) {
    String id = Params.str(w, "id");
    String url = Params.str(w, "endpoint_url");
    if (id == null || url == null)
      throw new IllegalArgumentException("an endpoint needs an id and a URL");
    List<String> keep = new ArrayList<>(), dropped = new ArrayList<>();
    if (w.get("events") instanceof List<?> l)
      for (Object x : l) (Events.known(String.valueOf(x)) ? keep : dropped).add(String.valueOf(x));
    if (keep.isEmpty())
      throw new IllegalArgumentException(
          "none of its event types is one TwerkOS emits: " + dropped);
    WosWebhookEndpointEntity e = ctx.em.find(WosWebhookEndpointEntity.class, id);
    if (e != null && !ctx.realm.getId().equals(e.getRealmId()))
      throw new io.phasetwo.keycloak.workos.core.migration.ImportConflict(
          "endpoint ID used elsewhere");
    WosWebhookEndpointEntity sameUrl =
        ctx.em
            .createQuery(
                "select w from WosWebhookEndpointEntity w where w.realmId = :r and w.url = :u",
                WosWebhookEndpointEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("u", url)
            .getResultStream()
            .findFirst()
            .orElse(null);
    if (sameUrl != null && !sameUrl.getId().equals(id))
      throw new io.phasetwo.keycloak.workos.core.migration.ImportConflict(
          "an endpoint for " + url + " already exists");
    String secret = Params.str(w, "secret");
    if (e == null) {
      e = new WosWebhookEndpointEntity();
      e.setId(id);
      e.setRealmId(ctx.realm.getId());
      e.setCreatedAt(
          Users.epoch(Params.str(w, "created_at")) == null
              ? ctx.now()
              : Users.epoch(Params.str(w, "created_at")));
      e.setSecretEnc(
          Crypto.encrypt(ctx.session, ctx.realm, secret != null ? secret : Ids.base62(25)));
      e.setStatus(enabled ? "enabled" : "disabled");
      ctx.em.persist(e);
    } else if (secret != null) e.setSecretEnc(Crypto.encrypt(ctx.session, ctx.realm, secret));
    e.setUrl(url);
    e.setEvents(Json.write(keep));
    e.setUpdatedAt(ctx.now());
    ctx.em.flush();
    return dropped;
  }

  /** Enables every endpoint of the environment that is disabled (migration cutover). Returns how many. */
  public int enableAll() {
    int n = 0;
    for (WosWebhookEndpointEntity e :
        ctx.em
            .createQuery(
                "select w from WosWebhookEndpointEntity w where w.realmId = :r and w.status = 'disabled'",
                WosWebhookEndpointEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList()) {
      e.setStatus("enabled");
      e.setUpdatedAt(ctx.now());
      n++;
    }
    return n;
  }
}
