package io.phasetwo.keycloak.workos.broker;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import org.keycloak.broker.oidc.OIDCIdentityProvider;
import org.keycloak.broker.oidc.OIDCIdentityProviderConfig;
import org.keycloak.broker.oidc.OIDCIdentityProviderFactory;
import org.keycloak.broker.provider.IdentityProviderFactory;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;

/** {@code workos-oidc}: Keycloak's OIDC provider that keeps WorkOS's redirect URI. */
@AutoService(IdentityProviderFactory.class)
public class WorkOSOidcIdentityProviderFactory extends OIDCIdentityProviderFactory {
  @Override
  public String getId() {
    return WorkOS.OIDC_PROVIDER_ID;
  }

  @Override
  public String getName() {
    return "OpenID Connect v1.0 (migrated from WorkOS)";
  }

  @Override
  public OIDCIdentityProvider create(KeycloakSession session, IdentityProviderModel model) {
    return new WorkOSOidcIdentityProvider(session, new OIDCIdentityProviderConfig(model));
  }
}
