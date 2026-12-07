package io.phasetwo.keycloak.workos.broker;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Hostnames;
import io.phasetwo.keycloak.workos.core.migration.ConnectionImport;
import io.phasetwo.keycloak.workos.core.migration.SsoTracker;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.keycloak.broker.provider.IdentityProvider;
import org.keycloak.broker.provider.IdentityProviderFactory;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * WorkOS's SSO URLs of migrated connections ({@code /sso/saml/acs/{key}}, {@code
 * /sso/saml/metadata/{key}}, {@code /sso/oidc/callback/{key}}; migration plan Phase 5, D-72, D-75).
 * The key is the connection's external key, the last segment of its WorkOS URL.
 *
 * <p>The broker needs the browser's authentication-session cookie, which Keycloak scopes to {@code
 * /realms/{realm}/} on the environment's own host; a browser does not send it to {@code /sso/...}.
 * So these URLs hand the browser on to the provider's broker endpoint on that host: the SAML
 * response is re-posted by an auto-submitting form (as Keycloak's own SAML pages do), the OIDC
 * callback is redirected with its query. The {@code workos-saml} endpoint then accepts the WorkOS
 * URL as the response's destination ({@link WorkOSSamlEndpoint}).
 */
public final class LegacySso {
  private LegacySso() {}

  /** The migrated provider of this kind whose external key is {@code key}, enabled or not. */
  public static IdentityProviderModel byKey(Ctx ctx, String key, String providerId) {
    if (key == null || key.isBlank()) return null;
    return new Directory(ctx)
        .allIdps()
        .filter(i -> providerId.equals(i.getProviderId()))
        .filter(i -> key.equals(i.getConfig().get(ConnectionImport.EXTERNAL_KEY)))
        .findFirst()
        .orElse(null);
  }

  /**
   * The SSO URL a migrated connection's requests name (D-80): the URL the IdP has registered ({@code
   * legacy}) when this environment serves its host (a customer domain that moves with DNS);
   * otherwise the new URL on the SSO host, which the IdP admin adds ({@link SsoTracker#newUrl}). A
   * URL on WorkOS's own host is never named: the IdP would send the browser back to WorkOS.
   */
  public static String requestUrl(
      KeycloakSession session, RealmModel realm, IdentityProviderModel idp, String legacy) {
    if (legacy == null || legacy.isBlank()) return null;
    try {
      if (Hostnames.serves(realm, URI.create(legacy.trim()).getHost())) return legacy.trim();
    } catch (IllegalArgumentException e) {
      // not a URL: fall through to the new one
    }
    return new SsoTracker(new Ctx(session, realm)).newUrl(idp);
  }

  /** WorkOS's error envelope for an unknown connection. */
  public static Response notFound(String key) {
    return Response.status(404)
        .type(MediaType.APPLICATION_JSON_TYPE)
        .entity(
            Json.write(
                Json.obj()
                    .with("message", "Connection not found: '" + key + "'.")
                    .with("code", "entity_not_found")))
        .build();
  }

  /** The provider's broker endpoint on the environment's own host. */
  public static String brokerEndpoint(Ctx ctx, IdentityProviderModel idp) {
    return ctx.realmUrl() + "/broker/" + idp.getAlias() + "/endpoint";
  }

  private static String html(String s) {
    return s == null
        ? ""
        : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
  }

  /** Re-posts a SAML response (or request) to the broker endpoint, with the browser's cookies. */
  public static Response samlRepost(
      Ctx ctx, IdentityProviderModel idp, Map<String, String> fields) {
    StringBuilder inputs = new StringBuilder();
    fields.forEach(
        (k, v) -> {
          if (v != null)
            inputs
                .append("<input type=\"hidden\" name=\"")
                .append(html(k))
                .append("\" value=\"")
                .append(html(v))
                .append("\"/>");
        });
    String page =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Signing in</title></head>"
            + "<body onload=\"document.forms[0].submit()\">"
            + "<form method=\"post\" action=\""
            + html(brokerEndpoint(ctx, idp))
            + "\">"
            + inputs
            + "<noscript><button type=\"submit\">Continue</button></noscript></form></body></html>";
    return Response.ok(page, MediaType.TEXT_HTML_TYPE.withCharset("utf-8"))
        .header("Cache-Control", "no-store")
        .header(
            "Content-Security-Policy",
            "default-src 'none'; script-src 'unsafe-inline'; form-action "
                + ctx.origin()
                + "; base-uri 'none'")
        .header("Referrer-Policy", "no-referrer")
        .build();
  }

  /** Redirects an OIDC callback, with its query, to the broker endpoint. */
  public static Response oidcRedirect(
      Ctx ctx, IdentityProviderModel idp, MultivaluedMap<String, String> query) {
    StringBuilder q = new StringBuilder();
    query.forEach(
        (k, vs) ->
            vs.forEach(
                v ->
                    q.append(q.length() == 0 ? '?' : '&')
                        .append(URLEncoder.encode(k, StandardCharsets.UTF_8))
                        .append('=')
                        .append(URLEncoder.encode(v, StandardCharsets.UTF_8))));
    return Response.seeOther(URI.create(brokerEndpoint(ctx, idp) + q))
        .header("Cache-Control", "no-store")
        .build();
  }

  /** SP metadata naming the WorkOS ACS URL. */
  public static Response metadata(KeycloakSession session, IdentityProviderModel idp) {
    var f =
        (IdentityProviderFactory<?>)
            session
                .getKeycloakSessionFactory()
                .getProviderFactory(IdentityProvider.class, idp.getProviderId());
    var p = (WorkOSSamlIdentityProvider) f.create(session, idp);
    return p.export(session.getContext().getUri(), session.getContext().getRealm(), null);
  }
}
