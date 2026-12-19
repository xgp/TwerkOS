package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.representation.EnvironmentRepresentation;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.Map;
import java.util.regex.Pattern;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.services.managers.RealmManager;

/**
 * Environment creation from the admin UI (implementation spec §9.4, step 10): a new realm, bound as
 * an environment (ID, name, type, hostname, team roles, flows, default role), with admin events on.
 */
public final class Environments {
  /** The password policy of a new environment: the stack's, length 10 and not the email (D-132). */
  static final String DEFAULT_PASSWORD_POLICY =
      "length(10) and notEmail and notUsername and maxLength(72)";

  private static final Pattern REALM = Pattern.compile("^[a-z0-9][a-z0-9-]{1,62}$");

  private Environments() {}

  /** A realm name from an environment name: lower case, dashes. */
  public static String slug(String name) {
    String s = name == null ? "" : name.trim().toLowerCase().replaceAll("[^a-z0-9]+", "-");
    return s.replaceAll("^-+|-+$", "");
  }

  /**
   * Creates the environment. The caller has checked {@code create-realm}.
   *
   * @throws WorkOSException 422 for a field that is not valid, 409 when the realm exists
   */
  public static EnvironmentRepresentation create(
      KeycloakSession session,
      String name,
      String realmName,
      String type,
      String hostname,
      String origin) {
    if (name == null || name.isBlank()) throw WorkOSException.validation("name", "Enter a name");
    String realm = realmName == null || realmName.isBlank() ? slug(name) : realmName.trim();
    if (!REALM.matcher(realm).matches())
      throw WorkOSException.validation(
          "realm",
          "Use 2 to 63 lower-case letters, digits and dashes, starting with a letter or digit");
    String t = type == null || type.isBlank() ? WorkOS.ENVIRONMENT_STAGING : type;
    if (!WorkOS.ENVIRONMENT_STAGING.equals(t) && !WorkOS.ENVIRONMENT_PRODUCTION.equals(t))
      throw WorkOSException.validation("type", "Pick staging or production");
    if (hostname == null || !hostname.trim().matches("[A-Za-z0-9.-]+"))
      throw WorkOSException.validation("hostname", "Enter a host name, e.g. auth.example.com");
    if (session.realms().getRealmByName(realm) != null)
      throw new WorkOSException(
          409,
          io.phasetwo.keycloak.workos.util.Json.obj()
              .with("code", "realm_exists")
              .with("message", "A realm named " + realm + " exists already"));
    RealmModel previous = session.getContext().getRealm();
    RealmRepresentation rep = new RealmRepresentation();
    rep.setRealm(realm);
    // the sign-in pages' and emails' name until branding sets another (D-68)
    rep.setDisplayName(name.trim());
    rep.setEnabled(true);
    rep.setAdminEventsEnabled(true);
    rep.setAdminEventsDetailsEnabled(true);
    // the sign-in settings of the stack's environments, which the WorkOS API and its acceptance
    // suites assume (D-132): sign-up by email, password reset, brute-force protection and the
    // password policy the admin UI's Methods page then shows and changes
    rep.setRegistrationEmailAsUsername(true);
    rep.setLoginWithEmailAllowed(true);
    rep.setResetPasswordAllowed(true);
    rep.setBruteForceProtected(true);
    rep.setPermanentLockout(false);
    rep.setFailureFactor(5);
    rep.setWaitIncrementSeconds(60);
    rep.setMaxFailureWaitSeconds(900);
    rep.setPasswordPolicy(DEFAULT_PASSWORD_POLICY);
    // mutable: the import removes the keys it consumes
    Map<String, String> attrs = new java.util.HashMap<>();
    attrs.put("adminEventsExpiration", String.valueOf(Activity.RETENTION_SECONDS));
    attrs.put(WorkOS.CONFIG_ENVIRONMENT_TYPE, t);
    rep.setAttributes(attrs);
    // KC 26.8: RealmManager is keycloak-services; the admin API's realm import uses it the same way
    // (default clients and roles, the <realm>-realm client in master, RealmPostCreateEvent)
    RealmModel created = new RealmManager(session).importRealm(rep);
    try {
      session.getContext().setRealm(created);
      Environment env = new Environment(new Ctx(session, created));
      String o = origin == null || origin.isBlank() ? "https://" + hostname.trim() : origin;
      try {
        return env.bind(hostname, o, name);
      } catch (IllegalArgumentException e) {
        String field =
            e.getMessage() != null && e.getMessage().startsWith("origin") ? "origin" : "hostname";
        throw WorkOSException.validation(field, e.getMessage());
      }
    } finally {
      session.getContext().setRealm(previous);
    }
  }
}
