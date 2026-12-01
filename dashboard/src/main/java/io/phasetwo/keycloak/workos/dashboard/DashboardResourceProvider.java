package io.phasetwo.keycloak.workos.dashboard;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.headers.SecurityHeadersProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.theme.Theme;

/**
 * The admin UI's files, from the login-type theme {@code twerkos-dashboard}: {@code index.html} for
 * the root and every client-side route, {@code assets/…} as stored, and {@code env.json}.
 *
 * <p>Public and unauthenticated: the files hold no data; the SPA signs in through the admin realm
 * and every API call is checked by the dashboard API. Served only on the admin realm and only on a
 * hostname that is not an environment's (owner decision 2026-12-01), 404 otherwise.
 *
 * <p>Keycloak's security-headers filter would replace the response's Content-Security-Policy with the
 * realm's default, so it is skipped here and every header is set explicitly (step 0, check 2).
 */
@JBossLog
public class DashboardResourceProvider implements RealmResourceProvider {
  static final String HOSTNAME_ATTRIBUTE = "_providerConfig.workos.hostname";
  static final String CSP =
      "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; "
          + "frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'";
  private static final Map<String, String> TYPES =
      Map.of(
          "js", "text/javascript",
          "css", "text/css",
          "svg", "image/svg+xml",
          "png", "image/png",
          "ico", "image/x-icon",
          "woff2", "font/woff2",
          "json", "application/json");

  private final KeycloakSession session;

  public DashboardResourceProvider(KeycloakSession session) {
    this.session = session;
  }

  @Override
  public Object getResource() {
    return this;
  }

  @Override
  public void close() {}

  @GET
  @Produces(MediaType.TEXT_HTML)
  public Response index() throws IOException {
    return file("index.html");
  }

  @GET
  @Path("{path:.+}") // regex @Paths are unreliable under RESTEasy Reactive: route by hand
  public Response router(@PathParam("path") String path) throws IOException {
    if ("env.json".equals(path)) return env();
    if (path.startsWith("assets/")) return file(path);
    return file("index.html"); // SPA fallback: client-side routes
  }

  /** What the SPA needs to sign in, as the browser sees this server. */
  private Response env() {
    requireServed();
    URI base = session.getContext().getUri().getBaseUri();
    String auth =
        base.toString().endsWith("/")
            ? base.toString().substring(0, base.toString().length() - 1)
            : base.toString();
    Map<String, String> env = new LinkedHashMap<>();
    env.put("authServerUrl", auth);
    env.put("realm", session.getContext().getRealm().getName());
    env.put("clientId", DashboardResourceProviderFactory.CLIENT_ID);
    // the team's name (dashboard spec §15): the admin realm's display name, or its name
    RealmModel realm = session.getContext().getRealm();
    String team = realm.getDisplayName();
    env.put("teamName", team == null || team.isBlank() ? realm.getName() : team);
    return headers(Response.ok(env, MediaType.APPLICATION_JSON_TYPE), false).build();
  }

  private Response file(String path) throws IOException {
    requireServed();
    if (path.contains("..") || path.contains("\\") || path.contains("//"))
      throw new NotFoundException();
    Theme theme =
        session.theme().getTheme(DashboardResourceProviderFactory.THEME, Theme.Type.LOGIN);
    InputStream in = theme == null ? null : theme.getResourceAsStream(path);
    if (in == null) throw new NotFoundException();
    String ext = path.substring(path.lastIndexOf('.') + 1);
    String type =
        "html".equals(ext)
            ? "text/html; charset=utf-8"
            : TYPES.getOrDefault(ext, "application/octet-stream");
    return headers(Response.ok(in, type), path.startsWith("assets/")).build();
  }

  private Response.ResponseBuilder headers(Response.ResponseBuilder r, boolean immutable) {
    SecurityHeadersProvider sh = session.getProvider(SecurityHeadersProvider.class);
    if (sh != null) sh.options().skipHeaders();
    return r.header("Content-Security-Policy", CSP)
        .header("X-Content-Type-Options", "nosniff")
        .header("Referrer-Policy", "no-referrer")
        .header("X-Frame-Options", "DENY")
        .header("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
        .header("X-Robots-Tag", "none")
        .header("Cache-Control", immutable ? "public, max-age=31536000, immutable" : "no-store");
  }

  /** 404 unless this is the admin realm on a hostname no environment is bound to. */
  private void requireServed() {
    RealmModel realm = session.getContext().getRealm();
    if (!Config.getAdminRealm().equals(realm.getName())) throw new NotFoundException();
    String host = session.getContext().getUri().getBaseUri().getHost();
    boolean environmentHost =
        host != null
            && session
                .realms()
                .getRealmsStream()
                .anyMatch(r -> host.equalsIgnoreCase(r.getAttribute(HOSTNAME_ATTRIBUTE)));
    if (environmentHost) throw new NotFoundException();
  }
}
