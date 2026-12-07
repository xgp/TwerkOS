package io.phasetwo.keycloak.workos.broker;

import io.phasetwo.keycloak.workos.core.migration.ConnectionImport;
import jakarta.ws.rs.core.Response;
import org.keycloak.broker.provider.UserAuthenticationIdentityProvider;
import org.keycloak.broker.saml.SAMLEndpoint;
import org.keycloak.broker.saml.SAMLIdentityProvider;
import org.keycloak.broker.saml.SAMLIdentityProviderConfig;
import org.keycloak.common.VerificationException;
import org.keycloak.dom.saml.v2.protocol.ResponseType;
import org.keycloak.dom.saml.v2.protocol.StatusResponseType;
import org.keycloak.events.Details;
import org.keycloak.events.Errors;
import org.keycloak.events.EventType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.saml.common.constants.GeneralConstants;
import org.keycloak.saml.processing.core.saml.v2.common.SAMLDocumentHolder;
import org.keycloak.saml.validators.DestinationValidator;
import org.keycloak.services.ErrorPage;
import org.keycloak.services.Urls;
import org.keycloak.services.messages.Messages;

/**
 * The broker endpoint of a {@code workos-saml} provider: Keycloak's own, except that a POSTed
 * response whose {@code Destination} is the connection's WorkOS ACS URL ({@code legacyAcsUrl}) is
 * accepted as well as one addressed to the broker URL (D-72). Every other check (signature,
 * InResponseTo, conditions, audience, recipient) is Keycloak's, unchanged.
 */
public class WorkOSSamlEndpoint extends SAMLEndpoint {
  public WorkOSSamlEndpoint(
      KeycloakSession session,
      SAMLIdentityProvider provider,
      SAMLIdentityProviderConfig config,
      UserAuthenticationIdentityProvider.AuthenticationCallback callback,
      DestinationValidator destinationValidator) {
    super(session, provider, config, callback, destinationValidator);
  }

  @Override
  public Response postBinding(
      String samlRequest, String samlResponse, String samlArt, String relayState) {
    if (samlArt == null)
      return new LegacyPostBinding().execute(samlRequest, samlResponse, null, relayState, null);
    return super.postBinding(samlRequest, samlResponse, samlArt, relayState);
  }

  @Override
  public Response postBindingIdpInitiated(
      String samlRequest, String samlResponse, String relayState, String clientId) {
    return new LegacyPostBinding().execute(samlRequest, samlResponse, null, relayState, clientId);
  }

  /**
   * KC 26.8: {@code SAMLEndpoint.Binding.handleSamlResponse}, copied, with one change: the
   * destination may also be the provider's {@code legacyAcsUrl}. {@code DestinationValidator} has a
   * private constructor, so it cannot be subclassed instead (D-72). Re-read on a Keycloak upgrade.
   */
  protected class LegacyPostBinding extends PostBinding {
    @Override
    public Response handleSamlResponse(String samlResponse, String relayState, String clientId) {
      SAMLDocumentHolder holder = extractResponseDocument(samlResponse);
      if (holder == null) {
        event.event(EventType.IDENTITY_PROVIDER_RESPONSE);
        event.detail(Details.REASON, Errors.INVALID_SAML_DOCUMENT);
        event.error(Errors.INVALID_SAML_RESPONSE);
        return ErrorPage.error(
            session,
            null,
            Response.Status.BAD_REQUEST,
            Messages.IDENTITY_PROVIDER_INVALID_RESPONSE);
      }
      StatusResponseType statusResponse = (StatusResponseType) holder.getSamlObject();
      if (isDestinationRequired()
          && statusResponse.getDestination() == null
          && containsUnencryptedSignature(holder)) {
        event.event(EventType.IDENTITY_PROVIDER_RESPONSE);
        event.detail(Details.REASON, Errors.MISSING_REQUIRED_DESTINATION);
        event.error(Errors.INVALID_SAML_RESPONSE);
        return ErrorPage.error(
            session, null, Response.Status.BAD_REQUEST, Messages.INVALID_REQUEST);
      }
      String expected =
          (clientId != null
                  ? Urls.identityProviderAuthnResponse(
                      session.getContext().getUri().getBaseUri(),
                      config.getAlias(),
                      realm.getName(),
                      clientId)
                  : Urls.identityProviderAuthnResponse(
                      session.getContext().getUri().getBaseUri(),
                      config.getAlias(),
                      realm.getName()))
              .toString();
      String legacy = config.getConfig().get(ConnectionImport.LEGACY_ACS_URL);
      // the URL requests name (D-80): the new URL on the SSO host when the WorkOS one is not ours
      String named = LegacySso.requestUrl(session, realm, config, legacy);
      String dest = statusResponse.getDestination();
      boolean ok =
          destinationValidator.validate(expected, dest)
              || (dest != null
                  && legacy != null
                  && !legacy.isBlank()
                  && destinationValidator.validate(legacy, dest))
              || (dest != null && named != null && destinationValidator.validate(named, dest));
      if (!ok) {
        event.event(EventType.IDENTITY_PROVIDER_RESPONSE);
        event.detail(Details.REASON, Errors.INVALID_DESTINATION);
        event.error(Errors.INVALID_SAML_RESPONSE);
        return ErrorPage.error(
            session, null, Response.Status.BAD_REQUEST, Messages.INVALID_REQUEST);
      }
      if (config.isValidateSignature()) {
        try {
          verifySignature(GeneralConstants.SAML_RESPONSE_KEY, holder, samlResponse, relayState);
        } catch (VerificationException e) {
          logger.error("validation failed", e);
          event.event(EventType.IDENTITY_PROVIDER_RESPONSE);
          event.error(Errors.INVALID_SIGNATURE);
          return ErrorPage.error(
              session,
              null,
              Response.Status.BAD_REQUEST,
              Messages.IDENTITY_PROVIDER_INVALID_SIGNATURE);
        }
      }
      // a signed response addressed to the connection's new URL verifies the IdP's change (Phase 6)
      if (statusResponse instanceof ResponseType && statusResponse.getDestination() != null) {
        java.net.URI d = java.net.URI.create(statusResponse.getDestination());
        var idp = session.identityProviders().getByAlias(config.getAlias());
        if (idp != null)
          new io.phasetwo.keycloak.workos.core.migration.SsoTracker(
                  new io.phasetwo.keycloak.workos.core.Ctx(session, realm))
              .signInArrived(idp, d.getHost(), d.getRawPath());
      }
      if (statusResponse instanceof ResponseType) {
        return handleLoginResponse(
            samlResponse, holder, (ResponseType) statusResponse, relayState, clientId);
      }
      return handleLogoutResponse(holder, statusResponse, relayState);
    }
  }
}
