package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Events;
import io.phasetwo.keycloak.workos.core.Keyset;
import io.phasetwo.keycloak.workos.core.Members;
import io.phasetwo.keycloak.workos.core.PasswordResets;
import io.phasetwo.keycloak.workos.core.Sessions;
import io.phasetwo.keycloak.workos.core.UserViews;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.UserModel;

/**
 * Users in the admin UI (dashboard spec §5, implementation spec §5.2): {@code /dashboard/users}.
 * Service accounts and the helper accounts of Phase Two and this extension are never listed. Reads
 * need the Users area's view permission, writes its manage permission (§2.2), checked first.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardUsers {
  public static final String DELETE_USER = "DELETE USER";
  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardUsers(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  private UserModel user(String id) {
    UserModel u = new Directory(call.ctx).requireUser(id);
    if (Directory.isInternal(u) || u.getServiceAccountClientLink() != null)
      throw WorkOSException.notFound("User", id);
    return u;
  }

  private Map<String, Object> detail(UserModel u) {
    UserViews views = new UserViews(call.ctx);
    Map<String, Object> j = new LinkedHashMap<>(views.userJson(u));
    j.put("authentication_method_rows", views.methodRows(u));
    return j;
  }

  /** statuses: active (has signed in), inactive (never has); both or none: everyone. */
  @GET
  public Response list(
      @QueryParam("search") String search,
      @QueryParam("statuses") List<String> statuses,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    perms.requireViewUsers();
    return call.read(
        () -> {
          Set<String> s = statuses == null ? Set.of() : Set.copyOf(splitAll(statuses));
          Boolean signedIn =
              s.contains("active") == s.contains("inactive") ? null : s.contains("active");
          UserViews views = new UserViews(call.ctx);
          return call.page(
              new Users(call.ctx).source(null, null, search, signedIn),
              views::userJson,
              limit,
              before,
              after,
              order);
        });
  }

  private static List<String> splitAll(List<String> raw) {
    List<String> out = new ArrayList<>();
    for (String r : raw) for (String x : r.split(",")) if (!x.isBlank()) out.add(x.trim());
    return out;
  }

  /** Create user: the password is checked against the environment's policy; the email is unverified. */
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  public Response create(String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          String email = b.get("email") instanceof String e ? e.trim().toLowerCase() : "";
          if (!Users.validEmail(email))
            throw DashboardError.invalid(
                List.of(
                    new DashboardError.FieldError(
                        "email", "invalid", "Enter a valid email address")));
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("email", email);
          in.put("email_verified", false);
          for (String k : List.of("first_name", "last_name", "external_id", "password"))
            if (b.get(k) instanceof String v && !v.isBlank()) in.put(k, v);
          Map<String, Object> created;
          try {
            created = new Users(call.ctx).create(in);
          } catch (WorkOSException e) {
            throw fieldError(e);
          }
          return detail(user((String) created.get("id")));
        });
  }

  /** Puts the WorkOS API's user errors under the dialog's fields. */
  private static RuntimeException fieldError(WorkOSException e) {
    String code = String.valueOf(e.body().get("code"));
    String message = String.valueOf(e.body().get("message"));
    if (e.body().get("errors") instanceof List<?> l
        && !l.isEmpty()
        && l.get(0) instanceof Map<?, ?> m)
      message = String.valueOf(m.get("message") != null ? m.get("message") : m.get("code"));
    String field =
        switch (code) {
          case "user_creation_error" -> "email";
          case "password_strength_error" -> "password";
          case "external_id_already_used" -> "external_id";
          default -> null;
        };
    if (field == null) return e;
    return DashboardError.of(
        e.status() == 400 ? 422 : e.status(),
        code,
        message,
        List.of(new DashboardError.FieldError(field, code, message)));
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    perms.requireViewUsers();
    return call.read(() -> detail(user(id)));
  }

  /** Edit details: email, names, external ID and preferred language. */
  @PUT
  @Path("{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response update(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          UserModel u = user(id);
          Map<String, Object> b = call.body(raw);
          Map<String, Object> in = new LinkedHashMap<>();
          for (String k : List.of("email", "first_name", "last_name", "external_id"))
            if (b.containsKey(k))
              in.put(k, b.get(k) instanceof String v && !v.isBlank() ? v.trim() : null);
          if (in.get("email") == null) in.remove("email");
          try {
            new Users(call.ctx).update(u, in);
          } catch (WorkOSException e) {
            throw fieldError(e);
          }
          if (b.containsKey("locale")) {
            if (b.get("locale") instanceof String l && !l.isBlank())
              u.setSingleAttribute("locale", l);
            else u.removeAttribute("locale");
          }
          return detail(u);
        });
  }

  /** Replaces the user's metadata (at most 10 ASCII pairs). */
  @PUT
  @Path("{id}/metadata")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response metadata(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          UserModel u = user(id);
          Map<String, Object> next = DashboardOrganizations.metadataIn(call.body(raw));
          @SuppressWarnings("unchecked")
          Map<String, Object> current =
              (Map<String, Object>) new Directory(call.ctx).userJson(u).get("metadata");
          Map<String, Object> patch = new LinkedHashMap<>();
          for (String k : current.keySet()) if (!next.containsKey(k)) patch.put(k, null);
          patch.putAll(next);
          new Users(call.ctx).update(u, Map.of("metadata", patch));
          return detail(u);
        });
  }

  @DELETE
  @Path("{id}")
  @Consumes(MediaType.WILDCARD)
  public Response delete(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          UserModel u = user(id);
          DashboardCall.requireConfirm(call.body(raw), DELETE_USER);
          new Users(call.ctx).delete(u);
          return null;
        });
  }

  // ------------------------------------------------------------------ impersonation (P2)

  /**
   * Starts impersonating the user: {@code {reason, organization_id?}} → a one-time launch URL that
   * signs the team member in to the default application as the user (60 minutes).
   */
  @POST
  @Path("{id}/impersonate")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response impersonate(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        201,
        () -> {
          UserModel u = user(id);
          perms.requireImpersonate(u);
          Map<String, Object> b = call.body(raw);
          Directory dir = new Directory(call.ctx);
          String orgId =
              b.get("organization_id") == null ? null : String.valueOf(b.get("organization_id"));
          var org = orgId == null || orgId.isBlank() ? null : dir.requireOrg(orgId);
          return new io.phasetwo.keycloak.workos.core.Impersonation(call.ctx)
              .start(
                  u,
                  org,
                  b.get("reason") == null ? null : String.valueOf(b.get("reason")),
                  call.caller);
        });
  }

  // ------------------------------------------------------------------ authentication methods

  @POST
  @Path("{id}/password-reset")
  public Response sendPasswordReset(@PathParam("id") String id) {
    perms.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        200,
        () -> {
          UserModel u = user(id);
          Map<String, Object> r = new PasswordResets(call.ctx).create(u.getEmail());
          return Json.obj()
              .with("object", "password_reset")
              .with("id", r.get("id"))
              .with("email", r.get("email"))
              .with("expires_at", r.get("expires_at"));
        });
  }

  @POST
  @Path("{id}/password-compromised")
  public Response markCompromised(@PathParam("id") String id) {
    perms.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        200,
        () -> {
          UserModel u = user(id);
          new UserViews(call.ctx).markPasswordCompromised(u);
          return detail(u);
        });
  }

  @DELETE
  @Path("{id}/authentication-methods/{methodId}")
  public Response deleteMethod(@PathParam("id") String id, @PathParam("methodId") String methodId) {
    perms.requireManageUsers();
    return call.write(
        OperationType.DELETE,
        200,
        () -> {
          UserModel u = user(id);
          new UserViews(call.ctx).deleteCredential(u, methodId);
          return detail(u);
        });
  }

  // ------------------------------------------------------------------ memberships, sessions,
  // events

  @GET
  @Path("{id}/memberships")
  public Response memberships(
      @PathParam("id") String id,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after) {
    perms.requireViewUsers();
    return call.read(
        () -> {
          UserModel u = user(id);
          Members members = new Members(call.ctx);
          return call.page(
              members.source(u, null, Set.of("active", "inactive", "pending")),
              members::dashboardJson,
              limit,
              before,
              after,
              null);
        });
  }

  @GET
  @Path("{id}/sessions")
  public Response sessions(
      @PathParam("id") String id,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after) {
    perms.requireViewUsers();
    return call.read(
        () -> {
          UserModel u = user(id);
          Sessions sessions = new Sessions(call.ctx);
          return call.page(
              sessions.source(u), s -> sessions.sessionJson(s, u), limit, before, after, null);
        });
  }

  /** Ends the session and the Keycloak user session behind it; the application's next refresh fails. */
  @POST
  @Path("{id}/sessions/{sessionId}/revoke")
  public Response revokeSession(@PathParam("id") String id, @PathParam("sessionId") String sid) {
    perms.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        200,
        () -> {
          UserModel u = user(id);
          Sessions sessions = new Sessions(call.ctx);
          var s = sessions.find(sid);
          if (s == null || !u.getId().equals(s.getUserId()))
            throw WorkOSException.notFound("Session", sid);
          sessions.revoke(s);
          return sessions.sessionJson(s, u);
        });
  }

  /** The user's events, newest first; {@code before} is the last event ID of the previous page. */
  @GET
  @Path("{id}/events")
  public Response events(
      @PathParam("id") String id,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before) {
    perms.requireViewEvents();
    return call.read(
        () -> {
          UserModel u = user(id);
          Events.Page page =
              new Events(call.ctx)
                  .forUser(
                      new Directory(call.ctx).userId(u),
                      before == null || before.isBlank() ? null : before,
                      DashboardList.limit(limit));
          String next =
              page.more() && !page.data().isEmpty()
                  ? (String) page.data().get(page.data().size() - 1).get("id")
                  : null;
          return Keyset.envelope(page.data(), null, next);
        });
  }
}
