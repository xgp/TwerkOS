package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.Webhooks;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookEndpointEntity;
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

/** /webhook_endpoints: per-environment webhook endpoints (NS-13). */
public class WebhookEndpointsResource {
  private final Api api;

  WebhookEndpointsResource(Api api) {
    this.api = api;
  }

  private Webhooks hooks() {
    return new Webhooks(api.ctx);
  }

  @GET
  @Path("")
  public Response list(
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () -> {
          Webhooks w = hooks();
          return Keyset.page(w.source(), w::json, limit, before, after, order);
        });
  }

  @POST
  @Path("")
  @Consumes(MediaType.WILDCARD)
  public Response create(String raw) {
    return api.write(201, raw, () -> hooks().create(api.body(raw)));
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    return api.read(
        () -> {
          Webhooks w = hooks();
          return w.json(w.require(id));
        });
  }

  @PATCH
  @Path("{id}")
  @Consumes(MediaType.WILDCARD)
  public Response update(@PathParam("id") String id, String raw) {
    return api.write(200, raw, () -> hooks().update(id, api.body(raw)));
  }

  @DELETE
  @Path("{id}")
  public Response delete(@PathParam("id") String id) {
    return api.write(
        204,
        null,
        () -> {
          Webhooks w = hooks();
          WosWebhookEndpointEntity e = w.require(id);
          w.delete(e);
          return Response.noContent().build();
        });
  }

  @PUT
  @Path("{any:.*}")
  public Response pu(@PathParam("any") String p) {
    return api.unsupported("PUT", "/webhook_endpoints/" + p);
  }

  @GET
  @Path("{any:.+/.+}")
  public Response g(@PathParam("any") String p) {
    return api.unsupported("GET", "/webhook_endpoints/" + p);
  }

  @POST
  @Path("{any:.+}")
  public Response po(@PathParam("any") String p) {
    return api.unsupported("POST", "/webhook_endpoints/" + p);
  }
}
