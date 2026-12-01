package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Applications;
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
import org.keycloak.events.admin.OperationType;

/**
 * Applications in the admin UI (dashboard spec §8, implementation spec §7): the environment's
 * client IDs with their redirects, sessions and CORS. The Applications area of §2.2: view-clients
 * reads; writes need manage-clients and manage-realm.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardApplications {
  public static final String DELETE_APPLICATION = "DELETE APPLICATION";
  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardApplications(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  private Applications apps() {
    return new Applications(call.ctx);
  }

  @GET
  public Response list(@QueryParam("search") String search) {
    perms.requireViewClients();
    return call.read(() -> Json.obj().with("object", "list").with("data", apps().list(search)));
  }

  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  public Response create(String raw) {
    perms.requireManageClients();
    return call.write(OperationType.CREATE, 201, () -> apps().create(call.body(raw)));
  }

  @GET
  @Path("{clientId}")
  public Response get(@PathParam("clientId") String clientId) {
    perms.requireViewClients();
    return call.read(() -> apps().json(apps().require(clientId)));
  }

  @PUT
  @Path("{clientId}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response rename(@PathParam("clientId") String clientId, String raw) {
    perms.requireManageClients();
    return call.write(OperationType.UPDATE, 200, () -> apps().rename(clientId, call.body(raw)));
  }

  /** Deletes an application that is not the default; its API keys are listed under none. */
  @DELETE
  @Path("{clientId}")
  @Consumes(MediaType.WILDCARD)
  public Response delete(@PathParam("clientId") String clientId, String raw) {
    perms.requireManageClients();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          DashboardCall.requireConfirm(call.body(raw), DELETE_APPLICATION);
          apps().delete(clientId);
          return null;
        });
  }

  /** Redirect and sign-out URIs with their defaults, the initiate login URI and the three page URLs. */
  @PUT
  @Path("{clientId}/redirects")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response redirects(@PathParam("clientId") String clientId, String raw) {
    perms.requireManageClients();
    return call.write(
        OperationType.UPDATE, 200, () -> apps().setRedirects(clientId, call.body(raw)));
  }

  /** Maximum session, inactivity timeout, access-token duration and CORS origins. */
  @PUT
  @Path("{clientId}/sessions")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response sessions(@PathParam("clientId") String clientId, String raw) {
    perms.requireManageClients();
    return call.write(
        OperationType.UPDATE, 200, () -> apps().setSessions(clientId, call.body(raw)));
  }

  /** The application's API keys. */
  @GET
  @Path("{clientId}/api-keys")
  public Response apiKeys(@PathParam("clientId") String clientId) {
    perms.requireViewClients();
    return call.read(
        () -> {
          apps().require(clientId);
          ApiKeys keys = new ApiKeys(call.ctx);
          return Json.obj()
              .with("object", "list")
              .with("data", keys.list(clientId).stream().map(keys::json).toList());
        });
  }
}
