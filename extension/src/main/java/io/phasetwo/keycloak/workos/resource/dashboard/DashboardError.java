package io.phasetwo.keycloak.workos.resource.dashboard;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;

/**
 * A dashboard error (implementation spec §2.1): {@code {code, message, errors[]}}, where each of
 * {@code errors} names the request field it is about, so a dialog can show it under that field.
 * Thrown as a {@link WebApplicationException}; the caller rolls the transaction back.
 */
public final class DashboardError extends WebApplicationException {
  private DashboardError(Response r) {
    super(r);
  }

  /** One field-level problem. */
  public record FieldError(
      @JsonProperty("field") String field,
      @JsonProperty("code") String code,
      @JsonProperty("message") String message) {}

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  public record Body(
      @JsonProperty("code") String code,
      @JsonProperty("message") String message,
      @JsonProperty("errors") List<FieldError> errors) {}

  public static DashboardError of(
      int status, String code, String message, List<FieldError> errors) {
    return new DashboardError(
        Response.status(status)
            .type(MediaType.APPLICATION_JSON)
            .entity(new Body(code, message, errors == null ? List.of() : errors))
            .build());
  }

  public static DashboardError badRequest(String code, String message) {
    return of(400, code, message, null);
  }

  public static DashboardError conflict(String code, String message) {
    return of(409, code, message, null);
  }

  /** 422 with one or more field errors. */
  public static DashboardError invalid(List<FieldError> errors) {
    return of(422, "validation_failed", "Some fields are not valid", errors);
  }
}
