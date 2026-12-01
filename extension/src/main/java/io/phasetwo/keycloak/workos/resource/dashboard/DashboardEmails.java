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

  /** Emails → Events (P2): the delivery log of the last 30 days. */
  @GET
  @Path("events")
  public Response events(
      @jakarta.ws.rs.QueryParam("q") String q,
      @jakarta.ws.rs.QueryParam("status") java.util.List<String> status,
      @jakarta.ws.rs.QueryParam("range_start") String from,
      @jakarta.ws.rs.QueryParam("limit") Integer limit,
      @jakarta.ws.rs.QueryParam("before") String before,
      @jakarta.ws.rs.QueryParam("after") String after) {
    perms.requireViewRealm();
    return call.read(
        () -> {
          Long since = null;
          if (from != null && !from.isBlank())
            try {
              since = java.time.Instant.parse(from.trim()).toEpochMilli();
            } catch (Exception e) {
              throw io.phasetwo.keycloak.workos.util.WorkOSException.validation(
                  "range_start", "range_start must be an ISO 8601 date and time");
            }
          java.util.List<String> st = new java.util.ArrayList<>();
          if (status != null)
            for (String s : status)
              for (String x : s.split(",")) if (!x.isBlank()) st.add(x.trim());
          return call.page(
              new io.phasetwo.keycloak.workos.core.EmailLog(call.ctx).search(q, st, since),
              java.util.function.Function.identity(),
              limit,
              before,
              after,
              "desc");
        });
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
