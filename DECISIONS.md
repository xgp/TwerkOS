# Decisions

Choices made where the plan was open or turned out wrong. Newest last. Each has the reason and,
where relevant, the evidence.

## D-01 Ground truth: public captures only; authenticated captures wait on the owner

Creating an API key in the owner's WorkOS dashboard was refused by this session's permission
policy, and the development environment has no `localhost` redirect URI registered, so neither the
headless nor the hosted path could be run against real WorkOS. What could be captured without a key
is in `captures/workos-real/` (discovery document, JWKS, unknown-client 404s, OAuth error bodies on
`/user_management/authenticate`, redirect-URI and client-ID checks, logout with an unknown session).
Everything else is built to the WorkOS emulator's documented production behaviour
(`@workos/emulate` 0.20.0, `docs/behavior.md`, `docs/tokens.md`) and the SDK source, and the
acceptance runs compare against the emulator. Asking the owner for a key is in `NEEDS_OWNER.md`.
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

`sso_required` (403, OAuth-shaped, with `connection_ids`) when an organization that requires SSO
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

Experiment `stack/scripts/xp04-tls-direct.sh`, output in `captures/xp04-tls-direct.txt`: a Keycloak
node terminating TLS itself with one certificate for both hostnames answers normal per-host clients
(SNI = Host) correctly, including the Node SDK's paths, but answers **421 Misdirected Request** when
a request for `env-b` arrives on a TLS connection opened for `env-a`. Browsers reuse HTTP/2
connections across hostnames that share an IP and certificate, and are expected to retry on 421,
but that is not something to depend on. Stated requirement: terminate TLS in front of Keycloak, or
give each environment its own certificate.

## D-21 Organization roles come from Phase Two organization roles named `admin` and `member`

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

The owner supplied a test API key (2026-11-15). The authenticated captures in
`captures/workos-real/authenticated/` found two differences in `createUser`, both fixed:

- **Duplicate email.** Real WorkOS returns **400** `user_creation_error` with
  `errors[0].code = email_not_available`. This stack returned 409 with the code at the top level.
- **Password-strength detail messages.** These were Keycloak message keys, such as
  `invalidPasswordMinLengthMessage`. They now use WorkOS's wording, and `minimum_length` is a number.

H9 was loosened enough to accept any of 400, 409 or 422 for a duplicate; it now asserts the captured
shape. It fails on the old build and passes on the new one.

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
(2026-11-15), in `captures/workos-real/authenticated/`.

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
  `example.com`. That collision is how the `sso_required` shape was captured.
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

