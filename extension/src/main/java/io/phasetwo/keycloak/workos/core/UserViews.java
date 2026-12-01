package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.UserModel;

/**
 * What the admin UI shows about a user beyond the WorkOS user object: the authentication methods
 * the user has (credentials and linked identities, as WorkOS method slugs), the sign-in count and
 * whether the user has signed in at all (implementation spec §5.2).
 */
public final class UserViews {
  public static final String SIGN_IN_COUNT_ATTR = "workos.sign-in-count";

  private final Ctx ctx;
  private final Directory dir;

  public UserViews(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
  }

  /** WorkOS method slugs: email-password, passkey, totp, sso, google-oauth, … */
  public List<String> methods(UserModel u) {
    Set<String> out = new LinkedHashSet<>();
    u.credentialManager()
        .getStoredCredentialsStream()
        .forEach(
            c -> {
              switch (c.getType()) {
                case "password" -> out.add("email-password");
                case "webauthn-passwordless" -> out.add("passkey");
                case "otp" -> out.add("totp");
                default -> {}
              }
            });
    ctx.session
        .users()
        .getFederatedIdentitiesStream(ctx.realm, u)
        .forEach(
            f -> {
              IdentityProviderModel idp =
                  ctx.session.identityProviders().getByAlias(f.getIdentityProvider());
              if (idp != null && Directory.isEnterprise(idp)) out.add("sso");
              else
                OrgPolicies.SOCIAL.entrySet().stream()
                    .filter(
                        e ->
                            e.getValue().equals(f.getIdentityProvider())
                                || (idp != null && e.getValue().equals(idp.getProviderId())))
                    .findFirst()
                    .ifPresent(e -> out.add(e.getKey()));
            });
    return List.copyOf(out);
  }

  /** One more sign-in: called once per session issued to an application (D-58). */
  public static void countSignIn(UserModel u) {
    long n = 0;
    try {
      String c = u.getFirstAttribute(SIGN_IN_COUNT_ATTR);
      n = c == null ? 0 : Long.parseLong(c);
    } catch (NumberFormatException e) {
      // a bad value restarts the count
    }
    u.setSingleAttribute(SIGN_IN_COUNT_ATTR, String.valueOf(n + 1));
  }

  public long signInCount(UserModel u) {
    String c = u.getFirstAttribute(SIGN_IN_COUNT_ATTR);
    try {
      return c == null ? 0 : Long.parseLong(c);
    } catch (NumberFormatException e) {
      return 0;
    }
  }

  public static final String PASSWORD_COMPROMISED_ATTR = "workos.password-compromised-at";

  /**
   * The user's authentication methods, one row each: password, passkeys, authenticator apps and
   * linked identities. Passkeys and authenticator apps can be deleted; the password cannot (it can
   * be marked compromised).
   */
  public List<Map<String, Object>> methodRows(UserModel u) {
    List<Map<String, Object>> out = new java.util.ArrayList<>();
    u.credentialManager()
        .getStoredCredentialsStream()
        .forEach(
            c -> {
              String type =
                  switch (c.getType()) {
                    case "password" -> "email-password";
                    case "webauthn-passwordless" -> "passkey";
                    case "otp" -> "totp";
                    default -> null;
                  };
              if (type == null) return;
              out.add(
                  Json.obj()
                      .with("object", "authentication_method")
                      .with("id", c.getId())
                      .with("type", type)
                      .with("label", c.getUserLabel())
                      .with("created_at", Json.iso(c.getCreatedDate()))
                      .with(
                          "compromised_at",
                          "password".equals(c.getType())
                              ? u.getFirstAttribute(PASSWORD_COMPROMISED_ATTR)
                              : null)
                      .with("deletable", !"password".equals(c.getType())));
            });
    ctx.session
        .users()
        .getFederatedIdentitiesStream(ctx.realm, u)
        .forEach(
            f -> {
              IdentityProviderModel idp =
                  ctx.session.identityProviders().getByAlias(f.getIdentityProvider());
              String type =
                  idp != null && Directory.isEnterprise(idp)
                      ? "sso"
                      : OrgPolicies.SOCIAL.entrySet().stream()
                          .filter(e -> e.getValue().equals(f.getIdentityProvider()))
                          .map(Map.Entry::getKey)
                          .findFirst()
                          .orElse(f.getIdentityProvider());
              out.add(
                  Json.obj()
                      .with("object", "authentication_method")
                      .with("id", "idp:" + f.getIdentityProvider())
                      .with("type", type)
                      .with(
                          "label",
                          idp != null && idp.getDisplayName() != null
                              ? idp.getDisplayName()
                              : f.getIdentityProvider())
                      .with("created_at", null)
                      .with("compromised_at", null)
                      .with("deletable", false));
            });
    return out;
  }

  /** Deletes a passkey or an authenticator app; 404 for anything else. */
  public void deleteCredential(UserModel u, String credentialId) {
    var c = u.credentialManager().getStoredCredentialById(credentialId);
    if (c == null || !("webauthn-passwordless".equals(c.getType()) || "otp".equals(c.getType())))
      throw io.phasetwo.keycloak.workos.util.WorkOSException.notFound(
          "Authentication method", credentialId);
    u.credentialManager().removeStoredCredentialById(credentialId);
  }

  /**
   * Marks the password compromised: the user must choose a new one at the next sign-in
   * (Keycloak's {@code UPDATE_PASSWORD} required action).
   */
  public void markPasswordCompromised(UserModel u) {
    if (u.credentialManager().getStoredCredentialsByTypeStream("password").findAny().isEmpty())
      throw io.phasetwo.keycloak.workos.util.WorkOSException.coded(
          400, "no_password", "This user has no password.");
    u.addRequiredAction(UserModel.RequiredAction.UPDATE_PASSWORD);
    u.setSingleAttribute(PASSWORD_COMPROMISED_ATTR, Json.now());
  }

  /** The WorkOS user object plus the dashboard's fields. */
  public Map<String, Object> userJson(UserModel u) {
    Map<String, Object> j = dir.userJson(u);
    return Json.obj()
        .with("object", "user")
        .with("id", j.get("id"))
        .with("email", j.get("email"))
        .with("email_verified", j.get("email_verified"))
        .with("first_name", j.get("first_name"))
        .with("last_name", j.get("last_name"))
        .with("profile_picture_url", j.get("profile_picture_url"))
        .with("last_sign_in_at", j.get("last_sign_in_at"))
        .with("created_at", j.get("created_at"))
        .with("updated_at", j.get("updated_at"))
        .with("external_id", j.get("external_id"))
        .with("metadata", j.get("metadata"))
        .with("status", j.get("last_sign_in_at") == null ? "inactive" : "active")
        .with("sign_in_count", signInCount(u))
        .with("authentication_methods", methods(u))
        .with("locale", j.get("locale"))
        .with(
            "organizations",
            dir.activeOrgs(u).stream()
                .map(o -> (Object) Json.obj().with("id", dir.orgId(o)).with("name", dir.orgName(o)))
                .toList());
  }
}
