package io.phasetwo.twerkos.api;

import io.phasetwo.twerkos.util.Json;
import io.phasetwo.twerkos.util.WorkOSException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.function.Supplier;
import org.jboss.logging.Logger;

/** Runs an operation and renders its result or its WorkOS error as JSON. */
final class Respond {
  private static final Logger log = Logger.getLogger(Respond.class);

  private Respond() {}

  static Response json(int status, Supplier<Object> op) {
    try {
      Object r = op.get();
      if (r instanceof Response resp) return resp;
      return Response.status(status).type(MediaType.APPLICATION_JSON_TYPE)
          .header("Cache-Control", "no-store").header("X-Request-ID", io.phasetwo.twerkos.util.Ids.ulid())
          .entity(Json.write(r)).build();
    } catch (WorkOSException e) {
      log.debugf("WorkOS error %d %s", e.status(), e.body());
      return e.toResponse();
    } catch (IllegalArgumentException e) {
      return WorkOSException.invalidRequest(e.getMessage()).toResponse();
    }
  }

  static Response ok(Supplier<Object> op) { return json(200, op); }
  static Response created(Supplier<Object> op) { return json(201, op); }
}
