package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.Clients;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Hostnames;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Set;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.services.cors.Cors;

/**
 * CORS for the WorkOS route a browser calls with {@code fetch}: {@code POST
 * /user_management/authenticate}, which authkit-js uses for the code exchange and the refresh
 * (D-136). Every other route a browser SDK reaches is a navigation.
 *
 * <p>The allowed origins are the applications' web origins ({@code cors_origins} in the operator
 * API and the admin UI). They are passed to Keycloak's {@link Cors} as a list, never through
 * {@code checkAllowedOrigins(session, client)}: that one expands {@code +} from the Keycloak client's
 * redirect URIs, which here are only the bridge callback.
 *
 * <p>The exact origin is echoed with {@code Access-Control-Allow-Credentials: true}, since
 * authkit-js sends {@code credentials: "include"} outside devMode; {@code *} is never answered.
 * Every answer to a request with an {@code Origin} says {@code Vary: Origin}.
 */
final class BrowserCors {
  static final String[] METHODS = {"POST", "OPTIONS"};

  private BrowserCors() {}

  /**
   * Answers a preflight. It has no body, so no client ID: the origin is allowed when any application
   * of the environment lists it. A disallowed origin gets a 200 with no {@code Access-Control-*}
   * header, which the browser refuses. Keycloak's builder does not check the origin of a preflight,
   * so the check is made here first.
   */
  static Response preflight(KeycloakSession session, Ctx ctx) {
    String origin = origin(session);
    if (origin != null) session.getContext().getHttpResponse().setHeader("Vary", "Origin");
    if (origin != null && served(session, ctx) && environmentOrigins(ctx).contains(origin))
      Cors.builder()
          .preflight()
          .auth()
          .allowedMethods(METHODS)
          .checkAllowedOrigins(List.of(origin))
          .add();
    return Response.ok().build();
  }

  /**
   * Adds the headers to the response of a request, success or error. The origin is checked against
   * the named application's web origins; when the request names no application of the environment
   * (an {@code invalid_client} error), against all of them, so the error is readable.
   */
  static void response(KeycloakSession session, Ctx ctx, String clientId) {
    String origin = origin(session);
    // a server's call has no Origin: its response is left as it was
    if (origin == null) return;
    session.getContext().getHttpResponse().setHeader("Vary", "Origin");
    if (!served(session, ctx)) return;
    ClientModel client = new Clients(ctx).find(clientId);
    Set<String> allowed =
        client != null ? Set.copyOf(client.getWebOrigins()) : environmentOrigins(ctx);
    // checked here: Keycloak's builder answers a disallowed origin with its own 403, which would
    // replace WorkOS's response; here the response stays and only the headers are left out
    if (!allowed.contains(origin)) return;
    Cors.builder().auth().allowedMethods(METHODS).checkAllowedOrigins(List.of(origin)).add();
  }

  /** The web origins of every application of the environment. */
  static Set<String> environmentOrigins(Ctx ctx) {
    return ctx.realm
        .getClientsStream()
        .filter(c -> c.isEnabled() && "true".equals(c.getAttribute(Clients.APP_ATTR)))
        .flatMap(c -> c.getWebOrigins().stream())
        .collect(java.util.stream.Collectors.toSet());
  }

  private static String origin(KeycloakSession session) {
    return session
        .getContext()
        .getHttpRequest()
        .getHttpHeaders()
        .getHeaderString(Cors.ORIGIN_HEADER);
  }

  private static boolean served(KeycloakSession session, Ctx ctx) {
    return Hostnames.serves(ctx.realm, session.getContext().getUri().getRequestUri().getHost());
  }
}
