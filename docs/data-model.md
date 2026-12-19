# Data model

This document covers what the extension stores, why each table exists, and what it reads from
Keycloak and Phase Two instead of copying it. §1–§5 describe the proof of concept's sign-in tables,
which are unchanged; §6 describes what the next scope added (writes, roles, invitations, events,
webhooks) and is where the current attribute conventions are.

Source:
- Entities: `extension/src/main/java/io/phasetwo/keycloak/workos/model/jpa/entity/`
- Schema: `extension/src/main/resources/META-INF/jpa-changelog-workos-master.xml`, which includes one
  dated Liquibase changelog per schema change (index and key names are prefixed `IDX_P2_`, `PK_P2_`) and
  runs automatically through `WorkOSEntityProvider`.

Related decisions: D-08 (headless sign-in), D-09 (hosted bridge), D-12 (switching into an SSO-only
organization), D-15 (IDs), D-17 (refresh tokens) and D-24 (stale organizations), and for §6 D-29
to D-51, all in [decisions.md](../.dev/decisions.md).

## 1. The dividing line

The rule was to copy nothing that Keycloak or Phase Two already owns. The extension stores only
what WorkOS's contract needs and Keycloak has no place for.

| Read live from Keycloak / Phase Two (never copied) | Stored by the extension (`WOS_*` tables) |
|---|---|
| Users, email, email-verified flag, passwords | WorkOS sessions, each with its organization |
| Organizations, domains, `workos.require_sso` | Refresh tokens: rotation and replay grace |
| Memberships and their roles (Phase Two organization roles; see §6 for the roles model) | Hosted bridge state; WorkOS authorization codes |
| Identity providers (connections) and the IdP→org link | Headless pending steps |
| OTP credentials (once a factor is verified) | One-time codes, password resets |
| Keycloak user sessions (browser SSO) | Factor and challenge objects; API keys; public IDs |
| Realm signing keys (used to sign WorkOS tokens) | Since the next scope (§6): organization and domain shadows, permissions, organization-role detail, invitations, events, webhook endpoints and outbox, idempotency records, portal links, SSO tokens |

Copying identities would have needed synchronisation. It would also have made Phase Two's admin UI,
organization wizard and home-IdP discovery disagree with what the API returns.

Each WorkOS object returned by the API is therefore built on request: a Keycloak or Phase Two
model, plus any of the extension's rows (`core/Directory.java`).

## 2. Common conventions

- **Every row has `REALM_ID`.** A realm is an environment (D-03). Every lookup is filtered by the
  realm of the host the request arrived on, so a code, token or key from one environment can never
  be found from another. This is the database half of environment isolation; the routing filter
  and the host check (D-04, D-05) are the other half.
- **Secrets are stored as SHA-256 hashes.** This covers refresh tokens, authorization codes,
  pending tokens, password-reset tokens and API keys. Where the hash is the primary key
  (`TOKEN_HASH`, `CODE_HASH`), a lookup is one indexed read and the plain value never exists in
  the database. The exceptions are listed in §5.
- **Times are epoch milliseconds (`BIGINT`).** Expiry is checked in code against `EXPIRES_AT`.
  Single use is recorded in `USED_AT`; the row is not deleted, so a replay can be told apart from
  an unknown value.
- **No foreign keys.** The other end of most links (a user, an organization, a Keycloak user
  session) lives in Keycloak's own tables or in the in-memory session store. Keycloak can delete
  those without telling the extension. The code treats a missing target as "gone": the session
  ends, the code is refused, and so on.
- **IDs** look like WorkOS IDs: a prefix plus a ULID (`session_01…`, `auth_factor_01…`), generated
  by `util/Ids`.

## 3. Relationships

```
                       Keycloak / Phase Two (live)
   ┌───────────┐   ┌──────────────┐   ┌──────────────────┐   ┌───────────────────┐
   │ realm =   │   │ user         │   │ organization     │   │ identity provider │
   │ environ-  │   │ (workos.id)  │   │ (workos.id)      │   │ (workos.id or     │
   │ ment      │   │              │   │ membership       │   │  WOS_ID_MAP)      │
   └─────┬─────┘   └──────┬───────┘   │ (workos.org_     │   └─────────┬─────────┘
         │ REALM_ID       │ USER_ID   │  membership_id)  │             │ IDP_ALIAS
         │ on every row   │           └────────┬─────────┘             │
         ▼                ▼                    │ ORGANIZATION_ID       │
                                               ▼                       ▼
 hosted:  WOS_AUTH_REQUEST ──(Keycloak login)──► WOS_AUTH_CODE ──┐
 headless:          WOS_PENDING_AUTH (0..n steps) ───────────────┤ authenticate
                                                                 ▼
                    Keycloak user session ◄── KC_USER_SESSION_ID ─ WOS_SESSION ◄── SESSION_ID ── WOS_REFRESH_TOKEN (chain)
                                                                 ▲
 one-time:  WOS_ONE_TIME_CODE, WOS_PASSWORD_RESET ── USER_ID ────┘ (a reset ends every session)
 MFA:       WOS_AUTH_FACTOR ──CREDENTIAL_ID──► Keycloak OTP credential;  WOS_CHALLENGE ── FACTOR_ID ──► factor
 callers:   WOS_API_KEY (per realm)          ids: WOS_ID_MAP (per realm)
```

## 4. Tables

### `WOS_SESSION`: the WorkOS session

Keys and indexes: PK `ID` (`session_…`, the token's `sid`). Indexed on `USER_ID` and
`KC_USER_SESSION_ID`.

| Column | Purpose |
|---|---|
| `USER_ID`, `CLIENT_ID` | Whose session it is, and through which WorkOS application |
| `ORGANIZATION_ID` | **The organization for this session.** Every access token takes `org_id`/`role` from it; a switch changes it |
| `AUTH_METHOD`, `IDP_ALIAS`, `AUTH_TIME` | How and when the user signed in. They become `authentication_method` and `auth_time` |
| `KC_USER_SESSION_ID` | The Keycloak browser session from a hosted sign-in (null for headless) |
| `STATUS` | `active`, `revoked` or `expired` |
| `EXPIRES_AT` | Absolute session lifetime (30 days by default) |
| `IP_ADDRESS`, `USER_AGENT` | Reported by `listSessions` |

**Why Keycloak's model wasn't enough.**
- WorkOS binds one organization to each session, and two browsers of the same user can sit in
  different organizations (criterion C7).
- Keycloak user sessions have no such field.
- Phase Two's "active organization" is a single attribute on the user. The rules forbid reading
  it, because it would make one browser's switch leak into the other.
- WorkOS's session ID also outlives any single token and must appear as `sid`.

**Links.**
- Sign-out and `revokeSession` set `STATUS=revoked` and revoke the refresh-token chain. They also
  end the linked Keycloak user session, so the next hosted sign-in asks for credentials (C8).
- A password reset ends every active session of the user.
- If the user has left the organization, refresh drops `ORGANIZATION_ID` (D-24).

**Locking.** Each refresh locks the session row (`PESSIMISTIC_WRITE`). This is the one
serialisation point for refresh (see the next table).

### `WOS_REFRESH_TOKEN`: the rotation chain

Keys and indexes: PK `TOKEN_HASH`. Indexed on `SESSION_ID`.

| Column | Purpose |
|---|---|
| `SESSION_ID` | The session this token belongs to |
| `USED_AT` | When the token was first redeemed; null while it is current |
| `SUCCESSOR_HASH` | The token issued in exchange for this one |
| `SUCCESSOR_VALUE` | **The plain successor**, kept only during the replay grace |
| `REVOKED` | Set on sign-out, revocation or reset |

**Why it exists.** WorkOS refresh semantics have no Keycloak equivalent:
- Every refresh issues a new refresh token.
- Replaying an old token within 30 seconds of the successor's first use returns *the same*
  successor and access token. After that it fails with `invalid_grant` (C6).
- Two simultaneous refreshes from one app converge on one token (C5).

Keycloak's own refresh tokens either do not rotate, or rotate without a grace period.

**How the grace works** (D-17):
1. A refresh first locks the session row. Concurrent refreshes therefore run one after another.
2. The first one rotates the chain and records `SUCCESSOR_VALUE`.
3. The second one finds `USED_AT` set and returns the stored successor.

The successor's value is kept in plain form because a replay has to hand back the same value, and
a hash cannot be turned back into it. It is cleared:
- once the successor has been in use for longer than the grace period, or
- when the session ends.

### `WOS_AUTH_REQUEST`: hosted bridge state

Keys and indexes: PK `ID`.

| Column | Purpose |
|---|---|
| `CLIENT_ID`, `REDIRECT_URI`, `STATE`, `CODE_CHALLENGE` | The app's original authorize request: echoed `state`, and the app's PKCE challenge |
| `ORGANIZATION_ID`, `CONNECTION_ALIAS`, `PROVIDER` | Selectors from the authorize URL (`organization_id`, `connection_id`, `provider`) |
| `KC_VERIFIER` | The **bridge's own** PKCE verifier toward Keycloak |
| `CSRF` | Guards the organization picker's form post |
| `USER_ID`, `KC_USER_SESSION_ID`, `AUTH_METHOD`, `IDP_ALIAS`, `AUTH_TIME` | Filled in when Keycloak returns. Used if the picker must be shown |
| `STATUS` | `pending` (at Keycloak), `choose` (picker shown), `used`; or `intent` (see below) |
| `EXPIRES_AT` | Short-lived |

**Why it exists.** Hosted sign-in involves two OAuth exchanges back to back (D-09):
1. The app sends the browser to `/user_management/authorize`.
2. The bridge starts a separate authorization at Keycloak, with its own PKCE.
3. The browser signs in at Keycloak and comes back to the bridge.
4. The bridge redeems Keycloak's code in-process.
5. The bridge issues a WorkOS code to the app.

Between steps 2 and 5, the app's request has to be held server-side. Keycloak's
`authenticationSession` belongs to Keycloak's own exchange and ends at step 3.

**The `intent` rows.** This table also stores an *organization intent* (D-12). When a refresh asks
to switch into an SSO-only organization, the switch is refused with `sso_required`. The response
carries an `authkit_redirect_url` naming an `intent` row, and the hosted sign-in started from that
URL lands the user in that organization. Reusing the table avoided a separate one for a short-lived
record with the same lifetime and checks.

### `WOS_AUTH_CODE`: the WorkOS authorization code

Keys and indexes: PK `CODE_HASH`.

| Column | Purpose |
|---|---|
| `CLIENT_ID`, `REDIRECT_URI`, `CODE_CHALLENGE` | Must match on redemption; the app's `code_verifier` is checked against the challenge |
| `USER_ID`, `ORGANIZATION_ID`, `AUTH_METHOD`, `IDP_ALIAS`, `AUTH_TIME`, `KC_USER_SESSION_ID` | Everything needed to create the `WOS_SESSION` on redemption |
| `EXPIRES_AT`, `USED_AT` | Valid for 5 minutes, usable once |

**Why it exists.** The app redeems the code with `authenticateWithCode`. That code has to be a
WorkOS code bound to *the app's* PKCE challenge and redirect URI. Keycloak's code is bound to the
bridge.

Redemption locks the row, so a code raced by two requests is spent once (NC2). A wrong verifier
leaves the code unspent (NC1).

### `WOS_PENDING_AUTH`: headless steps

Keys and indexes: PK `TOKEN_HASH` (the `pending_authentication_token`).

| Column | Purpose |
|---|---|
| `CLIENT_ID`, `USER_ID` | Who is signing in, through which application |
| `STEP` | `email_verification`, `mfa_challenge` or `organization_selection`. The only grant that accepts this token |
| `AUTH_METHOD`, `AUTH_TIME` | Carried from the first factor to the session that is finally created |
| `DATA` | Step-specific JSON, for example the organization list offered for selection |
| `EXPIRES_AT`, `USED_AT` | Single use |

**Why it exists.** In WorkOS headless sign-in, the caller picks the grant on each call. Each
missing requirement comes back as an error with a token good for exactly one next step (D-08):

1. Password.
2. If the email is unverified: `email_verification_required`, then the email-verification grant.
3. If the user has a factor: `mfa_challenge`, then the TOTP grant.
4. If the user has several memberships: `organization_selection_required`, then the
   organization-selection grant.

Keycloak's flow state is tied to a browser authentication session and decides the order of steps
itself, so it cannot be driven this way.

A token offered to the wrong grant, or offered twice, is refused and left unchanged (H11).

### `WOS_ONE_TIME_CODE`: Magic Auth and email verification

Keys and indexes: PK `ID` (the `magic_auth_…` / `email_verification_…` object ID). Indexed on
`(REALM_ID, USER_ID, KIND)`.

| Column | Purpose |
|---|---|
| `USER_ID`, `EMAIL`, `KIND` | `magic_auth` or `email_verification` |
| `CODE` | The six-digit code (plain; see §5) |
| `ATTEMPTS` | Three wrong tries lock the code |
| `SUPERSEDED` | Set on every earlier code when a new one is issued: only the latest code counts |
| `EXPIRES_AT`, `USED_AT` | 10 minutes, single use |

**Why it exists.**
- WorkOS returns these as objects that can be fetched by ID (`getMagicAuth`,
  `getEmailVerification`).
- Their rules (latest-only, attempt lock, and "previously used" reported differently from
  "invalid") have no equivalent in Keycloak's action tokens or OTP.

### `WOS_PASSWORD_RESET`

Keys and indexes: PK `ID` (`password_reset_…`).

| Column | Purpose |
|---|---|
| `USER_ID`, `EMAIL` | |
| `TOKEN_HASH` | Hash of the token sent in the reset link |
| `EXPIRES_AT`, `USED_AT` | 15 minutes, single use |

**Why it exists.**
- `createPasswordReset` returns an object that `getPasswordReset` can look up by ID.
- The link points at the *application's* reset page (realm attribute `_providerConfig.workos.password-reset-url`),
  not at Keycloak's.
- Keycloak's reset action tokens are stateless JWTs that cannot be looked up and lead to
  Keycloak's own pages.

A successful reset sets the new password through Keycloak's credential manager, marks the email as
verified, and ends every session (H8).

### `WOS_AUTH_FACTOR` and `WOS_CHALLENGE`: MFA

`WOS_AUTH_FACTOR` has PK `ID` (`auth_factor_…`) and is indexed on `USER_ID`.

| Column | Purpose |
|---|---|
| `USER_ID`, `TYPE` | `totp` only |
| `SECRET`, `ISSUER`, `USER_LABEL` | The secret returned once, as the QR code and URI, at enrolment |
| `VERIFIED` | False until the first correct code |
| `CREDENTIAL_ID` | The Keycloak OTP credential created on verification |

`WOS_CHALLENGE` has PK `ID` (`auth_challenge_…`).

| Column | Purpose |
|---|---|
| `FACTOR_ID`, `USER_ID` | The factor being challenged |
| `ATTEMPTS`, `EXPIRES_AT`, `VERIFIED_AT` | Challenge lifetime and single verification |

**Why they exist.** WorkOS models MFA as two objects with their own IDs and life cycles:
1. A factor is enrolled.
2. A challenge is issued against it.
3. The challenge is verified (`createUserAuthFactor`, `challengeFactor`, `verifyChallenge`,
   `deleteFactor`).

A Keycloak OTP credential is only the final state of that process. Keycloak has no "enrolled but
unverified" factor and no challenge object.

The table holds the factor until it is verified. From then on Keycloak's OTP credential is the
record that counts: TOTP codes are checked against the realm OTP policy, and deleting the factor
removes the credential.

### `WOS_API_KEY`

Keys and indexes: PK `ID`. Indexed on `KEY_HASH`.

| Column | Purpose |
|---|---|
| `NAME` | Label |
| `KEY_HASH` | SHA-256 of the key |
| `PREFIX` | Leading characters, kept for identification |

**Why it exists.**
- The SDK sends a static `Authorization: Bearer sk_…` key on every server call.
- Keycloak's equivalent, a service-account client, would need the caller to fetch a token first,
  which changes the app.
- Keys are per realm, so one environment's key is unknown to another (N-E cross-key).
- Keys are created through the extension's admin endpoint (`POST /admin/realms/{realm}/workos/api-keys`),
  which requires a master-realm admin token. Only the hash is stored.

### `WOS_ID_MAP`: public IDs that have nowhere else to live

Keys and indexes: PK `PUBLIC_ID`.

| Column | Purpose |
|---|---|
| `KIND` | `connection`, `membership` or (next scope) `profile` |
| `INTERNAL_ID` | IdP alias, or `orgId:userId` |

**Why it exists.** WorkOS IDs must be stable and opaque. Where Keycloak has an attribute to hold
one, it is stored there, following the migrator's convention (D-15):
- `workos.id` on users and organizations;
- `workos.org_membership_id` on Phase Two memberships;
- `workos.id` in an identity provider's config, if it was set there.

This table covers the rest, and makes lookup by ID a single read:
- Connections created by hand get a generated `conn_…` ID here.
- Memberships are also indexed here so that `getOrganizationMembership(id)` does not have to scan
  every organization.

## 5. Values not stored as hashes, and why

| Value | Why plain | Exposure |
|---|---|---|
| `WOS_REFRESH_TOKEN.SUCCESSOR_VALUE` | A replay inside the grace period must return the identical token | At most about 30 s after the successor's first use; cleared on sign-out |
| `WOS_ONE_TIME_CODE.CODE` | Six digits: a hash adds little, because all 10⁶ values can be hashed in moments. Protection is the 3-attempt lock, the 10-minute lifetime and latest-only | Until used or expired |
| `WOS_AUTH_FACTOR.SECRET` | TOTP verification needs the secret itself | Same exposure as Keycloak's own OTP credential secret |
| `WOS_AUTH_REQUEST.KC_VERIFIER` | Sent to Keycloak in-process to redeem its code | Minutes |

A production version would encrypt the factor secret at rest. The rest are short-lived by design.

## 6. Next scope: what was added

The dividing line of §1 still holds. The next scope (D-29 onward in [decisions.md](../.dev/decisions.md))
added writes, so the rule became NS-03: new state lives here first, in a table or in an attribute
slot that already exists, and each place where Phase Two's own surfaces ignore it is listed as a leak
in [supported-operations.md](supported-operations.md).

### 6.1 Attribute conventions

State that has a natural owner in Keycloak or Phase Two is kept there as an attribute, so Phase
Two's API and portal carry it along.

| Where | Attribute | Meaning |
|---|---|---|
| Realm role | `workos.role=true` | The role is an environment role (NS-06) |
| Realm role | `workos.id`, `workos.name`, `workos.created_at`, `workos.updated_at` | Its WorkOS ID, display name and timestamps. The description is the realm role's own |
| Realm role | `workos.permissions` (one value per slug) | The role's permission slugs |
| Phase Two organization | `workos.id`, `workos.external_id`, `workos.metadata.<key>`, `workos.created_at`, `workos.require_sso` | As before; `external_id` and metadata are now written by the API |
| Phase Two member | `workos.org_membership_id`, `workos.updated_at` | The membership's ID and last change |
| Phase Two member | `workos.status=inactive` | Deactivated (NS-11). Absent means active |
| Phase Two invitation | `workos.id` | The `WOS_INVITATION` row it mirrors |
| User | `workos.id`, `workos.external_id`, `workos.metadata.<key>`, `workos.name`, `workos.updated_at`, `workos.last_sign_in_at` | `workos.name` is new: WorkOS's `name` is its own field |
| Identity provider config | `workos.connection_type` | The WorkOS type. A value ending in `OAuth` marks a social provider set up as OIDC (Apple) |
| Realm (environment) | `_providerConfig.workos.<key>`: `hostname`, `default-role`, `multiple-roles`, `domain-uniqueness`, `dns-resolver`, `invitation-url`, `default-client-id`, `webhooks.allow-http`, `webhooks.retry-seconds`, `access-token-seconds`, `session-max-seconds`, `password-reset-url` | Environment settings. `hostname` is set by `PUT /admin/realms/{realm}/workos/environment`, the rest through `PUT /admin/realms/{realm}/workos/config` (`extension/README.md`) |
| Realm (environment) | `_providerConfig.orgs.config.scimEnabled=true`, realm role `scim-managed` | Directory Sync: keycloak-orgs' SCIM API is on, and the role marks the users SCIM provisions. Set when the environment is bound, and at start for environments bound before. `scim-managed` is not an environment role and cannot be used as a role slug |

Organization-role *mappings* are Phase Two's own: a membership holds a WorkOS role by holding the
same-named Phase Two organization role.

### 6.2 New tables

Every table has `REALM_ID`; lookups are filtered by it as in §2. Times are epoch milliseconds.

**`WOS_ORG`: organization shadow.** PK `ORG_ID` (the Phase Two ID). `PUBLIC_ID`, `CREATED_AT`,
`UPDATED_AT`. Phase Two organizations have no timestamps; lists are ordered and paged by
(`CREATED_AT`, `PUBLIC_ID`) straight from this table. A row is made on first sight of an organization
that has none (made in Phase Two, or before this scope).

**`WOS_ORG_DOMAIN`: organization-domain object.** PK `ID` (`org_domain_…`). `ORG_ID`, `DOMAIN`,
`STRATEGY` (`dns`, `manual` or empty), timestamps. The verified flag stays in Phase Two. The
verification token is not stored: it is computed (D-38).

**`WOS_PERMISSION`: the permission catalogue.** PK `ID` (`permission_…`). `SLUG`, `NAME`,
`DESCRIPTION`, timestamps. Which role has which permission is on the role, not here.

**`WOS_ORG_ROLE`: organization-specific roles** (NS-07). PK `ID` (`role_…`). `ORG_ID`, `SLUG`,
`NAME`, `DESCRIPTION`, `PERMISSIONS` (JSON list). The role itself is a Phase Two organization role;
this row adds what Phase Two has no place for. A role made in Phase Two gets a row on first sight.

**`WOS_INVITATION`** (NS-09). PK `ID` (`invitation_…`).

| Column | Purpose |
|---|---|
| `EMAIL`, `ORG_ID` | Who is invited, and to which organization (empty: to the application) |
| `STATE` | `pending`, `accepted` or `revoked`. `expired` is derived: pending past `EXPIRES_AT` |
| `TOKEN_HASH`, `TOKEN_ENC` | SHA-256 for lookup; AES-GCM ciphertext for the reads that must show the token |
| `EXPIRES_AT`, `ACCEPTED_AT`, `REVOKED_AT`, `ACCEPTED_USER_ID`, `INVITER_USER_ID` | |
| `ROLE_SLUGS` | JSON list given to the membership on acceptance |
| `P2_INVITATION_ID` | The Phase Two row that mirrors it while pending; emptied on accept, revoke and expiry |
| `MEMBERSHIP_ID` | The ID the pending membership shows and the real one keeps |

**`WOS_EVENT`: the event log** (NS-13). PK `ID` (`event_…`). `EVENT`, `DATA` and `CONTEXT` (JSON),
`ORG_ID` (for the organization filter), `CREATED_AT`. Indexed on (`REALM_ID`, `CREATED_AT`, `ID`),
the order `/events` reads in.

**`WOS_WEBHOOK_ENDPOINT`.** PK `ID` (`we_…`). `URL`, `SECRET_ENC` (the signing secret, encrypted:
it is needed to sign, and WorkOS shows it on reads), `EVENTS` (JSON), `STATUS`.

**`WOS_WEBHOOK_DELIVERY`: the outbox.** One row per event and subscribed endpoint, written with
the event. `STATUS` (`pending`, `delivered`, `failed`, `cancelled`), `ATTEMPTS`, `NEXT_ATTEMPT_AT`,
`LAST_STATUS`, `LAST_ERROR`, `DELIVERED_AT`. The worker locks due rows, so a row is posted by one
node at a time, and the retry schedule survives a restart because it is in the row.

**`WOS_IDEMPOTENCY`** (NS-16). PK `KEY_HASH` (SHA-256 of realm and key). `REQUEST_HASH` (method,
path, body), `STATUS`, `RESPONSE_ENC` (the response, encrypted), `EXPIRES_AT` (24 h).

**`WOS_PORTAL_LINK`** (NS-12). PK `TOKEN_HASH`. `ORG_ID`, `INTENT`, `RETURN_URL`, `SUCCESS_URL`,
`EXPIRES_AT` (5 minutes), `USED_AT`.

**`WOS_SSO_TOKEN`: standalone SSO access tokens.** PK `TOKEN_HASH`. `PROFILE` (the JSON it answers
with), `EXPIRES_AT` (10 minutes).

**Columns added.** `WOS_AUTH_REQUEST.INVITATION_ID` and `.FLOW`, `WOS_AUTH_CODE.FLOW`: an invitation
redeemed by a hosted sign-in, and whether the request and its code belong to AuthKit or to the SSO
API (a code of one is refused by the other). `WOS_ID_MAP` gained the kind `profile` (SSO profile
IDs, by connection and IdP subject).

### 6.3 Secrets

| Value | Stored as |
|---|---|
| Invitation token | SHA-256 and AES-GCM ciphertext (D-39) |
| Webhook signing secret | AES-GCM ciphertext |
| Idempotency key | SHA-256; the stored response is AES-GCM ciphertext |
| Portal-link token, SSO access token | SHA-256 only |

The AES key is derived from the realm's active HS512 secret, and the key ID is stored with each
ciphertext, so a rotated realm key still reads old values while it is passive. A value whose key is
gone reads as absent.

### 6.4 Keeping it in step

- **Purge** (`core/Purge`, at start and hourly, or `POST /admin/realms/{realm}/workos/purge`): single-use rows a
  day past expiry, ended sessions and their refresh tokens after 30 days, idempotency records and SSO
  tokens at expiry, finished deliveries after a week, events after 30 days, and the Phase Two row of
  an expired invitation.
- **Cleanup** (`core/Cleanup`): on user removal, organization removal and realm removal, whatever
  caused them (D-41).
- **Lists** are one bounded query per page (`core/Keyset`), ordered by creation time and an ID.

## 6a. Migration from WorkOS

Seven tables (`jpa-changelog-workos-20261208.xml`), each with `REALM_ID`, removed with the realm
([migrating-from-workos.md](migrating-from-workos.md), `.dev/decisions.md` D-69 onward). Imported
objects keep their WorkOS IDs in the places above (`workos.id`, `workos.org_membership_id`,
`WOS_ORG`, `WOS_ID_MAP`, the invitation and webhook endpoint rows' own IDs); the migration adds no
other place for an ID.

| Table | Key | What it holds |
|---|---|---|
| `WOS_MIGRATION` | `REALM_ID` | The environment's migration: state, the WorkOS key (encrypted; removed at finish), its fingerprint and last four characters, the client ID, settings (JSON), the Events API cursor and start, the job's lease, cutover times |
| `WOS_MIGRATION_STEP` | realm \| step | Each import step: state, cursor, counts |
| `WOS_MIGRATION_ITEM` | realm \| kind \| WorkOS ID | Each imported object's result (ok, note, failed, skipped), its message and a SHA-256 of the source object, so a re-run skips unchanged ones |
| `WOS_MIGRATION_EVENT` | realm \| event ID | Each WorkOS event applied: dedupe and the recent events list; deleted at finish |
| `WOS_MIGRATION_PASSWORD` | realm \| SHA-256 of the email | Hashes for users not imported yet, encrypted; removed when applied, at cancel and at finish |
| `WOS_MIGRATION_CONNECTION` | realm \| connection ID | The SSO tracker: status, current URL, contact, note, sent and verified times; a connection file entry, encrypted, until its connection is imported |
| `WOS_MIGRATION_DIRECTORY` | realm \| directory ID | The directory tracker: the operator's status, contact, note, sent time, and the time of the IdP's first authenticated SCIM request here (verified). Token, sources and mapped counts are read from the directory |
| `WOS_MIGRATION_APP` | ID | Integrations added by hand, and the ticks on every entry's checklist |

Users carry `workos.password_pending` (the time their WorkOS password may still be checked against
WorkOS, D-71) until they sign in through the fallback, TwerkOS sets their password, or the fallback
ends. Organizations carry `workos.it_contacts` and, when WorkOS had one, `workos.stripe_customer_id`.
Migrated identity providers carry `legacyAcsUrl` or `legacyRedirectUri`, `workosExternalKey` and,
until details arrive, `workos.needs_idp_details`.

## 6b. Directory Sync

A directory is its organization's SCIM component; its users are rows of their own, because one user
can be in the directories of several organizations (`jpa-changelog-workos-20261217.xml`), and so are
its groups and their members (`jpa-changelog-workos-20261218.xml`). Rows are removed with their
user, their organization and the realm, and a directory's with the directory (`DELETE
/directories/{id}`, which removes the SCIM component and keeps the organization memberships).

A SCIM create whose address already has a Keycloak user links the new directory user to that user
when the user is a member of the directory's organization or their email is on one of its verified
domains; anyone else is refused. Such a directory never writes the user's profile unless a
directory of the same organization created the user: the membership attribute
`workos.directory_adopted` and the user attribute `workos.directory_org` record which.

| Table | Key | What it holds |
|---|---|---|
| `WOS_DIRECTORY_USER` | `directory_user_…` | A user as one directory provisions it: the SCIM id the IdP holds (`scim_user_…`, unique in the directory), the organization, directory and Keycloak user, the `externalId`, the state (`active` or `inactive`, and internally `deleted` and `removed` for a user the IdP deactivated or deleted), the SCIM user as the IdP last sent it, and the computed custom attributes |
| `WOS_DIRECTORY_GROUP` | `directory_group_…` | A group as one directory provisions it: the SCIM id the IdP holds (`scim_group_…`, unique in the directory), the organization and directory, the `externalId`, the name, the SCIM group as the IdP last sent it (without members), and the role it maps to |
| `WOS_DIRECTORY_GROUP_MEMBER` | group and directory user | A directory user in a directory group |

The directory itself is attributes of the organization's SCIM component and of the records around
it:

| Where | Key | Meaning |
|---|---|---|
| SCIM component | `workos.directory.id`, `.name`, `.type`, `.state`, `.created_at`, `.updated_at` | The WorkOS directory: `directory_…` ID, name, type (`okta scim v2.0`, `azure scim v2.0`, `generic scim v2.0`), state (`unlinked`, `validating`, `linked`) and timestamps. Filled on the first read of a directory made elsewhere (idp-wizard, the orgs API) |
| SCIM component | `workos.directory.external_key` | The segment of the WorkOS SCIM URL (`/scim/v2.0/{external_key}`) |
| SCIM component | `workos.directory.token` (one value per token) | JSON: `directory_token_…` ID, Argon2id hash, last three characters, created time, source (`generated`, `entered`, `workos`). Two at most |
| SCIM component | `workos.directory.last_request_at` | The IdP's last authenticated request, throttled; for a migrated directory, the sign that the IdP now writes here |
| SCIM component | `workos.directory.custom_attributes` | The directory's custom attribute overrides, JSON by name |
| SCIM component | `workos.directory.workos_scim_url` | A migrated directory's SCIM URL on WorkOS, for the token check |
| `WOS_ID_MAP` | kinds `directory`, `directory_key` | The directory ID and the external key to the organization, checked against the component on lookup |
| Phase Two member | `workos.directory_managed=true`, `workos.directory_id` | The membership is the directory's (WorkOS's `directory_managed`) |
| Phase Two member, user | `workos.directory_adopted`, `workos.directory_org` | Whether the directory took an existing user or created it (above) |
| Realm (environment) | `_providerConfig.workos.dsync-inactive-users`, `dsync-custom-attributes` | What a deactivation does (`delete` or `keep`) and the environment's custom attribute mappings |
| `WOS_MIGRATION_DIRECTORY` | realm and directory ID | The migration's directory tracker (§6a) |

## 7. Known gaps

- **No foreign keys.** Unchanged; cleanup now runs on Keycloak's and Phase Two's model events.
- **Events and the outbox share the request's transaction.** A slow webhook receiver cannot hold up
  a write, but the worker posts inside a database transaction; a production version would post
  outside it and record the outcome after.
- **The factor secret** is still stored plain (§5).
