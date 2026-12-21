package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.events.WorkOSEventListenerFactory;
import io.phasetwo.keycloak.workos.representation.ApplicationRepresentation;
import io.phasetwo.keycloak.workos.representation.EnvironmentRepresentation;
import io.phasetwo.keycloak.workos.routing.HostRealmResolver;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.RedirectRules;
import jakarta.ws.rs.BadRequestException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.models.ClientModel;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;
import org.keycloak.representations.userprofile.config.UPConfig;
import org.keycloak.userprofile.UserProfileProvider;

/** Operator-side setup of an environment: its binding, its settings and its applications. */
public final class Environment {
  /** keycloak-orgs' realm flag that turns on its organization SCIM API. */
  public static final String SCIM_ENABLED = "_providerConfig.orgs.config.scimEnabled";

  /** The realm role keycloak-scim-server gives the users it provisions. */
  public static final String SCIM_MANAGED_ROLE = "scim-managed";

  private final Ctx ctx;

  public Environment(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The binding, or null when the realm is not an environment. */
  public EnvironmentRepresentation get() {
    String host = ctx.realm.getAttribute(WorkOS.CONFIG_HOSTNAME);
    if (host == null || host.isBlank()) return null;
    return EnvironmentRepresentation.builder()
        .id(ctx.realm.getAttribute(WorkOS.CONFIG_ENVIRONMENT_ID))
        .name(name())
        .type(type())
        .realm(ctx.realm.getName())
        .hostname(host)
        .origin(ctx.origin())
        .build();
  }

  /** The environment's own name (needs-owner §10), or the realm name when it has none. */
  public String name() {
    String n = ctx.realm.getAttribute(WorkOS.CONFIG_ENVIRONMENT_NAME);
    return n == null || n.isBlank() ? ctx.realm.getName() : n;
  }

  /**
   * Renames the environment. The realm display name, which brands the sign-in pages, is not
   * touched.
   *
   * @throws IllegalArgumentException for a blank or over-long name
   */
  public void rename(String name) {
    if (name == null || name.isBlank()) throw new IllegalArgumentException("name is required");
    String n = name.trim();
    if (n.length() > 64) throw new IllegalArgumentException("name is at most 64 characters");
    ctx.realm.setAttribute(WorkOS.CONFIG_ENVIRONMENT_NAME, n);
  }

  /**
   * Gives a bound realm its own environment name if it has none, from the realm display name as it
   * was before the name existed (or the realm name). Returns true when it set one. Idempotent.
   */
  public boolean ensureName() {
    String host = ctx.realm.getAttribute(WorkOS.CONFIG_HOSTNAME);
    if (host == null || host.isBlank()) return false;
    String n = ctx.realm.getAttribute(WorkOS.CONFIG_ENVIRONMENT_NAME);
    if (n != null && !n.isBlank()) return false;
    String dn = ctx.realm.getDisplayName();
    ctx.realm.setAttribute(
        WorkOS.CONFIG_ENVIRONMENT_NAME,
        dn == null || dn.isBlank() ? ctx.realm.getName() : dn.trim());
    return true;
  }

  /** {@code staging} or {@code production}; staging when unset. */
  public String type() {
    String t = ctx.realm.getAttribute(WorkOS.CONFIG_ENVIRONMENT_TYPE);
    return WorkOS.ENVIRONMENT_PRODUCTION.equals(t)
        ? WorkOS.ENVIRONMENT_PRODUCTION
        : WorkOS.ENVIRONMENT_STAGING;
  }

  /**
   * Gives a bound realm its environment ID if it has none (realms bound before the ID existed).
   * Returns true when it set one.
   */
  public boolean ensureId() {
    String host = ctx.realm.getAttribute(WorkOS.CONFIG_HOSTNAME);
    if (host == null || host.isBlank()) return false;
    String id = ctx.realm.getAttribute(WorkOS.CONFIG_ENVIRONMENT_ID);
    if (id != null && !id.isBlank()) return false;
    ctx.realm.setAttribute(WorkOS.CONFIG_ENVIRONMENT_ID, Ids.id("environment"));
    return true;
  }

  /**
   * Binds the realm to a hostname and prepares it as an environment. Safe to repeat.
   *
   * @throws IllegalArgumentException when the hostname or origin is unusable, or the hostname is
   *     bound to another realm
   */
  public EnvironmentRepresentation bind(String hostname, String origin) {
    return bind(hostname, origin, null);
  }

  /**
   * As {@link #bind(String, String)}, and names the environment: {@code name} renames it; without
   * one, an environment that has no name yet is named after the realm display name or realm name.
   */
  public EnvironmentRepresentation bind(String hostname, String origin, String name) {
    if (name != null) rename(name);
    if (hostname == null || hostname.isBlank())
      throw new IllegalArgumentException("hostname is required");
    String host = hostname.trim().toLowerCase();
    URI o;
    try {
      o = URI.create(origin == null ? "" : origin.trim());
    } catch (IllegalArgumentException e) {
      o = null;
    }
    if (o == null
        || o.getHost() == null
        || !("https".equals(o.getScheme()) || "http".equals(o.getScheme())))
      throw new IllegalArgumentException("origin must be an http or https URL");
    boolean taken =
        ctx.session
            .realms()
            .getRealmsStream()
            .anyMatch(
                r ->
                    !r.getId().equals(ctx.realm.getId())
                        && host.equalsIgnoreCase(r.getAttribute(WorkOS.CONFIG_HOSTNAME)));
    if (taken || Hostnames.takenAsAlias(ctx, host))
      throw new IllegalArgumentException("hostname " + host + " is bound to another realm");
    ctx.realm.setAttribute(WorkOS.CONFIG_HOSTNAME, host);
    ensureId();
    ensureName();
    ctx.realm.setAttribute("frontendUrl", o.getScheme() + "://" + o.getAuthority());
    // the listener that reconciles changes made outside the WorkOS API (NS-02)
    Set<String> listeners = new LinkedHashSet<>(ctx.realm.getEventsListenersStream().toList());
    if (listeners.add(WorkOSEventListenerFactory.ID)) ctx.realm.setEventsListeners(listeners);
    // the default role every environment has
    new Roles(ctx).ensureDefaultRole();
    // made here, once, rather than by the first createOrganization: several first calls at once
    // would each try to make it
    new Directory(ctx).internalUser();
    relaxNames();
    // the team's Activity Log reads the environment's admin events (spec 9.4)
    Activity.enable(ctx.realm);
    new TeamRoles(ctx).sync();
    new Flows(ctx).ensure(); // the environment's sign-in and registration flows (UI-D7)
    new Flows(ctx).ensureNoOrgAddUser(); // members through TwerkOS's JIT only (D-131)
    new Branding(ctx).useTheme(); // the TwerkOS sign-in theme, when installed (UI-D9)
    ensureScim();
    HostRealmResolver.reloadAfterCommit(ctx.session);
    return get();
  }

  /**
   * Directory Sync's realm setup (plan §5.5): keycloak-orgs' SCIM flag, without which its org SCIM
   * API and idp-wizard's SCIM wizards answer 404, and the realm role {@code scim-managed}, which
   * keycloak-scim-server grants to the users it creates and reads to decide which users it sees,
   * but never creates. Returns true when it changed something. Idempotent.
   */
  public boolean ensureScim() {
    boolean changed = false;
    // keycloak-orgs 0.210: Orgs.ORG_CONFIG_SCIM_ENABLED_KEY, read as a boolean attribute
    if (!"true".equals(ctx.realm.getAttribute(SCIM_ENABLED))) {
      ctx.realm.setAttribute(SCIM_ENABLED, "true");
      changed = true;
    }
    // keycloak-scim-server 1.10.0.2: the role name it grants and filters users by
    if (ctx.realm.getRole(SCIM_MANAGED_ROLE) == null) {
      ctx.realm.addRole(SCIM_MANAGED_ROLE);
      changed = true;
    }
    return changed;
  }

  /**
   * WorkOS users need no name. Without this, Keycloak's default user profile stops a hosted sign-in
   * of a user created without one at "Update Account Information", and refuses them tokens as "not
   * fully set up" (D-40).
   */
  private void relaxNames() {
    UserProfileProvider profiles = ctx.session.getProvider(UserProfileProvider.class);
    UPConfig profile = profiles.getConfiguration();
    boolean relaxed = false;
    for (String a : List.of("firstName", "lastName")) {
      var attr = profile.getAttribute(a);
      if (attr != null && attr.getRequired() != null) {
        attr.setRequired(null);
        relaxed = true;
      }
    }
    if (relaxed) profiles.setConfiguration(profile);
  }

  /** The settings that are set, keyed without the prefix. */
  public Map<String, String> config() {
    Map<String, String> out = new LinkedHashMap<>();
    for (String k : WorkOS.CONFIG_KEYS) {
      String v = ctx.realm.getAttribute(WorkOS.CONFIG_PREFIX + "." + k);
      if (v != null) out.put(k, v);
    }
    return out;
  }

  /**
   * Sets the given settings; a null value removes a key.
   *
   * @throws IllegalArgumentException for a key that is not a setting
   */
  public void putConfig(Map<String, String> config) {
    for (String k : config.keySet())
      if (!WorkOS.CONFIG_KEYS.contains(k))
        throw new IllegalArgumentException(
            "Unknown setting: " + k + ". Settings: " + String.join(", ", WorkOS.CONFIG_KEYS));
    String type = config.get("environment-type");
    if (type != null
        && !WorkOS.ENVIRONMENT_STAGING.equals(type)
        && !WorkOS.ENVIRONMENT_PRODUCTION.equals(type))
      throw new IllegalArgumentException("environment-type must be staging or production");
    String mode = config.get("issuer-mode");
    if (mode != null && !"client_id".equals(mode) && !WorkOS.ISSUER_MODE_LEGACY.equals(mode))
      throw new IllegalArgumentException("issuer-mode must be client_id or legacy");
    DirectoryUserFields.parse(config.get("dsync-custom-attributes"), false);
    String inactive = config.get("dsync-inactive-users");
    if (inactive != null && !"delete".equals(inactive) && !"keep".equals(inactive))
      throw new IllegalArgumentException("dsync-inactive-users must be delete or keep");
    config.forEach(
        (k, v) -> {
          if (v == null) ctx.realm.removeAttribute(WorkOS.CONFIG_PREFIX + "." + k);
          else ctx.realm.setAttribute(WorkOS.CONFIG_PREFIX + "." + k, v);
        });
    // Sandbox Developer reads production and configures staging
    if (config.containsKey("environment-type") && get() != null) new TeamRoles(ctx).sync();
  }

  public void clearConfig() {
    for (String k : WorkOS.CONFIG_KEYS) ctx.realm.removeAttribute(WorkOS.CONFIG_PREFIX + "." + k);
  }

  /** Creates the application, or updates the one with the given client ID. */
  public ApplicationRepresentation putApplication(ApplicationRepresentation rep) {
    String clientId =
        rep.getClientId() != null && !rep.getClientId().isBlank()
            ? rep.getClientId()
            : Ids.id("client");
    LinkedHashSet<String> origins = null;
    if (rep.getCorsOrigins() != null) {
      boolean production = new Clients(ctx).production();
      origins = new LinkedHashSet<>();
      for (int i = 0; i < rep.getCorsOrigins().size(); i++) {
        String origin = RedirectRules.corsOrigin(rep.getCorsOrigins().get(i), production);
        if (origin == null)
          throw new BadRequestException(
              "cors_origins["
                  + i
                  + "]: enter an origin such as https://app.example.com"
                  + (production ? " (https in a production environment)" : ""));
        origins.add(origin);
      }
    }
    ClientModel c = ctx.session.clients().getClientByClientId(ctx.realm, clientId);
    if (c == null) c = ctx.session.clients().addClient(ctx.realm, clientId);
    c.setName(rep.getName() != null ? rep.getName() : clientId);
    c.setEnabled(true);
    c.setProtocol(OIDCLoginProtocol.LOGIN_PROTOCOL);
    c.setPublicClient(true); // the bridge redeems Keycloak's code in-process, bound by its own PKCE
    c.setStandardFlowEnabled(true);
    c.setDirectAccessGrantsEnabled(false);
    c.setImplicitFlowEnabled(false);
    c.setRedirectUris(Set.of(ctx.bridgeCallback()));
    // CORS origins: kept unless the request names them (D-136); never Keycloak's "+"
    if (origins != null) c.setWebOrigins(origins);
    c.setAttribute("pkce.code.challenge.method", "S256");
    c.setAttribute(Clients.APP_ATTR, "true");
    List<String> redirects = rep.getRedirectUris() == null ? List.of() : rep.getRedirectUris();
    List<String> logouts =
        rep.getLogoutRedirectUris() == null ? List.of() : rep.getLogoutRedirectUris();
    c.setAttribute(Clients.REDIRECT_URIS_ATTR, Json.write(redirects));
    c.setAttribute(Clients.LOGOUT_URIS_ATTR, Json.write(logouts));
    if (rep.getInitiateLoginUri() != null)
      c.setAttribute(Clients.INITIATE_LOGIN_ATTR, rep.getInitiateLoginUri());
    return ApplicationRepresentation.builder()
        .clientId(clientId)
        .name(c.getName())
        .redirectUris(redirects)
        .logoutRedirectUris(logouts)
        .initiateLoginUri(c.getAttribute(Clients.INITIATE_LOGIN_ATTR))
        .corsOrigins(List.copyOf(c.getWebOrigins()))
        .issuer(ctx.issuer(clientId))
        .bridgeCallback(ctx.bridgeCallback())
        .build();
  }
}
