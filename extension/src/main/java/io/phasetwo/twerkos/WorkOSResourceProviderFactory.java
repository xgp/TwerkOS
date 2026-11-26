package io.phasetwo.twerkos;

import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.services.resource.RealmResourceProviderFactory;

public class WorkOSResourceProviderFactory implements RealmResourceProviderFactory {
  public static final String ID = "workos";

  @Override public RealmResourceProvider create(KeycloakSession session) { return new WorkOSResourceProvider(session); }
  @Override public void init(Config.Scope config) {}
  @Override public void postInit(KeycloakSessionFactory factory) {
    io.phasetwo.twerkos.routing.HostRealmResolver.reload(factory);
    java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "workos-host-bindings"); t.setDaemon(true); return t; })
        .scheduleWithFixedDelay(() -> io.phasetwo.twerkos.routing.HostRealmResolver.reload(factory), 15, 15, java.util.concurrent.TimeUnit.SECONDS);
    org.jboss.logging.Logger log = org.jboss.logging.Logger.getLogger(WorkOSResourceProviderFactory.class);
    // webhook outbox: every second, each run in its own transaction (rows are locked, so several nodes do not double-post)
    java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "workos-webhook-outbox"); t.setDaemon(true); return t; })
        .scheduleWithFixedDelay(() -> {
          try { org.keycloak.models.utils.KeycloakModelUtils.runJobInTransaction(factory, io.phasetwo.twerkos.core.Webhooks::deliverDue); }
          catch (Throwable e) { log.debug("webhook outbox run failed", e); }
        }, 10, 1, java.util.concurrent.TimeUnit.SECONDS);
    // purge and invitation reconciliation: shortly after start, then hourly
    java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "workos-purge"); t.setDaemon(true); return t; })
        .scheduleWithFixedDelay(() -> {
          try {
            org.keycloak.models.utils.KeycloakModelUtils.runJobInTransaction(factory, s -> {
              log.infof("WorkOS purge: %s", io.phasetwo.twerkos.core.Purge.run(s));
              s.realms().getRealmsStream().filter(r -> r.getAttribute(io.phasetwo.twerkos.routing.WorkOSRootPathFilter.HOST_ATTRIBUTE) != null)
                  .forEach(r -> new io.phasetwo.twerkos.core.Reconcile(new io.phasetwo.twerkos.core.Ctx(s, r)).allInvitations());
            });
          } catch (Throwable e) { log.warn("WorkOS purge failed", e); }
        }, 60, 3600, java.util.concurrent.TimeUnit.SECONDS);
  }
  @Override public void close() {}
  @Override public String getId() { return ID; }
}
