package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.DirectoryGroups;
import io.phasetwo.keycloak.workos.core.DirectoryRoles;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import org.keycloak.events.admin.OperationType;

/**
 * Directory Sync's directories in the admin UI (Directory Sync plan §8.2): {@code
 * /dashboard/directories/{id}} and its tokens. The SSO connections area (D-5), whose view
 * permission the mount checks. Creating one is {@code POST /dashboard/organizations/{id}/directory}.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardDirectories {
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

  /**
   * Generates a token; the response is the only place its value appears. 409 {@code
   * directory_token_limit} when the directory already has two, as WorkOS allows.
   */
  @POST
  @Path("{id}/tokens")
  public Response generateToken(@PathParam("id") String id) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          Directories.GeneratedToken t;
          try {
            t = dirs.generateToken(o.getId());
          } catch (Directories.TokenLimitException e) {
            throw DashboardError.conflict("directory_token_limit", e.getMessage());
          }
          return Json.obj().with("token", t.json()).with("value", t.value());
        });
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

  /** The directory's groups, oldest first, with their mapped roles (not paged yet: P5.1). */
  @GET
  @Path("{id}/groups")
  public Response groups(@PathParam("id") String id) {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> {
          Directories dirs = new Directories(call.ctx);
          OrganizationModel o = org(dirs, id);
          return Json.obj()
              .with("object", "list")
              .with("data", new DirectoryGroups(call.ctx).view(o.getId()));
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
