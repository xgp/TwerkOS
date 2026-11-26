package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosIdempotencyEntity;
import io.phasetwo.keycloak.workos.routing.WorkOSRootPathFilter;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.KeycloakSession;

/**
 * What every management endpoint shares: the host check, the API key check, body parsing, the
 * WorkOS validation envelopes, and Idempotency-Key handling (NS-16).
 *
 * <p>A management call that fails rolls its transaction back, so a refused write leaves nothing
 * behind (no half-made object, no event). The sign-in endpoints do not go through here: they must
 * keep the counters a failure writes.
 */
@JBossLog
public final class Api {
  public static final String API_WRITE_ATTR = "workos.api-origin";
  public static final long IDEMPOTENCY_MS = 24L * 3600 * 1000;

  public final KeycloakSession session;
  public final Ctx ctx;
  public final HttpHeaders headers;
  public final UriInfo uri;

  public Api(KeycloakSession session, Ctx ctx) {
    this.session = session;
    this.ctx = ctx;
    this.headers = session.getContext().getRequestHeaders();
    this.uri = session.getContext().getUri();
  }

  /** Requests must arrive on the environment's own hostname: no cross-environment access by path. */
  public void requireHost() {
    String bound = ctx.realm.getAttribute(WorkOSRootPathFilter.HOST_ATTRIBUTE);
    String host = uri.getRequestUri().getHost();
    if (bound == null || host == null || !bound.equalsIgnoreCase(host))
      throw new WorkOSException(404, Json.obj().with("message", "Not Found"));
  }

  public void requireKey() {
    requireHost();
    if (!new ApiKeys(ctx).valid(ApiKeys.bearer(headers.getHeaderString(HttpHeaders.AUTHORIZATION))))
      throw WorkOSException.unauthorized();
  }

  /** A read with the API key. */
  public Response read(Supplier<Object> op) {
    return run(200, null, null, op);
  }

  /** A write with the API key. {@code raw} is the request body, used for Idempotency-Key matching on POST. */
  public Response write(int status, String raw, Supplier<Object> op) {
    return run(
        status, raw == null ? "" : raw, session.getContext().getHttpRequest().getHttpMethod(), op);
  }

  private Response run(int status, String raw, String method, Supplier<Object> op) {
    try {
      requireKey();
      // marks this request's model changes as made through the WorkOS API, so the listener does not
      // report them twice
      session.setAttribute(API_WRITE_ATTR, Boolean.TRUE);
      String idem = "POST".equals(method) ? headers.getHeaderString("Idempotency-Key") : null;
      WosIdempotencyEntity stored = null;
      String keyHash = null, reqHash = null;
      if (idem != null && !idem.isBlank()) {
        keyHash = Ids.sha256(ctx.realm.getId() + "\n" + idem);
        reqHash = Ids.sha256(method + "\n" + uri.getRequestUri().getRawPath() + "\n" + raw);
        stored = ctx.em.find(WosIdempotencyEntity.class, keyHash);
        if (stored != null && stored.expiresAt != null && stored.expiresAt < ctx.now()) {
          ctx.em.remove(stored);
          ctx.em.flush();
          stored = null;
        }
        if (stored != null && reqHash.equals(stored.requestHash)) {
          String body = Crypto.decrypt(session, ctx.realm, stored.responseEnc);
          if (body != null)
            return Response.status(stored.status)
                .type(MediaType.APPLICATION_JSON_TYPE)
                .header("Cache-Control", "no-store")
                .header("X-Request-ID", Ids.ulid())
                .header("Idempotent-Replayed", "true")
                .entity(body)
                .build();
        }
        // the same key with another request: real WorkOS returns no error and processes it
        // (captured), so do we
      }
      Object r = op.get();
      if (r instanceof Response resp) return resp;
      String body = Json.write(r);
      if (keyHash != null && stored == null) {
        WosIdempotencyEntity e = new WosIdempotencyEntity();
        e.keyHash = keyHash;
        e.realmId = ctx.realm.getId();
        e.requestHash = reqHash;
        e.status = status;
        e.responseEnc = Crypto.encrypt(session, ctx.realm, body);
        e.createdAt = ctx.now();
        e.expiresAt = ctx.now() + IDEMPOTENCY_MS;
        ctx.em.persist(e);
      }
      return Response.status(status)
          .type(MediaType.APPLICATION_JSON_TYPE)
          .header("Cache-Control", "no-store")
          .header("X-Request-ID", Ids.ulid())
          .entity(body)
          .build();
    } catch (WorkOSException e) {
      log.debugf("WorkOS error %d %s", e.status(), e.body());
      if (method != null) session.getTransactionManager().setRollbackOnly();
      return e.toResponse();
    } catch (IllegalArgumentException e) {
      if (method != null) session.getTransactionManager().setRollbackOnly();
      return WorkOSException.invalidRequest(e.getMessage()).toResponse();
    }
  }

  public Map<String, Object> body(String raw) {
    String ct = headers.getHeaderString(HttpHeaders.CONTENT_TYPE);
    if (ct != null && ct.toLowerCase().startsWith("application/x-www-form-urlencoded")) {
      Map<String, Object> m = new LinkedHashMap<>();
      for (String pair : raw == null ? new String[0] : raw.split("&")) {
        if (pair.isEmpty()) continue;
        String[] kv = pair.split("=", 2);
        m.put(
            java.net.URLDecoder.decode(kv[0], java.nio.charset.StandardCharsets.UTF_8),
            kv.length > 1
                ? java.net.URLDecoder.decode(kv[1], java.nio.charset.StandardCharsets.UTF_8)
                : "");
      }
      return m;
    }
    return Json.read(raw);
  }

  public static String str(Map<String, Object> m, String k) {
    Object v = m.get(k);
    return v == null ? null : String.valueOf(v);
  }

  /** A string field that must be a JSON string when present. */
  public static String strict(Map<String, Object> m, String k) {
    Object v = m.get(k);
    if (v == null) return null;
    if (!(v instanceof String s)) throw validation(k, k + " must be a string");
    return s;
  }

  /** 422 {"message":"Validation failed","errors":[{"field","code"}]}: the shape of WorkOS's field validation. */
  public static WorkOSException validation(String field, String sentence) {
    return new WorkOSException(
        422,
        Json.obj()
            .with("message", "Validation failed")
            .with("errors", List.of(Json.obj().with("field", field).with("code", sentence))));
  }

  public static WorkOSException validation(List<String[]> fieldAndSentence) {
    return new WorkOSException(
        422,
        Json.obj()
            .with("message", "Validation failed")
            .with(
                "errors",
                fieldAndSentence.stream()
                    .map(f -> (Object) Json.obj().with("field", f[0]).with("code", f[1]))
                    .toList()));
  }

  /** 422 {"code":"invalid_request_parameters","message":"Validation failed","errors":[{"code","message"}]}: User Management's shape. */
  public static WorkOSException invalidParameters(List<String[]> codeAndMessage) {
    return new WorkOSException(
        422,
        Json.obj()
            .with("code", "invalid_request_parameters")
            .with("message", "Validation failed")
            .with(
                "errors",
                codeAndMessage.stream()
                    .map(f -> (Object) Json.obj().with("code", f[0]).with("message", f[1]))
                    .toList()));
  }

  public static WorkOSException invalidParameters(String code, String message) {
    return invalidParameters(List.<String[]>of(new String[] {code, message}));
  }

  public Response unsupported(String method, String path) {
    try {
      requireHost();
    } catch (WorkOSException e) {
      return e.toResponse();
    }
    return WorkOSException.unsupported(method, path).toResponse();
  }
}
