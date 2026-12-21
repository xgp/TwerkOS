package io.phasetwo.keycloak.workos.broker;

import io.phasetwo.keycloak.workos.core.Clients;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Hosted;
import io.phasetwo.keycloak.workos.core.migration.ConnectionImport;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthRequestEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import jakarta.ws.rs.core.Response;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.broker.provider.UserAuthenticationIdentityProvider;
import org.keycloak.broker.saml.SAMLEndpoint;
import org.keycloak.broker.saml.SAMLIdentityProvider;
import org.keycloak.broker.saml.SAMLIdentityProviderConfig;
import org.keycloak.common.VerificationException;
import org.keycloak.common.util.Time;
import org.keycloak.dom.saml.v2.assertion.AssertionType;
import org.keycloak.dom.saml.v2.protocol.ResponseType;
import org.keycloak.dom.saml.v2.protocol.StatusResponseType;
import org.keycloak.events.Details;
import org.keycloak.events.Errors;
import org.keycloak.events.EventType;
import org.keycloak.models.ClientModel;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;
import org.keycloak.saml.common.constants.GeneralConstants;
import org.keycloak.saml.processing.core.saml.v2.common.SAMLDocumentHolder;
import org.keycloak.saml.validators.DestinationValidator;
import org.keycloak.services.ErrorPage;
import org.keycloak.services.Urls;
import org.keycloak.services.managers.AuthenticationSessionManager;
import org.keycloak.services.messages.Messages;
import org.keycloak.sessions.AuthenticationSessionModel;
import org.keycloak.sessions.RootAuthenticationSessionModel;

/**
 * The broker endpoint of a {@code workos-saml} provider: Keycloak's own, except that a POSTed
 * response whose {@code Destination} is the connection's WorkOS ACS URL ({@code legacyAcsUrl}) is
 * accepted as well as one addressed to the broker URL (D-72), and an unsolicited response
 * (IdP-initiated sign-in: no InResponseTo, no broker RelayState) signs in to the environment's
 * application as WorkOS does (D-135). Every check of the response (signature, destination,
 * InResponseTo, issuer, conditions, audience, recipient) is Keycloak's, unchanged.
 */
public class WorkOSSamlEndpoint extends SAMLEndpoint {
  /** Single-use keys of accepted unsolicited assertions: {@code prefix + realm id + alias + ID}. */
  static final String REPLAY_KEY = "workos.saml.unsolicited.";

  private final Unsolicited unsolicited;

  public WorkOSSamlEndpoint(
      KeycloakSession session,
      SAMLIdentityProvider provider,
      SAMLIdentityProviderConfig config,
      UserAuthenticationIdentityProvider.AuthenticationCallback callback,
      DestinationValidator destinationValidator) {
    this(session, provider, config, new Unsolicited(callback, session), destinationValidator);
  }

  private WorkOSSamlEndpoint(
      KeycloakSession session,
      SAMLIdentityProvider provider,
      SAMLIdentityProviderConfig config,
      Unsolicited unsolicited,
      DestinationValidator destinationValidator) {
    super(session, provider, config, unsolicited, destinationValidator);
    this.unsolicited = unsolicited;
  }

  /**
   * Keycloak's broker callback, except that the authentication session of an unsolicited response
   * is the one this endpoint made (the browser has no cookie for it yet), and that such a response's
   * assertion is accepted once: there is no AuthnRequest whose ID binds it to this browser.
   */
  static final class Unsolicited
      implements UserAuthenticationIdentityProvider.AuthenticationCallback {
    private final UserAuthenticationIdentityProvider.AuthenticationCallback delegate;
    private final KeycloakSession session;
    private String marker;
    private AuthenticationSessionModel authSession;

    Unsolicited(
        UserAuthenticationIdentityProvider.AuthenticationCallback delegate,
        KeycloakSession session) {
      this.delegate = delegate;
      this.session = session;
    }

    @Override
    public AuthenticationSessionModel getAndVerifyAuthenticationSession(String encodedCode) {
      if (marker != null && marker.equals(encodedCode)) return authSession;
      return delegate.getAndVerifyAuthenticationSession(encodedCode);
    }

    @Override
    public Response authenticated(BrokeredIdentityContext context) {
      if (authSession != null && context.getAuthenticationSession() == authSession) {
        AssertionType a = (AssertionType) context.getContextData().get(SAML_ASSERTION);
        long lifespan = 300;
        if (a != null && a.getConditions() != null && a.getConditions().getNotOnOrAfter() != null)
          lifespan =
              Math.max(
                  60,
                  a.getConditions().getNotOnOrAfter().toGregorianCalendar().getTimeInMillis() / 1000
                      - Time.currentTime()
                      + 60);
        String key =
            REPLAY_KEY
                + session.getContext().getRealm().getId()
                + "."
                + context.getIdpConfig().getAlias()
                + "."
                + (a == null ? "" : a.getID());
        if (a == null
            || a.getID() == null
            || !session.singleUseObjects().putIfAbsent(key, Math.min(lifespan, 24 * 3600))) {
          org.jboss.logging.Logger.getLogger(WorkOSSamlEndpoint.class)
              .warnf(
                  "Unsolicited SAML assertion %s of %s refused: already used",
                  a == null ? null : a.getID(), context.getIdpConfig().getAlias());
          return ErrorPage.error(
              session, authSession, Response.Status.BAD_REQUEST, Messages.INVALID_REQUEST);
        }
        new Hosted(new Ctx(session, session.getContext().getRealm())).replaceBrowserSession();
      }
      return delegate.authenticated(context);
    }

    @Override
    public Response cancelled(IdentityProviderModel idpConfig) {
      return delegate.cancelled(idpConfig);
    }

    @Override
    public Response retryLogin(
        org.keycloak.broker.provider.UserAuthenticationIdentityProvider<?> identityProvider,
        AuthenticationSessionModel authSession) {
      return delegate.retryLogin(identityProvider, authSession);
    }

    @Override
    public Response error(IdentityProviderModel idpConfig, String eventError, String message) {
      return delegate.error(idpConfig, eventError, message);
    }
  }

  /**
   * An unsolicited response's authentication session (D-135): an OIDC authorization of the
   * application with the bridge's callback, the SSO request's id as its state and its PKCE
   * challenge, as {@code /sso/authorize} starts one. The broker then runs the connection's first
   * broker login flow as for any sign-in, and the bridge issues the SSO code.
   */
  private AuthenticationSessionModel authSession(Ctx ctx, WosAuthRequestEntity r) {
    ClientModel client = new Clients(ctx).find(r.getClientId());
    RootAuthenticationSessionModel root =
        new AuthenticationSessionManager(session).createAuthenticationSession(realm, true);
    AuthenticationSessionModel as = root.createAuthenticationSession(client);
    as.setProtocol(OIDCLoginProtocol.LOGIN_PROTOCOL);
    as.setRedirectUri(ctx.bridgeCallback());
    as.setAction(AuthenticationSessionModel.Action.AUTHENTICATE.name());
    as.setClientNote(OIDCLoginProtocol.RESPONSE_TYPE_PARAM, "code");
    as.setClientNote(OIDCLoginProtocol.REDIRECT_URI_PARAM, ctx.bridgeCallback());
    as.setClientNote(
        OIDCLoginProtocol.ISSUER,
        Urls.realmIssuer(session.getContext().getUri().getBaseUri(), realm.getName()));
    as.setClientNote(OIDCLoginProtocol.SCOPE_PARAM, "openid");
    as.setClientNote(OIDCLoginProtocol.STATE_PARAM, r.getId());
    as.setClientNote(OIDCLoginProtocol.CODE_CHALLENGE_PARAM, Ids.s256(r.getKcVerifier()));
    as.setClientNote(OIDCLoginProtocol.CODE_CHALLENGE_METHOD_PARAM, "S256");
    return as;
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
    /**
     * An unsolicited response (no InResponseTo, a RelayState that is empty or WorkOS's URL
     * parameters) signs in as WorkOS routes it ({@link Hosted#unsolicited}); Keycloak's own code
     * then validates it as any response, through an authentication session made here.
     */
    @Override
    protected Response handleLoginResponse(
        String samlResponse,
        SAMLDocumentHolder holder,
        ResponseType responseType,
        String relayState,
        String clientId) {
      if ((clientId != null && !clientId.isBlank())
          || responseType.getInResponseTo() != null
          || !Hosted.isWorkOSRelayState(relayState))
        return super.handleLoginResponse(samlResponse, holder, responseType, relayState, clientId);
      IdentityProviderModel idp = session.identityProviders().getByAlias(config.getAlias());
      Ctx ctx = new Ctx(session, realm);
      Hosted.Unsolicited u = idp == null ? null : new Hosted(ctx).unsolicited(idp, relayState);
      if (u != null && u.response() != null && u.response().getStatus() < 400)
        return u.response(); // the application's sign-in endpoint starts the sign-in
      if (u == null || u.response() != null) {
        event.event(EventType.LOGIN);
        event.detail(Details.REASON, "unsolicited SAML response not accepted");
        event.error(Errors.INVALID_SAML_RESPONSE);
        return u == null
            ? ErrorPage.error(
                session,
                null,
                Response.Status.BAD_REQUEST,
                Messages.IDENTITY_PROVIDER_UNEXPECTED_ERROR)
            : u.response();
      }
      // KC 26.8: SAMLEndpoint.Binding.handleLoginResponse takes its authentication session from
      // callback.getAndVerifyAuthenticationSession(relayState) when relayState is not blank and
      // there is no clientId; the marker makes the Unsolicited callback return the session made
      // here. Re-read on a Keycloak upgrade (IdpInitiatedSsoTest fails if this changes).
      unsolicited.authSession = authSession(ctx, u.request());
      unsolicited.marker = Ids.secret(24);
      return super.handleLoginResponse(
          samlResponse, holder, responseType, unsolicited.marker, null);
    }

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
