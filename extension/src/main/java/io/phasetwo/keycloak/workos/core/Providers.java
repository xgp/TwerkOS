package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.IdentityProviderSyncMode;

/**
 * Social sign-in providers of an environment (implementation spec §4.5): a Keycloak identity
 * provider per provider, with the WorkOS slug as its alias. Secrets are write-only: they are
 * returned as {@value #MASK} when set, and a save that sends the mask back keeps them.
 */
public final class Providers {
  public static final String MASK = "********";

  /**
   * WorkOS slug → display name, Keycloak provider ID, default scopes, the WorkOS {@code provider}
   * value ({@code GoogleOAuth}), and for a provider built on Keycloak's generic {@code oidc} provider
   * its endpoints (from the provider's published discovery document).
   */
  public record Kind(
      String slug,
      String name,
      String providerId,
      String scopes,
      String workosProvider,
      Map<String, String> endpoints) {
    Kind(String slug, String name, String providerId, String scopes, String workosProvider) {
      this(slug, name, providerId, scopes, workosProvider, Map.of());
    }
  }

  private static Map<String, String> oidc(
      String issuer, String authorize, String token, String userInfo, String jwks) {
    return Map.of(
        "issuer", issuer,
        "authorizationUrl", authorize,
        "tokenUrl", token,
        "userInfoUrl", userInfo,
        "jwksUrl", jwks,
        "useJwksUrl", "true",
        "validateSignature", "true",
        "clientAuthMethod", "client_secret_post");
  }

  public static final List<Kind> KINDS =
      List.of(
          new Kind("google", "Google", "google", "openid email profile", "GoogleOAuth"),
          new Kind("microsoft", "Microsoft", "microsoft", "openid email profile", "MicrosoftOAuth"),
          new Kind("github", "GitHub", "github", "user:email", "GitHubOAuth"),
          new Kind("apple", "Sign in with Apple", "apple", "name email", "AppleOAuth"),
          new Kind("gitlab", "GitLab", "gitlab", "openid read_user", "GitLabOAuth"),
          new Kind(
              "linkedin",
              "LinkedIn",
              "linkedin-openid-connect",
              "openid profile email",
              "LinkedInOAuth"),
          // P2 (implementation spec §4.5): Keycloak's generic OIDC provider with each one's
          // endpoints
          new Kind(
              "intuit",
              "Intuit",
              "oidc",
              "openid email profile",
              "IntuitOAuth",
              oidc(
                  "https://oauth.platform.intuit.com/op/v1",
                  "https://appcenter.intuit.com/connect/oauth2",
                  "https://oauth.platform.intuit.com/oauth2/v1/tokens/bearer",
                  "https://accounts.platform.intuit.com/v1/openid_connect/userinfo",
                  "https://oauth.platform.intuit.com/op/v1/jwks")),
          new Kind(
              "salesforce",
              "Salesforce",
              "oidc",
              "openid email profile",
              "SalesforceOAuth",
              oidc(
                  "https://login.salesforce.com",
                  "https://login.salesforce.com/services/oauth2/authorize",
                  "https://login.salesforce.com/services/oauth2/token",
                  "https://login.salesforce.com/services/oauth2/userinfo",
                  "https://login.salesforce.com/id/keys")),
          new Kind(
              "slack",
              "Slack",
              "oidc",
              "openid email profile",
              "SlackOAuth",
              oidc(
                  "https://slack.com",
                  "https://slack.com/openid/connect/authorize",
                  "https://slack.com/api/openid.connect.token",
                  "https://slack.com/api/openid.connect.userInfo",
                  "https://slack.com/openid/connect/keys")),
          new Kind(
              "vercel",
              "Vercel",
              "oidc",
              "openid email profile",
              "VercelOAuth",
              oidc(
                  "https://vercel.com",
                  "https://vercel.com/oauth/authorize",
                  "https://api.vercel.com/login/oauth/token",
                  "https://api.vercel.com/login/oauth/userinfo",
                  "https://vercel.com/.well-known/jwks")),
          new Kind(
              "xero",
              "Xero",
              "oidc",
              "openid email profile",
              "XeroOAuth",
              oidc(
                  "https://identity.xero.com",
                  "https://login.xero.com/identity/connect/authorize",
                  "https://identity.xero.com/connect/token",
                  "https://identity.xero.com/connect/userinfo",
                  "https://identity.xero.com/.well-known/openid-configuration/jwks")));

  /** The provider slug of a WorkOS {@code provider} value ({@code SlackOAuth} → {@code slack}). */
  public static String slugOf(String workosProvider) {
    return KINDS.stream()
        .filter(k -> k.workosProvider().equals(workosProvider))
        .map(Kind::slug)
        .findFirst()
        .orElse(null);
  }

  private final Ctx ctx;

  public Providers(Ctx ctx) {
    this.ctx = ctx;
  }

  public static Kind kind(String slug) {
    return KINDS.stream()
        .filter(k -> k.slug().equals(slug))
        .findFirst()
        .orElseThrow(() -> WorkOSException.notFound("Provider", slug));
  }

  private IdentityProviderModel idp(String slug) {
    return ctx.session.identityProviders().getByAlias(slug);
  }

  public String redirectUri(String slug) {
    return ctx.realmUrl() + "/broker/" + slug + "/endpoint";
  }

  public Map<String, Object> json(Kind k) {
    IdentityProviderModel m = idp(k.slug());
    Map<String, String> c = m == null ? Map.of() : m.getConfig();
    boolean apple = "apple".equals(k.slug());
    boolean nativeApple = m != null && "apple".equals(m.getProviderId());
    Json.Obj j =
        Json.obj()
            .with("object", "oauth_provider")
            .with("slug", k.slug())
            .with("name", k.name())
            .with("enabled", m != null && m.isEnabled())
            .with("configured", m != null)
            .with("redirect_uri", redirectUri(k.slug()))
            .with("client_id", c.get("clientId"))
            .with(
                "client_secret",
                c.get("clientSecret") == null || c.get("clientSecret").isBlank() ? null : MASK)
            .with("scopes", splitScopes(c.getOrDefault("defaultScope", k.scopes())))
            .with("return_tokens", m != null && m.isStoreToken());
    if (apple)
      j.with("team_id", c.get("teamId"))
          .with("key_id", c.get("keyId"))
          .with("needs_migration", m != null && !nativeApple);
    return j;
  }

  private static List<String> splitScopes(String s) {
    List<String> out = new ArrayList<>();
    for (String x : (s == null ? "" : s).split("[\\s,]+")) if (!x.isBlank()) out.add(x);
    return out;
  }

  public List<Map<String, Object>> list() {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Kind k : KINDS) out.add(json(k));
    return out;
  }

  /**
   * Saves a provider. An existing Apple provider made with the generic OIDC provider is replaced by
   * the {@code apple} provider. The user's name and picture are refreshed at each sign-in
   * ({@code FORCE} sync).
   */
  @SuppressWarnings("unchecked")
  public Map<String, Object> save(String slug, Map<String, Object> b) {
    Kind k = kind(slug);
    IdentityProviderModel m = idp(slug);
    boolean enabled = Boolean.TRUE.equals(b.get("enabled"));
    String clientId = str(b.get("client_id"));
    String secret = str(b.get("client_secret"));
    Map<String, String> old = m == null ? Map.of() : m.getConfig();
    if (MASK.equals(secret)) secret = old.get("clientSecret");
    boolean apple = "apple".equals(slug);
    if (apple) {
      String key = str(b.get("private_key"));
      if (key != null && !MASK.equals(key)) secret = key;
    }
    List<String[]> errs = new ArrayList<>();
    if (enabled && (clientId == null || clientId.isBlank()))
      errs.add(
          new String[] {"client_id", apple ? "Enter the Apple Service ID" : "Enter the client ID"});
    if (enabled && (secret == null || secret.isBlank()))
      errs.add(
          new String[] {
            apple ? "private_key" : "client_secret",
            apple ? "Paste the private key" : "Enter the client secret"
          });
    if (apple && enabled) {
      if (str(b.get("team_id")) == null && old.get("teamId") == null)
        errs.add(new String[] {"team_id", "Enter the Apple Team ID"});
      if (str(b.get("key_id")) == null && old.get("keyId") == null)
        errs.add(new String[] {"key_id", "Enter the Apple Key ID"});
    }
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    if (m != null && !k.providerId().equals(m.getProviderId())) {
      ctx.session.identityProviders().remove(slug); // e.g. Apple made with generic OIDC: migrated
      m = null;
    }
    boolean created = m == null;
    if (created) {
      m = new IdentityProviderModel();
      m.setAlias(slug);
      m.setProviderId(k.providerId());
      m.setDisplayName(k.name());
      m.setTrustEmail(true);
      m.setFirstBrokerLoginFlowId(
          ctx.realm.getFlowByAlias("first broker login") == null
              ? null
              : ctx.realm.getFlowByAlias("first broker login").getId());
    }
    Map<String, String> c = new HashMap<>(m.getConfig() == null ? Map.of() : m.getConfig());
    // a provider on the generic OIDC provider: its endpoints, and the WorkOS method it reports
    c.putAll(k.endpoints());
    c.put(Directory.CONNECTION_TYPE_KEY, k.workosProvider());
    if (clientId != null) c.put("clientId", clientId);
    if (secret != null) c.put("clientSecret", secret);
    if (b.get("scopes") instanceof List<?> l)
      c.put("defaultScope", String.join(" ", (List<String>) l));
    if (apple) {
      if (str(b.get("team_id")) != null) c.put("teamId", str(b.get("team_id")));
      if (str(b.get("key_id")) != null) c.put("keyId", str(b.get("key_id")));
    }
    m.setConfig(c);
    m.setEnabled(enabled);
    m.setStoreToken(Boolean.TRUE.equals(b.get("return_tokens")));
    m.setSyncMode(IdentityProviderSyncMode.FORCE);
    if (created) ctx.session.identityProviders().create(m);
    else ctx.session.identityProviders().update(m);
    return json(k);
  }

  private static String str(Object o) {
    return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o);
  }
}
