package io.phasetwo.keycloak.workos.auth;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.SignInPolicies;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import java.util.List;
import org.keycloak.Config;
import org.keycloak.authentication.FormAction;
import org.keycloak.authentication.FormActionFactory;
import org.keycloak.authentication.FormContext;
import org.keycloak.authentication.ValidationContext;
import org.keycloak.events.Errors;
import org.keycloak.forms.login.LoginFormsProvider;
import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.utils.FormMessage;
import org.keycloak.provider.ProviderConfigProperty;

/**
 * {@code ext-workos-signup-gate-form}: with sign-up off, the registration form may create only the
 * account the pending invitation was sent to; any other address is refused under the email field.
 */
@AutoService(FormActionFactory.class)
public class SignupGateFormActionFactory implements FormActionFactory, FormAction {
  public static final String ID = WorkOS.SIGNUP_GATE_FORM_ID;

  @Override
  public void validate(ValidationContext context) {
    SignInPolicies p = new SignInPolicies(new Ctx(context.getSession(), context.getRealm()));
    if (p.signupEnabled()) {
      context.success();
      return;
    }
    WosInvitationEntity i = p.pendingInvitation(context.getAuthenticationSession());
    String email = context.getHttpRequest().getDecodedFormParameters().getFirst("email");
    if (i != null && email != null && i.getEmail().equalsIgnoreCase(email.trim())) {
      context.success();
      return;
    }
    context.getEvent().detail("reason", "signup_disabled").error(Errors.REGISTRATION_DISABLED);
    context.error(Errors.INVALID_REGISTRATION);
    context.validationError(
        context.getHttpRequest().getDecodedFormParameters(),
        List.of(new FormMessage("email", "workosSignupInvitedOnly")));
  }

  @Override
  public void buildPage(FormContext context, LoginFormsProvider form) {}

  @Override
  public void success(FormContext context) {}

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
  public FormAction create(KeycloakSession session) {
    return this;
  }

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public String getDisplayType() {
    return "WorkOS sign-up gate (invited address)";
  }

  @Override
  public String getHelpText() {
    return "With sign-up off, only the address a pending invitation was sent to can register.";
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
