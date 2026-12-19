package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.DsyncApi;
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

/**
 * WorkOS's deprecated {@code /directory_users[/{id}]} and {@code /directory_groups[/{id}]}
 * (Directory Sync plan §6, D-102), which the Python SDK's {@code list_users}, {@code get_user},
 * {@code list_groups} and {@code get_group} still call. One class for both: {@code users} says
 * which it is mounted as. Every other method answers 501.
 */
public class DeprecatedDsyncResource {
  private final Api api;
  private final boolean users;

  DeprecatedDsyncResource(Api api, boolean users) {
    this.api = api;
    this.users = users;
  }

  private String root() {
    return users ? "/directory_users" : "/directory_groups";
  }

  @GET
  @Path("")
  public Response list(
      @QueryParam("directory") String directory,
      @QueryParam("group") String group,
      @QueryParam("user") String user,
      @QueryParam("idp_id") String idpId,
      @QueryParam("email") String email,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () ->
            users
                ? new DsyncApi(api.ctx)
                    .deprecatedUsers(directory, group, idpId, email, limit, before, after, order)
                : new DsyncApi(api.ctx)
                    .deprecatedGroups(directory, user, limit, before, after, order));
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    return api.read(
        () ->
            users
                ? new DsyncApi(api.ctx).deprecatedUser(id)
                : new DsyncApi(api.ctx).deprecatedGroup(id));
  }

  @GET
  @Path("{any:.+/.+}")
  public Response g(@PathParam("any") String p) {
    return api.unsupported("GET", root() + "/" + p);
  }

  @POST
  @Path("{any:.*}")
  @Consumes(MediaType.WILDCARD)
  public Response po(@PathParam("any") String p) {
    return api.unsupported("POST", root() + "/" + p);
  }

  @PUT
  @Path("{any:.*}")
  @Consumes(MediaType.WILDCARD)
  public Response pu(@PathParam("any") String p) {
    return api.unsupported("PUT", root() + "/" + p);
  }

  @PATCH
  @Path("{any:.*}")
  @Consumes(MediaType.WILDCARD)
  public Response pa(@PathParam("any") String p) {
    return api.unsupported("PATCH", root() + "/" + p);
  }

  @DELETE
  @Path("{any:.*}")
  public Response d(@PathParam("any") String p) {
    return api.unsupported("DELETE", root() + "/" + p);
  }
}
