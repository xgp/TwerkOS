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
      WosEventEntity ev = em.find(WosEventEntity.class, d.getEventId());
      RealmModel realm = session.realms().getRealm(d.getRealmId());
      if (ep == null
          || ev == null
          || realm == null
          || !d.getRealmId().equals(ep.getRealmId())
          || !d.getRealmId().equals(ev.getRealmId())) {
        d.setStatus("cancelled");
        continue;
      }
      if (!"enabled".equals(ep.getStatus())) {
        d.setStatus("cancelled");
        d.setLastError("endpoint disabled");
        continue;
      } // a disabled endpoint receives nothing
      String secret = Crypto.decrypt(session, realm, ep.getSecretEnc());
      String body = Json.write(Events.eventJson(ev));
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
        // exactly "application/json", as WorkOS sends it (captured): no charset parameter
        ByteArrayEntity entity = new ByteArrayEntity(body.getBytes(StandardCharsets.UTF_8));
        entity.setContentType("application/json");
        post.setEntity(entity);
        // Keycloak's pooled client: truststore, proxy and connection limits come from the server
        int status;
        try (CloseableHttpResponse res =
            session.getProvider(HttpClientProvider.class).getHttpClient().execute(post)) {
          status = res.getStatusLine().getStatusCode();
          EntityUtils.consumeQuietly(res.getEntity());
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
}
