package io.phasetwo.keycloak.workos.scim.spike;

import com.google.auto.service.AutoService;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServerProvider;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServerProviderFactory;
import org.keycloak.Config.Scope;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

/**
 * Directory Sync plan Phase 0.4: a provider with order 200 must be chosen over Phase Two's
 * ("phasetwo", 100) and keycloak-scim-server's ("default"). Spike only; not for main.
 */
@AutoService(OrganizationScimServerProviderFactory.class)
public class SpikeScimServerProviderFactory implements OrganizationScimServerProviderFactory {

  public static final String PROVIDER_ID = "twerkos";

  @Override
  public String getId() {
    return PROVIDER_ID;
  }

  @Override
  public int order() {
    return 200;
  }

  @Override
  public OrganizationScimServerProvider create(KeycloakSession session) {
    return new SpikeScimServerProvider(session);
  }

  @Override
  public void init(Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {}

  @Override
  public void close() {}
}
