package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import java.net.URI;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;

/**
 * First-start setup for trying TwerkOS from the Docker image (D-67): when the server has no
 * environment yet, it creates one, and makes the bootstrap admin an Admin of the team, so the admin
 * UI is usable at once. Off unless {@code seed-environment} is set. It runs once per database: a
 * master realm attribute records that it is done, so a later change (a renamed environment, a
 * revoked Admin) is never undone at the next start.
 */
@JBossLog
public final class Seed {
  /** Master realm attribute: the seed has run. */
  public static final String DONE = WorkOS.CONFIG_PREFIX + ".seeded";

  /**
   * What to create.
   *
   * @param name the environment's name; null or blank turns the seed off
   * @param type staging or production
   * @param hostname the environment's API hostname, without port
   * @param origin the environment's public origin, e.g. http://127.0.0.1:8080
   * @param teamAdmin the master-realm username made an Admin of the team
   * @param redirectUri the default redirect URI of the environment's first application; null or
   *     blank: no application
   */
  public record Settings(
      String name,
      String type,
      String hostname,
      String origin,
      String teamAdmin,
      String redirectUri) {
    public boolean enabled() {
      return name != null && !name.isBlank();
    }
  }

  private Seed() {}

  /**
   * One attempt, in the caller's transaction.
   *
   * @return true when there is nothing left to do; false when the team admin does not exist yet
   *     (Keycloak creates the bootstrap admin at start, possibly after this runs), so try again
   */
  public static boolean run(KeycloakSession session, Settings s) {
    RealmModel master = session.realms().getRealmByName(Config.getAdminRealm());
    if (master == null || master.getAttribute(DONE) != null) return true;
    boolean anyEnvironment =
        session
            .realms()
            .getRealmsStream()
            .anyMatch(r -> r.getAttribute(WorkOS.CONFIG_HOSTNAME) != null);
    if (!anyEnvironment) {
      String realm = Environments.slug(s.name());
      if (session.realms().getRealmByName(realm) == null) {
        Environments.create(session, s.name(), realm, s.type(), s.hostname(), s.origin());
        log.infof(
            "Created the environment %s (realm %s) at %s, API hostname %s",
            s.name(), realm, s.origin(), s.hostname());
        if (s.redirectUri() != null && !s.redirectUri().isBlank())
          application(session, session.realms().getRealmByName(realm), s.redirectUri());
      } else {
        log.warnf("Not creating the first environment: a realm named %s exists already", realm);
      }
    }
    if (s.teamAdmin() != null && !s.teamAdmin().isBlank()) {
      UserModel admin = session.users().getUserByUsername(master, s.teamAdmin());
      if (admin == null) return false;
      RoleModel role = master.getRole(TeamRoles.ADMIN);
      if (role != null && !TeamRoles.isMember(master, admin)) {
        admin.grantRole(role);
        log.infof("Made %s an Admin of the team", s.teamAdmin());
      }
    }
    master.setAttribute(DONE, "true");
    return true;
  }

  /** The environment's first application, with one redirect URI and its origin for sign-out. */
  private static void application(KeycloakSession session, RealmModel realm, String redirectUri) {
    RealmModel previous = session.getContext().getRealm();
    session.getContext().setRealm(realm);
    try {
      Applications apps = new Applications(new Ctx(session, realm));
      String clientId =
          (String) apps.create(Map.of("name", "Default application")).get("client_id");
      URI u = URI.create(redirectUri.trim());
      String home = u.getScheme() + "://" + u.getAuthority() + "/";
      apps.setRedirects(
          clientId,
          Map.of(
              "redirect_uris",
              List.of(Map.of("uri", redirectUri.trim(), "default", true)),
              "logout_uris",
              List.of(Map.of("uri", home, "default", true))));
      log.infof("Created the application %s, redirect URI %s", clientId, redirectUri);
    } finally {
      session.getContext().setRealm(previous);
    }
  }
}
