package io.phasetwo.keycloak.workos.auth;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.SignInPolicies;
import jakarta.ws.rs.core.Response;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.OTPCredentialModel;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.sessions.AuthenticationSessionModel;

/**
 * {@code ext-workos-policy-check}, the last execution of the sign-in forms (implementation spec
 * §4.3, §4.4). It reads which first factor succeeded and:
 *
 * <ul>
 *   <li>refuses it ({@code policy_method_not_allowed}) when the domain policy does not allow it;
 *   <li>when MFA is required (environment mode Required, domain policy, or the organization policy
 *       of the organization signed in to) and the user has no authenticator app, adds the
 *       {@code CONFIGURE_TOTP} required action. A passkey counts as MFA. Users who have one are
 *       challenged by the flow's conditional OTP step.
 * </ul>
 */
@JBossLog
@AutoService(AuthenticatorFactory.class)
public class PolicyCheckAuthenticatorFactory implements AuthenticatorFactory, Authenticator {
  public static final String ID = WorkOS.POLICY_CHECK_ID;

  /** First-factor authenticators and their WorkOS method slugs. */
  public static final Map<String, String> FIRST_FACTORS =
      Map.of(
          "auth-password-form", "email-password",
          "webauthn-authenticator-passwordless", "passkey",
          "ext-email-otp", "magic-auth");

  /** The method slug of the first factor that succeeded in this authentication session, or null. */
  static String firstFactor(RealmModel realm, AuthenticationSessionModel as) {
    for (Map.Entry<String, AuthenticationSessionModel.ExecutionStatus> e :
        as.getExecutionStatus().entrySet()) {
      if (e.getValue() != AuthenticationSessionModel.ExecutionStatus.SUCCESS) continue;
      AuthenticationExecutionModel ex = realm.getAuthenticationExecutionById(e.getKey());
      if (ex != null
          && ex.getAuthenticator() != null
          && FIRST_FACTORS.containsKey(ex.getAuthenticator()))
        return FIRST_FACTORS.get(ex.getAuthenticator());
    }
    return null;
  }

  @Override
  public void authenticate(AuthenticationFlowContext context) {
    try {
      run(context);
    } catch (RuntimeException e) {
      log.errorf(e, "WorkOS policy %s failed", "check");
      throw e;
    }
  }

  /** On a user whose authenticator setup this check asked for (D-133). */
  static final String MFA_ENROLLMENT_ATTR = "workos.mfa_enrollment";

  private void run(AuthenticationFlowContext context) {
    AuthenticationSessionModel as = context.getAuthenticationSession();
    String method = firstFactor(context.getRealm(), as);
    String allowed = as.getAuthNote(PolicyGateAuthenticatorFactory.ALLOWED_NOTE);
    if (allowed != null && method != null && !Arrays.asList(allowed.split(",")).contains(method)) {
      context
          .getEvent()
          .detail("reason", "policy_method_not_allowed")
          .error("policy_method_not_allowed");
      Response page =
          context
              .form()
              .setError("workosMethodNotAllowed")
              .createErrorPage(Response.Status.FORBIDDEN);
      context.failureChallenge(AuthenticationFlowError.ACCESS_DENIED, page);
      return;
    }
    UserModel user = context.getUser();
    if (user != null && !"passkey".equals(method)) {
      SignInPolicies p = new SignInPolicies(new Ctx(context.getSession(), context.getRealm()));
      boolean hasOtp =
          user.credentialManager()
              .getStoredCredentialsByTypeStream(OTPCredentialModel.TYPE)
              .findAny()
              .isPresent();
      boolean required = !hasOtp && p.mfaRequired(user, as);
      if (required) {
        user.addRequiredAction(UserModel.RequiredAction.CONFIGURE_TOTP);
        user.setSingleAttribute(MFA_ENROLLMENT_ATTR, "true");
      } else if (user.getFirstAttribute(MFA_ENROLLMENT_ATTR) != null) {
        // the authenticator setup this check asked for, no longer needed: MFA turned off since, or
        // set up already (D-133). One an admin asked for in Keycloak is left alone.
        if (!hasOtp) user.removeRequiredAction(UserModel.RequiredAction.CONFIGURE_TOTP);
        user.removeAttribute(MFA_ENROLLMENT_ATTR);
      }
    }
    context.success();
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
    return "WorkOS policy check";
  }

  @Override
  public String getHelpText() {
    return "Last in the sign-in forms: refuses a method the domain policy does not allow, and requires MFA enrolment where a policy or the environment requires it.";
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
