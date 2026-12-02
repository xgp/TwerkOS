package io.phasetwo.keycloak.workos.auth;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.OrgPolicies;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.core.Response;
import java.util.List;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.authentication.authenticators.broker.AbstractIdpAuthenticator;
import org.keycloak.authentication.authenticators.broker.util.SerializedBrokeredIdentityContext;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.events.Errors;
import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.protocol.LoginProtocol;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.sessions.AuthenticationSessionModel;

/**
 * {@code ext-workos-sso-domain-gate}: the first execution of an environment's {@code first broker
 * login} flow (D-67). An organization's connection may not create or link an account for an email
 * outside the organization's verified domains; the sign-in ends at the application with WorkOS's
 * {@code access_denied} / {@code profile_not_allowed_outside_organization}, before any account
 * exists. keycloak-orgs 0.200 refuses the same sign-in further down the flow
 * (GHSA-gvcc-4vw2-6wvr), with an error page; that check stays as it is.
 */
@JBossLog
@AutoService(AuthenticatorFactory.class)
public class SsoDomainGateAuthenticatorFactory implements AuthenticatorFactory, Authenticator {
  public static final String ID = WorkOS.SSO_DOMAIN_GATE_ID;
  static final String DESCRIPTION = "profile_not_allowed_outside_organization";

  @Override
  public void authenticate(AuthenticationFlowContext context) {
    AuthenticationSessionModel authSession = context.getAuthenticationSession();
    SerializedBrokeredIdentityContext serialized =
        SerializedBrokeredIdentityContext.readFromAuthenticationSession(
            authSession, AbstractIdpAuthenticator.BROKERED_CONTEXT_NOTE);
    if (serialized == null) {
      context.success();
      return;
    }
    BrokeredIdentityContext broker = serialized.deserialize(context.getSession(), authSession);
    IdentityProviderModel idp = broker.getIdpConfig();
    Ctx ctx = new Ctx(context.getSession(), context.getRealm());
    Directory dir = new Directory(ctx);
    OrganizationModel org = idp != null && Directory.isEnterprise(idp) ? dir.ownerOrg(idp) : null;
    if (org == null || new OrgPolicies(ctx).isDomainMember(org, broker.getEmail())) {
      context.success();
      return;
    }
    log.debugf(
        "Refusing the first sign-in through %s: the email domain is not the organization's",
        idp.getAlias());
    context.getEvent().clone().detail("reason", DESCRIPTION).error(Errors.INVALID_USER_CREDENTIALS);
    // the OAuth error response to the client's redirect URI (the hosted bridge relays it to the
    // application), as Keycloak sends for a cancelled sign-in; it removes the authentication
    // session
    LoginProtocol protocol =
        context.getSession().getProvider(LoginProtocol.class, authSession.getProtocol());
    protocol
        .setRealm(context.getRealm())
        .setHttpHeaders(context.getHttpRequest().getHttpHeaders())
        .setUriInfo(context.getUriInfo())
        .setEventBuilder(context.getEvent());
    Response response =
        protocol.sendError(authSession, LoginProtocol.Error.CONSENT_DENIED, DESCRIPTION);
    context.failureChallenge(AuthenticationFlowError.ACCESS_DENIED, response);
  }

  @Override
  public void action(AuthenticationFlowContext context) {
    authenticate(context);
  }

  @Override
  public boolean requiresUser() {
    return false;
  }

  @Override
  public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) {
    return true;
  }

  @Override
  public void setRequiredActions(KeycloakSession session, RealmModel realm, UserModel user) {}

  @Override
  public Authenticator create(KeycloakSession session) {
    return this;
  }

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public String getDisplayType() {
    return "WorkOS SSO domain gate";
  }

  @Override
  public String getHelpText() {
    return "First execution of the first broker login flow: an organization's connection may not create or link an account outside the organization's verified domains; the application gets access_denied.";
  }

  @Override
  public String getReferenceCategory() {
    return "First Broker";
  }

  @Override
  public boolean isConfigurable() {
    return false;
  }

  @Override
  public Requirement[] getRequirementChoices() {
    return new Requirement[] {Requirement.REQUIRED, Requirement.DISABLED};
  }

  @Override
  public boolean isUserSetupAllowed() {
    return false;
  }

  @Override
  public List<ProviderConfigProperty> getConfigProperties() {
    return List.of();
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {}

  @Override
  public void close() {}
}
