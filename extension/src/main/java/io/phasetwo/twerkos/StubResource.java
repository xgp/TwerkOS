package io.phasetwo.twerkos;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.util.Map;
import org.keycloak.models.KeycloakSession;

public class StubResource {
  private final KeycloakSession session;
  public StubResource(KeycloakSession session) { this.session = session; }

  @POST @Path("{any:.*}") @Produces(MediaType.APPLICATION_JSON)
  public Response post(@PathParam("any") String any, @Context HttpHeaders headers, @Context UriInfo info) { return any(any, headers, info); }

  @GET @Path("{any:.*}") @Produces(MediaType.APPLICATION_JSON)
  public Response any(@PathParam("any") String any, @Context HttpHeaders headers, @Context UriInfo info) {
    return Response.ok(Map.of(
        "realm", session.getContext().getRealm().getName(),
        "path", any,
        "host", String.valueOf(info.getRequestUri().getHost()),
        "issuerBase", session.getContext().getUri().getBaseUri().toString())).build();
  }
}
