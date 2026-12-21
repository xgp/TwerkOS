package io.phasetwo.keycloak.workos.broker;

import com.google.auto.service.AutoService;
import org.keycloak.broker.provider.IdentityProviderFactory;
import org.keycloak.broker.saml.SAMLIdentityProviderFactory;

/**
 * Keycloak's {@code saml} provider, replaced by this extension's (D-135): the connections made in
 * TwerkOS (idp-wizard, the Admin Portal, Keycloak's admin console) are {@code saml} providers, and
 * an IdP-initiated sign-in must reach {@link WorkOSSamlEndpoint} through them too. A provider with
 * the same id from an extension wins over Keycloak's own; without the {@code workos-saml}
 * settings (a WorkOS ACS URL, an imported signing key) it behaves as Keycloak's.
 */
@AutoService(IdentityProviderFactory.class)
public class SamlIdentityProviderFactory extends WorkOSSamlIdentityProviderFactory {
  @Override
  public String getId() {
    return SAMLIdentityProviderFactory.PROVIDER_ID;
  }

  @Override
  public String getName() {
    return "SAML v2.0";
  }
}
