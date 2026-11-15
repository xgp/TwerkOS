# Data model

This document covers what the extension stores, why each table exists, and what it reads from
Keycloak and Phase Two instead of copying it.

Source:
- Entities: `extension/src/main/java/io/phasetwo/twerkos/store/`
- Schema: `extension/src/main/resources/META-INF/workos-changelog.xml`, a Liquibase changelog that
  runs automatically through `WorkOSEntityProvider`.

Related decisions: D-08 (headless sign-in), D-09 (hosted bridge), D-12 (switching into an SSO-only
organization), D-15 (IDs), D-17 (refresh tokens) and D-24 (stale organizations), all in
[DECISIONS.md](DECISIONS.md).

## 1. The dividing line

The rule was to copy nothing that Keycloak or Phase Two already owns. The extension stores only
what WorkOS's contract needs and Keycloak has no place for.

| Read live from Keycloak / Phase Two (never copied) | Stored by the extension (`WOS_*` tables) |
|---|---|
| Users, email, email-verified flag, passwords | WorkOS sessions, each with its organization |
| Organizations, domains, `workos.require_sso` | Refresh tokens: rotation and replay grace |
| Memberships and the `admin`/`member` organization roles | Hosted bridge state; WorkOS authorization codes |
| Identity providers (connections) and the IdP→org link | Headless pending steps |
| OTP credentials (once a factor is verified) | One-time codes, password resets |
| Keycloak user sessions (browser SSO) | Factor and challenge objects; API keys; public IDs |
| Realm signing keys (used to sign WorkOS tokens) | |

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
- The link points at the *application's* reset page (realm attribute `workos.password_reset_url`),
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
- Keys are created through the extension's admin endpoint (`POST /realms/{realm}/workos/admin/api_keys`),
  which requires a master-realm admin token. Only the hash is stored.

### `WOS_ID_MAP`: public IDs that have nowhere else to live

Keys and indexes: PK `PUBLIC_ID`.

| Column | Purpose |
|---|---|
| `KIND` | `connection` or `membership` |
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

## 6. Known gaps (PoC)

- **No purge job.** Expired and used rows stay in the tables. Correctness does not depend on
  deleting them, because every read checks expiry and use. A scheduled purge by `EXPIRES_AT` and
  `USED_AT` is needed before real use.
- **Lists are paginated in memory** (`api/Pagination`). This is fine for the hand-configured data
  here, but not for large directories.
- **No foreign keys and no cascade on user deletion.** When a user is removed in Keycloak, the
  `WOS_*` rows that point at them are orphaned. Reads treat them as gone, but they are not cleaned
  up. A Keycloak event listener that deletes them is the fix.
- **Membership status** is "present" or "absent", because Phase Two memberships have no status.
  WorkOS's `inactive` and `pending` are not modelled.
