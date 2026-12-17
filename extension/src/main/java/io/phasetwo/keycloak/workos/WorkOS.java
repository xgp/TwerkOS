package io.phasetwo.keycloak.workos;

import java.util.List;

/**
 * Constants of the WorkOS compatibility extension: provider ids and the per-realm configuration
 * keys. An environment's settings are realm attributes under {@code _providerConfig.workos.}; they
 * are read and written through {@code /admin/realms/{realm}/workos/config}.
 *
 * <p>Attributes named {@code workos.*} on users, organizations, roles, clients and identity
 * providers are not configuration: they are the WorkOS data this extension keeps on those objects
 * (IDs, timestamps, metadata), documented in docs/data-model.md.
 */
public final class WorkOS {
  private WorkOS() {}

  /** Realm resource id: {@code /realms/{realm}/workos} and {@code /admin/realms/{realm}/workos}. */
  public static final String PROVIDER_ID = "workos";

  /** Realm event listener id. */
  public static final String EVENT_LISTENER_ID = "ext-event-workos";

  /**
   * Session attribute marking a request's model changes as made through the WorkOS API, so the
   * event listener does not report them a second time.
   */
  public static final String API_WRITE_ATTR = "workos.api-origin";

  /**
   * Session attribute set by the migration's importer and event sync on their own transactions:
   * their writes record no WorkOS event and queue no webhook (migration plan O-1, {@code
   * core/Events.emit}).
   */
  public static final String IMPORT_ATTR = "workos.import";

  public static final String CONFIG_PREFIX = "_providerConfig.workos";

  /** Hostname the environment answers on. Set by {@code PUT .../workos/environment}. */
  public static final String CONFIG_HOSTNAME = CONFIG_PREFIX + ".hostname";

  /**
   * The environment's WorkOS-style ID ({@code environment_…}), made once when the realm is first
   * bound and never changed. The admin UI's URLs carry it.
   */
  public static final String CONFIG_ENVIRONMENT_ID = CONFIG_PREFIX + ".environment-id";

  /** Further hostnames the environment answers on, comma separated (migration, core/Hostnames). */
  public static final String CONFIG_HOSTNAME_ALIASES = CONFIG_PREFIX + ".hostname-aliases";

  /** The hostname named in issuers and handed-out URLs; unset: the primary hostname. */
  public static final String CONFIG_ISSUER_HOST = CONFIG_PREFIX + ".issuer-host";

  /** {@code client_id} (default): iss = {origin}/user_management/{client_id}; {@code legacy}: WorkOS's. */
  public static final String CONFIG_ISSUER_MODE = CONFIG_PREFIX + ".issuer-mode";

  public static final String ISSUER_MODE_LEGACY = "legacy";

  /** The issuer WorkOS puts in tokens of environments in its legacy issuer mode (D-27). */
  public static final String LEGACY_ISSUER = "https://api.workos.com";

  /** Identity provider of a migrated SAML connection: also answers on WorkOS's ACS URL (broker/). */
  public static final String SAML_PROVIDER_ID = "workos-saml";

  /** Identity provider of a migrated OIDC connection: also answers on WorkOS's callback URL. */
  public static final String OIDC_PROVIDER_ID = "workos-oidc";

  /**
   * Directory Sync's organization SCIM server (keycloak-scim-server SPI {@code
   * organizationScimServerProvider}, scim/). Order 200, above Phase Two's {@code phasetwo} (100).
   */
  public static final String SCIM_PROVIDER_ID = "twerkos";

  /** The SPI whose default provider must be {@link #SCIM_PROVIDER_ID}. */
  public static final String SCIM_SPI = "organizationScimServerProvider";

  /**
   * {@code staging} (default) or {@code production}. Drives the admin UI's staging and production
   * rules (redirect schemes, wildcards).
   */
  public static final String CONFIG_ENVIRONMENT_TYPE = CONFIG_PREFIX + ".environment-type";

  /**
   * The environment's name in the admin UI (switcher, environment list), written when the
   * environment is created or renamed. Separate from the realm display name, which brands sign-in
   * pages and emails. Falls back to the realm name.
   */
  public static final String CONFIG_ENVIRONMENT_NAME = CONFIG_PREFIX + ".environment-name";

  public static final String ENVIRONMENT_STAGING = "staging";
  public static final String ENVIRONMENT_PRODUCTION = "production";

  /** Slug of the role a new membership receives when none is given. Default {@code member}. */
  public static final String CONFIG_DEFAULT_ROLE = CONFIG_PREFIX + ".default-role";

  /** {@code false} limits a membership to one role. Default {@code true}. */
  public static final String CONFIG_MULTIPLE_ROLES = CONFIG_PREFIX + ".multiple-roles";

  /** {@code off} lets several organizations verify one domain, as WorkOS does. Default on. */
  public static final String CONFIG_DOMAIN_UNIQUENESS = CONFIG_PREFIX + ".domain-uniqueness";

  /** DNS resolver for domain verification, e.g. {@code dns://10.0.0.2:53}. Default: the system's. */
  public static final String CONFIG_DNS_RESOLVER = CONFIG_PREFIX + ".dns-resolver";

  /** Application URL an invitation link points at. Default: the hosted sign-in. */
  public static final String CONFIG_INVITATION_URL = CONFIG_PREFIX + ".invitation-url";

  /** Client ID used for links that name no application. Default: the first application. */
  public static final String CONFIG_DEFAULT_CLIENT_ID = CONFIG_PREFIX + ".default-client-id";

  /** {@code true} accepts {@code http://} webhook endpoints (local development). Default false. */
  public static final String CONFIG_WEBHOOKS_ALLOW_HTTP = CONFIG_PREFIX + ".webhooks.allow-http";

  /** Comma-separated seconds before webhook retry 1, 2, 3...; the last value repeats. */
  public static final String CONFIG_WEBHOOKS_RETRY_SECONDS =
      CONFIG_PREFIX + ".webhooks.retry-seconds";

  /** Lifetime of a session access token in seconds. Default 300. */
  public static final String CONFIG_ACCESS_TOKEN_SECONDS = CONFIG_PREFIX + ".access-token-seconds";

  /** Maximum lifetime of a session in seconds. */
  public static final String CONFIG_SESSION_MAX_SECONDS = CONFIG_PREFIX + ".session-max-seconds";

  /** Application URL a password reset link points at; the token is appended. */
  public static final String CONFIG_PASSWORD_RESET_URL = CONFIG_PREFIX + ".password-reset-url";

  /** Keys an operator may set through the config endpoint (the hostname has its own call). */
  /** Sign-up open to everyone (default true); off, only invitations register (admin UI §4.6). */
  public static final String CONFIG_SIGNUP_ENABLED = CONFIG_PREFIX + ".signup.enabled";

  /** MFA mode: off, optional or required (admin UI §4.3). */
  public static final String CONFIG_MFA_MODE = CONFIG_PREFIX + ".mfa.mode";

  /** Prompt users with a password to add a passkey (admin UI §4.1). */
  public static final String CONFIG_PASSKEYS_PROGRESSIVE = CONFIG_PREFIX + ".passkeys.progressive";

  /** Default invitation expiry in days, 1 to 30 (admin UI §4.6). */
  public static final String CONFIG_INVITATION_EXPIRY_DAYS =
      CONFIG_PREFIX + ".invitations.expiry-days";

  /** Wildcard redirect and sign-out URIs: default on in staging, off in production (owner §11.3). */
  public static final String CONFIG_REDIRECT_WILDCARDS = CONFIG_PREFIX + ".redirects.wildcards";

  /** Prefix of the email toggles: {@code emails.<type>.enabled}, default true (admin UI §8). */
  public static final String CONFIG_EMAILS_PREFIX = CONFIG_PREFIX + ".emails.";

  /** The email types the toggles cover. */
  public static final List<String> EMAIL_TYPES =
      List.of("magic_auth", "invitation", "email_verification", "password_reset");

  /** Admin Portal: where the portal's logo links (admin UI §13). Stored; not yet used. */
  public static final String CONFIG_PORTAL_LOGO_URL = CONFIG_PREFIX + ".portal.logo-redirect-url";

  /** Admin Portal: default success URL of the SSO flow. Stored; not yet used. */
  public static final String CONFIG_PORTAL_SUCCESS_SSO = CONFIG_PREFIX + ".portal.success-url.sso";

  /** Admin Portal: default success URL of domain verification. Stored; not yet used. */
  public static final String CONFIG_PORTAL_SUCCESS_DOMAIN =
      CONFIG_PREFIX + ".portal.success-url.domain-verification";

  /**
   * Directory Sync's custom attribute mappings, JSON {@code [{name, path}]}: each directory user's
   * {@code custom_attributes} (Directory Sync plan §5.3.2, D-92).
   */
  public static final String CONFIG_DSYNC_CUSTOM_ATTRIBUTES =
      CONFIG_PREFIX + ".dsync-custom-attributes";

  /**
   * Directory Sync: what an IdP's deactivation does to the directory user (D-3), {@code delete}
   * (the default, as WorkOS) or {@code keep} (state {@code inactive}).
   */
  public static final String CONFIG_DSYNC_INACTIVE_USERS = CONFIG_PREFIX + ".dsync-inactive-users";

  /** Admin Portal support email: the reply-to of portal invitations (team settings, §10). */
  public static final String CONFIG_PORTAL_SUPPORT_EMAIL = CONFIG_PREFIX + ".portal.support-email";

  // provider IDs of the sign-in extensions of the admin UI (implementation spec §4)
  public static final String SIGNUP_GATE_ID = "ext-workos-signup-gate";
  public static final String SSO_DOMAIN_GATE_ID = "ext-workos-sso-domain-gate";
  public static final String SIGNUP_GATE_FORM_ID = "ext-workos-signup-gate-form";
  public static final String POLICY_GATE_ID = "ext-workos-policy-gate";
  public static final String POLICY_CHECK_ID = "ext-workos-policy-check";
  public static final String PASSKEY_PROMPT_ID = "ext-workos-passkey-prompt";

  public static final List<String> CONFIG_KEYS =
      List.of(
          "default-role",
          "multiple-roles",
          "domain-uniqueness",
          "dns-resolver",
          "invitation-url",
          "default-client-id",
          "webhooks.allow-http",
          "webhooks.retry-seconds",
          "access-token-seconds",
          "session-max-seconds",
          "password-reset-url",
          "environment-type",
          "signup.enabled",
          "mfa.mode",
          "passkeys.progressive",
          "invitations.expiry-days",
          "redirects.wildcards",
          "emails.magic_auth.enabled",
          "emails.invitation.enabled",
          "emails.email_verification.enabled",
          "emails.password_reset.enabled",
          "portal.logo-redirect-url",
          "portal.success-url.sso",
          "portal.success-url.domain-verification",
          "portal.support-email",
          "issuer-mode",
          "dsync-custom-attributes",
          "dsync-inactive-users");
}
