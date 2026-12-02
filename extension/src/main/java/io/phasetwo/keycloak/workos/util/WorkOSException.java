package io.phasetwo.keycloak.workos.util;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;

/**
 * An error answered in one of WorkOS's envelopes. Thrown by services, converted to a response by
 * {@link io.phasetwo.keycloak.workos.resource.Respond}. The caught exception does not roll the Keycloak
 * transaction back, so counters a failure must persist (one-time-code misses) are kept.
 */
public class WorkOSException extends RuntimeException {
  private final int status;
  private final Map<String, Object> body;

  public WorkOSException(int status, Map<String, Object> body) {
    super(
        String.valueOf(
            body.getOrDefault(
                "message", body.getOrDefault("error_description", body.get("error")))));
    this.status = status;
    this.body = body;
  }

  public int status() {
    return status;
  }

  public Map<String, Object> body() {
    return body;
  }

  public Response toResponse() {
    return Response.status(status)
        .type(MediaType.APPLICATION_JSON_TYPE)
        .entity(Json.write(body))
        .build();
  }

  /** OAuth error format: {"error", "error_description"}. */
  public static WorkOSException oauth(int status, String error, String description) {
    return new WorkOSException(
        status, Json.obj().with("error", error).with("error_description", description));
  }

  /** Plain format: {"code", "message"}. */
  public static WorkOSException coded(int status, String code, String message) {
    return new WorkOSException(status, Json.obj().with("code", code).with("message", message));
  }

  public static WorkOSException notFound(String entityLabel, String id) {
    return new WorkOSException(
        404,
        Json.obj()
            .with("message", entityLabel + " not found: '" + id + "'.")
            .with("code", "entity_not_found")
            .with("entity_id", id));
  }

  public static WorkOSException unauthorized() {
    return new WorkOSException(401, Json.obj().with("message", "Unauthorized"));
  }

  public static WorkOSException unsupported(String method, String path) {
    return new WorkOSException(
        501,
        Json.obj()
            .with("code", "unsupported_operation")
            .with(
                "message",
                method
                    + " "
                    + path
                    + " is not supported by this server. See docs/supported-operations.md for the published list."));
  }

  public static WorkOSException invalidRequest(String description) {
    return oauth(400, "invalid_request", description);
  }

  /** 422 {"message":"Validation failed","errors":[{"field","code"}]}: WorkOS's field validation format. */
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

  /** 422 {"code":"invalid_request_parameters","message":"Validation failed","errors":[{"code","message"}]}: User Management's format. */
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
}
