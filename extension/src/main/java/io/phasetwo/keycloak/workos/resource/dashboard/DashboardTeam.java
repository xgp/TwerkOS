package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Activity;
import io.phasetwo.keycloak.workos.core.DeveloperSettings;
import io.phasetwo.keycloak.workos.core.Team;
import io.phasetwo.keycloak.workos.core.TeamRoles;
import io.phasetwo.keycloak.workos.representation.TeamRepresentation;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.services.resources.admin.AdminEventBuilder;
import org.keycloak.services.resources.admin.fgap.AdminPermissionEvaluator;
import org.keycloak.services.resources.admin.fgap.AdminPermissions;

/**
 * Team settings of the admin UI (dashboard spec §15, implementation spec §10, §9.4), on the admin
 * realm only: the team summary, members (invite, resend, change role, reset MFA, revoke), the team's
 * name and Admin Portal support email, and the Activity Log. Team members: master view-users reads,
 * master manage-users writes (§2.2). The caller must be a team member.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardTeam {
  private final KeycloakSession session;
  private final RealmModel master;
  private final AdminPermissionEvaluator auth;
  private final DashboardCall call;

  public DashboardTeam(
      KeycloakSession session,
      RealmModel master,
      AdminPermissionEvaluator auth,
      AdminEventBuilder adminEvent) {
    this.session = session;
    this.master = master;
    this.auth = auth;
    this.call = new DashboardCall(session, master, new DashboardPermissions(auth), adminEvent);
    this.call.caller = auth.adminAuth() == null ? null : auth.adminAuth().getUser();
  }

  private void requireMember() {
    if (!TeamRoles.isMember(master, auth.adminAuth().getUser()))
      throw new ForbiddenException("Not a member of the team");
  }

  private void requireView() {
    requireMember();
    auth.users().requireView();
  }

  private void requireManage() {
    requireMember();
    auth.users().requireManage();
  }

  private Team team() {
    return new Team(session, master);
  }

  /** Where the invitation email's link leads after the actions: the admin UI. */
  private String adminUiUrl() {
    return session.getContext().getUri().getBaseUri().toString().replaceAll("/+$", "")
        + "/realms/"
        + master.getName()
        + "/twerkos/";
  }

  /**
   * The team, for the team menu: its name, member count and what the caller may do. A caller without
   * a team role gets role null and can_manage false: on an empty server, the admin who may create the
   * first environment (D-68).
   */
  @GET
  public TeamRepresentation summary() {
    String name = master.getDisplayName();
    boolean member = TeamRoles.isMember(master, auth.adminAuth().getUser());
    return TeamRepresentation.builder()
        .object("team")
        .name(name == null || name.isBlank() ? master.getName() : name)
        .memberCount(TeamRoles.memberCount(session, master))
        .role(team().roleOf(auth.adminAuth().getUser()))
        .canManage(member && auth.users().canManage())
        .canCreateEnvironments(AdminPermissions.realms(session, auth.adminAuth()).canCreateRealm())
        .build();
  }

  @GET
  @Path("members")
  public Response members() {
    requireView();
    return call.read(
        () ->
            Json.obj()
                .with("object", "list")
                .with("data", team().members())
                .with("roles", Team.LABELS));
  }

  /** Invite up to six: {@code {emails: [...], role}}. */
  @POST
  @Path("members")
  @Consumes(MediaType.APPLICATION_JSON)
  @SuppressWarnings("unchecked")
  public Response invite(String raw) {
    requireManage();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          List<String> emails = new ArrayList<>();
          if (b.get("emails") instanceof List<?> l)
            for (Object o : l) emails.add(String.valueOf(o));
          else if (b.get("emails") instanceof String s)
            for (String x : s.split("[,\\s]+")) emails.add(x);
          return Json.obj()
              .with("object", "list")
              .with(
                  "data",
                  team()
                      .invite(
                          emails,
                          b.get("role") == null ? null : String.valueOf(b.get("role")),
                          adminUiUrl()));
        });
  }

  @POST
  @Path("members/{id}/resend")
  public Response resend(@PathParam("id") String id) {
    requireManage();
    return call.write(OperationType.ACTION, 200, () -> team().resend(id, adminUiUrl()));
  }

  @PUT
  @Path("members/{id}/role")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response changeRole(@PathParam("id") String id, String raw) {
    requireManage();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Object role = call.body(raw).get("role");
          return team().changeRole(id, role == null ? null : String.valueOf(role));
        });
  }

  @POST
  @Path("members/{id}/reset-mfa")
  public Response resetMfa(@PathParam("id") String id) {
    requireManage();
    return call.write(OperationType.ACTION, 200, () -> team().resetMfa(id));
  }

  /** Revoke access: {@code {confirm: "<the member's email>"}}. */
  @DELETE
  @Path("members/{id}")
  @Consumes(MediaType.WILDCARD)
  public Response revoke(@PathParam("id") String id, String raw) {
    requireManage();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          Object confirm = call.body(raw).get("confirm");
          team().revoke(id, confirm == null ? null : String.valueOf(confirm));
          return null;
        });
  }

  /** The environments the caller sees, for the team's support email. */
  private List<RealmModel> environments() {
    var realms = AdminPermissions.realms(session, auth.adminAuth());
    return session
        .realms()
        .getRealmsStream()
        .filter(r -> r.getAttribute(io.phasetwo.keycloak.workos.WorkOS.CONFIG_HOSTNAME) != null)
        .filter(realms::canView)
        .toList();
  }

  @GET
  @Path("settings")
  public Response settings() {
    requireMember();
    return call.read(() -> team().settings(environments()));
  }

  /**
   * The team's name (master realm display name; master manage-users, the team's own permission) and
   * the Admin Portal support email, written to every environment whose settings the caller manages.
   */
  @PUT
  @Path("settings")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response saveSettings(String raw) {
    requireManage();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          if (b.containsKey("name"))
            team().rename(b.get("name") == null ? null : String.valueOf(b.get("name")));
          if (b.containsKey("support_email")) {
            String email =
                b.get("support_email") == null ? null : String.valueOf(b.get("support_email"));
            List<String> skipped = new ArrayList<>();
            for (RealmModel r : environments()) {
              if (!AdminPermissions.evaluator(session, r, auth.adminAuth())
                  .realm()
                  .canManageRealm()) {
                skipped.add(r.getName());
                continue;
              }
              new DeveloperSettings(new io.phasetwo.keycloak.workos.core.Ctx(session, r))
                  .setSupportEmail(email);
            }
            if (!skipped.isEmpty() && skipped.size() == environments().size())
              throw WorkOSException.validation(
                  "support_email", "You cannot change the settings of any environment");
          }
          return team().settings(environments());
        });
  }

  /** The Activity Log: admin events of master and the environments, newest first. */
  @GET
  @Path("activity")
  public Response activity(
      @QueryParam("realm") String realm,
      @QueryParam("range_start") String from,
      @QueryParam("range_end") String to,
      @QueryParam("after") String after,
      @QueryParam("limit") Integer limit) {
    requireMember();
    return call.read(
        () -> {
          Long before;
          try {
            before = after == null || after.isBlank() ? null : Long.valueOf(after);
          } catch (NumberFormatException e) {
            throw WorkOSException.validation("after", "after must be a cursor from list_metadata");
          }
          return new Activity(session, auth.adminAuth())
              .page(
                  realm == null || realm.isBlank() ? null : realm,
                  time("range_start", from),
                  time("range_end", to),
                  before,
                  DashboardList.limit(limit));
        });
  }

  private static Long time(String field, String iso) {
    if (iso == null || iso.isBlank()) return null;
    try {
      return Instant.parse(iso.trim()).toEpochMilli();
    } catch (Exception e) {
      throw WorkOSException.validation(field, field + " must be an ISO 8601 date and time");
    }
  }
}
