# keycloak-workos-compat

A Keycloak extension that serves the WorkOS AuthKit and User Management API from a realm, on top of
the Phase Two extensions, so that an application written against the WorkOS SDKs runs unchanged.
It is the provider JAR of the TwerkOS proof of concept; the repository README describes the whole
project, and `../docs/supported-operations.md` lists every operation and its limits.

## Quick start

```
../bin/poc up        # builds this JAR, starts Keycloak with the Phase Two extensions, Postgres, Mailpit, Caddy
../bin/poc setup     # creates the local environments
../bin/poc test      # the acceptance suite, through the unchanged WorkOS SDKs
```

The stack mounts `target/keycloak-workos-compat.jar` into the server's `providers/` directory
(`../stack/docker-compose.yml`).

## Compatibility

| | Version |
|---|---|
| Keycloak | 26.8.3 |
| keycloak-orgs (required at runtime, `provided` here) | 0.210 |
| keycloak-scim-server (keycloak-orgs' SCIM server, `provided` here) | 1.10.0.2 |
| Java | 21 |

## Install

Put the JAR in Keycloak's `providers/` directory beside the Phase Two extensions and run
`kc.sh build`. Keycloak's own `organization` feature must be disabled; Phase Two organizations
replace it.

Directory Sync serves organization SCIM through the extension's provider `twerkos`, which wins over
Phase Two's `phasetwo` and keycloak-scim-server's `default` by its order. The image and the stack
also name it: `spi-organization-scim-server-provider--provider=twerkos`. With that option Keycloak
loads only the named provider of the SPI, so naming any other provider turns Directory Sync off. At
start the server logs `Organization SCIM server provider: twerkos`.

An organization's SCIM endpoint answers on two URLs: Phase Two's
`/realms/{realm}/scim/v2/organizations/{organizationId}/`, and WorkOS's `/scim/v2.0/{segment}/` on
the environment's hostname, where the segment is the organization ID or the directory's
`external_key`. Both run the same server; responses name the URL the request came in on.

Both URLs accept a directory's bearer tokens, generated in the admin UI (`se_…`, shown once, two at
most, stored as Argon2id hashes), and, beside them, a secret set through Phase Two's own SCIM
configuration. A directory with neither answers 401.

SCIM groups are the directory's own groups, not Phase Two's organization roles (the groups-as-roles
of keycloak-orgs 0.210 are not used): `scim_group_…` ids, members by their `scim_user_…` ids, and
WorkOS's rules (a repeated name is accepted, a repeated `externalId` is a 409, an unknown member is
dropped). On Phase Two's URL a group's `externalId` is not read, because keycloak-scim-server's group
model drops it; IdPs should use WorkOS's URL.

The WorkOS API lists, reads and deletes directories (`/directories`, on the environment's hostname
with its API key; [../docs/supported-operations.md](../docs/supported-operations.md#directory-sync)).
A directory made elsewhere (idp-wizard, the orgs API) is listed too, with its keys filled on that
read.

## Build, format, test

```
mvn clean install                               # unit tests and the container tests (Docker required)
mvn test -Dtest=WorkOSApiTest#createGetListDeleteOrganization
mvn verify -Pcypress-tests,integration-tests    # what CI runs: adds coverage and the database matrix
mvn spotless:apply                              # google-java-format; checked at compile
```

Run Maven on JDK 21.

## Features

### An environment

A realm becomes a WorkOS environment when it is bound to a hostname. Requests for that hostname on
WorkOS root paths (`/user_management/...`, `/organizations`, ...) are routed to the realm; the API
answers on no other host. Applications (client IDs) and API keys belong to one environment.

### Operator API

`/admin/realms/{realm}/workos`, with a Keycloak admin token. Reads need `view-realm`, writes
`manage-realm`. Every write raises an admin event (resource types `WORKOS_*`).

| Method | Path | Description | Success |
|---|---|---|---|
| GET | `environment` | The environment: `{id, name, type, realm, hostname, origin}`; 404 when the realm is not an environment | 200 |
| PUT | `environment` | Bind the realm: `{"hostname", "origin", "name"?}`. Gives it an `environment_…` ID (once) and a name (`name` renames it; without one, a new environment is named after the realm display name or realm name), enables the event listener, creates the default role and the admin UI's team role grants, and turns on keycloak-orgs' SCIM flag (`_providerConfig.orgs.config.scimEnabled`) with the realm role `scim-managed` for Directory Sync (D-82; the start-up back-fill does the same for environments bound before). Safe to repeat | 204 |
| GET | `config` | The settings that are set: `{"config": {...}}` | 200 |
| PUT | `config` | Set settings. A null value removes a key; absent keys are left alone; an unknown key is refused | 204 |
| DELETE | `config` | Remove every setting | 204 |
| POST | `applications` | Create or update an application: `{"client_id", "name", "redirect_uris", "logout_redirect_uris", "initiate_login_uri", "cors_origins"}`. `cors_origins` are the origins a browser app calls `POST /user_management/authenticate` from (authkit-js, D-136), stored as the client's web origins and validated as the admin UI validates them; without the field the application keeps the ones it has | 201, `Location` |
| POST | `api-keys` | Create an API key: `{"name"}`. The response is the only place the value appears. With `"value"`, imports a key a migrated WorkOS environment's apps use (`sk_live_` or `sk_test_` and 32 or more letters or digits; only its hash is kept; the response carries no value) | 201, `Location` |
| GET, PUT | `hostnames` | The primary hostname, the aliases the environment also answers on, and the issuer host: `{"aliases": [...], "issuer_host"}`. An alias may not be a hostname another environment uses | 200 |
| * | `migration/…` | Migration from WorkOS ([../docs/migrating-from-workos.md](../docs/migrating-from-workos.md)): the admin UI's routes (`dashboard/migration/…` in `dashboard.yaml`), mirrored for scripted migrations: `source`, `passwords` (CSV body), `connections-file`, `import`, `pause`, `resume`, `cancel`, `steps`, `items`, `events`, `events/skip`, `apps`, `connections`, `directories` (the directory tracker: `directories/{id}`, `PATCH`, `…/send`, `…/token`, D-122; `…/role-mappings`, D-123), `cutover`, `cutover/start`, `cutover/resend-invitations`, `finish`. Needs `manage-users` and `manage-realm`. Answers never carry the WorkOS key, a hash, a private key or a client secret | |
| PUT | `organizations/{orgId}/domains/{domain}/verified` | Mark a domain of a Phase Two organization verified by hand | 204 |
| POST | `purge` | Run the purge now; returns rows deleted per table | 200 |
| POST | `reconcile` | Settle invitations and organizations against Phase Two now | 204 |
| GET | `environments` | On the admin realm only (`/admin/realms/master/workos/environments`): the environments the caller can see, `{object: "list", data: [{id, name, type, realm, hostname}]}`. Any admin token; filtered as Keycloak filters its realm list | 200 |
| GET | `team` | On the admin realm only: `{object: "team", name, member_count, role, can_manage, can_create_environments}` for the admin UI's team menu; 403 for a caller without a `dashboard-*` role | 200 |
| * | `team/members`, `team/settings`, `team/activity` | On the admin realm only: the admin UI's team (invite, resend, change role, reset MFA, revoke access; the team name and support email; the Activity Log of admin events). Reads need master `view-users` (members), writes master `manage-users`; at least one active Admin remains (409 `last_admin`) | |
| POST | `environments` | On the admin realm only, with `create-realm`: `{name, type, hostname, origin?, realm?}` creates a realm and binds it as an environment, with admin events on (90 days) | 201 |
| * | `dashboard/…` | The admin UI's API (`src/main/resources/openapi/dashboard.yaml`); each route checks one permission area of `../.dev/admin-ui/keycloak-implementation-spec.md` §2.2 | |

### Settings of an environment

Realm attributes named `_providerConfig.workos.<key>`, written through `config` above.

| Key | Default | Description |
|---|---|---|
| `default-role` | `member` | Slug of the role a new membership receives when none is given |
| `multiple-roles` | `true` | `false` limits a membership to one role |
| `domain-uniqueness` | on | `off` lets several organizations verify one domain, as WorkOS does |
| `dns-resolver` | system | Resolver for domain verification, e.g. `dns://10.0.0.2:53` |
| `invitation-url` | hosted sign-in | Application URL an invitation link points at |
| `default-client-id` | first application | Client ID for links that name no application |
| `webhooks.allow-http` | `false` | `true` accepts `http://` webhook endpoints (local development) |
| `webhooks.retry-seconds` | `5,30,120,600,3600,14400,43200` | Seconds before retry 1, 2, 3...; the last value repeats |
| `access-token-seconds` | `300` | Lifetime of a session access token |
| `session-max-seconds` | `2592000` (30 days) | Maximum lifetime of a session |
| `password-reset-url` | none | Application URL a password reset link points at; the token is appended |
| `signup.enabled` | `true` | `false` makes sign-up invite-only (the sign-up gate in the registration flow) |
| `mfa.mode` | `off` | `off`, `optional` or `required`; Required makes password and emailed-code users enrol an authenticator app |
| `passkeys.progressive` | `false` | `true` offers users with a password to add a passkey after signing in |
| `invitations.expiry-days` | `7` | Default invitation expiry, 1 to 30 |
| `redirects.wildcards` | on in staging, off in production | Wildcard redirect and sign-out URIs (one `*` in the left-most label) |
| `environment-type` | `staging` | `staging` or `production`; drives the admin UI's staging and production rules, and the Sandbox Developer team role |
| `emails.<type>.enabled` | `true` | `false` stops the `magic_auth`, `invitation`, `email_verification` or `password_reset` emails; the WorkOS events are still emitted |
| `portal.logo-redirect-url`, `portal.success-url.sso`, `portal.success-url.domain-verification` | none | Admin Portal settings of the admin UI, stored and shown; phasetwo-admin-portal 0.66 and idp-wizard 0.65 do not use them yet |
| `portal.support-email` | none | Admin Portal support email (team settings) |
| `issuer-mode` | `client_id` | `legacy` makes tokens and discovery documents carry `iss` = `https://api.workos.com`, as WorkOS's legacy issuer mode does (a migrated environment whose apps check it) |
| `dsync-custom-attributes` | none (`custom_attributes` is `{}`) | Directory Sync's custom attribute mappings, JSON `[{"name": …, "path": …}]`: each name becomes a key of every directory user's `custom_attributes`, read from the SCIM path (`title`, `name.givenName`, `emails[type eq "work"].value`, `urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:department`), `null` when the user has none. WorkOS's predefined names may leave out the path: `department_name`, `division_name`, `cost_center_name`, `employee_number`, `manager_id` (enterprise extension), `job_title` (`title`), `employment_type` (`userType`), `username` (`userName`). A directory's component key `workos.directory.custom_attributes` overrides it by name (`"path": null` removes one; the admin UI sets it with `PATCH dashboard/directories/{id}`). Values are computed when the IdP writes the user (D-92). The admin UI sets this key and the next through `dashboard/directory-sync/settings` |
| `dsync-inactive-users` | `delete` | What an IdP's deactivation (`active: false`) does to the directory user (D-3): `delete` removes it from the directory, as WorkOS does by default (a later `active: true` makes a new `directory_user_…` id); `keep` keeps it in state `inactive`. An `okta scim v2.0` directory's deactivation removes the user as a SCIM `DELETE` does, whatever this says, as WorkOS does (D-115; Okta creates a new user when it reassigns one). Either way the organization membership becomes `inactive`, the user's sessions in the organization end, and the Keycloak user stays enabled |

`_providerConfig.workos.hostname` is the binding itself and is set by `PUT environment`;
`_providerConfig.workos.hostname-aliases` (comma separated) and `_providerConfig.workos.issuer-host` are
set by `PUT hostnames`: the environment also answers on the aliases, and the issuer host replaces the
origin's host in issuers and in the URLs the environment hands out;
`_providerConfig.workos.environment-id` is the environment's ID, set once at the first binding.
`_providerConfig.workos.environment-name` is the environment's name in the admin UI, written by `PUT
environment` and back-filled at start-up from the realm display name; the branding display name does
not change it.

### Team roles of the admin UI

Binding an environment, and changing its `environment-type`, maintains five composite realm roles in
the master realm: `dashboard-admin`, `dashboard-developer`, `dashboard-sandbox-developer`,
`dashboard-support`, `dashboard-support-viewer`. Each grants a fixed set of the environment's
`<realm>-realm` client roles (`core/TeamRoles`, admin UI spec UI-D3). A master user holding one is a
team member of the admin UI (`../dashboard`). Admin also holds master `create-realm`, `manage-users`,
`view-users`, `view-events` and `view-realm`. Binding turns on admin events with details and a 90-day
expiration on the environment and on the master realm: they are the team's Activity Log.

### Organization policies

Each organization has a domain policy (included domains, allowed methods, MFA, automatic
membership), an organization policy (SSO for domain members, SSO for guests, MFA) and a
just-in-time setting, kept in this extension's tables (`WOS_ORG`, `WOS_ORG_DOMAIN`) and edited
through the admin UI (`dashboard/organizations/{id}/…`). They are not Phase Two organization
attributes, because an organization's own admin can rewrite those.

- SSO JIT (default on): a first sign-in through the organization's connection, by a user on one of
  its verified domains, creates the membership; off, the sign-in ends with
  `organization_membership_required`. Guests are never provisioned.
- SSO required: a domain member (guest) signing in to the organization must come through its
  connection when `domain_sso_required` (`guest_sso_required`) is set and a connection exists.
- Automatic membership (default off): a sign-in of a user whose verified email is on an included
  domain makes them an active member with the default role.
- Allowed methods and MFA are stored; the policy authenticators enforce them.
- The legacy organization attribute `workos.require_sso` is read once into both SSO flags, when the
  organization is first seen and by a start-up back-fill, then ignored.

### Roles in the admin UI

Role priority can be reordered for the environment (realm role attribute `workos.priority`) or for
one organization (`WOS_ORG.ROLE_PRIORITY`); a membership's `role` is its first role by that list.
Until a list is saved, environment roles rank oldest first, organization roles next, the default
role last. The admin UI deletes environment and custom roles, moving members who held only that role
to the default role; the WorkOS API still answers 501 for environment-role deletion.

### Users in the admin UI

Every application session that starts records the user's last sign-in (`workos.last_sign_in_at`)
and increments `workos.sign-in-count`; a user with no sign-in recorded is "Inactive". Events record
the public ID of the user they are about (`WOS_EVENT.USER_ID`), which the user page lists.

Attributes named `workos.*` on users, organizations, roles, clients and identity providers are not
settings: they hold the WorkOS data kept on those objects (`../docs/data-model.md`).

### Applications

An application's redirect and sign-out URIs follow WorkOS's rules (production: `https` or loopback
`http`; wildcards per `redirects.wildcards`), each list with a default. Keycloak's client attributes
`access.token.lifespan`, `client.session.max.lifespan` and `client.session.idle.timeout` set the
application's access-token duration, maximum session and inactivity timeout, ahead of the
environment's settings. API keys can expire, record their last use and their creator, and are
revoked by expiring them.

### Sign-in flows and policies

Binding an environment builds (or repairs) its flows: `workos browser` (email step with home IdP
discovery, the domain-policy gate `ext-workos-policy-gate`, a password, passkey or emailed code, the
conditional OTP step, the policy check `ext-workos-policy-check`) and `workos registration` (the
sign-up gate `ext-workos-signup-gate` first), and puts `ext-workos-sso-domain-gate` first in the
realm's `first broker login` flow: an organization's connection cannot create or link an account
outside the organization's verified domains, and the application gets `access_denied` /
`profile_not_allowed_outside_organization` (keycloak-orgs 0.210 refuses the same further down the
flow with an error page; D-67). Required action `ext-workos-passkey-prompt` offers a
passkey. Password policies `workos-zxcvbn(n)` and `workos-pwned` are available to every realm; the
latter calls Have I Been Pwned with a five-character hash prefix and fails open.

### Server settings

| Environment variable | Default | Description |
|---|---|---|
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_THREADS` | `4` | Size of the background pool |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_HOST_RELOAD_SECONDS` | `15` | How often host bindings are re-read |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_OUTBOX_INTERVAL_MILLIS` | `1000` | Pause between webhook outbox runs |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_PURGE_INTERVAL_SECONDS` | `3600` | Pause between purge runs |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_TEMPLATE_DIR` | `<kc.home.dir>/data/twerkos-import` | Environment templates applied at start, each once per database (`core/Templates`, D-68, `../docs/templates.md`) |
| `KC_SPI_PASSWORD_POLICY_WORKOS_PWNED_PWNED_URL` | `https://api.pwnedpasswords.com` | Base URL of the breached-password range API |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_MIGRATION_BASE_URL` | `https://api.workos.com` | The WorkOS API a migration reads. Server-wide on purpose: no environment can send its key, or its users' passwords through the fallback, elsewhere |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_MIGRATION_REQUESTS_PER_SECOND` | `20` | A migration's WorkOS request rate, per environment (WorkOS publishes higher limits, D-70) |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_MIGRATION_TICK_MILLIS` | `5000` | Pause between migration job runs (import pages, sync polls, the tail) |

### WorkOS API

Served at the environment's hostname on WorkOS's own paths, authenticated by the environment's API
key. The operations, their limits and the known gaps are in `../docs/supported-operations.md`;
anything else under a WorkOS root path answers 501 `unsupported_operation`. The contract is
WorkOS's (their published OpenAPI document), so this extension publishes none of its own.

### Events and webhooks

Writes are recorded in an event log and delivered to webhook endpoints from an outbox in the
database, signed `WorkOS-Signature: t=<ms>, v1=<HMAC-SHA256 of "t.body">`. Retries are scheduled in
the row, so they survive a restart. The realm event listener `ext-event-workos` reports changes made
outside the WorkOS API (admin console, Phase Two API and portal).

The admin UI (`dashboard/events`, `dashboard/webhooks`) filters the log by event names, date range,
organization, user and ID, exports it as CSV or JSON lines, and shows each delivery with its attempt,
HTTP status and the first 4 KB of the answer. It resends a delivery, sends test events (a sample per
event type, `src/main/resources/workos/webhook-samples.json`, synthetic, with the keys of WorkOS's
event schemas, built by `../tools/webhook-samples.py`, with fresh IDs) marked `test`, and reveals the signing secret (audited
by an admin event that does not carry it). Finished deliveries are kept 30 days, events 30 days.

### Email

One-time codes, password resets, invitations and Admin Portal setup links are template pairs under
`theme-resources/templates/{html,text}/workos-*.ftl` with strings in
`theme-resources/messages/messages_en.properties`, sent through Keycloak's email template provider
after the request commits.

The stack selects four providers, as Auth.it does (`--spi-email-template--provider=workos-email`,
`--spi-email-sender--provider=ext-email-override`,
`--spi-attributes-builder--provider=ext-email-attribute`,
`--spi-message-builder--provider=ext-email-attachment`). `workos-email` is Phase Two's
`freemarker-plus-mustache` provider with the email toggles of the admin UI
(`_providerConfig.workos.emails.<type>.enabled`) and the email preview. `ext-email-attribute` adds the
branding JSON (`branding`) and the display name to every template; `ext-email-attachment` attaches
the light logo inline (`cid:logoLight`) in a `multipart/related` part with the HTML. They need
keycloak-themes 0.97 on the server.

An email switched off is decided when the email is asked for (`core/Emails`) and again by
`workos-email` when Keycloak or keycloak-magic-link sends one of its own. The admin UI configures the
realm's SMTP server (`dashboard/emails/smtp`, the password write-only) and sends Keycloak's SMTP test
email to the signed-in team member.

### Admin UI P2 features

- **Impersonation** (`dashboard/users/{id}/impersonate`, setting `impersonation.enabled`): a one-time
  link `/user_management/impersonate/<ticket>` on the environment host leaves a 5-minute cookie and
  opens the default application's Initiate login URI; the next authorize gets a code for the user.
  The session lasts at most 60 minutes and carries `impersonator`; its tokens carry `act`.
- **JWT template** (`_providerConfig.workos.jwt-template`, `util/JwtTemplate`): extra access-token
  claims from `{{ user.* || 'default' }}` expressions; reserved claims are refused.
- **Emails → Events** (`WOS_EMAIL_LOG`, 30 days), **Analytics** (from `WOS_SESSION`), **Search**,
  attribute mapping editing and the connection's Sessions tab.
- **Social providers** Intuit, Salesforce, Slack, Vercel and Xero are Keycloak OIDC providers with the
  endpoints of their discovery documents; `provider=<Name>OAuth` routes through `Providers.KINDS`.

### SSO connections in the admin UI

`dashboard/connections/{id}` shows an organization's identity provider in WorkOS's terms (service
provider details, the IdP configuration, the certificate expiry, the attribute mapping) and renames,
enables or disables (`connection.activated`/`deactivated`), reconfigures and deletes it. Edit
configuration reads metadata and discovery documents with Keycloak's own identity-provider factory, as
its "Import from URL" does (`https`, and `http` in staging). Configure manually
(`dashboard/organizations/{id}/connections/setup`) makes a one-time portal link that opens idp-wizard
at `/realms/<realm>/wizard/wizard/<provider>/<protocol>?org_id=<Phase Two organization>`; the list of
providers is idp-wizard 0.65's (`core/Connections.WIZARD_PROVIDERS`).

### Migration from WorkOS

`core/migration/` imports a WorkOS environment through the services' import entry points, keeping
WorkOS's IDs, follows the WorkOS Events API, checks passwords against WorkOS for users whose hash
is missing or out of date (`auth/LegacyPasswordCredentialProvider`), tracks SSO connections and
integrations, and runs cutover. One node runs a migration's job at a time (a row lock with a lease).
`broker/` holds the `workos-saml` and `workos-oidc` identity providers, which also answer on WorkOS's
SSO URLs (`/sso/saml/acs/{key}`, `/sso/saml/metadata/{key}`, `/sso/oidc/callback/{key}` on the
environment's hostnames). The image includes keycloak-bcrypt 1.8.0 (Apache-2.0, pinned and
attestation-checked in the build) for imported bcrypt hashes. The user guide is
[../docs/migrating-from-workos.md](../docs/migrating-from-workos.md).

### Branding

`_providerConfig.branding.login` (JSON) holds the sign-in branding that the `twerkos` theme
(`../login-theme`) reads; saving it also writes the realm display name and the keys the Admin Portal
and the SSO wizard read (`_providerConfig.assets.theme.v2.*`,
`_providerConfig.assets.{logo,favicon,appicon}.url`, `_providerConfig.wizard.appName`). Binding an
environment sets its login and email themes to `twerkos` when the theme is installed. Logos, icons and
favicons are stored in the database (`WOS_ASSET`; SVGs sanitised) and served publicly at
`/realms/<realm>/workos/assets/<id>` with an immutable cache and a sandboxing CSP.

## Where this extension departs from the Phase Two conventions

| Convention | Here | Why |
|---|---|---|
| `first`/`max` pagination, 201 + `Location`, Keycloak error bodies | WorkOS cursors, statuses and error envelopes on the WorkOS API | The contract is WorkOS's; unchanged SDKs depend on it. The operator API follows the convention |
| Representations as Lombok classes | Ordered maps for WorkOS objects | Field order, explicit nulls and state-dependent fields are compared with captures of the real service. The operator API uses representation classes |
| Admin event on every mutation | WorkOS events and webhooks for WorkOS API writes | The caller is an API key, not an admin user. Operator API writes do raise admin events |
| Model interface, provider, adapter and SPI per entity | Service classes in `core/` over the entities | The tables are bookkeeping of this extension with no other consumer; the REST layer does not touch entities |
| Cypress for browser pages | Playwright, in `../conformance` | The acceptance suite drives the hosted pages through the WorkOS SDKs and example apps |
| Timestamps as `TIMESTAMP` | Epoch milliseconds (`BIGINT`) | As Keycloak's own tables; WorkOS timestamps carry milliseconds |

## License

Apache License 2.0; see `../LICENSE`. keycloak-orgs, which this extension requires, is under the
Elastic License 2.0.
