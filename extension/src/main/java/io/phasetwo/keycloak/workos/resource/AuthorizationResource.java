package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Roles;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPermissionEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * /authorization: environment roles, organization roles and permissions (NS-06, NS-07). The
 * Fine-Grained Authorization routes under the same root (resources, role assignments, checks, groups)
 * are out of scope and answer 501.
 */
public class AuthorizationResource {
  private final Api api;

  AuthorizationResource(Api api) {
    this.api = api;
  }

  private Roles roles() {
    return new Roles(api.ctx);
  }

  private OrganizationModel org(String id) {
    return new Directory(api.ctx).requireOrg(id);
  }

  @SuppressWarnings("unchecked")
  private static List<String> permissions(Map<String, Object> b) {
    if (!(b.get("permissions") instanceof List<?> l))
      throw Api.validation("permissions", "permissions must be an array");
    return ((List<Object>) l).stream().map(String::valueOf).toList();
  }

  private static String slugOf(Map<String, Object> b) {
    if (!(b.get("slug") instanceof String s)) throw Api.validation("slug", "slug must be a string");
    return s;
  }

  // ---------- environment roles

  @POST
  @Path("roles")
  @Consumes(MediaType.WILDCARD)
  public Response createRole(String raw) {
    return api.write(201, raw, () -> roles().createEnvRole(api.body(raw)));
  }

  @GET
  @Path("roles")
  public Response listRoles() {
    return api.read(
        () -> {
          Roles r = roles();
          r.ensureDefaultRole();
          return Json.obj()
              .with("object", "list")
              .with("data", r.envRoles().stream().map(r::envRoleJson).toList());
        });
  }

  @GET
  @Path("roles/{slug}")
  public Response getRole(@PathParam("slug") String slug) {
    return api.read(
        () -> {
          Roles r = roles();
          return r.envRoleJson(r.requireEnvRole(slug));
        });
  }

  @PATCH
  @Path("roles/{slug}")
  @Consumes(MediaType.WILDCARD)
  public Response updateRole(@PathParam("slug") String slug, String raw) {
    return api.write(200, raw, () -> roles().updateEnvRole(slug, api.body(raw)));
  }

  @PUT
  @Path("roles/{slug}/permissions")
  @Consumes(MediaType.WILDCARD)
  public Response setRolePermissions(@PathParam("slug") String slug, String raw) {
    return api.write(
        200, raw, () -> roles().setEnvRolePermissions(slug, permissions(api.body(raw)), false));
  }

  @POST
  @Path("roles/{slug}/permissions")
  @Consumes(MediaType.WILDCARD)
  public Response addRolePermission(@PathParam("slug") String slug, String raw) {
    return api.write(
        200, raw, () -> roles().setEnvRolePermissions(slug, List.of(slugOf(api.body(raw))), true));
  }

  // ---------- organization roles

  @POST
  @Path("organizations/{org}/roles")
  @Consumes(MediaType.WILDCARD)
  public Response createOrgRole(@PathParam("org") String org, String raw) {
    return api.write(201, raw, () -> roles().createOrgRole(org(org), api.body(raw)));
  }

  @GET
  @Path("organizations/{org}/roles")
  public Response listOrgRoles(@PathParam("org") String org) {
    return api.read(
        () -> Json.obj().with("object", "list").with("data", roles().rolesOf(org(org))));
  }

  @GET
  @Path("organizations/{org}/roles/{slug}")
  public Response getOrgRole(@PathParam("org") String org, @PathParam("slug") String slug) {
    return api.read(() -> roles().getRoleThroughOrg(org(org), slug));
  }

  @PATCH
  @Path("organizations/{org}/roles/{slug}")
  @Consumes(MediaType.WILDCARD)
  public Response updateOrgRole(
      @PathParam("org") String org, @PathParam("slug") String slug, String raw) {
    return api.write(200, raw, () -> roles().updateOrgRole(org(org), slug, api.body(raw)));
  }

  @DELETE
  @Path("organizations/{org}/roles/{slug}")
  public Response deleteOrgRole(@PathParam("org") String org, @PathParam("slug") String slug) {
    return api.write(
        204,
        null,
        () -> {
          roles().deleteOrgRole(org(org), slug);
          return Response.noContent().build();
        });
  }

  @PUT
  @Path("organizations/{org}/roles/{slug}/permissions")
  @Consumes(MediaType.WILDCARD)
  public Response setOrgRolePermissions(
      @PathParam("org") String org, @PathParam("slug") String slug, String raw) {
    return api.write(
        200,
        raw,
        () -> roles().changeOrgRolePermissions(org(org), slug, permissions(api.body(raw)), "set"));
  }

  @POST
  @Path("organizations/{org}/roles/{slug}/permissions")
  @Consumes(MediaType.WILDCARD)
  public Response addOrgRolePermission(
      @PathParam("org") String org, @PathParam("slug") String slug, String raw) {
    return api.write(
        200,
        raw,
        () ->
            roles()
                .changeOrgRolePermissions(org(org), slug, List.of(slugOf(api.body(raw))), "add"));
  }

  @DELETE
  @Path("organizations/{org}/roles/{slug}/permissions/{permission}")
  public Response removeOrgRolePermission(
      @PathParam("org") String org,
      @PathParam("slug") String slug,
      @PathParam("permission") String permission) {
    return api.write(
        200,
        null,
        () -> roles().changeOrgRolePermissions(org(org), slug, List.of(permission), "remove"));
  }

  // ---------- permissions

  @POST
  @Path("permissions")
  @Consumes(MediaType.WILDCARD)
  public Response createPermission(String raw) {
    return api.write(201, raw, () -> roles().createPermission(api.body(raw)));
  }

  @GET
  @Path("permissions")
  public Response listPermissions(
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () ->
            Keyset.page(
                new Keyset.Source<WosPermissionEntity>() {
                  @Override
                  public Keyset.Key cursor(String id) {
                    WosPermissionEntity p = api.ctx.em.find(WosPermissionEntity.class, id);
                    return p == null || !api.ctx.realm.getId().equals(p.realmId)
                        ? null
                        : new Keyset.Key(p.createdAt, p.id);
                  }

                  @Override
                  public List<Keyset.Row<WosPermissionEntity>> fetch(
                      Keyset.Key bound, boolean asc, int n) {
                    Map<String, Object> params = new HashMap<>();
                    params.put("r", api.ctx.realm.getId());
                    List<Keyset.Row<WosPermissionEntity>> out = new ArrayList<>();
                    for (Object[] r :
                        Keyset.query(
                            api.ctx.em,
                            "select p from WosPermissionEntity p",
                            "p.realmId = :r",
                            "p.createdAt",
                            "p.id",
                            params,
                            bound == null ? null : bound.t(),
                            bound == null ? null : bound.id(),
                            asc,
                            n)) {
                      WosPermissionEntity p = (WosPermissionEntity) r[0];
                      out.add(new Keyset.Row<>(p, new Keyset.Key(p.createdAt, p.id)));
                    }
                    return out;
                  }
                },
                Roles::permissionJson,
                limit,
                before,
                after,
                order));
  }

  @GET
  @Path("permissions/{slug}")
  public Response getPermission(@PathParam("slug") String slug) {
    return api.read(() -> Roles.permissionJson(roles().requirePermission(slug)));
  }

  @PATCH
  @Path("permissions/{slug}")
  @Consumes(MediaType.WILDCARD)
  public Response updatePermission(@PathParam("slug") String slug, String raw) {
    return api.write(200, raw, () -> roles().updatePermission(slug, api.body(raw)));
  }

  @DELETE
  @Path("permissions/{slug}")
  public Response deletePermission(@PathParam("slug") String slug) {
    return api.write(
        204,
        null,
        () -> {
          roles().deletePermission(slug);
          return Response.noContent().build();
        });
  }

  // ---------- everything else under /authorization (FGA): unsupported

  @GET
  @Path("{any:.*}")
  public Response g(@PathParam("any") String p) {
    return api.unsupported("GET", "/authorization/" + p);
  }

  @POST
  @Path("{any:.*}")
  public Response po(@PathParam("any") String p) {
    return api.unsupported("POST", "/authorization/" + p);
  }

  @PUT
  @Path("{any:.*}")
  public Response pu(@PathParam("any") String p) {
    return api.unsupported("PUT", "/authorization/" + p);
  }

  @PATCH
  @Path("{any:.*}")
  public Response pa(@PathParam("any") String p) {
    return api.unsupported("PATCH", "/authorization/" + p);
  }

  @DELETE
  @Path("{any:.*}")
  public Response d(@PathParam("any") String p) {
    return api.unsupported("DELETE", "/authorization/" + p);
  }
}
