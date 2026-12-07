package io.phasetwo.keycloak.workos.broker;

import io.phasetwo.keycloak.workos.core.migration.ConnectionImport;
import io.phasetwo.keycloak.workos.core.migration.SpKeys;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.keycloak.broker.provider.AuthenticationRequest;
import org.keycloak.broker.saml.SAMLIdentityProvider;
import org.keycloak.broker.saml.SAMLIdentityProviderConfig;
import org.keycloak.crypto.KeyWrapper;
import org.keycloak.events.EventBuilder;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.saml.validators.DestinationValidator;
import org.keycloak.services.Urls;

/**
 * A SAML connection migrated from WorkOS ({@code workos-saml}, migration plan Phase 5): Keycloak's
 * SAML provider that also answers on the connection's WorkOS ACS URL. Its AuthnRequests and SP
 * metadata name that URL, so an IdP that checks the requested ACS URL (Entra) sees the one it has
 * registered, and responses addressed to it are accepted ({@link WorkOSSamlEndpoint}). Without a
 * {@code legacyAcsUrl} it behaves as Keycloak's own.
 *
 * <p>A connection whose SP signing key pair was imported ({@link SpKeys#SIGNING_KID}) signs its
 * AuthnRequests and logout requests with that key and publishes its certificate in SP metadata
 * (D-79): Keycloak's own code runs with a session whose active RSA signing key is the imported one
 * ({@link SpSigningKey}).
 */
public class WorkOSSamlIdentityProvider extends SAMLIdentityProvider {
  private final DestinationValidator validator;

  public WorkOSSamlIdentityProvider(
      KeycloakSession session, SAMLIdentityProviderConfig config, DestinationValidator validator) {
    super(session, config, validator);
    this.validator = validator;
  }

  String legacyAcsUrl() {
    String v = getConfig().getConfig().get(ConnectionImport.LEGACY_ACS_URL);
    return v == null || v.isBlank() ? null : v.trim();
  }

  /** The ACS URL requests and metadata name (D-80), or null for the broker URL. */
  String acsUrl(RealmModel realm) {
    return LegacySso.requestUrl(session, realm, getConfig(), legacyAcsUrl());
  }

  @Override
  public Object callback(RealmModel realm, AuthenticationCallback callback, EventBuilder event) {
    return new WorkOSSamlEndpoint(session, this, getConfig(), callback, validator);
  }

  /** The imported SP signing key, or null. */
  private KeyWrapper signingKey(KeycloakSession s, RealmModel realm) {
    return SpSigningKey.find(s, realm, getConfig().getConfig().get(SpKeys.SIGNING_KID));
  }

  /** {@code s}, signing with the imported key when there is one. */
  private KeycloakSession signing(KeycloakSession s, RealmModel realm) {
    KeyWrapper key = signingKey(s, realm);
    return key == null ? s : SpSigningKey.session(s, key);
  }

  /** Keycloak's provider on the signing session, for the calls that use the provider's session. */
  private SAMLIdentityProvider signer(RealmModel realm) {
    KeyWrapper key = signingKey(session, realm);
    return key == null
        ? null
        : new SAMLIdentityProvider(SpSigningKey.session(session, key), getConfig(), validator);
  }

  /** The AuthnRequest names the ACS URL the IdP has registered or adds (D-80). */
  @Override
  public Response performLogin(AuthenticationRequest request) {
    SAMLIdentityProvider signer = signer(request.getRealm());
    String legacy = acsUrl(request.getRealm());
    if (legacy == null)
      return signer == null ? super.performLogin(request) : signer.performLogin(request);
    AuthenticationRequest named =
        new AuthenticationRequest(
            request.getSession(),
            request.getRealm(),
            request.getAuthenticationSession(),
            request.getHttpRequest(),
            request.getUriInfo(),
            request.getState(),
            legacy);
    return signer == null ? super.performLogin(named) : signer.performLogin(named);
  }

  @Override
  public void backchannelLogout(
      KeycloakSession s, UserSessionModel userSession, UriInfo uriInfo, RealmModel realm) {
    super.backchannelLogout(signing(s, realm), userSession, uriInfo, realm);
  }

  @Override
  public Response keycloakInitiatedBrowserLogout(
      KeycloakSession s, UserSessionModel userSession, UriInfo uriInfo, RealmModel realm) {
    return super.keycloakInitiatedBrowserLogout(signing(s, realm), userSession, uriInfo, realm);
  }

  /**
   * SP metadata naming the WorkOS ACS URL. Signed metadata (Keycloak's {@code signSpMetadata}) is
   * left as Keycloak makes it: rewriting it would break the signature.
   */
  @Override
  public Response export(UriInfo uriInfo, RealmModel realm, String format) {
    SAMLIdentityProvider signer = signer(realm);
    Response r =
        signer == null
            ? super.export(uriInfo, realm, format)
            : signer.export(uriInfo, realm, format);
    String legacy = acsUrl(realm);
    if (legacy == null || getConfig().isSignSpMetadata() || !(r.getEntity() instanceof String xml))
      return r;
    String broker =
        Urls.identityProviderAuthnResponse(
                uriInfo.getBaseUri(), getConfig().getAlias(), realm.getName())
            .toString();
    return Response.ok(
            xml.replace("Location=\"" + broker + "\"", "Location=\"" + legacy + "\""),
            MediaType.APPLICATION_XML_TYPE)
        .build();
  }
}
