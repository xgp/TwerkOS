package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Keyset;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.events.admin.OperationType;
import org.keycloak.events.admin.ResourceType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.services.resources.admin.AdminEventBuilder;

/**
 * What every dashboard route shares once its permission area is checked: JSON in and out, the
 * mapping of the {@code core} services' WorkOS errors to the dashboard's error format (§2.1), the
 * rollback of a failed write, and the admin event of a successful one ({@code CUSTOM}, resource path
 * {@code workos/dashboard/…}, the representation without secrets).
 */
@JBossLog
public final class DashboardCall {
  /** Fields never written into an admin event's representation. */
  private static final Set<String> SECRET_FIELDS =
      Set.of(
          "link", "token", "accept_invitation_url", "secret", "value", "client_secret", "password");

  public final KeycloakSession session;
  public final RealmModel realm;
  public final DashboardPermissions permissions;
  public final Ctx ctx;
  private final AdminEventBuilder adminEvent;

  /** The team member (master user) making the call, for "created by". */
  public org.keycloak.models.UserModel caller;

  public DashboardCall(
      KeycloakSession session,
      RealmModel realm,
      DashboardPermissions permissions,
      AdminEventBuilder adminEvent) {
    this.session = session;
    this.realm = realm;
    this.permissions = permissions;
    this.adminEvent = adminEvent;
    this.ctx = new Ctx(session, realm);
  }

  public static Response json(int status, Object body) {
    return Response.status(status)
        .type(MediaType.APPLICATION_JSON_TYPE)
        .header("Cache-Control", "no-store")
        .entity(Json.write(body))
        .build();
  }

  /** A read. The caller has checked the permission area. */
  public Response read(Supplier<Object> op) {
    try {
      Object r = op.get();
      return r instanceof Response resp ? resp : json(200, r);
    } catch (WorkOSException e) {
      return toResponse(e);
    } catch (DashboardError e) {
      return e.getResponse();
    } catch (IllegalArgumentException e) {
      return DashboardError.badRequest("invalid_request", e.getMessage()).getResponse();
    }
  }

  /**
   * A write: runs {@code op}, records the admin event, and answers {@code status} with the result
   * (204 when it is null). A failure rolls the transaction back, so nothing of a refused write
   * remains, neither the change nor its WorkOS event.
   */
  public Response write(OperationType operation, int status, Supplier<Object> op) {
    try {
      // the core services emit the WorkOS events themselves; the listener must not report again
      session.setAttribute(WorkOS.API_WRITE_ATTR, Boolean.TRUE);
      Object r = op.get();
      adminEvent
          .resource(ResourceType.CUSTOM)
          .operation(operation)
          .resourcePath(resourcePath())
          .representation(withoutSecrets(r))
          .success();
      if (r == null) return Response.noContent().build();
      return r instanceof Response resp ? resp : json(status, r);
    } catch (WorkOSException e) {
      session.getTransactionManager().setRollbackOnly();
      return toResponse(e);
    } catch (DashboardError e) {
      session.getTransactionManager().setRollbackOnly();
      return e.getResponse();
    } catch (IllegalArgumentException e) {
      session.getTransactionManager().setRollbackOnly();
      return DashboardError.badRequest("invalid_request", e.getMessage()).getResponse();
    }
  }

  /** {@code workos/dashboard/<path>}: the request path below the realm's admin root. */
  private String resourcePath() {
    String path = session.getContext().getUri().getPath();
    String marker = "/realms/" + realm.getName() + "/";
    int i = path.indexOf(marker);
    return i < 0 ? path : path.substring(i + marker.length());
  }

  @SuppressWarnings("unchecked")
  static Object withoutSecrets(Object o) {
    if (o instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      ((Map<String, Object>) m)
          .forEach(
              (k, v) -> out.put(k, SECRET_FIELDS.contains(k) ? "********" : withoutSecrets(v)));
      return out;
    }
    if (o instanceof List<?> l) return l.stream().map(DashboardCall::withoutSecrets).toList();
    return o;
  }

  /** The request body as a JSON object (an empty object when there is none). */
  public Map<String, Object> body(String raw) {
    if (raw == null || raw.isBlank()) return new LinkedHashMap<>();
    try {
      return Json.read(raw);
    } catch (RuntimeException e) {
      throw DashboardError.badRequest("invalid_json", "The request body is not a JSON object");
    }
  }

  /**
   * A cursor page of a {@code core} source in the dashboard's list format, with the default and
   * maximum page sizes of §2.1.
   */
  public <T> Map<String, Object> page(
      Keyset.Source<T> src,
      Function<T, Map<String, Object>> json,
      Integer limit,
      String before,
      String after,
      String order) {
    return Keyset.page(
        src, json, String.valueOf(DashboardList.limit(limit)), blank(before), blank(after), order);
  }

  private static String blank(String s) {
    return s == null || s.isBlank() ? null : s;
  }

  /** Throws 400 {@code confirmation_required} unless the body's {@code confirm} is the phrase (§5.1). */
  public static void requireConfirm(Map<String, Object> body, String phrase) {
    if (!phrase.equals(body.get("confirm")))
      throw DashboardError.of(
          400,
          "confirmation_required",
          "Type " + phrase + " to confirm",
          List.of(
              new DashboardError.FieldError(
                  "confirm", "confirmation_required", "Type " + phrase + " to confirm")));
  }

  /** The dashboard error of a WorkOS error thrown by a {@code core} service. */
  @SuppressWarnings("unchecked")
  static Response toResponse(WorkOSException e) {
    Map<String, Object> b = e.body();
    String code =
        str(
            b.get("code"),
            str(
                b.get("error"),
                e.status() == 404
                    ? "not_found"
                    : e.status() == 422 ? "validation_failed" : "error"));
    String message = str(b.get("message"), str(b.get("error_description"), code));
    List<DashboardError.FieldError> errors = new ArrayList<>();
    if (b.get("errors") instanceof List<?> l)
      for (Object x : l)
        if (x instanceof Map<?, ?> m) {
          Map<String, Object> f = (Map<String, Object>) m;
          if (f.get("field") != null) {
            String sentence = str(f.get("code"), "invalid");
            errors.add(
                new DashboardError.FieldError(
                    String.valueOf(f.get("field")), "invalid", capitalize(sentence)));
          } else if (f.get("code") != null) {
            String c = String.valueOf(f.get("code"));
            errors.add(
                new DashboardError.FieldError(
                    c.replaceAll("_(string_required|required|invalid|too_long|too_short)$", ""),
                    c,
                    str(f.get("message"), c)));
          }
        }
    if ("Validation failed".equals(message) && !errors.isEmpty()) message = errors.get(0).message();
    return DashboardError.of(e.status(), code, message, errors).getResponse();
  }

  private static String str(Object o, String fallback) {
    return o == null ? fallback : String.valueOf(o);
  }

  private static String capitalize(String s) {
    return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }
}
