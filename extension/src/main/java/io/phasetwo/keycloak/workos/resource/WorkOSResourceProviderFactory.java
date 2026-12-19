package io.phasetwo.keycloak.workos.resource;

import com.google.auto.service.AutoService;
import com.google.common.util.concurrent.MoreExecutors;
import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Activity;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.DirectoryUsers;
import io.phasetwo.keycloak.workos.core.Environment;
import io.phasetwo.keycloak.workos.core.Flows;
import io.phasetwo.keycloak.workos.core.OrgPolicies;
import io.phasetwo.keycloak.workos.core.Purge;
import io.phasetwo.keycloak.workos.core.Reconcile;
import io.phasetwo.keycloak.workos.core.TeamRoles;
import io.phasetwo.keycloak.workos.core.Templates;
import io.phasetwo.keycloak.workos.core.Webhooks;
import io.phasetwo.keycloak.workos.routing.HostRealmResolver;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.models.utils.PostMigrationEvent;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.services.resource.RealmResourceProviderFactory;

/**
 * Mounts the WorkOS API at {@code /realms/{realm}/workos} and owns the extension's background work:
 * the host-binding reload, the webhook outbox and the purge.
 *
 * <p>Server settings ({@code --spi-realm-restapi-extension-workos-<key>}, environment
 * {@code KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_<KEY>}):
 *
 * <ul>
 *   <li>{@code threads}: size of the background pool, default 4;
 *   <li>{@code host-reload-seconds}: how often host bindings are re-read, default 15;
 *   <li>{@code outbox-interval-millis}: pause between webhook outbox runs, default 1000;
 *   <li>{@code purge-interval-seconds}: pause between purge runs, default 3600;
 *   <li>{@code template-dir}: environment templates applied at start, each once per database
 *       (default {@code <kc.home.dir>/data/twerkos-import}; see {@link Templates});
 *   <li>{@code migration-base-url}: the WorkOS API a migration reads, default {@code
 *       https://api.workos.com};
 *   <li>{@code migration-requests-per-second}: a migration's WorkOS request rate per environment,
 *       default 20;
 *   <li>{@code migration-tick-millis}: pause between migration job runs, default 5000.
 * </ul>
 */
@JBossLog
@AutoService(RealmResourceProviderFactory.class)
public class WorkOSResourceProviderFactory implements RealmResourceProviderFactory {
  public static final String ID = WorkOS.PROVIDER_ID;

  private ScheduledExecutorService executor;
  private int threads;
  private long hostReloadSeconds;
  private long outboxIntervalMillis;
  private long purgeIntervalSeconds;
  private long migrationTickMillis;
  private Path templateDir;

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public RealmResourceProvider create(KeycloakSession session) {
    return new WorkOSResourceProvider(session);
  }

  @Override
  public void init(Config.Scope config) {
    threads = positive(config, "threads", 4);
    hostReloadSeconds = positive(config, "hostReloadSeconds", 15);
    outboxIntervalMillis = positive(config, "outboxIntervalMillis", 1000);
    purgeIntervalSeconds = positive(config, "purgeIntervalSeconds", 3600);
    // migration from WorkOS: the API it reads (server-wide, so no environment can send its key or
    // its users' passwords elsewhere), its request rate per environment, and the job's tick
    io.phasetwo.keycloak.workos.core.migration.WorkOSClient.configure(
        config.get("migrationBaseUrl"), positive(config, "migrationRequestsPerSecond", 20));
    migrationTickMillis = positive(config, "migrationTickMillis", 5000);
    String home = System.getProperty("kc.home.dir");
    String dir = config.get("templateDir");
    templateDir =
        dir != null && !dir.isBlank()
            ? Path.of(dir)
            : home == null ? null : Path.of(home, "data", "twerkos-import");
    executor =
        MoreExecutors.getExitingScheduledExecutorService(new ScheduledThreadPoolExecutor(threads));
  }

  private static int positive(Config.Scope config, String key, int def) {
    int v = config.getInt(key, def);
    if (v < 1)
      throw new IllegalStateException(
          "workos: '" + key + "' must be at least 1, but is " + v + ".");
    return v;
  }

  /** The extension's background pool. See {@link io.phasetwo.keycloak.workos.core.Background}. */
  public ScheduledExecutorService executor() {
    return executor;
  }

  /**
   * Gives every bound realm an environment ID and its own name if it has none: realms bound before
   * the admin UI's environment IDs and names existed. The name is taken from the realm display name
   * (needs-owner §10). Idempotent; one transaction.
   */
  private static void backfillEnvironmentIds(KeycloakSessionFactory factory) {
    try {
      KeycloakModelUtils.runJobInTransaction(
          factory,
          session ->
              session
                  .realms()
                  .getRealmsStream()
                  .forEach(
                      realm -> {
                        Environment env = new Environment(new Ctx(session, realm));
                        if (env.ensureId())
                          log.infof("Gave environment %s its environment ID", realm.getName());
                        if (env.ensureName())
                          log.infof("Gave environment %s its own name", realm.getName());
                        // the Activity Log (admin UI step 10): admin events on, and the team role
                        // grants (Admin reads master's events) of environments bound before it
                        if (realm.getAttribute(WorkOS.CONFIG_HOSTNAME) != null) {
                          Activity.enable(realm);
                          new TeamRoles(new Ctx(session, realm)).sync();
                          // the SSO domain gate (D-67) of environments bound before it existed
                          new Flows(new Ctx(session, realm)).ensureSsoDomainGate();
                          // connections made by idp-wizard join members through TwerkOS (D-131)
                          new Flows(new Ctx(session, realm)).ensureNoOrgAddUser();
                          // Directory Sync's realm setup of environments bound before it existed
                          if (env.ensureScim())
                            log.infof("Turned on SCIM for environment %s", realm.getName());
                        }
                      }));
    } catch (Throwable e) {
      log.warn("Environment ID back-fill failed; it runs again at the next start", e);
    }
  }

  /**
   * Reads the legacy organization attribute {@code workos.require_sso} into the organization policy
   * of every environment, once (admin UI implementation spec 5.3). Idempotent; one transaction per
   * environment.
   */
  private static void backfillOrgPolicies(KeycloakSessionFactory factory) {
    List<String> realms = new ArrayList<>();
    KeycloakModelUtils.runJobInTransaction(
        factory,
        session ->
            session
                .realms()
                .getRealmsStream()
                .filter(r -> r.getAttribute(WorkOS.CONFIG_HOSTNAME) != null)
                .forEach(r -> realms.add(r.getId())));
    for (String id : realms) {
      try {
        KeycloakModelUtils.runJobInTransaction(
            factory,
            session -> {
              RealmModel realm = session.realms().getRealm(id);
              if (realm == null) return;
              int n = new OrgPolicies(new Ctx(session, realm)).backfill();
              if (n > 0)
                log.infof(
                    "Organization policies of %s: back-filled %d organizations",
                    realm.getName(), n);
              // the directory users' userName and email lookups (D-109)
              int d = new DirectoryUsers(new Ctx(session, realm)).backfillKeys();
              if (d > 0)
                log.infof(
                    "Directory users of %s: back-filled %d userName and email lookups",
                    realm.getName(), d);
            });
      } catch (Throwable e) {
        log.warn("Organization policy back-fill failed; it runs again at the next start", e);
      }
    }
  }

  /** Environment templates (D-68): each file not applied yet, in its own transaction. */
  private void applyTemplates(KeycloakSessionFactory factory) {
    for (Path file : Templates.files(templateDir)) {
      try {
        KeycloakModelUtils.runJobInTransaction(
            factory,
            s -> {
              if (Templates.applied(s, file)) return;
              try {
                Templates.apply(s, file);
              } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
              }
            });
      } catch (Throwable e) {
        log.errorf(e, "The template %s was not applied; it is tried again at the next start", file);
      }
    }
    HostRealmResolver.reload(factory);
  }

  @Override
  public void postInit(KeycloakSessionFactory factory) {
    // the first load waits for the database: in postInit the JPA provider is not ready yet
    factory.register(
        event -> {
          if (event instanceof PostMigrationEvent) {
            HostRealmResolver.reload(factory);
            backfillEnvironmentIds(factory);
            backfillOrgPolicies(factory);
            applyTemplates(factory);
          }
        });
    executor.scheduleWithFixedDelay(
        () -> HostRealmResolver.reload(factory),
        hostReloadSeconds,
        hostReloadSeconds,
        TimeUnit.SECONDS);
    // webhook outbox: each run in its own transaction; rows are locked, so several nodes do not
    // double-post
    executor.scheduleWithFixedDelay(
        () -> {
          try {
            KeycloakModelUtils.runJobInTransaction(factory, Webhooks::deliverDue);
          } catch (Throwable e) {
            log.debug("Webhook outbox run failed", e);
          }
        },
        10_000,
        outboxIntervalMillis,
        TimeUnit.MILLISECONDS);
    // migrations from WorkOS: import pages, sync polls, the tail (each migration claimed by one
    // node)
    executor.scheduleWithFixedDelay(
        () -> {
          try {
            io.phasetwo.keycloak.workos.core.migration.MigrationJobs.tick(factory);
          } catch (Throwable e) {
            log.debug("Migration tick failed", e);
          }
        },
        5_000,
        migrationTickMillis,
        TimeUnit.MILLISECONDS);
    // purge and invitation reconciliation: shortly after start, then at the configured interval
    executor.scheduleWithFixedDelay(
        () -> {
          try {
            KeycloakModelUtils.runJobInTransaction(
                factory,
                s -> {
                  log.infof("WorkOS purge: %s", Purge.run(s));
                  s.realms()
                      .getRealmsStream()
                      .filter(r -> r.getAttribute(WorkOS.CONFIG_HOSTNAME) != null)
                      .forEach(r -> new Reconcile(new Ctx(s, r)).allInvitations());
                });
          } catch (Throwable e) {
            log.warn("WorkOS purge failed", e);
          }
        },
        60,
        purgeIntervalSeconds,
        TimeUnit.SECONDS);
  }

  @Override
  public void close() {
    if (executor != null) executor.shutdown();
  }
}
