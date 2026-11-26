package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosEventEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookDeliveryEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookEndpointEntity;
import io.phasetwo.keycloak.workos.resource.Api;
import io.phasetwo.keycloak.workos.resource.Keyset;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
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
  public static final String ALLOW_HTTP_ATTR = "workos.webhooks.allow_http";

  /** Seconds to wait before retry 1, 2, 3...; the last value repeats. Overridable per environment (comma-separated). */
  public static final String RETRY_ATTR = "workos.webhooks.retry_seconds";

  private static final long[] DEFAULT_RETRY = {5, 30, 120, 600, 3600, 14400, 43200};
  public static final int MAX_ATTEMPTS = 12;
  private static final HttpClient HTTP =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(5))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  private final Ctx ctx;

  public Webhooks(Ctx ctx) {
    this.ctx = ctx;
  }

  // ------------------------------------------------------------------ endpoints

  public WosWebhookEndpointEntity require(String id) {
    WosWebhookEndpointEntity e =
        id == null ? null : ctx.em.find(WosWebhookEndpointEntity.class, id);
    if (e == null || !ctx.realm.getId().equals(e.realmId))
      throw WorkOSException.notFound("Webhook Endpoint", id);
    return e;
  }

  public Map<String, Object> json(WosWebhookEndpointEntity e) {
    Object events;
    try {
      events = Json.MAPPER.readValue(e.events, List.class);
    } catch (Exception x) {
      events = List.of();
    }
    return Json.obj()
        .with("object", "webhook_endpoint")
        .with("id", e.id)
        .with("endpoint_url", e.url)
        .with("secret", Crypto.decrypt(ctx.session, ctx.realm, e.secretEnc))
        .with("status", e.status)
        .with("events", events)
        .with("created_at", Json.iso(e.createdAt))
        .with("updated_at", Json.iso(e.updatedAt));
  }

  private void requireUrl(String url) {
    boolean http = "true".equalsIgnoreCase(ctx.realm.getAttribute(ALLOW_HTTP_ATTR));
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
      throw Api.invalidParameters("events_array_required", "Events must be a non-empty array.");
    List<String> names = ((List<Object>) l).stream().map(String::valueOf).distinct().toList();
    for (String n : names)
      if (!Events.known(n))
        throw Api.invalidParameters(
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
            .anyMatch(w -> !w.id.equals(selfId));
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
    String url = Api.str(b, "endpoint_url");
    requireUrl(url);
    List<String> events = requireEvents(b.get("events"));
    requireUrlFree(url, null);
    WosWebhookEndpointEntity e = new WosWebhookEndpointEntity();
    e.id = Ids.id("we");
    e.realmId = ctx.realm.getId();
    e.url = url;
    e.secretEnc = Crypto.encrypt(ctx.session, ctx.realm, Ids.base62(25));
    e.events = Json.write(events);
    e.status = "enabled";
    e.createdAt = ctx.now();
    e.updatedAt = ctx.now();
    ctx.em.persist(e);
    return json(e);
  }

  public Map<String, Object> update(String id, Map<String, Object> b) {
    WosWebhookEndpointEntity e = require(id);
    if (b.get("endpoint_url") != null) {
      String url = Api.str(b, "endpoint_url");
      requireUrl(url);
      requireUrlFree(url, e.id);
      e.url = url;
    }
    if (b.containsKey("events")) e.events = Json.write(requireEvents(b.get("events")));
    if (b.get("status") != null) {
      String s = Api.str(b, "status");
      if (!"enabled".equals(s) && !"disabled".equals(s))
        throw Api.validation(
            "status", "status must be one of the following values: enabled, disabled");
      e.status = s;
    }
    e.updatedAt = ctx.now();
    return json(e);
  }

  public void delete(WosWebhookEndpointEntity e) {
    ctx.em
        .createQuery("delete from WosWebhookDeliveryEntity d where d.endpointId = :e")
        .setParameter("e", e.id)
        .executeUpdate();
    ctx.em.remove(e);
  }

  public Keyset.Source<WosWebhookEndpointEntity> source() {
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String id) {
        WosWebhookEndpointEntity e = ctx.em.find(WosWebhookEndpointEntity.class, id);
        return e == null || !ctx.realm.getId().equals(e.realmId)
            ? null
            : new Keyset.Key(e.createdAt, e.id);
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
          out.add(new Keyset.Row<>(e, new Keyset.Key(e.createdAt, e.id)));
        }
        return out;
      }
    };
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
      WosWebhookEndpointEntity ep = em.find(WosWebhookEndpointEntity.class, d.endpointId);
      WosEventEntity ev = em.find(WosEventEntity.class, d.eventId);
      RealmModel realm = session.realms().getRealm(d.realmId);
      if (ep == null
          || ev == null
          || realm == null
          || !d.realmId.equals(ep.realmId)
          || !d.realmId.equals(ev.realmId)) {
        d.status = "cancelled";
        continue;
      }
      if (!"enabled".equals(ep.status)) {
        d.status = "cancelled";
        d.lastError = "endpoint disabled";
        continue;
      } // a disabled endpoint receives nothing
      String secret = Crypto.decrypt(session, realm, ep.secretEnc);
      String body = Json.write(Events.eventJson(ev));
      long t = System.currentTimeMillis();
      d.attempts = (d.attempts == null ? 0 : d.attempts) + 1;
      try {
        HttpRequest req =
            HttpRequest.newBuilder(URI.create(ep.url))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("User-Agent", "TwerkOS-Webhooks/1.0")
                .header(
                    "WorkOS-Signature",
                    "t="
                        + t
                        + ", v1="
                        + Crypto.hmacSha256Hex(secret == null ? "" : secret, t + "." + body))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<Void> res = HTTP.send(req, HttpResponse.BodyHandlers.discarding());
        d.lastStatus = res.statusCode();
        d.lastError = null;
        if (res.statusCode() >= 200 && res.statusCode() < 300) {
          d.status = "delivered";
          d.deliveredAt = System.currentTimeMillis();
          continue;
        }
      } catch (Exception e) {
        d.lastStatus = null;
        String m = e.getClass().getSimpleName() + ": " + e.getMessage();
        d.lastError = m.substring(0, Math.min(500, m.length()));
      }
      if (d.attempts >= MAX_ATTEMPTS) {
        d.status = "failed";
        continue;
      }
      d.nextAttemptAt = System.currentTimeMillis() + retryDelay(realm, d.attempts) * 1000;
      log.debugf(
          "Webhook delivery %s to %s failed (attempt %d, status %s, %s); next at +%ds",
          d.id, ep.url, d.attempts, d.lastStatus, d.lastError, retryDelay(realm, d.attempts));
    }
    return due.size();
  }

  static long retryDelay(RealmModel realm, int attempts) {
    long[] steps = DEFAULT_RETRY;
    String conf = realm.getAttribute(RETRY_ATTR);
    if (conf != null && !conf.isBlank())
      try {
        steps = Arrays.stream(conf.split(",")).mapToLong(x -> Long.parseLong(x.trim())).toArray();
      } catch (Exception ignored) {
      }
    return steps[Math.min(Math.max(attempts, 1), steps.length) - 1];
  }
}
