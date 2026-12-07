package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Connections;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.service.model.OrganizationModel;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.keycloak.models.IdentityProviderMapperModel;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.IdentityProviderSyncMode;

/**
 * Turns a WorkOS connection into an organization identity provider (plan §6.3 "connections",
 * Phase 5): {@code workos-saml} or {@code workos-oidc}, keeping the connection ID ({@code workos.id})
 * and answering on WorkOS's URLs ({@code legacyAcsUrl}, {@code legacyRedirectUri}, {@code
 * workosExternalKey}) as given by the connection file (§6.6, {@link ConnectionFile}). WorkOS's API
 * returns no IdP configuration, so without a file entry the provider is created disabled and the
 * item says "needs IdP details".
 */
public final class ConnectionImport {
  /** IdP config: the ACS URL the IdP has registered (WorkOS's, or the customer's own host). */
  public static final String LEGACY_ACS_URL = "legacyAcsUrl";

  /** IdP config: the OIDC redirect URI the IdP has registered. */
  public static final String LEGACY_REDIRECT_URI = "legacyRedirectUri";

  /** IdP config: the last path segment of WorkOS's URLs for the connection. */
  public static final String EXTERNAL_KEY = "workosExternalKey";

  /** IdP config: the connection is waiting for its IdP details (no connection file entry). */
  public static final String NEEDS_DETAILS = "workos.needs_idp_details";

  private final Ctx ctx;

  public ConnectionImport(Ctx ctx) {
    this.ctx = ctx;
  }

  static boolean isSaml(String connectionType) {
    return connectionType != null && connectionType.endsWith("SAML");
  }

  static boolean isOidc(String connectionType) {
    return connectionType != null
        && (connectionType.endsWith("OIDC") || connectionType.endsWith("Oidc"));
  }

  /** Creates or updates the provider for a WorkOS connection; returns notes. */
  public List<String> importConnection(Map<String, Object> w) {
    String id = String.valueOf(w.get("id"));
    String type =
        w.get("connection_type") == null ? null : String.valueOf(w.get("connection_type"));
    List<String> notes = new ArrayList<>();
    if (!isSaml(type) && !isOidc(type))
      throw new IllegalArgumentException(
          "connection type " + type + " is not an enterprise SAML or OIDC connection");
    Directory dir = new Directory(ctx);
    OrganizationModel org =
        w.get("organization_id") == null
            ? null
            : dir.orgByPublicId(String.valueOf(w.get("organization_id")));
    if (org == null)
      throw new IllegalArgumentException(
          "organization " + w.get("organization_id") + " is not imported");
    IdentityProviderModel idp = dir.idpByConnectionId(id);
    String providerId = isSaml(type) ? WorkOS.SAML_PROVIDER_ID : WorkOS.OIDC_PROVIDER_ID;
    boolean created = idp == null;
    if (created) {
      idp = new IdentityProviderModel();
      idp.setAlias(alias(id));
      idp.setProviderId(providerId);
      idp.setTrustEmail(true);
      idp.setStoreToken(false);
      idp.setFirstBrokerLoginFlowId(
          ctx.realm.getFirstBrokerLoginFlow() == null
              ? null
              : ctx.realm.getFirstBrokerLoginFlow().getId());
      idp.getConfig().put(Directory.ID_ATTR, id);
      idp.getConfig().put("syncMode", IdentityProviderSyncMode.IMPORT.name());
    } else if (!providerId.equals(idp.getProviderId()))
      throw new ImportConflict(
          "connection "
              + id
              + " is already a "
              + idp.getProviderId()
              + " provider ("
              + idp.getAlias()
              + ")");
    Map<String, String> c = idp.getConfig();
    idp.setDisplayName(w.get("name") == null ? id : String.valueOf(w.get("name")));
    c.put(Directory.CONNECTION_TYPE_KEY, type);
    c.put(Directory.ORG_OWNER_CONFIG_KEY, org.getId());
    c.put(
        "home.idp.discovery.domains", String.join("##", new java.util.TreeSet<>(org.getDomains())));
    Map<String, Object> entry = new ConnectionFile(ctx).take(id);
    boolean active = "active".equals(w.get("state"));
    if (entry != null) {
      applyEntry(idp, isSaml(type), entry, notes);
      c.remove(NEEDS_DETAILS);
    } else if (created || "true".equals(c.get(NEEDS_DETAILS))) {
      c.put(NEEDS_DETAILS, "true");
      notes.add("needs IdP details: upload a connection file entry for " + id);
    }
    // a provider without its IdP details cannot sign anyone in
    idp.setEnabled(active && !"true".equals(c.get(NEEDS_DETAILS)));
    if (created) {
      ctx.session.identityProviders().create(idp);
      dir.connectionId(ctx.session.identityProviders().getByAlias(idp.getAlias()));
      if (entry != null) mappers(idp.getAlias(), isSaml(type), entry);
    } else {
      ctx.session.identityProviders().update(idp);
      if (entry != null) mappers(idp.getAlias(), isSaml(type), entry);
    }
    if (!active) notes.add("inactive on WorkOS: imported disabled");
    new SsoTracker(ctx).touch(id, entry);
    return notes;
  }

  /** Alias of an imported connection's provider: the connection ID, lower case. */
  static String alias(String connectionId) {
    return connectionId.toLowerCase(Locale.ROOT).replace('_', '-');
  }

  /** The connection's external key: the last segment of its WorkOS ACS URL or redirect URI. */
  static String externalKey(String url) {
    if (url == null || url.isBlank()) return null;
    try {
      String p = URI.create(url.trim()).getPath();
      String[] parts = p.split("/");
      return parts.length == 0 ? null : parts[parts.length - 1];
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private void applyEntry(
      IdentityProviderModel idp, boolean saml, Map<String, Object> e, List<String> notes) {
    Map<String, String> c = idp.getConfig();
    if (saml) {
      Map<String, String> parsed = null;
      if (str(e, "idp_metadata_url") != null)
        parsed = Connections.imported(ctx, "saml", str(e, "idp_metadata_url"));
      else if (str(e, "idp_metadata_xml") != null) parsed = parseXml(str(e, "idp_metadata_xml"));
      if (parsed != null) c.putAll(parsed);
      else if (str(e, "idp_metadata_url") != null)
        notes.add(
            "the IdP metadata URL could not be read: the entity ID, SSO URL and certificate from the file are used");
      if (str(e, "idp_entity_id") != null) c.put("idpEntityId", str(e, "idp_entity_id"));
      if (str(e, "idp_sso_url") != null) c.put("singleSignOnServiceUrl", str(e, "idp_sso_url"));
      if (str(e, "idp_certificate") != null)
        c.put(
            "signingCertificate",
            str(e, "idp_certificate")
                .replaceAll("-----(BEGIN|END) CERTIFICATE-----", "")
                .replaceAll("\\s", ""));
      if (str(e, "sp_entity_id") != null) c.put("entityId", str(e, "sp_entity_id"));
      if (str(e, "acs_url") != null) {
        c.put(LEGACY_ACS_URL, str(e, "acs_url"));
        c.put(EXTERNAL_KEY, externalKey(str(e, "acs_url")));
      }
      c.put("validateSignature", "true");
      c.put("postBindingResponse", "true");
      c.put("postBindingAuthnRequest", "true");
      c.putIfAbsent("nameIDPolicyFormat", "urn:oasis:names:tc:SAML:1.1:nameid-format:unspecified");
      c.putIfAbsent("principalType", "SUBJECT");
      if (c.get("singleSignOnServiceUrl") == null || c.get("signingCertificate") == null) {
        c.put(NEEDS_DETAILS, "true");
        notes.add(
            "needs IdP details: the file entry has no usable IdP metadata, SSO URL or certificate");
      }
      notes.addAll(new SpKeys(ctx).apply(idp, e));
    } else {
      Map<String, String> parsed =
          str(e, "discovery_url") == null
              ? null
              : Connections.imported(ctx, "oidc", str(e, "discovery_url"));
      if (parsed != null) c.putAll(parsed);
      else notes.add("the discovery URL could not be read");
      if (str(e, "client_id") != null) c.put("clientId", str(e, "client_id"));
      if (str(e, "client_secret") != null) c.put("clientSecret", str(e, "client_secret"));
      else notes.add("no client secret: the IdP admin issues a new one");
      c.put("clientAuthMethod", "client_secret_post");
      c.put("validateSignature", "true");
      c.put("useJwksUrl", "true");
      c.putIfAbsent("defaultScope", "openid email profile");
      if (str(e, "redirect_uri") != null) {
        c.put(LEGACY_REDIRECT_URI, str(e, "redirect_uri"));
        c.put(EXTERNAL_KEY, externalKey(str(e, "redirect_uri")));
      }
      if (c.get("authorizationUrl") == null
          || c.get("clientId") == null
          || c.get("clientSecret") == null) c.put(NEEDS_DETAILS, "true");
    }
  }

  private Map<String, String> parseXml(String xml) {
    try {
      var factory =
          (org.keycloak.broker.provider.IdentityProviderFactory<?>)
              ctx.session
                  .getKeycloakSessionFactory()
                  .getProviderFactory(org.keycloak.broker.provider.IdentityProvider.class, "saml");
      return factory.parseConfig(ctx.session, xml);
    } catch (Exception ex) {
      return null;
    }
  }

  /** The attribute mappers: email, first and last name, from the file's attribute map. */
  private void mappers(String alias, boolean saml, Map<String, Object> e) {
    Map<?, ?> map = e.get("attribute_map") instanceof Map<?, ?> m ? m : Map.of();
    String[][] pairs = {
      {"email", "email", saml ? "email" : "email"},
      {"firstName", "first_name", saml ? "firstName" : "given_name"},
      {"lastName", "last_name", saml ? "lastName" : "family_name"}
    };
    var existing = ctx.session.identityProviders().getMappersByAliasStream(alias).toList();
    for (String[] p : pairs) {
      String attr = map.get(p[1]) instanceof String s && !s.isBlank() ? s : p[2];
      String name = "workos-" + p[0];
      IdentityProviderMapperModel m =
          existing.stream().filter(x -> name.equals(x.getName())).findFirst().orElse(null);
      boolean add = m == null;
      if (add) {
        m = new IdentityProviderMapperModel();
        m.setName(name);
        m.setIdentityProviderAlias(alias);
      }
      m.setIdentityProviderMapper(
          saml ? "saml-user-attribute-idp-mapper" : "oidc-user-attribute-idp-mapper");
      m.setConfig(
          new java.util.HashMap<>(
              saml
                  ? Map.of("syncMode", "INHERIT", "attribute.name", attr, "user.attribute", p[0])
                  : Map.of("syncMode", "INHERIT", "claim", attr, "user.attribute", p[0])));
      if (add) ctx.session.identityProviders().createMapper(m);
      else ctx.session.identityProviders().updateMapper(m);
    }
  }

  static String str(Map<String, Object> e, String k) {
    Object v = e.get(k);
    return v instanceof String s && !s.isBlank() ? s.trim() : null;
  }
}
