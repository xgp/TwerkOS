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

  /** WorkOS slug → display name, Keycloak provider ID, default scopes. */
  public record Kind(String slug, String name, String providerId, String scopes) {}

  public static final List<Kind> KINDS =
      List.of(
          new Kind("google", "Google", "google", "openid email profile"),
          new Kind("microsoft", "Microsoft", "microsoft", "openid email profile"),
          new Kind("github", "GitHub", "github", "user:email"),
          new Kind("apple", "Sign in with Apple", "apple", "name email"),
          new Kind("gitlab", "GitLab", "gitlab", "openid read_user"),
          new Kind("linkedin", "LinkedIn", "linkedin-openid-connect", "openid profile email"));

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
