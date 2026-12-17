package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Map;

/**
 * Directory Sync's directories in the admin UI (Directory Sync plan §8.2): {@code
 * /dashboard/directories/{id}}. The SSO connections area (D-5), whose view permission the mount
 * checks. Creating one is {@code POST /dashboard/organizations/{id}/directory}.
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
          String orgId = dirs.orgIdForId(id);
          OrganizationModel o =
              orgId == null
                  ? null
                  : new Directory(call.ctx).orgs().getOrganizationById(call.ctx.realm, orgId);
          Map<String, Object> d = o == null ? null : dirs.view(o);
          if (d == null) throw WorkOSException.notFound("Directory", id);
          return d;
        });
  }
}
