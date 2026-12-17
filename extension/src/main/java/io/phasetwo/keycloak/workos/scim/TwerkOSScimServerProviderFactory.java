package io.phasetwo.keycloak.workos.scim;

import com.google.auto.service.AutoService;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServerProvider;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServerProviderFactory;
import io.phasetwo.keycloak.workos.WorkOS;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config.Scope;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.provider.ProviderFactory;

/**
 * Directory Sync's organization SCIM server (plan §5.1). keycloak-scim-server asks this SPI for the
 * server behind {@code /realms/{realm}/scim/v2/organizations/{segment}/…}; with no configuration
 * Keycloak picks the factory with the highest order, so 200 wins over Phase Two's {@code phasetwo}
 * (100) and keycloak-scim-server's {@code default} (Phase 0.4). The images also select it by name
 * ({@code spi-organization-scim-server-provider--provider=twerkos}); with the option set Keycloak
 * loads only the named factory of the SPI, so an option naming another provider leaves this one
 * out entirely (it does not even log). {@link TwerkOSScimServerProvider} extends Phase Two's
 * provider class, not its factory, so it needs no other factory loaded.
 */
@JBossLog
@AutoService(OrganizationScimServerProviderFactory.class)
public class TwerkOSScimServerProviderFactory implements OrganizationScimServerProviderFactory {

  @Override
  public String getId() {
    return WorkOS.SCIM_PROVIDER_ID;
  }

  @Override
  public int order() {
    return 200;
  }

  @Override
  public OrganizationScimServerProvider create(KeycloakSession session) {
    return new TwerkOSScimServerProvider(session);
  }

  @Override
  public void init(Scope config) {}

  /** Says which provider serves organization SCIM: anything but this one has no Directory Sync. */
  @Override
  public void postInit(KeycloakSessionFactory factory) {
    ProviderFactory<OrganizationScimServerProvider> chosen =
        factory.getProviderFactory(OrganizationScimServerProvider.class);
    String id = chosen == null ? null : chosen.getId();
    if (WorkOS.SCIM_PROVIDER_ID.equals(id)) {
      log.infof("Organization SCIM server provider: %s", id);
    } else {
      log.warnf(
          "Organization SCIM server provider: %s, not %s; Directory Sync is not served",
          id, WorkOS.SCIM_PROVIDER_ID);
    }
  }

  @Override
  public void close() {}
}
