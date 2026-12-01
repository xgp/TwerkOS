package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Roles;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.events.admin.OperationType;

/**
 * Authorization in the admin UI (dashboard spec §7, implementation spec §5.6): environment roles
 * with their priority and the default role, permissions, and the multiple-roles setting. The
 * Settings area of §2.2: view-realm reads, manage-realm writes.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardAuthorization {
  protected final DashboardCall call;
  protected final DashboardPermissions perms;

  public DashboardAuthorization(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  static List<String> strings(Object o) {
    if (o == null) return List.of();
    if (!(o instanceof List<?> l))
      throw DashboardError.badRequest("invalid_request", "Expected a list of strings");
    return l.stream().map(String::valueOf).toList();
  }

  /** A role with its place in the priority list and whether it is the default. */
  static Map<String, Object> withPriority(
      Map<String, Object> role, List<String> priority, String def) {
    Map<String, Object> j = new LinkedHashMap<>(role);
    j.put("default", def.equals(role.get("slug")));
    j.put("priority", priority.indexOf(String.valueOf(role.get("slug"))));
    return j;
  }

  private Map<String, Object> rolesList() {
    Roles roles = new Roles(call.ctx);
    roles.ensureDefaultRole();
    List<String> priority = roles.envPriority();
    String def = roles.defaultRole();
    List<Map<String, Object>> data = new ArrayList<>();
    for (var r : roles.envRoles()) data.add(withPriority(roles.envRoleJson(r), priority, def));
    return Json.obj()
        .with("object", "list")
        .with("data", data)
        .with("multiple_roles", roles.multipleRoles());
  }

  @GET
  @Path("roles")
  public Response roles() {
    perms.requireViewRealm();
    return call.read(this::rolesList);
  }

  /** Create role: name, slug (not editable later), description and permissions. */
  @POST
  @Path("roles")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response createRole(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          Roles roles = new Roles(call.ctx);
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("slug", b.get("slug"));
          in.put("name", b.get("name"));
          in.put("description", b.get("description"));
          Map<String, Object> r = roles.createEnvRole(in);
          List<String> ps = strings(b.get("permissions"));
          if (!ps.isEmpty()) r = roles.setEnvRolePermissions((String) r.get("slug"), ps, false);
          return withPriority(r, roles.envPriority(), roles.defaultRole());
        });
  }

  @PUT
  @Path("roles/{slug}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response updateRole(@PathParam("slug") String slug, String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          Roles roles = new Roles(call.ctx);
          Map<String, Object> in = new LinkedHashMap<>();
          if (b.get("name") != null) in.put("name", b.get("name"));
          if (b.containsKey("description")) in.put("description", b.get("description"));
          roles.updateEnvRole(slug, in);
          Map<String, Object> r =
              b.containsKey("permissions")
                  ? roles.setEnvRolePermissions(slug, strings(b.get("permissions")), false)
                  : roles.envRoleJson(roles.requireEnvRole(slug));
          return withPriority(r, roles.envPriority(), roles.defaultRole());
        });
  }

  /** Deletes the role; its holders move to the default role. The default role cannot be deleted. */
  @DELETE
  @Path("roles/{slug}")
  public Response deleteRole(@PathParam("slug") String slug) {
    perms.requireManageRealm();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          new Roles(call.ctx).deleteEnvRole(slug);
          return null;
        });
  }

  @PUT
  @Path("roles/{slug}/default")
  public Response setDefault(@PathParam("slug") String slug) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          new Roles(call.ctx).setDefaultRole(slug);
          return rolesList();
        });
  }

  /** The environment's priority list, highest first: every environment role once. */
  @PUT
  @Path("roles-priority")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response priority(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          new Roles(call.ctx).setEnvPriority(strings(call.body(raw).get("slugs")));
          return rolesList();
        });
  }

  // ------------------------------------------------------------------ permissions

  @GET
  @Path("permissions")
  public Response permissions(
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after) {
    perms.requireViewRealm();
    return call.read(
        () ->
            new Roles(call.ctx)
                .permissionsPage(
                    String.valueOf(DashboardList.limit(limit)),
                    blank(before),
                    blank(after),
                    "asc"));
  }

  private static String blank(String s) {
    return s == null || s.isBlank() ? null : s;
  }

  @POST
  @Path("permissions")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response createPermission(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("slug", b.get("slug"));
          in.put("name", b.get("name"));
          in.put("description", b.get("description"));
          return new Roles(call.ctx).createPermission(in);
        });
  }

  @PUT
  @Path("permissions/{slug}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response updatePermission(@PathParam("slug") String slug, String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Map<String, Object> b = call.body(raw);
          Map<String, Object> in = new LinkedHashMap<>();
          if (b.get("name") != null) in.put("name", b.get("name"));
          if (b.containsKey("description")) in.put("description", b.get("description"));
          return new Roles(call.ctx).updatePermission(slug, in);
        });
  }

  /** Deletes the permission and takes it off every role that had it. */
  @DELETE
  @Path("permissions/{slug}")
  public Response deletePermission(@PathParam("slug") String slug) {
    perms.requireManageRealm();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          new Roles(call.ctx).deletePermission(slug);
          return null;
        });
  }

  // ------------------------------------------------------------------ configuration

  @GET
  @Path("settings/roles")
  public Response roleSettings() {
    perms.requireViewRealm();
    return call.read(() -> Json.obj().with("multiple_roles", new Roles(call.ctx).multipleRoles()));
  }

  /** Multiple roles. Turning it off keeps each membership's highest-priority role. */
  @PUT
  @Path("settings/roles")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response setRoleSettings(String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          Object on = call.body(raw).get("multiple_roles");
          if (!(on instanceof Boolean flag))
            throw DashboardError.invalid(
                List.of(
                    new DashboardError.FieldError("multiple_roles", "required", "true or false")));
          int changed = new Roles(call.ctx).setMultipleRoles(flag);
          return Json.obj().with("multiple_roles", flag).with("memberships_updated", changed);
        });
  }
}
