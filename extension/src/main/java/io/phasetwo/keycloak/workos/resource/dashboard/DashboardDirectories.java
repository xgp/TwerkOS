package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.DirectoryGroups;
import io.phasetwo.keycloak.workos.core.DirectoryRoles;
import io.phasetwo.keycloak.workos.core.Dsync;
import io.phasetwo.keycloak.workos.core.DsyncApi;
import io.phasetwo.keycloak.workos.core.migration.ScimTokenCheck;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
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
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.UserModel;

/**
 * Directory Sync's directories in the admin UI (Directory Sync plan §8.2): {@code
 * /dashboard/directories/{id}}: its settings, delete, directory users, groups and their role
 * mappings, and tokens. The SSO connections area (D-5), whose view permission the mount checks.
 * Creating one is {@code POST /dashboard/organizations/{id}/directory}.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardDirectories {
  public static final String DELETE_DIRECTORY = "DELETE DIRECTORY";

  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardDirectories(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  /** A directory by its {@code directory_…} id, as {@code GET …/organizations/{id}/directory}. */
  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> {
          Directories dirs = new Directories(call.ctx);
          return dirs.view(org(dirs, id));
        });
  }

  /**
   * Changes the directory's name, type, Phase Two's switches and its custom attribute overrides
   * (plan §8.1); only the fields sent. 422 for a blank name, an unknown type, a switch that is not
   * a boolean, or overrides that do not parse.
   */
  @PATCH
  @Path("{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response update(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          Map<String, Object> b = call.body(raw);
          Map<String, Object> changes = new LinkedHashMap<>();
          List<DashboardError.FieldError> errs = new ArrayList<>();
          if (b.containsKey("name")) {
            if (b.get("name") instanceof String s && !s.isBlank()) changes.put("name", s);
            else errs.add(new DashboardError.FieldError("name", "required", "Enter a name"));
          }
          if (b.containsKey("type")) {
            if (Directories.TYPES.contains(b.get("type"))) changes.put("type", b.get("type"));
            else
              errs.add(
                  new DashboardError.FieldError(
                      "type", "invalid", "Choose one of " + String.join(", ", Directories.TYPES)));
          }
          for (String k : Directories.SWITCHES.keySet().stream().sorted().toList()) {
            if (!b.containsKey(k)) continue;
            if (b.get(k) instanceof Boolean v) changes.put(k, v);
            else errs.add(new DashboardError.FieldError(k, "invalid", "Choose on or off"));
          }
          if (b.containsKey("custom_attributes")) {
            Object v = b.get("custom_attributes");
            if (v == null || v instanceof List<?>) changes.put("custom_attributes", v);
            else
              errs.add(
                  new DashboardError.FieldError(
                      "custom_attributes", "invalid", "Custom attribute mappings must be a list"));
          }
          if (!errs.isEmpty()) throw DashboardError.invalid(errs);
          try {
            return dirs.update(o, changes);
          } catch (IllegalArgumentException e) {
            throw DashboardError.invalid(
                List.of(
                    new DashboardError.FieldError("custom_attributes", "invalid", e.getMessage())));
          }
        });
  }

  /**
   * Deletes the directory as {@code DELETE /directories/{id}} does (plan §5.5): {@code
   * dsync.deleted}; its users and groups go, the members stay, no longer directory-managed. Needs
   * {@code confirm} = {@value #DELETE_DIRECTORY}.
   */
  @DELETE
  @Path("{id}")
  @Consumes(MediaType.WILDCARD)
  public Response delete(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          Directories dirs = new Directories(call.ctx);
          org(dirs, id);
          DashboardCall.requireConfirm(call.body(raw), DELETE_DIRECTORY);
          dirs.delete(id);
          return null;
        });
  }

  /**
   * The directory's users the WorkOS API shows, newest first unless {@code order=asc}: {@code
   * state} ({@code active} or {@code inactive}), {@code group} (a {@code directory_group_…} id),
   * {@code search} (part of the email or name). Each as the WorkOS API shows it.
   */
  @GET
  @Path("{id}/users")
  public Response users(
      @PathParam("id") String id,
      @QueryParam("state") String state,
      @QueryParam("group") String group,
      @QueryParam("search") String search,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          String st = blank(state);
          if (st != null && !List.of("active", "inactive").contains(st))
            throw DashboardError.invalid(
                List.of(
                    new DashboardError.FieldError(
                        "state", "invalid", "Choose active or inactive")));
          return call.page(
              new DsyncApi(call.ctx).dashboardUsers(o.getId(), st, blank(group), blank(search)),
              new Dsync(call.ctx)::userJson,
              limit,
              before,
              after,
              order);
        });
  }

  /**
   * A directory user as the WorkOS API shows it, plus the admin UI's fields: the environment
   * user's {@code user_id}, the SCIM resource id, the groups and the IdP's SCIM record ({@code
   * raw}).
   */
  @GET
  @Path("{id}/users/{userId}")
  public Response user(@PathParam("id") String id, @PathParam("userId") String userId) {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          WosDirectoryUserEntity u = new DsyncApi(call.ctx).dashboardUser(o.getId(), userId);
          if (u == null) throw WorkOSException.notFound("Directory user", userId);
          Map<String, Object> j = new Dsync(call.ctx).userJson(u);
          UserModel kc = call.ctx.session.users().getUserById(call.ctx.realm, u.getUserId());
          j.put("user_id", kc == null ? null : new Directory(call.ctx).userId(kc));
          j.put("scim_id", u.getScimId());
          DirectoryGroups groups = new DirectoryGroups(call.ctx);
          j.put("groups", groups.groupsOf(u).stream().map(groups::view).toList());
          j.put("raw", u.getRaw() == null ? Map.of() : Json.read(u.getRaw()));
          return j;
        });
  }

  /** The directory's bearer tokens: suffix, source and time, never the value or its hash. */
  @GET
  @Path("{id}/tokens")
  public Response tokens(@PathParam("id") String id) {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          return Json.obj().with("object", "list").with("data", dirs.tokens(o.getId()));
        });
  }

  /** The longest token the operator may enter; WorkOS's are 28 characters. */
  static final int ENTERED_TOKEN_MAX = 512;

  /**
   * Generates a token; the response is the only place its value appears. 409 {@code
   * directory_token_limit} when the directory already has two, as WorkOS allows.
   *
   * <p>With {@code value} in the body, stores the token the IdP already holds instead (plan §7.3,
   * method 1, D-120): only on a directory imported from WorkOS, and only once WorkOS's SCIM URL for
   * the directory accepts it ({@code source: entered}); the value is not echoed back.
   */
  @POST
  @Path("{id}/tokens")
  public Response generateToken(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          Map<String, Object> b = call.body(raw);
          try {
            if (b.containsKey("value"))
              return Json.obj().with("token", enterToken(call.ctx, dirs, o.getId(), b));
            Directories.GeneratedToken t = dirs.generateToken(o.getId());
            return Json.obj().with("token", t.json()).with("value", t.value());
          } catch (Directories.TokenLimitException e) {
            throw DashboardError.conflict("directory_token_limit", e.getMessage());
          }
        });
  }

  /**
   * Stores the IdP's token {@code b.value} once WorkOS accepts it (D-120), for this route and the
   * migration's directory tracker ({@code POST /dashboard/migration/directories/{id}/token}).
   * Answers the stored token's JSON, never the value.
   */
  static Map<String, Object> enterToken(
      io.phasetwo.keycloak.workos.core.Ctx ctx,
      Directories dirs,
      String orgId,
      Map<String, Object> b) {
    try {
      return enter(ctx, dirs, orgId, b);
    } catch (Directories.TokenLimitException e) {
      throw DashboardError.conflict("directory_token_limit", e.getMessage());
    }
  }

  private static Map<String, Object> enter(
      io.phasetwo.keycloak.workos.core.Ctx ctx,
      Directories dirs,
      String orgId,
      Map<String, Object> b) {
    if (!(b.get("value") instanceof String v) || v.isBlank())
      throw DashboardError.invalid(
          List.of(new DashboardError.FieldError("value", "required", "Enter the IdP's token")));
    String value = v.strip();
    if (value.length() > ENTERED_TOKEN_MAX || !value.chars().allMatch(c -> c > 32 && c < 127))
      throw DashboardError.invalid(
          List.of(
              new DashboardError.FieldError(
                  "value", "invalid", "A bearer token is printable characters without spaces")));
    if (dirs.tokenMatches(orgId, value))
      throw DashboardError.conflict(
          "directory_token_exists", "The directory already has this token");
    ScimTokenCheck.Result r = new ScimTokenCheck(ctx).enter(orgId, value);
    return switch (r) {
      case ACCEPTED ->
          dirs.tokens(orgId).stream()
              .reduce((first, last) -> last)
              .orElseThrow(() -> new IllegalStateException("entered token not stored"));
      case REFUSED ->
          throw DashboardError.invalid(
              List.of(
                  new DashboardError.FieldError(
                      "value", "invalid", "WorkOS does not accept this token for the directory")));
      case UNAVAILABLE ->
          throw DashboardError.of(
              503,
              "workos_unavailable",
              "WorkOS could not check the token; try again in a minute",
              null);
      case NOT_APPLICABLE ->
          throw DashboardError.invalid(
              List.of(
                  new DashboardError.FieldError(
                      "value",
                      "not_migrated",
                      "Only a directory imported from WorkOS takes the IdP's token; generate one"
                          + " instead")));
    };
  }

  /** Revokes a token: the IdP that holds it is refused from the next request on. */
  @DELETE
  @Path("{id}/tokens/{tokenId}")
  public Response revokeToken(@PathParam("id") String id, @PathParam("tokenId") String tokenId) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          if (!dirs.revokeToken(o.getId(), tokenId))
            throw WorkOSException.notFound("Directory token", tokenId);
          return null;
        });
  }

  /**
   * The directory's groups with their mapped roles and member counts, newest first unless {@code
   * order=asc}; {@code user} (a {@code directory_user_…} id) narrows to that user's groups.
   */
  @GET
  @Path("{id}/groups")
  public Response groups(
      @PathParam("id") String id,
      @QueryParam("user") String user,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          return call.page(
              new DsyncApi(call.ctx).dashboardGroups(o.getId(), blank(user)),
              new DirectoryGroups(call.ctx)::view,
              limit,
              before,
              after,
              order);
        });
  }

  /**
   * Maps a directory group to a role ({@code role_slug}), or to none ({@code null}): the members'
   * roles follow (Directory Sync plan §5.4, D-99). 422 for a role the organization does not have.
   */
  @PUT
  @Path("{id}/groups/{groupId}/role")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response mapGroupRole(
      @PathParam("id") String id, @PathParam("groupId") String groupId, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          Map<String, Object> b = call.body(raw);
          Object slug = b.get("role_slug");
          if (!b.containsKey("role_slug")
              || (slug != null && !(slug instanceof String s && !s.isBlank())))
            throw DashboardError.invalid(
                List.of(
                    new DashboardError.FieldError(
                        "role_slug", "required", "Choose a role, or null for none")));
          Map<String, Object> out;
          try {
            out = new DirectoryRoles(call.ctx).mapGroup(o, groupId, (String) slug);
          } catch (DirectoryRoles.InvalidRole e) {
            throw DashboardError.invalid(
                List.of(new DashboardError.FieldError("role_slug", "invalid", e.getMessage())));
          }
          if (out == null) throw WorkOSException.notFound("Directory group", groupId);
          return out;
        });
  }

  private static String blank(String s) {
    return s == null || s.isBlank() ? null : s.trim();
  }

  /** The organization of this environment's directory with this id; 404 otherwise. */
  private OrganizationModel org(Directories dirs, String id) {
    String orgId = dirs.orgIdForId(id);
    OrganizationModel o =
        orgId == null
            ? null
            : new Directory(call.ctx).orgs().getOrganizationById(call.ctx.realm, orgId);
    if (o == null) throw WorkOSException.notFound("Directory", id);
    return o;
  }
}
