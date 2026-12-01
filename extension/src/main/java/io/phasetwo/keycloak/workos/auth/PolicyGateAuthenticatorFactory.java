package io.phasetwo.keycloak.workos.auth;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.SignInPolicies;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.List;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationProcessor;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.authentication.authenticators.browser.AbstractUsernameFormAuthenticator;
import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.services.Urls;
import org.keycloak.services.managers.ClientSessionCode;

/**
 * {@code ext-workos-policy-gate}, after the email step (implementation spec §4.4). When a domain
 * policy covers the email, it records the methods the policy allows in the auth note {@value
 * #ALLOWED_NOTE} for {@link PolicyCheckAuthenticatorFactory}, and the login form attribute
 * {@code workosAllowedMethods} for the theme. When the only method allowed is SSO, it sends the
 * browser to the organization's connection.
 */
@JBossLog
@AutoService(AuthenticatorFactory.class)
public class PolicyGateAuthenticatorFactory implements AuthenticatorFactory, Authenticator {
  public static final String ID = WorkOS.POLICY_GATE_ID;
  public static final String ALLOWED_NOTE = "workos.allowed-methods";

  static String email(AuthenticationFlowContext context) {
    UserModel u = context.getUser();
    if (u != null && u.getEmail() != null) return u.getEmail();
    return context
        .getAuthenticationSession()
        .getAuthNote(AbstractUsernameFormAuthenticator.ATTEMPTED_USERNAME);
  }

  @Override
  public void authenticate(AuthenticationFlowContext context) {
    try {
      run(context);
    } catch (RuntimeException e) {
      log.errorf(e, "WorkOS policy %s failed", "gate");
      throw e;
    }
  }

  private void run(AuthenticationFlowContext context) {
    Ctx ctx = new Ctx(context.getSession(), context.getRealm());
    SignInPolicies p = new SignInPolicies(ctx);
    String email = email(context);
    OrganizationModel org = p.policyOrganization(email);
    if (org == null) {
      context.getAuthenticationSession().removeAuthNote(ALLOWED_NOTE);
      context.success();
      return;
    }
    List<String> allowed = p.allowedMethods(email);
    context.getAuthenticationSession().setAuthNote(ALLOWED_NOTE, String.join(",", allowed));
    context.form().setAttribute("workosAllowedMethods", allowed);
    if (allowed.equals(List.of("sso"))) {
      IdentityProviderModel idp =
          new Directory(ctx)
              .enterpriseConnections(org)
              .filter(IdentityProviderModel::isEnabled)
              .findFirst()
              .orElse(null);
      if (idp != null) {
        redirect(context, idp.getAlias(), email);
        return;
      }
    }
    context.success();
  }

  /** Sends the browser to an identity provider, as Keycloak's own IdP redirector does. */
  private static void redirect(AuthenticationFlowContext context, String alias, String loginHint) {
    var as = context.getAuthenticationSession();
    String code =
        new ClientSessionCode<>(context.getSession(), context.getRealm(), as).getOrGenerateCode();
    // KC 26.8: internal API (keycloak-services). The client data the broker needs to resume this
    // authentication session, as IdentityProviderAuthenticator builds it; the policy tests (domain
    // policy SSO only) fail if it changes.
    String clientData = AuthenticationProcessor.getClientData(context.getSession(), as);
    URI location =
        Urls.identityProviderAuthnRequest(
            context.getUriInfo().getBaseUri(),
            alias,
            context.getRealm().getName(),
            code,
            as.getClient().getClientId(),
            as.getTabId(),
            clientData,
            loginHint);
    context.forceChallenge(Response.seeOther(location).build());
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
    return "WorkOS domain policy gate";
  }

  @Override
  public String getHelpText() {
    return "After the email step: applies the domain policy of the email's organization (allowed methods; SSO only sends the browser to the connection).";
  }

  @Override
  public String getReferenceCategory() {
    return "workos-policy";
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
