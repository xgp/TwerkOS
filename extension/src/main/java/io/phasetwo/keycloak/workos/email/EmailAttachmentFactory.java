// Copied from Auth.it
// (authit-extensions/authit-module/src/main/java/it/auth/keycloak/email/EmailAttachmentFactory.java).
package io.phasetwo.keycloak.workos.email;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.email.MessageBuilderProvider;
import io.phasetwo.keycloak.email.MessageBuilderProviderFactory;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

/** {@code ext-email-attachment}: the branding's logo attached inline to every email. */
@AutoService(MessageBuilderProviderFactory.class)
public class EmailAttachmentFactory implements MessageBuilderProviderFactory {

  public static final String ID = "ext-email-attachment";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public void close() {}

  @Override
  public MessageBuilderProvider create(KeycloakSession session) {
    return new EmailAttachment(session);
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {}
}
