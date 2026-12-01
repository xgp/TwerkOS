// Copied from Auth.it
// (authit-extensions/authit-module/src/main/java/it/auth/keycloak/email/EmailAttribute.java);
// adapted: the attribute key is Branding.ATTR, and the display name is added.
package io.phasetwo.keycloak.workos.email;

import com.fasterxml.jackson.core.type.TypeReference;
import com.google.common.base.Strings;
import io.phasetwo.keycloak.email.AttributesBuilderProvider;
import io.phasetwo.keycloak.workos.core.Branding;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.email.EmailException;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.util.JsonSerialization;

/**
 * Adds the environment's branding to every email template's attributes as {@code branding} (the
 * JSON of {@value Branding#ATTR}) and {@code brandingDisplayName}. Phase Two's template provider
 * calls it for every template, FreeMarker ones included.
 */
@JBossLog
public class EmailAttribute implements AttributesBuilderProvider {

  private final KeycloakSession session;

  public EmailAttribute(KeycloakSession session) {
    this.session = session;
  }

  @Override
  public void updateAttributes(
      RealmModel realm, List<Object> subjectAttributes, Map<String, Object> bodyAttributes)
      throws EmailException {
    String dn = realm.getDisplayName();
    bodyAttributes.put("brandingDisplayName", Strings.isNullOrEmpty(dn) ? realm.getName() : dn);
    if (bodyAttributes.get("branding") instanceof Map<?, ?>) return; // a preview's draft
    String attr = realm.getAttribute(Branding.ATTR);
    if (Strings.isNullOrEmpty(attr)) {
      log.debug("branding attributes is null. cannot be set to email body.");
      return;
    }
    try {
      Map<String, Object> ba =
          JsonSerialization.readValue(attr, new TypeReference<Map<String, Object>>() {});
      bodyAttributes.put("branding", ba);
    } catch (Exception e) {
      log.warn("Problem adding branding attributes", e);
    }
  }

  @Override
  public void close() {}
}
