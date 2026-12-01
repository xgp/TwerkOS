package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.RedirectRules;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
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
  public static final String REDIRECT_DEFAULT_ATTR = "workos.redirect_uri_default";
  public static final String LOGOUT_DEFAULT_ATTR = "workos.logout_redirect_uri_default";
  public static final String SIGNUP_URL_ATTR = "workos.signup_url";
  public static final String INVITATION_URL_ATTR = "workos.invitation_url";
  public static final String PASSWORD_RESET_URL_ATTR = "workos.password_reset_url";

  /** Keycloak's own client attributes, which the extension's issuer reads first (seconds). */
  public static final String ACCESS_TOKEN_LIFESPAN = "access.token.lifespan";

  public static final String SESSION_MAX_LIFESPAN = "client.session.max.lifespan";
  public static final String SESSION_IDLE_TIMEOUT = "client.session.idle.timeout";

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

  /** Whether wildcard URIs apply: the setting, else on in staging and off in production (§11.3). */
  public boolean wildcards() {
    String v = ctx.realm.getAttribute(WorkOS.CONFIG_REDIRECT_WILDCARDS);
    if (v != null && !v.isBlank()) return Boolean.parseBoolean(v.trim());
    return !"production".equals(ctx.realm.getAttribute(WorkOS.CONFIG_ENVIRONMENT_TYPE));
  }

  public boolean production() {
    return "production".equals(ctx.realm.getAttribute(WorkOS.CONFIG_ENVIRONMENT_TYPE));
  }

  /** A registered URI matches exactly, or by its wildcard while wildcards are on (UI-D10). */
  public boolean redirectAllowed(ClientModel c, String uri) {
    if (uri == null) return false;
    boolean w = wildcards();
    return redirectUris(c).stream().anyMatch(p -> RedirectRules.matches(p, uri, w));
  }

  public boolean logoutAllowed(ClientModel c, String uri) {
    if (uri == null) return false;
    boolean w = wildcards();
    return logoutUris(c).stream().anyMatch(p -> RedirectRules.matches(p, uri, w));
  }

  /** The default redirect URI: the one marked, else the first. */
  public String defaultRedirect(ClientModel c) {
    String d = c.getAttribute(REDIRECT_DEFAULT_ATTR);
    List<String> all = redirectUris(c);
    return d != null && all.contains(d) ? d : all.isEmpty() ? null : all.get(0);
  }

  public String defaultLogout(ClientModel c) {
    String d = c.getAttribute(LOGOUT_DEFAULT_ATTR);
    List<String> all = logoutUris(c);
    return d != null && all.contains(d) ? d : all.isEmpty() ? null : all.get(0);
  }

  /** A positive number of seconds from a Keycloak client attribute, or null. */
  public static Long seconds(ClientModel c, String attr) {
    String v = c == null ? null : c.getAttribute(attr);
    try {
      long n = v == null || v.isBlank() ? 0 : Long.parseLong(v.trim());
      return n > 0 ? n : null;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** The application's own invitation or password-reset page, or null for the environment's. */
  public String appUrl(String clientId, String attr) {
    ClientModel c = find(clientId);
    String v = c == null ? null : c.getAttribute(attr);
    return v == null || v.isBlank() ? null : v;
  }

  private static List<String> list(String json) {
    if (json == null || json.isBlank()) return List.of();
    try {
      return Arrays.asList(Json.MAPPER.readValue(json, String[].class));
    } catch (Exception e) {
      return List.of();
    }
  }

  /** Numbers for the Overview page. */
  public Map<String, Object> counts() {
    long users =
        ctx.em
            .createQuery(
                "select count(u) from UserEntity u where u.realmId = :r and u.serviceAccountClientLink is null and u.username not like :admin and u.username <> :internal",
                Long.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("admin", Directory.P2_ADMIN_PREFIX + "%")
            .setParameter("internal", Directory.INTERNAL_USER)
            .getSingleResult();
    long orgs =
        ctx.em
            .createQuery(
                "select count(o) from ExtOrganizationEntity o where o.realmId = :r", Long.class)
            .setParameter("r", ctx.realm.getId())
            .getSingleResult();
    return io.phasetwo.keycloak.workos.util.Json.obj()
        .with("users", users)
        .with("organizations", orgs);
  }
}
