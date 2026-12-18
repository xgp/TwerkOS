package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.DirectoryUserFields;
import io.phasetwo.keycloak.workos.core.Environment;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.events.admin.OperationType;

/**
 * Directory Sync's environment settings in the admin UI (Directory Sync plan §8.1, §8.2): what
 * happens to a directory user the IdP deactivates ({@code dsync-inactive-users}, D-3) and the
 * environment's custom attribute mappings ({@code dsync-custom-attributes}, D-92). The SSO
 * connections area (D-5), whose view permission the mount checks.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardDirectorySync {
  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardDirectorySync(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  @GET
  @Path("settings")
  public Response settings() {
    perms.requireViewIdentityProviders();
    return call.read(this::view);
  }

  /**
   * Sets {@code inactive_users} ({@code delete} or {@code keep}) and {@code custom_attributes}
   * (a list of {@code {name, path}}; {@code null} or empty for none); only the fields sent.
   */
  @PUT
  @Path("settings")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response update(String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          Map<String, String> config = new LinkedHashMap<>();
          List<DashboardError.FieldError> errs = new ArrayList<>();
          if (b.containsKey("inactive_users")) {
            Object v = b.get("inactive_users");
            if ("delete".equals(v) || "keep".equals(v))
              config.put("dsync-inactive-users", (String) v);
            else
              errs.add(
                  new DashboardError.FieldError(
                      "inactive_users", "invalid", "Choose delete or keep"));
          }
          if (b.containsKey("custom_attributes")) {
            Object v = b.get("custom_attributes");
            if (v == null || (v instanceof List<?> l && l.isEmpty()))
              config.put("dsync-custom-attributes", null);
            else if (v instanceof List<?>) {
              String json = Json.write(v);
              try {
                DirectoryUserFields.parse(json, false);
                config.put("dsync-custom-attributes", json);
              } catch (IllegalArgumentException e) {
                errs.add(
                    new DashboardError.FieldError("custom_attributes", "invalid", e.getMessage()));
              }
            } else
              errs.add(
                  new DashboardError.FieldError(
                      "custom_attributes", "invalid", "Custom attribute mappings must be a list"));
          }
          if (!errs.isEmpty()) throw DashboardError.invalid(errs);
          new Environment(call.ctx).putConfig(config);
          return view();
        });
  }

  /**
   * The settings as stored ({@code delete} when unset), and the predefined custom attribute names
   * with their default SCIM paths, for the admin UI's form.
   */
  private Map<String, Object> view() {
    String inactive = call.ctx.realm.getAttribute(WorkOS.CONFIG_DSYNC_INACTIVE_USERS);
    String mappings = call.ctx.realm.getAttribute(WorkOS.CONFIG_DSYNC_CUSTOM_ATTRIBUTES);
    Object custom = List.of();
    if (mappings != null && !mappings.isBlank()) {
      try {
        custom = Json.MAPPER.readValue(mappings, List.class);
      } catch (Exception e) {
        custom = List.of();
      }
    }
    return Json.obj()
        .with("object", "directory_sync_settings")
        .with("inactive_users", "keep".equals(inactive) ? "keep" : "delete")
        .with("custom_attributes", custom)
        .with("predefined_custom_attributes", DirectoryUserFields.PREDEFINED);
  }
}
