package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Webhooks;
import io.phasetwo.keycloak.workos.util.Json;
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
import java.util.List;
import java.util.function.Function;
import org.keycloak.events.admin.OperationType;

/**
 * Webhooks in the admin UI (dashboard spec §12.2, implementation spec 9.2): endpoints, their
 * deliveries, resend, test events, disable and enable, the audited secret reveal, and delete. The
 * area of §2.2: view-events reads, manage-realm writes (and reveals the secret).
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardWebhooks {
  public static final String DELETE_ENDPOINT = "DELETE ENDPOINT";

  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardWebhooks(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  private Webhooks webhooks() {
    return new Webhooks(call.ctx);
  }

  @GET
  public Response list(
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after) {
    perms.requireViewEvents();
    return call.read(
        () ->
            call.page(
                webhooks().dashboardSource(), Function.identity(), limit, before, after, "desc"));
  }

  /** The event types an endpoint can listen for, grouped by object. */
  @GET
  @Path("event-types")
  public Response eventTypes() {
    perms.requireViewEvents();
    return call.read(
        () -> Json.obj().with("object", "event_types").with("groups", Webhooks.eventTypes()));
  }

  /** The sample request a test event of this type sends (fresh IDs each time). */
  @GET
  @Path("samples/{event}")
  public Response sample(@PathParam("event") String event) {
    perms.requireViewEvents();
    return call.read(() -> Webhooks.sample(event, call.ctx.now()));
  }

  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  public Response create(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Webhooks w = webhooks();
          String id = String.valueOf(w.create(call.body(raw)).get("id"));
          return w.dashboardGet(id);
        });
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    perms.requireViewEvents();
    return call.read(() -> webhooks().dashboardGet(id));
  }

  /** Update endpoint: {@code endpoint_url}, {@code events}, {@code status} (enabled, disabled). */
  @PUT
  @Path("{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response update(@PathParam("id") String id, String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Webhooks w = webhooks();
          w.update(id, call.body(raw));
          return w.dashboardGet(id);
        });
  }

  @DELETE
  @Path("{id}")
  @Consumes(MediaType.WILDCARD)
  public Response delete(@PathParam("id") String id, String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          Webhooks w = webhooks();
          w.dashboardGet(id);
          DashboardCall.requireConfirm(call.body(raw), DELETE_ENDPOINT);
          w.delete(id);
          return null;
        });
  }

  /**
   * Reveals the signing secret. Needs manage-realm and is recorded as an admin event (the event's
   * representation names the endpoint, never the secret).
   */
  @POST
  @Path("{id}/secret/reveal")
  public Response revealSecret(@PathParam("id") String id) {
    perms.requireManageRealm();
    return call.write(
        OperationType.ACTION,
        200,
        () ->
            Json.obj()
                .with("object", "webhook_endpoint_secret")
                .with("endpoint_id", id)
                .with("secret", webhooks().secret(id)));
  }

  @POST
  @Path("{id}/test")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response sendTest(@PathParam("id") String id, String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.ACTION,
        201,
        () -> {
          Object event = call.body(raw).get("event");
          return webhooks().sendTest(id, event == null ? null : String.valueOf(event));
        });
  }

  @GET
  @Path("{id}/deliveries")
  public Response deliveries(
      @PathParam("id") String id,
      @QueryParam("state") List<String> states,
      @QueryParam("event") List<String> events,
      @QueryParam("mode") String mode,
      @QueryParam("q") String q,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after) {
    perms.requireViewEvents();
    return call.read(
        () -> {
          Boolean test =
              "test".equals(mode) ? Boolean.TRUE : "live".equals(mode) ? Boolean.FALSE : null;
          return call.page(
              webhooks().deliveries(id, split(states), split(events), test, q),
              Function.identity(),
              limit,
              before,
              after,
              "desc");
        });
  }

  @GET
  @Path("{id}/deliveries/{deliveryId}")
  public Response delivery(@PathParam("id") String id, @PathParam("deliveryId") String did) {
    perms.requireViewEvents();
    return call.read(() -> webhooks().delivery(id, did));
  }

  /** Resend: a new delivery of the same event. */
  @POST
  @Path("{id}/deliveries/{deliveryId}/resend")
  public Response resend(@PathParam("id") String id, @PathParam("deliveryId") String did) {
    perms.requireManageRealm();
    return call.write(OperationType.ACTION, 201, () -> webhooks().resend(id, did));
  }

  private static List<String> split(List<String> in) {
    List<String> out = new ArrayList<>();
    if (in != null)
      for (String s : in) for (String x : s.split(",")) if (!x.isBlank()) out.add(x.trim());
    return out;
  }
}
