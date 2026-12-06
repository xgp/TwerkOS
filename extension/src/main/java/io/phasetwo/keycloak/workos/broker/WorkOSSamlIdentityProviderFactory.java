package io.phasetwo.keycloak.workos.broker;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import org.keycloak.Config;
import org.keycloak.broker.provider.IdentityProviderFactory;
import org.keycloak.broker.saml.SAMLIdentityProvider;
import org.keycloak.broker.saml.SAMLIdentityProviderConfig;
import org.keycloak.broker.saml.SAMLIdentityProviderFactory;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.saml.validators.DestinationValidator;

/** {@code workos-saml}: Keycloak's SAML provider that also answers on WorkOS's ACS URL. */
@AutoService(IdentityProviderFactory.class)
public class WorkOSSamlIdentityProviderFactory extends SAMLIdentityProviderFactory {
  private DestinationValidator validator;

  @Override
  public String getId() {
    return WorkOS.SAML_PROVIDER_ID;
  }

  @Override
  public String getName() {
    return "SAML v2.0 (migrated from WorkOS)";
  }

  @Override
  public void init(Config.Scope config) {
    super.init(config);
    validator = DestinationValidator.forProtocolMap(config.getArray("knownProtocols"));
  }

  @Override
  public SAMLIdentityProvider create(KeycloakSession session, IdentityProviderModel model) {
    return new WorkOSSamlIdentityProvider(
        session, new SAMLIdentityProviderConfig(model), validator);
  }
}
