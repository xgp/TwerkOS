# Next scope: decision record

**Recorded 26 November 2026 from an interview with the project owner.** It is based on
[next-scope-analysis.md](next-scope-analysis.md). Each answer below is the owner's choice from a
set of options. Where this record and earlier documents disagree, this record wins for the next
scope. The PoC's own decisions (D-01 to D-28) still hold unless an entry here changes them.

> **Outcome, 26 November 2026.** All twenty decisions were carried out; results are in
> [progress.md](progress.md#next-scope). Real WorkOS behaviour, captured before building,
> contradicted the premise of five of them. What was built in each case, and why, is in
> [decisions.md](decisions.md):
>
> | Decision | What the capture showed | Entry |
> |---|---|---|
> | NS-16 | WorkOS ignores `Idempotency-Key` on these endpoints; there is no error for a different body | D-29 |
> | NS-14 | WorkOS lets two organizations hold the same verified domain. The rule here is kept as the default, with a setting for WorkOS's behaviour | D-30 |
> | NS-11 | WorkOS creates the user and a pending membership when an invitation is sent. `pending` here is for existing users only, as decided | D-31 |
> | NS-08 | Cursor semantics, settled from the capture | D-32 |
> | NS-06 | Several roles per membership is an environment setting in WorkOS, off in the Demo environment; on by default here | D-33 |
>
> NS-04: `@workos-inc/authkit-nextjs` has no release after 4.6.3, so the latest is the pin (D-49).
> NS-19: Microsoft and GitHub apps were created and the owner's sign-ins recorded; Apple is open
> (`needs-owner.md` §8). NS-20: no Phase Two code was changed.

## 1. Decisions

| ID | Question | Decision | Matches recommendation? |
|---|---|---|---|
| NS-01 | Scope of the new claim | **Tier 1 + Tier 2.** Organization, user, membership and domain writes; roles and permissions; invitations; membership status; Admin Portal; Events API and webhooks. Directory Sync and Audit Logs stay out | Yes |
| NS-02 | Write paths | **WorkOS API primary + reconcile.** The WorkOS API is the main write path. Phase Two's admin portal, idp-wizard, the Keycloak admin console and SCIM stay usable. A Keycloak event listener in this extension handles out-of-band changes: cleanup, ID assignment and event emission | Yes |
| NS-03 | Where new state lives | **Here first, promote on leak.** New state goes in this extension's tables or in existing attribute slots. Each place where Phase Two's own surfaces ignore it is a written leak. Promote an item to keycloak-orgs only when its leak matters | Yes |
| NS-04 | SDKs certified | **Latest `@workos-inc/node` and `@workos-inc/authkit-nextjs`, plus `workos-python`** | Partly. Recommendation was to stay on the current pins |
| NS-05 | Fate of the current pins | **Move to latest; keep node 12.3.0 / authkit-nextjs 4.6.3 as a regression pin set.** The existing suites keep running against them, so the recorded claim stays true | Yes |
| NS-06 | Roles model | **Environment roles are realm roles with attributes, mirrored into each organization.** They are Keycloak realm roles marked `workos.role=true`. Permission slugs are role attributes. Each role is mirrored as a same-named Phase Two org role in every organization, and assignment uses Phase Two org role mappings. A membership may hold several roles. The migrator moves permissions from the description to attributes | Yes |
| NS-07 | Organization-specific roles | **In scope.** A Phase Two org role that is not mirrored from a realm role. Its permissions live in an extension table keyed by organization and role | Yes |
| NS-08 | Pagination | **Keyset cursors via JPQL.** The sort key is created time plus ID. Queries read Keycloak's and keycloak-orgs' tables directly. Organization `created_at` is stored here because Phase Two has none | Yes |
| NS-09 | Invitations | **Own table, mirrored to a Phase Two row while pending.** `WOS_INVITATION` holds the token hash, expiry, state, inviter and roles. Email goes out through Keycloak templates. Acceptance works through hosted sign-in or sign-up with `invitation_token` and through the headless grants, and creates the Phase Two membership. The Phase Two row is deleted on accept, revoke or expiry | **No.** Recommendation was no mirror row |
| NS-10 | Phase Two invitation paths | **WorkOS rules win; adopt Phase Two invitations.** See §2 | Yes |
| NS-11 | Membership status | **Member attribute + end sessions.** See §2 | Yes |
| NS-12 | Admin Portal | **Intents `sso` (idp-wizard) and `domain_verification` (phasetwo-admin-portal domains screen).** The WorkOS link is this extension's own single-use token, redeemable for 5 minutes and scoped to the organization. It then mints the Phase Two portal-link session. Other intents answer 501 | Yes |
| NS-13 | Events and webhooks | **Own log and own delivery.** See §2 | Yes |
| NS-14 | Domain uniqueness | **Enforce WorkOS's rule in the API.** Adding or verifying a domain that another organization in the environment has verified is refused. A conflict created out of band in Phase Two is logged, and domain routing picks neither organization | Yes |
| NS-15 | Tier 1 extras | **All four:** standalone SSO API (`/sso/authorize`, `/sso/token`, `/sso/profile`; `raw_attributes` from the brokered identity's mapped attributes), passkeys in hosted sign-in, Microsoft/GitHub/Apple social sign-in, hosted email OTP (Magic Auth) | n/a (multi-select) |
| NS-16 | Ground truth and idempotency | **Capture real responses and honour `Idempotency-Key`.** See §2 | Yes |
| NS-17 | Acceptance criteria | **The agent writes them and does not pause.** Criteria and negative cases for every feature, written from real captures and docs, committed before building. Real WorkOS behaviour overrides a criterion, and each override is recorded | Yes |
| NS-18 | Git | **Local branch `next-scope` from `main`, committed as `xgp`.** No push and no PR | Yes |
| NS-19 | Social OAuth apps | **The agent creates them through the owner's Chrome.** Microsoft (Entra app registration), GitHub (OAuth App) and Apple (skipped if there is no paid developer account). Secrets go in untracked local files. The owner's real sign-ins are recorded with the owner-browser script | Yes |
| NS-20 | Changes to Phase Two extensions | **On a new branch, only if unavoidable.** This applies in `../keycloak-orgs` and `../keycloak-events`, only after confirming the work cannot be done here. Fetch, then branch from current `main`. Leave existing branches and untracked files alone, do not push, and record the change and the reason | Yes |

## 2. Detail on the larger decisions

**NS-10, Phase Two invitation paths.**
- Phase Two's invitation required action and auto-join authenticator are kept out of every
  environment's flows.
- If a mirrored invitation is accepted through Phase Two's `/orgs/me/invitations` REST call
  anyway:
  - if the invitation has not expired, the listener marks it accepted and emits the event;
  - if it has expired, the membership is removed and the refusal is logged.
- Invitations created directly in Phase Two are adopted. The listener gives them a WorkOS ID, a
  token and an expiry, so they appear in `listInvitations`.

**NS-11, membership status.**
- Status is stored as the Phase Two member attribute `workos.status`. An absent value means
  `active`.
- The extension's token, switch, organization-selection and listing paths treat `inactive` as not
  a member. Deactivating ends that organization's WorkOS sessions, and reactivating keeps the
  member's roles.
- `pending` is derived from an open invitation for an existing user.
- Leak: Phase Two's own token mappers and portal still show an inactive member as a member.

**NS-13, events and webhooks.**
- `WOS_EVENT` is a durable, ordered event log per environment. It is written in the same
  transaction as the extension's writes, and the listener adds out-of-band changes.
- `/events` serves it with cursors.
- Webhook endpoints are configured per environment.
- A database-backed outbox worker delivers webhooks. Its retries survive restarts, and its
  signature is `WorkOS-Signature: t=…,v1=…`, which the SDKs' webhook verification accepts.
- Phase Two paths that emit no Keycloak event (appendix C §A10) are recorded as coverage leaks.

**NS-16, ground truth and idempotency.**
- `conformance/capture-real.mjs` is extended to every new write operation, invitations, events
  and webhooks. It runs in the owner's disposable Demo environment and deletes what it creates.
- `Idempotency-Key` handling:
  - the key, a hash of the request and the response are stored for 24 h per environment;
  - a replay returns the stored response;
  - the same key with a different body returns the error that real WorkOS returns.

## 3. Out of scope

- Directory Sync / SCIM APIs and Audit Logs.
- Admin Portal intents other than `sso` and `domain_verification`.
- Widgets, Fine-Grained Authorization, Vault, Radar, feature flags, HRIS connectors and dashboard
  impersonation.
- SPA SDKs (`authkit-js`).

## 4. Carried over unchanged

- Rules 1–8 of [coding-agent-prompt.md](coding-agent-prompt.md), with rule 7 replaced by NS-18.
- No weakened security checks and no SDK forks.
- Unsupported operations answer 501.
- Results are reported honestly.
