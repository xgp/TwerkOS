# CLAUDE.md

Agent brief for the `keycloak-workos-compat` extension. Keep it true: update it in the same change
that invalidates it. The project-level documents are in `../docs/` (for users) and `../.dev/`
(for contributors: decisions, specifications, the development stack).

## Build & Test Commands

```
mvn clean install                               # unit + container tests
mvn test -Dtest=Class#method
mvn verify -Pcypress-tests,integration-tests    # CI: coverage and the database matrix
mvn spotless:apply                              # before every commit; the build checks formatting
../bin/poc up && ../bin/poc setup && ../bin/poc test   # the acceptance suite (WorkOS SDKs, Playwright)
```

Java 21 (run Maven on JDK 21). Docker is required for the container tests (Testcontainers, image
`quay.io/phasetwo/keycloak-crdb:<keycloak.version>`) and for the stack.

Do not run `mvn clean` or `mvn package` while the stack is serving tests: the stack mounts
`target/keycloak-workos-compat.jar`, and removing it breaks the running server.

## Architecture Overview

One JAR for Keycloak's `providers/`, registered with `@AutoService`, no framework. It needs
keycloak-orgs at runtime. Base package `io.phasetwo.keycloak.workos`.

- `WorkOS` — constants: provider ids, `_providerConfig.workos.*` keys.
- `routing/` — `WorkOSRootPathFilter` (pre-matching JAX-RS filter: environment hostname + WorkOS root
  path → `/realms/{realm}/workos/...`; under `/scim` only `/scim/v2.0/{segment}/…`; idp-wizard's
  `GET /realms/{realm}/orgs/config` to `Portal.wizardOrgsConfig`, D-130), `HostRealmResolver` (host → realm map, reloaded off the
  event loop).
- `resource/` — REST.
  - `WorkOSResourceProviderFactory` (id `workos`, realm resource; owns the executor and the timers),
    `WorkOSRoot` and its sub-resources (`AuthorizationResource`, `DomainsResource`,
    `InvitationsResource`, `PortalResource`, `EventsResource`, `WebhookEndpointsResource`,
    `DirectoriesResource` (Directory Sync's `/directories`: list, get, delete, D-101; the
    directory's `users` and `groups`, D-102), `DeprecatedDsyncResource` (`/directory_users` and
    `/directory_groups`, mounted twice)): the WorkOS API. `Api` holds the host check, API-key check, Idempotency-Key handling and rollback.
    `BrowserCors`: CORS on `POST /user_management/authenticate` and its preflight (`WorkOSRoot`'s one
    `@OPTIONS` method), the one route a browser SDK (authkit-js) calls with `fetch`, from the
    applications' web origins (`cors_origins`), on errors too; no other route sends CORS headers
    (D-136).
  - `WorkOSAdminResourceProvider` (id `workos`, admin realm resource) and `WorkOSAdminResource`: the
    operator API, plus `environments` (master only) for the admin UI.
  - `resource/dashboard/`: the admin UI's API (`DashboardResource` at `…/workos/dashboard`,
    `DashboardPermissions` for the areas of the admin UI spec §2.2, `DashboardList`,
    `DashboardError`, `DashboardCall` for error mapping, rollback and admin events; one class per
    area: `DashboardOrganizations`, `DashboardInvitations`, `DashboardUsers`, `DashboardApplications`,
    `DashboardApiKeys`, `DashboardBranding`, `DashboardEvents`, `DashboardWebhooks`,
    `DashboardConnections`, `DashboardDirectories` (Directory Sync's `directories/{id}`: settings
    (`PATCH`: name, type, Phase Two's switches, custom attribute overrides), delete, its directory
    users and groups (paged), the groups' role mappings, its tokens (generated, or the IdP's
    entered with `value` and checked against WorkOS first, D-120); creation is
    `organizations/{id}/directory` in `DashboardOrganizations`), `DashboardDirectorySync`
    (`directory-sync/settings`: `dsync-inactive-users` and `dsync-custom-attributes`), `DashboardEmails`, `DashboardAdminPortal`, `DashboardTeam` (the master
    realm's `team/…`), `DashboardAuthorization`
    and `DashboardAuthentication`, which extends it (mounted with `@Path("")`: roles, permissions,
    settings, providers)). Every route is in
    `src/main/resources/openapi/dashboard.yaml`; `DashboardContractTest` checks it.
- `representation/` — Lombok DTOs of the operator API.
- `core/` — services, one per subject (`Sessions`, `Tokens`, `Hosted`, `Headless`, `Directory`,
  `Users`, `Orgs`, `Members`, `Roles`, `Invitations`, `Events`, `Webhooks`, `Portal`, `SsoApi`,
  `PasswordResets`, `OneTimeCodes`, `Factors`, `Idempotency`, `Environment`, `ApiKeys`, `Clients`,
  `TeamRoles` for the admin UI's master composites, `OrgPolicies` for organization policies and
  JIT, `UserViews` for the admin UI's user fields, `Flows`, `PasswordPolicies`, `Providers`,
  `SignInPolicies` for the authentication settings, `Applications` for the admin UI's
  application settings, `Assets` (the image store), `Branding` (`_providerConfig.branding.login`
  and the keys derived from it), `Connections` (the SSO connection page and idp-wizard's provider
  list), `DeveloperSettings` (email toggles, SMTP, Admin Portal settings, Domains), `Team` (the admin
  UI's team members), `Activity` (the Activity Log), `Environments` (environment creation), and the P2
  services `Impersonation`, `EmailLog`, `Analytics`, `Search`, and `Templates` (environment
  templates applied at start), `Directories` (Directory Sync's directories: the `workos.directory.*`
  keys on the organization's SCIM component, made in TwerkOS or filled on first sight, the
  `directory` and `directory_key` id-map kinds, states, bearer tokens, D-87 to D-89; the WorkOS
  API's list with WorkOS's absolute cursors (`Keyset.absolutePage`), get, and delete, which keeps
  the members, no longer directory-managed (`Members.unmanage`, `Cleanup.directoryRemoved`), D-101),
  `DirectoryUsers` (the rows of `WOS_DIRECTORY_USER`, made on a SCIM create or on first sight, D-91;
  their custom attribute mappings; states and transitions, `dsync-inactive-users`, D-94; the
  lowercased `USER_NAME` and `EMAIL` lookups of WorkOS's uniqueness rules, back-filled at start-up,
  D-109),
  `DirectoryGroups` (the rows of `WOS_DIRECTORY_GROUP` and `_MEMBER`: ids, `IDP_ID` from
  `externalId` or the name, the `externalId` uniqueness of D-98, a group's identity of D-110
  (current `externalId`, else current name, unique on a create), members that move with a
  reactivated directory user and leave with a deleted one; `IDP_ID` kept through a rename, D-100;
  the admin UI's group list),
  `DirectoryRoles` (roles from group-to-role mappings: the resolver, and recomputation of
  directory-managed memberships once the directory maps a group, D-99; a migrated directory's
  mappings inferred from its imported memberships and confirmed together, D-123), `DirectoryUserFields` (pure: a directory user's WorkOS fields
  and `custom_attributes` from `RAW`, the `dsync-custom-attributes` mappings, D-92), `Dsync`
  (Directory Sync's events: `dsync.activated`, `dsync.deleted`, `dsync.user.*` with `previous_attributes`, one per
  SCIM write by what the API shows, `dsync.group.*` one per real change, emitted by `ScimGroups`,
  `dsync.token.*` on the Events API only; the directory user's and group's API JSON, D-96,
  D-100), `DsyncApi` (the WorkOS API's directory users and groups, current and deprecated routes,
  with WorkOS's absolute cursors and strict limit, `Keyset.absolutePage(Source, …)`, D-102)),
  plus `Keyset` (cursor pagination), `Background` (after-commit jobs), `Emails`, `Reconcile`,
  `Cleanup`, `Purge`.
- `core/migration/` — migration from WorkOS (`.dev/migration-implementation-plan.md`, D-69 onward):
  `Migration` (state machine, source, settings), `WorkOSClient` (GET only, plus the fallback's
  password check), `Importer` (steps, one transaction per object, cursors), `EventSync` (Events API,
  dedupe, the overlapping rescan; Directory Sync's `dsync.*` family through the import entry
  points, ignored for a directory once `Directories.verified`, D-118), `ScimTokenCheck` (a migrated
  directory's unknown bearer token checked once against its WorkOS SCIM URL while the password
  fallback's window is open, `Migration.fallbackOpen`; stored with `source: workos`; refusals
  cached, checks rate-limited per directory, 503 when WorkOS cannot answer, D-119; `enter`, the
  operator's entered token checked the same way at any time and stored with `source: entered`,
  D-120), `ScimIdMapping` (a migrated directory's imported rows take WorkOS's `scim_user_…`/
  `scim_group_…` ids: a job after WorkOS accepts the token pages its SCIM `/Users` and `/Groups`;
  an unknown id in a SCIM request is read with the request's own WorkOS token, D-121), `MigrationJobs` (the timer and the row lock), `PasswordHashes`,
  `PasswordImport`, `ConnectionFile`, `ConnectionImport`, `SpKeys`, `SsoTracker`,
  `DirectoryTracker` (the directory tracker of `WOS_MIGRATION_DIRECTORY`: per imported directory
  its WorkOS and new SCIM URLs, the IdP change of plan §7.4, token status and sources, mapped
  counts, the IT admin message; `verified` from the IdP's first authenticated SCIM request,
  recorded by `Directories.seen`; the cutover checklist's two directory warnings; D-122; the
  inferred group-to-role mappings and their confirmation, D-123),
  `AppInventory`, `Cutover`. Services gain import entry points (`Users.importUser`, `Orgs.importOrg`,
  `Members.importMembership`, `Roles.importEnvRole`/`importOrgRole`/`importPermission`,
  `Invitations.importInvitation`, `Webhooks.importEndpoint`, `ApiKeys.importKey`, and Directory
  Sync's `Directories.importDirectory`, `DirectoryUsers.importUser`, `DirectoryGroups.importGroup`
  for the steps `directories`, `directory_users`, `directory_groups`: WorkOS's ids kept, SCIM ids
  placeholders marked `IMPORTED = unmapped` until the token maps them, D-117); `Events.emit`
  writes nothing while the session carries `workos.import`. `core/Hostnames`: hostname aliases and the
  issuer host.
- `broker/` — `workos-saml` and `workos-oidc` identity providers (Keycloak's, answering on WorkOS's
  SSO URLs too), `SamlIdentityProviderFactory` (Keycloak's `saml` id, replaced by `workos-saml`'s so
  every SAML connection gets `WorkOSSamlEndpoint`), IdP-initiated sign-in in `WorkOSSamlEndpoint`
  (an unsolicited response gets an SSO-flow authentication session from `core/Hosted.unsolicited`,
  then Keycloak's own checks; its assertion is single-use; D-135) and `LegacySso`, the `/sso/saml/acs|metadata/{key}` and `/sso/oidc/callback/{key}`
  routes, which hand the browser on to the broker endpoint (D-75); `SpSigningKey`, the session wrapper
  that makes an imported SP signing key the one Keycloak's SAML broker signs with (D-79).
- `auth/` — the sign-in extensions of the admin UI: `ext-workos-signup-gate` (+ form action),
  `ext-workos-policy-gate`, `ext-workos-policy-check` (MFA's authenticator setup, removed again
  once MFA is no longer required, D-133), required action `ext-workos-passkey-prompt`;
  and `ext-workos-sso-domain-gate`, first in the first broker login flow (an organization's
  connection refused outside its domains with WorkOS's error, ahead of keycloak-orgs's own check).
  `core/Flows` builds and repairs the flows that use them (on `PUT …/environment`), and switches off
  keycloak-orgs' `ext-auth-org-add-user` in `post org broker login`, so idp-wizard's connections
  join members through `core/Hosted`'s JIT only (D-131).
- `policy/` — password policies `workos-zxcvbn(n)` (zxcvbn4j, shaded) and `workos-pwned`.
- `email/` — copied from Auth.it: `EmailAttribute` (`ext-email-attribute`, the branding in every
  template) and `EmailAttachment` (`ext-email-attachment`, the inline logo); plus
  `WorkOSEmailTemplateProviderFactory` (`workos-email`: Phase Two's freemarker-plus-mustache provider
  with the email toggles and the preview). They implement keycloak-themes 0.97 SPIs (provided scope).
- `scim/` — Directory Sync's SCIM server (`.dev/directory-sync-plan.md` §5):
  `TwerkOSScimServerProviderFactory` (id `twerkos`, order 200, SPI `organizationScimServerProvider`,
  named in the images, D-83), `TwerkOSScimServerProvider` (extends Phase Two's provider and wraps its
  server), `TwerkOSScimServer` (Metatavu's `OrganizationScimServer`: resolves the URL segment, an
  organization ID or a directory's `external_key`, and builds the context on the URL the request
  came in on, or 401 for a directory with no credential yet, D-88; checks TwerkOS's directory tokens
  before Phase Two's credential and builds Phase Two's context itself for a directory with tokens
  only, D-89; a migrated directory's unknown token checked against WorkOS (`ScimTokenCheck`,
  D-119); a refused credential on WorkOS's URL answers WorkOS's SCIM 401 body, D-114; records each authenticated request and successful write on the directory through
  `core/Directories`; the metadata endpoints still Phase Two's), `ScimGroups` (the six group
  methods from TwerkOS's directory groups, not Phase Two's organization roles: D-1; WorkOS's rules
  from a live probe, PATCH through `ScimPatch` on `RAW` plus `members`, D-98; its `dsync.group.*`
  events through `core/Dsync`, D-100), `WorkOSScimResource` (WorkOS's
  `/scim/v2.0/{segment}/…`, mounted by `WorkOSRoot#scim`, calling Metatavu's `ScimResources`; D-84;
  group bodies read as JSON and kept for `ScimGroups`, since Metatavu's `Group` drops `externalId`;
  user bodies too, for `ScimUsers`' type checks, D-108; WorkOS's 413 for a write body over
  2,000 KB, D-110; writes take `application/json` too, D-114),
  `ScimIds` (every user response names the directory user's `scim_user_…` id, with `meta` rebuilt
  from the row and the IdP's `userName` and `emails` from `RAW`, and `/Users/{id}` is translated
  back; D-91, D-109; user lists carry `ListResponse`'s `schemas` in WorkOS's key order, D-114), `ScimUsers` (create, PUT, PATCH and DELETE:
  `RAW` kept, only what Metatavu stores passed on and never `active`, `externalId eq` answered from
  `IDP_ID`, the azure GUID and Okta user ID rules, a missing `externalId` refused too, D-113; WorkOS's required attributes and JSON types, with its answers, and
  Metatavu's copy named by the directory user's email when `userName` is not an address, D-108;
  WorkOS's uniqueness of `userName` and of active users' emails (`taken`), Metatavu's copy without
  `emails`, D-109; a create naming an existing Keycloak user takes it (`adopt`) when the
  organization has it as a member or its email is on a verified domain of the organization, the
  profile untouched and later writes on `RAW` only unless the organization's directory made the
  user (`workos.directory_adopted` on the membership, `workos.directory_org` on the user), D-112;
  a new user off the organization's verified domains a pending member (`workos.status = pending`,
  `workos.directory_invited`) with an invitation (`Invitations.forDirectoryMember`) that makes the
  same membership active, D-128; deprovisioning (`Members.deprovision`) deletes a pending
  membership and resets an active one to the default role, restored with its roles on
  reactivation, and a deleted pending membership is provisioned anew (`provisionAgain`), D-129;
  `active` and `DELETE` act on the directory user's state and the
  membership (`Members.setStatus`), never the Keycloak user; D-3, D-93, D-94; an Okta directory's
  deactivation removes the user as `DELETE` does, D-115; an Azure directory's create naming a
  user's `externalId` is a PUT to that user, answered 201, D-116; every write marks the
  membership `workos.directory_managed` (`Members.manage`) and `ScimUsers` emits its
  `organization_membership.*` events, which the listener leaves to it, D-95 (the admin UI's rows
  add the managing directory through `Members.dashboardJson`, D-106); and one `dsync.user.*`
  event per write through `core/Dsync`, D-96)
  and `ScimPatch` (RFC 7644 PATCH on a resource's JSON, `RAW`, with Okta's and Entra ID's formats,
  D-90; `ScimPatch.read` reads a path for custom attribute mappings).
- `events/` — `WorkOSEventListenerFactory` (id `ext-event-workos`) and `WorkOSEventListener` (also
  marks a first SSO sign-in's email verified when it is on a verified domain of the connection's
  organization, D-131).
- `model/jpa/` — `WorkOSEntityProviderFactory` (id `workos-entity-provider`), `WorkOSEntityProvider`;
  `model/jpa/entity/` — the `Wos*Entity` classes.
- `util/` — `Ids`, `Json`, `Crypto`, `Params`, `WorkOSException`, `DomainNames` (the admin UI's
  domain validation), `RedirectRules` (redirect, sign-out and CORS rules, UI-D10), `SvgSanitizer`, `JwtTemplate` (the
  JWT template's Liquid subset).

## Key Design Constraints

- The WorkOS API's wire contract is WorkOS's. Field order, nulls, status codes, error envelopes and
  cursor semantics follow WorkOS, as the acceptance suite (`../conformance`) checks them. Do not
  "normalise" them to Phase Two conventions; the README lists the deliberate departures.
- No WorkOS SDK is ever patched. A test that fails is fixed in the extension.
- Environments are isolated: every row carries `REALM_ID`, every lookup checks it, and the API
  answers only on the environment's own hostname.
- Secrets are stored hashed (API keys, tokens) or encrypted (`util/Crypto`, webhook secrets,
  invitation tokens, idempotent responses). Never log them.
- The session's organization is never taken from Phase Two's active-organization attribute.
- The REST layer does not import entities or use the `EntityManager`; it calls `core/` services.
- Side effects never run on the request thread before commit: email goes through `Emails` →
  `Background.afterCommit`; webhooks through the outbox table.
- The pre-matching filter runs on the event loop: no session, no blocking I/O. It reads a map that
  `HostRealmResolver` rebuilds elsewhere.
- Internal Keycloak and keycloak-orgs APIs are used at eight marked sites (`OAuth2CodeParser`,
  `BruteForceProtector`, `AuthenticationManager.backchannelLogout`, `PortalLinkActionToken`,
  `AuthenticationProcessor.getClientData`, `AuthenticationManagementResource.copyFlow`,
  `ExecuteActionsActionToken` with `LoginActionsService.actionTokenProcessor` (team invitations),
  `RealmManager.importRealm` (environment creation)), plus Phase Two's
  `PhasetwoOrganizationScimServerProvider` (`scim/TwerkOSScimServerProvider`) and context
  (`scim/TwerkOSScimServer`) and `Argon2idEncoder` (`core/Directories`), plus keycloak-orgs' `OrganizationsResource.getOrganizationConfig`
  fields and defaults (`core/Portal`, D-130), plus Metatavu's
  `ScimResources`, whose organization endpoints `scim/WorkOSScimResource` mirrors, its
  `ExternalSharedSecretVerifier` (`core/Directories`) and its `ScimUserAdoption` (`scim/ScimUsers`,
  D-112) (`// keycloak-scim-server 1.10.0.2:`), plus the migration's copy of
  `SAMLEndpoint.Binding.handleSamlResponse` (`broker/WorkOSSamlEndpoint`, D-72), the override of
  `handleLoginResponse` there, which relies on it taking the authentication session from the
  callback's `getAndVerifyAuthenticationSession(relayState)` (D-135), and its reliance on
  `UserCredentialManager.isValid` asking every password validator and on `SAMLDecryptionKeysLocator`
  trying passive encryption keys (D-77, D-78). Each
  has a `// KC 26.8:` or `// keycloak-orgs 0.210:` comment saying why; re-read them on a version bump.

## Configuration

Per environment: realm attributes `_providerConfig.workos.<key>` (table in README), written through
`PUT /admin/realms/{realm}/workos/config`. Server-wide: `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_*`
(table in README), read in `WorkOSResourceProviderFactory.init`. Attributes `workos.*` on model
objects are data, not configuration.

## REST API

Operator API: table in README. WorkOS API: `../docs/supported-operations.md`.

## Database

`META-INF/jpa-changelog-workos-master.xml` includes one dated file per change. Never edit a shipped
file; add `jpa-changelog-workos-<yyyymmdd>.xml`. Index and constraint names are prefixed
`IDX_P2_`/`PK_P2_`, each index has a precondition, there are no foreign keys to Keycloak tables.
Every entity must be listed in `WorkOSEntityProvider`. Data back-fills run on `PostMigrationEvent`
in `WorkOSResourceProviderFactory` (environment IDs and names, organization policies, directory
users' lookup columns), idempotently. Rows are
removed on realm, user and organization removal (`WorkOSEventListenerFactory`, `core/Cleanup`).

## Test Infrastructure

- Unit: `KeysetTest` (also WorkOS's absolute cursors of the directory list, D-101, and of the
  directory user and group lists, D-102), `IdsTest`, `JsonTest`, `DomainNamesTest`, `RolesOrderTest`,
  `PasswordPoliciesTest`, `PasswordPolicyProvidersTest`, `RedirectRulesTest`, `AssetsTest`,
  `JwtTemplateTest`, `core/migration/MigrationUnitTest`, `core/DirectoriesUnitTest` (directory
  state, type, key and request-time rules), `scim/ScimPatchTest` (PATCH on `RAW`, fixtures read
  from `../.dev/captures/dsync/`), `core/DirectoryUserFieldsTest` (`RAW` → fields and
  `custom_attributes`, against WorkOS's captured answers; mappings and overrides; the email choice
  and the usable email of D-108),
  `core/PreviousAttributesTest` (`previous_attributes` of `dsync.user.updated`, D-96),
  `core/RoleMappingTest` (roles from mapped groups: priority, multiple roles, default role, D-99).
- Migration container tests (`migration/`): `BcryptImportTest` (keycloak-bcrypt, Phase 0.1),
  `FoundationsTest`, `ImportTest` (also Directory Sync's directories, users and groups with WorkOS's
  ids, D-117), `SyncTest` (also `dsync.*` events: directories, directory users and groups
  followed, a user WorkOS made again, deletions, and nothing followed once the directory is
  verified, D-118), `FallbackTest`, `ScimTokenCheckTest` (a migrated directory's WorkOS token
  checked once and stored, refusals cached, 503 while WorkOS fails, the rate limit, the window
  closed by the cutover, a directory made in TwerkOS never asking WorkOS; D-119; an entered token
  refused, 503, stored as `entered` without echoing it, 409 twice and over the limit, 422
  `not_migrated` on a directory made in TwerkOS; D-120), `ScimIdMappingTest` (an entered token
  maps every imported user and group to WorkOS's SCIM ids, `RAW` WorkOS's record, the IdP's ids
  then served; with WorkOS's lists failing, an unknown id read from WorkOS on the IdP's request,
  a group and its new member too, WorkOS's 404 asked once, never with a token TwerkOS generated;
  D-121), `SamlLegacyAcsTest`,
  `TrackerCutoverTest` (also the directory tracker: URLs, IdP change, token status, the token
  entered through it and the mapped counts, skipped non-SCIM directories, the message and its
  sending, verified on the IdP's first request, the checklist's warnings; D-122; group-to-role
  mappings inferred from the imported memberships, explained groups left out, the memberships a
  confirmation would change, confirmed together; D-123), on `support/WorkOSStub` (a WorkOS API stand-in following the live behaviour of
  D-70; each API key is its own WorkOS environment; Directory Sync's directories, directory users
  and groups, current and deprecated routes, with their `dsync.*` events for adds, updates,
  member changes and deletes; each directory's SCIM URL `/scim/v2.0/{external_key}` with its own
  bearer token, `Env.scimToken`, serving its users and groups as WorkOS's SCIM records with their
  own ids, `Env.scimId`) and `support/SamlIdp`
  (signed SAML responses).
  `AbstractTestBase` starts the stub before the container and passes it as the server's
  `migration-base-url`; `adminClient(...)`, used by every class that starts a server, waits for the
  first admin token and logs any wait (the health check can pass a moment before the token endpoint
  answers); it also loads the jars of `target/test-providers` (keycloak-bcrypt, fetched by
  the build with its digest pinned). Live checks against a real WorkOS account are scripts, not
  tests: `../stack/scripts/workos-live/` (they read `.env` and skip without a key);
  `check-dsync-migration-reads.mjs` asks WorkOS's test directories for every route and field the
  migration's Directory Sync readers use, which the stub and the rehearsal's stand-in serve. The rehearsal
  (plan §10) is `../stack/scripts/migration-rehearsal/rehearse.sh` with the admin UI's
  `e2e/migration.spec.ts`; its WorkOS is `workos-standin.mjs` (the emulator, plus Directory Sync's
  `/directories/{id}/users|groups`, a directory's SCIM endpoint with its token, and a control
  route for the IdP's changes on WorkOS), and its `directories` phase checks a directory's
  migration end to end.
- Container: `AbstractTestBase` (Keycloak with this extension from `target/classes` and the sibling
  libraries in `deps[]`; no context path, because `/auth` is a WorkOS root). `createEnvironment()`
  gives a realm bound to its own hostname with an API key; `workos(env, path)` sends the `Host`
  header. Use `await(...)` for anything asynchronous; never sleep then assert.
  `WorkOSAdminResourceTest`, `WorkOSApiTest`, `BrowserCorsTest` (CORS on authenticate: preflight,
  success, errors, refused origins; the operator API's `cors_origins` kept when absent, D-136),
  `WebhookDeliveryTest`, `IdpInitiatedSsoTest`
  (unsolicited SAML responses to a `saml` connection: code to the default redirect URI, `/sso/token`
  once, replay, Keycloak's checks, RelayState, the switch; D-135); the dashboard tests extend
  `AbstractDashboardTest` (team-member tokens built from `<realm>-realm` composites):
  `DashboardResourceTest`, `DashboardOrganizationsTest`, `DashboardUsersTest`,
  `DashboardAuthorizationTest`, `DashboardAuthenticationTest`, `DashboardApplicationsTest`,
  `DashboardBrandingTest`, `EnvironmentNameTest`, `DashboardDeveloperTest` (with `support/SmtpStub`, an
  in-test SMTP server), `DashboardTeamTest`, `SupportViewerWritesTest` (every write route of
  `dashboard.yaml` refuses a Support Viewer), `DashboardP2Test` (step 11), `DashboardDirectoriesTest` (a directory made in TwerkOS: Phase Two's
settings, `unlinked`, 401 before a token, 409, 422, `link_idp`, D-5 permissions, isolation; the
  `PATCH` of name, type, switches and overrides, the users and groups lists with their filters and
  cursors, one directory user with its groups and SCIM record, the user and group counts of
  the Features card, the confirmed delete; the membership rows' `directory_id` and
  `role_from_directory` (D-106) and the refused removal; the
  environment's Directory Sync settings at work on a SCIM user),
  `DirectoryTokensTest` (generated once, WorkOS's format and suffix, `validating`, two at most,
  revoked, permissions, isolation). Directory Sync (`scim/`): `ScimRealmSetupTest` (the SCIM flag and `scim-managed` role of D-82), `ScimProviderOrderTest`
  (`twerkos` chosen by order and by the SPI option, which a second server of its own checks; SCIM
  answers as Phase Two's), `ScimRoutingTest` (WorkOS's and Phase Two's SCIM URLs: create, PATCH,
  groups, delete, locations, 404s, isolation; plain JSON bodies and the list's `schemas` and key
  order, D-114), `DirectoriesTest` (keys filled on the first
  authenticated request or the admin UI's read, `external_key` routing, `linked`, Okta's type,
  disabled, a configuration made again, isolation; read through
  `GET /dashboard/organizations/{id}/directory`), `DirectoryCleanupTest` (`WOS_DIRECTORY_USER`,
  `WOS_DIRECTORY_GROUP` and `_MEMBER` removed with their user, organization and environment, D-86,
  D-97; a removed user's group membership gone through SCIM; a removed organization's directory
  gone from `/directories`; the user's and organization's rows read back through
  `/directory_users/{id}` and `/directory_groups/{id}`), `DirectoryApiTest` (the WorkOS API's `/directories`: field order,
  filters, absolute cursors, 404s, isolation, a directory made in Phase Two listed with its keys;
  delete with `dsync.deleted`, the member kept and no longer directory-managed, both SCIM URLs 404,
  its users and groups 404, a new directory after it; D-101; the directory's users and groups on
  the current and deprecated routes: field order, filters, cursors, 422s, 404s, `groups`, a
  deactivated user hidden, isolation; D-102), `ScimGroupsTest` (Okta's and Entra
  ID's captured group requests; scim-bridge's group rules as WorkOS answers them, D-110: required
  non-empty `displayName`, identity unique on a create, renames unchecked, member values, 413 over
  2,000 KB; WorkOS's rules of D-98: names repeat among groups with an `externalId`, `externalId` 409, unknown
  members dropped, filters, paging, attribute selection, 204, PUT, DELETE, deactivated and deleted
  members; isolation; Phase Two's URL; group-to-role mappings of D-99 through the dashboard's
  group routes: priority, multiple roles, default role, first and last mapping, membership events
  and the access token's `role`/`roles`; the directory users' `role`/`roles` from the mappings, the
  default before the first, `dsync.user.updated` on a mapping change, the default again when the last
  mapping is cleared, D-125), `PortalDsyncTest` (the Admin Portal's `dsync`
  intent: each directory type's idp-wizard SCIM wizard, the provider list before a directory, setup
  links with Directory Sync, the other intents still 501; D-107; the wizard's read of
  `scimEnabled` as the organization's admin, D-130), `ScimAuthTest` (tokens then Phase Two's
  secret on both URLs: wrong, missing, revoked, disabled, other organization, other environment;
  WorkOS's 401 body on its URL, D-114),
  `ScimIdsTest` (no user response carries a Keycloak ID; `meta` and `Location`; a SCIM id only in its
  own directory; a user without a row, and a Keycloak ID still accepted, D-91; the
  `dsync-custom-attributes` setting checked and used on create, D-92), `ScimProvisioningTest`
  (Entra ID's captured requests answered as WorkOS answered them: the GUID rule, PATCHes Metatavu
  alone refuses, `"False"`/`"True"`; `externalId` filter, duplicates accepted; `active` never
  reaching the Keycloak user; deactivation, reactivation, `DELETE` and a create after it, with the
  membership's status; `dsync-inactive-users`; D-93, D-94; scim-bridge's user rules as WorkOS
  answers them: `userName` and a usable email required, JSON types, the PUT's 404, a PATCH's null
  value, a `userName` that is not an address, the directory user's email choice; D-108;
  `userName` unique case-insensitively on create, PUT and PATCH, deactivated users included and
  deleted ones not; `userName eq` on the IdP's `userName`, D-126; an active user's chosen email unique, free once deactivated, refused on a
  reactivation; the email lowercased; D-109; an existing user taken by their organization or its
  verified domain, refused otherwise, the profile left to its owner, a directory made again taking
  its members back; D-112; a user off the verified domains pending with an invitation, through
  deactivation (the membership deleted), reactivation, `DELETE`, acceptance, the role reset and
  restored, and a domain verified later; D-128, D-129; an Okta directory's `externalId` an Okta user ID and an Azure one's a
  GUID, missing refused, on create, PUT and PATCH; D-113; an Okta directory's deactivation by
  PATCH or PUT a removal, `keep` included, and Okta's create after it new ids; D-115; an Azure
  create naming a user's `externalId` a PUT to it: reactivated in its groups, or updated; D-116), `DirectoryMembershipsTest`
  (`directory_managed` and the directory user's `custom_attributes` on the membership and its one
  `created` event, 422 `organization_membership_directory_managed` on delete, an API-made membership
  unchanged; D-95; a user off the verified domains created pending, then `invitation.created`,
  D-128; the SCIM test classes' organizations own `example.com`, verified, so their users are
  active members), `DsyncPayloadsTest` (`dsync.token.*`, `dsync.activated` once and first,
  `dsync.user.*` through create, PATCH, deactivation, reactivation, `keep` and `DELETE`, field order
  and `previous_attributes`, a refused write emitting nothing; D-96; `dsync.group.*` as WorkOS's
  live probe showed: one per real change, field order, `raw_attributes` only on created and
  deleted, no removals for a member deactivated or deleted or a group deleted, `user_added` again
  after a reactivation, `idp_id` kept through an Okta rename, activation first; D-100; an Okta
  deactivation's one `dsync.user.deleted`, D-115). `core/TemplatesTest` (the demo template, `../demo/templates/demo.json`, and the CI template, `../demo/ci/templates/ci.json`, whose permissions come before the roles that name them, D-134, and whose application has a CORS origin, D-136) and `FirstRunTest` (an empty server's first environment) each start a server of their own. The container also loads keycloak-themes, zxcvbn and, when it is built,
  the login theme (`../login-theme/dist_keycloak`), and selects the stack's email providers. The test image has no Phase Two
  authenticators, so sign-in behaviour is tested in the browser (`../admin-ui/e2e`).
- Database matrix (`-Pintegration-tests`): `AbstractDbCompatibilityTest` and one subclass per vendor.
- Acceptance: `../conformance` (node:test and Playwright through the unchanged WorkOS SDKs and
  example apps, pytest for the Python SDK; `scim/okta-scim.test.mjs`, Okta's SCIM 2.0 test files
  ported, D-114; `tests/authkit-js.test.mjs`, the unchanged authkit-react in `../apps/authkit-spa`
  in devMode, D-136). It needs the stack; it is the test of the wire contract.

## Conventions

`@AutoService` on factories, `@JBossLog` with printf-style messages, google-java-format through
`mvn spotless:apply`, no wildcard imports, `em.flush()` after `persist`, realm check after every
`em.find`, provider ids as constants in `WorkOS`.

## Sibling Projects

keycloak-orgs (organizations, roles, invitations, domains, portal-link token), idp-wizard and
phasetwo-admin-portal (Admin Portal links), keycloak-magic-link (emailed codes in hosted sign-in).
In this repository: `../dashboard` (serves the admin UI `../admin-ui` from Keycloak); the admin UI
specs are in `../.dev/admin-ui/`.
