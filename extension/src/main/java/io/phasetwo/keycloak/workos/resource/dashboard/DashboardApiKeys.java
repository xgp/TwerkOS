package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Clients;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import org.keycloak.events.admin.OperationType;

/**
 * API keys in the admin UI (dashboard spec §9, implementation spec §7): created once and shown
 * once (only a hash is stored), with an expiry, the last use, the creator and an application.
 * "Immediately" revokes a key.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardApiKeys {
  /** Expiration choices and their length in milliseconds (null: never). */
  static final Map<String, Long> EXPIRY =
      Map.of("1h", 3_600_000L, "24h", 86_400_000L, "3d", 3 * 86_400_000L, "7d", 7 * 86_400_000L);

  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardApiKeys(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  private Long expiresAt(String choice, boolean allowImmediately) {
    if (choice == null || "never".equals(choice)) return null;
    if (allowImmediately && "immediately".equals(choice)) return call.ctx.now();
    Long ms = EXPIRY.get(choice);
    if (ms == null)
      throw DashboardError.invalid(
          List.of(new DashboardError.FieldError("expires_in", "invalid", "Choose an expiration")));
    return call.ctx.now() + ms;
  }

  @GET
  public Response list(@QueryParam("client_id") String clientId) {
    perms.requireViewClients();
    return call.read(
        () -> {
          ApiKeys keys = new ApiKeys(call.ctx);
          return Json.obj()
              .with("object", "list")
              .with("data", keys.list(blank(clientId)).stream().map(keys::json).toList());
        });
  }

  private static String blank(String s) {
    return s == null || s.isBlank() ? null : s;
  }

  /** Creates a key; the response is the only place its value appears. */
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  public Response create(String raw) {
    perms.requireManageClients();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          String name = b.get("name") instanceof String s ? s.trim() : "";
          if (name.isEmpty())
            throw DashboardError.invalid(
                List.of(new DashboardError.FieldError("name", "required", "Enter a name")));
          String clientId = b.get("client_id") instanceof String c && !c.isBlank() ? c : null;
          if (clientId != null && new Clients(call.ctx).find(clientId) == null)
            throw WorkOSException.notFound("Application", clientId);
          var u = call.caller;
          String who =
              u == null
                  ? null
                  : (u.getFirstName() != null
                      ? (u.getFirstName() + (u.getLastName() != null ? " " + u.getLastName() : ""))
                      : u.getUsername());
          ApiKeys keys = new ApiKeys(call.ctx);
          ApiKeys.Created c =
              keys.create(
                  name,
                  expiresAt(
                      b.get("expires_in") == null ? null : String.valueOf(b.get("expires_in")),
                      false),
                  u == null ? null : u.getId(),
                  who,
                  clientId);
          return Json.obj().with("key", keys.json(c.entity())).with("value", c.rep().getValue());
        });
  }

  /** Edit secret key expiration; "immediately" revokes the key. */
  @PUT
  @Path("{id}/expiration")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response expiration(@PathParam("id") String id, String raw) {
    perms.requireManageClients();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          ApiKeys keys = new ApiKeys(call.ctx);
          var k = keys.find(id);
          if (k == null) throw WorkOSException.notFound("API key", id);
          String choice = String.valueOf(call.body(raw).getOrDefault("expires_in", "never"));
          if ("current".equals(choice)) return keys.json(k);
          return keys.setExpiry(id, expiresAt(choice, true));
        });
  }
}
