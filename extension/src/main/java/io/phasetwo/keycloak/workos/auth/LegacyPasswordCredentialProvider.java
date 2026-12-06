package io.phasetwo.keycloak.workos.auth;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.keycloak.workos.core.migration.Migration;
import io.phasetwo.keycloak.workos.core.migration.WorkOSClient;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import java.util.Set;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.credential.CredentialInput;
import org.keycloak.credential.CredentialInputValidator;
import org.keycloak.credential.CredentialModel;
import org.keycloak.credential.CredentialProvider;
import org.keycloak.credential.CredentialTypeMetadata;
import org.keycloak.credential.CredentialTypeMetadataContext;
import org.keycloak.credential.hash.PasswordHashProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.ModelException;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserCredentialModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.PasswordCredentialModel;

/**
 * The WorkOS password fallback (migration plan Phase 4, D-71). Keycloak offers every password to
 * each credential validator that supports {@code password} and accepts it when one does ({@code
 * UserCredentialManager.isValid}, KC 26.8; Phase 0.3). This one accepts a password only for a user
 * the migration flagged ({@code workos.password_pending}) whose stored password, if any, is not newer
 * than the flag, while the migration's fallback runs; it asks WorkOS ({@code POST
 * /user_management/authenticate}, password grant). A right password is stored as the user's
 * TwerkOS password and the flag is cleared, so the next sign-in is local. Hosted sign-in and the
 * headless password grant both go through {@code isValid}, so both get the fallback, and
 * brute-force detection counts a wrong password as it does today.
 *
 * <p>It has a credential type of its own, so the account console never lists it as a second
 * password; its {@code isConfiguredFor("password")} is true for a flagged user, so the password
 * form is offered to users who have no TwerkOS password yet.
 */
@JBossLog
public class LegacyPasswordCredentialProvider
    implements CredentialProvider<CredentialModel>, CredentialInputValidator {
  public static final String TYPE = "workos-legacy-password";

  /** WorkOS answers that prove the password was right (D-71). */
  static final Set<String> RIGHT_PASSWORD =
      Set.of(
          "email_verification_required",
          "organization_selection_required",
          "mfa_challenge",
          "mfa_enrollment");

  private final KeycloakSession session;

  public LegacyPasswordCredentialProvider(KeycloakSession session) {
    this.session = session;
  }

  @Override
  public String getType() {
    return TYPE;
  }

  @Override
  public boolean supportsCredentialType(String credentialType) {
    return PasswordCredentialModel.TYPE.equals(credentialType);
  }

  @Override
  public boolean isConfiguredFor(RealmModel realm, UserModel user, String credentialType) {
    return supportsCredentialType(credentialType) && eligible(realm, user) != null;
  }

  /** The migration whose fallback covers this user now, or null. */
  WosMigrationEntity eligible(RealmModel realm, UserModel user) {
    String mark = user.getFirstAttribute(Users.PASSWORD_PENDING_ATTR);
    if (mark == null) return null;
    long markAt;
    try {
      markAt = Long.parseLong(mark);
    } catch (NumberFormatException e) {
      return null;
    }
    // a password TwerkOS set after the import is newer than anything WorkOS holds
    CredentialModel pw =
        user.credentialManager()
            .getStoredCredentialsByTypeStream(PasswordCredentialModel.TYPE)
            .findFirst()
            .orElse(null);
    if (pw != null && pw.getCreatedDate() != null && pw.getCreatedDate() > markAt) return null;
    WosMigrationEntity m = new Migration(new Ctx(session, realm)).row();
    if (m == null || m.getSourceKeyEnc() == null || m.getSourceClientId() == null) return null;
    long now = System.currentTimeMillis();
    return switch (m.getState()) {
      case Migration.IMPORTING, Migration.SYNCING, Migration.PAUSED, Migration.FAILED -> m;
      case Migration.CUTOVER, Migration.FINISHED ->
          m.getFallbackUntil() != null && now < m.getFallbackUntil() ? m : null;
      default -> null;
    };
  }

  @Override
  public boolean isValid(RealmModel realm, UserModel user, CredentialInput input) {
    if (!(input instanceof UserCredentialModel) || input.getChallengeResponse() == null)
      return false;
    WosMigrationEntity m = eligible(realm, user);
    if (m == null || user.getEmail() == null) return false;
    // Keycloak may ask this validator before its own (Phase 0.3: the order is not defined). A
    // password the stored hash accepts is never sent to WorkOS.
    if (user.credentialManager()
        .getStoredCredentialsByTypeStream(PasswordCredentialModel.TYPE)
        .findAny()
        .isPresent()) {
      CredentialProvider<?> local =
          session.getProvider(CredentialProvider.class, "keycloak-password");
      if (local instanceof CredentialInputValidator v && v.isValid(realm, user, input)) return true;
    }
    Ctx ctx = new Ctx(session, realm);
    WorkOSClient c = new Migration(ctx).client(m);
    WorkOSClient.AuthAnswer a =
        c.authenticatePassword(
            m.getSourceClientId(), user.getEmail(), input.getChallengeResponse());
    boolean right =
        a != null
            && (a.status() == 200
                || (a.status() == 403
                    && RIGHT_PASSWORD.contains(String.valueOf(a.body().get("code")))));
    if (!right) return false;
    store(realm, user, input.getChallengeResponse());
    user.removeAttribute(Users.PASSWORD_PENDING_ATTR);
    log.infof(
        "Migration of %s: user %s signed in with their WorkOS password; stored here",
        realm.getName(), user.getId());
    return true;
  }

  /** Stores the password as the user's own, under the realm's hash policy. */
  private void store(RealmModel realm, UserModel user, String password) {
    try {
      user.credentialManager().updateCredential(UserCredentialModel.password(password, false));
    } catch (ModelException e) {
      // the password predates this environment's policy (it was accepted on WorkOS): it is stored
      // as it is, and the policy applies at the next change
      var policy = realm.getPasswordPolicy();
      PasswordHashProvider hash =
          policy != null && policy.getHashAlgorithm() != null
              ? session.getProvider(PasswordHashProvider.class, policy.getHashAlgorithm())
              : session.getProvider(PasswordHashProvider.class);
      PasswordCredentialModel cm =
          hash.encodedCredential(password, policy == null ? -1 : policy.getHashIterations());
      cm.setCreatedDate(System.currentTimeMillis());
      CredentialModel existing =
          user.credentialManager()
              .getStoredCredentialsByTypeStream(PasswordCredentialModel.TYPE)
              .findFirst()
              .orElse(null);
      if (existing != null) {
        cm.setId(existing.getId());
        user.credentialManager().updateStoredCredential(cm);
      } else user.credentialManager().createStoredCredential(cm);
    }
  }

  @Override
  public CredentialModel createCredential(
      RealmModel realm, UserModel user, CredentialModel credentialModel) {
    throw new UnsupportedOperationException("the WorkOS fallback stores no credential of its own");
  }

  @Override
  public boolean deleteCredential(RealmModel realm, UserModel user, String credentialId) {
    return false;
  }

  @Override
  public CredentialModel getCredentialFromModel(CredentialModel model) {
    return model;
  }

  @Override
  public CredentialTypeMetadata getCredentialTypeMetadata(
      CredentialTypeMetadataContext metadataContext) {
    return CredentialTypeMetadata.builder()
        .type(TYPE)
        .category(CredentialTypeMetadata.Category.BASIC_AUTHENTICATION)
        .displayName("workos-legacy-password")
        .helpText("workos-legacy-password")
        .iconCssClass("kcAuthenticatorPasswordClass")
        .removeable(false)
        .build(session);
  }
}
