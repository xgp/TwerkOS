package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.Directories;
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
 * /directories/{id}/sync} is Google Workspace's and stays 501; the directory's users and groups
 * come with P4.2.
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
