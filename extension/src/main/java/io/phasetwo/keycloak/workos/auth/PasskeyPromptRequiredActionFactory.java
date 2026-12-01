package io.phasetwo.keycloak.workos.auth;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import java.time.Duration;
import org.keycloak.Config;
import org.keycloak.authentication.InitiatedActionSupport;
import org.keycloak.authentication.RequiredActionContext;
import org.keycloak.authentication.RequiredActionFactory;
import org.keycloak.authentication.RequiredActionProvider;
import org.keycloak.authentication.requiredactions.WebAuthnPasswordlessRegisterFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.WebAuthnCredentialModel;

/**
 * {@code ext-workos-passkey-prompt}: progressive passkey enrolment (implementation spec §4.1,
 * adapted from Auth.it's AddPasskeyRequiredAction). When the environment's
 * {@code passkeys.progressive} setting is on, a user who has a password and no passkey is offered
 * "Add passkey", "Not now" (asked again after 14 days) and "Don't ask again". Add passkey hands
 * over to Keycloak's passkey registration.
 */
@AutoService(RequiredActionFactory.class)
public class PasskeyPromptRequiredActionFactory
    implements RequiredActionFactory, RequiredActionProvider {
  public static final String ID = WorkOS.PASSKEY_PROMPT_ID;

  /** ISO time of the last "Not now", or "never". */
  public static final String PROMPT_ATTR = "workos.passkey-prompt-at";

  static final Duration AGAIN_AFTER = Duration.ofDays(14);

  static boolean wanted(RequiredActionContext ctx) {
    var realm = ctx.getRealm();
    UserModel u = ctx.getUser();
    if (!"true".equalsIgnoreCase(realm.getAttribute(WorkOS.CONFIG_PASSKEYS_PROGRESSIVE)))
      return false;
    if (u == null) return false;
    var creds = u.credentialManager();
    if (creds.getStoredCredentialsByTypeStream("password").findAny().isEmpty()) return false;
    if (creds
        .getStoredCredentialsByTypeStream(WebAuthnCredentialModel.TYPE_PASSWORDLESS)
        .findAny()
        .isPresent()) return false;
    String at = u.getFirstAttribute(PROMPT_ATTR);
    if ("never".equals(at)) return false;
    if (at != null) {
      try {
        if (java.time.Instant.parse(at).plus(AGAIN_AFTER).isAfter(java.time.Instant.now()))
          return false;
      } catch (Exception ignored) {
        // a bad value prompts again
      }
    }
    return true;
  }

  @Override
  public InitiatedActionSupport initiatedActionSupport() {
    return InitiatedActionSupport.NOT_SUPPORTED;
  }

  @Override
  public void evaluateTriggers(RequiredActionContext ctx) {
    if (wanted(ctx)) ctx.getUser().addRequiredAction(ID);
  }

  @Override
  public void requiredActionChallenge(RequiredActionContext ctx) {
    if (!wanted(ctx)) {
      ctx.getUser().removeRequiredAction(ID);
      ctx.success();
      return;
    }
    ctx.challenge(ctx.form().createForm("workos-passkey-prompt.ftl"));
  }

  @Override
  public void processAction(RequiredActionContext ctx) {
    String choice = ctx.getHttpRequest().getDecodedFormParameters().getFirst("choice");
    UserModel u = ctx.getUser();
    switch (choice == null ? "" : choice) {
      case "add" -> u.addRequiredAction(WebAuthnPasswordlessRegisterFactory.PROVIDER_ID);
      case "never" -> u.setSingleAttribute(PROMPT_ATTR, "never");
      default -> u.setSingleAttribute(PROMPT_ATTR, java.time.Instant.now().toString());
    }
    u.removeRequiredAction(ID);
    ctx.success();
  }

  @Override
  public RequiredActionProvider create(KeycloakSession session) {
    return this;
  }

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public String getDisplayText() {
    return "Offer to add a passkey";
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {}

  @Override
  public void close() {}
}
