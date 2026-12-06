package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Emails;
import io.phasetwo.keycloak.workos.core.Hostnames;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationConnectionEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.keycloak.models.IdentityProviderModel;

/**
 * The SSO connection migration tracker (plan Phase 6). For each migrated connection: its status,
 * the one change its IdP admin must make (the new ACS URL or redirect URI on the SSO host), the
 * message for that admin, and verification.
 *
 * <ul>
 *   <li>{@code no_change}: the connection's current URL is already on a hostname of this
 *       environment (computed).
 *   <li>{@code blocked}: the connection needs IdP details, or its IdP encrypts assertions and no
 *       encryption key pair was given (computed).
 *   <li>{@code not_started}, {@code sent}, {@code url_added}: set by the operator ({@code sent} also
 *       by sending the message).
 *   <li>{@code verified}: a sign-in arrived on the new URL, or the operator marked it.
 * </ul>
 */
public final class SsoTracker {
  public static final Set<String> SETTABLE = Set.of("not_started", "sent", "url_added", "verified");

  private final Ctx ctx;

  public SsoTracker(Ctx ctx) {
    this.ctx = ctx;
  }

  public WosMigrationConnectionEntity row(String connectionId, boolean create) {
    String id = ctx.realm.getId() + "|" + connectionId;
    WosMigrationConnectionEntity r = ctx.em.find(WosMigrationConnectionEntity.class, id);
    if (r == null && create) {
      r = new WosMigrationConnectionEntity();
      r.setId(id);
      r.setRealmId(ctx.realm.getId());
      r.setConnectionId(connectionId);
      r.setStatus("not_started");
      r.setUpdatedAt(ctx.now());
      ctx.em.persist(r);
      ctx.em.flush();
    }
    return r;
  }

  /** Records a connection the import made or updated, with the URL from its file entry. */
  void touch(String connectionId, Map<String, Object> entry) {
    WosMigrationConnectionEntity r = row(connectionId, true);
    if (entry != null) {
      Object url =
          "saml".equals(entry.get("type")) ? entry.get("acs_url") : entry.get("redirect_uri");
      if (url instanceof String s && !s.isBlank()) r.setCurrentAcsUrl(s);
    }
    r.setUpdatedAt(ctx.now());
  }

  private String ssoHost() {
    WosMigrationEntity m = new Migration(ctx).row();
    Object h = m == null ? null : Migration.settings(m).get("sso_host");
    if (h instanceof String s && !s.isBlank()) return s;
    return Hostnames.primary(ctx.realm);
  }

  private String scheme() {
    String o = ctx.origin();
    return o.startsWith("http://") ? "http" : "https";
  }

  /** The URL the IdP admin adds: on the SSO host, with the connection's external key. */
  public String newUrl(IdentityProviderModel idp) {
    String key = idp.getConfig().get(ConnectionImport.EXTERNAL_KEY);
    if (key == null)
      key = ConnectionImport.alias(String.valueOf(idp.getConfig().get(Directory.ID_ATTR)));
    String host = ssoHost();
    // an SSO host without a port is served on the environment's port (a non-default one in
    // development)
    if (!host.contains(":")) {
      int port = URI.create(ctx.origin()).getPort();
      if (port > 0) host = host + ":" + port;
    }
    boolean saml = io.phasetwo.keycloak.workos.WorkOS.SAML_PROVIDER_ID.equals(idp.getProviderId());
    return scheme() + "://" + host + (saml ? "/sso/saml/acs/" : "/sso/oidc/callback/") + key;
  }

  /** The status, computed where the plan says so. */
  public String status(IdentityProviderModel idp, WosMigrationConnectionEntity r) {
    if ("true".equals(idp.getConfig().get(ConnectionImport.NEEDS_DETAILS))) return "blocked";
    if ("true".equals(idp.getConfig().get(SpKeys.NEEDS_ENCRYPTION_KEY))) return "blocked";
    if (r != null && "verified".equals(r.getStatus())) return "verified";
    String current = r == null ? null : r.getCurrentAcsUrl();
    if (current != null) {
      try {
        String h = URI.create(current).getHost();
        if (h != null && Hostnames.serves(ctx.realm, h)) return "no_change";
      } catch (IllegalArgumentException ignored) {
      }
    }
    return r == null || r.getStatus() == null ? "not_started" : r.getStatus();
  }

  private List<IdentityProviderModel> migrated() {
    return new Directory(ctx)
        .allIdps()
        .filter(ConnectionFile::isMigrated)
        .filter(i -> i.getConfig().get(Directory.ID_ATTR) != null)
        .sorted(java.util.Comparator.comparing(i -> String.valueOf(i.getDisplayName())))
        .toList();
  }

  public IdentityProviderModel require(String connectionId) {
    IdentityProviderModel idp = new Directory(ctx).idpByConnectionId(connectionId);
    if (idp == null || !ConnectionFile.isMigrated(idp))
      throw new Migration.Refused("not_found", "No migrated connection " + connectionId + ".");
    return idp;
  }

  public List<Map<String, Object>> list() {
    List<Map<String, Object>> out = new ArrayList<>();
    for (IdentityProviderModel idp : migrated()) out.add(json(idp));
    return out;
  }

  public Map<String, Object> json(IdentityProviderModel idp) {
    String cid = idp.getConfig().get(Directory.ID_ATTR);
    WosMigrationConnectionEntity r = row(cid, false);
    Directory dir = new Directory(ctx);
    OrganizationModel o = dir.ownerOrg(idp);
    boolean saml = io.phasetwo.keycloak.workos.WorkOS.SAML_PROVIDER_ID.equals(idp.getProviderId());
    String current = r == null ? null : r.getCurrentAcsUrl();
    String currentHost = null;
    try {
      currentHost = current == null ? null : URI.create(current).getHost();
    } catch (IllegalArgumentException ignored) {
    }
    return Json.obj()
        .with("object", "migration_connection")
        .with("id", cid)
        .with("alias", idp.getAlias())
        .with("name", idp.getDisplayName())
        .with("organization_id", o == null ? null : dir.orgId(o))
        .with("organization_name", o == null ? null : dir.orgName(o))
        .with("type", saml ? "saml" : "oidc")
        .with("connection_type", dir.connectionType(idp))
        .with("enabled", idp.isEnabled())
        .with("status", status(idp, r))
        .with("current_url", current)
        .with("current_host", currentHost)
        .with("new_url", newUrl(idp))
        .with("sp_entity_id", saml ? idp.getConfig().get("entityId") : null)
        .with(
            "needs_idp_details", "true".equals(idp.getConfig().get(ConnectionImport.NEEDS_DETAILS)))
        .with("contact_email", contact(o, r))
        .with("note", r == null ? null : r.getNote())
        .with("sent_at", r == null ? null : Json.iso(r.getSentAt()))
        .with("verified_at", r == null ? null : Json.iso(r.getVerifiedAt()))
        .with("verified_url", r == null ? null : r.getVerifiedUrl());
  }

  private String contact(OrganizationModel o, WosMigrationConnectionEntity r) {
    if (r != null && r.getContactEmail() != null) return r.getContactEmail();
    String v = o == null ? null : o.getFirstAttribute(Importer.IT_CONTACTS_ATTR);
    return v == null || v.isBlank() ? null : v.split(",")[0].trim();
  }

  /** Sets the status, the contact or the note of a connection. */
  public Map<String, Object> patch(String connectionId, Map<String, Object> b) {
    IdentityProviderModel idp = require(connectionId);
    WosMigrationConnectionEntity r = row(connectionId, true);
    if (b.get("status") instanceof String s) {
      if (!SETTABLE.contains(s))
        throw new Migration.Refused(
            "invalid_status", "status is one of " + String.join(", ", SETTABLE));
      r.setStatus(s);
      if ("verified".equals(s)) r.setVerifiedAt(ctx.now());
    }
    if (b.containsKey("contact_email")) {
      Object e = b.get("contact_email");
      if (e != null && !(e instanceof String es && es.contains("@")))
        throw new Migration.Refused("invalid_email", "contact_email is an email address");
      r.setContactEmail(e == null ? null : ((String) e).trim());
    }
    if (b.containsKey("note")) {
      Object n = b.get("note");
      r.setNote(
          n == null
              ? null
              : String.valueOf(n).substring(0, Math.min(1000, String.valueOf(n).length())));
    }
    r.setUpdatedAt(ctx.now());
    return json(idp);
  }

  /** The message for the connection's IdP admin: the values to enter, nothing secret. */
  public String message(IdentityProviderModel idp) {
    Directory dir = new Directory(ctx);
    OrganizationModel o = dir.ownerOrg(idp);
    String org = o == null ? "your organization" : dir.orgName(o);
    String type = dir.connectionType(idp);
    boolean saml = io.phasetwo.keycloak.workos.WorkOS.SAML_PROVIDER_ID.equals(idp.getProviderId());
    String url = newUrl(idp);
    StringBuilder sb = new StringBuilder();
    sb.append("Hello,\n\n")
        .append("We are moving the single sign-on service behind ")
        .append(org)
        .append("'s ")
        .append(type)
        .append(
            " connection. One change is needed in your identity provider, and nothing else changes.\n\n");
    if (saml) {
      sb.append(
              "Add this Assertion Consumer Service (reply) URL to the application, next to the one it has now:\n\n    ")
          .append(url)
          .append("\n\n")
          .append("Keep these as they are:\n")
          .append("    SP entity ID (audience): ")
          .append(idp.getConfig().getOrDefault("entityId", "(unchanged)"))
          .append("\n    Signing certificate and metadata: unchanged\n\n");
    } else {
      sb.append("Add this redirect URI to the application, next to the one it has now:\n\n    ")
          .append(url)
          .append("\n\n")
          .append(
              "If you issued a client secret for this application before, please send a new one through your usual secure channel.\n\n");
    }
    String t = type.toLowerCase(Locale.ROOT);
    if (t.contains("azure") || t.contains("entra"))
      sb.append(
          "Microsoft Entra ID: Enterprise applications > the application > Single sign-on > Basic SAML Configuration > Reply URL > Add reply URL.\n\n");
    else if (t.contains("okta"))
      sb.append(
          "Okta: the application > General > SAML Settings > Edit > Show Advanced Settings > Other Requestable SSO URLs > add the URL.\n\n");
    else if (t.contains("google"))
      sb.append(
          "Google Workspace accepts a single ACS URL. Please reply with a time that suits you, and we will switch together.\n\n");
    sb.append("Please reply once it is added. Thank you.\n");
    return sb.toString();
  }

  /** Sends the message to the connection's contact, after the request commits. */
  public Map<String, Object> send(String connectionId) {
    IdentityProviderModel idp = require(connectionId);
    WosMigrationConnectionEntity r = row(connectionId, true);
    Directory dir = new Directory(ctx);
    OrganizationModel o = dir.ownerOrg(idp);
    String to = contact(o, r);
    if (to == null)
      throw new Migration.Refused("no_contact", "The connection has no IT contact: add one first.");
    String org = o == null ? "" : dir.orgName(o);
    Emails.send(
        ctx,
        null,
        to,
        "workos-migration-sso.ftl",
        "workosMigrationSsoSubject",
        List.of(org),
        Map.of("message", message(idp)));
    r.setSentAt(ctx.now());
    if ("not_started".equals(r.getStatus()) || r.getStatus() == null) r.setStatus("sent");
    r.setUpdatedAt(ctx.now());
    return json(idp);
  }

  /**
   * A sign-in for this provider arrived on {@code host} and {@code path}: verified when they are
   * the new URL's (the scheme and port are left out, as a proxy may change them).
   */
  public void signInArrived(IdentityProviderModel idp, String host, String path) {
    String cid = idp.getConfig().get(Directory.ID_ATTR);
    if (cid == null || host == null || path == null) return;
    URI expected;
    try {
      expected = URI.create(newUrl(idp));
    } catch (IllegalArgumentException e) {
      return;
    }
    if (!host.equalsIgnoreCase(expected.getHost())
        || !stripQuery(path).equals(expected.getRawPath())) return;
    WosMigrationConnectionEntity r = row(cid, true);
    if ("verified".equals(r.getStatus())) return;
    r.setStatus("verified");
    r.setVerifiedAt(ctx.now());
    r.setVerifiedUrl(host + path);
    r.setUpdatedAt(ctx.now());
  }

  private static String stripQuery(String u) {
    int i = u.indexOf('?');
    return i < 0 ? u : u.substring(0, i);
  }
}
