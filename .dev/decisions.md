# Decisions

Choices made where the plan was open or turned out wrong. Newest last. Each has the reason and,
where relevant, the evidence.

## D-01 Ground truth: public captures only; authenticated captures wait on the owner

*(Later resolved: authenticated captures in D-26 and D-27, and the next scope's in D-29 onward.)*

Creating an API key in the owner's WorkOS dashboard was refused by this session's permission
policy, and the development environment has no `localhost` redirect URI registered, so neither the
headless nor the hosted path could be run against real WorkOS. What could be captured without a key
(discovery document, JWKS, unknown-client 404s, OAuth error bodies on
`/user_management/authenticate`, redirect-URI and client-ID checks, logout with an unknown session).
Everything else is built to the WorkOS emulator's documented production behaviour
(`@workos/emulate` 0.20.0, `docs/behavior.md`, `docs/tokens.md`) and the SDK source, and the
acceptance runs compare against the emulator. Asking the owner for a key is in `needs-owner.md`.
Where a criterion depends on behaviour only the real service can confirm, the evidence says so.

## D-02 Real captures confirmed these expectations

- Discovery is exactly five fields and `issuer` is `{origin}/user_management/{client_id}` (matches the emulator).
- Dead refresh token and bad code are **400** `{"error":"invalid_grant","error_description":…}`.
- Any grant other than code/refresh without a valid secret is **400** `invalid_client` / "Invalid client secret.", checked before the grant type.
- Unknown client on JWKS or discovery: **404** `{"message":"Application not found: '<id>'.","code":"entity_not_found","entity_id":"<id>"}`.
- Management call without a key: **401** `{"message":"Unauthorized"}`.
- Unregistered `redirect_uri` or unknown client on authorize never redirects to the supplied URI.
- Logout with an unknown `session_id` answers 200 with an empty body.

All of these are implemented as observed.

## D-03 Environments are realms bound to a hostname by a realm attribute

`workos.hostname` on the realm names its environment host; `frontendUrl` pins Keycloak's own URLs
to the same origin. The filter maps root paths on that host to `/realms/{realm}/workos/...`.

## D-04 The request filter cannot touch the database; host bindings are cached off the event loop

Checkpoint 1 finding. The `@PreMatching` filter runs on the Vert.x event loop, where no
`KeycloakSession` exists (`KeycloakSessionUtil.getKeycloakSession()` is null) and blocking calls are
not allowed. The first version looked realms up per request and never rewrote anything. The filter
now reads an immutable host→realm map that is rebuilt at startup, every 15 s, and whenever the
extension's admin API changes a binding. With that, root paths reach the realm resource with the
normal realm and session context, and the request body is untouched. The reverse-proxy fallback was
not needed.

## D-05 The realm resource re-checks the host

Because `/realms/{realm}/workos/...` is also reachable directly, every WorkOS endpoint (not the
operator admin API) answers 404 unless the request host is the realm's bound host. This is what
makes "one environment's client ID on the other's hostname" a not-found rather than a success.

## D-06 TLS ends at a Caddy proxy in front of Keycloak

Keycloak runs HTTP behind Caddy (`tls internal`) with `--proxy-headers=xforwarded`. This is the
plan's recommendation (§5.2) and it keeps Keycloak's misdirected-request filter inactive. Node
trusts Caddy's local root through `NODE_EXTRA_CA_CERTS`, which is configuration, not an SDK change.
Hostnames are `env-a.localhost`, `env-b.localhost` (environments), `idp.localhost` (stand-in
corporate IdP realm) and `kc.localhost` (admin); `*.localhost` resolves to loopback in Node and
Chrome without editing `/etc/hosts`.

## D-07 Base image: Keycloak 26.8.2 plus the Phase Two 26.8.2 provider set, keycloak-orgs replaced by 0.197

`quay.io/phasetwo/phasetwo-keycloak:26.8.2` bundles keycloak-orgs 0.196 and is pre-augmented, so
removing a JAR from it breaks startup. The image is built from stock `quay.io/keycloak/keycloak:26.8.2`
with the Phase Two providers copied in and keycloak-orgs 0.197 from Maven Central. Native Keycloak
organizations are disabled (`--features-disabled=organization`), as the plan says.

## D-08 Headless grants are implemented directly against Keycloak's models, not by driving a flow

The plan proposed installing `native-apps` and driving its JSON authenticators from a backend
caller. I did not, for these reasons:

- WorkOS lets the caller pick the method on each call and reports each missing step as an error with
  a pending token valid for one grant only. A Keycloak flow decides the step order itself; mapping
  one onto the other means driving the flow to the step the caller happens to be answering and
  rejecting the rest. That translation is the largest risk the plan names (§8) and buys nothing the
  credential APIs do not give directly.
- Every step the PoC needs has a direct Keycloak API: password validation through the credential
  manager, brute-force protection through `BruteForceProtector`, TOTP through Keycloak OTP
  credentials and the realm OTP policy, email state on the user model.
- Magic Auth issuance, enrolment, reset and sign-up were never flow steps anyway (plan §5.6).

What is kept from the plan: the state machine lives in this repository (`core/Headless.java`), the
pending token is valid only for the grant of the step that issued it, organization selection happens
after authentication and before tokens are minted, and Keycloak's brute-force protection applies.
`native-apps` JARs are not installed. Cost: a headless sign-in does not run Keycloak's authentication
flow, so flow-level customisations (for example a terms-acceptance required action) do not apply to
headless sign-in. Listed as a stated limit.

## D-09 Hosted bridge: in-process redemption of Keycloak's code

The WorkOS application is itself a Keycloak client (`clientId` = WorkOS client ID, attribute
`workos.application=true`). Its Keycloak redirect URI is only the bridge callback
`/realms/{realm}/workos/callback`; the application's own redirect URIs, logout URIs and sign-in
endpoint are client attributes, matched exactly. The bridge sends the browser to Keycloak's
authorization endpoint with its own PKCE pair and the stored request ID as `state`, then redeems
Keycloak's code in-process with `OAuth2CodeParser.parseCode` (internal API), checks the client and
the PKCE challenge, and takes the user and Keycloak user session from it. That user session ID is
stored on the compatible session so sign-out and revocation can end it.

## D-10 Example app: upstream pins authkit-nextjs 2.12.0; only the dependency pins are changed

`workos/next-authkit-example` at `fe32ebf` (latest `main`, 10 Sep 2026) depends on authkit-nextjs
`^2.12.0` and node 7.x. The decided scope is authkit-nextjs 4.6.3 with node 12.3.0, so the only
change is `package.json`/lockfile pins (`apps/example-app-sdk-pins.patch`). No application source
changes. The app is recreated by `apps/fetch-example-app.sh` and is not committed here.

The example app has no organization-switch UI, so J3 (switch) is driven from a separate harness app
built on the same unchanged SDK packages (see `apps/switch-harness/`). Criterion 1 is judged on the
example app only.

## D-11 Organization rule for hosted sign-in with several memberships: a picker

After Keycloak authentication the bridge resolves the organization: through an enterprise
connection, the connection's organization; else the `organization_id` from the authorize request if
the user is a member; else one membership selects itself, none leaves the session without an
organization, several show an organization picker served by the bridge (CSRF-protected form). This
mirrors AuthKit's hosted organization selection.

## D-12 Switch into an SSO-only organization: `authkit_redirect_url` restarts sign-in in the app

With node 12 the only error field authkit-nextjs 4.6.3 acts on during `switchToOrganization` is
`rawData.authkit_redirect_url` (it redirects the browser there). A bare authorize URL cannot be
used: the app's callback requires the state and PKCE cookie that only the app creates. So the refused
refresh (no rotation) returns `403 {"error":"sso_required", "connection_ids", "authkit_redirect_url"}`
where the URL is a one-time intent on the environment host. Following it sets a short-lived
`workos_org_intent` cookie and redirects to the application's registered sign-in endpoint
(`initiate_login_uri`, WorkOS's "sign-in endpoint"; the example app's `/login`). The app starts its
own authorize request; the bridge sees the intent and routes to the organization's IdP. Requires the
app to have a sign-in endpoint, which WorkOS also asks applications to register.

## D-13 SSO policy for password and Magic Auth sign-in

`sso_required` (403, an OAuth error, with `connection_ids`) when an organization that requires SSO
(`workos.require_sso=true` on the Phase Two organization, plus a linked enterprise IdP) covers the
user by verified email domain, or is the user's only organization. A user with several
organizations signs in and is refused only on selecting the SSO-only one. Status 403 is an
assumption (WorkOS does not document it); the SDK classifies by body, not status.

## D-14 Just-in-time membership on enterprise sign-in only for verified domains

A first sign-in through an organization's connection creates the membership (role `member`) only if
the email's domain is a verified domain of that organization. Otherwise the sign-in ends with
`error=access_denied&error_description=profile_not_allowed_outside_organization` at the app and no
code is issued (WorkOS's `allow_profiles_outside_organization=false` default). Account linking for
an existing email follows Keycloak's first-broker-login flow, which requires confirming the
existing account (re-authentication or email) and never links silently.

## D-15 Roles, permissions and IDs

*(The roles and permissions part was replaced in the next scope by D-34: environment roles are
realm roles with permissions as attributes. The IDs part stands.)*

- Roles: Phase Two organization roles named `admin` and `member`; `admin` wins if held, otherwise
  `member`. `roles` is the one-element list.
- Permissions: static table in `Directory.DEFAULT_PERMISSIONS`, overridable per environment with
  realm attribute `workos.permissions.<role>` (CSV). The migrator's `workos.permissions` on roles is
  informational there, so it is not read.
- IDs: `prefix_` + ULID (26 Crockford base32). Users and organizations carry `workos.id`
  (migrator convention); memberships carry `workos.org_membership_id`; connections are keyed by IdP
  alias in `WOS_ID_MAP`. Neither SDK parses ID formats; they are opaque strings to both.

## D-16 Access token claims

`iss`, `sub`, `sid`, `jti`, `org_id`, `role`, `roles`, `permissions` (with an organization),
`client_id`, `aud` (= client ID), `auth_time`, `iat`, `exp` (300 s). Signed RS256 with the realm's
active key; JWKS at `/sso/jwks/{client_id}` lists the realm's active and passive RS256 keys. The
`client_id`/`aud` pair follows the emulator; nothing in either SDK reads them.

## D-17 Refresh token storage

Refresh tokens are 256-bit random values stored as SHA-256 hashes. To answer a replay with the same
successor, a retired token's row keeps its successor's value until the grace period is observed to
have lapsed or the session ends. All refreshes of one session are serialised with a row lock on the
session (`SELECT … FOR UPDATE`), which is what makes concurrent refreshes converge.

## D-18 Hosted journeys are driven in a throwaway Chrome profile through Playwright

The owner's own Chrome cannot complete a flow through `https://env-*.localhost:8443`: the stack's
local CA is not trusted there, the extension cannot act on the interstitial, and adding the CA to the
system trust store is a security-settings change I will not make. Playwright launches the installed
Google Chrome with a temporary profile and `ignoreHTTPSErrors` for the hosted suites. The cached
Playwright Chromium on this machine was incomplete, and downloading a new one stalled.

## D-19 Okta and Entra on SAML, through a plain-HTTP third environment on `localhost`

Plan §8 left SAML versus OIDC open for Okta and Entra. SAML for both: no client secret has to pass
through this session, and SP-initiated SAML POST needs no inbound reachability. To let the owner's
own Chrome (which holds the IdP sessions) finish the sign-in without the local CA, a third
environment `env-c` is served over plain HTTP. The SDK supports this by configuration
(`WORKOS_API_HTTPS=false`).

env-c was first bound to `env-c.localhost:8090`. Entra rejects `http://` reply URLs except on
`localhost` itself, so env-c is now bound to the hostname `localhost` (`http://localhost:8090`).
Only env-c moved; env-a and env-b keep their own hostnames.

The apps were then created with the owner's go-ahead (2026-11-15):
- Okta: org <okta-org>. The app left by the first, refused attempt was fixed in place:
  its URLs were wrong, it was renamed "TwerkOS PoC env-c", attribute statements were added, and
  the owner's Okta test user was assigned.
- Entra: tenant <tenant-id>. A new non-gallery app was created, and the
  owner's guest account was assigned.

`stack/setup/add-saml-idp.mjs` imports each one. It maps email, first name and last name from both
plain attribute names (Okta) and Entra's claim URIs.

The recorded runs use `conformance/enterprise-owner-browser.mjs`:
1. It prints the authorize URL.
2. The sign-in happens in the owner's Chrome.
3. A one-shot listener on `localhost:3999` captures the callback.
4. The script redeems the code through the unchanged SDK, makes the same assertions as
   `tests/enterprise-idps.test.mjs`, and writes the same evidence.

The headed-Playwright test is kept for runs where the owner signs in in a fresh profile.

## D-20 TLS at Keycloak: 421 on cross-host connection reuse, so a proxy (or one certificate per host) is required

Experiment `stack/scripts/xp04-tls-direct.sh`, output in `.dev/captures/xp04-tls-direct.txt`: a Keycloak
node terminating TLS itself with one certificate for both hostnames answers normal per-host clients
(SNI = Host) correctly, including the Node SDK's paths, but answers **421 Misdirected Request** when
a request for `env-b` arrives on a TLS connection opened for `env-a`. Browsers reuse HTTP/2
connections across hostnames that share an IP and certificate, and are expected to retry on 421,
but that is not something to depend on. Stated requirement: terminate TLS in front of Keycloak, or
give each environment its own certificate.

## D-21 Organization roles come from Phase Two organization roles named `admin` and `member`

*(Replaced in the next scope by D-34: environment roles are mirrored into every organization, and
setup creates `admin` through the API.)*

keycloak-orgs 0.197 creates its built-in administrative roles per organization, not `admin`/`member`.
Setup creates both roles in every organization and grants one per membership. A member with neither
role is reported as `member`.

## D-22 One-time-code expiry and reset-token expiry are tested by moving the stored expiry

The negative cases "expired code" and "reset token after 15 minutes" set the stored `EXPIRES_AT` in
the past with SQL rather than waiting. The code path under test is unchanged.

## D-23 Next.js middleware traffic is observed at the TCP level

Next runs `middleware.ts` in its edge sandbox, whose `fetch` bypasses a patched global `fetch`. The
observation preload (`apps/outbound-log.cjs`) therefore also records every TCP connection the app
process opens. Criterion 2's evidence lists those hosts: the environment host, and the npm registry
(Next's own dev-server version check), never a WorkOS host.

## D-24 A session never keeps an organization the user has left

Found in review. Before the fix, a refresh after the user's membership was removed kept `org_id`
and minted role `member`. Now: a refresh naming that organization (authkit-nextjs always names the
current one) answers `organization_membership_not_found` without rotating, as the emulator documents
for production; authkit-nextjs then ends the session. A refresh naming no organization continues
without it. The emulator 0.20.0 instead keeps the old `org_id` in that second case; I did not copy
that, since it would authorize a former member. Regression test: `N-H a member removed …`.

## D-25 A forced fresh sign-in ends the browser's Keycloak session first

**Found** while recording Okta right after Entra in the same Chrome. The Okta sign-in succeeded,
then Keycloak's broker refused it: "already authenticated as different user". The browser still
held the Keycloak session from the Entra sign-in.

**Expected behaviour.** WorkOS treats a new sign-in through a connection as replacing the browser's
earlier one.

**Fix.** When authorize forces a fresh login (a connection or SSO organization selector, or
`prompt=login`), the bridge now:
1. sends the browser through `/realms/{realm}/workos/fresh`;
2. ends the Keycloak browser session there;
3. continues to Keycloak.

**Why a hop.** Keycloak's session cookies are scoped to `/realms/{realm}/`, so
`/user_management/authorize` never receives them; a first attempt to end the session there had no
effect.

**Safeguards on the hop.**
- It accepts only a pending authorization request of this environment.
- Its `next` must be this realm's authorization endpoint, carrying that request as its `state`.

So it is neither an open redirect nor a link that signs a browser out on its own.

**Effect on existing sessions.** WorkOS sessions already issued are not affected, because refresh
does not depend on the Keycloak browser session.

**Test.** Regression test P6. It fails without the fix, at the same Keycloak error, and passes with
it.

## D-26 Real WorkOS captures replace the emulator as the reference where they exist

The owner supplied a test API key (2026-11-15). The authenticated captures found two differences in
`createUser`, both fixed:

- **Duplicate email.** Real WorkOS returns **400** `user_creation_error` with
  `errors[0].code = email_not_available`. This stack returned 409 with the code at the top level.
- **Password-strength detail messages.** These were Keycloak message keys, such as
  `invalidPasswordMinLengthMessage`. They now use WorkOS's wording, and `minimum_length` is a number.

H9 was loosened enough to accept any of 400, 409 or 422 for a duplicate; it now asserts WorkOS's 400
and error code. It fails on the old build and passes on the new one.

The captures also show checks real WorkOS makes that are not reproduced, listed as stated limits:
- breached-password rejection (`password_pwned`);
- zxcvbn strength rejection (`password_too_weak`).

Capture tooling changes:
- The capture redactor no longer hides error codes. It had treated every `code` field as a secret;
  snake_case identifiers are now kept.
- The capture uses a random password, because the local fixtures' password is breached.
- The capture cleans up after itself.

## D-27 Findings from the full real WorkOS capture (password, Magic Auth, refresh, step-ups)

Captured from the owner's Demo environment once Email + Password and Magic Auth were enabled
(2026-11-15).

**Matched already:**
- `email_verification_required`, `organization_selection_required` and `mfa_challenge` are 403 with
  the same codes and messages.
- `invalid_credentials` and `organization_membership_not_found` bodies are the same.
- Sign-in responses carry `user`, `organization_id`, `access_token`, `refresh_token` and
  `authentication_method`.

**Fixed to match:**
- `sso_required` on a password or Magic Auth grant is **400**, not 403 (D-13 had guessed 403). The
  body was already identical. The refresh-time `sso_required` (switch into an SSO-only organization)
  was not captured; it was changed to 400 by analogy. H10 now asserts the status and body.
- `invalid_one_time_code` is worded "Invalid one-time code", and `one_time_code_previously_used`
  "One-time code for '…' was previously used."
- `email_verification_required` no longer carries a `user` object; WorkOS sends none.

**Differences kept, as stated limits:**

1. **Refresh replay window.**
   - WorkOS: a rotated refresh token keeps returning the same successor at 5 s, 40 s, 120 s and
     300 s after that successor was used (`refresh-replay-window.json`; the capture fingerprints
     refresh tokens to show this).
   - This stack: the same successor within 30 s of the successor's first use, then
     `invalid_grant`. That 30 s window is acceptance criterion C6, which was taken from the
     emulator's documentation.
   - Kept, because it is the stricter behaviour and the brief forbids weakening security without
     the owner deciding.
   - Effect: an app that replays a stale refresh token more than 30 s after its successor was used
     is signed out here and stays signed in with WorkOS.
   - Owner decision (2026-11-15): keep 30 s.
2. **MFA.**
   - WorkOS (this environment): a user with a verified TOTP factor signs in with a password
     **without** an `mfa_challenge`. MFA enforcement is an environment setting there.
   - This stack: challenges whenever the user has a verified factor, which corresponds to WorkOS
     with MFA enabled.
3. **Access-token claims.**
   - WorkOS: `iss` is `https://api.workos.com`, and there is no `aud`.
   - This stack: `iss` is `{origin}/user_management/{client_id}` (the value apps put in
     `WORKOS_ISSUER`), plus an `aud`.
   - The SDK checks `iss` against `WORKOS_ISSUER` and ignores `aud`, so both verify.
4. **Password checks.** WorkOS also rejects breached passwords (`password_pwned`) and weak ones by
   zxcvbn (`password_too_weak`); not reproduced (D-26).

**Capture practice.**
- Capture users use `@example.net`, because the Demo environment has an SSO connection claiming
  `example.com`. That collision is how the `sso_required` response was captured.
- Every run deletes what it created.

## D-28 The WorkOS custom-UI example, unchanged, through an api.workos.com proxy

**Goal.** The owner asked for a check that a fully custom sign-in UI works: the endpoints behind a
custom UI, not hosted AuthKit, implemented correctly and completely. The example is
`workos/workos-custom-ui-authkit-example` at `d1bc7eb` (`apps/fetch-custom-ui.sh`): a React UI plus a
Hono API on `@workos-inc/node`.

**Changes to the example.** Its only change is the SDK pin, 8.11.0 → 12.3.0, the version in scope
(same rule as D-10). Its source is unchanged.

**Why a proxy.** The example builds `new WorkOS(apiKey, { clientId })`, and node SDK 12.3.0 reads no
API host from the environment. So without editing code, the example can only talk to
`api.workos.com`. Rather than edit it, the stack answers as `api.workos.com`:
- **env-d** is a fourth environment, bound to the hostname `api.workos.com`, with its own realm,
  client, key, organizations and IdPs.
- **Caddy** serves `api.workos.com` from its local CA.
- **`stack/workos-proxy.mjs`** is a CONNECT proxy that maps `api.workos.com:443` to Caddy. TLS is not
  intercepted.
  - **Strict mode** (`:3128`) is for the example's API server, which uses it through Node's built-in
    proxy support (`NODE_USE_ENV_PROXY=1`, `HTTPS_PROXY`). Any other host is refused, so nothing can
    reach WorkOS.
  - **Pass-through mode** (`:3129`) is for a browser (`--proxy-server`). Other hosts, such as Google,
    pass through.

The app's configuration is environment variables only, as with the hosted example.

**Suite.** `tests/custom-ui.test.mjs`, CU1–CU11, drives the example's own UI and API routes in Chrome.

| Example flow | SDK calls → endpoints exercised | Check |
|---|---|---|
| Email-first SSO detection | `sso.listConnections({ domain })` → `GET /connections?domain=` | CU1 |
| Password | `authenticateWithPassword` with `session: { sealSession }` | CU2 |
| Several organizations | `organization_selection_required` → `authenticateWithOrganizationSelection`; SSO-only organization refused with `sso_required` | CU3 |
| Magic Auth | `createMagicAuth` → `authenticateWithMagicAuth` (code from Mailpit) | CU4 |
| Enterprise SSO (OIDC, SAML) | `getAuthorizationUrl({ connectionId })` → `/user_management/authorize` → IdP → `authenticateWithCode` | CU5 |
| Google | `getAuthorizationUrl({ provider: 'GoogleOAuth' })` → accounts.google.com | CU6 |
| Switch organization | `loadSealedSession().refresh({ organizationId })` | CU7 |
| Expired token | `loadSealedSession().authenticate()` (JWKS) → `refresh()`, re-sealed cookie | CU8 |
| Sign out | `getLogoutUrl()` → browser to `/user_management/sessions/logout` → registered return | CU9 |
| Sign-in endpoint | `getAuthorizationUrl({ provider: 'authkit' })` → hosted page → callback | CU10 |
| No WorkOS traffic | Strict-proxy log and the server's socket log | CU11 |

**Gap found and fixed.** `GET /connections` ignored `domain`. The example's email-first detection
would have sent every address to the first connection. The `domain` filter is now supported, and CU1
covers it.

**Not covered.** Dashboard-initiated impersonation needs the WorkOS dashboard; `impersonator` is never
returned (a stated limit).


---

# Next scope (D-29 onward)

Decisions taken while building [next-scope-decisions.md](next-scope-decisions.md) (NS-01 to NS-20).
The real WorkOS behaviour cited was captured on 26 November 2026 from the owner's Demo environment.
The captures are not published.

## D-29 `Idempotency-Key`: replays are honoured; the same key with a different body is a new request

**Captured (`orgs.json`).** Real WorkOS ignores the key on `POST /organizations` and
`POST /user_management/users`: a replay with the same key and body created a second organization, a
different body was processed, and a different path was processed. No error exists for a reused key.

**Built.** NS-16 is an owner decision and is kept: a replayed POST with the same key and the same
request returns the stored response (`Idempotent-Replayed: true`) and creates nothing. NS-16's second
half says a different body "returns the error that real WorkOS returns"; real WorkOS returns none, so
the request is processed as new.

- Records are per environment, keyed by SHA-256 of realm and key, with a hash of method, path and
  body. The response is stored encrypted (it can hold an invitation token or a one-time code). They
  expire after 24 h.
- Only successful responses are stored, so a failed request can be retried with the same key.
- The sign-in endpoint never stores anything: its responses are tokens.
- `@workos-inc/node` 12.4.0 sends a random key on every POST and repeats it only on its own retries,
  which is the case this protects.

## D-30 Domain uniqueness: NS-14 stays the default; a setting reproduces real WorkOS

**Captured (`orgs.json`, `domains.json`).** Real WorkOS accepted a domain that another organization
had verified, both as `pending` (`POST /organization_domains`) and as `verified`
(`domain_data` on a second organization). What it does when DNS verification of such a domain
succeeds could not be captured (no DNS zone to prove).

**Built.** NS-14 says adding or verifying such a domain is refused. That is the owner's decision and
the safer rule (a verified domain decides SSO routing and just-in-time membership), so it is the
default: 409 `domain_verified_by_another_organization`, a code of this server. A domain that is only
`pending` in another organization is not a claim and does not block. `workos.domain_uniqueness=off`
on the environment gives the captured WorkOS behaviour. A conflict made out of band in Phase Two is
logged and routes to neither organization (`Directory.orgForVerifiedDomain`).

## D-31 Invitations do not create users; `pending` exists for existing users only

**Captured (`invitations.json`).** Real WorkOS creates the user (unverified) and a `pending`
membership when the invitation is sent, also for an address with no account: `acceptInvitation` for
such an address returned a user whose `created_at` was the invitation's.

**Built.** NS-11 as decided: `pending` is derived from an open invitation of an existing user, and
nothing is created at invitation time. The pending membership has the ID it keeps once accepted.
`acceptInvitation` for an address with no user creates the user then, unverified. Differences, all
stated limits: an invited address with no account is not in `listUsers` and has no pending
membership before acceptance; `createUser` for it succeeds here and is `email_not_available` there.

Reason beyond NS-11: a Keycloak user without credentials cannot use Keycloak's own sign-up page, so
pre-creating invitees would break hosted sign-up for exactly the people invitations are for.

## D-32 Cursors as captured; two quirks

`followup.json` settled the semantics: `after` and `before` are relative to the list's order,
`list_metadata.after` is the last ID when rows follow, `before` the first when rows precede, an
unknown cursor is an empty page, both together are 422. This is what the PoC already did in memory;
it now runs as one bounded query per page (`api/Keyset`).

- `GET /organizations` without `order` behaves differently in real WorkOS (`before` holds the last
  ID). The SDKs always send `order`, so only the form with `order` is reproduced; without it the
  list behaves as `order=desc`.
- That list carries `listMetadata` beside `list_metadata` in real WorkOS. Reproduced.
- Identity providers have no creation time in Keycloak, and a user has a handful of factors:
  connections and factors are paged in memory, with the same cursor semantics. Connections are
  ordered by when this extension first saw them.

## D-33 Several roles per membership are on by default

The Demo environment answers `role_slugs` with 422 `multiple_roles_not_enabled`: in WorkOS it is an
environment setting, off there. NS-06 says a membership may hold several roles, so the setting
(`workos.multiple_roles`) defaults to on; `false` reproduces the captured refusal. The response with
several roles could therefore not be captured and follows the SDK types: `role` is the first by
priority, `roles` all of them, the token's `permissions` their union.

## D-34 Roles: priority, the default role, what replaced D-15 and D-21

- **Environment role** = Keycloak realm role with attribute `workos.role=true`. Attributes:
  `workos.id`, `workos.name`, `workos.permissions` (one value per slug), `workos.created_at`,
  `workos.updated_at`. The realm role's description is the description. This is the convention the
  migrator should write (NS-06); permissions in a role description are not read.
- **Mirroring.** Creating an environment role adds a same-named Phase Two role to every
  organization. New organizations get them at creation (this API), from the listener (Phase Two's
  API), or at the latest when a role is first granted there.
- **Priority.** Environment roles oldest first, then the organization's own roles, the default role
  last. `role` is the first role held in that order. WorkOS's dashboard lets an admin reorder; there
  is no API for it and none here.
- **Default role.** `member`, created by the environment setup call (every WorkOS environment has
  it). `workos.default_role` names another.
- **Retired.** The static permission table and the `workos.permissions.<role>` realm attribute of
  D-15, and the hand-made `admin` and `member` organization roles of D-21. Setup now creates `admin`
  through the API. A member holding no WorkOS role still reads as the default role.
- Phase Two's eleven administrative roles (`manage-members` and the like) are never WorkOS roles.
- An environment role cannot be deleted: WorkOS has no such route (captured: 404 "Cannot DELETE").
  Here it is 501.

## D-35 Organization roles need the `org-` prefix through this API, not when made in Phase Two

Captured: a slug without `org-` is 422. Reproduced for `createOrganizationRole`. A role made in Phase
Two's own API or portal is adopted as an organization role whatever its name, with no permissions,
because refusing it would make Phase Two's portal and this API disagree about what roles exist.

## D-36 Organizations: names, the creator, hidden users

- WorkOS allows duplicate names; Phase Two requires a unique `name` per realm. The WorkOS name is the
  Phase Two display name; the technical name is the same unless taken, then suffixed.
- Phase Two needs a creating user. A disabled technical user, `workos-api-internal`, is it.
- That user and Phase Two's synthetic `org-admin-<id>` users are never WorkOS users or members.
- `created_at`, `updated_at` and the public ID are in `WOS_ORG` (NS-08); the ID is also the
  `workos.id` attribute, as before.

## D-37 Deletes are immediate

Real WorkOS answers `DELETE /organizations/{id}` with 202 `Accepted` and removes it shortly after
(a second delete was still 202, a later read 404). Here the delete has happened when 202 is
returned, and a second delete is 404. Pending invitations of the organization become `revoked`
(real WorkOS left one `pending` with a dead organization ID).

## D-38 Domain verification uses Phase Two's DNS scheme

`verification_token` is the value Phase Two expects: SHA-256 of `"<domain> <Phase Two org id>"`, in a
TXT record at `_org-domain-ownership.<domain>` (Phase Two's `dnsRecordKey` setting). So Phase Two's
portal screen (the `domain_verification` portal intent) and this API verify the same record.

- `verifyOrganizationDomain` looks the record up once, now. Real WorkOS keeps trying for a period and
  then emits `organization_domain.verification_failed`; here a miss is `organization_domain.updated`
  (what real WorkOS emitted for the immediate response) and the failed event never fires.
- The lookup uses the JDK's DNS client. `workos.dns_resolver` points it elsewhere; the local
  environments use the test resolver (`conformance/lib/dns-stub.mjs`).

## D-39 Invitations: token storage, the link, hosted acceptance

- **Token.** WorkOS returns the token on every read, so a hash alone is not enough. Stored: SHA-256
  for lookup, and AES-256-GCM ciphertext for display. The key is derived from the realm's HS512
  secret; the key ID is stored with the ciphertext (`util/Crypto`). Webhook secrets and stored
  idempotent responses use the same.
- **Link.** Real: `https://<authkit domain>/invite?invitation_token=…&client_id=…`. Here:
  `{origin}/user_management/invite?…`, or the application's own page when `workos.invitation_url` is
  set. The hosted link cannot go straight to authorize, for the reason in D-12: it sets a ten-minute
  cookie and sends the browser to the application's sign-in endpoint, whose authorize request then
  carries the token.
- **Whose invitation.** A token offered by a signed-in user with another email is ignored and the
  sign-in continues (captured). Accepting through the invited address marks the email verified
  (captured). The domain-wide matching WorkOS documents for corporate domains is not reproduced:
  the address must match exactly.
- **Magic Auth.** `createMagicAuth` with a token accepts the invitation at once (captured); the
  grant with the same token is then `invitation_invalid` (captured).
- **Phase Two.** The mirror row is replaced if Phase Two already holds one for the address. Phase
  Two reports acceptance through `/orgs/me/invitations` from a nested transaction that cannot see
  the change, so the listener settles it 0.3 s and 3 s after the request; `listInvitations` for the
  organization and an hourly job settle it too.

## D-40 Names are optional in an environment

Keycloak's default user profile requires first and last name. A user created through the WorkOS API
without them was stopped at "Update Account Information" on hosted sign-in and refused tokens as
"not fully set up". The environment setup call now makes both optional. `name` is its own field, as
in WorkOS (captured: `null` beside both names), stored as `workos.name`; the PoC had joined first
and last.

## D-41 Listener: two mechanisms

- **Model events** (`UserRemovedEvent`, Phase Two's `OrganizationRemovedEvent`,
  `RealmRemovedEvent`) fire for every deletion whatever caused it. Cleanup hangs on them and needs no
  realm setting.
- **The realm event listener `workos`** hears admin and user events. The environment setup call
  enables it. It adopts and reports out-of-band changes.
- Calls through this API mark the Keycloak session, so the listener does not report them twice.
- Its coverage is limited by what Phase Two raises (appendix C §A10); the gaps are in
  `supported-operations.md`.

## D-42 Events

- Written in the transaction of the write. A management call that fails rolls back (`api/Api`), so a
  refused write leaves no object and no event. The sign-in endpoint keeps the PoC's behaviour: its
  failures must persist counters.
- Payloads have the keys of each event's `data` schema in `@workos/openapi-spec`; conformance E1
  checks every type the server produces against it.
- Filters and subscriptions accept every event name WorkOS documents, including Directory Sync's,
  so an application written for WorkOS is not refused; those never fire.
- Kept 30 days, as WorkOS's Events API keeps them.

## D-43 Webhook delivery

- An outbox row per event and endpoint, written with the event. A worker posts due rows every
  second; rows are locked `SKIP LOCKED`, so several Keycloak nodes do not post one twice.
- Retries: 5 s, 30 s, 2 min, 10 min, 1 h, 4 h, then every 12 h, 12 attempts in all; the schedule is
  in the row. `workos.webhooks.retry_seconds` overrides it (the local environments use 2, 2, 4).
- `WorkOS-Signature: t=<ms>, v1=<hex HMAC-SHA256 of "t.body">`, with the space after the comma that
  real WorkOS sends: the Python SDK splits on `", "`.
- HTTPS only, as WorkOS. `workos.webhooks.allow_http=true` allows plain HTTP for local receivers.
- Delivery is at least once.

## D-44 Admin Portal

- `generate_link` returns this extension's own token (hashed, five minutes, single use, one
  organization), at `{origin}/portal/launch/{token}`.
- Redeeming it mints Phase Two's portal-link action token for the organization's `org-admin-<id>`
  user, valid 60 s, and redirects. `sso` targets the `idp-wizard` client and lands in the wizard;
  `domain_verification` targets the `admin-portal` client and lands on its domains screen.
- `return_url` and `success_url` are stored and not used: Phase Two's UIs have no place for them.
- `revoke_link` is 501: it needs WorkOS's `external_user_id`, which has no counterpart.
- Other intents are 501.

## D-45 Standalone SSO API

- `/sso/authorize` is the hosted bridge with a flow marker. Its code is good for ten minutes and only
  at `/sso/token`; an AuthKit code is refused there, and the reverse.
- No membership is created or needed: the profile is whoever the connection authenticated.
- The access token is opaque, stored as a hash with the profile it answers, for ten minutes.
- `raw_attributes` (NS-15): the IdP's subject and username, email and names, and the user attributes
  Keycloak's identity-provider mappers kept. `role` is null, `roles` and `groups` empty,
  `custom_attributes` empty: nothing maps them.

## D-46 Hosted first factor: password, passkey or emailed code

- The browser flow's password step became a sub-flow of alternatives: password,
  `webauthn-authenticator-passwordless`, and Phase Two's `ext-email-otp`. Keycloak shows the first the
  user can use and the rest under "Try another way".
- `authentication_method` comes from Keycloak's record of completed executions in the user session:
  `Passkey`, `MagicAuth`, otherwise `Password`.
- The passkey check runs on env-c: Chrome allows WebAuthn only on a trusted origin, and
  `http://localhost` is one; the TLS hosts use a local CA.
- Found on the way: this Keycloak's sign-up asks for email and names, verifies the address, then
  asks for a password.

## D-47 Apple is OpenID Connect marked as social

Keycloak has no Apple provider. `provider=AppleOAuth` routes to an `oidc` identity provider with
alias `apple` and `workos.connection_type=AppleOAuth`; that mark keeps it out of the enterprise
connection list.

## D-48 Corrections to the PoC found by the captures

- A session's `auth_method` for Magic Auth was `magicauth`; WorkOS spells it `magic_auth`.
- The not-found label for memberships is `UserOrganizationMembership`, and the missing-filter message
  is "At least one of organization_id or user_id must be provided."
- `statuses` arrives comma-separated from the SDK; the PoC compared the whole string.
- The test of rule 4 asserted that writes answer 501. They are in scope now; it asserts operations
  that remain out of scope.

## D-49 SDK sets

- Latest: `@workos-inc/node` 12.4.0. `@workos-inc/authkit-nextjs` has no release after 4.6.3, so the
  latest is the pin. `workos` (Python) 10.9.0.
- The suites load the SDK by `SDK_SET` (`conformance/lib/env.mjs`); evidence is kept per set.
- The Python suite runs against env-c over plain HTTP on `localhost`, so Python needs neither the
  local CA nor a resolver entry for `*.localhost`.

## D-50 Capture practice for this scope

- Real webhook deliveries were received through a `cloudflared` quick tunnel to a listener on this
  machine, and verified with the SDK before being saved.
- Records of the environment that the capture did not create are reduced to ID and time before
  saving, and the AuthKit domain is replaced.
- WorkOS has no API to delete an environment role, so `twerkos-capture-role` and the permission
  `twerkos-capture:read` remain in the Demo environment (`needs-owner.md`).

## D-51 Timestamps always carry milliseconds

Found by the latest-set run: an object created on an exact second was written `…:49Z`, because
`Instant.toString` drops a zero fraction (and prints nanoseconds where it has them). WorkOS always
writes three fraction digits, and clients that order by the string depend on it. All timestamps now
go through one formatter (`Json.iso`); unit test `JsonTest`.

## D-52 The extension follows the Phase Two extension standards (2026-11-26)

The extension was brought into line with the Phase Two Keycloak extension standards. What changed
for anyone using it (earlier entries in this file use the old names):

| Was | Is |
|---|---|
| Package `io.phasetwo.twerkos`, sub-packages `api`, `store` | `io.phasetwo.keycloak.workos`, `resource`, `model/jpa/entity` |
| Operator API `/realms/{realm}/workos/admin/...`, master `admin` role | `/admin/realms/{realm}/workos/...` (an admin realm resource): `view-realm` to read, `manage-realm` to write, an admin event on every write |
| Settings sent with `PUT .../admin/environment` | `GET`/`PUT`/`DELETE .../workos/config`; `environment` only binds the hostname |
| `POST .../admin/api_keys` | `POST .../workos/api-keys` |
| Realm attributes `workos.hostname`, `workos.default_role`, ... | `_providerConfig.workos.hostname`, `_providerConfig.workos.default-role`, ... (kebab case) |
| Event listener `workos` | `ext-event-workos` |
| Changelog `workos-changelog.xml`, indexes `IDX_WOS_*` | `jpa-changelog-workos-master.xml` and dated files; `IDX_P2_WOS_*`, `PK_P2_WOS_*`, a precondition on every index; `REALM_ID` not null |
| Timer threads made in `postInit`; intervals fixed | One executor made in `init` and shut down in `close`; intervals are server settings |
| Plain-text mail sent on the request thread | Template pairs sent through the email template provider after commit |
| `java.net.http` client for webhooks | Keycloak's pooled HTTP client |

Nothing had shipped, so the changelog was rewritten in place and a database made with the old one
has to be recreated (drop the `WOS_*` tables and `DATABASECHANGELOG_WORKOS_ENT`).

Attributes named `workos.*` on users, organizations, roles, clients and identity providers keep
their names: they are data, not settings.

## D-53 Where the extension knowingly departs from those standards

The table is in `extension/README.md`. In short: the WorkOS API keeps WorkOS's wire contract
(cursors, statuses, error envelopes, objects built as ordered maps, WorkOS events instead of admin
events), because unchanged SDKs and the captures of the real service define it; the tables have
service classes over them rather than a model interface, provider, adapter and SPI each, because
nothing else consumes them; browser flows are tested with Playwright in `conformance/`, not Cypress.
The operator API follows the standards in full.

## D-54 Mail leaves after the request commits

An email used to be sent inside the request. It is now queued on the request's transaction and sent
by the background pool once the request has committed, so a request that rolls back sends nothing.
A caller that reads the mailbox straight after the call must wait for the message; test H3 now polls.

## D-55 Tests inside the extension

Besides the acceptance suite, the extension has container tests on the standard harness
(`AbstractTestBase`): the operator API (401, 403, 404, validation, admin events, isolation between
realms), the guard rails of the WorkOS API (own API key, own hostname, isolation between
environments, 501), and webhook delivery with a retry and signature check. With
`-Pintegration-tests` the changelog and a write, a keyset list and a delete run on PostgreSQL, MySQL
and MariaDB.

## D-56 Admin UI step 1: permissions from the server, team roles at bind, admin host only

Recorded while building step 1 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **The SPA's controls follow `GET /dashboard/ping`, not the token.** Keycloak evaluates the
  `dashboard-*` composites per request, and the access token carries no `<realm>-realm` roles.
  `ping` returns the caller's permission areas for that environment (`view_users`,
  `manage_realm`, …), computed by the same evaluator the routes use. The server stays the authority.
- **Team roles are maintained when an environment is bound**, not first in step 10.
  - `core/TeamRoles.sync()` runs on `PUT …/workos/environment` and when `environment-type` changes.
  - It creates the five master composites and sets the environment's `<realm>-realm` grants (UI-D3).
  - Sandbox Developer loses `manage-*` on a production environment.
- **Each environment has a stable ID** (`_providerConfig.workos.environment-id`, `environment_…`).
  It is set at bind and back-filled at start for realms bound before it existed. The new setting
  `environment-type` takes `staging` (default) or `production`.
- **Admin host only, refined.** The local Caddyfile answers 404 on environment hostnames for
  `/realms/master/…`, `/admin/master/…`, `/admin/realms/master/…` and the admin consoles. The
  dashboard module answers 404 there as well. An environment's own admin API
  (`/admin/realms/<env>/…`) stays reachable on its host, because the Phase Two admin portal and
  idp-wizard served there call it. Blocking all of `/admin/` would break them.
- **The SPA's client carries the `kc-admin-api` scope.** Keycloak 26.8 accepts admin API calls only
  from tokens whose audience is the admin API. The `kc-admin-api` client scope (with
  `oidc-admin-api-audience-mapper`) provides it, as it does for `admin-cli`. The dashboard module
  adds it when it provisions the `twerkos` client.
- **The stack's Phase Two base image is pinned by digest.** Phase Two moves the
  `phasetwo-keycloak:26.8.2` tag as it releases; by 2026-12-01 it carried keycloak-orgs 0.200 and
  newer themes, wizard and magic-link builds. `stack/Dockerfile` pins
  `sha256:c114619e…`, the build step 0 validated, and removes any bundled keycloak-orgs before
  adding 0.197.
- **The team menu reads `GET /admin/realms/master/workos/team`.** It returns the master realm's
  display name and how many users hold a `dashboard-*` role, to any team member (a Support Viewer
  may not list master users through Keycloak), and answers 403 to anyone else.
- **The look follows the owner's review of step 2.**
  - Inter, self-hosted through `@fontsource-variable/inter` (OFL), because the CSP allows no font
    host; icons from `lucide-react` (ISC).
  - A hideable navigation with the toggle next to the logo.
  - Dark grey content with near-black tables and inputs, and a purple accent of TwerkOS's own.
  - Sections with sub-pages (Authentication, Authorization) open a second column, with "Related"
    links, instead of nesting in the navigation.


## D-57 Admin UI step 3: organization policies, JIT and setup links

Recorded while building step 3 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **Automatic membership is off by default, and needs a verified email.** WorkOS turns the domain
  policy's automatic membership on when the first domain is verified. Here it stays off until a team
  member turns it on, so that existing environments keep D-14's behaviour (only SSO sign-ins create
  memberships) and the acceptance suites pass unchanged. When on, a sign-in (hosted or headless) of a
  user whose **verified** email is on an included domain creates an active membership with the
  default role; an unverified address could be anyone's.
- **D-14 is replaced by the organization's settings.**
  - SSO just-in-time provisioning (`SSO_JIT`, default on) decides whether a first sign-in through the
    organization's connection creates the membership. Off: `access_denied` with
    `organization_membership_required`. Guests (an email outside the verified domains) are refused
    with `profile_not_allowed_outside_organization` either way, as before.
  - The SSO requirement is the organization policy: `domain_sso_required` for users on a verified
    domain, `guest_sso_required` for the others, and only while the organization has a connection.
    An authorization request that names an organization starts at its connection when domain members
    must use it.
  - `workos.require_sso` is read once into both flags: when the organization's `WOS_ORG` row is made,
    and by the start-up back-fill for rows made before the columns existed. Afterwards it is
    ignored. The acceptance tests W7 and W9 now set the policy through the dashboard API.
- **Methods and MFA of the policies are stored, not yet enforced.** The domain policy's allowed
  methods and the MFA flags are enforced by the policy authenticators of step 6. Until then they are
  shown and saved only. When no methods were chosen, the policy allows every method of the
  environment, SSO only while the organization has a connection. WorkOS switches an organization to
  SSO-only when its first connection becomes active; this server does not do that by itself.
- **Setup links are reusable for 30 days and shown once.** A setup link (`WOS_PORTAL_LINK.KIND =
  'setup'`) can be followed many times until it expires or is revoked, unlike the five-minute
  one-time links of `POST /portal/generate_link`. With both features chosen, the link first asks
  which one to set up. Its token is kept encrypted only so that the IT-contact email can carry it;
  the dashboard never shows it after creation. Revoking ends the sessions of the organization's
  portal user, which every portal and wizard session of that organization runs as (D-44), so it also
  ends sessions not started from the link. The link is not revoked when setup completes (WorkOS does
  that); the portal and wizard report no completion.
- **Dashboard objects are ordered maps in WorkOS's format.** The dashboard API returns the same ordered maps as
  the WorkOS API, with dashboard fields added (`user_count`, `connections`, the policies,
  `authentication_methods`, `sign_in_count`), not Lombok representations; the README already lists
  this departure for the WorkOS API. Request bodies are read as JSON objects and validated field by
  field, so a dialog can show each error under its field.
- **The organization list filters by search only.** Search matches the name or a domain. WorkOS's
  SSO provider, SSO status and user-count filters are not built: connections are identity providers
  whose organization is a config value, which a list query cannot filter on.
- **Domains added from the dashboard are validated more strictly than through the API.** Reserved
  top-level domains (`.example`, `.test`, `.invalid`, `.localhost`, `.local`), public suffixes and
  consumer mail domains are refused with field errors (`util/DomainNames`, Guava's public-suffix
  list). The WorkOS API keeps its captured rules, so the stack's `acme.test` fixtures still work.

## D-58 Admin UI step 4: sign-ins are counted per session, events record their user

Recorded while building step 4 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **The sign-in count is kept where sessions start, not in the event listener.** Every application
  sign-in (hosted, headless, SSO, Magic Auth, passkey) ends in `core/Sessions.start`, which already
  writes `workos.last_sign_in_at`; it now also increments the user attribute
  `workos.sign-in-count`. Counting Keycloak `LOGIN` events as well would count a hosted sign-in twice,
  and headless sign-ins raise no Keycloak event. A refresh is not a sign-in. Keycloak's own logins
  that issue no application session (the account console) are not counted. Users who signed in before
  this change count from their next sign-in; "Inactive" still means no sign-in recorded at all.
- **Events record the user they are about.** `WOS_EVENT.USER_ID` (new column) holds the public user
  ID of a user object's event, or the `user_id` of a membership, session or other object's event, so
  the user page lists a user's events with one indexed query. Events written before the column have
  none and do not appear there.
- **User creation moved into `core/Users.create`**, unchanged, so the dashboard and
  `POST /user_management/users` share it. The dashboard creates users unverified, as WorkOS's
  dashboard does, and puts the API's errors under the dialog's fields (`email`, `password`,
  `external_id`).
- **"Send password reset email" emits no WorkOS event**, as the WorkOS API's password reset does not
  here (`password_reset.created` is in the event catalogue but the extension has never emitted it).
- **Deleting an authentication method** covers passkeys and authenticator apps. A password is marked
  compromised (Keycloak's `UPDATE_PASSWORD` required action plus `workos.password-compromised-at`),
  never deleted; linked identities are shown only.
- **Steps 3 and 4 share one commit**: the step 4 work was built on the uncommitted step 3 tree and
  the shared files (`Users`, `UserViews`, `DashboardUsers`, `DashboardInvitations`, the OpenAPI file)
  could not be split without guesswork. Both steps' tests and the regression ran on the combined code.

## D-59 Admin UI step 5: role priority, the default role and role deletion (supersedes D-34's priority and deletion rules)

Recorded while building step 5 of [admin-ui/build-plan.md](admin-ui/build-plan.md). D-34's model of
roles stands (realm roles with `workos.*` attributes, mirrored into every organization); these rules
replace its fixed priority and its "an environment role cannot be deleted".

- **Priority can be reordered.** The environment's list is kept on the realm roles (attribute
  `workos.priority`, 0 highest), written by `PUT /dashboard/roles-priority` with every environment
  role once. Until it is first saved, D-34's order applies (oldest first, the default role last), so
  existing environments behave as before. An organization can have its own list
  (`WOS_ORG.ROLE_PRIORITY`, changelog `jpa-changelog-workos-20261203.xml`) over the environment roles
  and its own roles; without one, its own roles rank just above the default role. The membership's
  `role` and the token's `role` are the first held role by the list that applies (`Roles.order`, unit
  tested); `roles` and the permission union are unchanged.
- **Set as default** writes the existing `default-role` setting.
- **Deleting an environment role** (dashboard only; the WorkOS API stays 501, as WorkOS has no such
  route) moves members who held only that role to the default role, reports each changed membership
  (`organization_membership.updated`), removes the role and its mirrors in one transaction, and emits
  `role.deleted`. The default role cannot be deleted (400 `default_role`). The mirrors are deleted in
  one statement: an environment role is mirrored into every organization.
- **Deleting a custom role** from the dashboard moves its holders the same way, where the WorkOS API's
  `deleteOrganizationRole` refuses a role with holders (409, as captured); the API keeps that rule.
- **Turning multiple roles off** keeps each membership's highest-priority role and reports every
  membership it changes.
- **Not built:** group-to-role mapping (P2) — the resolver is unit-tested for when it comes.

## D-60 Admin UI step 6: the extension owns the sign-in flows; how the authenticators decide

Recorded while building step 6 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **Binding an environment builds its flows** (UI-D7): `workos browser` as the stack's setup built it
  (email step with home IdP discovery, then a password, a passkey or an emailed code, the conditional
  OTP step) plus `ext-workos-policy-gate` after the email step and `ext-workos-policy-check` last; and
  `workos registration`, a copy of Keycloak's with `ext-workos-signup-gate` first and the form action
  `ext-workos-signup-gate-form` in its form. An existing flow is repaired, not rebuilt.
  `stack/setup/setup.mjs` now leaves the flow to the extension and keeps its own code only for an
  extension that does not build it.
- **The sign-up gate has two parts.** The authenticator refuses a registration with sign-up off unless
  the sign-in comes from the hosted bridge accepting a pending invitation; the form action then
  refuses any address but the invited one, so an invitation cannot be used to register someone else.
- **Keycloak 26.8 asks an invitee for the password after the email is verified** (realm
  `verifyEmail`): the registration form has no password field. Unchanged here.
- **The policy check decides after use.** A method the domain policy does not allow is refused once
  used (`policy_method_not_allowed`); the gate's `workosAllowedMethods` form attribute lives only for
  the request that renders the email step, so Keycloak's own theme still lists every method. The
  branded theme (step 8) can hide them; until then the refusal is the enforcement (implementation
  spec §4.4 *differs*).
- **MFA:** Off and Optional leave the flow as it is (D-27: an enrolled user is still challenged);
  Required, a domain policy's MFA or the organization policy's MFA (for the organization named in the
  bridge request) add `CONFIGURE_TOTP` for a password or emailed-code sign-in of a user without an
  authenticator app. A passkey sign-in satisfies MFA.
- **Password policies** are two `PasswordPolicyProvider`s: `workos-zxcvbn(n)` (zxcvbn4j 1.9.0, MIT,
  bundled and relocated in the provider JAR) and `workos-pwned` (Have I Been Pwned range API,
  five-character prefix, two-second timeout, fails open with a warning; base URL
  `KC_SPI_PASSWORD_POLICY_WORKOS_PWNED_PWNED_URL`). The dashboard's settings map to the policy string
  and keep every rule they do not manage.
- **Providers** are Keycloak identity providers with the WorkOS slug as alias, `syncMode FORCE`, and
  write-only secrets (`********`). Saving Apple replaces an Apple provider made with generic OIDC by the
  `apple` provider of the Phase Two image. Sign-in with Apple's client secret is the private key.
- **Two more internal Keycloak APIs** (`// KC 26.8:` comments): `AuthenticationProcessor.getClientData`
  for the gate's redirect to a connection, as Keycloak's IdP redirector builds it, and
  `AuthenticationManagementResource.copyFlow` for the registration flow.
- **The browser-level checks are Playwright tests** (`admin-ui/e2e/authentication.spec.ts`, on env-c,
  whose plain-HTTP localhost origin allows WebAuthn): the container image of the extension's tests has
  neither Phase Two's home IdP discovery nor its emailed-code authenticator, so the flows cannot run
  there. The container tests cover the settings API and the flow structure.

## D-61 Admin UI step 7: applications, redirect rules, per-application sessions, API keys

Recorded while building step 7 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **Redirect and sign-out URIs follow UI-D10** (`util/RedirectRules`, unit-tested with WorkOS's
  examples and the attack cases): production takes only `https` (and `http://127.0.0.1`/`[::1]`);
  a wildcard is one `*` in the left-most label, not on a public suffix, matching `[A-Za-z0-9_-]+`
  within that label; a port wildcard only on loopback. Matching parses the host from the authority
  (Java's URI has no host for labels with `_`) and refuses any userinfo. The setting
  `redirects.wildcards` defaults to on in staging and off in production; it is checked when URIs are
  saved (`wildcard_disabled`) and again at every sign-in, so a wildcard saved in staging stops
  matching when the environment becomes production. Keycloak's own redirect URIs stay exact (the
  bridge callback).
- **Defaults** are client attributes (`workos.redirect_uri_default`,
  `workos.logout_redirect_uri_default`); without one, the first URI without a wildcard is the
  default.
- **Per-application sessions** are Keycloak's client attributes `access.token.lifespan`,
  `client.session.max.lifespan` and `client.session.idle.timeout` (seconds), which the extension's
  issuer now reads before the environment's settings. The inactivity timeout is enforced at refresh
  against `WOS_SESSION.LAST_REFRESHED_AT` (changelog `jpa-changelog-workos-20261204.xml`), measured
  from the session's start before its first refresh.
- **CORS origins** are the client's web origins: exact origins only (no wildcards), checked like
  redirect URIs.
- **The application's own pages** (`workos.signup_url`, `workos.invitation_url`,
  `workos.password_reset_url`) override the environment's `invitation-url` and `password-reset-url`
  for the default application's links. The sign-up URL is stored and shown; the hosted sign-up page
  is still used by the bridge (there is no WorkOS API that redirects to it).
- **The default application is pinned** (`default-client-id`) when the dashboard creates another
  application, so that a new client ID that sorts first never becomes the default. It cannot be
  deleted (400 `default_application`); deleting another needs `DELETE APPLICATION`.
- **API keys** gain an expiry ("Immediately" sets it to now, which revokes the key), the last use
  (written at most once a minute), the creating team member and an application; the last four
  characters are stored at creation for the masked display. Keys keep the `sk_test_` prefix in both
  environment types, as before.

## D-62 Admin UI step 8: branding

Recorded while building step 8 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **Images are URLs of the environment's asset store**, not data URIs as in Auth.it: `WOS_ASSET`
  (changelog `jpa-changelog-workos-20261205.xml`; the bytes column is `BYTEA` on PostgreSQL and
  CockroachDB, `LONGBLOB` on MySQL and MariaDB, `BLOB` elsewhere), served publicly at
  `/realms/<realm>/workos/assets/<id>` with an immutable cache and a CSP of `default-src 'none';
  sandbox`. The stored URL is host-relative, so it works on every hostname the realm answers on.
  Limits: logo and logo icon 400 KB, PNG, JPEG or SVG, at least 160 px high, the icon square; favicon
  100 KB. SVGs are sanitised (`util/SvgSanitizer`: no scripts, event handlers, `foreignObject` or
  external references).
- **The email logo comes from the asset store** (`EmailAttachment` reads the asset by its URL; data
  URIs are still accepted). Auth.it's `EmailAttachment` added the inline part to the sender's
  `multipart/alternative` without a Content-Type, where some clients would show it instead of the
  HTML. Here the HTML and the inline parts go into a `multipart/related` part, and the part has its
  type.
- **Email providers are selected in the stack**, as Auth.it does: `workos-email` (the extension's
  subclass of Phase Two's `freemarker-plus-mustache`, which adds the email toggles and the preview),
  `ext-email-override`, `ext-email-attribute`, `ext-email-attachment`. The extension's container
  tests select the same ones.
- **The email theme** of an environment is set to `twerkos` with the login theme when the theme is
  installed (`Branding.useTheme`, on bind and on save).
- **Copy from environment** copies colours, fonts, radius, appearance, page settings and custom CSS,
  not images (they belong to the other environment's asset store); nothing is saved until Save.
- **Reset** removes the branding JSON and the derived keys and keeps the sign-up flag
  (`signupEnabled`), which belongs to the sign-up setting. Uploaded images stay in the store.
- **The editor's preview is a mock** built from the theme's `data-element` names and defaults; fonts
  outside the system stacks are loaded from Google Fonts in the preview as on the sign-in page. The
  Split layout and the last-used sign-in badge are not offered.
- **Identity-provider buttons are labelled** "Sign in with <provider>" with the icon, one per row.
  Auth.it showed icons only on the username page, and the hosted page offered "Sign in with Google"
  before the theme changed (conformance P2).
- **The editor opens once the saved branding has loaded**, so an edit is never overwritten by the
  load; field errors without a control of their own are listed in the error toast.
- **The display name is the realm display name** (implementation spec §6), which is also the
  environment's name in the admin UI's switcher; see [needs-owner.md](needs-owner.md) §10.

## D-63 Environments have their own name (needs-owner §10)

Decided by the owner on 2026-12-01; built before step 9 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **The realm attribute `_providerConfig.workos.environment-name`** is the environment's name in the
  admin UI (switcher, environment list, `ping`). `EnvironmentSummaries` reads it and falls back to the
  realm name.
- **Written when the environment is created or renamed**: `PUT /admin/realms/{realm}/workos/environment`
  takes an optional `name` (trimmed, 1–64 characters). Without one, a realm bound for the first time is
  named after its display name, or its realm name.
- **Back-filled** on `PostMigrationEvent`, with the environment IDs: a bound realm without the attribute
  takes its current display name, once (`Environment.ensureName`, idempotent).
- **The branding display name** still writes the realm `displayName`, which brands the sign-in pages,
  emails, the Admin Portal and the wizard, and no longer renames the environment. This supersedes the
  last line of D-62.
- The implementation spec's UI-D4 return format `{id, name, type, realm, hostname}` is unchanged; only
  the source of `name` moved.

## D-64 Admin UI step 9: emails, events, webhooks, Admin Portal settings, Domains, SSO connections

Recorded while building step 9 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **An email switched off is decided when it is asked for.** `core/Emails` checks the toggle before it
  queues the after-commit send; `workos-email` checks again at send time for Keycloak's and
  keycloak-magic-link's own emails. A toggle changed between the two no longer changes an email
  already decided. The WorkOS event is emitted either way.
- **SMTP only**, as the spec says: one provider card. The SMTP password is write-only (`********`
  keeps it). The test email is Keycloak's own, sent synchronously to the signed-in team member so that
  the server's refusal is shown (502 `smtp_failed`). Without an SMTP server the environment sends no
  email (unchanged), and the card says so; there is no "installation default".
- **Retention.** The event log keeps 30 days, as before and as the WorkOS Events API does; the spec's
  90-day `events.retention-days` setting is not added. Finished webhook deliveries are now kept 30 days
  (was 7), matching WorkOS's "past 30 days" delivery log.
- **Delivery states** are derived from the outbox: `pending` with no attempt is Scheduled, `pending`
  after a failed attempt is In Progress (a retry is scheduled), then Delivered, Failed or Canceled
  (endpoint disabled or deleted). Each delivery keeps the first 4 KB of the answer
  (`RESPONSE_BODY`), its event name, and for a test delivery its own payload (`IS_TEST`, `PAYLOAD`);
  changelog `jpa-changelog-workos-20261206.xml`.
- **Test events** are a synthetic sample per event type the server produces (45 types), with the
  keys of the event's `data` schema in `@workos/openapi-spec`. IDs are replaced at every send. They are deliveries only: they are not in the event log.
- **Resend** makes a new delivery of the same event (or test payload); it is refused (409
  `endpoint_disabled`) for a disabled endpoint, as is a test event.
- **The signing secret** is masked to its last four characters in every dashboard response and
  revealed by `POST …/secret/reveal` (manage-realm), which records an admin event naming the
  endpoint, never the secret. The WorkOS API's own webhook endpoints still return the secret, as
  WorkOS does.
- **Export** is CSV (the data column as JSON; a leading `=+-@` is prefixed with `'` against formula
  injection) or JSON lines, at most 10,000 events.
- **Admin Portal settings** are stored and shown with "Not yet used by the setup pages on this
  server"; the return and success URLs are a change in the Phase Two repositories (owner decision
  §11.7), not made here. URLs must be `https` in production, `http` or `https` in staging.
- **SSO connection page.** State is Active only when the provider is enabled and configured (SAML: SSO
  URL and certificate; OIDC: issuer or endpoints and a client ID). The organization page now lists
  disabled connections too. Edit configuration fetches metadata and discovery documents (1 MB, 10 s,
  no redirects) and parses them with Keycloak's identity-provider factory (`parseConfig`), as Keycloak's
  "Import from URL" does; `http` is accepted only in staging. Private key JWT refuses an HMAC
  algorithm. The attribute mapping is read-only (P2) and shows the IdP's attribute-importer mappers or
  WorkOS's defaults. The Sessions tab is P2 and not shown.
- **Configure manually** stores the picked provider and protocol on the one-time portal link
  (`WOS_PORTAL_LINK.PROVIDER`, `PROTOCOL`); `Portal.launch` then targets
  `/wizard/wizard/<provider>/<protocol>?org_id=<Phase Two organization>`. The providers offered are
  idp-wizard 0.63's enterprise SSO wizards (`Connections.WIZARD_PROVIDERS`, read from the JAR), not
  WorkOS's list.
- **Domains** shows the environment hostname for AuthKit and the Authentication API, the realm's
  `/portal` for the Admin Portal, and the SMTP `from` domain for Email; custom domains stay an operator
  task.

## D-65 Admin UI step 10: team, Activity Log, environment creation

Recorded while building step 10 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **Team routes** live on the admin realm: `GET team` (the existing summary, now with the caller's
  role, `can_manage` and `can_create_environments`), `team/members`, `team/settings`,
  `team/activity`, and `POST environments`. Members need master `view-users` to be listed and
  master `manage-users` to change (implementation spec §2.2); every route also needs a team role.
- **Invitations** are master users with `UPDATE_PASSWORD` and `VERIFY_EMAIL`, sent Keycloak's
  execute-actions email (the admin API's own mechanism, built with `ExecuteActionsActionToken`,
  a `// KC 26.8:` site) after the request commits; the link leads back to the admin UI and lasts 7
  days. A member is Invited until the actions are done, Expired after 7 days; Resend issues a new
  link. An address of a master user without a team role is given the role, without an email.
- **At least one Admin** that has accepted remains: changing the last one's role or revoking them is
  409 `last_admin`. Invited Admins do not count, since they cannot sign in yet.
- **Revoke access** needs the member's email typed; it removes the team role and ends their sessions,
  so their token stops working at once. The master user stays (Keycloak's own record), unless the
  invitation was never accepted, in which case it is deleted.
- **Reset MFA** removes the member's OTP credentials.
- **Team settings**: the team name is the master realm display name; the Admin Portal support email
  is written to every environment whose settings the caller manages. Both need master
  `manage-users` (the Admin role), not master `manage-realm`, which no team role holds.
- **Account** (dashboard spec §15) shows the profile and links to Keycloak's account console of the
  master realm for the name, password and MFA, instead of reimplementing them.
- **The Activity Log** is Keycloak's admin events of the master realm and of every environment the
  caller may view events of, newest first, merged; the cursor is the time of the last entry. Each
  entry carries the actor (resolved from the admin event's auth details), the source (Dashboard UI
  when the client is `twerkos`, the Keycloak admin console, or API) and the representation. The SPA
  names entries with a table (`pages/team/activity.ts`): WorkOS's observed names where one exists,
  names of the same form for the others, `keycloak.<operation>_<type>` for Keycloak's own. Export is
  the loaded entries as JSON. Team sign-ins (`user.login_succeeded`) are not admin events and are not
  listed.
- **Admin events** are turned on (with details, 90 days) when an environment is bound or created, and
  on the master realm when team roles are synced; Admin gains master `view-events` and `view-realm`
  to read master's. Environments bound before step 10 get both at start-up (`PostMigrationEvent`,
  idempotent).
- **Environment creation** uses Keycloak's `RealmManager.importRealm` (a `// KC 26.8:` site: the admin
  API's realm import), then binds the realm (ID, name, type, hostname, team roles, flows, default role,
  themes). The realm name defaults to the name in lower case with dashes; the origin to
  `https://<hostname>`. It needs master `create-realm` (Admin). DNS and the proxy stay the operator's.
- **The stack's master realm** sends mail through Mailpit, for invitations (`stack/setup/setup.mjs`).

## D-66 Admin UI step 11 (P2): the items built

Recorded while building step 11 of [admin-ui/build-plan.md](admin-ui/build-plan.md).

- **Impersonation** follows implementation spec §4.6 with one mechanism added: the code is handed
  over through the application's own authorize request. The dashboard makes a one-time ticket (hashed,
  5 minutes, bound to the default application, `WOS_IMPERSONATION`); its link on the environment host
  sets the HttpOnly cookie `workos_impersonation` and redirects to the Initiate login URI; the hosted
  authorize then issues the code for the user (PKCE and the redirect URI checked as usual) and clears
  the cookie. The session ends after at most 60 minutes, its `authentication_method` is
  `Impersonation`, and only it carries `impersonator` (`{email, reason}`) and the token's
  `act: {sub: <team member's email>, reason}`. It needs the setting on, Keycloak's `impersonation`
  role (now in the Admin team role) and the Initiate login URI. `session.created` carries the
  impersonator.
- **JWT templates** are a Liquid subset (`{{ path || 'default' }}` only, no filters or tags) over
  `user`, `organization`, `organization_membership` and `application`, validated when saved; a string
  that is one expression keeps the value's type. The token's own claims and WorkOS's (`sub`, `org_id`,
  `role`, `roles`, `permissions`, `act`, …) cannot be set. A template that fails at sign-in adds nothing
  and is logged.
- **Provider routing**: `provider=<Name>OAuth` is looked up in the provider table, so GitLab and
  LinkedIn route too when configured (they returned "not configured" before). Saving a provider writes
  `workos.connection_type`, so its sign-ins report the WorkOS method.
- **Emails → Events** records `not_sent` for an email type switched off, besides `submitted` and
  `failed`.
- **Analytics** counts the application sessions (`WOS_SESSION`), not Keycloak's login events, which
  environments do not store by default; a user is new in a period when their account was created in it.
  Up to 100,000 sign-ins are read.
- **The connection's Sessions tab** lists the sessions whose identity provider is the connection, and
  Keycloak's broker error events when the environment stores events; it does not turn event storage
  on.
- **Search** returns at most five of each kind, and only kinds the caller may read.

## D-67 One Docker image on Phase Two's image; keycloak-orgs as that image ships it

The owner asked for a single image on `quay.io/phasetwo/phasetwo-keycloak`, using the keycloak-orgs it
includes, with defaults that need no overrides ([docker.md](../docs/docker.md)).

- **Versions.** The base is `phasetwo-keycloak:26.8.2` pinned by digest (the build of 2026-11-26):
  keycloak-orgs 0.200, keycloak-events 0.70, keycloak-magic-link 0.95, keycloak-themes 0.97,
  phasetwo-idp-wizard 0.65, phasetwo-admin-portal 0.66. The extension now compiles and tests against
  keycloak-orgs 0.200, keycloak-themes 0.97 and keycloak-events 0.70. The development stack uses the
  same base, so `stack/keycloak-orgs-0.197.jar` and its download in `bin/poc up` are gone. Between
  0.197 and 0.200 keycloak-orgs adds an authenticator and a changelog; the two internal sites this
  extension uses (`PortalLinkActionToken`, `OrganizationAdminAuth.DEFAULT_ORG_ROLES`) are unchanged.
- **Built from source.** The `Dockerfile` builds the extension, the admin UI and the sign-in theme in
  a Maven + Node stage, so trying it needs Docker only. The tests are not run in the image build.
- **Defaults** (superseded by D-68: the image holds no demo defaults). Plain HTTP on 8080, any
  hostname, H2 (`dev-file`), the email providers the stack selects, `admin` / `admin`.
- **First-start environment** (`core/Seed`): replaced by environment templates (D-68).
- **Hostnames.** An environment answers only on its own hostname, and the admin UI only on a hostname
  no environment uses. Without a proxy and DNS, the image binds the environment to `127.0.0.1` and
  leaves `localhost` to the admin UI; both are settings.
- **keycloak-orgs 0.200's first-broker-login check** (`ext-auth-org-domain-fbl-verifier`,
  GHSA-gvcc-4vw2-6wvr) refuses an organization connection's first sign-in of an out-of-domain email
  with Keycloak's error page, so the application no longer got WorkOS's `access_denied` /
  `profile_not_allowed_outside_organization` (acceptance test N-P failed). The extension adds
  `ext-workos-sso-domain-gate` as the first execution of an environment's first broker login flow
  (`core/Flows.ensureSsoDomainGate`, on binding and at start for existing environments). It refuses
  the same sign-ins (the organization's verified domains, as the hosted bridge checked them before)
  with the OAuth error response the bridge relays, before any account exists. keycloak-orgs's check
  stays, unchanged, after it. The standalone SSO API is affected too: needs-owner §14.
- **Not in the image.** The proxy rule of the development stack that keeps the master realm off the
  environment hostnames: the master realm answers on every hostname. docker.md says so.

## D-68 The image is for production; the demo is a template

The owner asked for one image that serves both a demo and production, with nothing in it that a
production deployment would have to clear out, and a first-time-user guide ([quickstart.md](../docs/quickstart.md))
that can also be handed to a coding agent.

- **The image** holds only TwerkOS's own settings (`docker/keycloak.conf`: Keycloak organizations off,
  health, the email providers). It holds no admin account, environment, HTTP-only mode or hostname
  policy. The default command is `start --optimized`, pre-built for Postgres. The demo runs
  `start-dev` (H2, HTTP) and passes the bootstrap admin on the command line.
- **Environment templates** (`core/Templates`) replace D-67's built-in seed. JSON files in
  `<kc.home.dir>/data/twerkos-import` (setting `template-dir`) are applied at start, each once per
  database (master attribute `_providerConfig.workos.template.<file>`), in one transaction per file.
  An environment whose realm exists is skipped. A template creates environments through the admin
  UI's path (`Environments.create`), with roles, applications (fixed client IDs allowed), API keys
  (fixed values allowed, `sk_test_` and 32+ characters), plain OIDC clients, organizations
  (verified domains) and users with memberships, through the same `core/` services as the API; then
  team members. Strings take `${VAR}` and `${VAR:-default}`. A Keycloak realm export
  (`--import-realm`) was not used: it carries no WorkOS data and skips the environment binding (flows,
  IDs, team roles). The image ships no template; the demo's is `demo/templates/demo.json`, with public
  passwords and a public API key, and says so.
- **Demo hostnames.** Staging and Production answer on `staging.localhost` and
  `production.localhost` (RFC 6761: browsers, curl and Node on macOS and most Linux resolve them to
  loopback); the admin UI stays on `localhost`. The quickstart gives the `/etc/hosts` line for systems
  that do not.
- **An empty production server.** The bootstrap admin is not a team member, so the admin UI said "You
  have no environments" with no way forward. The team summary now answers a non-member with
  `role: null` (it was 403), and the admin UI offers "Create your first environment" to a caller who
  may create realms. Creating an environment while the team has no member makes the creator its
  first Admin; once the team has a member, it grants nothing (`FirstRunTest`).
- **The first environment shown** is the last one used, else the first staging environment (it was
  the first by name, which put Production first).
- **Demo apps.** `demo/oidc-app/server.mjs` is a dependency-free OIDC client of Keycloak's standard
  flow (code + PKCE, ID token signature, issuer, audience and nonce checked). The AuthKit app is
  WorkOS's Next.js example from `apps/fetch-example-app.sh`, unchanged but for its SDK pins.

---

# Migration from WorkOS (D-69 onward)

Decisions taken while building [migration-implementation-plan.md](migration-implementation-plan.md).
Live WorkOS behaviour cited was observed on 6 December 2026 against a disposable development
environment; the trimmed, redacted captures are in `captures/migration/`, made by the probes in
`../stack/scripts/workos-live/`.

## D-69 keycloak-bcrypt 1.8.0 for imported bcrypt hashes (Phase 0.1, 0.2)

- **The jar.** keycloak-bcrypt 1.8.0 (Apache-2.0) is not on Maven Central. Its release jar has
  SHA-256 `d7ec1c1d…cfb244`, and `gh attestation verify --repo leroyguillaume/keycloak-bcrypt`
  confirms it was built by the project's release workflow from tag `v1.8.0`. Verification also
  works offline from the release's own sigstore bundle (`--bundle keycloak-bcrypt-1.8.0.jar.sigstore.json`)
  with no GitHub login, which is how the Docker build checks it.
- **Tests.** `download-maven-plugin` fetches the jar into `target/test-providers/` with that digest
  pinned (`pom.xml`), cached in the local Maven repository; `AbstractTestBase` loads every jar
  there. A build tool, not an image dependency.
- **0.1, observed** (`BcryptImportTest`): a `$2b$10$` hash imported as a `password` credential with
  `credentialData {"hashIterations":10,"algorithm":"bcrypt"}` signs in through the headless password
  grant on a realm left on Keycloak's default algorithm. Keycloak picks the hash provider by the
  credential's own algorithm (`PasswordCredentialProvider.isValid`, KC 26.8.2) and, after the
  sign-in commits, rehashes it in its own transaction to the realm default (argon2). The rehash keeps
  the credential's `createdDate`. Wrong passwords are refused before and after.
- **0.2, observed.** No password policy runs at sign-in or on the rehash (`refreshPassword` encodes
  directly), so `maxLength(72)` never blocks a sign-in. bcrypt reads 72 bytes: an 80-byte password's
  hash also accepts its first 72 bytes. WorkOS itself refuses passwords over 72 characters
  (`password_too_long`, `captures/migration/long-passwords.json`), so no WorkOS-made hash comes from
  a longer password.

## D-70 WorkOS API behaviour the importer and the sync rely on (observed live)

`captures/migration/lists.json`, `events.json`. Where this differs from the plan, the plan changes.

- **Lists** default to newest first. `list_metadata.after` is the last ID of the page. `limit` above
  100 is a 422. **The importer pages with `order=asc`**, so objects created during the import land
  on later pages rather than before the cursor.
- **Organization memberships** cannot be listed for the whole environment (400
  `missing_user_id_or_organization_id`), and without `statuses` only `active` ones are returned.
  **The memberships step lists per organization with `statuses=active,inactive,pending`** (plan §6.3
  listed an environment-wide call, which would also have lost every inactive membership).
- **Roles.** `GET /authorization/roles` is not paginated (no `list_metadata`, `limit` ignored) and
  returns every environment role. Organization roles are at
  `GET /authorization/organizations/{id}/roles` (`/organizations/{id}/roles` also answers; the
  emulator serves only the first). Each list includes the environment roles; organization roles are
  `type: OrganizationRole`.
- **Webhook endpoints** return their signing `secret` on list. **Imported endpoints keep their
  WorkOS secret**, so receivers need no new secret (plan §6.3 said "new secrets"; O-2's "disabled
  until cutover" stands).
- **Invitations** create a WorkOS user (unverified) for the invited email, with its own
  `user.created` event. The importer imports that user like any other.
- **Connections.** `GET /connections/{id}` returns no IdP configuration, as the analysis said. The
  certificate reads (`saml_idp_signing_certs`, `saml_sp_signing_cert`, `saml_sp_encryption_certs`)
  answer 404 "part of the Connections API migration capabilities, which are not enabled for your
  environment" until WorkOS support enables them. The importer treats that 404 as "not available"
  and relies on the connection file (needs-owner).
- **IT contacts**: `GET /organizations/{id}/it_contacts` exists and lists `{id, email}`.
- **Identities**: `GET /user_management/users/{id}/identities` returns a bare JSON array.
- **Errors**: 404 `entity_not_found` with `entity_id`; a wrong key is 401 `{"message":"Unauthorized"}`.
- **Rate limits** are published per response: `x-ratelimit-limit: 3000, 4500;w=60, 3000;w=1` for
  users, 1500/s for organizations, 750/s for events. A 429 with `Retry-After` was not provoked; the
  client honours `Retry-After` as documented (assumed, not observed).
- **Events API.** `events` is required (400 `invalid_events_request`); `after` and `range_start`
  cannot be combined (400); `range_start` older than 90 days is refused (400
  `invalid_date_range_exception`); results are oldest first; `list_metadata.after` is the last event
  ID; `after=<newest>` returns an empty page with `after: null`, so **the cursor stays at the last
  applied event when a page is empty**. Event payloads carry the whole object (`data`) and
  `context.client_id`.
- **Events are created asynchronously**, 0.7 to 3.5 s after the write, and not in write order
  (an organization role created after a domain had the earlier event). An `after`-only cursor could
  skip an event that becomes visible after a later one. **The sync also rescans** the last two
  minutes with `range_start` once a minute and applies any event ID it has not recorded; handlers
  re-read the object, so a late, older event is harmless. Deleting an organization emits
  `organization_membership.deleted` and `organization.deleted` but no `organization_domain.deleted`.

## D-71 The WorkOS password fallback: what counts as a correct password

`captures/migration/authenticate.json`. A wrong password is `invalid_credentials` (400) in every
state observed: unverified email, several organizations, an enrolled factor, no password set, and an
unknown email. `email_verification_required` and `organization_selection_required` (403) are
returned only after the password check, so they **prove the password**. `mfa_challenge` and
`mfa_enrollment` were not observable (MFA is off in the development environment); WorkOS documents
them as second-factor steps after the first factor, so they also count, **assumed**. `sso_required`
does **not** count: whether WorkOS checks the password before answering it was not observed, and a
user who must sign in with SSO needs no password on TwerkOS either (plan §7 Phase 4 counted it).

The fallback covers every imported user, with or without an imported hash (plan §6.5 flagged only
users without one, which leaves out the very case it names: a password changed on WorkOS after the
export). It stops for a user once TwerkOS sets their password (the stored credential is newer than
the import), so a reset on TwerkOS can never be undone by the old WorkOS password.

## D-72 Legacy SAML ACS: subclass the endpoint's binding, call the broker endpoint directly

Phase 0.4 and 0.5, answered from the Keycloak 26.8.2 source; confirmed at run time by Phase 5's
tests. `DestinationValidator` has a private constructor (keycloak-saml-core), so the plan's
validator subclass cannot exist. Keycloak compares the response `Destination` with the expected
broker URL in one place for a POSTed response (`SAMLEndpoint.Binding.handleSamlResponse`). The
`workos-saml` endpoint subclasses `SAMLEndpoint` and its `PostBinding`, and overrides that one
method with Keycloak's own body, accepting either the broker URL or the IdP's `legacyAcsUrl`. The
signature, `InResponseTo`, conditions, audience and recipient checks are Keycloak's, unchanged
(the recipient is compared with the response's own `Destination`).

No internal forward: `/sso/saml/acs/{key}` is a JAX-RS resource that finds the IdP by its external
key and calls `new IdentityBrokerService(session).getEndpoint(alias)`, then the endpoint's
`postBinding`, with the form parameters it received. The request URL Keycloak sees is the legacy
one, which is what the check above wants.

## D-73 The emulator is faithful enough for the rehearsal (Phase 0.6)

`@workos/emulate` 0.20.0 answered the three live probes with the same status codes and fields for
lists, pagination and cursors, membership statuses (active only by default), invitation-created
users, webhook secrets, the Events API's `events`/`after`/`range_start` rules and ordering, and the
password grant's codes. It differs from the live account in: `limit` over 100 accepted; no 90-day
`range_start` check; `client_secret` not checked on `authenticate`; events created synchronously
and in write order; `organization_domain.deleted` emitted on organization delete; `GET
/authorization/roles?limit=1` returns an empty list; no `/organizations/{id}/roles` alias; no
certificate endpoints. The rehearsal (§10) uses the emulator; the container tests use
`support/WorkOSStub`, which follows the live behaviour where the two differ.

## D-74 Host bindings reload after the binding commits

`PUT environment` reloaded the host map inside its own request, in a separate transaction that could
not see the uncommitted hostname; the map caught up on the 15 s timer (2 s in tests). The first
WorkOS call after binding could answer 404. The reload now runs after the commit, on the request
thread (`HostRealmResolver.reloadAfterCommit`), and hostname aliases (Phase 1) use the same call.

## D-75 The legacy SSO URLs hand the browser to the broker endpoint (replaces D-72's direct call)

Building Phase 5 showed that D-72's in-process call to `IdentityBrokerService.getEndpoint` cannot
work for a real browser: Keycloak scopes its authentication-session cookie to `/realms/{realm}/` on
the environment's frontend host, so a browser never sends it with a POST to `/sso/saml/acs/{key}`,
and the broker would find no sign-in in progress. Instead:

- `POST /sso/saml/acs/{key}` answers an auto-submitting form (as Keycloak's own SAML pages do,
  with a CSP that allows posting only to the environment's origin) that re-posts `SAMLResponse` and
  `RelayState` to `/realms/{realm}/broker/{alias}/endpoint` on the environment's host.
- `GET /sso/oidc/callback/{key}` redirects there with its query; the token request names the legacy
  redirect URI (`WorkOSOidcIdentityProvider.LegacyEndpoint`).
- The `workos-saml` endpoint accepts a `Destination` equal to the broker URL **or** the provider's
  `legacyAcsUrl` (D-72's override of `handleSamlResponse`, unchanged). The response's signature and
  every other check are Keycloak's.
- No Keycloak-internal call is needed for routing; the one internal site left is the copied
  `handleSamlResponse` (marked `// KC 26.8:`).

Observed in `SamlLegacyAcsTest`: a response signed by the IdP and addressed to the legacy URL passes
the destination and signature checks (and stops, being unsolicited, at Keycloak's generic broker
error); one addressed elsewhere is refused "Invalid Request"; one signed by another key is refused
"Invalid signature". The AuthnRequest naming the legacy URL is checked in the rehearsal (§10), where
a Keycloak realm acts as the IdP and refuses any ACS URL it has not registered.

## D-76 What the import changed from the plan while being built

- **Steps.** `roles` reads permissions (paged) then every environment role; there is no separate
  `domains` step (domains come with their organization, with their IDs and states); memberships and
  organization roles are read per imported organization (D-70); `identities` reads per imported user.
- **One transaction per object**, not per page (plan Phase 2.4). A Keycloak model error marks the
  whole transaction for rollback, so one bad object would have undone its page. Each object is
  written in its own transaction; the cursor and the step's counts commit after the page. A crash
  mid-page re-reads that page and skips what is already there by its source hash, so nothing is lost
  or written twice.
- **IDs kept for more than the plan said:** invitations keep their ID and their **token** (WorkOS
  lists it), so links already sent keep working once DNS moves (the plan said new IDs and tokens);
  webhook endpoints keep their ID and secret (D-70). Organization domains keep their IDs.
- **Pending memberships** are not members in TwerkOS (D-31): the membership is recorded as a note,
  and the organization's invitation for that user takes the membership's ID, so
  `GET /user_management/organization_memberships/{om_…}` still answers `pending`.
- **IT contacts**: TwerkOS kept none (its IT contact dialog only emails a setup link); imported
  contacts go in the organization attribute `workos.it_contacts`, read by the SSO tracker.
- **Users without a hash** are not flagged as notes (every user would be a note); they carry the
  fallback mark (`workos.password_pending`, D-71).
- **The connection file** gains `idp_certificate` (for an IdP without a metadata document) and
  `encrypts_assertions` (marks the connection blocked when no encryption key pair is given). Entries
  are kept encrypted (`WOS_MIGRATION_CONNECTION.CONFIG_ENC`) until their connection is imported,
  then applied and removed.
- **Password CSV upload** takes the CSV as the request body (`text/csv`), not multipart: the admin UI
  sends the file's contents; it is read as a stream and never written to disk.
- **The operator API** mounts the admin UI's class (`DashboardMigration`) at
  `/admin/realms/{realm}/workos/migration`, with the same permission check (O-7), so the two cannot
  drift; its errors use the admin UI's `{code, message}` body.
- **The WorkOS base URL is server-wide** (`migration-base-url`), never per environment: an operator
  who could point it elsewhere could collect users' passwords through the fallback.

## D-77 The WorkOS password fallback runs from the import, and asks the local hash first

- It runs while the migration is importing, syncing, paused or failed, and after cutover until
  `FALLBACK_UNTIL` (plan Phase 4 said only until `FALLBACK_UNTIL`, which is unset before cutover, and
  the rehearsal signs in with it before cutover).
- Keycloak does not define the order of credential validators (Phase 0.3). The fallback first checks
  the user's stored password itself, so a password the local hash accepts is never sent to WorkOS.
- A right WorkOS password that this environment's policy would refuse (it was accepted on WorkOS) is
  stored under the realm's hash algorithm anyway; the policy applies at the next change.
- It has a credential type of its own (`workos-legacy-password`), so the account console never shows
  a second password, and answers `isConfiguredFor("password")` for flagged users, so the password
  form is offered to users who have no TwerkOS password yet.

## D-78 SP key pairs are passive realm keys; AuthnRequest signing with them is not built (signing: see D-79)

An imported SP encryption key pair becomes a passive `rsa-enc` key of the realm. Keycloak's SAML
broker tries every enabled encryption key when it decrypts (`SAMLDecryptionKeysLocator`, KC 26.8),
and never uses a passive key to sign or encrypt anything, so the IdP keeps encrypting to the
certificate it has and nothing else changes. An imported SP signing key pair is stored the same way
(passive `rsa`) and its key ID kept on the provider, but **`workos-saml` still signs AuthnRequests
with the realm's active key**: signing with the provider's own key needs a copy of Keycloak's
`performLogin` (about 90 lines). Signed AuthnRequests are rare and off by default in Okta and Entra
(analysis); an IdP that checks them needs the new certificate. Recorded in needs-owner.

## D-79 An imported SP signing key signs the connection's requests, through a session wrapper

Replaces the "not built" part of D-78. When the connection file gives `sp_signing_key_pair`, the
import turns on signed AuthnRequests (`wantAuthnRequestsSigned`): a key pair is only carried over
because the IdP checks the requests. `workos-saml` then runs Keycloak's own `performLogin`, SP
metadata export and logout requests with a session whose key manager answers with the imported
key wherever the SAML broker asks for the realm's active RSA signing key (`getActiveRsaKey`,
`getActiveKey(SIG, RS*/PS*)`, `getKeysStream(SIG, RS*/PS*)`); every other call goes to the real
session (`broker/SpSigningKey`, a JDK proxy). The key stays passive, so the environment's tokens and
every other provider are unaffected.

Copying `performLogin` (about 90 lines that change between Keycloak versions) was the alternative.
The wrapper keeps Keycloak's code in charge of the request format and depends only on the public
`KeyManager` interface. Checked in `SamlLegacyAcsTest`: the AuthnRequest's XML signature verifies
with the imported certificate and not with the environment's, and SP metadata publishes the
imported certificate only. Signed logout requests use the same path and are not tested separately.

## D-80 Requests name the WorkOS URL only when it is ours; otherwise the new URL on the SSO host

Changes plan Phase 5.1 ("AuthnRequests and SP metadata naming [the legacy URL], OIDC authorize and
token requests using it"). That is right only when the connection's WorkOS URL is on a hostname this
environment serves (a customer domain CNAMEd to WorkOS that moves with DNS). For the usual URL on
WorkOS's own host, the IdP would send the browser back to WorkOS, which no longer has the user's
sign-in. So a migrated connection names the WorkOS URL when this environment serves its host, and
otherwise the new URL on the SSO host, the one the IdP admin adds (`LegacySso.requestUrl`): in
AuthnRequests and SP metadata (`workos-saml`), in the authorization and token requests
(`workos-oidc`). The SAML endpoint accepts responses addressed to either. A sign-in through the new
URL verifies the connection in the tracker: a signed SAML response addressed to it, or a successful
OIDC token request naming it, with the ID token checked.

Found running the OIDC sign-in in the rehearsal, where the OIDC connection's tracker status stayed
put. Checked in `SamlLegacyAcsTest` (a WorkOS-hosted ACS URL is replaced by the new URL in the
AuthnRequest and metadata) and in the rehearsal (the OIDC redirect URI is on WorkOS's host; the
browser goes to the new URL and never to WorkOS's, and the connection is verified).


## D-81 keycloak-orgs 0.211 is swapped into the pinned base image; the old JARs are emptied, not removed

Superseded by D-124 (19 Dec 2026): the base image now ships both, and the swap is gone.

Directory Sync needs keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2 (Directory Sync plan
Phase 0.9). No `phasetwo-keycloak` build ships them: on 17 Dec 2026 the newest 26.8.2 build has
keycloak-orgs 0.205 and 26.8.3 has 0.207, both with keycloak-scim-server 1.7.0.1. Moving the base
would also move every other Phase Two extension. So `Dockerfile` and `stack/Dockerfile` keep the
pinned base and add the two JARs from Maven Central with `ADD --checksum` (SHA-256 pinned).

The old JARs cannot simply be deleted. The base image is already built, and Keycloak's launcher opens
every JAR of that build (`lib/quarkus/quarkus-application.dat`) before `kc.sh build` runs: with
`keycloak-orgs-0.200.jar` gone, the build stops with `NoSuchFileException`. Each old JAR is replaced
by an empty zip under the same name, which provides nothing and keeps the launcher starting. The
swap goes when a base image ships both versions. Found running `bin/poc up` in P1.1; the stack's
server then starts with 0.211 and no errors.

## D-82 Every environment has keycloak-orgs' SCIM flag on and the realm role `scim-managed`

Directory Sync plan §5.5. `Environment.ensureScim` sets `_providerConfig.orgs.config.scimEnabled`
to `true` and creates the realm role `scim-managed`; binding calls it, and so does the start-up
back-fill for environments bound before Directory Sync. Without the flag keycloak-orgs' org SCIM
API (and idp-wizard's SCIM wizards on it) answers 404 for every organization; keycloak-scim-server
grants the role to the users it creates and reads it to decide which users SCIM sees, but never
creates it. The flag is on whether or not any organization has a directory: a directory still needs
its own component and token, so the flag alone exposes nothing.

The role is not an environment role (it lacks the `Roles` mark), so the roles API and the admin UI
never list it. One departure follows: the slug `scim-managed` is taken in every environment, and
creating an environment or organization role with that slug is refused as a duplicate, where WorkOS
would accept it. Turning the flag off by hand is undone at the next bind or start.

## D-83 Organization SCIM is served by the `twerkos` provider, named in the images

Directory Sync plan §5.1. `scim/TwerkOSScimServerProviderFactory` (id `twerkos`, `order()` 200)
registers for keycloak-scim-server's SPI `organizationScimServerProvider`. Its provider extends Phase
Two's `PhasetwoOrganizationScimServerProvider` and wraps Phase Two's (anonymous) server in
`TwerkOSScimServer`, a subclass of Metatavu's `OrganizationScimServer` that hands every method to
Phase Two's for now; later tasks replace them one by one.

With no configuration the order wins over `phasetwo` (100) and `default`. The packaged image
(`docker/keycloak.conf`) and the stack (`docker-compose.yml`) also set
`spi-organization-scim-server-provider--provider=twerkos`. Found in P1.3: when that option names a
provider, Keycloak loads **only** that factory of the SPI (the server info lists one provider), so
`phasetwo` and `default` are not started at all in the images. That is harmless, because the
TwerkOS provider extends Phase Two's provider class, not its factory. The converse matters for
operators: an option naming `phasetwo` removes `twerkos` silently, so the factory logs which
provider serves organization SCIM only when it is loaded (`Organization SCIM server provider:
twerkos`), and warns if another provider outranks it.

## D-84 WorkOS's SCIM URL is served under `/workos`, not rewritten to Phase Two's SCIM path

Directory Sync plan §5.2. The plan had `WorkOSRootPathFilter` rewrite `/scim/v2.0/{segment}/…` to
`/realms/{realm}/scim/v2/organizations/{segment}/…`. Found in P1.4: every such request answered 500
(`StringIndexOutOfBoundsException` in RESTEasy Reactive's `saveUriMatchState`). At each sub-resource
locator RESTEasy Reactive records the matched URI by cutting the **original** request path (Vert.x's,
which a pre-matching filter does not change) by the length of the **rewritten** path's remainder.
That only works when the remainder is a suffix of the original path. The `/workos` rewrite meets it
by luck of construction: after the `workos` realm resource, the remainder is the original path.

So the filter gives `/scim/v2.0/{segment}/…` the same `/realms/{realm}/workos` prefix as every
other WorkOS root, and `WorkOSRoot#scim` (`@Path("scim/v2.0/{segment}")`) returns
`scim/WorkOSScimResource`, which mirrors the organization endpoints of Metatavu's `ScimResources`
and calls them with the segment as the organization ID. Both URLs therefore run the same
`ScimResources` → `TwerkOSScimServer` code. The resource copies `ScimResources`' paths, parameters
and defaults (keycloak-scim-server 1.10.0.2), so a version bump re-reads them.

The resource marks the request with the session attribute `workos.scim-base` (no client can set it,
unlike a header), and `TwerkOSScimServer.getScimContext` then builds Phase Two's context on
`{base}/scim/v2.0/{segment}/`, so Metatavu's `meta.location` and `Location` name WorkOS's URL. The
segment is an organization ID or, from P2.2, a directory's `external_key` (`WOS_ID_MAP` kind
`directory_key`, checked against the realm). The locator refuses a host the environment does not
serve with 404. Only `v2.0` is routed: `/scim/v2/…`, `/scim/v2.0/` without a segment and dot
segments are left alone by the filter (Keycloak's 404; Vert.x answers 400 for `..`).

## D-85 The migration row is updated column by column (`@DynamicUpdate`)

Found at the Directory Sync Phase 1 gate (P1.5), in `TrackerCutoverTest`, which had failed now and
then in long suite runs since 7 December ("timed out waiting for cutover readiness", recorded as
intermittent in `progress.md`). With the wait reporting the cutover view, the cause showed: `PUT
…/migration/cutover` answered 200, and a moment later the row had none of its settings
(`freeze_acknowledged` false, `tail_seconds` back to its default). The migration timer had updated
the same `WOS_MIGRATION` row in a transaction that read it before the request committed (the lease
in `MigrationJobs.claim`/`release`, `lastPollAt` in `EventSync.poll`). Hibernate's default update
writes every column, so the timer wrote back the `SETTINGS` it had read and the operator's settings
were lost.

`WosMigrationEntity` is now `@DynamicUpdate`: an update writes only the columns that transaction
changed. The timer never writes `SETTINGS`, and requests never write the lease or poll columns, so
neither undoes the other. Two operator requests that change settings at the same moment can still
race; that is the ordinary last-write-wins of one JSON column and was already so. Other entities
that the timers and requests both update should get the same annotation when they meet the same
race; none is known.

## D-86 `WOS_DIRECTORY_USER`: `externalId` is unique in the directory by the write, not by an index

Directory Sync P2.1 (plan §5.3). The plan asked for three unique keys on the table. Two are unique
indexes: (`DIRECTORY_ID`, `USER_ID`) and (`DIRECTORY_ID`, `SCIM_ID`), both never null. The third,
(`DIRECTORY_ID`, `IDP_ID`), is a plain index: `IDP_ID` (SCIM `externalId`) is nullable, WorkOS
allows a user without one, and Oracle and SQL Server, which Keycloak supports, treat two rows
(`dir`, `NULL`) as duplicates of a unique index. The SCIM create and update check it instead
(P2.7), which they must do anyway to answer WorkOS's 409 before Metatavu is called.

The table has no `DELETED` column yet. D-3's `delete` leaves nothing for a later `active: true`
to reactivate by SCIM id (plan §5.3.3), so P2.7 decides whether a deleted directory user is a row
removed or a row kept in a fourth state; the row's `ID` is its primary key, so a new
`directory_user_…` id is a new row either way.

Rows go with their user and their organization (`core/Cleanup`) and with the realm (the listener
deletes every listed entity). `DirectoryCleanupTest` checks each path by the listener's warning in
the server log, because the listener swallows a failed cleanup; the rows themselves arrive with the
first write (P2.7), which adds them to its cases.

## D-87 A directory's keys are filled after authentication; its state is stored, its request time throttled

Directory Sync P2.2a (plan §5.5). A SCIM configuration made outside TwerkOS (idp-wizard, the Phase
Two console, the orgs API) has no `workos.directory.*` keys. `core/Directories` fills them on the
first SCIM request that passes Phase Two's authentication (`TwerkOSScimServer.verifyPermissions`),
and on the admin UI's first read: id `directory_…`, a 16-character `external_key`, the organization's
name, type `generic scim v2.0`, state `validating` when the configuration has a credential (a shared
secret, a JWKS URI, a Basic password, Keycloak mode, or a TwerkOS token) and `unlinked` otherwise,
and `created_at`/`updated_at`. An unauthenticated request writes nothing, so a caller without the
token cannot make the component change.

- **Linking.** The first SCIM write that answers 2xx (users or groups) sets `linked` and bumps
  `updated_at`, as WorkOS did in Phase 0.2. While a directory is not linked, a request whose
  `User-Agent` starts with `Okta SCIM Client` turns `generic scim v2.0` into `okta scim v2.0` (D-6);
  another type, or a linked directory, keeps its type.
- **Disabled.** `ENABLED=false` is not written into `workos.directory.state`; the state the API shows
  is `unlinked` while it is false, and the stored state again once it is true.
- **`last_request_at`** is written at most every five minutes. Every component write invalidates the
  realm's cache cluster-wide and rewrites the component's configuration rows, so writing it on every
  request would do both on every SCIM call of an initial sync. The admin UI shows the time to the
  nearest five minutes.
- **Lost updates.** Keycloak rewrites a component's whole configuration on update. A SCIM request
  that writes the component in the same moment as an admin edit through Phase Two's API can undo
  that edit. The writes are rare (the fill, the link, the type, the throttled time), so the window is
  small; it is accepted. A table of TwerkOS's own would remove it, if it is ever seen.
- **Index.** The id and the key are in `WOS_ID_MAP` (kinds `directory` and `directory_key`, internal
  id the organization ID). A lookup holds only while the component still carries that id or key, and
  a fill replaces the organization's older rows, so a configuration removed and made again answers
  only on its new key. Organization removal deletes the rows (`core/Cleanup`).
- **Reading the keys.** Keycloak's admin component endpoint drops configuration keys its provider
  does not declare (`StripSecretsUtils`), so TwerkOS's keys are not visible there. The admin UI reads
  them through `GET /dashboard/organizations/{id}/directory`, added in P2.2a ahead of the rest of
  P5.1's routes.

## D-88 A directory made in TwerkOS answers 401 until its first token

Directory Sync P2.2b (plan §5.5). `POST /dashboard/organizations/{id}/directory` makes the SCIM
component as keycloak-orgs 0.211's `DefaultScimConfigurationProvider` does (id the organization ID,
provider `Organization SCIM`, `ORGANIZATION_ID`), with Phase Two's settings of §5.5 and TwerkOS's
keys: state `unlinked`, no token. The name is the organization's when none is given; the type is one
of `generic scim v2.0`, `okta scim v2.0`, `azure scim v2.0` (D-6), `generic` by default. 409
`directory_exists` when the organization already has a SCIM configuration, whoever made it.

- **No credential.** `SCIM_AUTHENTICATION_MODE=EXTERNAL` with no shared secret and no JWKS fails
  keycloak-scim-server 1.10.0.2's `OrganizationScimConfig.validateConfig`, which Phase Two's
  `getScimContext` turns into a 500. WorkOS answers 401 to every request to a directory without a
  token. `TwerkOSScimServer.getScimContext` answers 401 when that failure comes from a directory
  with no credential (`Directories.withoutCredential`); any other invalid configuration is still
  Phase Two's 500. P2.3 must build the context itself for a directory that has TwerkOS tokens but no
  Phase Two secret, since the same validation fails there.
- **Permissions.** Creating needs `manage_identity_providers`, reading by id
  `view_identity_providers` (D-5); the dashboard's own mount still needs `view-realm`.

## D-89 Directory tokens: WorkOS's format and suffix, Phase Two's hash, checked before Phase Two's credential

Directory Sync P2.3 (plan §5.5). A directory's bearer tokens are `workos.directory.token` values on
its SCIM component, one JSON object each (`id` `directory_token_…`, `hash`, `suffix`, `created_at`,
`source`), two at most.

- **Format.** A generated token is `se_` and 25 base62 characters, as the WorkOS test directories'
  tokens are. The suffix is the last **three** characters: WorkOS's `dsync.token.created` carries
  `token_suffix` with three (`captures/dsync/workos-generic-scim.json`), not the four the plan first
  said. The admin UI's token object has the fields of that event's `data` plus `source`.
- **Hash.** Phase Two's `Argon2idEncoder` (keycloak-orgs 0.211), the same PHC string its own shared
  secrets get, checked with Metatavu's `ExternalSharedSecretVerifier`, so a TwerkOS token and Phase
  Two's secret are hashed and compared the same way. Its parameters are light (16 KiB, 2 passes):
  every SCIM request checks up to two hashes, and a token has about 149 random bits, so the hash
  protects against a leaked database, not a guessable secret.
- **Order.** `verifyPermissions` checks a `Bearer` value (scheme case-insensitive) against the
  tokens first; otherwise Phase Two's own check runs when the configuration has a credential of its
  own (shared secret, JWKS or Basic), and 401 when it has none. A directory with tokens but no
  Phase Two credential fails Phase Two's `validateConfig`, so `getScimContext` builds Phase Two's
  context itself there (its `createScimContext` is private), after Phase Two's call has checked the
  organization, the configuration and `ENABLED`. A disabled directory still answers Phase Two's 404
  before any credential is checked.
- **State.** The first token turns an `unlinked` directory `validating`, as on WorkOS (Phase 0.2).
  Revoking the last one leaves the stored state alone; the directory then answers 401 again.
- **Limit.** A third token answers 409 `directory_token_limit`. Two admins generating at the same
  moment can each pass the check (Keycloak rewrites the component's whole configuration; D-87's lost
  update), which at worst leaves three; it is accepted.
- **Routes.** `GET`/`POST /dashboard/directories/{id}/tokens` and `DELETE …/tokens/{tokenId}` came
  with P2.3, ahead of the rest of P5.1, so the tests can make tokens. `dsync.token.created` and
  `revoked` come with P2.9.

## D-90 SCIM PATCH on `RAW`: lenient where Okta and Entra ID need it

Directory Sync P2.4 (plan §5.3.2). `scim/ScimPatch` applies RFC 7644 §3.5.2 operations to the IdP's
view of a resource held as JSON, as pure functions on a copy (all or nothing). Where the RFC is
strict and the IdPs are not, it follows the IdPs (Phase 0.8, `captures/dsync/`):

- **`op`** in any case; **pathless** `add`/`replace` apply each key of the object value as a path,
  so Okta's `{active: false}` and `{id, displayName}` work; read-only keys there (`id`, `meta`,
  `groups`) and `schemas` are skipped. A path naming a read-only attribute answers `mutability`.
- **Booleans.** `active` and `primary` given as `"True"`/`"False"` are stored as booleans, in a PATCH
  and in a `POST`/`PUT` body (`ScimPatch.replacement`, which also drops the read-only attributes Okta
  echoes in its `PUT`).
- **Value filters** (`eq ne co sw ew gt ge lt le pr`, `and`, `or`, `not`, parentheses). An `add` or
  `replace` whose filter matches nothing **creates the element** when the filter is made of `eq`
  tests joined by `and` (`emails[type eq "work"].value` on a user with no email, as Entra ID sends);
  otherwise `noTarget`. A `remove` that matches nothing changes nothing, as does removing an absent
  attribute (the IdPs retry).
- **Complex attributes.** `replace` of a complex attribute keeps the sub-attributes it does not name
  (§3.5.2.3); a multi-valued attribute without a filter is replaced whole. `add` to a multi-valued
  attribute does not repeat a value (same `value`, and the same `type` when both have one) and keeps
  one `primary`. `remove` with a value on a multi-valued path removes those values (Entra ID's
  member removal).
- **Enterprise extension.** By URN path or as one object under its URN; schema URNs and attribute
  names match without regard to case, an existing key keeps its spelling; writing the extension adds
  its URN to `schemas`; removing its last attribute removes it. Entra ID's `manager` sent as a bare
  id is stored as `{value: id}`, the schema's form, so `manager_id` (P2.6) reads one place.
- **Errors.** `ScimPatch.Invalid` carries the `scimType` (`invalidSyntax`, `invalidPath`,
  `invalidValue`, `noTarget`, `mutability`); P2.7 answers it through Metatavu's `ScimErrors` with
  400. The PatchOp `schemas` value is not required. Which operations are passed on to Metatavu is
  P2.7's split.

## D-91 SCIM user ids: rows made on create and on first sight, Keycloak IDs still accepted

Directory Sync P2.5 (plan §5.3.1). `scim/ScimIds` rewrites every user Metatavu returns (create,
find, list, PUT, PATCH) to its directory user's `scim_user_…` id, and rebuilds `meta` from the row:
`resourceType`, `created`/`lastModified` as ISO 8601 with milliseconds in UTC (as WorkOS writes them,
`captures/dsync/workos-generic-scim.json`), and `location` on the URL the request came in on
(`{base}Users/{scim id}`). The create's `Location` header is set to the same URL: Metatavu's doubles
`v2/`. WorkOS's `meta` has no `location`; TwerkOS keeps one, as RFC 7644 §3.1 recommends and the
plan's §5.3.1 says.

- **When a row is made.** `core/DirectoryUsers.ensure` makes the row (`directory_user_…`,
  `scim_user_…`, state `active`) on a successful create, with `RAW` the request and `IDP_ID` its
  `externalId`, and **on first sight** of any user SCIM shows that no row describes: one provisioned
  through Phase Two's URL before TwerkOS, or a member made with `scim-managed` otherwise. SCIM sees
  such a user, so the directory provisions it; minting on sight keeps the rule "no SCIM response
  carries a Keycloak id" without a migration. Its `RAW` is null until the IdP's next `PUT` or `PATCH`
  (P2.7 writes `RAW` on updates).
- **Incoming ids.** A `scim_user_…` id is looked up in the request's directory (realm and
  organization); one it does not hold answers Metatavu's SCIM 404 ("User not found"), the same answer
  as for any unknown user, so another directory's ids are neither reachable nor revealed. **Any other
  id is passed on as it is**: an IdP that provisioned through Phase Two's URL before TwerkOS holds
  Keycloak IDs, and Metatavu scopes them to the organization and to `scim-managed` itself; its
  responses then name the SCIM id, which such an IdP stores on its next read. WorkOS would answer
  404; keeping the old ids working is the smaller break for existing Phase Two directories.
- **Groups** are not translated yet: Phase Two's group responses (organization roles until P3.2)
  still name members by Keycloak ID. P3.2 replaces the group methods (D-1) and names members by
  `scim_user_…` id.
- A list makes one lookup per user on the page (200 at most); P2.7 or P4 may batch it.

## D-92 Directory user fields from `RAW`; custom attributes only through mappings

Directory Sync P2.6 (plan §5.3.2). `core/DirectoryUserFields` reads a directory user's WorkOS
fields from `RAW` as WorkOS answered them for the same requests (`captures/dsync/`): `email` the
primary `emails` value, else the first, else `userName` when it is an email address (Entra ID's
default mapping sends no `emails`); `first_name`/`last_name` from `name`; `name` from `displayName`,
else `name.formatted`, never built from the parts; `idp_id` from `externalId`; `job_title`,
`username` null and `emails` `[]`. `DirectoryUserFieldsTest` checks them against the captured Okta,
Entra ID and generic responses.

- **No custom attribute without a mapping.** The plan read "WorkOS's predefined names … from the
  enterprise extension" as always filled. The captures say otherwise: a generic directory's user
  sent with `department`, `employeeNumber` and `manager` in the enterprise extension, and Entra ID's
  `department` PATCH, both gave `custom_attributes: {}` and `previous_attributes: {}`. WorkOS fills a
  custom attribute only once the environment maps it. So `custom_attributes` is `{}` until the
  setting `dsync-custom-attributes` (JSON `[{name, path}]`) names something; then every mapped name
  is a key, `null` when the user has no value.
- **Predefined names.** `department_name`, `division_name`, `cost_center_name`, `employee_number`,
  `manager_id` (the enterprise extension's `department`, `division`, `costCenter`,
  `employeeNumber`, `manager.value`), `job_title` (`title`), `employment_type` (`userType`) and
  `username` (`userName`) may leave out the path. The list and the paths are TwerkOS's reading of
  WorkOS's documentation, not observed (WorkOS's mappings are dashboard-only); any other name needs
  a path. Checking the predefined list against WorkOS's dashboard belongs with P6.4.
- **Paths** are RFC 7644 attribute paths read by `ScimPatch.read`: sub-attributes, value filters
  (the first match), URN-prefixed paths, and a dot after the URN as some mapping screens write it.
  A sub-attribute of a multi-valued attribute without a filter reads the primary value. The setting
  is checked when it is written (400 for JSON that is not such a list, a blank or repeated name, an
  unknown name without a path, a path that does not parse).
- **Per-directory overrides** (`workos.directory.custom_attributes` on the component, written by the
  admin UI in Phase 5) replace a name's path, add names, and remove one with an explicit
  `"path": null`. A stored setting that no longer parses is ignored with a warning, so SCIM keeps
  working.
- **When.** `CUSTOM_ATTRIBUTES` is computed when the IdP writes the user (the create now; P2.7 on
  `PUT` and `PATCH`), not on read, so events and the REST API agree on one value. A mapping change
  shows on a user's next write; WorkOS's behaviour here was not observed.

## D-93 SCIM user writes: `RAW` is TwerkOS's, Metatavu sees only what it stores

Directory Sync P2.7a (plan §5.3.2, §5.3.3). `scim/ScimUsers` handles create, PUT and PATCH before
Phase Two's server (Metatavu's user code) runs.

- **`RAW`.** A create or PUT stores its body (`ScimPatch.replacement`: `id`, `meta`, `groups`
  dropped, booleans read) with nulls removed: Metatavu's `User` serialises absent fields as nulls,
  which are not the IdP's view. A PATCH is applied by `ScimPatch` to the stored `RAW`; a user with
  none yet (first sight, D-91) starts from what SCIM shows of it, without `active`. `IDP_ID`,
  `CUSTOM_ATTRIBUTES` and `UPDATED_AT` follow every successful write (`DirectoryUsers.write`), so
  `meta.lastModified` moves with it.
- **The PATCH split.** Metatavu refuses a whole PATCH with 400 when one path is not a user attribute
  it knows (`title`, `displayName`, the enterprise extension: Entra ID's default PATCHes). TwerkOS
  passes on only operations whose path is one of Metatavu's user attributes for the context
  (`MetadataController.getUserAttributes`, the core URN prefix removed; `emails…` paths as Metatavu
  reads them), never `active`, `id`, `meta`, `schemas` or `groups`. A pathless operation keeps the
  keys Metatavu stores, with one level of nesting opened (`{"name": {"givenName": …}}` →
  `name.givenName`, which Metatavu alone refuses). When nothing is left, Metatavu is not called and
  the answer is the user as SCIM shows it. A PATCH `ScimPatch` cannot parse answers SCIM's 400 with
  its `scimType`, before anything is written.
- **`active` never reaches the Keycloak user** (D-3). A create is passed on without `active`
  (enabled); a PUT is passed on with the Keycloak user's own `enabled`, because Metatavu writes
  `enabled = active` (absent meaning true) on every PUT, which would also undo an operator's
  disable. What `active: false` does to the directory user and the membership is D-94.
- **`externalId eq "…"`** is answered from `IDP_ID` (exact match, RFC 7643 `caseExact`), with
  Metatavu's `findUser` for each match (so its scope rules hold) and SCIM's paging; it goes to
  Metatavu only when the user profile has an `externalId` attribute, which Metatavu then stores
  and filters itself. Other filters still go to Metatavu.
- **`externalId` unique per directory** (D-86): withdrawn by D-94; WorkOS accepts duplicates.
- **The azure GUID rule** applies to a create and to any write that sets a non-GUID `externalId`
  on an `azure scim v2.0` directory: 400 `invalidValue` with WorkOS's detail (`entra-to-workos.json`).
  A missing `externalId` is accepted; WorkOS's answer to one was not observed.

## D-94 SCIM deactivation and DELETE: rows kept in two more states; `externalId` not unique

Directory Sync P2.7b (plan §5.3.3, D-3). Before building it, a live probe of the generic test
directory (`stack/scripts/workos-live/probe-dsync-lifecycle.mjs`,
`captures/dsync/workos-user-lifecycle.json`) showed what WorkOS does across a user's life:

| Request | WorkOS |
|---|---|
| A second create with the same `externalId` | 201: both users exist, both have the `idp_id` |
| `active: false` | 200; SCIM `GET` still 200 with `active: false`, and the `userName` filter finds it; the directory user is gone from `GET /directory_users` |
| A create for the same `userName` while deactivated, or active | 409 `uniqueness`, "Another user already exists with this username '…'" |
| `active: true` | 200, same SCIM id; a new `directory_user_…` id |
| `DELETE /Users/{id}` | 204; then `GET` and `PATCH` on the id answer 404 |
| A create after `DELETE` | 201 with a new `scim_user_…` id and a new `directory_user_…` id |

Decisions:

- **D-93's `externalId` uniqueness is withdrawn.** WorkOS accepts duplicates, so TwerkOS does too:
  the 409 is gone and `externalId eq` answers every match. D-86's plain index stays.
- **Two more `STATE` values**, internal (the WorkOS API never shows them; P4 lists only `active` and
  `inactive` rows): `deleted`, a directory user the IdP deactivated with `dsync-inactive-users =
  delete` (the default), still a SCIM resource with `active: false`; and `removed`, one the IdP
  deleted, which SCIM no longer finds by its SCIM id or Keycloak ID and leaves out of lists and
  filters. A `removed` row is kept, not deleted, because the Keycloak user is still an (inactive)
  member and SCIM's list (Metatavu's, over the organization's members) would otherwise show it as a
  new directory user on first sight (D-91). A list's `totalResults` is short by the removed users
  on other pages; the page itself is exact.
- **Transitions** (`DirectoryUsers.deactivate`, `reactivate`, `remove`, `recreate`): the state follows
  the `active` of `RAW` after every successful create, PUT and PATCH (`ScimUsers.lifecycle`). A
  `deleted` user made active again is a new row with a new `directory_user_…` id and the same SCIM id
  (the id is the primary key, so the old row is removed first); an `inactive` one (`keep`) keeps
  its id. A create whose `userName` names a user with a `removed` row replaces that row with new ids
  and stores the attributes with Metatavu's update (its create would answer 409 for the existing
  Keycloak user), answering 201. A create for a deactivated user is Metatavu's 409, as on WorkOS.
  A create with `active: false` creates the user and deactivates it at once.
- **The membership** follows every transition through `Members.setStatus(org, user, active)`, the
  same code as the WorkOS API's deactivate and reactivate: `workos.status = inactive`, the user's
  sessions in the organization ended, `organization_membership.updated`. Only a transition touches
  it, so an operator's deactivation is not undone by the IdP's next PUT of an active user.
  `DELETE` never calls Phase Two's delete, which removed the membership: the membership stays,
  inactive, as WorkOS keeps it.
- **SCIM's `active`** is the directory user's (`state = active`), not the Keycloak user's `enabled`,
  which SCIM no longer changes.
- `meta.created` of a user made active again is the new row's time; WorkOS keeps the SCIM
  resource's. No client is known to read it.
- The `dsync.user.*` events of these transitions are P2.9's (`deleted` on deactivation and
  `DELETE`, `created` on reactivation of a `deleted` user, `updated` with `keep`).

## D-95 Directory-managed memberships: marked by every SCIM write, reported by `ScimUsers`

Directory Sync P2.8 (plan §5.3.3, §5.7).

- **The mark.** Membership attributes `workos.directory_managed = true` and `workos.directory_id`
  (the directory's `directory_…` id) are set by every successful SCIM create, PUT and PATCH of the
  user (`Members.manage`), not only by a create: a member first seen through a SCIM list (D-91)
  whom the IdP then writes is the directory's, as WorkOS links a provisioned user to an existing
  one. Deactivation and `DELETE` keep the mark (the membership stays, inactive, D-94). Clearing it
  is the directory delete's (§5.5, Phase 4).
- **`membershipJson`** reads `directory_managed` from the attribute, and a managed membership's
  `custom_attributes` are its directory user's `CUSTOM_ATTRIBUTES` (D-92); others stay `{}`.
- **Events.** Phase Two's SCIM create sends its `ORGANIZATION_MEMBERSHIP` admin event (path
  `organizations/{orgId}/members`, no user ID; details `username`, `email`) during Metatavu's
  create, before TwerkOS has written `RAW`, so the listener cannot report the membership with its
  custom attributes or its mark. The listener therefore leaves SCIM's own membership events
  (`authDetails.userId = SCIM_CLIENT`, no client) to `scim/ScimUsers`, apart from the invitation
  reconciliation Phase Two's member add needs, and `ScimUsers` emits `organization_membership.created`
  after the write (`updated` instead for an adopted member who was one before; one `updated` when a
  PUT or PATCH first marks a member, folded into the status change when the write also deactivates
  or reactivates). The listener now also reads the `organizations/{id}/members[/{uid}]` path, with
  the user from the details when the path has none, for any other sender.
- **`DELETE /user_management/organization_memberships/{id}`** of a managed membership answers 422
  `organization_membership_directory_managed`, "A directory-managed organization membership cannot
  be deleted. Remove the user from the directory instead." The message is the WorkOS emulator's
  (`@workos/emulate` 0.x `routes/memberships.js`); production's was not captured. The dashboard's
  delete goes through the same code. Deactivation through the API is still allowed, as WorkOS does
  not refuse it as far as is known.

## D-96 Directory Sync events: one per SCIM write, judged by what the API shows

Directory Sync P2.9 (plan §5.7). `core/Dsync` builds and emits `dsync.activated`, `dsync.user.*`
and `dsync.token.*`.

- **One user event per write, from the API's view.** `ScimUsers` takes a snapshot of the directory
  user before each successful create, PUT, PATCH and `DELETE` and compares it with the row after.
  The WorkOS API shows rows in states `active` and `inactive` (D-94). Not shown before and shown
  after: `dsync.user.created` (a new user, a user made on first sight by an earlier list, a deleted
  user reactivated with a new id, a create after `DELETE`). Shown before and not after:
  `dsync.user.deleted`, with the write's fields and the state it had (`active`, as WorkOS sent it,
  or `inactive` under `keep`). Shown both times: `dsync.user.updated` with `previous_attributes`
  when `RAW` or a field changed; nothing when the write changed nothing, as WorkOS sent nothing for
  Okta's repeated identical rename. Deactivation therefore emits only `deleted`, as Okta's capture
  shows; with `keep` it is an `updated` with `previous_attributes: {state: "active"}`. A create with
  `active: false` under `delete` emits nothing, since the API never shows the user (not observed on
  WorkOS).
- **`previous_attributes`**: the earlier value of each root field that changed (`null` when the
  earlier snapshot lacked it), and the changed custom attributes one by one under
  `custom_attributes`; `updated_at` and `raw_attributes` never count. A change WorkOS does not map
  (Okta's `title`) gives `{}`, as captured.
- **`dsync.activated`** is emitted by `Directories.seen` on the write that links the directory, so
  any write path reports it. `ScimUsers` links the directory before it reports the user, so
  `activated` comes first, as on WorkOS. Its `state` is `active`; `domains` is
  `[{object, id, domain}]`.
- **Order of events in one request.** Event ids are now monotonic ULIDs (`Ids.monotonicId`): the
  Events API lists by time then id, and two events of one request often share a millisecond, which
  random ULIDs listed in either order.
- **Token events** are emitted by `Directories.addToken` and `revokeToken`, so P7.3's `entered` and
  `workos` tokens emit them too (an import emits nothing, as every import). Their payload is the
  token without `source`. They are on the Events API only (plan §5.5): `Events.EVENTS_API_ONLY`
  queues no webhook delivery, and the webhook dialog does not offer them.
- **Roles** in the payload are the membership's until P3.3 computes them from groups; a user who
  is not a member shows the environment's default role. `Dsync.userJson` is the directory user's
  API JSON for P4.
- `conformance/lib/event-schemas.mjs` reads every event schema from `@workos/openapi-spec`, which
  already defines the `dsync.*` events: nothing to add there. The webhook test samples gain
  synthesized `dsync.activated` and `dsync.user.*` payloads.

## D-97 `WOS_DIRECTORY_GROUP[_MEMBER]`: members carry `REALM_ID`; names and `externalId` not unique

Directory Sync P3.1 (plan §5.4). Two departures from the plan's tables:

- **`WOS_DIRECTORY_GROUP_MEMBER` has `REALM_ID`.** The plan gave it `GROUP_ID`,
  `DIRECTORY_USER_ID` and `CREATED_AT` only, but the environment's removal deletes every entity of
  `WorkOSEntityProvider` by `realmId` (`WorkOSEventListenerFactory`), and `core/Cleanup` scopes
  every delete by it. The key stays the pair (`@IdClass`, the first composite key in the extension).
- **Only (`DIRECTORY_ID`, `SCIM_ID`) is a unique index on groups.** (`DIRECTORY_ID`, `NAME`) and
  (`DIRECTORY_ID`, `IDP_ID`) are plain indexes: `IDP_ID` is nullable (D-86's reason), and whether a
  duplicate `displayName` is refused, and with what comparison, is the SCIM write's decision (P3.2,
  against WorkOS's behaviour), which an index would freeze.

Cleanup: a removed user takes its directory users' group memberships before the directory users
(by subquery on `WOS_DIRECTORY_USER`); a removed organization takes its groups' memberships, then
its groups. `DirectoryCleanupTest` runs these queries on every case (it fails when a query names a
wrong field, checked); the group rows arrive with P3.2, which should add group and member rows to
its cases. `RAW` on a group is the group without `members`: the members are the member rows.

## D-98 SCIM groups follow WorkOS's rules, not Metatavu's: names repeat, `externalId` does not

Directory Sync P3.2 (plan §5.4). A live probe of WorkOS's generic directory
(`stack/scripts/workos-live/probe-dsync-groups.mjs`, `captures/dsync/workos-groups.json`) answered
the questions D-97 left open, and in four places WorkOS differs from keycloak-scim-server and
keycloak-orgs PR 544, whose rules the plan said to follow. TwerkOS follows WorkOS:

- **A duplicate `displayName` is accepted**, on a create and by a rename (the plan said 409). Two
  groups named alike are listed together by `displayName eq`, which is exact (case-sensitive), as on
  WorkOS.
- **A duplicate `externalId` answers 409** `uniqueness`, "Another group already exists with this ID
  '…'", WorkOS's text; on a create, PUT or PATCH. Only a group the IdP sent an `externalId` counts:
  an Okta group's `IDP_ID` is its name (Phase 0.8) but it has no `externalId`, and `externalId eq`
  does not find it.
- **A member reference that names no user of the directory is dropped**, on a create and on a PATCH
  (Metatavu and PR 544 answer 400); removing a member who is not one answers 204.
- **A member the IdP deactivates stays listed** (states `deleted` and `inactive`); one it deletes
  (`removed`, D-94) leaves every group. A reactivation that mints a new `directory_user_…` id keeps
  the user's groups (the member rows move to it); a create after `DELETE` starts with none.

Kept from Metatavu, where WorkOS agreed or was not probed: PATCH answers 204, or 200 with the
selected attributes when `attributes` is given; `attributes`/`excludedAttributes` on reads; 1-based
paging; a filter TwerkOS cannot apply (anything but `eq` on `displayName`, `externalId` and `id`,
joined by `and`) lists every group; a PUT replaces the members only when it names them; a missing
`displayName` is 400 `invalidValue`; errors are Metatavu's `ScimErrors` (WorkOS's 404 body adds
`code`, `entity_id` and `message`, which no IdP reads).

**How.** `scim/ScimGroups` applies a PATCH with `ScimPatch` to the stored `RAW` plus the current
members as `[{value: scim_user_…}]`, so Okta's pathless `{id, displayName}`, Entra ID's
capitalised one-member `Add` and `{path: members, value}` removal, and `members[value eq "…"]` all
go through one parser, and the result is checked before anything is written (all or nothing).
Responses are built as JSON in WorkOS's order (`schemas`, `externalId`, `displayName`, `members`,
`id`, `meta`), with a member's `display` the IdP's `userName`, and `meta` from the row with
`location` (WorkOS omits `location`; TwerkOS keeps it, as for users). `meta.lastModified` follows
`RAW` only: WorkOS did not change it when members were added.

**keycloak-scim-server 1.10.0.2's `Group` drops `externalId`** (it has no such field and ignores
unknown keys). On WorkOS's URL, `WorkOSScimResource` reads group bodies as JSON and keeps them in a
session attribute for `ScimGroups`. On Phase Two's URL only `displayName` and `members` arrive: a
group created there has no `externalId` (its `idp_id` is its name, as Okta's), and a PUT there
keeps the stored one. Upstream change for §12: `additionalProperties` on `Group`, as `User` has.

## D-99 Roles from directory groups: decided by the directory only once it maps a group

Directory Sync P3.3 (plan §5.4). WorkOS's group-to-role mapping is set in its dashboard and has no
API, so it could not be probed; the rules below take the plan's account of WorkOS (§4.4: the
highest-priority mapped role, all of them with multiple roles, the default role otherwise) and
choose where it is silent. `needs-owner.md` §19 asks the owner to check them on WorkOS.

- **A directory decides roles only once it maps a group.** Until then, roles of its memberships are
  the API's and the admin UI's, as for any membership, and group writes leave them alone. Mapping
  the first group recomputes every directory user of the directory, so users in no mapped group go
  to the default role. Clearing the last mapping leaves the roles as they are. (Alternative not
  taken: always enforce, which would reset to the default role every role an application set on a
  directory-managed membership of a directory that never used role assignment.)
- **When roles are recomputed:** a SCIM group write that adds or removes members of a mapped group
  (for those members), the deletion of a mapped group (for its members), a mapping change through
  the admin UI (for the group's members, or every directory user on the first mapping), and every
  SCIM user write (create, PUT, PATCH, a create after `DELETE`), whose one membership event
  reports the result. A `DELETE`d user is not recomputed: its membership is inactive and it has
  left its groups; a create after it starts with none, so the default role.
- **Not recomputed on their own:** a change of the priority list, of multiple roles, or of the
  default role; the next recomputation of each member applies it. Turning multiple roles off
  already keeps each membership's highest-priority role (D-59), which is what a recomputation
  gives. A role deleted after it was mapped no longer counts; its holders moved to the default role
  with its deletion.
- **The API may still set a role** on a directory-managed membership; the next recomputation
  replaces it while the directory maps groups.
- **Events:** one `organization_membership.updated` per changed membership. No `dsync.user.updated`
  for a role change alone (P3.4 may revisit with `dsync.group.*`).
- **The mapping is TwerkOS's**: `ROLE_SLUG` on the group row, not part of `RAW`; it does not move the
  group's `updated_at` (D-98: that follows the IdP's writes). A mapped slug must be an environment
  role or a role of the organization.
- **Admin UI routes now** (plan §8.2, P5.1's list): `GET /dashboard/directories/{id}/groups`
  (every group with its mapping and member count, not paged yet) and `PUT …/groups/{groupId}/role`
  (`{role_slug}` or `null`; `manage_identity_providers`, D-5), so the mapping can be set and tested
  before Phase 5.

## D-100 `dsync.group.*`: one event per real change, as a live probe of WorkOS showed

Directory Sync P3.4 (plan §5.7). A live probe of the generic test directory
(`stack/scripts/workos-live/probe-dsync-group-events.mjs`, `captures/dsync/workos-group-events.json`)
recorded the events WorkOS published after each SCIM write. TwerkOS follows it:

- **`dsync.group.created`** on a create, then **`user_added`** for each member it was created with.
  WorkOS's Events API listed them in this order in the probe, though the Phase 0 captures had
  `user_added` first; TwerkOS emits `created` first (plan §5.7).
- **`dsync.group.updated`** when a group field or the IdP's view (`RAW`) changed, with
  `previous_attributes` (`Dsync.previousAttributes`, as for users). A rename to the same name, or a
  PUT that changes only the members, sends none, and such a PUT keeps `updated_at` (WorkOS's did).
- **`user_added`/`user_removed`** only for a member who really joined or left: a repeated add, or a
  removal of a non-member, sends nothing. Removals come before additions in one write. Each is
  `{user, group, directory_id}`, the user as the API shows it after the write (roles already
  recomputed, D-99), the group without `raw_attributes`. A directory user the API does not show
  (deactivated with `delete`) gets no member event.
- **`dsync.group.deleted`** with the group's `raw_attributes` and `updated_at` the delete's time,
  and **no `user_removed`** for its members.
- **A member deactivated or deleted** sends only its `dsync.user.deleted`; no `user_removed`. **A
  member reactivated** gets a new directory user id and keeps its groups (D-94); WorkOS sends
  `dsync.user.created`, then `user_added` for each of its groups, and so does TwerkOS.
- **`raw_attributes`** is the IdP's view in `created` and `deleted`, and `{}` in `updated` and in the
  group of `user_added`/`user_removed`, as WorkOS sends it.
- **`idp_id` does not follow a rename.** WorkOS kept a group's `idp_id` through a rename and through
  an `externalId` change. For a group without an `externalId` (Okta's), `IDP_ID` now keeps the
  create's `displayName`. A group whose `externalId` changes still takes the new value, because
  `IDP_ID` is the index the `externalId` filter and the 409 check search; WorkOS keeps the old one
  and sends `previous_attributes: {}`, TwerkOS sends `{idp_id: <old>}`. IdPs do not change a group's
  `externalId` in practice (Entra ID's is the object ID); a column of its own would close the gap.
- **`dsync.activated`** comes before a group's events when a group is the directory's first write
  (`ScimGroups` marks the directory seen before it emits, as `ScimUsers` does).
- A role change alone still sends no `dsync.user.updated` (D-99): the probe did not cover role
  mappings, which WorkOS sets only in its dashboard.

## D-101 `GET /directories` pages with WorkOS's absolute cursors; a directory's delete keeps its members

Directory Sync P4.1 (plan §6). A read-only live probe of the WorkOS development environment's three
test directories (`stack/scripts/workos-live/probe-dsync-directories.mjs`,
`captures/dsync/workos-directories.json`) showed that WorkOS's directory list does not page as its
other lists do (`Keyset.page`). TwerkOS follows the probe, with `Keyset.absolutePage`:

- **Cursors are absolute.** `after=X` lists the directories newer than X and `before=X` the older
  ones, whatever the `order`; the page is the `limit` nearest the cursor, listed in the requested
  order. `list_metadata.before` is the page's oldest id when older directories exist, `after` its
  newest when newer ones exist (the first page of the default `desc` order has `before` set and
  `after` null). The Node and Python SDKs' auto-pagination, which follows `after`, therefore reads
  one page of this list on WorkOS, and does on TwerkOS.
- **An unknown cursor is read as its ULID's time** (WorkOS listed every directory after
  `directory_01AAAA…` and none before it) and one that is not a ULID gives an empty page
  (`Ids.ulidTime`).
- **`limit`** above 100 is accepted (WorkOS answered 200 to 101 and 1000); TwerkOS reads it as 100.
  Below 1 or not a number: 422 `limit must not be less than 1`. Both cursors: 422 with WorkOS's
  wording for this list, "Please provide either \"after\" or \"before\" parameters.".
- **Filters.** `search` matches part of the name or the type, in any case (WorkOS found the
  directory named "… Entra" by `azure`); `organization_id` unknown or malformed gives an empty list,
  as on WorkOS; `domain` (deprecated) one of the organization's domains, case-insensitive. The list
  carries `listMetadata` as well as `list_metadata`, as WorkOS's does.
- **404** `{"message":"Directory not found: '<id>'.","code":"entity_not_found","entity_id"}` for an
  unknown id, a malformed one, or another environment's.
- **Delete.** A directory cannot be deleted on WorkOS without losing one of the owner's test
  directories, so the delete follows the plan (§5.5) and the OpenAPI specification, unprobed:
  `dsync.deleted` (the directory without `external_key`, `state` `deleting`, `updated_at` the time
  of the delete), then the directory users, groups and their memberships and the id-map rows go
  (`Cleanup.directoryRemoved`, shared with the organization's removal) and the SCIM component is
  removed, so both SCIM URLs answer 404. The organization memberships keep their status and roles,
  lose `directory_managed` and `directory_id` (`Members.unmanage`), and each sends
  `organization_membership.updated`, since a field of the membership changed (as `Members.manage`
  reports the opposite change, D-95). No `dsync.user.deleted` or `dsync.group.*`. 202 `Accepted`,
  as for an organization. The organization can be given a new directory, with a new id and key.
- `dsync.deleted` now reaches webhooks (it has a sample in `workos/webhook-samples.json`).

## D-102 Directory users and groups: absolute cursors with a strict limit, as a live probe of WorkOS showed

Directory Sync P4.2 (plan §6). A live probe made three users and two groups in the generic test
directory through its SCIM endpoint, read every route, deactivated one user and deleted all it made
(`stack/scripts/workos-live/probe-dsync-directory-users.mjs`,
`captures/dsync/workos-directory-users.json`). `core/DsyncApi` follows it:

- **Paging.** The user and group lists, current and deprecated, have absolute cursors as the
  directory list does (D-101: `after` newer, `before` older, whatever the `order`, including
  `normal`), but validate as WorkOS's other lists: a `limit` above 100 is 422 `limit must not be
  greater than 100`, and both cursors give `Provide either …` (not the directory list's
  `Please provide either …`). With a cursor, its side always counts as having rows: `after=` an
  unknown ULID listed every user with `list_metadata.before` set to the oldest. TwerkOS pages them
  with `Keyset.absolutePage(Source, …)`, one bounded query per page; the `email` filter reads the
  directory's visible rows in memory, since the email is computed from `RAW` (§5.3.2).
- **Visibility.** A user the IdP deactivated (with the default `delete`) is gone from every route:
  lists, the get, the deprecated get, the `email` filter (404 `Directory User not found`). TwerkOS
  shows `active` and `inactive` rows only (`Dsync.visible`, D-94).
- **Filters.** `idp_id` exact; `email` any case; `group` and `user` an unknown id give an empty
  list; an unknown directory is 404 `Directory not found` on every route that names one (also
  `GET /directories/{unknown}/users/{a real user}`).
- **Deprecated routes.** `/directory_users` needs `directory` or `group` (422 on both fields, plus
  `The "directory" parameter is required when "idp_id"|"email" is provided.`); `/directory_groups`
  needs `directory` or `user`. Their lists carry `listMetadata` too; the current routes' lists do
  not. Each user carries `groups` (the group JSON, `raw_attributes` `{}`), in the order it joined
  them. An unknown `/directory_groups/{id}` answers a bare 404 `{"message":"Not Found"}`, unlike
  every other route, and TwerkOS answers the same.
- Not probed: an unknown `group` on `/directory_users` alone (TwerkOS: empty list), and the group
  lists' `limit` validation (TwerkOS: as the user lists').

## D-103 The emulator as a differential check of Directory Sync: where it differs, WorkOS's captures decide

Directory Sync P4.5 (plan §10.4). `bin/poc emulator` now runs `directory-sync` as well as
`headless`. The `@workos/emulate` 0.20.0 emulator has no SCIM endpoint and no route that makes a
directory, so with `TARGET=emulator` the suite seeds it (`seedEmulator` in `conformance/lib/env.mjs`)
with what DS1 provisions through SCIM on TwerkOS: the same organization, directory, four users, two
groups and three group memberships. DS5 (the IdP's changes) is skipped. DS6 reads the seed's events
from the Events API, because the emulator logs them but does not deliver them. The checks that need a
second environment, a token or a group `idp_id` (which the seed file cannot set) run only on TwerkOS.
Every other assertion is the same on both targets. The second directory is seeded `unlinked` (the
SDK's `inactive`), because the seed file cannot make a `validating` one.

Result: DS1 passes, DS5 is skipped, and DS2, DS3, DS4, DS6 and DS7 fail on the emulator. Each fails
where the emulator differs from WorkOS's captured behaviour, and TwerkOS follows WorkOS there. A probe
of the seeded emulator (every route, the Events API, the delete) found the differences below. None of
them calls for a change in TwerkOS:

- **Cursors** are relative (the first page of `limit=1` sets `after`, not `before`). WorkOS's cursors
  are absolute on directories, users and groups (D-101, D-102). DS2 fails here.
- **No `/directories/{id}/users|groups[/{id}]` routes** (404 `not_found`). WorkOS serves them, and the
  Node SDK's `listDirectoryUsers`/`getDirectoryUser` and the Python SDK call them (D-102). DS3 and
  DS7 fail here.
- **Directory users** lack `name`, `job_title`, `emails` and `roles` and list their keys in another
  order (`id` near the end). They carry `groups` on every route and in `dsync.user.created`, and fill
  `raw_attributes`. WorkOS's users have the keys of §6 in WorkOS's order, `raw_attributes` `{}`, and
  `groups` only on the deprecated routes (`captures/dsync/workos-generic-scim.json`, D-102). DS4 and
  DS6 fail here.
- **Validation and errors**: `/directory_users` with no filter answers 200, and `limit=101` is
  accepted. WorkOS answers 422 to both on user lists. An unknown `/directory_groups/{id}` answers
  `entity_not_found` with a body, where WorkOS answers the bare `{"message":"Not Found"}` (D-102).
- **Directories** carry `domain` and no `listMetadata` duplicate. WorkOS's directories have no
  `domain` key, and its list carries both spellings of the list metadata (D-101).
- **The same on both**: 404 `Directory not found: '<id>'.`; `dsync.activated` with `state` `active`
  and `domains`, as WorkOS sends it; `DELETE /directories/{id}` answering 202 `Accepted` and
  delivering `dsync.deleted` in state `deleting`; the memberships kept, no longer
  `directory_managed`.

## D-104 The admin UI's directory routes page as the dashboard does, and settings apply on the next write

P5.1 (Directory Sync plan §8.2). The admin UI's directory users and groups
(`GET /dashboard/directories/{id}/users|groups`) are dashboard lists: newest first unless
`order=asc`, relative cursors, `limit` 25 by default and at most 100 (`DashboardCall.page`), not
the WorkOS API's absolute cursors and 422 above 100 (D-101, D-102), which belong to the wire
contract only. They show what the WorkOS API shows: users in state `active` or `inactive`, never
those deactivated with `delete` or removed by a SCIM `DELETE`; a group's `members` counts the same
users. `search` matches part of the email, the first and last name, or `name`, in any case.

`PATCH /dashboard/directories/{id}` changes only the fields sent. A new name or type moves
`updated_at` (the WorkOS object's), Phase Two's switches do not. The type can change in any state:
the Okta `User-Agent` rule still only corrects a generic directory that is not yet linked (D-6).
Custom attribute overrides and the environment's `dsync-custom-attributes` (now also through
`PUT /dashboard/directory-sync/settings`) are not recomputed over existing directory users: a
user's stored `custom_attributes` follow on the IdP's next write of that user, as D-92 decided for
the setting itself. Recomputing on save is left for later; it needs no schema change.

The admin UI's delete is the WorkOS API's (`Directories.delete`), behind the confirmation phrase
`DELETE DIRECTORY` as the other dashboard deletes. The migration routes of §8.2 come with the
tracker (P7.4).

## D-105 A directory's Events tab: `dsync.*`, its organization, and the time since it was made

P5.2c (Directory Sync plan §8.1). The Events tab shows "the Events page filtered to `dsync.*` and
this directory". Events carry no directory column: `WOS_EVENT` has the organization (`ORG_ID`), and
every `dsync.*` event is emitted with it (`core/Dsync`). An organization has one directory at a time,
and a directory's delete (`dsync.deleted`) comes before the next one is made, so the events of the
directory's organization with a `dsync.` name, from the directory's `created_at` on, are this
directory's. The tab uses the existing `GET /dashboard/events` filters (`events`, `organization_id`,
`range_start`) and needs no server change; a date range the reader picks starts at the later of the
two. The admin UI's Events page and the tab share one component (`EventsBrowser`), so the tab has
the page's search, type filter (only `dsync.*` names offered), detail pane and export.

A filter on `data.directory_id` was not added: it would need a JSON match or a new column on
`WOS_EVENT` for no difference while an organization has one directory. If several directories per
organization come (`docs/not-implemented.md`), add a `DIRECTORY_ID` column then.

The Settings tab edits the name and type in one dialog and Phase Two's five switches (`enabled`,
`email_as_username`, `link_idp`, `adopt_federated_users`, `manage_all_users`) in another, each a
`PATCH` of the fields it holds (D-104). The Delete tab is a danger zone with the typed
`DELETE DIRECTORY`, then the organization's page, whose Features card offers "Set up" again.

## D-106 Directory-managed memberships in the admin UI: a badge, the directory's role read-only, removal refused by the server

P5.3 (Directory Sync plan §8.1). The admin UI's membership rows (`GET
/dashboard/organizations/{id}/members` and `GET /dashboard/users/{id}/memberships`) already carried
WorkOS's `directory_managed` and `custom_attributes` (`Directory.membershipJson`); `dashboard.yaml`
now declares them, and those two lists add two dashboard-only fields (`Members.dashboardJson`):
`directory_id`, the managing directory (null when none manages the membership), for the badge's
link, and `role_from_directory`, true when that directory maps any group to a role
(`DirectoryRoles.inUse`), since it then decides the membership's roles (D-99). The WorkOS API's
membership is unchanged.

The admin UI shows "Directory managed" beside the membership's status on the organization's Users
tab and the user's memberships, linking to the directory. "Edit membership role" is hidden when
`role_from_directory` is true: the directory would set the roles back on its next write of the user,
or on the next mapping change. The API still accepts a role change for such a membership; whether
WorkOS refuses it was not probed (no capture), so the server is left as it is and the admin UI does
not offer it. "Remove from organization" stays offered: the server refuses it with WorkOS's
`organization_membership_directory_managed` (D-95) and the confirmation dialog shows that message,
which is what "refused with WorkOS's message" of §8.1 asks.

Authentication → Directory Sync is the environment's settings page: inactive users `delete`/`keep`
(D-3) and the environment's custom attribute mappings (D-92), on `GET/PUT
/dashboard/directory-sync/settings` (D-104). "Users and Events filters" of the task needed no new
filter: the directory page's Users tab has search, state and group (P5.2a); the Events page's type
filter and the webhook dialog read their names from the server (`Events.TYPES`,
`Webhooks.eventTypes`), which list `dsync.*` since P2.9 (the webhook dialog without the token
events, `Events.EVENTS_API_ONLY`).

## D-107 The Admin Portal's `dsync` intent opens idp-wizard's SCIM wizards

P5.4 (Directory Sync plan §8.3). `POST /portal/generate_link` and the admin UI's setup links accept
`dsync`; `audit_logs`, `log_streams`, `certificate_renewal` and `bring_your_own_key` stay 501. A
`dsync` link signs the IT admin in as the organization's Phase Two admin user, as `sso` does, and
sends them to idp-wizard:

- the organization has a directory: the SCIM wizard of its type, `/wizard/wizard/okta/scim`,
  `/wizard/wizard/entraid/scim`, otherwise the generic `/wizard/wizard/scim/scim`, with `org_id`
  (the routes of idp-wizard 0.64's bundle, `wizards/{okta,entraid,scim}/scim.json`);
- it has none yet: the wizard's provider list with `org_id`, where Okta and Entra ID show their
  SCIM option beside SSO. WorkOS's portal asks for the directory provider first; the wizard's list
  is the nearest page (it has no filter by protocol), so the IT admin could set up SSO from it too.

The wizard writes the organization's SCIM configuration with its own shared secret, which TwerkOS
accepts after its own tokens (D-89), and TwerkOS fills its directory keys on the first read (D-87).
Its type is then `generic scim v2.0`, corrected to Okta's by the first request's `User-Agent`
(D-6); an Entra ID directory made through the wizard stays generic until the admin UI changes it,
because the wizard does not tell the server which wizard it was. The wizard shows Phase Two's SCIM
URL, which works (§5.1). No `dsync` success URL setting is added: idp-wizard reads none
(`urls_applied: false`).

## D-108 scim-bridge's user rules, as WorkOS answers them today: required attributes, types, email choice

P6.1a (Directory Sync plan §10.3). WorkOS's `scim-bridge` lists what WorkOS's SCIM server accepts
(`docs/workos-scim-requirements.md`). A live probe of the generic test directory
(`stack/scripts/workos-live/probe-dsync-requirements.mjs`,
`captures/dsync/workos-scim-requirements.json`) sent each rule's request. The users' part:

| Request | WorkOS |
|---|---|
| Create or PUT without `userName` | 400 `invalidValue`, `'userName' is required` |
| Create with a blank `userName` | 400 `invalidValue`, `Required attributes missing: username` |
| Create with no `emails` entry with a value, `userName` not an address | 400 `invalidValue`, `Required attributes missing: emails`; nothing kept (the corrected create is a plain 201) |
| The same with an address as `userName` | 201; the directory user's `email` is the `userName` (the SCIM response has no `emails`) |
| PUT with no usable email | **404**, `User '<scim id>' not found`, no `scimType` (the doc says `invalidSyntax`); the user unchanged |
| PATCH leaving no usable email | 400 `invalidValue`, `Required attributes missing` |
| PATCH `add`/`replace` with a `null` value | 400 `invalidValue`, `'Operations.<n>.value' is invalid input` |
| `active` a string, `emails` an object, `name.givenName` a number (create, PUT) | 400 `invalidSyntax`, `'<path>' is expected <type>, received <type>` |
| `active: false` on create | 201 (this environment; the doc's soft-delete caveat not seen) |
| No `name` | 201, `first_name`/`last_name` null |
| A malformed primary email | 201, `email` null |
| An entry with no `primary` and no `type` | 201, `email` null, even with an address as `userName` |
| `type: other`, then `type: home` | `email` the home address |

Decisions:

- **`ScimUsers.refuse`** checks, in this order: the JSON types (create and PUT on WorkOS's URL, which
  now reads user bodies as JSON and keeps them, `ScimUsers.BODY_ATTRIBUTE`, as groups do, D-98;
  checked after authentication, so a bad body without a token is still 401), `userName`, a usable
  email (`DirectoryUserFields.hasUsableEmail`: an entry with a non-blank value, or an address as
  `userName`), then the azure GUID rule. Each answer is WorkOS's, including the PUT's 404. Phase
  Two's URL gets the same checks except the types (its body is Metatavu's `User`).
- **A refused create keeps nothing.** WorkOS holds such a user in `validating` with a processing
  error, emits nothing, and merges the corrected create into it. No API shows the held row, so
  TwerkOS keeps none; the corrected create is a plain create either way.
- **A PATCH with a null value** is refused for users and groups alike (`ScimPatch.operations`); it
  replaces the old "needs a value" message for a missing one. A `remove` clears a value.
- **The directory user's `email`** follows WorkOS's choice (`DirectoryUserFields.email`): `primary`,
  else the first `work`, else the first `home`; null when none or when the chosen value is not an
  address; the `userName` when it is an address and no entry has a value. The old fallback to the
  first entry of any type (P2.6's guess, in `DirectoryUserFieldsTest.emailRules`) is withdrawn.
- **A `userName` that is not an address** (scim-bridge's `ACME\jdoe`) is accepted beside an email, as
  on WorkOS. With `SCIM_EMAIL_AS_USERNAME`, on every directory made in TwerkOS, Metatavu refuses it
  (`Invalid email format for userName`), so its copy of the request is named by the directory
  user's email and carries no `emails` (`ScimUsers.namedByEmail`); `RAW` keeps the IdP's
  `userName`. A user with neither an address as `userName` nor a chosen address (only a malformed
  email) still gets Metatavu's 400, where WorkOS accepts it without an email: a Keycloak user needs
  a username.
- **Not probed, guessed:** `'emails.0.value'` and other paths' type errors (only the three above
  are checked), an empty-string `userName` (taken as blank), a PATCH that removes `userName` (the
  PATCH message), the order WorkOS reports several errors in.

## D-109 SCIM user uniqueness: `userName` among the directory's users, the email among its active ones

P6.1b (Directory Sync plan §5.3.3, §10.3). scim-bridge's `workos-scim-requirements.md` says
`userName` is unique per directory case-insensitively and no two active users share an email. The
P6.1a probe covered creates (`captures/dsync/workos-scim-requirements.json`); a second probe of the
generic test directory (`stack/scripts/workos-live/probe-dsync-uniqueness.mjs`,
`captures/dsync/workos-scim-uniqueness.json`) sent the rest:

| Request | WorkOS |
|---|---|
| Create, PUT or PATCH with another user's `userName` in another case | 409 `uniqueness`, `Another user already exists with this username '<userName as sent>'` |
| The user's own `userName` in another case (PUT) | 200 |
| Create with a deactivated user's `userName` | 409; after that user's `DELETE`, 201 |
| Create, PUT or PATCH whose primary email an active user has, in another case | 409 `uniqueness`, `Another user already exists with this email '<email lowercased>'` |
| The same address as a second, non-primary entry | 201: only the chosen email counts |
| No `emails`, the address as `userName` | 409: it is the user's email (D-108) |
| The address as `userName` beside another email | 201 |
| Create with a deactivated user's email | 201 |
| Reactivating (PATCH or PUT `active: true`) the deactivated user while another active user has its email | 409 `uniqueness`; the user stays deactivated |
| The REST API's `email` | lowercased (`uq-md-…` for `uq-mD-…`) |

Decisions:

- **`ScimUsers.taken`**, after `refuse` on a create, PUT and PATCH: the `userName` against the
  directory's other users not `removed`, then, when the user is active after the write, the email
  WorkOS chooses (`DirectoryUserFields.email`) against its other `active` users. Both are compared
  lowercased through two new columns of `WOS_DIRECTORY_USER`, `USER_NAME` and `EMAIL` (changelog
  `jpa-changelog-workos-20261219.xml`, indexed by directory, not unique because the state decides
  which rows count), kept by every write and filled for older rows at start-up
  (`DirectoryUsers.backfillKeys`). The details are WorkOS's. A user that no write has described
  (first seen through a list, D-91) has no `RAW` and counts for neither until the IdP writes it.
  Not probed, decided: an inactive result (a create or PUT with `active: false`) skips the email
  check, as only active users hold their email.
- **The directory user's `email` is lowercased**, as WorkOS's REST API shows it.
- **Metatavu's copy carries no `emails`** whenever `SCIM_EMAIL_AS_USERNAME` is on, not only when
  `userName` is not an address (D-108). Metatavu then stores only `userName`, but its create checks
  the realm for `emails[0]` and refused a user whose address another user had only in `RAW` (the
  test's case: the address as one user's `userName`, then another user's email); its PUT refuses
  `emails` that differ from `userName`, which WorkOS accepts.
- **SCIM responses show the IdP's `userName` and `emails`** from `RAW` (`ScimIds.outbound`), as
  WorkOS echoes them, not Metatavu's copy named by the email. A `RAW` without `emails` keeps
  Metatavu's (WorkOS answers none there: not followed, no client known to read it).
- **Left as is:** the Keycloak user is still named by an address (the `userName` or the chosen
  email), unique in the environment. Where WorkOS sees no clash but two users of the directory would
  need the same Keycloak username (a deactivated user named by its email through a non-address
  `userName`, and a new user with that email and another non-address `userName`), Metatavu's 409
  `User already exists with username` stands. So does its check against users outside the
  directory (another organization's, or the environment's own), which WorkOS cannot see.

## D-110 SCIM group identity: the current `externalId`, else the current `displayName`; WorkOS's schema errors and 413

P6.1c (Directory Sync plan §5.4, §10.3). scim-bridge's `workos-scim-requirements.md` says WorkOS
identifies a group by `externalId`, else `displayName`, refuses a collision with 409, and keeps the
identity "sticky across renames", which looked at odds with D-98's "names repeat". D-98's duplicate
names all had `externalId`s. A probe of the generic test directory
(`stack/scripts/workos-live/probe-dsync-group-identity.mjs`, `captures/dsync/workos-group-identity.json`,
run three times) settled it; with `workos-scim-requirements.json` (P6.1a's run):

| Request | WorkOS |
|---|---|
| Create without `displayName` | 400 `invalidValue`, `'displayName' is required` |
| Create with `displayName: ""` | 400 `invalidValue`, `'displayName' is string must contain at least 1 character(s)` |
| Create with `displayName: " "` | 201 |
| Create without `externalId`, named as another such group | 409 `uniqueness`, `Another group already exists with this ID '<name>'` |
| The same name in another case | 201 (exact comparison) |
| Create with an `externalId` equal to a name-only group's name, or named as another group's `externalId` (no `externalId` of its own) | 409, the same text: one identity space |
| Create named as a group that has an `externalId` | 201 |
| Create with a name-only group's name after its rename, waiting 8 s | 201; its new name 409 |
| The same, at once after the rename | 409 on the old name in some runs: WorkOS's index lags its writes by seconds |
| Create after the group's `DELETE` (8 s) | 201 |
| PATCH or PUT renaming a name-only group onto another's name | 204 / 200: renames are not checked |
| PATCH `externalId` onto another group's | 409 `uniqueness`, `Another group already exists with this external ID '…'` |
| Create with a group's former `externalId` (8 s after the change) | 201 |
| A member `value` of `""`, a number, missing | 400 `invalidValue` `'members.0.value' is string must contain at least 1 character(s)`; `invalidSyntax` `'members.0.value' is expected string, received number`; `invalidValue` `'members.0.value' is required` |
| A body over 2,000 KB | 413, body `{"message":"Payload Too Large"}` |

Decisions:

- **A group's identity is its current `externalId`, else its current `displayName`**, compared
  exactly (`DirectoryGroups.withIdentity`, `identity`). A create that takes a live group's identity
  is refused with WorkOS's 409 and text. The "sticky" rename of scim-bridge's doc is the lag above,
  which TwerkOS does not reproduce: it answers as WorkOS does once settled. The identity is not
  `IDP_ID`, which keeps the create's name through renames (D-100).
- **Renames are not checked**; a PUT or PATCH is checked only on `externalId`, against other groups'
  `externalId`s, now with WorkOS's "external ID" text (D-98's PATCH 409 had "ID"). PUT was not
  probed; it answers as PATCH.
- **Schema errors are WorkOS's**: `displayName` missing, not a string (`invalidSyntax`, the
  `expected …, received …` text of D-108) or empty; `externalId` not a string; on a create or PUT,
  `members` an array of objects whose `value` is a non-empty string. A PATCH's member values are
  not checked (unprobed): a value naming no user is dropped (D-98).
- **413 for a body over 2,000 KB** (2,048,000 bytes, as Node's body parser reads "2000kb") on every
  SCIM write of WorkOS's URL, read from `Content-Length` before the token is looked at
  (`WorkOSScimResource.tooLarge`). A chunked body without a length is not limited beyond Quarkus's
  own limit. Phase Two's URL keeps Phase Two's behaviour.
- A group body that Metatavu's `Group` cannot read (a `members` that is no array of objects) is
  passed on empty, and `ScimGroups` refuses it from the kept body, as `ScimUsers` does (D-108).

## D-111 scim-bridge's IdP simulator as a client: run through `PUBLIC_URL`; WorkOS's event stream coalesces; a second directory's users refused

P6.2 (Directory Sync plan Phase 0.7, §10.3). scim-bridge 0.4.5 in `DEMO_MODE`, unchanged, drives
its bundled demo directory with an IdP simulator. Phase 0.7 asked whether that simulator can act as
an IdP against a TwerkOS directory.

- **Not by repointing the demo directory.** The simulator drives only the demo directory, and only
  while both of its legs are the bridge's bundled fakes (`drivableDemoDirectory`, a safety check
  against provisioning a real directory without panel credentials); the proxy checks the row again
  on every simulator request. **It does through `PUBLIC_URL`**: the simulator sends to
  `PUBLIC_URL` + `/scim/v2`, not to the proxy's loopback address, so
  `stack/scripts/scim-bridge-demo.mjs` starts the bridge with `PUBLIC_URL` at a forwarder of its own
  that sends each request to the target directory's SCIM URL with the target's token. The bridge's
  proxy is never in the path; the bridge's own migration modes are not exercised (they need an
  imported directory and the panel).
- **The same run on both targets** (the simulator's seed, then each of its verbs once, and on the
  stack 15 s of its random churn): every request answered as WorkOS answered it, the error bodies
  WorkOS's, the API's users, groups and members the simulator's
  (`conformance/evidence/twerkos/directory-sync/P6.2-scim-bridge.json`, 20 checks;
  `captures/dsync/scim-bridge-demo-workos.json`). The simulator names a group's `externalId` after
  its display name, so its churn re-creates a renamed group's old name with the renamed group's
  `externalId`; WorkOS and TwerkOS both refuse it with 409 (D-110). The fixed run now includes it.
- **WorkOS's event stream coalesces changes made seconds apart.** The fixed run makes 20 changes.
  WorkOS published one event per change in the first of three runs, the same counts TwerkOS emits
  (D-96, D-100). In the second it left out one `dsync.group.user_added`, and in the third five events
  (a user's create, `user_added` and deactivation, another user's `updated` and `user_removed`).
  These were missing for good, read minutes later, not late. **Decision:** TwerkOS keeps one event per
  change. An application that applies events to a store ends in the same state either way. The
  script checks TwerkOS against the one-per-change counts and records WorkOS's without checking
  them.
- **A second directory's users are refused.** The second stack run made a new organization and
  directory in env-c, and every seeded user got Metatavu's 409 `User already exists with username`:
  the first run's directory had made Keycloak users with those addresses. Keycloak usernames and
  emails are unique in the environment. D-109 left this check as it is, for users outside the
  directory. On WorkOS, directory users belong to their directory, and the same person in two
  directories is two directory users. The case is common: one IdP provisioning two organizations'
  directories, and a directory deleted and set up again, since P4.1 keeps the Keycloak users and
  their now-unmanaged memberships. **Open, task P6.2b:** what a SCIM create does when the address
  already has a Keycloak user in the environment. Metatavu's own adoption (`adoptFederatedUsers`)
  covers only users linked to an identity provider. Until P6.2b, the script's stack run removes the
  Keycloak users it made (exactly the `userName`s its 201 creates sent), so reruns start clean.

## D-112 A SCIM create for an address the environment already has: taken by the user's organization or its verified domain, the profile left alone

P6.2b (Directory Sync plan §5.3.3, D-111). A SCIM create whose `userName` or email already has a
Keycloak user outside the directory got Metatavu's 409 `User already exists with username`: the same
person provisioned by a second organization's directory, by a directory deleted and set up again
(P4.1 keeps the Keycloak users and their memberships), or a user who signed up first. Metatavu's
own adoption (`SCIM_ADOPT_FEDERATED_USERS`) covers only members linked to one of the organization's
identity providers under the identity the request names.

What WorkOS does:

- **Directory Sync alone does not touch User Management.** A live probe
  (`stack/scripts/workos-live/probe-dsync-existing-users.mjs`, `captures/dsync/workos-existing-users.json`)
  of the generic and Okta test directories: a create for an address nobody has made no User
  Management user; a create for the address of a user made through the User Management API answered
  201 and left that user and its memberships as they were, through a deactivation and a `DELETE`;
  the same address in two directories of different organizations, 201 in both. (In passing: an Okta
  directory refuses an `externalId` that is not an Okta user ID, with 400 `invalidValue` and the
  detail ``externalId must be an Okta user ID (e.g. `00u...`) for Okta SCIM v2.0 directories.``; a
  13-character `00u…` value was refused and a 20-character one accepted. TwerkOS has no such rule:
  task P6.2c.)
- **Directory Provisioning**, AuthKit's feature that WorkOS support turns on for a whole team
  (workos.com/docs/authkit/directory-provisioning, read 18 Dec 2026), is what TwerkOS's directories
  do: each directory user is linked to an AuthKit user and a `directory_managed` membership in the
  directory's organization. AuthKit users' emails are unique, so a directory user whose email a user
  already has is linked to that user. A directory made again matches each directory user to an
  existing membership of the organization by email and links it in place
  (`organization_membership.updated`). A user on one of the organization's verified domains becomes
  an active member; anyone else a **pending** member with an invitation email. Names reach the
  user's global profile only when the organization captures the user's email domain, and an email
  change only under the same authority; otherwise existing users keep their names and email.

Decisions:

- **A create takes the existing Keycloak user** (`ScimUsers.adopt`) when the request names exactly
  one user (by `userName` and by the email Metatavu would store, as Metatavu's adoption finds it),
  that user is not a service account, Phase Two's own adoption does not take them, and either the
  organization already has the user as a member (a deleted directory's user, an invited or
  signed-up member, an earlier directory's deactivated user) or the user's email is on one of the
  organization's verified domains. The user becomes this directory's directory user (new
  `scim_user_…` and `directory_user_…` ids, `RAW` the request, `dsync.user.created`), a member if
  not already (`organization_membership.created`; for a member, `organization_membership.updated`,
  the membership directory-managed and active again), and gets `scim-managed` so that SCIM finds
  them. 201 as a create.
- **Everyone else stays refused** with Metatavu's 409. Adopting a user outside the organization and
  its verified domains would let an IdP claim any account of the environment by naming its email.
  WorkOS invites such a user (pending); TwerkOS has no invitation path in its SCIM create, and makes
  every new directory user an active member whatever the domain. Both are owner questions
  (`needs-owner.md` §19), defaults: as now.
- **The profile is left alone.** An adopting create writes nothing on the Keycloak user (names,
  email, username, email verification) and adds no identity provider link (Phase Two's
  `SCIM_LINK_IDP` runs only in Metatavu's create). The membership is marked
  `workos.directory_adopted`, and that directory's later PUT, PATCH and create-after-`DELETE` reach
  only the directory user (`RAW`, the WorkOS API's fields), not Metatavu: an IdP that did not make
  the account cannot rename it or move its email, as WorkOS's capture rule keeps it. A user's
  creating organization is the user attribute `workos.directory_org`, set by Phase Two's create
  through TwerkOS; its directories own the profile, so a directory made again by the same
  organization writes it as the first did. Users made before this change have no such attribute:
  a directory made again adopts them without the profile (safe, and their directory user is right).
  Not followed: the SCIM response of an adopted user shows the Keycloak user's names, not the IdP's
  (Metatavu's `User` is rebuilt from the Keycloak user; `userName` and `emails` already come from
  `RAW`, D-109).
- **Domain capture is not modelled**: a verified domain is enough to take the user, but never to
  write their profile, which is stricter than WorkOS's capture rule.
- **`scim-bridge-demo.mjs`** on the stack now reuses one organization, "scim-bridge demo", deletes
  the earlier run's directory and sets up a new one, and keeps the Keycloak users it made (its
  cleanup, D-111, is gone): from the second run on, its seeded users are taken back by the new
  directory. A second organization cannot take them, because `acme.test` is the fixture
  organization Acme's verified domain and domains are unique among organizations.

## D-113 Okta and Azure directories require the IdP's own user ID as `externalId`

P6.2c (Directory Sync plan §4.4, §5.3.3, D-112). D-112's probe saw an `okta scim v2.0` directory on
WorkOS refuse an `externalId` that was not an Okta user ID. A second live probe
(`stack/scripts/workos-live/probe-dsync-okta-external-id.mjs`,
`captures/dsync/workos-okta-external-id.json`) pinned the rule down:

- An Okta directory accepts exactly `00u` followed by 17 letters or digits (mixed case, all
  digits, all lower case). It refuses 19 and 21 characters, 13 and 30, `00U…`, `0oa…`, `00g…`,
  `01u…`, a hyphen or underscore, a leading space, `00u` alone, an email, a GUID, the empty string,
  and **no `externalId` at all**. Every refusal is 400 `invalidValue` with
  ``externalId must be an Okta user ID (e.g. `00u...`) for Okta SCIM v2.0 directories.``
- The rule holds on PUT (a non-Okta value, and a body without `externalId`) and on PATCH (with a
  path and pathless). A PATCH that leaves a valid stored ID alone (`active: false`) is accepted.
- An Azure directory also refuses a create **without** `externalId` and with the empty string
  (its GUID text); an upper-case GUID is accepted. TwerkOS let a missing `externalId` through on
  Azure.

Decisions:

- `ScimUsers.refuse` checks the result of every create, PUT and PATCH (the IdP's view, `RAW` after
  the PATCH): an Azure directory's `externalId` must be a GUID and an Okta directory's must match
  `^00u[A-Za-z0-9]{17}$`, a missing one refused on both, with WorkOS's detail. Generic directories
  take any `externalId`, or none.
- A directory whose type changes to Okta or Azure (the dashboard's `PATCH`, or Okta's
  `User-Agent` typing an `unlinked` generic directory, D-87) refuses later writes of users stored
  without such an ID, as WorkOS's PUT without one shows. A type change itself was not probed on
  WorkOS.
- The tests, the Node `directory-sync` suite and the admin UI's e2e spec now send Okta user IDs to
  their Okta directories (the Node suite derives one from the address).

## D-114 Okta's SCIM test files: plain JSON, list `schemas`, WorkOS's 401; deactivation differs by directory type

P6.3 (Directory Sync plan §10.3). Okta's two SCIM 2.0 test files are ported to
`conformance/scim/okta-scim.test.mjs` (`node:test`, no SDK): the SPEC file's twelve requests and
assertions against a generic directory, and the CRUD file with each Okta API step replaced by the
SCIM requests Okta sends for it (`okta-to-workos.json`), against an Okta directory.
`OKTA_SCIM_TARGET=workos` runs the same file against WorkOS's generic and Okta test directories
(`captures/dsync/workos-okta-scim-files.json`). WorkOS passes the SPEC file. On TwerkOS it found
three differences, now fixed on WorkOS's URL:

- A SCIM write sent with `Content-Type: application/json` (the SPEC file's creates) answered 415.
  `WorkOSScimResource`'s write endpoints now take `application/json` as well as
  `application/scim+json`, as WorkOS does.
- User lists had no `schemas` (Metatavu's `UsersList` has no field for it), and the SPEC file
  requires `urn:ietf:params:scim:api:messages:2.0:ListResponse`. `ScimIds.outbound` now answers a
  user list with `schemas`, `totalResults`, `Resources`, `startIndex`, `itemsPerPage`, WorkOS's
  key order (on Phase Two's URL too, since RFC 7644 calls for `schemas` there as well).
- A refused credential answered `{"error":"Invalid bearer token"}`. On WorkOS's URL it now answers
  WorkOS's `{"schemas":[…Error],"detail":"Unauthorized","status":"401"}`, for TwerkOS's token check
  and Phase Two's alike. Phase Two's URL keeps Phase Two's answer.

The CRUD file found something new on WorkOS. A probe
(`stack/scripts/workos-live/probe-dsync-deactivated-reads.mjs`,
`captures/dsync/workos-deactivated-reads.json`) deactivated a user on each test directory three
ways (pathless PATCH, PATCH `path: active`, PUT), and on the Okta directory with and without Okta's
`User-Agent`. **The directory type decides, not the request:**

| After `active: false` | generic | okta | azure |
|---|---|---|---|
| `GET /Users/{id}` | 200, `active: false` | 404 | 200, `active: false` |
| `userName` / `externalId` filter | finds it | `totalResults` 0 | finds it |
| create with the same `userName` (and `externalId`, D-116) | 409 `uniqueness` | 201, a new SCIM id | 201, **the same SCIM id**, active again |
| PATCH `active: true` on the id | 200 | 404 | 200 |

So D-94's table holds for generic directories only. On an Okta directory a deactivation removes
the SCIM user as `DELETE` does, and Okta's own CRUD file fails its "Verify if user is deactivated"
step on WorkOS. On an Azure directory, a create naming a deactivated user's `userName` reactivates
that user.

Decisions:

- The port asserts WorkOS's answers. Where Okta's file expects something else (200 with `active:
  false` after an Okta deactivation), the test says so and asserts WorkOS's 404. The reassignment
  is modelled as Okta's lookup by `userName` (now empty) followed by a create.
- P6.3 is split. P6.3a is the port and the three fixes above. P6.3b: an Okta directory's
  deactivation (PATCH or PUT) removes the SCIM user as `DELETE` does (D-94's `removed`), with the
  directory user's events and membership as for a deactivation. P6.3c: an Azure directory's create
  that names a deactivated user's `userName` reactivates that user. The probe did not read the
  WorkOS API or the events for these cases. P6.3b and P6.3c probe them first.

## D-115 An Okta directory's deactivation removes the SCIM user, as `DELETE` does

P6.3b (Directory Sync plan §5.3.3). D-114 found that WorkOS's Okta directory forgets a deactivated
user on SCIM. A second probe (`stack/scripts/workos-live/probe-dsync-okta-deactivation.mjs`,
`captures/dsync/workos-okta-deactivation.json`) read the WorkOS API and events around it, with a
group of two users, one deactivated by Okta's pathless PATCH and one by PUT:

- The SCIM answer to the deactivation is 200 with `active: false`; then `GET /Users/{id}`, the
  PATCH that would reactivate it and a `DELETE` answer 404.
- The API: the directory user is 404 by its `directory_user_…` id and gone from the directory's and
  the group's user lists. The SCIM group has no members left.
- Events: one `dsync.user.deleted`, with the user as it was (`state: active`); no
  `dsync.group.user_removed` (as for a `DELETE`, D-100). The real Okta capture
  (`okta-to-workos.json`, the unassign) had the same single `dsync.user.deleted`.
- Okta's create of the same `userName` after it: a new `scim_user_…` id, a new `directory_user_…`
  id, `dsync.user.created`, in no group.

That is TwerkOS's `DELETE` (D-94's `removed`) in every point. Decisions:

- `ScimUsers.lifecycle`: on an `okta scim v2.0` directory, `active: false` (pathless PATCH, PATCH of
  `active`, PUT, or a create with it) removes the directory user (`DirectoryUsers.remove`, out of
  its groups) and deactivates the membership, ending the user's sessions in the organization. The
  write's response still shows `active: false`, as WorkOS's does. The Keycloak user stays enabled.
  Generic and Azure directories keep D-94's rules.
- `dsync-inactive-users = keep` does not change it. WorkOS's test environment deletes inactive
  users, so the probe could not see the setting at work on an Okta directory. A kept `inactive` user
  would sit beside the new directory user Okta's reassignment creates, with the same email. The
  question is in `needs-owner.md` §19.
- `ScimProvisioningTest.deactivationAndDeleteActOnTheDirectoryUserAndMembership` ran on an Okta
  directory with the generic rules; it now runs on a generic directory, where WorkOS's captures
  (`workos-user-lifecycle.json`, `workos-deactivated-reads.json`) show those rules. The Okta rules
  have their own case.
- `okta-scim` is now in `bin/poc test`'s default suites.

## D-116 An Azure directory's create naming a user's `externalId` is a PUT to that user

P6.3c (Directory Sync plan §5.3.3). D-114's table said an Azure directory's create "with the same
`userName`" as a deactivated user reactivates it. Its probe sent the same `externalId` too, so it
could not tell the two apart. A second probe
(`stack/scripts/workos-live/probe-dsync-azure-reactivation.mjs`,
`captures/dsync/workos-azure-reactivation.json`) did, on the Azure test directory, with users A and
B in a group and A deactivated by Entra ID's PATCH:

- A create with A's `userName` and a **new** `externalId`: 409 `uniqueness`, the generic rule
  (D-109). The same while A is active.
- A create with A's `externalId` (its `userName` upper-cased, or with new names, title and a second
  email): 201, A's SCIM id, `active: true`, and the create's body in full (the upper-cased
  `userName`, the new names and emails). The API: a new `directory_user_…` id, back in A's group;
  events `dsync.user.created` and `dsync.group.user_added`. That is a PUT with `active: true` on a
  deleted directory user (D-94, D-100).
- A create with A's `externalId` and **another** `userName` while A is active: 201, A's SCIM id, A
  renamed; the same directory user, `dsync.user.updated` with `previous_attributes.email`.
- A create with the `externalId` of deactivated B and a new `userName`: B reactivated under the new
  name (same SCIM id, new directory user).
- A create with `active: false` for deactivated A: 201, A's id, still deactivated, the body
  replaced, no event.

So the match is by `externalId` (Entra ID's object ID), not `userName`, and the create is answered
as a PUT. Decisions:

- `ScimUsers.create`: on an `azure scim v2.0` directory, after the request checks of D-108/D-113
  and before the uniqueness check, a create whose `externalId` is the `IDP_ID` of a directory user
  of the directory that the IdP has not deleted (`removed`) is a PUT to that user (`replace`: the
  PUT's uniqueness, adoption and lifecycle rules and events), answered 201 with the user's SCIM id
  and `Location`. With several such rows (possible from before this rule) the oldest is taken.
- Generic directories keep D-94 (a duplicate `externalId` is a new user); an Okta directory's
  deactivated user is `removed` (D-115), so its re-create is a new user, as WorkOS's probe showed.
  Whether an Okta directory's create matching an **active** user's `externalId` also updates it is
  unprobed.
- D-114's table row for Azure reads "create with the same `userName` and `externalId`".

## D-117 Importing WorkOS directories: three steps, placeholder SCIM ids, D-112's rule for existing users

P7.1 (Directory Sync plan §7.2). Plan §7.2 had one import step `directories` and `SCIM_ID` "empty
until the token is known". The code showed otherwise:

- **Three steps.** `Importer` pages one list per step with one cursor, so the import is
  `directories`, `directory_users`, `directory_groups` after `memberships`. The last two read one
  list per imported SCIM directory (`Importer.perDirectory`, cursor `directory|after`, as the
  per-organization steps). A group's item carries `member_ids` from `?group=`, so a change of
  members changes its source hash and is applied on a re-run.
- **SCIM ids.** `WOS_DIRECTORY_USER.SCIM_ID` and `WOS_DIRECTORY_GROUP.SCIM_ID` are NOT NULL and
  unique in their directory (P2.1, P3.1); a nullable unique column counts two NULLs as a duplicate
  on some vendors (the reason D-86 gave for `IDP_ID`). So an imported row gets a placeholder
  `scim_user_…`/`scim_group_…` and a new column `IMPORTED` (changelog 20261220): null for a row
  TwerkOS's SCIM made, `unmapped` for an imported row whose SCIM id is the placeholder, `mapped`
  once §7.3 sets WorkOS's id. An IdP write through TwerkOS clears `unmapped`, since the IdP then
  holds the id TwerkOS answered. P7.3's mapping and P7.4's "mapped / total" read this column.
- **`RAW`.** WorkOS's REST API shows `raw_attributes: {}`, so until §7.3 reads WorkOS's SCIM
  record, `RAW` is a SCIM user built from the REST fields (`externalId`, `userName` from `username`
  else the email, `name`, the email as primary work email, `title`, `active`), so the API shows
  what WorkOS showed. `custom_attributes` are stored as WorkOS computed them. A group's `RAW` has
  its `displayName`, and its `idp_id` as `externalId` only when it is not the name (WorkOS uses the
  name for a group sent without one, Phase 0.8). A `mapped` row keeps its `RAW` on a re-run.
- **Existing users.** Plan §7.2 said "match by email in that organization". The import takes the
  user with the email when the organization has the user as a member or the email is on one of
  its verified domains, as a SCIM create does (D-112), and marks the membership adopted unless the
  directory made the user; another user with the email fails the item as a conflict, as the other
  kinds' conflicts do. A user with no match is created, owned by the directory (D-2, D-112).
- **Types.** A type ending in `scim v2.0` is imported with WorkOS's type as it is (OneLogin,
  JumpCloud and others included, served as generic); any other type is recorded as skipped "not
  supported" and its users and groups are not read. The directory keeps WorkOS's state (`linked`)
  but has no token, so its SCIM URL answers 401 (D-88) until §7.3 learns one.
- **Ids across environments.** `WOS_ID_MAP`'s public id is global: a WorkOS directory id already
  held by another environment fails the item as a conflict rather than leaving the directory
  unreachable by id.
- The stub serves `/directories[/{id}]`, its `users` and `groups` (with `group`, `idp_id`, `email`,
  `user` filters), the deprecated `/directory_users` and `/directory_groups`, and appends the
  `dsync.*` events WorkOS would list for its fixtures (for P7.2). Its cursors are relative; WorkOS's
  are absolute (D-101, D-102); the two agree for `order=asc`, the only order the import uses.
- Found on the way: changelog 20261219 named its `USER_NAME` index `IDX_P2_WOS_DIRECTORY_USER_5`,
  the name 20261217 had already given the `(REALM_ID, ORG_ID)` index, so its precondition marked it
  ran without creating it. Changelog 20261220 creates it as `IDX_P2_WOS_DIRECTORY_USER_7`.

## D-118 The live sync's `dsync` family: re-read, import again, stop once verified

P7.2 (Directory Sync plan §7.2). `EventSync` follows the ten `dsync.*` events (`dsync.activated`,
`dsync.deleted`, `dsync.user.created/updated/deleted`, `dsync.group.created/updated/deleted`,
`dsync.group.user_added/user_removed`) in the same `events` filter as the other families: a live
read of WorkOS's Events API with all 40 names answered 200 with `dsync.*` events among them.
`dsync.token.*` is not followed (tokens are never exported, §7.3).

- **Handlers re-read** as the other families do: the directory (`/directories/{id}`), the
  directory user (`/directories/{id}/users/{userId}`), the group (`/directories/{id}/groups/{groupId}`)
  with its members from `?group=`. A present object goes through P7.1's import entry points
  (`importDirectory`, `importUser`, `importGroup`), so the sync and the import write the same
  rows. A 404 means gone: the directory is deleted as `DELETE /directories/{id}` deletes it (members
  kept, no longer directory-managed, D-101; no events, the session carries `workos.import`), the
  directory user becomes `removed` and leaves its groups (`DirectoryUsers.importRemove`, as a SCIM
  `DELETE`; the membership is the `organization_membership.*` events' to change), the group goes
  with its members (`DirectoryGroups.importDelete`). A user or group event whose directory is not
  here yet imports the directory first; a member whose own event has not arrived is imported with
  its group.
- **A user WorkOS made again.** WorkOS gives a new `directory_user_…` id after a delete and a
  re-create, and on a reactivation under its default of deleting deactivated users (D-94). The
  table keeps (directory, user) unique, so `importUser` drops the old row when it is `removed` or
  `deleted`; an active or inactive one is still a conflict.
- **Conflicts and other types are recorded, not failed.** A directory user the import may not
  take (D-117's rule) is recorded as `ignored` with "conflict: …"; a non-SCIM directory's events as
  `ignored` with "not supported". A handler result `ignored: <why>` now keeps the reason in the
  event row's `message`. Failing them would hold the cursor and, after five attempts, fail the
  migration over an item the import has already listed.
- **`verified`.** Plan §7.5's tracker table arrives with P7.4. Until then, and as the source P7.4's
  status should read, a directory is `verified` once it has had an authenticated SCIM request at
  TwerkOS: `workos.directory.last_request_at`, which only `Directories.seen` writes
  (`Directories.verified`). An imported directory has no token, so nothing reaches it before the
  token is entered, generated or checked (§7.3). From then on every `dsync.*` event for it,
  `dsync.deleted` included, is recorded `ignored` with "verified": TwerkOS is the source, and the
  customer deleting the WorkOS directory does not delete TwerkOS's.
- The stub gained `updateDirectoryUser`, `deleteDirectoryUser` (memberships dropped without
  removals, D-100), `removeGroupMember`, `deleteDirectoryGroup` and `deleteDirectory`
  (`dsync.deleted` with `state: deleting`, as `Dsync.deleted` sends).

## D-119 A migrated directory's token checked against WorkOS: the fallback's window, 503 when WorkOS cannot answer

P7.3a (Directory Sync plan §7.3, method 3; D-4). An imported directory gets
`workos.directory.workos_scim_url`, `{WorkOS API base}/scim/v2.0/{external_key}` (Phase 0.1: the
generic test directory's SCIM URL is on `api.workos.com` with the `external_key` as segment; that a
directory set up on a custom API domain also answers on `api.workos.com` is assumed, unchecked). A
directory made in TwerkOS has no such key and never asks WorkOS.

- **The window.** D-4 says "until the migration is finished plus 14 days", the same window as the
  password fallback (O-9). The plan's §5.5 had a component key `workos_check_until`; the code reads
  the migration row instead (`Migration.fallbackOpen`, now shared with
  `LegacyPasswordCredentialProvider`): open while importing, syncing, paused or failed, and in
  cutover or finished until `fallback_until`. So the cutover's `fallback_days` ends both, and a
  cancelled or draft migration checks nothing. No key to keep in step.
- **The context.** An imported directory has Phase Two's `EXTERNAL` mode with no secret, so Phase
  Two refuses its configuration and TwerkOS answered 401 before any token (D-88). It now builds the
  context when the directory has tokens or the check applies, and `verifyPermissions` checks a
  bearer value that matches no stored hash with one `GET …/Users?count=1` (Phase 0.3;
  `ScimTokenCheck`, `WorkOSClient.scimTokenStatus`, 5 s, no retry). WorkOS's 200 stores the token
  (`source: workos`, with `dsync.token.created` on the Events API as any stored token) and the
  request goes on; that first authenticated request also makes the directory `verified` (D-118).
- **Refusals.** Any 4xx other than 429 is a refusal: 401, cached 5 minutes by a SHA-256 of realm,
  organization and token (only digests are kept). A request without a bearer token asks nothing.
- **WorkOS cannot answer.** A network error, a 429 or a 5xx is not a verdict on the token: a 401
  could make Okta or Entra ID stop provisioning on a credential error, so TwerkOS answers 503 with a
  SCIM error body and `Retry-After: 60`, uncached. The same 503 when the directory has had 10 checks
  in the current minute (the per-directory rate limit), which also keeps a flood of guessed tokens
  from reaching WorkOS.
- **Concurrency and the limit.** A token WorkOS has just accepted is kept as accepted in memory for
  5 minutes, so requests arriving before the stored hash commits neither ask WorkOS again nor store
  it twice. A revoked learned token is thus accepted for up to 5 more minutes, and then learned
  again from WorkOS while the window is open: revoking does not lock out the IdP's WorkOS token
  during the window. A directory that already has two tokens (WorkOS's limit) learns no third; its
  unknown tokens are refused without asking WorkOS.
- The caches are per node: in a cluster each node may ask WorkOS once for the same token.
- `WorkOSStub` serves `/scim/v2.0/{external_key}/Users` with a token per directory
  (`Env.scimToken`), WorkOS's SCIM 401 body for any other, and records each request without its
  token. Its list is empty for now; P7.3c's mapping needs its users and groups.

## D-120 The operator's entered token: checked against WorkOS at any time, only for an imported directory

P7.3b (Directory Sync plan §7.3, method 1). `POST /dashboard/directories/{id}/tokens` with a
`value` stores the bearer token the IdP already holds, as scim-bridge's "Existing IdP bearer token"
does; without a body the route generates a token as before.

- **Checked first.** `ScimTokenCheck.enter` sends the same `GET {workos_scim_url}/Users?count=1`
  as method 3 (D-119). WorkOS's 200 stores the hash with `source: entered` (and
  `dsync.token.created`); the response is the stored token's JSON, never the value. Any other 4xx
  is 422 on `value`; a network error, 429, 5xx or the directory's 10 checks a minute (shared with
  method 3) is 503 `workos_unavailable`. A token the directory already holds is 409
  `directory_token_exists`, and a directory with two tokens 409 `directory_token_limit`, both
  without asking WorkOS.
- **No window.** Method 3's window (the password fallback's) limits what an unattended IdP request
  can teach TwerkOS. An operator entering a token is an admin action with
  `manage_identity_providers`, and WorkOS itself is the check, so it works whenever WorkOS still
  serves the directory, before or after the cutover.
- **No caches.** An operator who retries a refused token is asked again (the rate still applies);
  an accepted one is put in method 3's accepted cache and taken off its refused one, so a SCIM
  request racing the commit neither stores it twice nor gets a stale 401.
- **A directory made in TwerkOS** has no WorkOS SCIM URL to check against. Storing an unchecked
  operator-chosen secret would let a weak or reused value become a SCIM credential, which WorkOS
  never allows (its tokens are always minted). Such a directory answers 422 `not_migrated` on
  `value`: generate a token instead.
- Value rules: a string of printable ASCII without spaces, at most 512 characters (WorkOS's are 28);
  surrounding whitespace stripped, since a pasted token often carries it.

## D-121 Mapping a migrated directory's SCIM ids: a job after the token is accepted, a lazy read with the request's own WorkOS token

P7.3c (Directory Sync plan §7.3, "Mapping the SCIM ids"). A live read probe
(`probe-dsync-scim-reads.mjs`, `captures/dsync/workos-scim-reads.json`) settled what the plan
assumed: WorkOS's SCIM lists page with a 1-based `startIndex` (0 read as 1) and `count` (1000
accepted), a page past the end is empty with `totalResults`; `/Users/{id}` and `/Groups/{id}`
answer the record or 404. A user's record is the IdP's body plus `id` and `meta` (the enterprise
schema in `schemas`); a group's also lists `members`. The REST API's `username` is null even when
the SCIM `userName` is the email, and a group sent without `externalId` has its name as `idp_id`.

- **The job** (`core/migration/ScimIdMapping`) starts where WorkOS has just answered 200 for the
  token, in both methods (`ScimTokenCheck.check` and `enter`), when the directory has `unmapped`
  rows. It runs after the commit (`Background.afterCommit`), so a refused or rolled-back request
  starts nothing, and holds the token only in its own memory. It pages `/Users` then `/Groups`
  (`count` 100) and maps each page in its own transaction, stopping when no `unmapped` row of the
  kind is left. One job per directory per node. WorkOS failing (any status but 200) ends it with a
  warning; the rest is left to the lazy path.
- **Matching a user** (`DirectoryUsers.mapScim`): only `unmapped` rows of the organization, never
  `removed`. By `externalId` = `IDP_ID`; when none, by `userName`, then by the chosen email, both
  lowercased, but only among rows without an `IDP_ID` (a row with another `IDP_ID` is another of
  the IdP's users, whatever its email). Several candidates are narrowed by `userName` then email;
  a match that stays ambiguous maps nothing. The row takes WorkOS's `scim_user_…` id and the record
  without `id`, `meta` and `groups` as `RAW` (the lookup columns follow it); `CUSTOM_ATTRIBUTES`
  stay as WorkOS computed them (D-117); `IMPORTED = mapped`, which keeps `RAW` on later imports.
- **Matching a group** (`DirectoryGroups.mapScim`): by `externalId` = `IDP_ID`; a group without
  one by `IDP_ID` = `displayName`, else by name (WorkOS's `idp_id` keeps the name the group was
  made with, D-100), only among imported groups without an `externalId` of their own. `RAW` is the
  record without `id`, `meta` and `members`; members stay as imported.
- **The lazy path** (`ScimIdMapping.resolve`): a `scim_user_…` or `scim_group_…` id that no row
  has, in a user lookup (`ScimIds.inbound`), a group lookup or a group member value
  (`ScimGroups`), is read with one `GET …/Users/{id}` or `/Groups/{id}` and mapped, then served.
  The token is the request's own bearer, only when it is the IdP's WorkOS token: it matched a
  stored token with `source` `workos` or `entered`, or method 3 just accepted it
  (`TwerkOSScimServer.verifyPermissions` puts it in a request-scoped session attribute). A token
  TwerkOS generated is never sent to WorkOS. Nothing is asked once the directory has no `unmapped`
  row of that kind. WorkOS's 404, or a record that matches no row, is not asked again for 5
  minutes; at most 120 reads per directory a minute. Over the rate the id stays unknown for that
  request: a user lookup answers 404 and a group member is dropped, as for any unknown id (D-98).
  With the job running beside it this should be rare; the IdP's next full push repairs it.
- No window: the mapping only reads with a token WorkOS accepts, so it works as long as WorkOS
  serves the directory (method 1's reasoning, D-120). The caches and the running flag are per node.
- `WorkOSStub`'s SCIM endpoint serves its directories' users and groups as WorkOS's records, each
  with its own `scim_…` id (`Env.scimId`), paged as WorkOS pages, and the single reads with
  WorkOS's 404 text. `ScimTokenCheckTest.checks` now counts only the token check
  (`GET …/Users?count=1`), not the mapping's reads.

## D-122 The directory tracker: the operator's status in a table, everything else read from the directory

Directory Sync plan §7.4, §7.5, P7.4a. `core/migration/DirectoryTracker`, table
`WOS_MIGRATION_DIRECTORY` (changelog 20261221), routes `GET /dashboard/migration/directories[/{id}]`,
`PATCH …/{id}`, `POST …/{id}/send`, `POST …/{id}/token` (and the operator API's mirror).

- **What is stored.** Only what nothing else knows: the operator's status (`not_started`, `sent`,
  `url_changed`), the contact, a note, the time the message was sent, and the time of the IdP's
  first authenticated SCIM request. The plan's `TOKEN_SOURCE` and "users and groups mapped /
  total" columns are read live: the sources of the directory's stored tokens, and the rows'
  `IMPORTED` (`mapped`, `unmapped`; a row the IdP wrote here is neither and leaves the count).
  Copies would drift from the directory.
- **`verified` is not the operator's.** The plan says the tracker's `verified` should agree with
  the live sync's (D-118). `SsoTracker` lets the operator set `verified`; here that would show a
  directory as verified while the sync still follows WorkOS for it and a WorkOS deletion would
  still delete it. So `verified` is computed from `Directories.verified` (its `last_request_at`),
  `PATCH` refuses it (400 `invalid_status`), and an operator status never hides it.
  `Directories.seen` records the time on the first request of a directory imported from WorkOS
  (`workos_scim_url` set).
- **Token status**: `known` (a `workos` or `entered` token is stored), `checked_on_first_use`
  (none, and the fallback's window is open, D-119), `generated` (only tokens TwerkOS made: the IdP
  must switch to one), `unknown`.
- **§7.4's row** (`idp_change`): `none` when WorkOS's SCIM URL is on a hostname this environment
  serves (a custom API domain that moved with DNS); `base_url` when the token is known or checkable;
  `base_url_new_token_full_sync` otherwise. The Entra OAuth row is not detected (WorkOS's API does
  not say which method a directory uses).
- **The message never carries a token.** The plan's "when the token is not known it gives a new
  token" would put a bearer secret in an email. The message asks the admin to use the new token
  "we send you through our usual secure channel"; the operator generates it on the Tokens tab.
  The email reuses the SSO message template with its own subject.
- **The checklist** adds two warnings, never blockers (a directory can still be verified after
  cutover while the window is open): `directories` counts directories not verified whose IdP must
  change its URL (`idp_change` not `none`); `directory_tokens` counts directories not verified
  whose token is not `known`.
- **`POST …/token`** shares `DashboardDirectories.enterToken` with `POST
  /dashboard/directories/{id}/tokens` (D-120's checks and answers) and answers the tracker row.
- **Skipped directories.** WorkOS directories the import skipped (not SCIM, D-117) are listed
  under `skipped` with the import item's message; they have no row.

## D-123 Inferred group-to-role mappings: one common role per group, explained groups left out, confirmed together

Directory Sync plan §7.1, P7.6a. WorkOS has no API for a directory's group-to-role mappings, and
P7.1's import carried each membership's role but mapped no group, so after the migration the
IdP's next change to a member followed D-99's "directory maps no group" rule: roles stayed with
the API, and a new member of an admins' group got the default role. The plan's rule ("the role
every one of its members holds when they are all in no other mapped group") is circular at
import time, when nothing is mapped yet; this is the form built (`DirectoryRoles.infer`):

- **A group's candidate** is the one role besides the environment's default that every member
  of the group holds (the intersection of their membership roles, minus the default). No
  candidate when the members share none, or share more than one, or the group is empty. A group
  whose members all hold only the default role infers nothing: the default comes anyway.
- **Explained groups are left out.** A candidate group whose members are all in another candidate
  group of the same role that is larger (or the same size and older by id) is dropped: its
  members hold the role because of the other group (a "Leads" group inside "Admins").
- **The check.** The tracker's single-directory read carries `inferred_roles`: the mappings
  (group, name, role, member count) and `memberships_changed`, how many directory-managed
  memberships confirming them all would change (D-99's resolver over the inferred mappings,
  against the roles held now). A non-zero count is a member whose role WorkOS did not get from a
  group (set by hand on WorkOS, or by a mapping no inference finds); the operator sees it before
  confirming. The list does not compute it (it reads every member's roles).
- **Confirming** (`POST /dashboard/migration/directories/{id}/role-mappings` with `group_ids`)
  accepts only inferred groups (400 `not_inferred`), sets them all, then recomputes every
  directory user once (`DirectoryRoles.confirm`), so no member passes through the default role
  between two mappings, and each changed membership emits one `organization_membership.updated`.
  Once the directory maps a group nothing more is inferred; further mappings are the directory's
  Role assignment tab (D-99).
- **Not automatic.** The import does not map groups on its own: a wrong inference would rewrite
  roles on the IdP's next write, and the operator is the one who knows WorkOS's table.

## D-124 The base image moves to phasetwo-keycloak 26.8.3.1797620458; the JAR swap of D-81 goes

The owner's decision (19 Dec 2026). `quay.io/phasetwo/phasetwo-keycloak:26.8.3.1797620458` (built
18 Dec 2026, pinned by digest `sha256:2c789f0b…7c4e`) ships keycloak-scim-server 1.10.0.2 and
keycloak-orgs **0.210**, not 0.211. The two releases differ in one method only,
`IdentityProvidersResource.idpDefaults` (with `_providerConfig.orgs.config.sharedIdps` on, 0.211 no
longer also writes the single-organization `home.idp.discovery.org` key); TwerkOS never turns
`sharedIdps` on, and every other class of the two JARs is identical. So `Dockerfile` and
`stack/Dockerfile` take the image as it is, the pom moves to Keycloak 26.8.3, keycloak-orgs 0.210,
keycloak-events 0.75 and keycloak-themes 0.109 (the image's versions; the container tests run
`keycloak-crdb:26.8.3` with them), the `// keycloak-orgs 0.211:` markers read 0.210, and the stack's
image is `twerkos/keycloak:26.8.3`. The move also brings the image's keycloak-magic-link 0.103,
phasetwo-idp-wizard 0.68, phasetwo-admin-portal 0.68 and keycloak-atomic-auth-flows 0.7.

## D-125 WorkOS's role assignment, checked: directory users show the default role, a mapping change emits `dsync.user.updated`, clearing the last mapping resets to the default

The owner's check of D-99's three questions (19 Dec 2026), run on WorkOS's generic test directory
with the dashboard's Role assignment dialog (`probe-dsync-role-assignment.mjs`,
`captures/dsync/workos-role-assignment.json`). The Demo environment does not have Directory
Provisioning (no User Management user or membership is made for a directory user), so what WorkOS
does to *memberships* could not be seen; what it does to directory users and their events could:

- **No mapping**: the directory user's `role`/`roles` are the default role (`member`). The dialog
  says users without an explicit role "receive the default Member role".
- **A mapping change alone** (no IdP request) changes the group's members at once: `role`/`roles`
  move, `updated_at` moves, and WorkOS sends **`dsync.user.updated`** with `previous_attributes`
  `{role, roles}`.
- **Clearing the last mapping** sends the members back to the default role, with the same event.
- Question (2) (a role set through the API on a directory-managed membership) needs Directory
  Provisioning and stays as D-99 took it.

Built: `Dsync.userJson` takes a directory user's roles from `DirectoryRoles.rolesFor` (the
directory's mappings, the default role when none apply), no longer from the membership, so a role
set through the API while nothing is mapped shows on the membership only. `DirectoryRoles.map`
snapshots the group's members first and reports `dsync.user.updated` for each whose roles changed
(with a new `updated_at`), beside `organization_membership.updated` for each changed membership.
Clearing the last mapping resets the group's directory-managed memberships to the default role
(`resetAndReport`), where D-99 left them. `ScimGroupsTest.groupRoleMappingsDecideTheMembersRoles`
checks all three.

D-115's question (does "keep inactive users" change an Okta directory's deactivation) cannot be
checked in the dashboard: WorkOS's documentation (Directory Sync → Handle inactive users) says the
"custom management flow" is turned on per environment by WorkOS support. D-115's default stands.


## D-126 `userName eq` is answered from the directory user's `userName`, not Metatavu's Keycloak username

Checked on 19 Dec 2026 (`probe-dsync-username-filter.mjs`, the same cases against WorkOS's generic
test directory, `captures/dsync/workos-username-filter.json`, and a directory on the stack,
`conformance/evidence/twerkos/directory-sync/username-filter.json`). WorkOS answers
`userName eq "…"` case-insensitively on the IdP's `userName` only: a user whose `userName` is not an
address is found by it and not by its email, and the answer carries the `userName` as sent. On
the stack the filter went to Metatavu, which matches the Keycloak username; for a `userName` that is
not an address that username is the email (D-108), so the user was found by its email and not by
its `userName`, the reverse of WorkOS. Addresses in any case already matched.

`ScimUsers.listByExternalId` now answers `userName eq` as it answers `externalId eq`: the
directory's users whose lowercased `USER_NAME` (D-109) is the value, deleted ones left out,
deactivated ones shown inactive, which is what WorkOS's generic directory answered for both
filters (`workos-deactivated-reads.json`). Both of WorkOS's SCIM URLs and Phase Two's take this
path. A backslash in a filter value (`ACME\\jdoe`) is read as Metatavu's parser reads it; WorkOS's
reading of an escaped value was not probed. `ScimProvisioningTest.userNameIsUniqueCaseInsensitively`
checks it.

The same probe ran a user through Phase Two's own SCIM URL on the stack (create, read on both URLs,
PATCH, DELETE, the WorkOS API and the three `dsync.user.*` events): all as on WorkOS's URL, which
until now only the container tests had checked.

## D-127 A directory whose organization has a domain carries `domain`, last

Checked on 19 Dec 2026 (`probe-dsync-directory-domain.mjs`, `captures/dsync/workos-directory-domain.json`):
with a pending domain added to the generic test directory's organization, WorkOS's single read,
its list and its `domain` filter all answer the directory with a `domain` key after `updated_at`,
the domain's name; no `metadata`. Without a domain the key is absent (plan §6). `Directories.json`
now adds it the same way, the organization's first domain by creation (WorkOS's choice among
several was not probed); `dsync.activated` keeps listing every domain in `domains` and never
carries `domain`; neither does `dsync.deleted`, whose fields in WorkOS's OpenAPI specification have
no `domain` (found in P9.1, when a test's organization first had a domain). `DirectoryApiTest.listsAndGetsTheEnvironmentsDirectories` checks it.

## D-128 A directory's new user off the organization's verified domains is a pending member with an invitation

D-112 (1), the owner's decision of 19 Dec 2026: match WorkOS's Directory Provisioning
(workos.com/docs/authkit/directory-provisioning), where a directory user on one of the
organization's verified domains becomes an active member and anyone else a pending member with an
invitation email. Until now every directory user became an active member.

**Built.**

- A SCIM create that makes a new Keycloak user whose email is not on a verified domain of the
  organization gives a membership with `workos.status = pending` and `workos.directory_invited`,
  reported as `organization_membership.created` with `status: pending`, then an invitation
  (`Invitations.forDirectoryMember`): the environment's default role, no inviter, the environment's
  expiry, mailed, `invitation.created`, mirrored in Phase Two. Its membership ID is the member's
  own, so `acceptInvitation`, or sign-in with the invitation token, makes that membership active
  (`organization_membership.updated`), with the roles the directory's mappings gave it. The
  directory user, the IdP's 201 and `dsync.user.created` are unchanged.
- D-31 stays for invitations sent through the API: they make no membership. A directory's pending
  member is the one case of a pending Phase Two membership; `Directory.status` reads it, the
  membership lists find it by the attribute, and like an inactive member it is not a member for
  sign-in, tokens or the organization's user list.
- Deactivation (`active: false`, or Okta's removal) and `DELETE` of a pending member: superseded by
  D-129 (the membership is deleted). Reactivation, or a create after a `DELETE`, makes a new pending
  membership with a new invitation.
- The membership API answers 400 `cannot_reactivate_pending_organization_membership` to
  `deactivate`, `reactivate` and `createOrganizationMembership` for a pending member, as for any
  pending membership.
- A domain verified later: the member's next SCIM write makes the membership active and revokes the
  invitation (`Members.activateInvited`). Verifying a domain does not by itself touch members
  (WorkOS's behaviour there was not probed).
- Users the environment already has: unchanged. A member keeps their status, and an existing user is
  taken on a verified domain (D-112) or refused with 409 (D-112 (2), kept). A directory made again
  takes its members back with their status, so a pending member stays pending.
- Memberships already provisioned before this change carry no `workos.directory_invited` and stay
  active: nothing is migrated.
- The migration's import (D-117) is unchanged: a WorkOS membership imported as `pending` is carried by
  the organization's invitation, as before, and directory users are imported as they are.
- An invitation revoked through the API or the admin UI leaves its membership pending with no open
  invitation; the IdP deactivating and reactivating the user makes a new one. The admin UI's
  removal of a pending directory member is refused (422 `organization_membership_directory_managed`),
  as for any directory-managed membership, and does not revoke the invitation that shares its ID.
- A directory deleted with a pending member leaves the member pending, no longer directory-managed,
  with its invitation open (D-101 keeps memberships as they are).

Not probed on WorkOS (Directory Provisioning is off in the Demo environment, D-99 (2)): the event
order, the invitation's role and expiry, and what deactivating a pending member does there.

## D-129 Deprovisioning as WorkOS documents it: a pending member deleted, an active one reset to the default role; no events when a directory goes

WorkOS's Directory Provisioning page (workos.com/docs/authkit/directory-provisioning, read 19 Dec
2026, since expanded with a table of provisioning actions) documents what D-128 had to choose and
three things TwerkOS did otherwise. The owner asked to match the first three (19 Dec 2026); the
fourth, names copied to the user's profile only under the organization's domain capture, differs
from D-112 and is left to the owner.

- **A pending member deprovisioned** (deactivated, an Okta removal, `DELETE`): WorkOS deletes the
  membership (`organization_membership.deleted`). TwerkOS did make it inactive. Now
  `Members.deprovision` revokes its invitation and reports the membership deleted. The Phase Two
  membership stays underneath with `workos.status = removed` (`Directory.REMOVED`): Phase Two's SCIM
  server serves only the organization's members, so deleting it would answer the IdP's next request
  for the user (its `DELETE`, its reactivation) with 404, where WorkOS's SCIM answers. A removed
  membership is gone for WorkOS: the API (404 on its ID), the membership and user lists, the admin
  UI, sign-in (`Directory.isMember` is false), role recomputation and the user's deletion events. It
  is made again with a new ID by the IdP's reactivation, the membership API, the admin UI or an
  accepted invitation (`Members.revive`). The IdP reactivating
  the user, or creating it again after a `DELETE`, makes a new pending membership with a new
  invitation (`ScimUsers.provisionAgain`): WorkOS's table says only "Organization membership
  reactivated", which a deleted membership cannot be; TwerkOS provisions it as new, as WorkOS's
  first sync does for a directory user with no membership. A directory set up again takes back a
  user its organization's directory made (`workos.directory_org`) though no longer a member, pending
  off the verified domains (an exception to D-112 (2), which still refuses other users).
- **An active member deprovisioned**: WorkOS deactivates the membership, revokes the sessions and
  resets the role to the default role; a re-provisioned user's membership is "reactivated with its
  previous role". TwerkOS kept the roles. Now the reset happens, with the roles it had kept on the
  membership (`workos.roles_before_deprovision`) and restored on reactivation, then the directory's
  mappings applied. While inactive, a mapping change does not touch it (`DirectoryRoles.recompute`
  skips inactive memberships). One `organization_membership.updated` either way. The membership
  API's own `deactivate` still keeps the roles.
- **A directory deleted**: WorkOS leaves memberships as they are and emits no
  `organization_membership` events. TwerkOS emitted `organization_membership.updated` for each
  member no longer directory-managed. Now `Members.unmanage` emits nothing; `directory_managed`
  still turns false (D-101), which WorkOS's page does not mention.

Checks: `ScimProvisioningTest` (D-128's test moved to these rules; D-112's directory made again),
`DirectoryApiTest` (no membership events on delete), the stack's DS7 (three pending members left).

## D-130 idp-wizard's SCIM wizards read whether SCIM is enabled through TwerkOS

Found recording the Directory Sync video. idp-wizard 0.68's SCIM wizards (Okta, Entra ID, generic)
start with *Verify SCIM is enabled*: `GET /realms/{realm}/orgs/config`, which must answer
`scimEnabled: true` before *Continue* unlocks. keycloak-orgs 0.210 answers that route only to a
caller that can manage the realm (`canManageRealm`, else 401). The IT admin a `dsync` link signs in
is the organization's Phase Two admin user (D-44, D-107), who holds the organization's roles and not
`manage-realm`, so the wizard stopped at step 1 with "You don't have permission". The wizard's next
call, `PUT /realms/{realm}/orgs/{id}/scim`, is allowed to the organization's admin; only the read
was refused. `PortalDsyncTest` checked where a link lands, not the wizard's calls.

On an environment's hostname, the pre-matching filter now sends `GET /realms/{realm}/orgs/config` to
`/realms/{realm}/workos/orgs/config` when its bearer token was issued by that realm to `idp-wizard`
(`azp`, `iss`; the filter decodes the payload only to route, the route verifies the token). The
remainder `/orgs/config` is a suffix of the original path (D-84). `Portal.wizardOrgsConfig` answers:

- a realm manager (`realm-management` `manage-realm`): keycloak-orgs' answer, its fields and
  defaults copied (`// keycloak-orgs 0.210:`);
- a holder of `manage-organization` in one of the realm's organizations: `{"scimEnabled": …}` only;
- anyone else: 401.

Every other caller (another host, another client, a master token) still reaches keycloak-orgs.
Granting the portal user `manage-realm` was rejected: it would give an outside IT admin the whole
environment. The fix belongs upstream (keycloak-orgs letting an organization admin read
`scimEnabled`, or the wizard skipping the check in organization mode); this stands in until then.
Test: `PortalDsyncTest.theWizardReadsWhetherScimIsEnabledAsTheOrganizationsAdmin`.

## D-131 A connection idp-wizard makes joins members through TwerkOS's JIT, and verifies their emails

Found recording the SSO video. A connection made in idp-wizard 0.68 (the Admin Portal's `sso`
intent, or *Configure manually*) uses keycloak-orgs' `post org broker login` as its post-broker-login
flow, and does not trust the IdP's emails. The connections the stack's setup makes have neither, so
the acceptance suite had not met either difference.

1. **Membership.** That flow's `ext-auth-org-add-user` makes the user a member of the connection's
   organization during the IdP round trip, with no admin event and before `core/Hosted` completes the
   sign-in. Hosted then found an active member, so the organization's JIT setting (P7) and the
   domain rule were skipped, and no `organization_membership.created` was sent. `Flows.ensureNoOrgAddUser`
   now switches that execution off, when an environment is bound and at start for the ones bound
   before; members come only from Hosted's JIT, with its checks, the default role and the event.
   keycloak-orgs makes the flow once, when the realm is made, and keeps an execution it finds.
   A plain OpenID Connect sign-in to Keycloak through such a connection no longer adds the member,
   as it never did through the connections TwerkOS makes.
2. **Email.** Keycloak marks a brokered user's email unverified unless the connection trusts the
   IdP's emails. The listener now marks it verified on the `REGISTER` of a first sign-in through an
   organization's connection when the email is on a verified domain of that organization (the only
   case the domain gate lets through for a new user), before `user.created` is sent. P3's
   expectation, `email_verified: true` after a first SSO sign-in, now holds for both kinds of
   connection.

Test: `providers.test.mjs` P8 (a stack connection switched to `post org broker login` and untrusted
emails: JIT off refuses with no membership; on, one `organization_membership.created` and a verified
email).

## D-132 A new environment gets the sign-in settings the stack's environments have

Found recording the sign-in methods video. An environment made by TwerkOS (the admin UI's *Create
environment*, the operator API's `POST …/workos/environments`, and so every template, the
quickstart's included) was a realm with Keycloak's defaults: sign-up asked for a username besides
the email, the hosted page had no *Forgot password?*, brute-force protection was off, and there was
no password policy (the Methods page showed a minimum length of 0). The stack's setup makes its
environments with all four, and the acceptance suites, the docs (supported-operations: "Keycloak
brute-force protection applies") and the WorkOS API's sign-up by email assume them, so nothing
caught it.

`Environments.create` now makes the realm with what the stack's setup sets: email as username,
password reset allowed, brute-force protection (5 failures, waits from 60 seconds up to 15 minutes,
no permanent lockout) and the password policy `length(10) and notEmail and notUsername and
maxLength(72)`, which the Methods page shows and changes. Not the admin UI's *strong* preset: its
breached-password check would refuse the templates' demo passwords whenever Keycloak can reach the
service. Email verification stays off, as before, so that a quickstart without SMTP can sign up;
Keycloak's admin console turns it on (the admin UI has no switch for it). Environments made before this keep their settings; the admin UI
changes the password policy, and Keycloak's admin console the rest. Test:
`DashboardTeamTest.anAdminCreatesAnEnvironment`.

## D-133 Turning MFA off stops asking for the authenticator setup it asked for

Found recording the sign-in methods video. With MFA *Required*, `ext-workos-policy-check` adds
Keycloak's `CONFIGURE_TOTP` required action to a user who signs in with a password and has no
authenticator app. A user who stopped at that page, and whose environment or organization then
stopped requiring MFA, was still asked to set one up at every sign-in: the required action stayed
on the user. WorkOS asks only while MFA is required.

The check now marks the user (`workos.mfa_enrollment`) when it adds the required action, and at a
later sign-in that no longer needs MFA it removes the required action and the mark. A
`CONFIGURE_TOTP` an admin set in Keycloak's admin console has no mark and stays. Test:
`admin-ui/e2e/authentication.spec.ts` (MFA Required, then off: the same user signs in).

## D-134 A template creates the permissions its roles name

Found writing the CI example (`docs/ci-testing.md`). A template's role could list `permissions`,
but nothing in a template created a permission, and `setEnvRolePermissions` refuses a slug that does
not exist (`Permission not found`), so the whole file was rolled back. A CI template that seeds an
Admin role with `billing:manage` could not be written; the test had to create the permission through
the API first.

An environment in a template now takes `permissions` (`slug`, `name`, `description`; the name
defaults to the slug), created before its roles, and each one only if the environment does not have
it. They emit `permission.created` like any other. Test: `TemplatesTest` (the CI template,
`demo/ci/templates/ci.json`).

## D-135 A sign-in started at the identity provider lands on the application with an SSO code

Found porting the conformance suite to the Ruby SDK (Keygen's): an IdP app tile posts an unsolicited
SAML response (no `InResponseTo`, no RelayState) to the connection's ACS URL, and Keycloak's broker
answered 400 ("SAML RelayState parameter was null"). Keycloak takes unsolicited responses only at
`/endpoint/clients/{name}`, for a SAML client of the realm; a WorkOS application is an OIDC client.

What WorkOS documents ([login flows](https://workos.com/docs/sso/login-flows),
[redirect URIs](https://workos.com/docs/sso/redirect-uris), and its
[sign-in endpoint post](https://workos.com/blog/idp-initiated-sso-sign-in-endpoint)): the response
goes to the default application; if that application has a sign-in endpoint, the browser goes there
with `connection_id` and the application starts an SP-initiated sign-in; otherwise the code goes to
the application's default redirect URI, with no `state`, and the application redeems it for the
profile. A RelayState of URL parameters overrides this: `client_id` picks the application,
`redirect_uri` one of its registered redirect URIs; other parameters are ignored. TwerkOS does the
same:

- **Which response is unsolicited.** No `InResponseTo`, no `/clients/{name}` path, and a RelayState
  that is empty or URL parameters (Keycloak's broker state has no `=`). Anything else is Keycloak's
  SP-initiated path, unchanged.
- **Application and redirect URI.** The RelayState's `client_id`, else the environment's default
  application (the one pinned, else the lowest client ID, as for invitations). Its sign-in endpoint
  (`initiate_login_uri`) with `connection_id` when it has one and the RelayState names no
  `redirect_uri` (after Keycloak's destination and signature checks only: nothing is issued, the
  application starts an SP-initiated sign-in). Otherwise the RelayState's `redirect_uri` if registered (400 `redirect_uri_invalid`
  if not), else the default redirect URI (the one marked, else the first; 400 `redirect_uri_missing`
  if there is none or it has a wildcard). An unknown `client_id`: 400 `client_id_invalid`.
- **Finished from the assertion, as WorkOS does,** not by bouncing into `/sso/authorize`: a bounce
  would need the application to start the sign-in, which is the sign-in endpoint case. The broker
  endpoint (`WorkOSSamlEndpoint`) makes an authentication session that is the OIDC authorization
  `/sso/authorize` would start (the application, the bridge callback, a new `WOS_AUTH_REQUEST` of
  flow `sso` as its state, its PKCE challenge), and hands it to Keycloak's own
  `handleLoginResponse` through a wrapped broker callback. Every check of the response stays
  Keycloak's: destination (with D-72's WorkOS ACS URL), signature, issuer, conditions, audience,
  recipient, then the connection's first broker login flow. The bridge then issues the code as for
  any SSO sign-in: 10 minutes, once, only for `POST /sso/token` (an AuthKit exchange refuses it).
  Without PKCE, it is redeemed with the API key.
- **Replay.** No AuthnRequest ID binds the assertion to the browser, so an accepted unsolicited
  assertion's ID is kept in Keycloak's single-use store until its `NotOnOrAfter` (at least a minute,
  at most a day); the same assertion again is refused (400). Login CSRF (an attacker's own valid
  assertion posted into a victim's browser) is inherent in IdP-initiated SAML and is accepted as
  WorkOS accepts it; the sign-in endpoint and the switch below are the mitigations. As with a
  connection selector in authorize (D-25), an accepted sign-in ends the browser's earlier Keycloak
  session.
- **Per-connection switch.** WorkOS's docs say nothing about turning IdP-initiated sign-in off for a
  connection, so it is on by default. The identity provider's config key `workos.idp_initiated_sso`
  set to `false` refuses unsolicited responses (400 `idp_initiated_sso_disabled`); it is set in
  Keycloak's admin console or admin API. No admin UI.
- **All SAML connections.** Connections made in TwerkOS (idp-wizard, Keycloak's console) are
  Keycloak's `saml` provider, which this endpoint did not serve. The extension now registers a `saml`
  provider factory (`broker/SamlIdentityProviderFactory`) that is `workos-saml`'s; an extension's
  factory wins over Keycloak's with the same id, and without a WorkOS ACS URL or an imported key it
  behaves as Keycloak's.

Not confirmed against WorkOS: what an AuthKit application gets (this issues a standalone SSO code;
`authenticateWithCode` refuses it), whether WorkOS refuses a replayed assertion, the error pages and
codes above, and whether WorkOS offers a per-connection switch (a search result mentioned one in
beta; the docs do not). Tests: `IdpInitiatedSsoTest`, and `SamlLegacyAcsTest` (an unsolicited
response that passes the checks is now a sign-in).

## D-136 CORS on authenticate for browser SDKs, from the applications' CORS origins

Found evaluating `@workos-inc/authkit-react` 0.16.3 on `@workos-inc/authkit-js` 0.20.5. The server
side of its flow already worked (authorize with PKCE, the public-client code exchange, refresh,
organization switch, sign-out), but no route sent CORS headers, so the browser blocked the code
exchange and every sign-in ended signed out. authkit-js reaches every other route by navigation;
`POST /user_management/authenticate` is the one it calls with `fetch`, with `Content-Type:
application/json`, so the browser sends a preflight first. The admin UI's CORS origins were stored as
the Keycloak client's web origins and read by nothing, and the operator API had no field for them and
cleared them on every create or update of an application.

`WorkOSRoot` now answers `OPTIONS /user_management/authenticate` and adds CORS headers to the POST
(`resource/BrowserCors`, on Keycloak's `Cors` builder):

- The preflight has no body and so no client ID: it allows an origin that any application of the
  environment lists.
- The POST checks the origin against the application its body names, or, when the body names none
  of the environment's applications (`invalid_client`), against all of them, so the error is
  readable.
- The exact origin is echoed with `Access-Control-Allow-Credentials: true`, never `*`: outside
  devMode authkit-js sends `credentials: "include"`. Every answer says `Vary: Origin`.
- Error responses carry the headers too. Without them the browser reports a 400 as a network
  error, which authkit-js treats as transient, so a dead refresh token would be retried every
  second instead of ending the session.
- A disallowed origin gets the same response without the headers. Keycloak's builder would answer
  it 403 itself, and its preflight allows any origin, so the origin is checked before the builder
  is called.
- The origins are the client's web origins passed as a list, not through
  `checkAllowedOrigins(session, client)`: that one expands `+` from the Keycloak client's redirect
  URIs, which here are only the bridge callback.

The operator API's application takes `cors_origins`, validated as the admin UI validates them
(`RedirectRules.corsOrigin`: scheme, host and port, no path, no wildcard, `https` in production
except loopback). Without the field, a create or update keeps the origins the application has; an
empty list clears them. Templates take the same field (`docs/templates.md`, the CI template).

Out of scope, and not implemented: authkit-js with devMode off, the default for any app not on
`localhost`. It keeps the refresh token in an `HttpOnly` cookie the server sets and reads, plus a
`workos-has-session` cookie on a domain the app and the API share. That needs a decision on the
parent domain and same-site setups, and is listed in `docs/not-implemented.md`.

Tests: `BrowserCorsTest` (preflight allowed and refused, another environment's origin refused, the
POST's success and errors with the headers, an origin the named application does not list without
them, the operator API's set, keep, refuse and clear), `RedirectRulesTest.corsOrigins`, `TemplatesTest` (the CI template's origin),
and the acceptance suite `authkit-js` (`apps/authkit-spa`: the unchanged SDK in devMode, sign-in,
refresh, reload, a dead refresh token, sign-out).
