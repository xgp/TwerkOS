package io.phasetwo.twerkos.store;

import org.keycloak.Config;
import org.keycloak.connections.jpa.entityprovider.JpaEntityProvider;
import org.keycloak.connections.jpa.entityprovider.JpaEntityProviderFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

public class WorkOSEntityProviderFactory implements JpaEntityProviderFactory {
  public static final String ID = "workos-entities";
  @Override public JpaEntityProvider create(KeycloakSession session) { return new WorkOSEntityProvider(); }
  @Override public void init(Config.Scope config) {}
  @Override public void postInit(KeycloakSessionFactory factory) {}
  @Override public void close() {}
  @Override public String getId() { return ID; }
}
