package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.email.WorkOSEmailTemplateProviderFactory;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.keycloak.email.EmailException;
import org.keycloak.email.EmailTemplateProvider;
import org.keycloak.models.UserModel;

/**
 * The admin UI's Developer settings (implementation spec §3, §8, §9.3, §5.8): the email toggles,
 * the SMTP provider and its test email, the Admin Portal settings, and the read-only Domains page.
 * Each group is read and saved whole.
 */
public final class DeveloperSettings {
  public static final String MASK = "********";
  private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

  private final Ctx ctx;

  public DeveloperSettings(Ctx ctx) {
    this.ctx = ctx;
  }

  // ------------------------------------------------------------------ email toggles (§8)

  public Map<String, Object> emails() {
    Map<String, Object> t = Json.obj();
    for (String type : WorkOS.EMAIL_TYPES)
      t.put(type, WorkOSEmailTemplateProviderFactory.enabled(ctx.realm, type));
    return Json.obj().with("object", "email_configuration").with("emails", t);
  }

  /** Sets the toggles given (booleans by email type); absent types stay as they are. */
  public Map<String, Object> setEmails(Map<String, Object> b) {
    Object e = b.get("emails");
    if (!(e instanceof Map<?, ?> m))
      throw WorkOSException.validation("emails", "emails must be an object of booleans");
    for (Map.Entry<?, ?> x : m.entrySet()) {
      String type = String.valueOf(x.getKey());
      if (!WorkOS.EMAIL_TYPES.contains(type))
        throw WorkOSException.validation("emails", "Unknown email type: " + type);
      if (!(x.getValue() instanceof Boolean on))
        throw WorkOSException.validation(type, type + " must be true or false");
      String key = WorkOS.CONFIG_EMAILS_PREFIX + type + ".enabled";
      if (on) ctx.realm.removeAttribute(key);
      else ctx.realm.setAttribute(key, "false");
    }
    return emails();
  }

  // ------------------------------------------------------------------ SMTP (§8)

  /** The realm's SMTP server, the password masked; {@code configured} false when there is none. */
  public Map<String, Object> smtp() {
    Map<String, String> c = ctx.realm.getSmtpConfig();
    boolean set = c != null && c.get("host") != null && !c.get("host").isBlank();
    Map<String, Object> j = Json.obj().with("object", "smtp").with("configured", set);
    if (!set) return j;
    j.put("host", c.get("host"));
    j.put("port", c.get("port") == null ? null : Integer.valueOf(c.get("port")));
    j.put("from", c.get("from"));
    j.put("from_display_name", c.get("fromDisplayName"));
    j.put("reply_to", c.get("replyTo"));
    j.put("auth", "true".equals(c.get("auth")));
    j.put("user", c.get("user"));
    j.put("password", c.get("password") == null || c.get("password").isBlank() ? null : MASK);
    j.put("starttls", "true".equals(c.get("starttls")));
    j.put("ssl", "true".equals(c.get("ssl")));
    return j;
  }

  /** Replaces the SMTP server. A password of {@link #MASK} keeps the stored one. */
  public Map<String, Object> setSmtp(Map<String, Object> b) {
    Map<String, String> errors = new LinkedHashMap<>();
    String host = str(b, "host");
    Object portO = b.get("port");
    int port = portO instanceof Number n ? n.intValue() : -1;
    String from = str(b, "from");
    String replyTo = str(b, "reply_to");
    boolean auth = Boolean.TRUE.equals(b.get("auth"));
    String user = str(b, "user");
    String password = str(b, "password");
    if (host == null || !host.matches("[A-Za-z0-9.-]+")) errors.put("host", "Enter a host name");
    if (port < 1 || port > 65535) errors.put("port", "Enter a port from 1 to 65535");
    if (from == null || !EMAIL.matcher(from).matches())
      errors.put("from", "Enter an email address");
    if (replyTo != null && !EMAIL.matcher(replyTo).matches())
      errors.put("reply_to", "Enter an email address");
    Map<String, String> old = ctx.realm.getSmtpConfig();
    if (auth && user == null) errors.put("user", "Enter the user name");
    if (auth && (password == null || (MASK.equals(password) && blank(old, "password"))))
      errors.put("password", "Enter the password");
    if (!errors.isEmpty()) throw validation(errors);
    Map<String, String> c = new HashMap<>();
    c.put("host", host);
    c.put("port", String.valueOf(port));
    c.put("from", from);
    if (str(b, "from_display_name") != null) c.put("fromDisplayName", str(b, "from_display_name"));
    if (replyTo != null) c.put("replyTo", replyTo);
    c.put("starttls", String.valueOf(Boolean.TRUE.equals(b.get("starttls"))));
    c.put("ssl", String.valueOf(Boolean.TRUE.equals(b.get("ssl"))));
    c.put("auth", String.valueOf(auth));
    if (auth) {
      c.put("user", user);
      c.put("password", MASK.equals(password) ? old.get("password") : password);
    }
    ctx.realm.setSmtpConfig(c);
    return smtp();
  }

  /** Removes the SMTP server: the environment then sends no email. */
  public Map<String, Object> clearSmtp() {
    ctx.realm.setSmtpConfig(new HashMap<>());
    return smtp();
  }

  /**
   * Sends Keycloak's SMTP test email to the team member, synchronously, so that a failure is shown.
   * Not an email type: the toggles do not apply.
   */
  public Map<String, Object> sendTest(UserModel teamMember) {
    if (teamMember == null || teamMember.getEmail() == null || teamMember.getEmail().isBlank())
      throw new WorkOSException(
          400,
          Json.obj()
              .with("code", "no_email")
              .with("message", "Your team account has no email address to send the test to."));
    Map<String, String> c = ctx.realm.getSmtpConfig();
    if (c == null || c.get("host") == null)
      throw new WorkOSException(
          400,
          Json.obj()
              .with("code", "smtp_not_configured")
              .with("message", "Configure the SMTP provider first."));
    try {
      ctx.session
          .getProvider(EmailTemplateProvider.class)
          .setRealm(ctx.realm)
          .setUser(teamMember)
          .sendSmtpTestEmail(c, teamMember);
    } catch (EmailException e) {
      Throwable root = e;
      while (root.getCause() != null) root = root.getCause();
      throw new WorkOSException(
          502,
          Json.obj()
              .with("code", "smtp_failed")
              .with("message", "The SMTP server refused the test email: " + root.getMessage()));
    }
    return Json.obj().with("object", "smtp_test").with("sent_to", teamMember.getEmail());
  }

  // ------------------------------------------------------------------ Admin Portal (§13, §5.8)

  public Map<String, Object> adminPortal() {
    return Json.obj()
        .with("object", "admin_portal_settings")
        .with("logo_redirect_url", ctx.realm.getAttribute(WorkOS.CONFIG_PORTAL_LOGO_URL))
        .with("success_url_sso", ctx.realm.getAttribute(WorkOS.CONFIG_PORTAL_SUCCESS_SSO))
        .with(
            "success_url_domain_verification",
            ctx.realm.getAttribute(WorkOS.CONFIG_PORTAL_SUCCESS_DOMAIN))
        .with("support_email", ctx.realm.getAttribute(WorkOS.CONFIG_PORTAL_SUPPORT_EMAIL))
        // phasetwo-admin-portal 0.66 and idp-wizard 0.63 read no return or success URL (§5.8)
        .with("urls_applied", false);
  }

  /** Saves the URLs given (null or empty removes one). Absent fields stay as they are. */
  public Map<String, Object> setAdminPortal(Map<String, Object> b) {
    Map<String, String> keys = new LinkedHashMap<>();
    keys.put("logo_redirect_url", WorkOS.CONFIG_PORTAL_LOGO_URL);
    keys.put("success_url_sso", WorkOS.CONFIG_PORTAL_SUCCESS_SSO);
    keys.put("success_url_domain_verification", WorkOS.CONFIG_PORTAL_SUCCESS_DOMAIN);
    Map<String, String> errors = new LinkedHashMap<>();
    boolean production = WorkOS.ENVIRONMENT_PRODUCTION.equals(new Environment(ctx).type());
    for (var k : keys.entrySet()) {
      if (!b.containsKey(k.getKey())) continue;
      String v = str(b, k.getKey());
      if (v != null && !url(v, production))
        errors.put(
            k.getKey(), production ? "Enter an https:// URL" : "Enter an http:// or https:// URL");
    }
    if (!errors.isEmpty()) throw validation(errors);
    for (var k : keys.entrySet()) {
      if (!b.containsKey(k.getKey())) continue;
      String v = str(b, k.getKey());
      if (v == null) ctx.realm.removeAttribute(k.getValue());
      else ctx.realm.setAttribute(k.getValue(), v);
    }
    return adminPortal();
  }

  /** Sets the Admin Portal support email of this environment (team settings, §10). */
  public void setSupportEmail(String email) {
    if (email == null || email.isBlank()) {
      ctx.realm.removeAttribute(WorkOS.CONFIG_PORTAL_SUPPORT_EMAIL);
      return;
    }
    if (!EMAIL.matcher(email.trim()).matches())
      throw WorkOSException.validation("support_email", "Enter an email address");
    ctx.realm.setAttribute(WorkOS.CONFIG_PORTAL_SUPPORT_EMAIL, email.trim());
  }

  private static boolean url(String v, boolean production) {
    try {
      URI u = URI.create(v);
      return u.getHost() != null
          && ("https".equals(u.getScheme()) || (!production && "http".equals(u.getScheme())));
    } catch (Exception e) {
      return false;
    }
  }

  // ------------------------------------------------------------------ Domains (§9.3)

  /** The four read-only cards of the Domains page, from the environment record. */
  public Map<String, Object> domains() {
    String host = ctx.realm.getAttribute(WorkOS.CONFIG_HOSTNAME);
    Map<String, String> smtp = ctx.realm.getSmtpConfig();
    String from = smtp == null ? null : smtp.get("from");
    String emailDomain =
        from != null && from.contains("@") ? from.substring(from.indexOf('@') + 1) : null;
    List<Map<String, Object>> cards = new ArrayList<>();
    cards.add(card("email", "Email", emailDomain));
    cards.add(card("admin_portal", "Admin Portal", ctx.realmUrl() + "/portal"));
    cards.add(card("authentication_api", "Authentication API", host));
    cards.add(card("authkit", "AuthKit", host));
    return Json.obj()
        .with("object", "domains")
        .with("environment_type", new Environment(ctx).type())
        .with("origin", ctx.origin())
        .with("hostname_aliases", Hostnames.aliases(ctx.realm))
        .with("issuer_host", Hostnames.issuerHost(ctx.realm))
        .with("data", cards);
  }

  private static Map<String, Object> card(String id, String name, String value) {
    return Json.obj().with("id", id).with("name", name).with("value", value).with("default", true);
  }

  // ------------------------------------------------------------------ helpers

  private static boolean blank(Map<String, String> m, String k) {
    return m == null || m.get(k) == null || m.get(k).isBlank();
  }

  private static String str(Map<String, Object> b, String k) {
    Object v = b.get(k);
    if (v == null) return null;
    String s = String.valueOf(v).trim();
    return s.isEmpty() ? null : s;
  }

  private static WorkOSException validation(Map<String, String> errors) {
    List<Object> errs = new ArrayList<>();
    errors.forEach((f, m) -> errs.add(Json.obj().with("field", f).with("code", m)));
    return new WorkOSException(
        422, Json.obj().with("message", "Validation failed").with("errors", errs));
  }
}
