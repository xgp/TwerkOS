package io.phasetwo.keycloak.workos.resource;

import org.keycloak.models.KeycloakSession;
import org.keycloak.services.resource.RealmResourceProvider;

public class WorkOSResourceProvider implements RealmResourceProvider {
  private final KeycloakSession session;

  public WorkOSResourceProvider(KeycloakSession session) {
    this.session = session;
  }

  @Override
  public Object getResource() {
    return new io.phasetwo.keycloak.workos.resource.WorkOSRoot(session);
  }

  @Override
  public void close() {}
}
