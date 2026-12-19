# Progress

**State (26 November 2026).** Two scopes are recorded here:

1. **The proof of concept** (AuthKit sign-in): checkpoints 1–4, all met. This first half.
2. **The next scope** (management writes, roles, invitations, membership status, Admin Portal,
   events and webhooks, Tier 1 extras, SDK matrix): all six milestones recorded, all criteria met
   except a real Apple sign-in. [Second half](#next-scope).

The only open item is in `needs-owner.md` §8 (Apple). Last full runs: 127 passed, 0 failed, 2
skipped on each Node SDK set, and 6 passed on the Python SDK
([RESULTS.md](../conformance/evidence/RESULTS.md)).

The extension was then brought into line with the Phase Two extension standards (D-52 to D-55); the
runs above were repeated afterwards with the same totals. The extension's own tests (`mvn verify
-Pcypress-tests,integration-tests`: 29, including PostgreSQL, MySQL and MariaDB) pass.

## Proof of concept

Okta, Entra, Google and real WorkOS captures were completed with the owner on 2026-11-15, and the
owner kept the 30 s refresh replay window (D-27).

"Met" means a recorded run against the unchanged SDK packages with issuer validation on. These
criteria were first met on `@workos-inc/authkit-nextjs` 4.6.3 and `@workos-inc/node` 12.3.0, and
they are rerun on both SDK sets after every change (12.3.0 as the regression pin, 12.4.0 as the
latest). Evidence paths are under `conformance/evidence/twerkos/`; the last runs' table is
`conformance/evidence/RESULTS.md`.

| Checkpoint | State |
|---|---|
| Step 0 ground truth | Done with the owner's test key. Authenticated captures cover sign-in, step-ups, refresh and the replay window, Magic Auth, TOTP and `sso_required`. Six differences were fixed (D-26, D-27). Four are kept as stated limits, among them the shorter refresh replay window, which the owner kept |
| 1 Routing | Done. Pre-matching filter works once it stops touching the database (D-04); reverse-proxy fallback not needed |
| 2 Hosted spine | Done |
| 3 Headless core | Done |
| 4 Providers and remaining headless | Done for generic SAML, generic OIDC, Okta, Entra and Google |

## Criteria

### Option 1 (hosted) — `hosted/`

| # | Criterion | Status | Evidence |
|---|---|---|---|
| 1 | Example app differs from upstream only in environment values | **Met, with one caveat**: upstream pins authkit-nextjs 2.12.0, so the SDK pins were also changed (D-10). No source changes | `hosted/C1.json` |
| 2 | No request to a WorkOS host during J1–J5 | Met (browser requests and every TCP connection of the app server) | `hosted/C2-C3-C4-J1.json` |
| 3 | Cookie set, protected page shows email | Met | same |
| 4 | Token verifies; `iss` = `WORKOS_ISSUER`; `sid`, `auth_time`, `org_id`, `role`, `permissions` | Met | same |
| 5 | Two simultaneous refreshes return the same new token | Met | `hosted/C5.json` |
| 6 | Replay at 5 s → same successor; at 40 s after successor use → 400 `invalid_grant`; app signs out | Met as written. Real WorkOS was observed to be more lenient: same successor still at 300 s. The owner kept 30 s (D-27) | `hosted/C6.json` |
| 7 | Switch: `org_id`/`role` follow target; other browser keeps its own after refresh | Met (switch harness, D-10) | `hosted/C7-J3.json` |
| 8 | After sign-out, sign-in prompts for credentials | Met | `hosted/C8.json` |
| 9 | After revocation, signed out within one access-token lifetime | Met (60 s token in env-a) | `hosted/C9.json` |

| Negative case | Status | Evidence |
|---|---|---|
| Wrong `code_verifier` | Met: `invalid_grant`; contract: the code stays unspent | `hosted/NC1-NC2.json` |
| Code replayed | Met | same |
| Unregistered `redirect_uri` | Met: 400, no redirect | `hosted/NC3.json` |
| `state` altered | Met: SDK rejects, no session | `hosted/NC4.json` |
| Key of one environment with client of another | Met | `environments/N-E-cross-key.json` |
| Switch to non-member org | Met: `organization_membership_not_found`, not rotated | `hosted/NC6.json` |
| Token with another key or issuer | Met: app discards the session | `hosted/NC7.json` |
| Switch into SSO-only org from password session | Met: browser sent to the IdP, no token for that org first (D-12) | `hosted/NC8.json` |
| `return_to` unregistered | Met: 400, no redirect | `hosted/NC9.json` |

### Headless (H) — `headless/`

| # | Status | Notes |
|---|---|---|
| H1 password, one org; refresh, switch, sign-out | Met | |
| H2 wrong password | Met | |
| H3 email verification | Met (code also read from Mailpit) | |
| H4 TOTP sign-in | Met | |
| H5 enrolment (`multiFactorAuth.createUserAuthFactor` in node 12.3.0; `enrollAuthFactor` does not exist there) | Met | criterion wording corrected |
| H6 organization selection | Met | |
| H7 Magic Auth, sign-up, latest code only | Met | |
| H8 password reset ends sessions, verifies email | Met | |
| H9 createUser, strength error format, duplicate | Met, against WorkOS's status codes and error codes (D-26) | strength rules are Keycloak's |
| H10 `sso_required` | Met: 400 and body as captured from real WorkOS (D-27) | |
| H11 pending token per step | Met | |

All 11 headless negative cases: met (`headless/N-H-*.json`), plus one added case found in review:
a member removed from the session's organization loses it (D-24).

### Providers (P) — `providers/`

| # | Status | Notes |
|---|---|---|
| P1 `connection_id` / `organization_id` routing | Met for generic OIDC, generic SAML, Okta and Entra. The Okta and Entra runs were signed in by the owner in their own Chrome (`enterprise-owner-browser.mjs`) | `providers/P1.json`, `providers/P1-P3-Okta.json`, `providers/P1-P3-Entra.json` |
| P2 Google | Met. Routing (env-a placeholder), plus a real Google sign-in by the owner on env-c: method `GoogleOAuth`, verified email, valid token | `providers/P2.json`, `providers/P2-Google-signin.json` |
| P3 first enterprise sign-in → verified member, method SSO | Met for OIDC, SAML, Okta and Entra | `providers/P3-*.json`, `providers/P1-P3-*.json` |
| P6 (added) a second user signing in through a connection in a still-signed-in browser replaces the first | Met. Found during the Okta run; fixed (D-25) | `providers/P6-second-user-same-browser.json` |
| P4 domain routing from the hosted page | Met | `providers/P4.json` |
| P5 `listConnections` | Met | `providers/P5.json` |
| Negatives: outside domain, existing unverified account, cross-env connection, tampered SAML/OIDC | Met | `providers/N-P-*.json` |

### Environments (E) — `environments/`

| # | Status |
|---|---|
| E1 own host, key, client, signing key, issuer | Met |
| E2 same email = two users; lists never cross | Met |
| E3 app rejects the other environment's token | Met |
| Negatives: cross key/client, cross tokens/codes/pending, cross-host client → not found | Met |
| TLS at Keycloak with per-environment hosts | **Stated requirement**: 421 on cross-host connection reuse; TLS must end at a proxy or use one certificate per host (D-20, `.dev/captures/xp04-tls-direct.txt`) |

### Custom UI (CU): `custom-ui/`

The WorkOS custom-UI example (`workos/workos-custom-ui-authkit-example`), with source unchanged and
only its SDK pin moved to 12.3.0, against env-d (D-28).

| # | Status |
|---|---|
| CU1 email-first SSO detection (`listConnections({ domain })`) | Met, after a fix: the `domain` filter was missing |
| CU2 password, one organization; session role and permissions | Met |
| CU3 organization picker; SSO-only organization refused | Met |
| CU4 Magic Auth | Met |
| CU5 enterprise SSO from email detection, OIDC and SAML | Met |
| CU6 Google route | Met (reaches accounts.google.com) |
| CU7 organization switch through the sealed session | Met |
| CU8 transparent refresh of an expired token | Met |
| CU9 sign-out through the logout URL | Met |
| CU10 sign-in endpoint (`provider=authkit`) | Met |
| CU11 no request to WorkOS | Met |

Not covered: dashboard-initiated impersonation (needs the WorkOS dashboard).

### Rule 4 (unsupported operations)

Met: unsupported operations answer 501 `unsupported_operation` through the SDK (`environments/R4-unsupported.json`).
Since the next scope the check uses operations that remain out of scope (Directory Sync, Audit Logs,
Widgets, FGA, other portal intents); it used to include writes, which are now supported (D-48).

## Emulator comparison

The target-agnostic headless suite also runs against `@workos/emulate` 0.20.0 (`bin/poc emulator`).
Differences, all on the emulator's side by its own documentation or by the real captures:
- it does not verify TOTP codes against the secret (enrolment and TOTP checks fail there);
- it accepts the password grant without a client secret, where real WorkOS answers 400 `invalid_client` (captured);
- it omits `permissions` when a role has none;
- after a user leaves the session's organization, a refresh naming no organization still returns the old `org_id` there; this stack drops it (D-24).

Since Directory Sync P4.5, `bin/poc emulator` also runs `directory-sync`, seeding the emulator with
the suite's data (it has no SCIM endpoint): 1 passed, 5 failed, 1 skipped. Each failure is the
emulator differing from WorkOS's captures, where TwerkOS follows WorkOS (D-103): relative cursors
where WorkOS's are absolute; no `/directories/{id}/users|groups` routes; directory users without
`name`, `job_title`, `emails` and `roles`, in another key order, with `groups` on every route and in
`dsync.user.created`.

## Other checks

- Unit tests for the pure helpers (`mvn test` in `extension/`): see the end of this document.
- XP-04 routing experiment: `stack/scripts/xp04-routing.sh`; TLS-at-Keycloak experiment: `stack/scripts/xp04-tls-direct.sh` → `.dev/captures/xp04-tls-direct.txt`.

---

# Next scope

Scope and decisions: [next-scope-decisions.md](next-scope-decisions.md). Criteria:
[next-scope-criteria.md](next-scope-criteria.md). What was decided on the way: D-29 to D-50 in
[decisions.md](decisions.md).

"Met" means a recorded run through the unchanged SDK packages. Evidence paths are under
`conformance/evidence/twerkos/` (regression pins, `@workos-inc/node` 12.3.0); the same suites run on
the latest set (`twerkos-latest/`, 12.4.0) and their table is in
[RESULTS.md](../conformance/evidence/RESULTS.md).

| Milestone | State |
|---|---|
| Ground truth | Done. Every new operation captured from the Demo environment, including real webhook deliveries. Five decisions were overruled or qualified by what was captured (criteria document, top) |
| 1 Groundwork | Done |
| 2 Tier 1 writes and the roles model | Done |
| 3 Invitations, membership status, Admin Portal | Done |
| 4 Events and webhooks | Done |
| 5 Tier 1 extras and social providers | Done except a real Apple sign-in, which waits on the owner (`needs-owner.md` §8) |
| 6 SDK matrix | Done: latest Node set, Python, and the regression pins |

## Criteria

### Groundwork (G) — `groundwork/`

| # | Status | Evidence |
|---|---|---|
| G1 database paging, one bounded query per page | Met for organizations, users, memberships, invitations (250 / 120 / 120 / 30 rows, both orders), sessions, permissions, events and webhook endpoints. Connections and factors page in memory (D-32): **criterion corrected** | `groundwork/G1.json` (with the SQL Postgres ran) |
| G2 cursor semantics as captured | Met | `groundwork/G2-G3.json`; unit test `KeysetTest` |
| G3 `limit` and `order` validation | Met | same |
| G4 stable while rows are added and removed | Met | `groundwork/G4.json` |
| G5 purge job | Met | `groundwork/G5.json` |
| G6 user deleted in the admin console | Met | `groundwork/G6-G7.json` |
| G7 listener enabled, survives a restart | Met | `groundwork/G6-G7.json`, `events/E6.json` |
| G8 `Idempotency-Key` | Met | `groundwork/G8.json` |
| G9 captures exist, clean | Met | `groundwork/G9.json` |
| G-N1 key unknown in another environment; G-N2 different body is a new request; G-N3 nothing stored for sign-in; G-N4 foreign cursor | Met | `groundwork/G8.json`, `groundwork/G-N4.json` |

### Management writes (W) — `management/`

| # | Status | Evidence |
|---|---|---|
| W1–W4 organizations: create, read, update, delete, list by domain | Met | `W1.json` … `W4.json` |
| W-N1–N7 | Met | `W-N-organizations.json` |
| W5–W6 domains: create, get, verify, delete | Met | `W5-W6.json` |
| W7 DNS verification, routing follows | Met (a test resolver answers the TXT query) | `W7.json` |
| W8 NS-14 uniqueness; the setting for WorkOS's behaviour | Met | `W8.json` |
| W9 out-of-band conflict logged, routes to neither | Met | `W9.json` |
| W-N8–N11 | Met | `W-N-domains.json` |
| W10–W13 users: update, email change, by external ID, delete | Met | `W10-W12.json`, `W11.json`, `W13.json` |
| W-N12–N16 | Met | `W-N-users.json` |
| W14–W16 memberships: create, existing and inactive, update, delete | Met | `W14-W15.json`, `W16.json` |
| W17 `deleteConnection` | Met | `W17.json` |
| W-N17–N22 | Met | `W-N-memberships.json`, `W17.json` |

### Roles and permissions (R) — `roles/`

| # | Status | Evidence |
|---|---|---|
| R1 environment role = marked realm role, mirrored everywhere | Met | `R1.json` |
| R2 environment role operations | Met | `R2.json` |
| R3 permissions | Met | `R3.json` |
| R4 organization roles, legacy route | Met | `R4.json` |
| R5 several roles; R6 changes show on refresh | Met | `R5-R6.json` |
| R7 default role | Met | `R7.json` |
| R-N1–N6, N8, N9 | Met | `R-N.json` |
| R-N7 several roles disabled | Met | `R-N7.json` |

### Invitations (I), status (S) — `invitations/`; Admin Portal (P) — `portal/`

| # | Status | Evidence |
|---|---|---|
| I1 send; I9 token storage | Met | `I1-I9.json` |
| I2 read, list, resend | Met | `I2.json` |
| I3 revoke; I4 accept | Met | `I3-I4.json` |
| I5 headless acceptance (password, Magic Auth) | Met | `I5.json` |
| I6 hosted acceptance: existing user by authorize URL; new person from the emailed link through sign-up | Met | `I6.json` |
| I7 expiry | Met | `I7.json` |
| I8 NS-10 adoption and settlement | Met. Settlement follows Phase Two's request by a fraction of a second (D-39) | `I8.json` |
| I-N1–N9 | Met | `I-N.json` |
| S1–S4 deactivate, reactivate | Met | `S1-S4.json` |
| S5 pending | Met for existing users, as NS-11 decided. Real WorkOS also has pending memberships for addresses with no account (D-31) | `S5.json` |
| S-N1–N4 | Met | `S-N.json` |
| P1 `sso` link into the idp-wizard; P3 token hashed, short Phase Two token | Met | `portal/P1-P3.json` |
| P2 `domain_verification` link into the admin portal's domains area | Met | `portal/P2.json` |
| P-N1–N5 | Met | `portal/P-N.json` |

### Events and webhooks (E) — `events/`

| # | Status | Evidence |
|---|---|---|
| E1 one event per write, data keys per the event schemas | Met. Data keys compared with each event's schema in `@workos/openapi-spec` 0.164.0, for all 27 types the test produces | `E1.json` |
| E2 `listEvents` | Met | `E2.json` |
| E3 out-of-band changes through the listener | Met for what Phase Two reports (leaks: supported-operations.md) | `E3.json` |
| E4 webhook endpoints | Met | `E4.json` |
| E5 delivery verified by `webhooks.constructEvent`; E7 disabled and unsubscribed | Met | `E5-E7.json` |
| E6 retry with back-off; pending across a restart | Met | `E6.json` |
| E-N1–N6 | Met | `E-N.json`, `E4.json`, `E5-E7.json` |

### Tier 1 extras (X) — `extras/`

| # | Status | Evidence |
|---|---|---|
| X1 standalone SSO API | Met (OIDC and SAML connections, by connection and by organization) | `X1.json` |
| X2 passkey sign-in, `Passkey` | Met (Chrome virtual authenticator, env-c) | `X2.json` |
| X3 hosted emailed code, `MagicAuth` | Met | `X3.json` |
| X4 Microsoft, GitHub, Apple | Microsoft and GitHub: met, routing and a real sign-in by the owner (`MicrosoftOAuth`, `GitHubOAuth`). Apple: routing met; **real sign-in not attempted**, it needs a public HTTPS host (`needs-owner.md` §8) | `X4.json`, `X4-routing.json`, `X4-Microsoft-signin.json`, `X4-GitHub-signin.json` |
| X-N1–N5 | Met | `X-N.json`, `X4.json` |

### SDK matrix (K)

| # | Status | Evidence |
|---|---|---|
| K1 every suite on the latest set (`@workos-inc/node` 12.4.0, `authkit-nextjs` 4.6.3) | Met: 127 passed, 0 failed, 2 skipped (the Okta and Entra sign-ins that need the owner) | `twerkos-latest/`, `twerkos-latest/matrix/K1.json` |
| K2 every suite, old and new, on the regression pins (12.3.0, 4.6.3) | Met: 127 passed, 0 failed, 2 skipped (the same two) | `twerkos/`, `twerkos/matrix/K2.json` |
| K3 Python `workos` 10.9.0 | Met: sign-in, writes, roles, invitations, events, webhook verification, portal link, 501s | `python/` |

## Corrections to criteria

Recorded in [next-scope-criteria.md](next-scope-criteria.md) §9.

## Other checks

- Unit tests (`mvn test` in `extension/`): `IdsTest`, `KeysetTest`, `JsonTest`; 9 passed.
- Found and fixed by the full runs: a race on the first concurrent organization creates in a new
  environment, and timestamps on an exact second written without milliseconds (D-51).
- The proof of concept's criteria above still pass on the regression pins after every change of this
  scope; the one test that changed is rule 4's (D-48).

# Migration

The WorkOS-to-TwerkOS migration ([migration-implementation-plan.md](migration-implementation-plan.md)),
built on branch `migration` from 6 December 2026. Decisions D-69 onward.

## Phase 0: ground truth

| # | Check | Answer | How | Changes |
|---|---|---|---|---|
| 0.1 | keycloak-bcrypt verifies `$2b$10$` on KC 26.8.2 with the realm on the default algorithm, and rehashes | **Yes**, observed. Rehashed to argon2 after the sign-in commits; wrong passwords refused before and after | `migration/BcryptImportTest` | D-69 |
| 0.2 | Passwords over 72 bytes; does `maxLength(72)` run at sign-in? | **No policy at sign-in** (nor on the rehash); bcrypt reads 72 bytes. WorkOS refuses passwords over 72 characters, so its hashes never come from longer ones | same, and live `long-passwords.json` | D-69 |
| 0.3 | `isValid` offers a password to every `password` validator when the built-in fails | **Yes**, from source: `UserCredentialManager.isValid` runs every `CredentialInputValidator` provider factory and removes an input as soon as one accepts it; the order between providers is not defined | KC 26.8.2 source | P4 keeps the credential-provider design |
| 0.4 | A SAML provider subclass accepts a legacy `Destination` | **Yes, but not by a validator subclass**: `DestinationValidator`'s constructor is private. The endpoint's `PostBinding.handleSamlResponse` is overridden instead | source; P5 tests confirm | D-72 |
| 0.5 | Internal forward keeps the POST body and URL | **Not needed**: the legacy route calls `IdentityBrokerService.getEndpoint(alias).postBinding(...)` directly, so the request URL is the legacy one | source; P5 tests confirm | D-72 |
| 0.6 | The emulator serves WorkOS pagination and the Events API faithfully | **Yes for the rehearsal**, with eight listed differences | the three live probes rerun against the emulator | D-73 |
| 0.7 | The OpenAPI spec lists every field the importer reads | **Mostly.** IT contacts: yes. Connection `saml_options`: **no**, the connection object has no IdP configuration (connection file needed, as planned). Organization roles are under `/authorization/organizations/{id}/roles`. Memberships need an organization or user filter | `@workos/openapi-spec` 0.164.0, then live | D-70 |

Observed live (development environment, `captures/migration/`): list order, cursors and the 100
limit; membership filters and default statuses; roles not paginated; webhook secrets readable;
invitations creating users; certificate endpoints gated by WorkOS support; IT contacts; error
envelopes; rate-limit headers; the Events API's parameters, ordering, cursor and asynchronous event
creation; the password grant's answers for wrong password, unverified email, several organizations,
an enrolled factor and no password. **Still assumed:** a 429 and its `Retry-After`; `mfa_challenge`
and `mfa_enrollment` (MFA off in that environment); `sso_required` ordering (not counted, D-71).

Also fixed on the way: the host map reloaded before the binding committed (D-74).

## Phases 1 to 8

| Phase | State | Tests (container unless noted) | Decisions |
|---|---|---|---|
| 1 Foundations | **Done.** keycloak-bcrypt in the image (attestation checked in the Docker build) and in the tests; `sk_live_` import (`ApiKeys.importKey`, operator `POST api-keys` with `value`); hostname aliases and the issuer host (`core/Hostnames`, `PUT hostnames`, unique across environments, reload after commit); legacy issuer mode (`issuer-mode`); event suppression in `Events.emit` | `FoundationsTest` (5): imported live key authenticates, malformed refused, another environment cannot import or use it, the template path still refuses `sk_live_`; aliases answer, cannot be claimed twice or bound as a primary hostname; tokens carry the issuer host whichever host served; legacy issuer in tokens and discovery | D-74 |
| 2 Source and bulk import | **Done.** `WorkOSClient` (GET only, 429/5xx with `Retry-After`, 10 s, per-environment rate), source with fingerprint guard, password CSV and connection file uploads, the importer (10 steps, cursors, source hashes, one transaction per object) | `ImportTest` (4): a full import keeps every ID (organizations with domain IDs and states, users, memberships with roles and status, pending membership via its invitation, roles and permissions, org roles, invitations, webhook endpoint with its secret, disabled), emits no events; a re-run skips all; a conflict fails and overwrites nothing; a wrong key is refused, a different source needs confirming, the key is never returned; a failed page resumes from the saved cursor (pages 1 and 2 read once) with two 429s honoured. Roles are not paginated on WorkOS (D-70), so "roles paginate past 100" does not apply | D-70, D-76 |
| 3 Live sync | **Done.** Events API polling, dedupe, the overlapping rescan, failure hold and skip, lag | `SyncTest` (2): a change made during the import arrives afterwards; user change, membership add, organization delete, user add and delete arrive; an event delivered twice is applied once; a failing event holds the cursor, later events apply, five attempts fail the migration, skip resumes. "Restarted mid-batch" is covered by design (each event commits with its row and the cursor), not by a test | D-70 |
| 4 Password fallback | **Done** (`auth/LegacyPasswordCredentialProvider`) | `FallbackTest` (1): the imported bcrypt hash signs in without asking WorkOS; no hash: WorkOS checked once (`mfa_challenge` counts), then local; wrong password refused; a password changed on WorkOS after the export works; after the fallback's end the WorkOS password does not | D-71, D-77 |
| 5 Legacy SSO URLs and SP keys | **Done.** `workos-saml`/`workos-oidc`, `/sso/saml/acs|metadata/{key}`, `/sso/oidc/callback/{key}`, SP encryption keys as passive keys; an imported SP signing key signs AuthnRequests and logout requests and is the certificate in SP metadata (7 December); requests name the WorkOS URL only when this environment serves its host, otherwise the new URL on the SSO host (7 December) | `SamlLegacyAcsTest` (3): legacy destination accepted, unrelated destination refused, forged signature refused, the broker URL still accepted, unknown key 404, metadata names the legacy URL, the encryption key is a passive realm key; the AuthnRequest's signature verifies with the imported certificate and not the environment's, metadata publishes only the imported one; an ACS URL on WorkOS's host is replaced by the new URL in the AuthnRequest and metadata, and a response addressed to the new URL is accepted. Full SSO sign-ins (SAML and OIDC): rehearsal step 4. Encrypted-assertion decryption with the imported key and signed logout requests: not tested | D-72, D-75, D-78, D-79, D-80 |
| 6 SSO tracker and applications | **Done** | `TrackerCutoverTest`: statuses (not started, no change, blocked), the message (new URL, SP entity ID, IdP notes, no secrets), send to the IT contact after commit (SMTP stub), status changes; applications checklist (key imported, redirect URIs), a Connect app blocks | |
| 7 Admin UI | **Done.** Migration section (Status, WorkOS source, Data sync, Applications, SSO connections, Directories, Cutover), nav entry for O-7's permission with a state badge, routes in `dashboard.yaml` | `DashboardContractTest` (unit); `migration.test.ts` (vitest); `e2e/migration.spec.ts` (Playwright, rehearsal step 2) | |
| 8 Cutover | **Done** | `TrackerCutoverTest`: blockers prevent start; start enables webhook endpoints and sets the times; the sync runs during the tail and stops after it; finish waits for the tail, removes the key and staged secrets | |
| Operator API (§8) | **Done**: the same class mounted at `/admin/realms/{realm}/workos/migration` | used by every container test | D-76 |

Full suite (`mvn test`, 145 tests, with the database matrix): all pass after `TrackerCutoverTest` was updated for the SSO URL's port; no existing test changed. On 7 December the migration tests (now 25 with `SamlLegacyAcsTest`'s two new ones) pass; `TrackerCutoverTest` once timed out waiting 30 s for cutover readiness in a long run and passed on both reruns. Explained on 17 December (D-85): the migration timer's update of the row put back the settings it had read before the cutover request committed; the row is now updated column by column.

Also: `MigrationUnitTest` (7: hash formats, bcrypt cost, argon2id and PBKDF2 PHC decoding, the
connection file's validation, CSV parsing, external keys); the database matrix runs a migration on
PostgreSQL, MySQL and MariaDB (`AbstractDbCompatibilityTest.migrationTablesWork`, all three pass).

## Rehearsal (§10)

Run with `stack/scripts/migration-rehearsal/rehearse.sh` against the development stack (started with
`TWERKOS_MIGRATION_BASE_URL=http://host.docker.internal:4100`) and the WorkOS emulator 0.20.0, from a
freshly seeded emulator: **35 passed, 0 failed** (7 December 2026,
`captures/migration/rehearsal-result.json`; the first run, 6 December, had 29 checks and no OIDC
sign-in).

| Step | Result |
|---|---|
| 1 Seed the emulator: 3 organizations with domains and roles, 50 users (45 with passwords, one with TOTP, two in two organizations), memberships active, inactive and pending, 2 pending invitations, a SAML and an OIDC connection, a webhook endpoint | Passed |
| 2 In the admin UI (`e2e/migration.spec.ts`): connect the source, upload the CSV (40 hashes) and the connection file, run the import | Passed: all steps done, 0 failed objects (51 users: the 50 and the user WorkOS makes for an invitation to a new address) |
| 3 While syncing: change a user, add a membership, delete an organization on the emulator | Passed: each arrived in 2 to 8 s |
| 4 Sign in: a user with an imported bcrypt hash; a user without one (fallback), then locally; the TOTP user (WorkOS answers `mfa_challenge`); a wrong password refused; a SAML user and an OIDC user through their migrated SSO URLs | Passed. SAML: the ACS URL is on the SSO host alias (`sso-m.localhost`, a domain that moves with DNS), the IdP (realm `corp`) registers only that URL, accepted the AuthnRequest naming it and posted there. OIDC: the redirect URI is on WorkOS's host; the IdP has it and the new URL on the SSO host (the IdP admin's addition); the authorization request named the new URL, the browser never went to WorkOS's. Both profiles from `/sso/token` carry the WorkOS `conn_` ID, and the tracker marked both connections verified |
| 5 The unchanged Node SDK 12.3.0 with the WorkOS key, client ID and stored IDs | Passed (the rehearsal's own SDK calls). Then the conformance suites against env-m (below) |
| 6 Cutover with a 2-minute tail, finish | Passed: checklist clear, webhook endpoint enabled with its WorkOS secret, finish after the tail, the stored key gone, the original key still accepted |

The stack's corporate IdP publishes only its browser host in discovery, which the Keycloak container
cannot reach; the rehearsal points the imported OIDC provider's token, userinfo and JWKS URLs at the
internal host, as `bin/poc setup` does for `globex-oidc`. A stack artifact: a real IdP's URLs are
reachable from both sides.

### Conformance suites against the migrated environment

After the rehearsal, `run.mjs conformance-ready` gives env-m the stack-local settings env-a has (SMTP
to Mailpit, password policy, brute force, http webhook receivers, the test DNS resolver, the suite's
redirect URIs on the migrated application). Then `TWERKOS_ENVS=env-a=env-m` runs the suites' env-a
against env-m with the WorkOS key and client ID (`conformance/lib/env.mjs`). The suites' Keycloak
calls that named the realms `env-a`/`env-b`, their hosts and client IDs now read them from the same
environment entry (no assertion changed; the unmapped run is unchanged). **83 of 90 pass**
(`captures/migration/conformance-env-m.json`): roles, management, events, matrix and portal in full.
The 7 others need what `bin/poc setup` seeds in env-a and the WorkOS source does not have (the user
solo, the Globex and Initech connections, the SSO-required organization: E1, N-E, X1, X-N, H10), an
example app bound to env-m (I6), or are correct for a migrated environment (G5: the purge keeps events
with a pending delivery, and the imported webhook endpoint's receiver does not exist). Not run:
hosted, providers, custom-ui and enterprise-idps, which drive the example apps bound to env-a..env-d
or the owner's IdPs.

**Not exercised:** encrypted-assertion decryption with an imported key; signed logout requests; a
429 from live WorkOS.

# Directory Sync

WorkOS Directory Sync (SCIM) on keycloak-orgs and keycloak-scim-server
([directory-sync-plan.md](directory-sync-plan.md)), built on branch `directory-sync` from 17 December
2026 by the implementing loop ([directory-sync-tasks.md](directory-sync-tasks.md)). Decisions D-81
onward. Phase 0 (ground truth) is recorded in the plan's §11.

## Phase 1: foundations

| Task | Built | Tests (container) | Decisions |
|---|---|---|---|
| P1.1 | keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2 in `pom.xml`, `deps[]` and both Dockerfiles (pinned base, the two jars swapped in by SHA-256, the old ones emptied); `getDeps()` makes resolved jars readable; the `// keycloak-orgs 0.211:` sites re-read | the full suite on the bump alone: 147/0. `bin/poc up` served the new jars and started without errors | D-81 |
| P1.2 | `Environment.ensureScim`: `_providerConfig.orgs.config.scimEnabled` and the realm role `scim-managed`, on bind and in the start-up back-fill | `ScimRealmSetupTest` (3): a plain realm untouched, a new environment, a back-filled one (by re-binding) | D-82 |
| P1.3 | `scim/`: `TwerkOSScimServerProviderFactory` (id `twerkos`, order 200), a provider and server that hand every call to Phase Two's; the SPI option in `docker/keycloak.conf` and the stack | `ScimProviderOrderTest` (3): chosen by order alone; chosen by the option on a second server, which loads only the named factory; SCIM answers as Phase Two's | D-83 |
| P1.4 | WorkOS's SCIM URL `/scim/v2.0/{segment}/…` on an environment hostname, served under `/workos` by `WorkOSRoot#scim` and `scim/WorkOSScimResource` (a direct rewrite to Phase Two's path answers 500 in RESTEasy Reactive); locations on the URL the request came in on; the `external_key` lookup in place for P2.2 | `ScimRoutingTest` (3): create, read, filter, PATCH, a group and delete through WorkOS's URL and Phase Two's; 404 for an unknown segment, another environment's organization, the wrong host, `v2`, `Bulk` and dot segments; 401 for a wrong token | D-84 |

Gate (P1.5): the full extension suite (`mvn install`): **156 passed, 0 failed**, on the third run.
The first two failed in `TrackerCutoverTest` alone, the migration's old intermittent failure: a
lost update of the migration row by its timer, fixed by D-85. The test's wait now reports the
cutover view when it times out, and no assertion changed.

**Not yet verified on the stack.** P1.3's SPI option and P1.4's routing have run only in the
container tests. The stack is still running a server started before P1.3. Restarting it (`bin/poc
up`) needed approval this run did not have. The next restart should show `Organization SCIM server
provider: twerkos` in the log, and a create and delete through `https://env-a.localhost:8443/scim/v2.0/{orgId}/Users`.

**Left for later phases:** the `external_key` segment is untested until P2.2 writes the rows. An
unknown segment answers Keycloak's plain 404, not a SCIM error body (P2.5 or P6).

## Phase 2: directories and users

| Task | Built | Tests (container unless marked) | Decisions |
|---|---|---|---|
| P2.1 | `WOS_DIRECTORY_USER` and `jpa-changelog-workos-20261217.xml`, listed in `WorkOSEntityProvider`; rows removed with their realm, organization and user | `DirectoryCleanupTest` (3); the database matrix (Postgres, MySQL, MariaDB) 6/0 | D-86 |
| P2.2 | `core/Directories`: the `workos.directory.*` keys on the SCIM component, filled after the first authenticated request (id, `external_key`, name, type with the Okta `User-Agent` rule, state, times); `WOS_ID_MAP` kinds `directory` and `directory_key`; `unlinked` → `validating` → `linked`; `POST`/`GET /dashboard/organizations/{id}/directory`, `GET /dashboard/directories/{id}`; 401 instead of Phase Two's 500 before the first token | `DirectoriesTest` (5), `DirectoriesUnitTest` (5, unit), `DashboardDirectoriesTest` (3), `DashboardContractTest`, `SupportViewerWritesTest` | D-87, D-88 |
| P2.3 | Directory tokens: WorkOS's `se_` format and 3-character suffix, Phase Two's Argon2id encoder, at most two, revoke; checked in `verifyPermissions` before Phase Two's credential; dashboard token routes | `DirectoryTokensTest` (2), `ScimAuthTest` (4: wrong, revoked, disabled, other environment and organization) | D-89 |
| P2.4 | `scim/ScimPatch`: RFC 7644 PATCH on the IdP's `RAW`, with Okta's and Entra ID's formats (case-insensitive `op`, pathless values, `"True"`/`"False"`, URN paths, value filters) | `ScimPatchTest` (12, unit) on the captured requests | D-90 |
| P2.5 | `scim/ScimIds`: `scim_user_…`/`directory_user_…` minted and translated both ways; `meta` and `Location` rebuilt | `ScimIdsTest` (4): no SCIM response carries a Keycloak ID | D-91 |
| P2.6 | Directory user fields from `RAW` in WorkOS's order: email, names, `idp_id`, `custom_attributes` through environment and per-directory mappings, deprecated fields empty | `DirectoryUserFieldsTest` (9) against WorkOS's captured answers | D-92 |
| P2.7 | `scim/ScimUsers`: `RAW` on create, PUT and PATCH; the PATCH split (Metatavu sees only what it stores, never `active`); `externalId eq` from `IDP_ID`; the azure GUID rule; D-3 on `active:false` and `DELETE` (row deleted or `inactive`, membership deactivated, the organization's sessions revoked); a new `directory_user_…` id after a delete | `ScimProvisioningTest` (4) replaying Okta's and Entra ID's captured requests; a live probe against WorkOS (`probe-dsync-lifecycle.mjs`) | D-93, D-94 |
| P2.8 | Directory-managed memberships (`workos.directory_managed`, `workos.directory_id`), 422 `organization_membership_directory_managed` on delete; SCIM membership events from `ScimUsers`, not the listener | `DirectoryMembershipsTest` (2) | D-95 |
| P2.9 | `core/Dsync`: `dsync.activated`, `dsync.user.created/updated/deleted` (one per write, by what the API shows, with `previous_attributes`), `dsync.token.*` (Events API only); monotonic event ids | `DsyncPayloadsTest` (5), `PreviousAttributesTest` (5), `IdsTest` (5) | D-96 |

Gate (P2.10): the full extension suite (`mvn install`): **220 passed, 0 failed**, in 17.5 minutes,
on the first run (the database matrix included). P2.8's setup error in `DirectoryMembershipsTest`
did not recur.

**Left for later phases:** groups still name members by Keycloak ID and come from Phase Two's
server (P3.2); `roles`/`role` in the user payloads are the membership's until P3.3. Nothing reads
directory users through the WorkOS API yet, so the new id after a delete and the row cleanup are
asserted only from P4.1 (`DirectoryCleanupTest`). `dsync.deleted` has no webhook sample (P4.1).

**Still not verified on the stack.** `bin/poc up` needed approval in this run too, so nothing from
P1.3 onward has run on the stack's server; Phase 1's checks above still apply, plus a directory
made through the dashboard, a token, and a create and DELETE through WorkOS's SCIM URL.

## Phase 3: groups and roles

| Task | Built | Tests (container unless marked) | Decisions |
|---|---|---|---|
| P3.1 | `WOS_DIRECTORY_GROUP` and `WOS_DIRECTORY_GROUP_MEMBER` (members carry `REALM_ID`; only the SCIM id unique), removed with their user, organization and realm | `DirectoryCleanupTest` (3); the database matrix's schema case on Postgres, MySQL and MariaDB | D-97 |
| P3.2 | `scim/ScimGroups`: the six group methods served from `core/DirectoryGroups` (D-1) with WorkOS's rules: names repeat, a duplicate `externalId` answers 409, unknown members dropped, deactivated members listed, one member per PATCH, pathless renames, 204 on PATCH | `ScimGroupsTest` (3); a live probe against WorkOS (`probe-dsync-groups.mjs`, `captures/dsync/workos-groups.json`) | D-98 |
| P3.3 | `core/DirectoryRoles`: roles from directory group mappings (priority, multiple roles, default role), decided by the directory only once it maps a group; dashboard routes to list groups and set a group's role | `RoleMappingTest` (6), `ScimGroupsTest` (4, with the access token's `role`/`roles`) | D-99 |
| P3.4 | `dsync.group.created/updated/deleted` and `dsync.group.user_added/removed` through `core/Dsync`: one event per real change, none for a deactivated or deleted member or a deleted group's members, `user_added` again after a reactivation, `idp_id` fixed through renames | `DsyncPayloadsTest` (9); a live probe of WorkOS's Events API (`probe-dsync-group-events.mjs`, `captures/dsync/workos-group-events.json`) | D-100 |

Gate (P3.5): the full extension suite (`mvn install`): **234 passed, 0 failed**, in 18.3 minutes,
on the first run.

**Left for later phases:** nothing reads directory groups through the WorkOS API yet (P4.2, with
`Dsync.groupJson`). D-99's rule (roles decided only once a group is mapped) was not probed on
WorkOS; the owner question is in `needs-owner.md` §19. Changes to priority, the multiple-roles
setting or the default role do not recompute roles on their own. TwerkOS's SCIM user responses carry
no `groups` attribute yet (P6.1). The database matrix's `migrationTablesWork` failed in full matrix
runs during P3.1 with `source_unreachable (404)`, which looks like Testcontainers' host forwarding
rather than the schema; still open (see the task list's notes).

**Still not verified on the stack.** No run so far could restart it (`bin/poc up` needs approval).

## Phase 4: WorkOS API

| Task | Built | Tests (container unless marked) | Decisions |
|---|---|---|---|
| P4.1 | `DirectoriesResource`: `GET /directories` (filters `organization_id`, `domain`, `search`; WorkOS's absolute cursors, a `limit` above 100 accepted), `GET`/`DELETE /directories/{id}` in §6's field order, `POST …/sync` 501; the delete emits `dsync.deleted`, unmarks the memberships and leaves them active | `DirectoryApiTest` (3), `KeysetTest` (6), `IdsTest` (6), `DirectoryCleanupTest` (3); a read-only live probe of WorkOS's directory list | D-101 |
| P4.2 | `core/DsyncApi`: `/directories/{id}/users|groups[/{id}]` and the deprecated `/directory_users|groups[/{id}]` (`groups` on users, `listMetadata`, the 422s, bare 404s); deactivated users hidden; a `limit` above 100 refused | `DirectoryApiTest` (4), `DirectoryCleanupTest` (3, rows read back through the routes), `KeysetTest` (8); a live probe (`probe-dsync-directory-users.mjs`, `captures/dsync/workos-directory-users.json`) | D-102 |
| P4.3 | The Rule 4 checks (Node R4, Python K3) expect WorkOS's 404 `entity_not_found` for an unknown directory; `/sync` and the portal's `dsync` intent stay 501 | `bin/poc test environments`, `bin/poc python` on the stack | |
| P4.4 | Acceptance: `conformance/tests/directory-sync.test.mjs` (DS1–DS7: seeding through WorkOS's SCIM URL on the stack, every `directorySync` method current and deprecated, filters, paging, 404s, `dsync.*` webhooks verified by the SDK); the Python SDK's three `test_k3_directory_sync_*` cases | DS1–DS7 7/7 on @workos-inc/node 12.3.0 and 12.4.0; `bin/poc python` 9/0 (owner's run); every suite on both SDK sets (`RESULTS.md`) | |
| P4.5 | `bin/poc emulator` runs `directory-sync` too, seeding `@workos/emulate` with DS1's data | emulator 1 passed, 5 failed, 1 skipped, each failure an emulator difference (see Emulator comparison) | D-103 |

Gate (P4.6): the full extension suite (`mvn install`): **243 passed, 0 failed**, in 18.9 minutes,
on the first run. The 15 Node suites on the regression pins (12.3.0) against the stack: every suite
green, `RESULTS.md` **134 passed, 0 failed, 2 skipped** (enterprise-idps, which needs the owner's
browser); the latest set (12.4.0) 134/0/2 from P4.4c and P4.4d; Python 9/0.

**Verified on the stack.** The stack has run the Directory Sync server since P4.3 (its log shows
`Organization SCIM server provider: twerkos`; keycloak-orgs 0.211 and keycloak-scim-server
1.10.0.2 in `providers/`). The `directory-sync` suite covers what Phases 1 to 3 left unverified
there through WorkOS's SCIM URL: a directory and token made through the dashboard API, user and
group creates, PATCHes, deactivation, DELETE, a wrong token's 401 and the 404 after the directory
delete.

**Left for later phases:** SCIM through Phase Two's URL
(`/realms/{realm}/scim/v2.0/{orgId}/…`) is still unchecked on the stack (container tests only). A
directory whose organization has a domain is unchecked on WorkOS (plan §6). The SDKs'
`autoPagination()` returns only the first page on WorkOS's absolute cursors, as on WorkOS (D-101,
D-102). The database matrix's `migrationTablesWork` failure of P3.1 is still open.

## Phase 5: admin UI and Admin Portal

| Task | Built | Tests (container unless marked) | Decisions |
|---|---|---|---|
| P5.1 | Dashboard API for directories (§8.2): `PATCH`/`DELETE` (typed confirmation), paged users and groups lists, the directory user, environment settings `GET/PUT /dashboard/directory-sync/settings`; `dashboard.yaml`, D-5 permissions | `DashboardDirectoriesTest` (6), `DashboardContractTest`, `SupportViewerWritesTest` | D-104 |
| P5.2 | Organization → Features card; `directories/:directoryId` with Users, Groups, Role assignment, Attributes, Tokens, Settings, Events and Delete tabs; the directory user page | admin UI Vitest; `e2e/directory-sync.spec.ts` on the stack | D-105 |
| P5.3 | Authentication → Directory Sync settings page; "Directory managed" badges and the directory's role read-only on membership tables; `dsync.*` in the event type lists | `DashboardDirectoriesTest`, `DashboardUsersTest`, `DirectoryMembershipsTest`; e2e `directory-sync` 2/2 | D-106 |
| P5.4 | Admin Portal `dsync` intent: links open idp-wizard's SCIM wizard for the directory's type, or the provider list before a directory | `PortalDsyncTest` (2); Node `portal` 4/4 on both SDK sets | D-107 |

Gate (P5.5): the full extension suite (`mvn install`): **248 passed, 0 failed**, in 19.6 minutes, on
the first run. `bin/poc test` gains the `directory-ui` suite, the Playwright smoke of the directory
pages (`admin-ui/e2e/directory-sync.spec.ts` on env-c): **2 passed** on the stack, evidence in
`conformance/evidence/twerkos/directory-ui.junit.xml`; `RESULTS.md` pins 137/0/2. Admin UI: `tsc -b`
clean, Vitest **38 passed**.

**Verified on the stack.** Every page of §8.1 except Migration, through the e2e spec: a directory set
up from the Features card, users and a group provisioned through WorkOS's SCIM URL and shown, a group
mapped to a role, an attribute override, tokens generated and revoked, settings changed, the
directory's events, the typed delete; the environment settings page; the Admin Portal's `dsync` link
into idp-wizard (Node `portal`).

**Left for later phases:** the `directory-ui` suite has not run under `SDK_SET=latest` (the command
needed approval); it uses no SDK, so its latest column in `RESULTS.md` reads "not run" until a full
latest run. Python's changed K3 portal case (P5.4) waits for the owner's `bin/poc python`. The
Migration → Directories page and the migration routes are P7.4.

## Phase 6: SCIM conformance

Each rule came from a live probe of WorkOS's test directories (generic, Okta, Azure) before the
code changed; the probes are under `stack/scripts/workos-live/`, their trimmed answers under
`.dev/captures/dsync/`.

| Task | Built | Tests (container unless marked) | Decisions |
|---|---|---|---|
| P6.1 | scim-bridge's `docs/workos-scim-requirements.md` as WorkOS answers it: `userName` and a usable email required, JSON types checked, WorkOS's choice of the directory user's email; `userName` and an active user's email unique case-insensitively in the directory (lookup columns `USER_NAME`/`EMAIL`, changelog 20261219); SCIM responses carry the IdP's `userName` and `emails`; group identity (current `externalId`, else current name), WorkOS's schema errors, 413 over 2,000 KB | `ScimProvisioningTest`, `DirectoryUserFieldsTest`, `ScimGroupsTest`; three live probes (`probe-dsync-requirements.mjs`, `workos-scim-requirements.json`, `workos-group-identity.json`) | D-108, D-109, D-110 |
| P6.2 | scim-bridge's IdP simulator, the bridge unchanged, against a TwerkOS directory (`stack/scripts/scim-bridge-demo.mjs`, a forwarder behind `PUBLIC_URL`); a SCIM create takes an existing user who is a member of the organization or on its verified domain, others refused; Okta directories take only an Okta user ID (`00u` + 17) as `externalId`, Okta and Azure refuse a missing one | `ScimProvisioningTest`; the demo on the stack and on WorkOS's generic directory | D-111, D-112, D-113 |
| P6.3 | Okta's SCIM 2.0 SPEC and CRUD test files ported to `conformance/scim/okta-scim.test.mjs` (OS1, OS2; `bin/poc test okta-scim`); WorkOS's URL takes `application/json` writes, lists `schemas` in WorkOS's order and answers WorkOS's 401 body; an Okta directory's deactivation removes the SCIM user as `DELETE` does; an Azure directory's create naming a user's `externalId` is a PUT to that user | `ScimProvisioningTest` (12), `DsyncPayloadsTest` (10), `ScimRoutingTest`, `ScimAuthTest`; OS1 and OS2 on WorkOS and on the stack | D-114, D-115, D-116 |
| P6.4 | The owner's runs of real Okta and Entra ID tenants against env-a through a tunnel: the event sequences WorkOS gave in the captures; Entra's default `mailNickname` mapping refused with WorkOS's 400 | evidence `conformance/evidence/twerkos/directory-sync/P6.4-real-idps.json` (owner's browser) | |

Gate (P6.5): the full extension suite (`mvn install`): **259 passed, 0 failed**, in 19.7 minutes, on
the first run. On the restarted stack (Keycloak on the gate's jar, `bin/poc ui`), `bin/poc test`'s
17 default suites on the regression pins: every suite green, `RESULTS.md` **139 passed, 0 failed,
2 skipped** (enterprise-idps, the owner's browser), with `okta-scim` OS1 and OS2, `directory-sync`
7/7 and `directory-ui` 2/2. `scim-bridge-demo.mjs` on env-c: **19 checks passed, 0 failed**
(evidence `directory-sync/P6.2-scim-bridge.json`).

**Verified on the stack.** Okta's SPEC and CRUD files, scim-bridge's simulator (a fixed run and a
churn, every request answered as WorkOS answered it, one event per change) and the real Okta and
Entra ID tenants (P6.4) all provision through WorkOS's SCIM URL on the stack.

**Left for later phases:** the Entra SCIM Validator failed in its own page before sending a request
(P6.4; retry later). `okta-scim` has not run on the latest SDK set (it uses no SDK; its latest
column reads "not run"). Owner questions in `needs-owner.md` §19: directory users outside the
verified domains (D-112: no invitations), and `keep` for Okta directories (D-115: not applied).
`userName eq` filters still go to Metatavu (D-109, unchecked). An on-demand Entra run that re-sends
unchanged attributes emits `dsync.user.updated` (P6.4; not seen on WorkOS). SCIM through Phase
Two's URL is still checked only in container tests.

## Phase 7: migration

What the migration reads from WorkOS was checked live first: `check-dsync-migration-reads.mjs` on
the three test directories (58/0, capture `workos-migration-reads.json`) and the SCIM read probe
(`workos-scim-reads.json`); `WorkOSStub` and the rehearsal's stand-in serve the same keys.

| Task | Built | Tests (container unless marked) | Decisions |
|---|---|---|---|
| P7.1 | Import steps `directories`, `directory_users`, `directory_groups` with WorkOS's ids; placeholder SCIM ids marked `IMPORTED = unmapped` (changelog 20261220); D-112's rule for existing users; non-SCIM directories skipped | `ImportTest` (5); database matrix | D-117 |
| P7.2 | The ten `dsync.*` events in the live sync (`EventSync`), through the import's entry points; a directory stops following WorkOS once `verified` (its first authenticated SCIM request at TwerkOS) | `SyncTest` (3) | D-118 |
| P7.3 | Token methods: the IdP's WorkOS token checked on first use against the directory's WorkOS SCIM URL while the fallback's window is open (refusals cached, 503 when WorkOS cannot answer); the operator's entered token checked before it is stored; the SCIM id mapping, a job after WorkOS accepts the token and a lazy read on unknown ids | `ScimTokenCheckTest` (3), `ScimIdMappingTest` (2) | D-119, D-120, D-121 |
| P7.4 | `WOS_MIGRATION_DIRECTORY` and `DirectoryTracker` (changelog 20261221): URLs, the IdP change, token status and sources, mapped counts, status, contact, message, send; two checklist warnings; the Migration → Directories page | `TrackerCutoverTest`; admin UI Vitest; e2e `migration-directories` | D-122 |
| P7.5 | The rehearsal's WorkOS stand-in (`workos-standin.mjs`: the emulator plus per-directory routes, a SCIM endpoint, an IdP control route), a SCIM directory in the seed, `run.mjs directories`; the live check of the migration's reads; `migration.spec.ts` opens the directory's tracker row | stand-in checked on its own; live check 58/0 | |
| P7.6 | Group-to-role mappings inferred from the imported memberships (one common role per group, explained groups left out), shown on the tracker with the memberships they would change and confirmed together | `TrackerCutoverTest` (3); e2e `migration-directories` 3/3 | D-123 |

Gate (P7.6c): the full extension suite (`mvn install`): **268 passed, 0 failed**, in 20.2 minutes,
on the first run (the `OptimisticLockException` seen once in P7.6a did not recur). The database
matrix (Postgres, MySQL, MariaDB) with changelogs 20261220 and 20261221: **6 passed, 0 failed**.
On the stack restarted on the gate's jar (`bin/poc ui`): e2e `directory-sync` and
`migration-directories` **5 passed**, Node `directory-sync` **7/7** on the pins (evidence
refreshed). Admin UI `tsc -b` clean, Vitest 42/0 (P7.6b).

**Verified on the stack.** The Migration → Directories page against routed tracker answers, and
Directory Sync as before. Not verified end to end: the rehearsal with a directory (P7.5c, the
owner's: restarting the stack with the stand-in as WorkOS needs approval), so the import, live sync,
token check on first use and cutover have run only in container tests against `WorkOSStub`.

**Left for later phases:** P7.5c (`rehearse.sh` with `3-directories`) and the Entra SCIM Validator
(P6.4), both the owner's. The SCIM id mapping's paging past one page is checked live, not in a
container test. Inferred roles are never applied without the operator's confirmation (D-123).

## Phase 8: documentation

| Task | Built | Tests | Decisions |
|---|---|---|---|
| P8.1 | `docs/directory-sync.md` (setup in the admin UI and the Admin Portal, the endpoint and tokens, Okta, Entra ID, generic SCIM, existing users, roles from groups, custom attributes, inactive users, events, delete, migration, differences from WorkOS); the rows of plan §9 in `supported-operations.md`, `not-implemented.md`, `data-model.md`, `admin-ui-differences.md`, `docker.md`, the tutorials, `README.md` and the site | `node site/build.mjs` builds 16 docs; every relative link and anchor in the changed docs resolves | |

Final gate (P8.2): the full extension suite (`mvn install`): **268 passed, 0 failed**, 21.3 minutes,
on the second run. The first run lost `DashboardOrganizationsTest` (9 errors, no assertion reached)
to a 404 on the first admin token a second after its container started, as P2.8 once lost
`DirectoryMembershipsTest`; the class passed when rerun after `FirstRunTest`, the order of the
failed run. `AbstractTestBase` now waits for the first admin token before any test runs. On the
stack restarted on the gate's jar (`bin/poc ui`), `bin/poc test`'s default suites on the
regression pins: every suite green, `RESULTS.md` **142 passed, 0 failed, 2 skipped**
(enterprise-idps, the owner's browser); `bin/poc python` **9 passed, 0 failed** (it ran
unattended this time). The latest set's column (135/0/2) is from earlier runs (`SDK_SET=latest`
needs approval).

## Summary

Directory Sync is built: a WorkOS SCIM endpoint per directory (`/scim/v2.0/{external_key}`) on
keycloak-scim-server 1.10.0.2 and keycloak-orgs 0.211, with WorkOS's tokens, ids, field order, error
bodies and IdP-specific rules (Okta and Entra ID) taken from live probes of WorkOS's test
directories (`.dev/captures/dsync/`, D-81 to D-123); directory users and groups in TwerkOS's own
tables; directory-managed memberships and roles from group mappings; `dsync.*` events and webhooks;
the WorkOS API's `/directories`, `/directory_users` and `/directory_groups`; the admin UI's
directory pages, settings and Admin Portal setup links; migration of directories from WorkOS
(import, live sync until the IdP talks to TwerkOS, WorkOS's token accepted on first use, SCIM id
mapping, the tracker and inferred group roles); the docs.

Verified: 268 container tests; the Node SDK suites on both SDK sets, the Python SDK, Okta's SCIM
test files, scim-bridge's simulator, and the Playwright directory pages, all against the stack;
the owner's runs of real Okta and Entra ID tenants (P6.4).

**The owner's session, 19 Dec 2026.** The base image moved to `phasetwo-keycloak:26.8.3.1797620458`
(keycloak-orgs 0.210, keycloak-scim-server 1.10.0.2), with no JAR swap (D-124): full suite **268
passed, 0 failed**; `bin/poc test` on the pins **142/0/2**; the packaged `Dockerfile` built and
started (Keycloak 26.8.3, the `twerkos` SCIM provider, the demo template applied). The migration
rehearsal with its directory (P7.5c): **51 passed, 0 failed**. Checked against WorkOS and built:
role assignment (D-125), `userName eq` (D-126), a directory's `domain` (D-127); Phase Two's SCIM URL
on the stack. The admin-token wait (P8.2) moved into `AbstractTestBase.adminClient` for every server
the tests start; five runs of the failing class order did not reproduce the race.

P9.1 (D-128), the owner's D-112 decision: a new directory user off the organization's verified
domains is a pending member with an invitation, as WorkOS's Directory Provisioning; accepting it
makes the same membership active.

**Still open** (`needs-owner.md` §19): the Entra SCIM Validator, which fails in Microsoft's
own page before any request; D-99 (2) and D-115, which need a WorkOS environment with Directory
Provisioning or support's "keep inactive users".
