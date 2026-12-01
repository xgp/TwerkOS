package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.DeveloperSettings;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.keycloak.events.admin.OperationType;

/**
 * Admin Portal settings (dashboard spec §13, implementation spec §5.8): the logo redirect URL and
 * the default success URLs, stored and shown. phasetwo-admin-portal 0.66 and idp-wizard 0.63 read
 * none of them yet (owner decision §11.7), so the response says {@code urls_applied: false}. The
 * Settings area of §2.2.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardAdminPortal {
  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardAdminPortal(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  @GET
  public Response get() {
    perms.requireViewRealm();
    return call.read(() -> new DeveloperSettings(call.ctx).adminPortal());
  }

  @PUT
  @Consumes(MediaType.APPLICATION_JSON)
  public Response save(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> new DeveloperSettings(call.ctx).setAdminPortal(call.body(raw)));
  }
}
