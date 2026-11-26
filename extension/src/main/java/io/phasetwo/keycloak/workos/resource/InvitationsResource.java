package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Invitations;
import io.phasetwo.keycloak.workos.core.Keyset;
import io.phasetwo.keycloak.workos.util.WorkOSException;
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
import java.util.Map;

/** /user_management/invitations (NS-09). */
public class InvitationsResource {
  private final Api api;

  InvitationsResource(Api api) {
    this.api = api;
  }

  private Invitations inv() {
    return new Invitations(api.ctx);
  }

  @POST
  @Path("")
  @Consumes(MediaType.WILDCARD)
  public Response send(String raw) {
    return api.write(201, raw, () -> inv().send(api.body(raw)));
  }

  @GET
  @Path("")
  public Response list(
      @QueryParam("email") String email,
      @QueryParam("organization_id") String orgId,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () -> {
          // this list answers a bad limit in User Management's error shape (captured)
          if (limit != null)
            try {
              if (Integer.parseInt(limit.trim()) < 1) throw new NumberFormatException();
            } catch (NumberFormatException e) {
              throw WorkOSException.invalidParameters(
                  "limit_required", "limit must not be less than 1");
            }
          Invitations i = inv();
          var org = orgId == null ? null : new Directory(api.ctx).requireOrg(orgId);
          if (org != null)
            new io.phasetwo.keycloak.workos.core.Reconcile(api.ctx)
                .invitations(org); // adopt and settle what Phase Two did meanwhile (NS-10)
          return Keyset.page(i.source(email, org), i::json, limit, before, after, order);
        });
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    return api.read(
        () -> {
          Invitations i = inv();
          return i.json(i.require(id));
        });
  }

  @GET
  @Path("by_token/{token}")
  public Response byToken(@PathParam("token") String token) {
    return api.read(
        () -> {
          Map<String, Object> invitation = inv().jsonByToken(token);
          if (invitation == null) throw WorkOSException.notFound("Invite", token);
          return invitation;
        });
  }

  @POST
  @Path("{id}/accept")
  @Consumes(MediaType.WILDCARD)
  public Response accept(@PathParam("id") String id) {
    return api.write(200, null, () -> inv().accept(id));
  }

  @POST
  @Path("{id}/revoke")
  @Consumes(MediaType.WILDCARD)
  public Response revoke(@PathParam("id") String id) {
    return api.write(200, null, () -> inv().revoke(id));
  }

  @POST
  @Path("{id}/resend")
  @Consumes(MediaType.WILDCARD)
  public Response resend(@PathParam("id") String id) {
    return api.write(200, null, () -> inv().resend(id));
  }

  @PUT
  @Path("{any:.*}")
  public Response pu(@PathParam("any") String p) {
    return api.unsupported("PUT", "/user_management/invitations/" + p);
  }

  @PATCH
  @Path("{any:.*}")
  public Response pa(@PathParam("any") String p) {
    return api.unsupported("PATCH", "/user_management/invitations/" + p);
  }

  @DELETE
  @Path("{any:.*}")
  public Response d(@PathParam("any") String p) {
    return api.unsupported("DELETE", "/user_management/invitations/" + p);
  }
}
