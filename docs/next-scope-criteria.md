# Next scope: acceptance criteria

Written 26 November 2026 by the implementing agent, before building (NS-17). Sources:

- the real WorkOS captures in `captures/workos-real/next-scope/` (Demo environment, 26 November 2026);
- `research-output/appendix/b-workos-auth-docs.md` and `e-workos-enterprise-docs.md`;
- the SDK sources: `@workos-inc/node` 12.4.0 and `workos` (Python) 10.9.0.

"Met" means a recorded run through the unchanged SDK packages, with evidence under
`conformance/evidence/`. Where real WorkOS is later seen to differ from a criterion, the criterion is
corrected and the change is listed in §9.

Every criterion that names an error means: that status, that `code` (or `error`), and the captured
message where one was captured.

**Where the captures already overrule the decision record.** These are recorded in
[decisions.md](decisions.md) as D-29 to D-33 and reflected below:

| Decision | What real WorkOS does | What is built |
|---|---|---|
| NS-16 `Idempotency-Key` | Ignores the key on `/organizations` and `/user_management/users`: a replay creates a second object, and no error is returned for a different body (`orgs.json`) | Replays are honoured as NS-16 decided (the stored response is returned). The same key with a different body is processed as a new request, because that is "the error real WorkOS returns": none |
| NS-14 domain uniqueness | Lets two organizations hold the same domain, pending or `verified` through `domain_data` (`orgs.json`, `domains.json`). DNS verification of such a domain could not be captured | NS-14 is kept as the default, because it is the owner's decision and the stricter rule. An environment setting reproduces the captured behaviour |
| NS-11 `pending` | Creates the user and a `pending` membership when the invitation is sent, also for an email with no user (`invitations.json`) | NS-11 as decided: `pending` is derived for existing users only, and no user is created at invitation time. The difference is a stated limit |
| NS-08 cursors | `before` and `after` are relative to the list order, and `list_metadata` is as the PoC already had it (`followup.json`) | Same semantics, now from the database |
| Multiple roles | The Demo environment answers 422 `multiple_roles_not_enabled` | Several roles are on by default (NS-06); the captured refusal is reproduced when the environment setting is off |

## 1. Groundwork (G)

| # | Criterion |
|---|---|
| G1 | Lists of organizations, users, memberships, invitations, sessions, connections and events page through the database: with 250 rows, `limit=100` three times reads every row exactly once, in both orders, and the Keycloak SQL log shows a bounded query per page (no full read) |
| G2 | Cursor semantics as captured: `after`/`before` relative to the list order; default order `desc`; `list_metadata.after` is the last ID when rows follow, `before` the first ID when rows precede; an unknown cursor returns an empty page; both cursors together → 422 with both field errors |
| G3 | `limit` outside 1–100, a non-numeric `limit` and an unknown `order` → 422 `Validation failed` with the captured field messages |
| G4 | A row inserted or deleted between two pages neither repeats nor hides another row |
| G5 | The purge job deletes expired and used rows of every `WOS_*` table past their retention, and nothing still valid. Run on a timer and at start |
| G6 | Deleting a user in the Keycloak admin console removes the extension's rows for that user (sessions, refresh tokens, pending steps, codes, factors, ID-map rows) and ends their sessions |
| G7 | The Keycloak event listener is enabled for every environment by the environment setup call, and survives a restart |
| G8 | `Idempotency-Key`: a replayed POST with the same key and body returns the first response (same status and body, one object created). Records are per environment and kept 24 h. The key is stored as a hash and the response encrypted |
| G9 | Captures of every new operation exist under `captures/workos-real/next-scope/`, with secrets and the environment's other records removed |

Negative cases: G-N1 the same idempotency key in another environment is unknown there. G-N2 the same
key with a different body is processed as a new request (real WorkOS). G-N3 an idempotency key on
`/user_management/authenticate` stores nothing (tokens are never stored). G-N4 a cursor of another
environment returns an empty page.

## 2. Management writes (W)

Organizations.

| # | Criterion |
|---|---|
| W1 | `createOrganization` with `name`, `domainData`, `externalId`, `metadata` → 201 with the captured shape; `created_at` = `updated_at`; the organization is a Phase Two organization visible in Phase Two's API |
| W2 | `getOrganization`, `getOrganizationByExternalId`; `updateOrganization` changes name, metadata (a `null` value removes a key), `external_id` (also to `null`) and replaces the domain set with `domain_data`; `updated_at` moves |
| W3 | `deleteOrganization` → 202 `Accepted`; afterwards 404; its memberships, invitations, roles and sessions for it are gone |
| W4 | `listOrganizations` with `domains` filter |

Negative: W-N1 duplicate `external_id` → 400 `external_id_already_used`. W-N2 missing name → 422
`name must be a string`. W-N3 metadata that is not a flat string map → 422. W-N4 unknown ID on get,
update, delete → 404 `entity_not_found` "Organization not found". W-N5 invalid domain → 422;
consumer domain (`gmail.com`) → 422 as captured. W-N6 an organization of another environment is not
found. W-N7 a duplicate name is allowed (captured).

Organization domains.

| # | Criterion |
|---|---|
| W5 | `createOrganizationDomain` → 201 `pending`, `verification_strategy: dns`, a `verification_token`; lower-cased |
| W6 | `getOrganizationDomain`; `verifyOrganizationDomain` checks the DNS TXT record and returns the domain (still `pending` when the record is missing); `deleteOrganizationDomain` → 204, then 404 |
| W7 | A domain verified through DNS becomes `verified`, and home-IdP routing and JIT membership follow it |
| W8 | NS-14: adding or verifying a domain that another organization of the environment has verified → 409 `domain_verified_by_another_organization` (no WorkOS equivalent; with the setting `domain-uniqueness=off` the captured WorkOS behaviour applies) |
| W9 | A conflict made out of band in Phase Two (two organizations verified for one domain) is logged, and hosted and headless domain routing pick neither |

Negative: W-N8 duplicate in the same organization → 409 `domain_already_exists`. W-N9 verify a
verified domain → 400 `domain_already_verified`. W-N10 unknown organization / domain → 404. W-N11
missing fields → 422.

Users.

| # | Criterion |
|---|---|
| W10 | `updateUser`: names, `metadata` (null removes), `external_id`, `locale`, `email_verified`, password (Keycloak policy, WorkOS error shape) |
| W11 | Email change: the email changes, `email_verified` becomes false unless set in the same call; the user signs in with the new address and not the old |
| W12 | `getUserByExternalId` |
| W13 | `deleteUser` → 200 empty; then 404; memberships gone; refresh → 400 `invalid_grant`; the extension's rows are removed |

Negative: W-N12 email in use → 400 `email_not_available`. W-N13 invalid email → 422 `email_required`.
W-N14 `external_id` in use → 400 `external_id_already_used`. W-N15 unknown user → 404. W-N16 weak
password → 400 `password_strength_error`.

Memberships and connections.

| # | Criterion |
|---|---|
| W14 | `createOrganizationMembership` → 201 with the default role; with `roleSlug`; object includes `user`, `organization_name`, `status`, `role`, `roles` |
| W15 | Creating an existing membership returns it (201, same ID); creating one that is inactive reactivates it with the default role |
| W16 | `updateOrganizationMembership` with `roleSlug` and `roleSlugs`; `deleteOrganizationMembership` → 200 empty, then 404; a refresh for that organization then fails as in D-24 |
| W17 | `deleteConnection` removes the identity provider; `getConnection` → 404; sign-in through it is refused |

Negative: W-N17 unknown role → 422 `invalid_role`. W-N18 `role_slug` with `role_slugs` → 422. W-N19
unknown user → 404 `entities_not_found`; unknown organization → 404. W-N20 missing fields → 422 with
both coded errors. W-N21 list with neither filter → 400 with the captured message. W-N22 delete
unknown connection → 404.

## 3. Roles and permissions (R)

| # | Criterion |
|---|---|
| R1 | `createEnvironmentRole` creates a Keycloak realm role marked `workos.role=true`, mirrored as a same-named Phase Two role in every organization, including organizations created later (through this API or in Phase Two) |
| R2 | `listEnvironmentRoles`, `getEnvironmentRole`, `updateEnvironmentRole`; `setEnvironmentRolePermissions`, `addEnvironmentRolePermission`; permission slugs are role attributes; shape as captured (`type: EnvironmentRole`) |
| R3 | Permissions: `createPermission`, `listPermissions`, `getPermission`, `updatePermission`, `deletePermission` (removed from every role) |
| R4 | Organization roles (NS-07): `createOrganizationRole` (slug must start `org-`), list (environment roles first, then the organization's), get, update, delete, set/add/remove permissions; `type: OrganizationRole`; legacy `GET /organizations/{id}/roles` |
| R5 | A membership holds several roles; `role` is the first by priority and `roles` all of them; the access token carries `role`, `roles` and the union of `permissions` |
| R6 | A role or permission change shows in the next access token (refresh), without signing in again |
| R7 | The default role (`member`) is given to memberships created without one; it can be changed per environment |

Negative: R-N1 duplicate slugs → 409 `role_slug_conflict`, `organization_role_slug_conflict`,
`permission_slug_conflict`. R-N2 invalid slugs → 422 with the captured messages. R-N3 unknown
permission on a role → 422 `invalid_permission_slug`. R-N4 an organization role is not visible from,
or assignable in, another organization (404 / 422 `invalid_role`). R-N5 environment roles cannot be
changed or deleted through the organization routes (404). R-N6 deleting a role that members hold →
409 `role_has_assignments`. R-N7 with several roles disabled for the environment, `role_slugs` → 422
`multiple_roles_not_enabled`. R-N8 Phase Two's own eleven administrative roles never appear as
WorkOS roles. R-N9 FGA routes (resources, role assignments, `check`, groups) → 501.

## 4. Invitations, membership status, Admin Portal

Invitations (I).

| # | Criterion |
|---|---|
| I1 | `sendInvitation` → 201 with the captured shape, `pending`, default expiry 7 days, `role_slug` default role when an organization is named; an email goes out through a Keycloak template; a Phase Two invitation row mirrors it while pending |
| I2 | `getInvitation`, `findInvitationByToken`, `listInvitations` (by organization, by email), `resendInvitation` (new email, same token) |
| I3 | `revokeInvitation` → `revoked`, `revoked_at`; the Phase Two row is gone |
| I4 | `acceptInvitation` → `accepted`, `accepted_user_id`; the Phase Two membership exists with the invitation's roles; the Phase Two row is gone |
| I5 | Headless: `authenticateWithPassword` with `invitationToken` signs in, accepts, and puts the session in that organization; `createMagicAuth` with `invitationToken` accepts for that email |
| I6 | Hosted: `getAuthorizationUrl` with `invitationToken` → the invited person signs up or signs in, and returns to the app as a member of the organization, session in it |
| I7 | Expiry: after `expires_at` the state reads `expired`, the token is refused, and the Phase Two row is removed |
| I8 | NS-10: an invitation created in Phase Two is adopted (WorkOS ID, token, expiry) and appears in `listInvitations`; a mirrored invitation accepted through Phase Two's `/orgs/me/invitations` is marked accepted (or, if expired, the membership is removed and the refusal logged) |
| I9 | The token is stored hashed for lookup and encrypted for display; never in plain |

Negative: I-N1 duplicate → 400 `email_already_invited_to_organization` / `email_already_invited`.
I-N2 member already → 400 `user_already_organization_member`; application invitation for an existing
user → 400 `user_already_exists`. I-N3 unknown role → 400 `invalid_role`; unknown organization or
inviter → 404. I-N4 `expires_in_days` 0 / 31 → 400 `expires_in_days_too_short` / `_too_long`. I-N5
used, revoked or expired token on a grant → 400 `invitation_invalid`; unknown token → 404 "Invite not
found". I-N6 a token of another environment is unknown. I-N7 revoke / resend / accept when not
pending → the captured 400s. I-N8 a token offered by a signed-in user with another email does not
accept the invitation (hosted and headless). I-N9 Phase Two's invitation required action and
auto-join authenticator are in no environment flow.

Membership status (S).

| # | Criterion |
|---|---|
| S1 | `deactivateOrganizationMembership` → `inactive` (idempotent); stored as member attribute `workos.status`; the member's sessions in that organization end (refresh → 400 `invalid_grant` "Session has already ended.") |
| S2 | An inactive member is not a member for sign-in (no organization, or not offered in selection), switch, listing by default, and `listUsers({ organizationId })` |
| S3 | `listOrganizationMemberships({ statuses })` filters `active`, `inactive`, `pending`; default is active only |
| S4 | `reactivateOrganizationMembership` → `active`, roles kept |
| S5 | `pending`: an open invitation for an existing user shows as a pending membership with the ID it keeps once accepted |

Negative: S-N1 selecting an inactive organization → 400 `invalid_organization_id`. S-N2 unknown
`statuses` value → 422. S-N3 creating a membership while one is pending → 400
`cannot_reactivate_pending_organization_membership`. S-N4 unknown membership → 404.

Admin Portal (P).

| # | Criterion |
|---|---|
| P1 | `generateLink({ intent: 'sso' })` → `{ link }`; opening it once within 5 minutes lands in the idp-wizard for that organization, signed in |
| P2 | `intent: 'domain_verification'` lands on the admin portal's domains screen for that organization |
| P3 | The link token is stored hashed; the Phase Two session it mints is short-lived to redeem |

Negative: P-N1 second use → refused. P-N2 after 5 minutes → refused. P-N3 other intents → 501.
P-N4 missing / unknown intent → 400 `invalid_portal_link_intent`; missing organization → 422;
unknown organization → 404. P-N5 a link of one environment is unknown on another.

## 5. Events and webhooks (E)

| # | Criterion |
|---|---|
| E1 | Each write through this API appends one event in the same transaction: `user.*`, `organization.*`, `organization_domain.*`, `organization_membership.*`, `invitation.*`, `role.*`, `organization_role.*`, `permission.*`, `session.created`, `session.revoked`, `authentication.*_succeeded/_failed`, `connection.deleted`; shapes as captured |
| E2 | `listEvents({ events })` returns them oldest first with `list_metadata.after`; `after`, `rangeStart`/`rangeEnd`, `organizationId` filter; envelope as captured |
| E3 | Out-of-band changes reach the log through the listener: user created/updated/deleted in the admin console, Phase Two organization, membership, role and invitation changes |
| E4 | Webhook endpoints: create (secret returned), list, update (events, status), delete; shapes and errors as captured |
| E5 | A matching event is delivered as a POST whose `WorkOS-Signature` the unchanged SDK's `webhooks.constructEvent` accepts with the endpoint secret |
| E6 | Delivery is durable: a failing endpoint is retried with back-off, and a delivery pending at restart is delivered after it |
| E7 | A disabled endpoint, or one not subscribed to the event, receives nothing |

Negative: E-N1 no `events` → 400 `invalid_events_request`; unknown event name → 400. E-N2
`range_start` with `after` → 400. E-N3 non-HTTPS endpoint → 422 `invalid_url`; unknown event type →
422; empty events → 422; duplicate URL → 409 `duplicate_endpoint`. E-N4 events and endpoints of one
environment are invisible to, and never delivered for, another. E-N5 a wrong secret, a changed body
or an old timestamp fails SDK verification. E-N6 a write that fails leaves no event.

## 6. Tier 1 extras (X)

| # | Criterion |
|---|---|
| X1 | Standalone SSO: `sso.getAuthorizationUrl({ connection \| organization \| provider })` → IdP → `sso.getProfileAndToken` → profile with the documented fields, `raw_attributes` from the brokered identity; `sso.getProfile({ accessToken })` |
| X2 | Passkeys: a user with a registered passkey signs in on the hosted page without a password; `authentication_method` is `Passkey` |
| X3 | Hosted Magic Auth: the hosted page emails a six-digit code and signs the user in with it; `authentication_method` is `MagicAuth` |
| X4 | `provider=MicrosoftOAuth`, `GitHubOAuth`, `AppleOAuth` route to the provider; a real sign-in returns `authentication_method` of that provider |

Negative: X-N1 an AuthKit code at `/sso/token` and an SSO code at `/user_management/authenticate` →
`invalid_grant`. X-N2 `/sso/token` without the key → refused; bad code → 400 `invalid_grant`.
X-N3 `/sso/profile` with a bad or expired token → 401. X-N4 unregistered `redirect_uri` on
`/sso/authorize` never redirects there. X-N5 a provider that is not configured → error at the app.

## 7. SDK matrix (K)

| # | Criterion |
|---|---|
| K1 | Every suite passes on the latest set: `@workos-inc/node` 12.4.0 and `@workos-inc/authkit-nextjs` 4.6.3 (the latest release is the pinned one) |
| K2 | Every suite that existed before this scope passes on the regression pins: node 12.3.0, authkit-nextjs 4.6.3 |
| K3 | `workos` (Python) 10.9.0, unchanged: headless sign-in, management writes, roles, invitations, events and webhook verification |

## 8. Rules that hold throughout (checked by the negative cases above)

- Unsupported operations answer 501 `unsupported_operation`: Directory Sync, Audit Logs, Widgets,
  FGA, other portal intents, and every other path under a WorkOS root.
- Environments are isolated for keys, tokens, codes, invitations, portal links, events, webhooks and
  idempotency records.
- A session's organization never comes from Phase Two's active-organization attribute.

## 9. Corrections made after writing

| Criterion | Before | After | Why |
|---|---|---|---|
| G1 | Connections listed among the database-paged lists; evidence "the Keycloak SQL log" | Connections (and a user's factors) page in memory with the same cursor semantics; evidence is the statement log of Postgres | Keycloak keeps no creation time for identity providers and serves them from its own cache; a user has a handful of factors (D-32) |
| W6 / E1 | A failed verification emits `organization_domain.verification_failed` | A check that finds no record emits `organization_domain.updated`; `verification_failed` never fires | Real WorkOS emitted `organization_domain.updated` for the immediate response (`events.json`); its `verification_failed` ends a retry period this single check does not have, and the SDK expects a different payload for it (D-38) |
| W10 | (implicit) `name` is first plus last | `name` is its own field | Captured: `name: null` beside both names (D-40) |
| I6 | "signs up or signs in" with a password on the sign-up form | Sign-up here is email and names, address verification, then a password | That is this Keycloak's sign-up (D-46); the criterion's outcome is unchanged |
| I8 | A Phase Two acceptance is marked accepted by the listener | Marked accepted just after Phase Two's request commits (0.3 s, 3 s, and on the next list) | Phase Two raises its event from a nested transaction that cannot see the change (D-39) |
| P2 | Lands on the domains screen | Lands in the portal's domains area; the portal itself moves on to its "add" sub-screen when it likes | Observed |
| X-N5 | (unspecified) | A missing selector or unconfigured provider returns to the registered redirect URI with `error=invalid_request`; an unknown organization or connection is a 400 page | Real WorkOS could not be captured here: the Demo environment has no registered localhost redirect URI |
| X2 | Any environment | Checked on env-c | Chrome allows WebAuthn only on a trusted origin (D-46) |
