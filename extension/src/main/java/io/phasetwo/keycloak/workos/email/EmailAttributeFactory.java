// Copied from Auth.it
// (authit-extensions/authit-module/src/main/java/it/auth/keycloak/email/EmailAttributeFactory.java).
package io.phasetwo.keycloak.workos.email;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.email.AttributesBuilderProvider;
import io.phasetwo.keycloak.email.AttributesBuilderProviderFactory;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

/** {@code ext-email-attribute}: the branding in every email's attributes. */
@JBossLog
@AutoService(AttributesBuilderProviderFactory.class)
public class EmailAttributeFactory implements AttributesBuilderProviderFactory {

  public static final String ID = "ext-email-attribute";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public void close() {}

  @Override
  public AttributesBuilderProvider create(KeycloakSession session) {
    return new EmailAttribute(session);
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {}
}
