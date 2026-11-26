package io.phasetwo.keycloak.workos.resource;

import com.google.auto.service.AutoService;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.services.resource.RealmResourceProviderFactory;

@AutoService(RealmResourceProviderFactory.class)
public class WorkOSResourceProviderFactory implements RealmResourceProviderFactory {
  public static final String ID = "workos";

  @Override
  public RealmResourceProvider create(KeycloakSession session) {
    return new WorkOSResourceProvider(session);
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {
    io.phasetwo.keycloak.workos.routing.HostRealmResolver.reload(factory);
    java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
            r -> {
              Thread t = new Thread(r, "workos-host-bindings");
              t.setDaemon(true);
              return t;
            })
        .scheduleWithFixedDelay(
            () -> io.phasetwo.keycloak.workos.routing.HostRealmResolver.reload(factory),
            15,
            15,
            java.util.concurrent.TimeUnit.SECONDS);
    org.jboss.logging.Logger log =
        org.jboss.logging.Logger.getLogger(WorkOSResourceProviderFactory.class);
    // webhook outbox: every second, each run in its own transaction (rows are locked, so several
    // nodes do not double-post)
    java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
            r -> {
              Thread t = new Thread(r, "workos-webhook-outbox");
              t.setDaemon(true);
              return t;
            })
        .scheduleWithFixedDelay(
            () -> {
              try {
                org.keycloak.models.utils.KeycloakModelUtils.runJobInTransaction(
                    factory, io.phasetwo.keycloak.workos.core.Webhooks::deliverDue);
              } catch (Throwable e) {
                log.debug("webhook outbox run failed", e);
              }
            },
            10,
            1,
            java.util.concurrent.TimeUnit.SECONDS);
    // purge and invitation reconciliation: shortly after start, then hourly
    java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
            r -> {
              Thread t = new Thread(r, "workos-purge");
              t.setDaemon(true);
              return t;
            })
        .scheduleWithFixedDelay(
            () -> {
              try {
                org.keycloak.models.utils.KeycloakModelUtils.runJobInTransaction(
                    factory,
                    s -> {
                      log.infof("WorkOS purge: %s", io.phasetwo.keycloak.workos.core.Purge.run(s));
                      s.realms()
                          .getRealmsStream()
                          .filter(
                              r ->
                                  r.getAttribute(
                                          io.phasetwo.keycloak.workos.routing.WorkOSRootPathFilter
                                              .HOST_ATTRIBUTE)
                                      != null)
                          .forEach(
                              r ->
                                  new io.phasetwo.keycloak.workos.core.Reconcile(
                                          new io.phasetwo.keycloak.workos.core.Ctx(s, r))
                                      .allInvitations());
                    });
              } catch (Throwable e) {
                log.warn("WorkOS purge failed", e);
              }
            },
            60,
            3600,
            java.util.concurrent.TimeUnit.SECONDS);
  }

  @Override
  public void close() {}

  @Override
  public String getId() {
    return ID;
  }
}
