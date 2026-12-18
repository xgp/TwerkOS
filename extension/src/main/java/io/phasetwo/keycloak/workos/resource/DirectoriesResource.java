package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.Directories;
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
 * /directories (Directory Sync plan §6): list, get and delete, with the answers WorkOS gave in a
 * live probe ({@code .dev/captures/dsync/workos-directories.json}, D-101). {@code POST
 * /directories/{id}/sync} is Google Workspace's and stays 501. The directory's users and groups
 * ({@code {id}/users[/{userId}]}, {@code {id}/groups[/{groupId}]}) are {@link DsyncApi}'s (D-102).
 */
public class DirectoriesResource {
  private final Api api;

  DirectoriesResource(Api api) {
    this.api = api;
  }

  @GET
  @Path("")
  public Response list(
      @QueryParam("organization_id") String organizationId,
      @QueryParam("search") String search,
      @QueryParam("domain") String domain,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () ->
            new Directories(api.ctx)
                .list(organizationId, search, domain, limit, before, after, order));
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    return api.read(() -> new Directories(api.ctx).get(id));
  }

  @DELETE
  @Path("{id}")
  public Response delete(@PathParam("id") String id) {
    return api.write(
        202,
        null,
        () -> {
          new Directories(api.ctx).delete(id);
          return Response.status(202)
              .type(MediaType.TEXT_PLAIN_TYPE)
              .entity("Accepted")
              .build(); // as WorkOS answers a DELETE it accepts (organizations)
        });
  }

  @GET
  @Path("{id}/users")
  public Response users(
      @PathParam("id") String id,
      @QueryParam("group") String group,
      @QueryParam("idp_id") String idpId,
      @QueryParam("email") String email,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () -> new DsyncApi(api.ctx).users(id, group, idpId, email, limit, before, after, order));
  }

  @GET
  @Path("{id}/users/{userId}")
  public Response user(@PathParam("id") String id, @PathParam("userId") String userId) {
    return api.read(() -> new DsyncApi(api.ctx).user(id, userId));
  }

  @GET
  @Path("{id}/groups")
  public Response groups(
      @PathParam("id") String id,
      @QueryParam("user") String user,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(() -> new DsyncApi(api.ctx).groups(id, user, limit, before, after, order));
  }

  @GET
  @Path("{id}/groups/{groupId}")
  public Response group(@PathParam("id") String id, @PathParam("groupId") String groupId) {
    return api.read(() -> new DsyncApi(api.ctx).group(id, groupId));
  }

  @GET
  @Path("{any:.+/.+}")
  public Response g(@PathParam("any") String p) {
    return api.unsupported("GET", "/directories/" + p);
  }

  @POST
  @Path("{any:.*}")
  @Consumes(MediaType.WILDCARD)
  public Response po(@PathParam("any") String p) {
    return api.unsupported("POST", "/directories/" + p);
  }

  @PUT
  @Path("{any:.*}")
  @Consumes(MediaType.WILDCARD)
  public Response pu(@PathParam("any") String p) {
    return api.unsupported("PUT", "/directories/" + p);
  }

  @PATCH
  @Path("{any:.*}")
  @Consumes(MediaType.WILDCARD)
  public Response pa(@PathParam("any") String p) {
    return api.unsupported("PATCH", "/directories/" + p);
  }

  @DELETE
  @Path("{any:.+/.+}")
  public Response d(@PathParam("any") String p) {
    return api.unsupported("DELETE", "/directories/" + p);
  }
}
