# Implementation plan: migrating a WorkOS environment into TwerkOS

**Status: draft for the project owner to review. Nothing here is implemented.** Written 6 Dec 2026
as a handoff for the coding agent that implements it.

Inputs, in order of authority when they disagree:

1. the instructions given to the implementer
2. the owner's answers to [§3 Decisions for the owner](#3-decisions-for-the-owner)
3. this plan
4. [`migration-from-workos.md`](migration-from-workos.md) (the analysis: what moves, what cannot,
   why the SSO URLs need Keycloak subclasses)
5. the Migration UI mockup (https://claude.ai/artifact/9mKxSu6Uh6oB7vCd9usCKX; its source was a
   scratch file, so treat Phase 7 in [§7](#7-phases) as the
   specification and the mockup as an illustration)

Read [`../extension/CLAUDE.md`](../extension/CLAUDE.md) before writing code. Its constraints
(wire contract, isolation, secrets, side effects after commit, changelog rules, conventions) apply
to everything here and are not repeated.

The design below comes from reading source and documentation. **None of it has been run.** Phase 0
tests the parts most likely to be wrong. When the plan is wrong, change course, record the finding
and the new decision in `decisions.md` (next free D-number), and keep going.

## 1. Goal

An operator can move one WorkOS environment into one TwerkOS environment from the admin UI:

1. Enter a WorkOS API key. TwerkOS imports organizations, users, memberships, roles, domains,
   invitations, SSO connections and webhook endpoints, **keeping every WorkOS ID**.
2. TwerkOS follows the WorkOS Events API until cutover, so changes made in WorkOS appear in
   TwerkOS within seconds.
3. Users keep their passwords: imported bcrypt hashes, plus a check against WorkOS at first sign-in
   for passwords changed after the hash export.
4. SSO connections keep working on their existing ACS URL and SP entity ID when that URL is on a
   hostname the customer owns. For the rest, the admin UI tracks the one change each IdP admin
   must make and gives them exactly what to enter.
5. Apps on the WorkOS SDKs keep their API key, client ID, issuer and stored IDs.
6. Cutover is a DNS change, with a checklist and a tail of sync afterwards.

**Done** means: the phases' acceptance tests pass in the container tests and the acceptance suite,
and one end-to-end rehearsal (§10) passes against the WorkOS emulator, recorded in `progress.md`.

## 2. Scope

| In | Out (separate plans) |
|---|---|
| Import and live sync of the objects in §6.3 | Directory Sync API and SCIM server (§11, P9) |
| `sk_live_` API keys accepted by import | WorkOS Connect `/oauth2/*` on the AuthKit host (§11) |
| More than one hostname per environment; legacy issuer mode | AuthKit page redirects `/sign-in`, `/sign-up` (§11) |
| Password hash import (bcrypt via keycloak-bcrypt; argon2id and pbkdf2 natively) and the WorkOS password fallback | Syncing TwerkOS writes back to WorkOS (no rollback after the tail) |
| Legacy SSO URLs: SAML ACS and OIDC callback on `/sso/...`, per-IdP SP key pairs | MFA secrets, sessions, OIDC client secrets, SCIM tokens (cannot be exported) |
| SSO connection migration tracker and IT admin message | Audit Logs import (nothing to import into) |
| Applications inventory with per-app checklist | Automatic discovery of apps calling `api.workos.com` |
| Migration section of the admin UI; cutover checklist | Multi-environment orchestration (one migration per environment) |

The Directories page of the mockup was shown as "Directory Sync is not available yet" until P9; it is
now Directory Sync's tracker (Directory Sync plan §7.5, P7.4b).

## 3. Decisions for the owner

Each has a default. The implementer uses the default unless the owner answers otherwise.

| # | Question | Default |
|---|---|---|
| O-1 | Do imported and synced writes emit TwerkOS events and webhooks? | **No.** They are recorded in the migration log only. Otherwise customers' webhook receivers get every change twice (once from WorkOS, once from TwerkOS) |
| O-2 | Imported webhook endpoints: enabled or disabled until cutover? | **Disabled**, enabled by the cutover step |
| O-3 | Imported invitations: re-send emails? | **No** emails during import or sync. The cutover checklist offers "re-send pending invitations" (tokens change) |
| O-4 | Store the WorkOS API key so the sync can run unattended? | **Yes**, encrypted with `Crypto`, deleted when the migration is finished |
| O-5 | Also accept the WorkOS API key as a TwerkOS API key? | **Yes**, an opt-in checkbox on the source form, so apps keep their key |
| O-6 | "Last seen on TwerkOS" in the Applications list | **Only from requests TwerkOS actually serves** (API key or client ID use). No shadow hostnames. Before DNS moves, the column says "Not yet" |
| O-7 | Who can run a migration? | Team members with `manage_realm` **and** `manage_users` on the environment |
| O-8 | Add `keycloak-bcrypt` (Apache-2.0, third party) to the image | **Yes**, pinned jar, verified with `gh attestation verify` in the Dockerfile build, after Phase 0 passes |
| O-9 | Time the WorkOS password fallback stays on after cutover | **14 days**, configurable |

## 4. Rules for this work

- **Never write to WorkOS.** The client issues only `GET` requests, and has no method that can do
  anything else. The one exception is the password fallback's `POST
  /user_management/authenticate`, which changes no WorkOS data.
- **The WorkOS API key is a production secret.** Encrypted at rest, never logged, never returned by
  an API (return the last 4 characters and the fingerprint only), removed on finish or cancel.
- **Password hashes are secrets.** The uploaded CSV is parsed in memory and never stored as a file.
  Hashes for users not yet imported are kept encrypted in a staging table and removed once applied.
- **IDs are WorkOS's.** Every imported object keeps its WorkOS ID through the existing storage
  (`Directory.ID_ATTR`, `MEMBERSHIP_ID_ATTR`, `WOS_ID_MAP`, `WOS_ORG`). No new place to store an ID.
- **Import goes through `core/` services**, not through Keycloak's admin REST API and not by writing
  entities from the REST layer. Where a service mints an ID or refuses a field, add an import-mode
  entry point to that service; do not copy its storage rules into the importer.
- **Idempotent and resumable.** Re-running any step changes nothing if the source has not changed.
  A crash in the middle resumes from the last saved cursor.
- **One node runs the job.** The job claims its migration row with a row lock, as the webhook
  outbox does (`WorkOSResourceProviderFactory.postInit`).
- No weakening of a security check to make a test pass. No WorkOS logos or assets. No owner
  names, home paths or WorkOS environment IDs in tracked files.

## 5. Phase 0: ground truth (do first, record results in `progress.md`)

Each item answers a question the rest of the plan depends on. Stop and redesign the affected
phase if an answer is no.

| # | Check | How | Plan depends on it in |
|---|---|---|---|
| 0.1 | keycloak-bcrypt 1.8.0 verifies a `$2b$10$` hash on Keycloak 26.8.2, with the realm on the **default** algorithm, and rehashes to the default on login | Add the jar to `AbstractTestBase` deps; import a user with `credentialData {"algorithm":"bcrypt","hashIterations":10}`; sign in via headless password; read the credential back | P1, P4 |
| 0.2 | Passwords over 72 bytes and the TwerkOS maxLength 72 policy: does Keycloak's policy check run on sign-in or only on set? | Same test, 80-byte password | P4 |
| 0.3 | `UserCredentialManager.isValid` in KC 26.8 offers a password input to every `CredentialInputValidator` that supports `password` when the built-in one fails | Read `DefaultUserCredentialManager` / `UserCredentialManager` source at 26.8.2 | P4 design |
| 0.4 | A `SAMLIdentityProvider` subclass can accept a response whose `Destination` is a legacy URL, and send AuthnRequests naming it | Spike: subclass, factory, a container test that posts a response signed by a test IdP key to `/sso/saml/acs/{key}` | P5 |
| 0.5 | An internal forward from `/sso/saml/acs/{key}` to the broker endpoint keeps the POST body and the original request URL that Keycloak checks | Same spike. If the forward loses the URL, route to a JAX-RS resource that calls the IdP's `callback()` endpoint directly | P5 |
| 0.6 | The WorkOS emulator (`.dev/emulator`, `@workos/emulate`) serves list endpoints with WorkOS pagination and `GET /events` with `after` and `range_start`, and records events for writes | Run it; seed through its API; read `/events` | Test strategy (§9) |
| 0.7 | The WorkOS OpenAPI (`.dev/emulator/node_modules/@workos/openapi-spec`) lists every field the importer reads, including organization IT contacts and connection `saml_options` | Read the spec | P2 |

## 6. Design

### 6.1 Components

```
admin-ui  Migration section (P7)
   │  dashboard API  …/workos/dashboard/migration/*        (resource/dashboard/DashboardMigration)
   ▼
core/migration/
   Migration        state machine, settings, the row lock, counts       (one per environment)
   WorkOSClient     GET-only client: pagination, Retry-After, timeouts, fingerprint guard
   Importer         ordered steps, each a Step with a cursor; calls the services below
   Steps            OrgsStep, DomainsStep, RolesStep, ConnectionsStep, UsersStep, IdentitiesStep,
                    MembershipsStep, InvitationsStep, WebhookEndpointsStep, ItContactsStep
   EventSync        Events API poller; one handler per event family; dedupe by event ID
   PasswordImport   CSV parsing, hash format mapping, staging
   LegacyPassword   the WorkOS password fallback (a CredentialProvider, see P4)
   SsoTracker       per-connection migration status, IT admin message, verification
   AppInventory     the applications list and its checklist rules
   Cutover          checklist evaluation, scheduled steps, tail, finish
broker/             workos-saml and workos-oidc IdP providers (P5)
routing/            /sso/saml/acs/{key}, /sso/oidc/callback/{key}; hostname aliases (P1)
```

`core/migration/` is a new sub-package. Existing services gain import-mode entry points (§6.4).

### 6.2 Data model

New changelog `jpa-changelog-workos-<yyyymmdd>.xml`. All tables carry `REALM_ID`, no foreign keys
to Keycloak tables, indexes prefixed `IDX_P2_`, entities listed in `WorkOSEntityProvider`, rows
removed with the realm (`Cleanup`).

| Table | Key columns | Purpose |
|---|---|---|
| `WOS_MIGRATION` | `REALM_ID` (PK), `STATE`, `SOURCE_KEY_ENC`, `SOURCE_KEY_LAST4`, `SOURCE_FINGERPRINT`, `SOURCE_CLIENT_ID`, `SOURCE_ENV_NAME`, `SETTINGS` (JSON), `EVENT_CURSOR`, `EVENT_RANGE_START`, `LAST_POLL_AT`, `LAST_EVENT_AT`, `LOCKED_BY`, `LOCKED_UNTIL`, `CUTOVER_AT`, `TAIL_UNTIL`, `FALLBACK_UNTIL`, `CREATED_AT`, `UPDATED_AT` | One migration per environment |
| `WOS_MIGRATION_STEP` | `REALM_ID`, `STEP`, `STATE`, `CURSOR`, `SOURCE_COUNT`, `OK_COUNT`, `NOTE_COUNT`, `FAILED_COUNT`, `STARTED_AT`, `FINISHED_AT` | Bulk import progress and resume |
| `WOS_MIGRATION_ITEM` | `REALM_ID`, `KIND`, `WORKOS_ID`, `SOURCE_HASH`, `STATUS` (`ok`, `note`, `failed`, `skipped`), `MESSAGE`, `UPDATED_AT`; unique (`REALM_ID`,`KIND`,`WORKOS_ID`) | Per-object result; the source hash makes re-runs skip unchanged objects; the failures CSV |
| `WOS_MIGRATION_EVENT` | `REALM_ID`, `EVENT_ID` (unique per realm), `EVENT`, `RESULT`, `MESSAGE`, `CREATED_AT` | Applied events: dedupe and the "Recent events" list. Purged 30 days after finish |
| `WOS_MIGRATION_PASSWORD` | `REALM_ID`, `WORKOS_USER_ID` or `EMAIL`, `HASH_ENC`, `FORMAT` | Staged hashes for users not yet imported |
| `WOS_MIGRATION_CONNECTION` | `REALM_ID`, `CONNECTION_ID`, `STATUS`, `CURRENT_ACS_HOST`, `NEW_ACS_URL`, `CONTACT_EMAIL`, `NOTE`, `SENT_AT`, `VERIFIED_AT` | SSO tracker |
| `WOS_MIGRATION_APP` | `REALM_ID`, `ID`, `NAME`, `KIND`, `CLIENT_ID`, `CHECKS` (JSON: done flags), `CREATED_AT` | Integrations the operator adds by hand (the rest are derived) |

`STATE` values: `draft` → `importing` → `syncing` → `cutover` (tail running) → `finished`; also
`paused` (from `importing` or `syncing`), `failed` (needs operator action), `cancelled`.

### 6.3 What is imported, from where

The order follows the migrator (`migration-from-workos.md`, "Order"). Each step pages with
WorkOS's `after` cursor (`limit=100`) and saves the cursor after each page.

| Step | WorkOS source | Written through | ID kept in | Notes |
|---|---|---|---|---|
| `roles` | `GET /authorization/roles` (all pages), `/authorization/permissions` | `Roles` | `WOS_ID_MAP` | Environment roles and permissions |
| `organizations` | `GET /organizations` | `Orgs` | `workos.id`, `WOS_ORG` | name, external_id, metadata, stripe customer id, timestamps |
| `organization_roles` | `GET /organizations/{id}/roles` | `Roles` | `WOS_ID_MAP` | |
| `domains` | on the organization (`domains[]`) | `Orgs` | `WOS_ID_MAP` | Verified state kept **without** a DNS check (import-mode only). Duplicates across orgs fail the item unless `domain-uniqueness=off` |
| `it_contacts` | `GET /organizations/{id}/it_contacts` (check in 0.7) | org IT contact (the existing `ItContactDialog` storage) | | Used by the SSO tracker as the default contact |
| `connections` | `GET /connections`, `GET /connections/{id}/saml_idp_signing_certs`, plus the **connection file** (§6.6) | `Connections` with provider `workos-saml` / `workos-oidc` | IdP config `workos.id` | Without a connection file entry, the IdP is created **disabled** with status "needs IdP details" |
| `users` | `GET /user_management/users` | `Users` | `workos.id` | email_verified, names, external_id, metadata, locale, timestamps; password from staging if present |
| `identities` | `GET /user_management/users/{id}/identities` | federated identity links | | Only for social providers configured in the environment; otherwise a note |
| `memberships` | `GET /user_management/organization_memberships` | `Members` | `workos.org_membership_id`, `WOS_ID_MAP` | role and roles, **status** (active, inactive, pending) |
| `directories` | `GET /directories` | `Directories.importDirectory` | the SCIM component, `WOS_ID_MAP` | SCIM types only; others skipped "not supported". No token (Directory Sync plan §7.2, D-117) |
| `directory_users` | `GET /directories/{id}/users` | `DirectoryUsers.importUser` | `WOS_DIRECTORY_USER.ID` | Matched to the user by email when the organization may take it (D-112), else a new user; membership `directory_managed`; SCIM id a placeholder until §7.3 |
| `directory_groups` | `GET /directories/{id}/groups`, members by `?group=` | `DirectoryGroups.importGroup` | `WOS_DIRECTORY_GROUP.ID` | Members exactly as WorkOS lists them |
| `invitations` | `GET /user_management/invitations` (pending only) | `Invitations` | new IDs | No emails (O-3) |
| `webhook_endpoints` | `GET /webhook_endpoints` | `Webhooks` | new IDs | Disabled (O-2), new secrets |

Matching: by WorkOS ID first. If no object has the ID, match users by email and organizations by
external_id, and then only if the match has no `workos.id`; a match with a different `workos.id`
is `failed` with "conflict", never overwritten.

Not imported, shown on the Data sync page as "Not carried over": sessions, refresh tokens, TOTP
factors, OIDC client secrets, SCIM tokens, Audit Logs, Events history.

### 6.4 Changes to existing services

| Service | Change |
|---|---|
| `ApiKeys.create(name, value)` | Accept `sk_live_` and `sk_test_` values of 32 or more letters or digits from the import path (a new `importKey`), keep the template path as it is. Lookup is already by hash (`ApiKeys.java:124`) |
| `Users` | `importUser(Map workosUser, PasswordHash hash)`: writes the given ID and timestamps, sets the credential from a hash (§6.5), no policy check on the hash, no email, no event (O-1) |
| `Orgs`, `Members`, `Roles`, `Invitations`, `Webhooks` | The same: an import entry point that takes the WorkOS object, keeps its ID and timestamps, and skips events and email |
| `Events.emit` | Skips when the session carries the attribute `workos.import` (set by the importer and the sync for their own transactions only). One place, so no service can forget |
| `Connections` | Create and update a `workos-saml` / `workos-oidc` IdP from a WorkOS connection plus its connection file entry |
| `HostRealmResolver`, `WorkOSRootPathFilter`, `Ctx.origin()` | Hostname aliases (P1) |
| `Ctx.issuer` | Legacy issuer mode (P1) |

### 6.5 Password hashes

| Format in the WorkOS export | Stored as | Notes |
|---|---|---|
| `$2a$`, `$2b$`, `$2y$` | `password` credential, `algorithm=bcrypt`, `hashIterations` = cost from the hash | Needs keycloak-bcrypt (O-8). Rehashed to the realm default on the first sign-in (Phase 0.1) |
| `$argon2id$` | Keycloak `argon2` credential (decode the PHC string into `credentialData` and `secretData`) | Check parameter mapping against Keycloak's `Argon2PasswordHashProvider` |
| `$pbkdf2$` | Keycloak `pbkdf2-sha256`/`pbkdf2-sha512` | Map digest and iterations; fail the item if the digest is not supported |
| `$scrypt$`, `$firebase-scrypt$`, `$bcrypt-pbkdf2-*`, `$bcrypt-ssha*`, unknown | No credential; user flagged `workos.password_pending` | Covered by the WorkOS fallback (P4) |

CSV columns per the WorkOS guide: `email,password_hash,first_name,last_name`. Match by email to an
imported user, else stage. Every user imported **without** a hash is also flagged
`workos.password_pending`, so the fallback covers passwords changed after the export.

### 6.6 The connection file

WorkOS's API does not return IdP configuration (`migration-from-workos.md`, "What has to move").
The operator supplies it as a JSON file, from the WorkOS dashboard or from WorkOS support. Format,
one entry per connection, keyed by `conn_` ID:

```json
{
  "conn_01HY…": {
    "type": "saml",
    "acs_url": "https://sso.example.com/sso/saml/acs/01hy…",
    "sp_entity_id": "https://auth.workos.com/01hy…",
    "idp_metadata_url": "https://idp.example/metadata.xml",
    "idp_metadata_xml": null,
    "idp_entity_id": "…", "idp_sso_url": "…",
    "sp_signing_key_pair": {"private_key": "-----BEGIN…", "certificate": "-----BEGIN…"},
    "sp_encryption_key_pairs": [],
    "attribute_map": {"email": "…", "first_name": "…", "last_name": "…", "idp_id": "…"}
  },
  "conn_01HZ…": {
    "type": "oidc",
    "redirect_uri": "https://sso.example.com/sso/oidc/callback/01hz…",
    "discovery_url": "…", "client_id": "…", "client_secret": "…"
  }
}
```

Key pairs are present only for connections moved to customer-owned keys while on WorkOS
(`migration-from-workos.md`, "Certificates"). The file is processed in memory; private keys and
client secrets go straight into the IdP's key provider and config (secrets encrypted as Keycloak
stores IdP secrets). Write the format into `docs/` as part of P2, with a JSON Schema.

## 7. Phases

Each phase lists what to build, where, and the tests that close it. Phases 1 to 3 are the spine;
4, 5 and 6 can run in parallel after 2; 7 builds on the APIs of 2 to 6; 8 last.

### Phase 1: foundations

1. **bcrypt provider.** Add keycloak-bcrypt to the `Dockerfile` (pinned version, attestation
   checked in the build stage) and to `AbstractTestBase` deps. Document in `extension/README.md`.
2. **`sk_live_` import** (`ApiKeys.importKey`). Test: an imported `sk_live_…` key authenticates the
   WorkOS API; a malformed value is refused; the template path still refuses `sk_live_`.
3. **Hostname aliases.** A realm attribute `_providerConfig.workos.hostname_aliases` (comma list),
   written by a new operator call `PUT /admin/realms/{realm}/workos/hostnames` and by the migration
   source form. `HostRealmResolver` maps each alias to the realm; uniqueness across realms enforced
   on write. `_providerConfig.workos.issuer_host` picks which host `Ctx.origin()` uses for the
   issuer and for URLs TwerkOS hands out (default: the primary hostname). Show aliases on the
   Domains page. Test: the API answers on each alias, a second realm cannot claim an alias, tokens
   carry the issuer host whichever alias served the request.
4. **Legacy issuer mode.** `_providerConfig.workos.issuer_mode` = `client_id` (default) or
   `legacy` (`iss` = `https://api.workos.com`, the value WorkOS uses). Both `Ctx.issuer` and the
   discovery documents follow it. Test: tokens and discovery in each mode; the acceptance suite
   passes in `client_id` mode unchanged.
5. **Event suppression** (`Events.emit` and the session attribute, §6.4). Test: a write in import
   mode creates no `WOS_EVENT` row and no delivery.

### Phase 2: source and bulk import

1. `WorkOSClient` (GET only): base URL `https://api.workos.com` (overridable server-wide for tests),
   Bearer key, `limit=100` pagination, `Retry-After` and 429/5xx backoff, 10 s timeout, a
   per-environment rate limit (default 20 requests per second). Uses Keycloak's
   `HttpClientProvider`, like `Webhooks`.
2. **Source.** `PUT …/dashboard/migration/source` with the key and client ID: calls
   `GET /organizations?limit=1` and `GET /user_management/users?limit=1` to verify, records the
   fingerprint (SHA-256 of the key) and the counts; refuses a different key later unless the
   operator confirms "new source" (the migrator's fingerprint guard). O-5 checkbox imports the key.
3. **Uploads.** Password CSV (`POST …/migration/passwords`, multipart, streamed) and connection file
   (`POST …/migration/connections-file`). Each returns counts and errors per row, never the values.
4. **Importer.** Runs the steps of §6.3 in order on the extension's executor, in batches of one
   page per transaction, with the row lock. Writes `WOS_MIGRATION_STEP` and `WOS_MIGRATION_ITEM`.
   Pause, resume, re-run (all, or one step), cancel. Re-run skips items whose source hash is
   unchanged.
5. **Event cursor first.** Before the first page of the first step, record `EVENT_RANGE_START` =
   now minus 1 minute, so P3 replays everything that changed during the bulk import.

Tests (container, against a WorkOS stub, §9): a full import keeps every ID; a re-run changes
nothing; a crash after page 3 resumes at page 4; a conflict item is `failed` and nothing is
overwritten; membership status survives; roles paginate past 100; a wrong key is refused; the
import emits no events and sends no email.

### Phase 3: live sync

1. `EventSync` polls `GET /events?events=<list>&after=<cursor>&limit=100` (first call with
   `range_start`) every 5 s while `STATE` is `syncing` or `cutover`. Events, oldest first, are
   applied one transaction per batch; the cursor and `WOS_MIGRATION_EVENT` rows commit with them.
2. Event families and handlers: `user.*`, `organization.*`, `organization_domain.*`,
   `organization_membership.*`, `role.*`, `organization_role.*`, `invitation.*`, `connection.*`
   (activated, deactivated, deleted only). Each handler re-reads the object from WorkOS by ID
   rather than trusting the event payload, so out-of-order or partial payloads cannot corrupt data;
   a 404 on re-read means delete. Event IDs already in `WOS_MIGRATION_EVENT` are skipped.
3. Lag = now minus the `created_at` of the newest applied event, or minus the last poll when the
   source is quiet. Expose it, the cursor, failures in the last 24 h and events per hour.
4. A handler failure marks the event `failed` and **does not** advance past it; after 5 attempts
   the migration goes to `failed` with the event named. The operator can skip it.

Tests: create, update, delete of each family on the stub appear in TwerkOS; an event delivered
twice is applied once; a sync restarted mid-batch neither loses nor repeats; changes made during
the bulk import are present afterwards.

### Phase 4: the WorkOS password fallback

Design (confirm with 0.3; if it fails, use an authenticator before the password form instead):

- `LegacyPasswordCredentialProvider` (a `CredentialProvider` and `CredentialInputValidator` for
  type `password`) that validates only when the user has `workos.password_pending` and the
  migration's `FALLBACK_UNTIL` is in the future.
- It calls WorkOS `POST /user_management/authenticate` with `grant_type=password`, the source
  client ID and key. A 200, or an error code among `mfa_challenge`, `email_verification_required`,
  `organization_selection_required`, `sso_required`, `mfa_enrollment` means **correct**; anything
  else means incorrect. 5 s timeout; on timeout, incorrect.
- On correct: store the password as a TwerkOS credential with the realm's policy, clear the flag,
  record an activity entry. Brute-force detection counts failures as it does today.
- It runs for both hosted sign-in (the browser flow's password form) and headless
  (`Headless.password`), since both go through `credentialManager().isValid`.

Tests: a user without a local hash signs in with the WorkOS password (stub returns
`mfa_challenge`), the flag is cleared and the second sign-in is local; a wrong password fails and
counts; after `FALLBACK_UNTIL` the fallback is off.

### Phase 5: legacy SSO URLs and SP keys

1. **Providers** `workos-saml` (extends `SAMLIdentityProvider` and its factory) and `workos-oidc`
   (extends `OIDCIdentityProvider`), in a new `broker/` package, with config fields `legacyAcsUrl`,
   `legacyRedirectUri`, `workosExternalKey`. Behaviour as in `migration-from-workos.md`, "What it
   would take to answer on the old URLs": a `DestinationValidator` that also accepts the legacy URL,
   AuthnRequests and SP metadata naming it, OIDC authorize and token requests using it. Keycloak
   internals used here get a `// KC 26.8:` comment each and join the list in `extension/CLAUDE.md`.
2. **Routing.** `POST /sso/saml/acs/{key}`, `GET /sso/saml/metadata/{key}`, `GET
   /sso/oidc/callback/{key}` on the environment's hostnames: look up the IdP by `workosExternalKey`
   and hand the request to its endpoint (approach decided in 0.5). Unknown key: 404 with WorkOS's
   error envelope.
3. **SP key pairs per IdP.** When the connection file has `sp_signing_key_pair` or
   `sp_encryption_key_pairs`, create a Keycloak key provider (`rsa` component) scoped to that IdP
   and use it for signing and decryption in `workos-saml`. Otherwise the realm keys, as today.
4. **The admin UI's SSO connection page** shows the legacy URLs when set; idp-wizard is unchanged.
5. **Organization domain gate** (`ext-workos-sso-domain-gate`) and JIT keep working with the new
   providers. Check that every place that filters IdPs by provider ID (`saml`, `oidc`) also takes
   `workos-saml`, `workos-oidc`.

Tests: a SAML response signed by a test IdP, with `Destination` = the legacy ACS URL, signs a user
in and returns the profile through `/sso/profile` with the same `conn_` ID; one with an unrelated
`Destination` is refused; an encrypted assertion with the imported encryption key decrypts; the
AuthnRequest names the legacy URL; OIDC sign-in through the legacy callback works; the acceptance
suite's enterprise IdP tests still pass against the unchanged providers.

### Phase 6: SSO tracker and applications inventory

**SSO tracker** (`SsoTracker`, table `WOS_MIGRATION_CONNECTION`):

- Status per connection: `not_started`, `sent`, `url_added`, `verified`, `no_change` (the ACS URL is
  already on a hostname of this environment), `blocked` (needs IdP details, or encryption without
  a key pair). `no_change` and `blocked` are computed; the rest are set by the operator, except
  `verified`.
- **New ACS URL** = `https://<SSO host>/sso/saml/acs/<external key>`, where the SSO host is a
  hostname alias chosen on the source page. SP entity ID and certificate unchanged.
- **IT admin message**: a template (stored with the email templates, editable) filled with the
  connection's values, IdP-specific notes (Entra: add a reply URL; Okta: other requestable SSO
  URLs; Google Workspace: only one ACS URL, agree a switch time; OIDC: new client secret), and an
  Admin Portal link for the organization. "Send" goes through `Emails` → `Background.afterCommit`
  to the organization's IT contact; "Copy" returns the text. Sending is an explicit operator click,
  one connection or a selection, never automatic.
- **Verified**: set automatically when a broker login for that IdP arrives on the new ACS URL
  (record the URL the response was posted to, in the `workos-saml` endpoint). Before DNS moves,
  only an operator can mark it. Whether WorkOS serves the new URL before cutover is an open
  question (§11).

**Applications inventory** (`AppInventory`):

- Derived entries: each application (client ID) in the environment, each imported webhook
  endpoint, one "Events API consumers" entry, and entries the operator adds (name, kind, client
  ID). Kinds: Node, Python, Go, Ruby, PHP, Java, .NET SDK; custom API calls; custom OIDC; AuthKit
  hosted UI; WorkOS Connect; webhook receiver; Events API consumer.
- Checklist rules per kind, computed from the environment: API base host (`api.workos.com` versus a
  moved custom domain), API key imported (O-5), issuer mode, redirect URIs present, webhook secret
  changes, Events cursor resets, Connect not supported (blocking, until §11), refresh tokens not
  transferable. The operator ticks manual items; each item is `ok`, `note`, `blocking`.
- "Last seen on TwerkOS": the newest API call with the environment's imported key, or token use
  for the client ID, from data TwerkOS already keeps (O-6). No new request logging.

Tests: status computation for each case; the message contains the right URLs and no secrets; send
uses the IT contact and queues after commit; app checklist results for each kind.

### Phase 7: admin UI Migration section

Add a `migration` entry to `admin-ui/src/app/nav.ts` (group `developer`, shown only when the caller
has O-7's permissions; its badge is the migration state), routes under `:environmentId/migration`,
and `DashboardMigration` with every route in `openapi/dashboard.yaml` (`DashboardContractTest`),
then `pnpm gen:api`. Pages, matching the mockup:

| Page | Route | Content | API |
|---|---|---|---|
| Status | `migration` | Phase rail (Connect, Bulk import, Live sync, Integrations, SSO connections, Cutover) with progress; headline figures (records mirrored, sync lag, events applied in 24 h, ready for cutover); events per hour, last 48 h; blockers list linking to pages. Empty state: "Connect a WorkOS environment" | `GET migration` |
| WorkOS source | `migration/source` | Key (password field, shows last 4 once saved), client ID, "also accept this key" (O-5), test and save; what the key can read; hostnames (primary, aliases, SSO host, issuer host); uploads for the password CSV and the connection file with counts | `GET/PUT migration/source`, `POST migration/passwords`, `POST migration/connections-file`, `PUT /workos/hostnames` |
| Data sync | `migration/data` | Per-step bars (ok, note, failed) with counts; failures CSV; re-run; live sync card (cursor, started from, lag, failed batches, pause/resume); recent events table; "not carried over" | `GET migration/steps`, `GET migration/items?status=failed` (CSV), `POST migration/import`, `POST migration/pause`, `…/resume`, `GET migration/events` |
| Applications | `migration/apps` | Counts by readiness; table (name and kind, client ID, last seen, status); drawer with the checklist; add an integration | `GET/POST migration/apps`, `PATCH migration/apps/{id}` |
| SSO connections | `migration/sso` | Counts by status; table (organization, type and IdP, current ACS host, status, note); drawer with status stepper, the values the IT admin needs with copy buttons, verification, the message with send and copy; bulk send; CSV export | `GET migration/connections`, `PATCH migration/connections/{id}`, `POST migration/connections/{id}/send`, `POST migration/connections/send` |
| Directories | `migration/directories` | The directory tracker (Directory Sync plan §7.4, §7.5, D-122): counts by status; table (organization, type, users, status); drawer with the status stepper (`verified` only from the IdP's first request), the IdP change, the new and WorkOS SCIM URLs, token status and sources with "enter the IdP's token", mapped users and groups, contact and note, the message with send and copy; CSV export; directories not migrated (not SCIM) | `GET migration/directories[/{id}]`, `PATCH migration/directories/{id}`, `POST migration/directories/{id}/send`, `POST migration/directories/{id}/token` |
| Cutover | `migration/cutover` | Checklist computed from the state; window and tail length; DNS records table (host, now, at cutover); rollback note; "Start cutover" disabled while blockers remain; "Finish migration" after the tail | `GET migration/cutover`, `PUT migration/cutover`, `POST migration/cutover/start`, `POST migration/finish` |

Use the existing UI components (`Table`, `MasterDetail`, `StatusBadge`, `Secret`, `CopyChip`,
`ConfirmDialog`, `Toast`). Confirmation dialogs for: changing the source key, re-running all
steps, sending messages in bulk, starting cutover, finishing. E2E: `admin-ui/e2e/migration.spec.ts`
runs the rehearsal of §10 through the UI.

### Phase 8: cutover

`Cutover` evaluates the checklist from live state:

1. Configuration freeze acknowledged by the operator (WorkOS emits no events for those changes).
2. Password CSV uploaded within the last 7 days (warning, not blocking).
3. Sync lag under 30 s.
4. No `blocking` items in Applications; no `blocked` SSO connections (others are warnings).
5. Operator confirms DNS records are ready (TwerkOS shows the records; it does not change DNS).

`POST cutover/start` sets `CUTOVER_AT`, `TAIL_UNTIL` (default 24 h) and `FALLBACK_UNTIL` (O-9),
enables imported webhook endpoints (O-2), turns on event emission for new writes, and offers
"re-send pending invitations". The sync keeps running until `TAIL_UNTIL`, then stops on its own.
`POST finish` (after the tail) deletes the stored WorkOS key unless the fallback still needs it,
then deletes it when `FALLBACK_UNTIL` passes, clears remaining `workos.password_pending` flags and
purges `WOS_MIGRATION_EVENT` and staging rows. Rollback before the tail ends is moving DNS back;
the page says so and does not pretend to do more.

Tests: blockers prevent start; start enables webhooks and sets the times; the tail stops the sync;
finish removes the key and staged secrets.

## 8. Operator API

Mirror of the dashboard routes under `/admin/realms/{realm}/workos/migration/*`, for scripted
migrations, in the operator API table of `extension/README.md`. Same service calls; the dashboard
class only adds the permission check and the admin UI's error mapping.

## 9. Test strategy

- **WorkOS stub.** A container-test helper (`support/WorkOSStub`, like `support/SmtpStub`) serving
  the WorkOS list, get and Events endpoints from in-memory fixtures, with WorkOS pagination,
  `Retry-After` on demand, and a way to append events. Fixtures are built from the OpenAPI spec's
  examples and `.dev/captures/emulator-responses.json`, so field names match WorkOS. If Phase 0.6
  shows the emulator is good enough, the acceptance-level rehearsal (§10) uses the emulator instead.
- **Unit:** hash format mapping, PHC decoding, checklist rules, status computation, cursor
  handling, the connection file schema.
- **Container:** each phase's tests above, plus isolation: a migration in one environment never
  reads or writes another's rows.
- **Acceptance:** after import from the emulator, run the existing `../conformance` suite against
  the TwerkOS environment with the same API key, client ID and IDs the SDK example apps stored.
- **Database matrix:** the new tables in `AbstractDbCompatibilityTest`.

## 10. Rehearsal (the definition of done)

1. Seed the emulator: 3 organizations with domains and roles, 50 users (some with passwords, one
   with MFA, two in two organizations), memberships with each status, 2 pending invitations, a
   SAML and an OIDC connection, a webhook endpoint.
2. In the admin UI: connect the source, upload a password CSV for 40 users and a connection file,
   run the import.
3. While syncing, change a user, add a membership, delete an organization in the emulator; see each
   arrive.
4. Sign in as: a user with an imported hash; a user without one (fallback); an SSO user through the
   legacy ACS URL.
5. Run the conformance suite's SDK tests against TwerkOS with the original key, client ID and
   stored IDs.
6. Start cutover, let a shortened tail (2 minutes) end, finish. The stored key is gone.

Record the run in `progress.md` with what passed, failed and was skipped.

## 11. Open questions and later work

**For WorkOS support** (from `migration-from-workos.md`; answers change P5 and P6, not the
design): whether existing connections moved to the custom API domain; exact OIDC redirect URI and
SP metadata URL formats; the environment's issuer mode; a bulk export of connection configuration;
whether WorkOS serves a connection whose `acs_url` override is on a customer domain. Until the
last is answered, "Verified on new URL" before DNS moves is operator-asserted only.

**Separate plans** (each needs its own analysis):

- **P9 Directory Sync:** planned in [`directory-sync-plan.md`](directory-sync-plan.md): `/directories`,
  `/directory_users`, `/directory_groups`, `dsync.*` events, and keycloak-orgs' SCIM server at
  `/scim/v2.0/{key}` with per-directory tokens. Its §7 adds a `directories` import step, a `dsync`
  sync family, ways to keep the IdP's token, and a directory tracker on the Directories page.
- **WorkOS Connect** paths on the AuthKit host, for generic OIDC and MCP clients.
- **AuthKit page redirects** (`/sign-in`, `/sign-up`) on the AuthKit host.

**Risks.** Keycloak internals in P5 (subclassing the SAML provider and its endpoint) may break on
a version bump; mark each use. The bcrypt provider is third-party code in the sign-in path; pin it
and re-run 0.1 on every upgrade. The WorkOS API rate limit for list calls is not published; the
client's default is conservative and configurable.
