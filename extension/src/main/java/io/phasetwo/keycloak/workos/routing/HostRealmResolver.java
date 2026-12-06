package io.phasetwo.keycloak.workos.routing;

import io.phasetwo.keycloak.workos.core.Hostnames;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.AbstractKeycloakTransaction;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.utils.KeycloakModelUtils;

/**
 * Host to realm-name map used by the pre-matching filter.
 *
 * <p>The filter runs on the Vert.x event loop, where there is no KeycloakSession and blocking
 * database access is not allowed (finding recorded in .dev/decisions.md D-06). The map is therefore
 * built off the event loop: at startup, on a timer, and whenever the extension's admin endpoint
 * changes a binding. A realm claims a host with the realm attribute {@code workos.hostname}.
 */
@JBossLog
public final class HostRealmResolver {
  private static volatile Map<String, String> hostToRealm = Map.of();

  private HostRealmResolver() {}

  public static String realmNameFor(String host) {
    return host == null ? null : hostToRealm.get(host.toLowerCase());
  }

  /**
   * Reloads the map once the current transaction has committed, on the request thread, so the
   * caller's response is sent after the new binding is visible. A reload inside the transaction
   * reads in a transaction of its own and cannot see the uncommitted attribute.
   */
  public static void reloadAfterCommit(KeycloakSession session) {
    KeycloakSessionFactory factory = session.getKeycloakSessionFactory();
    session
        .getTransactionManager()
        .enlistAfterCompletion(
            new AbstractKeycloakTransaction() {
              @Override
              protected void commitImpl() {
                reload(factory);
              }

              @Override
              protected void rollbackImpl() {}
            });
  }

  public static void reload(KeycloakSessionFactory factory) {
    try {
      Map<String, String> m = new ConcurrentHashMap<>();
      KeycloakModelUtils.runJobInTransaction(
          factory,
          s ->
              s.realms()
                  .getRealmsStream()
                  .forEach(
                      r -> {
                        // the primary hostname, then its aliases (migration, core/Hostnames)
                        for (String h : Hostnames.all(r)) {
                          int colon = h.lastIndexOf(':');
                          String key = colon < 0 ? h : h.substring(0, colon);
                          String prev = m.putIfAbsent(key, r.getName());
                          if (prev != null && !prev.equals(r.getName()))
                            log.errorf(
                                "Host %s claimed by realms %s and %s; keeping %s",
                                h, prev, r.getName(), prev);
                        }
                      }));
      if (!m.equals(hostToRealm)) log.infof("WorkOS host bindings: %s", m);
      hostToRealm = Map.copyOf(m);
    } catch (Exception e) {
      log.warn("Failed to reload WorkOS host bindings", e);
    }
  }
}
