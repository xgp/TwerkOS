package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import jakarta.persistence.LockModeType;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.utils.KeycloakModelUtils;

/**
 * Drives every running migration (plan §4 "one node runs the job"). A timer on each node calls
 * {@link #tick}; for each migration in a running state the node claims the row with a pessimistic
 * lock and a lease ({@code LOCKED_BY}, {@code LOCKED_UNTIL}), then runs a slice of work: import
 * pages, one sync poll, or the cutover tail. A node that dies loses its lease, and another resumes
 * from the saved cursors.
 */
@JBossLog
public final class MigrationJobs {
  /** This node, for the lease. */
  public static final String NODE = UUID.randomUUID().toString();

  static final long LEASE_MS = 60_000;
  static final long SLICE_MS = 8_000;

  private MigrationJobs() {}

  public static void tick(KeycloakSessionFactory factory) {
    List<String> realms = new ArrayList<>();
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s ->
            realms.addAll(
                s.getProvider(org.keycloak.connections.jpa.JpaConnectionProvider.class)
                    .getEntityManager()
                    .createQuery(
                        "select m.realmId from WosMigrationEntity m where m.state in ('importing','syncing','cutover','finished')",
                        String.class)
                    .getResultList()));
    for (String realmId : realms) {
      try {
        if (!claim(factory, realmId)) continue;
        try {
          run(factory, realmId);
        } finally {
          release(factory, realmId);
        }
      } catch (Throwable e) {
        log.warnf(e, "Migration job of realm %s failed; it runs again at the next tick", realmId);
      }
    }
  }

  private static boolean claim(KeycloakSessionFactory factory, String realmId) {
    boolean[] ok = {false};
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          var em =
              s.getProvider(org.keycloak.connections.jpa.JpaConnectionProvider.class)
                  .getEntityManager();
          WosMigrationEntity m =
              em.find(WosMigrationEntity.class, realmId, LockModeType.PESSIMISTIC_WRITE);
          long now = System.currentTimeMillis();
          if (m == null) return;
          if (m.getLockedUntil() != null
              && m.getLockedUntil() > now
              && !NODE.equals(m.getLockedBy())) return;
          m.setLockedBy(NODE);
          m.setLockedUntil(now + LEASE_MS);
          ok[0] = true;
        });
    return ok[0];
  }

  private static void release(KeycloakSessionFactory factory, String realmId) {
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          var em =
              s.getProvider(org.keycloak.connections.jpa.JpaConnectionProvider.class)
                  .getEntityManager();
          WosMigrationEntity m = em.find(WosMigrationEntity.class, realmId);
          if (m != null && NODE.equals(m.getLockedBy()))
            m.setLockedUntil(System.currentTimeMillis());
        });
  }

  private static void run(KeycloakSessionFactory factory, String realmId) {
    String[] state = {null};
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          var realm = s.realms().getRealm(realmId);
          if (realm == null) return;
          WosMigrationEntity m = new Migration(new Ctx(s, realm)).row();
          if (m != null) state[0] = m.getState();
        });
    if (state[0] == null) return;
    switch (state[0]) {
      case Migration.IMPORTING ->
          Importer.slice(factory, realmId, System.currentTimeMillis() + SLICE_MS);
      case Migration.SYNCING -> EventSync.poll(factory, realmId);
      case Migration.CUTOVER -> {
        EventSync.poll(factory, realmId);
        Cutover.tailCheck(factory, realmId);
      }
      case Migration.FINISHED -> Cutover.fallbackCheck(factory, realmId);
      default -> {}
    }
  }
}
