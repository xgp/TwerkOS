package io.phasetwo.keycloak.workos.auth;

import com.google.auto.service.AutoService;
import org.keycloak.credential.CredentialProviderFactory;
import org.keycloak.models.KeycloakSession;

/** The WorkOS password fallback of a migration (migration plan Phase 4). */
@AutoService(CredentialProviderFactory.class)
public class LegacyPasswordCredentialProviderFactory
    implements CredentialProviderFactory<LegacyPasswordCredentialProvider> {
  @Override
  public String getId() {
    return LegacyPasswordCredentialProvider.TYPE;
  }

  @Override
  public LegacyPasswordCredentialProvider create(KeycloakSession session) {
    return new LegacyPasswordCredentialProvider(session);
  }
}
