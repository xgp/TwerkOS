package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.Orgs;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** /organization_domains. */
public class DomainsResource {
  private final Api api;

  DomainsResource(Api api) {
    this.api = api;
  }

  @POST
  @Path("")
  @Consumes(MediaType.WILDCARD)
  public Response create(String raw) {
    return api.write(201, raw, () -> new Orgs(api.ctx).createDomain(api.body(raw)));
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    return api.read(() -> new Orgs(api.ctx).getDomain(id));
  }

  @POST
  @Path("{id}/verify")
  @Consumes(MediaType.WILDCARD)
  public Response verify(@PathParam("id") String id) {
    return api.write(201, null, () -> new Orgs(api.ctx).verifyDomain(id));
  }

  @DELETE
  @Path("{id}")
  public Response delete(@PathParam("id") String id) {
    return api.write(
        204,
        null,
        () -> {
          new Orgs(api.ctx).deleteDomain(id);
          return Response.noContent().build();
        });
  }

  @GET
  @Path("")
  public Response list() {
    return api.unsupported("GET", "/organization_domains");
  }

  @GET
  @Path("{any:.+/.+}")
  public Response g(@PathParam("any") String p) {
    return api.unsupported("GET", "/organization_domains/" + p);
  }

  @PUT
  @Path("{any:.*}")
  public Response pu(@PathParam("any") String p) {
    return api.unsupported("PUT", "/organization_domains/" + p);
  }

  @PATCH
  @Path("{any:.*}")
  public Response pa(@PathParam("any") String p) {
    return api.unsupported("PATCH", "/organization_domains/" + p);
  }
}
