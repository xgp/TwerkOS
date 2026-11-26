package io.phasetwo.twerkos.api;

import io.phasetwo.twerkos.core.Portal;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/** /portal: Admin Portal links (NS-12). */
public class PortalResource {
  private final Api api;

  PortalResource(Api api) { this.api = api; }

  @POST @Path("generate_link") @Consumes(MediaType.WILDCARD)
  public Response generate(String raw) { return api.write(201, raw, () -> new Portal(api.ctx).generate(api.body(raw))); }

  /** Opened by a browser: no API key. The token in the path is the credential, once, for five minutes. */
  @GET @Path("launch/{token}")
  public Response launch(@PathParam("token") String token) {
    try { api.requireHost(); } catch (io.phasetwo.twerkos.util.WorkOSException e) { return e.toResponse(); }
    return new Portal(api.ctx).launch(token);
  }

  @GET @Path("{any:.*}") public Response g(@PathParam("any") String p) { return api.unsupported("GET", "/portal/" + p); }
  @POST @Path("{any:.*}") public Response po(@PathParam("any") String p) { return api.unsupported("POST", "/portal/" + p); }
}
