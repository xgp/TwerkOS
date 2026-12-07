package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Idempotency;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.util.LinkedHashMap;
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

  public final KeycloakSession session;
  public final Ctx ctx;
  public final HttpHeaders headers;
  public final UriInfo uri;

  public Api(KeycloakSession session, Ctx ctx) {
    this.session = session;
    this.ctx = ctx;
    this.headers = session.getContext().getHttpRequest().getHttpHeaders();
    this.uri = session.getContext().getUri();
  }

  /** Requests must arrive on the environment's own hostname: no cross-environment access by path. */
  public void requireHost() {
    String host = uri.getRequestUri().getHost();
    // the primary hostname or one of its aliases (core/Hostnames)
    if (!io.phasetwo.keycloak.workos.core.Hostnames.serves(ctx.realm, host))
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
      session.setAttribute(WorkOS.API_WRITE_ATTR, Boolean.TRUE);
      String idem = "POST".equals(method) ? headers.getHeaderString("Idempotency-Key") : null;
      Idempotency idempotency = new Idempotency(ctx);
      String path = uri.getRequestUri().getRawPath();
      Idempotency.Replay replay = idempotency.replay(idem, method, path, raw);
      if (replay != null)
        return Response.status(replay.status())
            .type(MediaType.APPLICATION_JSON_TYPE)
            .header("Cache-Control", "no-store")
            .header("X-Request-ID", Ids.ulid())
            .header("Idempotent-Replayed", "true")
            .entity(replay.body())
            .build();
      Object r = op.get();
      if (r instanceof Response resp) return resp;
      String body = Json.write(r);
      idempotency.record(idem, method, path, raw, status, body);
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

  public Response unsupported(String method, String path) {
    try {
      requireHost();
    } catch (WorkOSException e) {
      return e.toResponse();
    }
    return WorkOSException.unsupported(method, path).toResponse();
  }
}
