package io.phasetwo.keycloak.workos.broker;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.migration.ConnectionImport;
import io.phasetwo.keycloak.workos.core.migration.SsoTracker;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import org.keycloak.broker.oidc.OIDCIdentityProvider;
import org.keycloak.broker.oidc.OIDCIdentityProviderConfig;
import org.keycloak.broker.provider.AuthenticationRequest;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.events.EventBuilder;
import org.keycloak.http.simple.SimpleHttpRequest;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * An OIDC connection migrated from WorkOS ({@code workos-oidc}, migration plan Phase 5): Keycloak's
 * OIDC provider whose authorization and token requests use the redirect URI the IdP has registered
 * ({@code legacyRedirectUri}) when this environment serves its host, or else the new URL on the SSO
 * host that the IdP admin adds (D-80). The IdP redirects there; {@code /sso/oidc/callback/{key}}
 * hands the request to this provider's endpoint.
 */
public class WorkOSOidcIdentityProvider extends OIDCIdentityProvider {
  public WorkOSOidcIdentityProvider(KeycloakSession session, OIDCIdentityProviderConfig config) {
    super(session, config);
  }

  String legacyRedirectUri() {
    String v = getConfig().getConfig().get(ConnectionImport.LEGACY_REDIRECT_URI);
    return v == null || v.isBlank() ? null : v.trim();
  }

  /** The redirect URI requests name (D-80), or null for the broker URL. */
  String redirectUri() {
    return LegacySso.requestUrl(
        session, session.getContext().getRealm(), getConfig(), legacyRedirectUri());
  }

  /**
   * After the token request succeeded and the ID token checked out: a token request naming the new
   * URL on the SSO host shows the IdP accepts it, so the SSO tracker marks the connection verified
   * (as a signed SAML response addressed to it does; the tracker ignores any other URL).
   */
  @Override
  public BrokeredIdentityContext getFederatedIdentity(String response) {
    BrokeredIdentityContext id = super.getFederatedIdentity(response);
    String named = redirectUri();
    if (named != null) {
      URI u = URI.create(named);
      RealmModel realm = session.getContext().getRealm();
      IdentityProviderModel idp = session.identityProviders().getByAlias(getConfig().getAlias());
      if (idp != null)
        new SsoTracker(new Ctx(session, realm)).signInArrived(idp, u.getHost(), u.getRawPath());
    }
    return id;
  }

  @Override
  public Response performLogin(AuthenticationRequest request) {
    String legacy = redirectUri();
    if (legacy == null) return super.performLogin(request);
    return super.performLogin(
        new AuthenticationRequest(
            request.getSession(),
            request.getRealm(),
            request.getAuthenticationSession(),
            request.getHttpRequest(),
            request.getUriInfo(),
            request.getState(),
            legacy));
  }

  @Override
  public Object callback(RealmModel realm, AuthenticationCallback callback, EventBuilder event) {
    return new LegacyEndpoint(callback, realm, event, this);
  }

  /** KC 26.8: {@code OIDCIdentityProvider.OIDCEndpoint}; the token request names the legacy URI. */
  protected static class LegacyEndpoint extends OIDCEndpoint {
    private final WorkOSOidcIdentityProvider owner;

    public LegacyEndpoint(
        AuthenticationCallback callback,
        RealmModel realm,
        EventBuilder event,
        WorkOSOidcIdentityProvider provider) {
      super(callback, realm, event, provider);
      this.owner = provider;
    }

    @Override
    public SimpleHttpRequest generateTokenRequest(String authorizationCode) {
      SimpleHttpRequest r = super.generateTokenRequest(authorizationCode);
      String legacy = owner.redirectUri();
      return legacy == null ? r : r.param(OAUTH2_PARAMETER_REDIRECT_URI, legacy);
    }
  }
}
