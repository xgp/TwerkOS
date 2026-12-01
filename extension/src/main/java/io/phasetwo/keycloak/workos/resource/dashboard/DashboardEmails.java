package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.DeveloperSettings;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.keycloak.events.admin.OperationType;

/**
 * Emails (dashboard spec §11, implementation spec §8): the email toggles, the SMTP provider and the
 * test email. The Settings area of §2.2: view-realm reads, manage-realm writes.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardEmails {
  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardEmails(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  private DeveloperSettings settings() {
    return new DeveloperSettings(call.ctx);
  }

  @GET
  @Path("configuration")
  public Response emails() {
    perms.requireViewRealm();
    return call.read(() -> settings().emails());
  }

  /** The email toggles: {@code {"emails": {"magic_auth": false, …}}}. */
  @PUT
  @Path("configuration")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setEmails(String raw) {
    perms.requireManageRealm();
    return call.write(OperationType.UPDATE, 200, () -> settings().setEmails(call.body(raw)));
  }

  @GET
  @Path("smtp")
  public Response smtp() {
    perms.requireViewRealm();
    return call.read(() -> settings().smtp());
  }

  @PUT
  @Path("smtp")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setSmtp(String raw) {
    perms.requireManageRealm();
    return call.write(OperationType.UPDATE, 200, () -> settings().setSmtp(call.body(raw)));
  }

  @DELETE
  @Path("smtp")
  public Response clearSmtp() {
    perms.requireManageRealm();
    return call.write(OperationType.DELETE, 200, () -> settings().clearSmtp());
  }

  /** Sends Keycloak's SMTP test email to the signed-in team member. */
  @POST
  @Path("test")
  public Response test() {
    perms.requireManageRealm();
    return call.write(OperationType.ACTION, 200, () -> settings().sendTest(call.caller));
  }
}
