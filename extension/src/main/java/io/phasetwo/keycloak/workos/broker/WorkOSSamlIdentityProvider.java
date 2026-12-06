package io.phasetwo.keycloak.workos.broker;

import io.phasetwo.keycloak.workos.core.migration.ConnectionImport;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.keycloak.broker.provider.AuthenticationRequest;
import org.keycloak.broker.saml.SAMLIdentityProvider;
import org.keycloak.broker.saml.SAMLIdentityProviderConfig;
import org.keycloak.events.EventBuilder;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.saml.validators.DestinationValidator;
import org.keycloak.services.Urls;

/**
 * A SAML connection migrated from WorkOS ({@code workos-saml}, migration plan Phase 5): Keycloak's
 * SAML provider that also answers on the connection's WorkOS ACS URL. Its AuthnRequests and SP
 * metadata name that URL, so an IdP that checks the requested ACS URL (Entra) sees the one it has
 * registered, and responses addressed to it are accepted ({@link WorkOSSamlEndpoint}). Without a
 * {@code legacyAcsUrl} it behaves as Keycloak's own.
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

  @Override
  public Object callback(RealmModel realm, AuthenticationCallback callback, EventBuilder event) {
    return new WorkOSSamlEndpoint(session, this, getConfig(), callback, validator);
  }

  /** The AuthnRequest names the WorkOS ACS URL the IdP has registered. */
  @Override
  public Response performLogin(AuthenticationRequest request) {
    String legacy = legacyAcsUrl();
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

  /**
   * SP metadata naming the WorkOS ACS URL. Signed metadata (Keycloak's {@code signSpMetadata}) is
   * left as Keycloak makes it: rewriting it would break the signature.
   */
  @Override
  public Response export(UriInfo uriInfo, RealmModel realm, String format) {
    Response r = super.export(uriInfo, realm, format);
    String legacy = legacyAcsUrl();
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
