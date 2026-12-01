package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.models.IdentityProviderMapperModel;
import org.keycloak.models.IdentityProviderModel;

/**
 * The admin UI's SSO connection page (implementation spec 5.7, UI-D8): a read view of an
 * organization's Keycloak identity provider in WorkOS's terms, and the few direct edits the page
 * offers (rename, enable or disable, delete, Edit configuration). Guided setup stays in idp-wizard.
 */
public final class Connections {
  /** Secrets come back as this placeholder; a save that sends it back keeps the stored value. */
  public static final String MASK = "********";

  /** A certificate expiring within this many days is flagged. */
  public static final int CERT_WARNING_DAYS = 90;

  public static final Set<String> OIDC_AUTH_METHODS =
      Set.of("client_secret_basic", "client_secret_post", "private_key_jwt");

  public static final List<String> OIDC_ALGORITHMS =
      List.of(
          "RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512", "EdDSA",
          "HS256", "HS384", "HS512");

  /**
   * The enterprise providers of idp-wizard 0.63 ({@code data/providers}) with the SSO protocols each
   * offers; checked against the JAR on a version bump (spec 5.7). LDAP, SCIM and OAuth-only entries
   * are not SSO connections and are left out.
   */
  public static final List<Map<String, Object>> WIZARD_PROVIDERS =
      List.of(
          p("adfs", "Microsoft AD FS", "saml"),
          p("adp", "ADP", "oidc"),
          p("auth0", "Auth0", "saml", "oidc"),
          p("aws", "AWS", "saml"),
          p("cas", "CAS", "saml"),
          p("classlink", "ClassLink", "saml"),
          p("clever", "Clever", "oidc"),
          p("cloudflare", "Cloudflare", "saml"),
          p("openid", "Custom OIDC", "oidc"),
          p("saml", "Custom SAML", "saml"),
          p("cyberark", "CyberArk", "saml"),
          p("duo", "Duo", "saml"),
          p("entraid", "Entra ID (Azure AD)", "saml", "oidc"),
          p("google", "Google Workspace", "saml", "oidc"),
          p("jumpcloud", "JumpCloud", "saml"),
          p("keycloak", "Keycloak", "saml"),
          p("lastpass", "LastPass", "saml"),
          p("logingov", "Login.gov", "oidc"),
          p("miniorange", "miniOrange", "saml"),
          p("netiq", "NetIQ", "saml"),
          p("okta", "Okta", "saml", "oidc"),
          p("onelogin", "OneLogin", "saml"),
          p("oracle", "Oracle", "saml"),
          p("pingfederate", "PingFederate", "saml"),
          p("pingone", "PingOne", "saml"),
          p("rippling", "Rippling", "saml"),
          p("salesforce", "Salesforce", "saml", "oidc"),
          p("shibboleth", "Shibboleth", "saml"),
          p("simplesamlphp", "SimpleSAMLphp", "saml"),
          p("vmware", "VMware Workspace ONE", "saml"));

  private static Map<String, Object> p(String id, String name, String... protocols) {
    return Json.obj().with("id", id).with("name", name).with("protocols", List.of(protocols));
  }

  /** Whether the wizard offers this provider with this protocol. */
  public static boolean wizardOffers(String provider, String protocol) {
    return WIZARD_PROVIDERS.stream()
        .anyMatch(
            x -> x.get("id").equals(provider) && ((List<?>) x.get("protocols")).contains(protocol));
  }

  private final Ctx ctx;
  private final Directory dir;

  public Connections(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
  }

  /** The enterprise connection with this {@code conn_…} ID, or a WorkOS not-found error. */
  public IdentityProviderModel require(String id) {
    IdentityProviderModel idp = id == null ? null : dir.idpByConnectionId(id);
    if (idp == null || !Directory.isEnterprise(idp))
      throw WorkOSException.notFound("Connection", id);
    return idp;
  }

  /**
   * The connections of an organization for its Features tab, disabled ones included: the WorkOS
   * object with the admin UI's state (Active only when enabled and fully configured).
   */
  public List<Map<String, Object>> ofOrganization(OrganizationModel o) {
    String orgId = o.getId();
    List<Map<String, Object>> out = new ArrayList<>();
    dir.allIdps()
        .filter(idp -> Directory.isEnterprise(idp) && Directory.ownerOrgIds(idp).contains(orgId))
        .forEach(
            idp -> {
              Map<String, Object> j = new LinkedHashMap<>(dir.connectionJson(idp));
              j.put("enabled", idp.isEnabled());
              j.put("state", idp.isEnabled() && complete(idp) ? "active" : "inactive");
              out.add(j);
            });
    return out;
  }

  static boolean saml(IdentityProviderModel idp) {
    return "saml".equals(idp.getProviderId());
  }

  /** SAML: an SSO URL and a certificate; OIDC: an issuer (or endpoints) and a client ID. */
  public static boolean complete(IdentityProviderModel idp) {
    Map<String, String> c = idp.getConfig();
    if (saml(idp))
      return notBlank(c.get("singleSignOnServiceUrl")) && notBlank(c.get("signingCertificate"));
    return (notBlank(c.get("issuer")) || notBlank(c.get("authorizationUrl")))
        && notBlank(c.get("clientId"));
  }

  private static boolean notBlank(String s) {
    return s != null && !s.isBlank();
  }

  /** The connection page's view (spec 5.7 table). */
  public Map<String, Object> view(IdentityProviderModel idp) {
    Map<String, Object> j = new LinkedHashMap<>(dir.connectionJson(idp));
    OrganizationModel o = dir.ownerOrg(idp);
    Map<String, String> c = idp.getConfig();
    boolean saml = saml(idp);
    boolean complete = complete(idp);
    String endpoint = ctx.realmUrl() + "/broker/" + idp.getAlias() + "/endpoint";
    j.put("organization_name", o == null ? null : dir.orgName(o));
    j.put("protocol", saml ? "saml" : "oidc");
    j.put("enabled", idp.isEnabled());
    j.put("configuration_complete", complete);
    // the WorkOS state: Active only when enabled and fully configured
    j.put("state", idp.isEnabled() && complete ? "active" : "inactive");
    if (saml) {
      String entityId = c.get("entityId");
      j.put(
          "service_provider",
          Json.obj()
              .with("entity_id", notBlank(entityId) ? entityId : ctx.realmUrl())
              .with("acs_url", endpoint)
              .with("metadata_url", endpoint + "/descriptor"));
      String certs = c.get("signingCertificate");
      j.put(
          "identity_provider",
          Json.obj()
              .with("metadata_url", c.get("metadataDescriptorUrl"))
              .with("entity_id", c.get("idpEntityId"))
              .with("sso_url", c.get("singleSignOnServiceUrl"))
              .with("certificates", certificates(certs)));
    } else {
      j.put("service_provider", Json.obj().with("redirect_uri", endpoint));
      String secret = c.get("clientSecret");
      j.put(
          "identity_provider",
          Json.obj()
              .with("discovery_endpoint", discovery(c.get("issuer")))
              .with("issuer", c.get("issuer"))
              .with("client_id", c.get("clientId"))
              .with("client_secret", notBlank(secret) ? MASK : null)
              .with("auth_method", authMethod(c.get("clientAuthMethod")))
              .with(
                  "signing_algorithm",
                  notBlank(c.get("clientAssertionSigningAlg"))
                      ? c.get("clientAssertionSigningAlg")
                      : "RS256")
              .with("use_userinfo", !"true".equals(c.get("disableUserInfo")))
              .with("require_pkce", "true".equals(c.get("pkceEnabled"))));
    }
    j.put("attribute_mapping", attributeMapping(idp, saml));
    return j;
  }

  private static String discovery(String issuer) {
    if (!notBlank(issuer)) return null;
    return issuer.replaceAll("/+$", "") + "/.well-known/openid-configuration";
  }

  private static String authMethod(String kc) {
    if (kc == null) return "client_secret_basic";
    return switch (kc) {
      case "client_secret_post" -> "client_secret_post";
      case "private_key_jwt" -> "private_key_jwt";
      default -> "client_secret_basic";
    };
  }

  /** Each certificate with its subject and expiry; a warning when it ends within 90 days. */
  public List<Map<String, Object>> certificates(String pemList) {
    List<Map<String, Object>> out = new ArrayList<>();
    if (!notBlank(pemList)) return out;
    for (String one : pemList.split(",")) {
      String b64 =
          one.replaceAll("-----(BEGIN|END) CERTIFICATE-----", "").replaceAll("\\s", "").trim();
      if (b64.isEmpty()) continue;
      Map<String, Object> m = Json.obj();
      try {
        X509Certificate x =
            (X509Certificate)
                CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(b64)));
        long exp = x.getNotAfter().getTime();
        m.put("subject", x.getSubjectX500Principal().getName());
        m.put("expires_at", Json.iso(exp));
        m.put("expiring_soon", exp - ctx.now() < CERT_WARNING_DAYS * 86_400_000L);
        m.put("expired", exp < ctx.now());
      } catch (Exception e) {
        m.put("subject", null);
        m.put("expires_at", null);
        m.put("error", "This certificate could not be read");
      }
      out.add(m);
    }
    return out;
  }

  /**
   * The attribute mapping, read-only in P1: the IdP field each profile attribute is imported from
   * (the identity provider's attribute-importer mappers), with WorkOS's defaults where none is set.
   */
  private List<Map<String, Object>> attributeMapping(IdentityProviderModel idp, boolean saml) {
    Map<String, String> found = new LinkedHashMap<>();
    ctx.session
        .identityProviders()
        .getMappersByAliasStream(idp.getAlias())
        .forEach(
            (IdentityProviderMapperModel m) -> {
              Map<String, String> mc = m.getConfig();
              String target = mc.get("user.attribute");
              String source = saml ? mc.get("attribute.name") : mc.get("claim");
              if (target != null && notBlank(source)) found.putIfAbsent(target, source);
            });
    List<Map<String, Object>> rows = new ArrayList<>();
    rows.add(row("idpId", saml ? "NameID" : "sub", true));
    rows.add(row("email", found.getOrDefault("email", saml ? "email" : "email"), true));
    rows.add(
        row("firstName", found.getOrDefault("firstName", saml ? "firstName" : "given_name"), true));
    rows.add(
        row("lastName", found.getOrDefault("lastName", saml ? "lastName" : "family_name"), true));
    return rows;
  }

  private static Map<String, Object> row(String attr, String field, boolean required) {
    return Json.obj().with("attribute", attr).with("idp_field", field).with("required", required);
  }

  // ------------------------------------------------------------------ edits

  public Map<String, Object> rename(String id, String name) {
    IdentityProviderModel idp = require(id);
    if (name == null || name.isBlank()) throw WorkOSException.validation("name", "Enter a name");
    if (name.trim().length() > 255)
      throw WorkOSException.validation("name", "At most 255 characters");
    idp.setDisplayName(name.trim());
    ctx.session.identityProviders().update(idp);
    return view(idp);
  }

  /** Enables or disables the connection; emits {@code connection.activated}/{@code deactivated}. */
  public Map<String, Object> setEnabled(String id, boolean enabled) {
    IdentityProviderModel idp = require(id);
    if (idp.isEnabled() == enabled) return view(idp);
    idp.setEnabled(enabled);
    ctx.session.identityProviders().update(idp);
    OrganizationModel o = dir.ownerOrg(idp);
    new Events(ctx)
        .emit(
            enabled ? "connection.activated" : "connection.deactivated",
            dir.connectionJson(idp),
            o == null ? null : o.getId(),
            null);
    return view(idp);
  }

  /** Deletes the connection as Keycloak's admin removal does; emits {@code connection.deleted}. */
  public Map<String, Object> delete(String id) {
    IdentityProviderModel idp = require(id);
    Map<String, Object> json = dir.connectionJson(idp);
    OrganizationModel owner = dir.ownerOrg(idp);
    // federated links first, then the provider and its mappers
    ctx.session.users().preRemove(ctx.realm, idp);
    ctx.session.identityProviders().remove(idp.getAlias());
    dir.forgetId("connection", idp.getAlias());
    new Events(ctx).emit("connection.deleted", json, owner == null ? null : owner.getId(), null);
    return json;
  }

  /**
   * Edit configuration with WorkOS's form fields (spec 5.7). SAML: {@code saml_idp_metadata_url}
   * (dynamic) or {@code saml_entity_id}, {@code saml_idp_url} and {@code certificate} (manual). OIDC:
   * {@code discovery_endpoint}, {@code client_id}, {@code client_secret} (the mask keeps it), {@code
   * auth_method}, {@code signing_algorithm}, {@code use_userinfo}, {@code require_pkce}.
   */
  public Map<String, Object> configure(String id, Map<String, Object> b) {
    IdentityProviderModel idp = require(id);
    Map<String, String> c = idp.getConfig();
    Map<String, String> errors = new LinkedHashMap<>();
    if (saml(idp)) {
      String mode = str(b, "mode", "manual");
      if ("dynamic".equals(mode)) {
        String url = str(b, "saml_idp_metadata_url", null);
        if (!allowedUrl(url)) errors.put("saml_idp_metadata_url", urlMessage());
        else {
          Map<String, String> parsed = imported(idp, url);
          if (parsed == null || !notBlank(parsed.get("singleSignOnServiceUrl")))
            errors.put("saml_idp_metadata_url", "Could not read SAML metadata at this URL");
          else {
            c.putAll(parsed);
            c.put("metadataDescriptorUrl", url);
          }
        }
      } else {
        String entity = str(b, "saml_entity_id", null);
        String sso = str(b, "saml_idp_url", null);
        String cert = str(b, "certificate", null);
        if (!notBlank(entity)) errors.put("saml_entity_id", "Enter the IdP URI (Entity ID)");
        if (!allowedUrl(sso)) errors.put("saml_idp_url", urlMessage());
        if (notBlank(cert)) {
          String b64 =
              cert.replaceAll("-----(BEGIN|END) CERTIFICATE-----", "").replaceAll("\\s", "");
          List<Map<String, Object>> parsed = certificates(b64);
          if (parsed.isEmpty() || parsed.get(0).get("error") != null)
            errors.put("certificate", "This is not an X.509 certificate");
          else c.put("signingCertificate", b64);
        } else if (!notBlank(c.get("signingCertificate")))
          errors.put("certificate", "Upload the IdP's X.509 certificate");
        if (errors.isEmpty()) {
          c.put("idpEntityId", entity);
          c.put("singleSignOnServiceUrl", sso);
          c.put("validateSignature", "true");
          c.remove("metadataDescriptorUrl");
        }
      }
    } else {
      String disc = str(b, "discovery_endpoint", null);
      String clientId = str(b, "client_id", null);
      String secret = str(b, "client_secret", null);
      String method = str(b, "auth_method", "client_secret_basic");
      String alg = str(b, "signing_algorithm", "RS256");
      Map<String, String> parsed = null;
      if (!allowedUrl(disc)) errors.put("discovery_endpoint", urlMessage());
      else {
        parsed = imported(idp, disc);
        if (parsed == null || !notBlank(parsed.get("authorizationUrl")))
          errors.put("discovery_endpoint", "Could not read an OpenID configuration at this URL");
      }
      if (!notBlank(clientId)) errors.put("client_id", "Enter the client ID");
      if (!OIDC_AUTH_METHODS.contains(method))
        errors.put("auth_method", "Pick an authentication method");
      if (!OIDC_ALGORITHMS.contains(alg))
        errors.put("signing_algorithm", "Pick a signing algorithm");
      else if ("private_key_jwt".equals(method) && alg.startsWith("HS"))
        errors.put("signing_algorithm", "Private key JWT requires an asymmetric signing algorithm");
      if (!MASK.equals(secret) && !"private_key_jwt".equals(method) && !notBlank(secret))
        errors.put("client_secret", "Enter the client secret");
      if (errors.isEmpty()) {
        // issuer, endpoints and keys, as Keycloak's own "Import from URL" sets them
        c.putAll(parsed);
        c.put("clientId", clientId);
        if (!MASK.equals(secret) && secret != null) c.put("clientSecret", secret);
        c.put("clientAuthMethod", method);
        c.put("clientAssertionSigningAlg", alg);
        c.put("validateSignature", "true");
        c.put("useJwksUrl", "true");
        c.put("disableUserInfo", String.valueOf(!bool(b, "use_userinfo", true)));
        boolean pkce = bool(b, "require_pkce", false);
        c.put("pkceEnabled", String.valueOf(pkce));
        if (pkce) c.put("pkceMethod", "S256");
        else c.remove("pkceMethod");
      }
    }
    if (!errors.isEmpty()) {
      List<Object> errs = new ArrayList<>();
      errors.forEach((f, m) -> errs.add(Json.obj().with("field", f).with("code", m)));
      throw new WorkOSException(
          422, Json.obj().with("message", "Validation failed").with("errors", errs));
    }
    idp.setConfig(c);
    ctx.session.identityProviders().update(idp);
    return view(idp);
  }

  /** {@code https}; in a staging environment also {@code http}, as for redirect URIs (UI-D10). */
  private boolean allowedUrl(String url) {
    if (!notBlank(url)) return false;
    try {
      URI u = URI.create(url.trim());
      boolean staging = !"production".equals(new Environment(ctx).type());
      return u.getHost() != null
          && ("https".equals(u.getScheme()) || (staging && "http".equals(u.getScheme())));
    } catch (Exception e) {
      return false;
    }
  }

  private String urlMessage() {
    return "production".equals(new Environment(ctx).type())
        ? "Enter an https:// URL"
        : "Enter an http:// or https:// URL";
  }

  /** A response of at most 1 MB from an IdP's metadata or discovery URL. */
  private static final int MAX_DOCUMENT = 1 << 20;

  /**
   * Fetches a discovery document or SAML metadata and parses it with the identity provider's own
   * factory, as Keycloak's "Import from URL" does. Null when it cannot be read or parsed.
   */
  private Map<String, String> imported(IdentityProviderModel idp, String url) {
    try {
      var factory =
          (org.keycloak.broker.provider.IdentityProviderFactory<?>)
              ctx.session
                  .getKeycloakSessionFactory()
                  .getProviderFactory(
                      org.keycloak.broker.provider.IdentityProvider.class, idp.getProviderId());
      if (factory == null) return null;
      var get = new org.apache.http.client.methods.HttpGet(url.trim());
      get.setConfig(
          org.apache.http.client.config.RequestConfig.custom()
              .setConnectTimeout(5_000)
              .setConnectionRequestTimeout(5_000)
              .setSocketTimeout(10_000)
              .setRedirectsEnabled(false)
              .build());
      try (var res =
          ctx.session
              .getProvider(org.keycloak.connections.httpclient.HttpClientProvider.class)
              .getHttpClient()
              .execute(get)) {
        if (res.getStatusLine().getStatusCode() != 200 || res.getEntity() == null) return null;
        byte[] body;
        try (var in = res.getEntity().getContent()) {
          body = in.readNBytes(MAX_DOCUMENT);
        }
        return factory.parseConfig(
            ctx.session, new String(body, java.nio.charset.StandardCharsets.UTF_8));
      }
    } catch (Exception e) {
      return null;
    }
  }

  private static String str(Map<String, Object> b, String k, String dflt) {
    Object v = b.get(k);
    return v == null ? dflt : String.valueOf(v).trim();
  }

  private static boolean bool(Map<String, Object> b, String k, boolean dflt) {
    return b.get(k) instanceof Boolean x ? x : dflt;
  }
}
