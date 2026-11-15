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
  }
  @Override public void close() {}
  @Override public String getId() { return ID; }
}
