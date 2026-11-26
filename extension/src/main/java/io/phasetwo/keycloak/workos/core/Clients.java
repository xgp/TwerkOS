package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import java.util.Arrays;
import java.util.List;
import org.keycloak.models.ClientModel;

/**
 * A WorkOS application ("client ID") is a Keycloak client in the environment's realm whose clientId
 * is the WorkOS client ID and which carries attribute {@code workos.application=true}.
 *
 * <p>Its Keycloak redirect URIs hold only the bridge callback. The application's own URIs are
 * attributes: {@code workos.redirect_uris}, {@code workos.logout_redirect_uris} (JSON arrays, exact
 * match) and {@code workos.initiate_login_uri} (the app's sign-in endpoint).
 */
public final class Clients {
  public static final String APP_ATTR = "workos.application";
  public static final String REDIRECT_URIS_ATTR = "workos.redirect_uris";
  public static final String LOGOUT_URIS_ATTR = "workos.logout_redirect_uris";
  public static final String INITIATE_LOGIN_ATTR = "workos.initiate_login_uri";

  private final Ctx ctx;

  public Clients(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The application in this environment, or null. Clients of other realms are never visible. */
  public ClientModel find(String clientId) {
    if (clientId == null || clientId.isBlank()) return null;
    ClientModel c = ctx.session.clients().getClientByClientId(ctx.realm, clientId);
    return c != null && c.isEnabled() && "true".equals(c.getAttribute(APP_ATTR)) ? c : null;
  }

  public List<String> redirectUris(ClientModel c) {
    return list(c.getAttribute(REDIRECT_URIS_ATTR));
  }

  public List<String> logoutUris(ClientModel c) {
    return list(c.getAttribute(LOGOUT_URIS_ATTR));
  }

  public String initiateLoginUri(ClientModel c) {
    return c.getAttribute(INITIATE_LOGIN_ATTR);
  }

  public boolean redirectAllowed(ClientModel c, String uri) {
    return uri != null && redirectUris(c).contains(uri);
  }

  public boolean logoutAllowed(ClientModel c, String uri) {
    return uri != null && logoutUris(c).contains(uri);
  }

  private static List<String> list(String json) {
    if (json == null || json.isBlank()) return List.of();
    try {
      return Arrays.asList(Json.MAPPER.readValue(json, String[].class));
    } catch (Exception e) {
      return List.of();
    }
  }
}
