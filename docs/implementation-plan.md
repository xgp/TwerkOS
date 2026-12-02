# Implementation plan: AuthKit-compatible proof of concept on Keycloak and Phase Two

> The research notes this cites under `research-output/` are not published in this repository.

**Status: draft for the project owner to validate. Implementation has not started.** Written 15 November 2026 as a handoff for whichever coding agent implements the proof.

This plan consolidates decisions and analysis held in `research-output/`. Where it and an analysis document disagree, the order of authority is:

1. the instructions given to the implementer (`coding-agent-prompt.md`)
2. `research-output/pm-decision-record.md` (the project owner's decisions and working agreements)
3. this plan
4. `research-output/decided-scope-plan.md` (acceptance criteria and estimate for the decided scope)
5. the remaining analysis documents, which still contain recommendations that were not all adopted

Everything under "Proposed design" below is a proposal from static analysis. None of it has been run. The implementer is expected to test it and change it where it is wrong.

## 1. Goal

An existing application built on WorkOS AuthKit, using unchanged `@workos-inc/authkit-nextjs` 4.6.3 and `@workos-inc/node` 12.3.0, runs against Keycloak with Phase Two extensions after configuration changes only (API host, key, client ID, issuer, redirect URI, cookie password).

The claim to be demonstrated is "AuthKit sign-in compatible with those SDK versions, for a published list of operations". It is not "WorkOS-compatible".

## 2. Decided scope

| In | Out |
|---|---|
| Hosted sign-in: authorize, code exchange, refresh with replay grace, organization switch, sign-out, session revocation | Invitations and the Admin Portal setup link |
| Headless sign-in through the Node SDK: password, Magic Auth, TOTP, email verification, organization selection; enrolment, password-reset and user-creation APIs | Widgets |
| Identity providers set up by hand: generic SAML, generic OIDC, Okta, Microsoft Entra ID, Google social | SCIM, Directory Sync |
| Organization bound to each session; two fixed roles (`admin`, `member`) with a static permission list | Events, webhooks, Audit Logs |
| More than one environment, isolated by hostname, API key, client ID, signing key and issuer | Single-page apps and every SDK other than the two named |
| Read-only user and membership calls the example app needs | Membership deactivation, custom roles, roles API |
| | Data migration (the existing migrator is integrated later) |
| | FGA, Radar, Pipes, Vault, feature flags, Connect, agents, platform APIs, standalone SSO API |

Unsupported operations must return a clear error, never a partial or silent result.

## 3. Rules the implementation must follow

**Build here first.** The project owner's principle: do not fork or extend another repository first if an extension implemented in this repository does the right thing for the proof.

- New extension code lives in this repository.
- `native-apps` (Phase Two's JSON challenge engine) is a design reference. Its released JARs may be installed unchanged and its JSON authenticators used. It is not to be forked or modified. Headless backend-caller handling is written here.
- If `keycloak-orgs` must change, use the owner's local checkout at `../keycloak-orgs/`. On 15 November 2026 it was on a feature branch five releases behind `v0.197`, with an untracked file. Fetch and branch from current `main`; do not build on what is checked out or disturb it. First check whether the need can be met from this repository instead (see §5.5). Outside this repository, a new branch in that checkout is the only permitted change.

**Security properties are not scope.** Do not weaken any of these to make something pass:

- Issuer and signature validation stay on in every demonstration (`WORKOS_ISSUER` set).
- PKCE is enforced; redirect URIs and `return_to` are checked against registered values.
- A key, client ID, code, refresh token or pending token from one environment is refused by another.
- The organization in a session is never taken from Phase Two's user-wide active-organization attribute.
- An SDK fork, or a patched SDK, is an abort condition.

**Honest reporting.** "Passes" means a recorded run against unchanged SDK packages. Record which criteria were met, which were not, and which were skipped.

**External accounts.** The owner's WorkOS, Okta and Entra development accounts are signed in in their Chrome and may be used for read and write changes; they are disposable. A Google OAuth application will be created by the owner from instructions the implementer supplies (template in `pm-decision-record.md` §6). Do not write API keys, client secrets or tokens into the repository; keep them in untracked local configuration.

## 4. Baseline

| Component | Version | Note |
|---|---|---|
| Keycloak | 26.8.2 | Only the latest minor is supported upstream; expect a new minor about quarterly |
| keycloak-orgs | 0.197 (Maven Central) | Needs the extra libraries listed in `phasetwo-containers` `libs/pom.xml` |
| native-apps server extensions | 0.3.0 released JARs | Stated support: Keycloak 26.4 to 26.8 |
| `@workos-inc/node` | 12.3.0 | |
| `@workos-inc/authkit-nextjs` | 4.6.3 | |
| `@workos/openapi-spec` | 0.164.0 | Contract reference for request and response formats |
| `@workos/emulate` | 0.20.0 | Comparison target; generated against an older spec and stale in places |
| Example application | `workos/next-authkit-example` | Pin a commit; change environment values only |

Licence for new code in this repository: Elastic License 2.0, described as source-available (PD-14). Superseded on publication (2026-11-26): the repository is under the Apache License 2.0, see `LICENSE`.

## 5. Proposed design

### 5.1 Structure

One Keycloak extension set, deployed as provider JARs:

| Part | Responsibility |
|---|---|
| Request filter | A pre-matching JAX-RS filter that maps root paths (`/user_management/*`, `/sso/jwks/*`, and the management paths in scope) to the realm resource below, choosing the realm from the request hostname |
| Realm resource `workos` | The WorkOS API endpoints, served natively at `/realms/{realm}/workos/...` |
| Store | The extension's own tables: sessions, refresh-token families, authorization codes, pending-authentication tokens, Magic Auth and password-reset records, API keys and client registry |
| Token issuer | Mints access tokens with WorkOS's claims, signed with the realm's active RS256 key; serves the JWKS alias and the discovery document |
| Headless driver | Runs Keycloak's authentication flow for a backend caller and translates each step to WorkOS's grants and errors |

Fallback if the filter cannot be made to work (checkpoint 1): the same realm resource behind an external reverse proxy that rewrites the root paths. A separate service is the last resort.

### 5.2 Environments

- One realm per environment. Each realm has its own front-end hostname (Keycloak's realm Frontend URL).
- The filter resolves hostname to realm. A request whose client ID or API key belongs to another realm is refused.
- Issuer for session tokens: `https://<environment-host>/user_management/<client_id>`.
- Keycloak has a misdirected-request filter that knows only the server-wide hostnames and is skipped when TLS ends at a proxy with proxy headers configured. Plan to terminate TLS in front of Keycloak.

### 5.3 Hosted sign-in

1. `GET /user_management/authorize`: validate `client_id` and the registered `redirect_uri`; record the PKCE challenge, `state` and requested selectors; redirect the browser into Keycloak's own login for an internal client.
2. Map selectors to Keycloak: `connection_id` or `organization_id` with a connection → that identity provider; `provider=GoogleOAuth` → Google; `login_hint`, `screen_hint`, `prompt`, `max_age` passed through.
3. On return from Keycloak, resolve the organization, create the compatible session bound to the Keycloak user session, issue a one-time code bound to the client and the PKCE challenge, and redirect to the application with the code and the original `state`, byte for byte.
4. `POST /user_management/authenticate` with `authorization_code`: accept both the confidential form (API key as `client_secret`) and the PKCE-only form; return `user`, `access_token`, `refresh_token`, `organization_id`, `authentication_method`.

Organization resolution at sign-in: one active membership selects it; none leaves the session without an organization; several needs a rule for the hosted path (a picker in the login flow, or a default). This rule is not yet decided.

### 5.4 Tokens and sessions

- Access token claims: `iss`, `sub`, `sid`, `jti`, `exp`, `iat`, `auth_time` (number), and `org_id`, `role`, `roles`, `permissions` when an organization is selected. No `sub_type`. Default lifetime 300 seconds.
- Refresh tokens are opaque and rotate on every use. A retired token presented within 30 seconds of its successor's first use returns the same successor and a new access token. After that, HTTP 400 with `{"error":"invalid_grant"}`. Never answer a dead refresh token with 401: the Node SDK discards the body of a 401.
- Refresh with `organization_id` re-scopes the session if the user has an active membership; otherwise an OAuth error `organization_membership_not_found`, without rotating.
- A switch into an organization that needs a sign-in the session lacks must return an error body containing `authkit_redirect_url`; with Node 12 this is the only field that makes authkit-nextjs redirect.
- Sign-out (`GET /user_management/sessions/logout`) and `POST /user_management/sessions/revoke` end the compatible session, its refresh family, and the Keycloak user session.

### 5.5 Organizations, roles, IDs

- Phase Two organizations are the single source of organizations, memberships and role names. The native Keycloak `organization` feature is disabled.
- Session-scoped organization is held in this extension's session record. That follows the build-here-first rule and avoids changing `keycloak-orgs`. Confirm this is sufficient before considering any change there.
- Roles: `admin` and `member`, mapped from Phase Two organization roles by a static table that also supplies `permissions`.
- Public IDs use the migrator's conventions so the two projects agree: `workos.id` on users and organizations, `workos.org_membership_id` on memberships, metadata as `workos.metadata.<key>`. Entities without one get a generated ID in WorkOS's format stored in the same attribute.

### 5.6 Headless sign-in

- Install the released `native-apps` JARs. Use their JSON authenticators (username, password, TOTP, emailed code, verify-email) inside a dedicated Keycloak flow.
- Write a driver in this repository that runs that flow for a caller authenticated with the environment API key, holding the continuation server-side and exposing it as WorkOS's `pending_authentication_token`, valid only for the step that issued it.
- Translate: the `password` grant answers the username and password steps in one call; a pending TOTP step becomes `mfa_challenge`; a pending email verification becomes `email_verification_required`; the remaining grants answer the corresponding step.
- Organization selection is done in the translation layer after authentication completes, before tokens are minted.
- Magic Auth issuance, factor enrolment, password reset and user creation are not flow steps; implement them against Keycloak's credential and user models with WorkOS's response and error formats.
- A password sign-in for a user whose organization requires SSO returns an OAuth error `sso_required` with connection IDs.

The grant-by-grant mapping has not been worked out in detail. Do that on paper before writing the driver.

## 6. Work plan

Four checkpoints. Each is a milestone at which results are recorded against its exit criteria. Whether the implementer pauses at a checkpoint or continues straight on is set by the instructions it is given; `coding-agent-prompt.md` says to continue. Acceptance criteria are referenced by ID: Option 1 criteria 1–9 and its negative cases are in `research-output/poc-scope-options.md`; `H`, `P` and `E` criteria and their negative cases are in `research-output/decided-scope-plan.md` §3.

### Step 0. Ground truth and setup (before checkpoint 1)

| Task | Output |
|---|---|
| Capture one real sign-in from the owner's WorkOS development environment: decoded access token, issuer, discovery document, JWKS, the authenticate response body, and the status and body of each step-up response (unverified email, TOTP, several organizations, wrong password, replayed and expired refresh token, switch to a non-member organization) | Recorded fixtures with secrets and signatures removed. Confirms or corrects every expected outcome in the criteria |
| Read the OpenAPI spec for each endpoint in scope | The published list of supported operations, with required fields and error codes |
| Check whether the SDKs or the spec constrain ID formats | ID generator rules |
| Decide the role and permission convention with the migrator | One written convention |
| Project skeleton, build, and a local stack: Keycloak 26.8.2 with keycloak-orgs and native-apps JARs, the example app, the emulator | A stack that starts from one command |

### Checkpoint 1. Routing

Build: the request filter and a stub realm resource, in two realms with distinct hostnames.

Exit: the four hosted routes reach the stub with the correct realm; Keycloak's own routes and login pages still work; credentials from the other realm are refused; no misdirected-request errors behind the TLS proxy. If the filter cannot do this, switch to the reverse-proxy fallback, record why, and continue.

### Checkpoint 2. Hosted spine

Build: §5.2 to §5.5, one generic enterprise connection, two environments.

Exit: Option 1 criteria 1–9 and negative cases; E1–E3 and their negative cases. This is the first result that can be shown to a customer.

### Checkpoint 3. Headless core

Build: the headless driver; password, email verification, TOTP sign-in, organization selection.

Exit: H1–H4, H6, H11 and the related negative cases. A headless session behaves the same as a hosted one for refresh, switch and sign-out.

### Checkpoint 4. Remaining providers and headless

Build: generic SAML and OIDC, Okta, Entra, Google; Magic Auth, enrolment, password reset, user creation, `sso_required`.

Exit: P1–P5, H5, H7–H10 and their negative cases; the full run recorded against unchanged SDK packages.

### Testing approach throughout

- Drive everything through the unchanged SDK packages: the example app in a browser for the hosted path, small Node scripts for the headless and management calls.
- Run the same scripts against the emulator and compare wire traffic, treating the real captures from step 0 as the authority where the emulator differs.
- Assert that no request leaves for a WorkOS host during a run.

## 7. Size

About 3.2–4 times the first Option 1 estimate, plus roughly 1–2 points for writing the headless driver here. Read as three to six months for two engineers. This is a judgment-based breakdown with very low confidence, not a schedule. Full headless is about half of it. No timebox has been set.

## 8. What this plan does not yet contain

Listed so the gaps are visible when validating it.

| Gap | Why it matters | When it must be closed |
|---|---|---|
| No real WorkOS behaviour has been observed. Expected outcomes rest on documentation and the emulator's notes; step-up HTTP statuses are undocumented | Assertions could be wrong | Step 0 |
| The request filter rewrite is unproven | The whole in-Keycloak design depends on it | Checkpoint 1 |
| The headless grant-to-step mapping is a sketch, and whether a Keycloak flow can serve WorkOS's choose-your-method calls is open | Largest risk to the size | Before checkpoint 3 |
| How the hosted callback obtains the Keycloak session, and how sign-out reaches Keycloak's browser session, is described only in outline | Core of the hosted bridge | Checkpoint 2 design |
| No table schemas, endpoint-by-endpoint specification, or module layout | The implementer must design these | Step 0 and checkpoint 2 |
| Rule for a user with several organizations on the hosted path | Affects the login flow | Checkpoint 2 design |
| Account-linking rule for social and enterprise sign-in against existing users | Security-relevant | Before checkpoint 4 |
| Whether Okta and Entra are each wanted on SAML, OIDC, or both | Changes the provider work | Before checkpoint 4 |
| Password policy and one-time-code rules differ between Keycloak and WorkOS | Must be listed as stated limits | Checkpoint 3 |
| Timebox, staffing, and who reviews each checkpoint | Not decided | Before starting |
| Contributor-rights review for the licence position | Not asked or answered | Before any public statement |
| This directory is not a git repository | No history or review yet | Before the first code |
| The existing analysis documents were not rewritten after the decisions | They contain superseded recommendations | Use the order of authority at the top |

## 9. Where to look

| Need | File |
|---|---|
| Decisions and working agreements | `research-output/pm-decision-record.md` |
| Acceptance criteria, estimate, migrator findings | `research-output/decided-scope-plan.md`, `research-output/poc-scope-options.md` |
| Why each design choice; gaps; flow traces | `research-output/technical-gap-analysis.md` §6 to §8 |
| Exact SDK behaviour with file and line references | `research-output/appendix/a-sdk-contracts.md` |
| Keycloak seams and limits | `research-output/appendix/d-keycloak.md` |
| Phase Two extension internals | `research-output/appendix/c-phasetwo.md` |
| Evidence register, open questions, proposed experiments | `research-output/evidence-and-unknowns.md` |
