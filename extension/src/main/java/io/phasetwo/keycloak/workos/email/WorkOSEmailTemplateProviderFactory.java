package io.phasetwo.keycloak.workos.email;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.themes.theme.FreeMarkerAndMustacheEmailTemplateProvider;
import io.phasetwo.keycloak.themes.theme.FreeMarkerAndMustacheEmailTemplateProviderFactory;
import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.EmailLog;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.email.EmailException;
import org.keycloak.email.EmailTemplateProvider;
import org.keycloak.email.EmailTemplateProviderFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * {@code workos-email}: Phase Two's {@code freemarker-plus-mustache} template provider (so its
 * attributes builders run for every template, and the branding reaches every email) with the
 * environment's email toggles (implementation spec §8): an email type switched off is not sent,
 * whichever code asked for it. Selected with {@code --spi-email-template-provider=workos-email}.
 */
@JBossLog
@AutoService(EmailTemplateProviderFactory.class)
public class WorkOSEmailTemplateProviderFactory
    extends FreeMarkerAndMustacheEmailTemplateProviderFactory {
  public static final String ID = "workos-email";

  /** The email type of a template (and subject), or null for mail that is always sent. */
  public static String typeOf(String template, String subjectKey) {
    if (template == null) return null;
    return switch (template) {
      case "email-verification.ftl" -> "email_verification";
      case "password-reset.ftl", "workos-password-reset.ftl" -> "password_reset";
      case "otp-email.ftl" -> "magic_auth";
      case "workos-invitation.ftl" -> "invitation";
      case "workos-code.ftl" ->
          "workosEmailVerificationSubject".equals(subjectKey) ? "email_verification" : "magic_auth";
      default -> null;
    };
  }

  /** Whether an email type is switched on in this environment (setting {@code emails.<type>.enabled}). */
  public static boolean enabled(RealmModel realm, String type) {
    if (realm == null || type == null) return true;
    return !"false"
        .equalsIgnoreCase(
            realm.getAttribute(WorkOS.CONFIG_PREFIX + ".emails." + type + ".enabled"));
  }

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public EmailTemplateProvider create(KeycloakSession session) {
    return new Provider(session);
  }

  /** The template provider with the toggles, and a preview that renders without sending. */
  public static class Provider extends FreeMarkerAndMustacheEmailTemplateProvider {
    public Provider(KeycloakSession session) {
      super(session);
    }

    @Override
    public void send(
        String subjectFormatKey,
        List<Object> subjectAttributes,
        String bodyTemplate,
        Map<String, Object> bodyAttributes,
        String address)
        throws EmailException {
      String type = typeOf(bodyTemplate, subjectFormatKey);
      if (!enabled(realm, type)) {
        log.debugf(
            "Email %s is switched off in %s; not sent",
            type, realm == null ? null : realm.getName());
        EmailLog.record(session, realm, type, bodyTemplate, address, "not_sent", null);
        return;
      }
      try {
        super.send(subjectFormatKey, subjectAttributes, bodyTemplate, bodyAttributes, address);
        EmailLog.record(session, realm, type, bodyTemplate, address, "submitted", null);
      } catch (EmailException e) {
        EmailLog.record(session, realm, type, bodyTemplate, address, "failed", rootMessage(e));
        throw e;
      }
    }

    @Override
    public void send(
        String subjectFormatKey,
        List<Object> subjectAttributes,
        String bodyTemplate,
        Map<String, Object> bodyAttributes)
        throws EmailException {
      String type = typeOf(bodyTemplate, subjectFormatKey);
      String to = user == null ? null : user.getEmail();
      if (!enabled(realm, type)) {
        log.debugf(
            "Email %s is switched off in %s; not sent",
            type, realm == null ? null : realm.getName());
        EmailLog.record(session, realm, type, bodyTemplate, to, "not_sent", null);
        return;
      }
      try {
        super.send(subjectFormatKey, subjectAttributes, bodyTemplate, bodyAttributes);
        EmailLog.record(session, realm, type, bodyTemplate, to, "submitted", null);
      } catch (EmailException e) {
        EmailLog.record(session, realm, type, bodyTemplate, to, "failed", rootMessage(e));
        throw e;
      }
    }

    private static String rootMessage(Throwable e) {
      Throwable r = e;
      while (r.getCause() != null) r = r.getCause();
      return r.getClass().getSimpleName() + ": " + r.getMessage();
    }

    /** Renders a template with these attributes (a draft branding included), without sending it. */
    public Map<String, String> preview(
        String template,
        String subjectKey,
        List<Object> subjectAttributes,
        Map<String, Object> attributes)
        throws EmailException {
      Map<String, Object> attrs = new HashMap<>(this.attributes);
      attrs.putAll(attributes);
      EmailTemplate t = processTemplate(subjectKey, subjectAttributes, template, attrs);
      Map<String, String> out = new HashMap<>();
      out.put("subject", t.getSubject());
      out.put("html", t.getHtmlBody());
      out.put("text", t.getTextBody());
      return out;
    }
  }
}
