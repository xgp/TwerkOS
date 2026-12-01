package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Connections;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import org.keycloak.events.admin.OperationType;

/**
 * The SSO connection page (dashboard spec §4.11, implementation spec 5.7): the read view and the
 * direct edits (rename, enable or disable, Edit configuration, delete). The SSO connections area of
 * §2.2: view-identity-providers reads, manage-identity-providers writes.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardConnections {
  public static final String DELETE_CONNECTION = "DELETE CONNECTION";

  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardConnections(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  private Connections connections() {
    return new Connections(call.ctx);
  }

  /** The idp-wizard providers Configure manually offers, with their SSO protocols. */
  @GET
  @Path("providers")
  public Response providers() {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> Json.obj().with("object", "list").with("data", Connections.WIZARD_PROVIDERS));
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    perms.requireViewIdentityProviders();
    return call.read(() -> connections().view(connections().require(id)));
  }

  /** The Sessions tab (P2): sign-ins through the connection and failed ones, newest first. */
  @GET
  @Path("{id}/sessions")
  public Response sessions(@PathParam("id") String id) {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> Json.obj().with("object", "list").with("data", connections().sessions(id, 50)));
  }

  /** Rename ({@code name}) and enable or disable ({@code enabled}). */
  @PUT
  @Path("{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response update(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          Connections c = connections();
          c.require(id);
          Map<String, Object> out = null;
          if (b.containsKey("name"))
            out = c.rename(id, b.get("name") == null ? null : String.valueOf(b.get("name")));
          if (b.get("enabled") instanceof Boolean on) out = c.setEnabled(id, on);
          return out != null ? out : c.view(c.require(id));
        });
  }

  /** Edit configuration with WorkOS's form fields. */
  @PUT
  @Path("{id}/configuration")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response configure(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(OperationType.UPDATE, 200, () -> connections().configure(id, call.body(raw)));
  }

  /** Edit attribute mapping (P2): {@code {idpId, email, firstName, lastName}} → IdP field names. */
  @PUT
  @Path("{id}/attribute-mapping")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response attributeMapping(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.UPDATE, 200, () -> connections().editMapping(id, call.body(raw)));
  }

  @DELETE
  @Path("{id}")
  @Consumes(MediaType.WILDCARD)
  public Response delete(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          connections().require(id);
          DashboardCall.requireConfirm(call.body(raw), DELETE_CONNECTION);
          connections().delete(id);
          return null;
        });
  }
}
