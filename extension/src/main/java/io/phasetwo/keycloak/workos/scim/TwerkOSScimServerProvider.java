package io.phasetwo.keycloak.workos.scim;

import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServer;
import io.phasetwo.service.scim.PhasetwoOrganizationScimServerProvider;
import org.keycloak.models.KeycloakSession;

/**
 * The {@code twerkos} organization SCIM provider. keycloak-orgs 0.210: Phase Two's provider returns
 * an anonymous {@link OrganizationScimServer} and keeps {@code createScimContext} private, so its
 * server cannot be subclassed; this provider takes it from {@code super.getScimServer} and wraps it
 * in {@link TwerkOSScimServer} (plan §5.1, Phase 0.4–0.5).
 */
public class TwerkOSScimServerProvider extends PhasetwoOrganizationScimServerProvider {

  public TwerkOSScimServerProvider(KeycloakSession session) {
    super(session);
  }

  @Override
  public OrganizationScimServer getScimServer(KeycloakSession session) {
    // keycloak-orgs 0.210: Phase Two's server (its context lookup, its groups from organization
    // roles) is reached only through its provider class; re-read on a keycloak-orgs bump.
    return new TwerkOSScimServer(super.getScimServer(session));
  }
}
