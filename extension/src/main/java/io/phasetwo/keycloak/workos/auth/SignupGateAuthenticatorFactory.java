package io.phasetwo.keycloak.workos.auth;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.SignInPolicies;
import jakarta.ws.rs.core.Response;
import java.util.List;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.events.Errors;
import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.provider.ProviderConfigProperty;

/**
 * {@code ext-workos-signup-gate}: the first execution of the environment's registration flow
 * (implementation spec §4.6). It lets the registration through when sign-up is on, or when the
 * sign-in comes from the hosted bridge accepting a pending invitation; otherwise the visitor sees
 * "Sign-up is disabled for this application" ({@code signup_disabled}). Realm
 * {@code registrationAllowed} stays true so that invitees can register. The invited address itself
 * is checked by the form action {@link SignupGateFormActionFactory}.
 */
@JBossLog
@AutoService(AuthenticatorFactory.class)
public class SignupGateAuthenticatorFactory implements AuthenticatorFactory, Authenticator {
  public static final String ID = WorkOS.SIGNUP_GATE_ID;

  static Response refusal(AuthenticationFlowContext context) {
    return context
        .form()
        .setError("workosSignupDisabled")
        .createErrorPage(Response.Status.FORBIDDEN);
  }

  @Override
  public void authenticate(AuthenticationFlowContext context) {
    SignInPolicies p = new SignInPolicies(new Ctx(context.getSession(), context.getRealm()));
    if (p.signupEnabled() || p.pendingInvitation(context.getAuthenticationSession()) != null) {
      context.success();
      return;
    }
    context.getEvent().detail("reason", "signup_disabled").error(Errors.REGISTRATION_DISABLED);
    context.failureChallenge(AuthenticationFlowError.ACCESS_DENIED, refusal(context));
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
    return "WorkOS sign-up gate";
  }

  @Override
  public String getHelpText() {
    return "First execution of the environment's registration flow: refuses registration when sign-up is off, except for a pending invitation.";
  }

  @Override
  public String getReferenceCategory() {
    return "registration";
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
