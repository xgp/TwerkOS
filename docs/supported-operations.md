# Supported operations

The compatibility claim: **AuthKit sign-in, and the Organizations, User Management, roles,
invitations, Admin Portal link, Events and webhook operations below, compatible with these unchanged
SDKs.** It is not general WorkOS compatibility.

| SDK | Version | Role |
|---|---|---|
| `@workos-inc/node` | 12.4.0 | Latest, certified (NS-04) |
| `@workos-inc/authkit-nextjs` | 4.6.3 | Latest, certified. No newer release exists, so it is also the pin |
| `workos` (Python) | 10.9.0 | Certified for the server API (NS-04) |
| `workos` (Ruby) | 11.1.0 | Latest, tested for the server API and the standalone SSO API |
| `workos` (Ruby) | 5.26.0 | Older major version (module methods), tested for the calls it has, Keygen's SSO flow included (SP- and IdP-initiated) |
| `@workos-inc/node` | 12.3.0 | Regression pin (NS-05): every suite keeps passing on it |
| `@workos-inc/authkit-react` on `@workos-inc/authkit-js` | 0.16.3 on 0.20.5 | Latest, tested in devMode only (suite `authkit-js`, D-136): sign-in, refresh, reload, sign-out. devMode off, the cookie-based refresh, is not implemented ([not-implemented.md](not-implemented.md)) |

The latest acceptance results are in
[conformance/evidence/RESULTS.md](../conformance/evidence/RESULTS.md). What is not implemented, product by product and
route by route, is in [not-implemented.md](not-implemented.md).

Any other path under a WorkOS API root (`/user_management`, `/sso`, `/organizations`,
`/organization_domains`, `/connections`, `/auth`, `/api_keys`, `/portal`, `/directories`,
`/directory_users`, `/directory_groups`, `/events`, `/webhook_endpoints`, `/audit_logs`,
`/authorization`, `/widgets`, `/vault`, `/passwordless`, `/feature-flags`, `/sdk`, `/radar`,
`/agents`, `/connect`, `/data-integrations`, `/x`, `/oauth2`, `/authkit`, `/flag_rules`,
`/flag_targets`) answers **501** `{"code":"unsupported_operation","message":"<METHOD> <path> is not supported by this server. …"}`.
That covers `POST /directories/{id}/sync`, Audit Logs, Widgets, Fine-Grained Authorization (resources, role
assignments, `check`, groups), Vault, Radar, feature flags, and Admin Portal intents other than `sso`,
`dsync` and `domain_verification`. 501 is not in the SDKs' retry lists, so the caller sees one clear failure.
`/scim` is different: `/scim/v2.0/{segment}/…` on the environment's hostname, where the segment is
the directory's `external_key` (the URL WorkOS gives an IdP) or the organization ID, is the
organization's SCIM endpoint for its directory (the same server as Phase Two's
`/realms/{realm}/scim/v2/organizations/{organization ID}/`). Other `/scim` paths answer 404. Setting
up a directory and what its IdP sends are in [directory-sync.md](directory-sync.md); setting up an SSO
connection and how sign-in finds it, in [sso.md](sso.md).

Auth column: **key** = environment API key as `Authorization: Bearer`; **public** = no key;
**key or public** = `client_id` plus PKCE without a key, or with the key as `client_secret`.

Every POST made with the key honours `Idempotency-Key`: a replay of the same request returns the
first response (D-29).

## Sign-in

| Operation (SDK method) | HTTP | Auth | Notes |
|---|---|---|---|
| `getAuthorizationUrl` / AuthKit sign-in | `GET /user_management/authorize` | public | `provider=authkit`, `GoogleOAuth`, `MicrosoftOAuth`, `GitHubOAuth`, `AppleOAuth` (each if configured), `connection_id`, `organization_id`, `invitation_token`; `login_hint`, `screen_hint=sign-up`, `prompt`, `max_age`, `state`, S256 PKCE. Unknown client or unregistered `redirect_uri`: 400 page, no redirect. A connection or SSO-organization selector (or `prompt=login`) ends the browser's Keycloak session first (D-25) |
| Hosted page | Keycloak's browser flow | | Email, then password, passkey or a code sent by email; TOTP if enrolled; sign-up; organization picker |
| Invitation link | `GET /user_management/invite?invitation_token&client_id` | public | Where invitation emails point; restarts sign-in in the application with the token (D-39) |
| `authenticateWithCode` | `POST /user_management/authenticate` `authorization_code` | key or public | PKCE-bound codes need the verifier; codes without PKCE need the key. 5-minute, single-use. `invitation_token` accepted |
| `authenticateWithRefreshToken` (incl. `switchToOrganization`) | `… refresh_token` | key or public | Rotation, 30 s replay grace (WorkOS's is longer, D-27), `organization_id` switch; 400 `sso_required` with `authkit_redirect_url` for SSO-only organizations. The refresh token comes from the body only (authkit-js's devMode); a refresh token in a cookie (devMode off) is not read |
| Browser calls (authkit-js) | `OPTIONS` and `POST /user_management/authenticate` | public | CORS (D-136): an origin in the named application's `cors_origins` gets `Access-Control-Allow-Origin` (the exact origin), `Access-Control-Allow-Credentials: true` and `Vary: Origin`, on success and on errors. The preflight carries no client ID, so it allows an origin that any application of the environment lists. Any other origin gets the same response without the headers, which the browser refuses. No other route sends CORS headers: authkit-js reaches the others by navigation |
| `authenticateWithPassword` | `… password` | key | Keycloak brute-force protection applies. `invitation_token` accepted |
| `authenticateWithMagicAuth` | `… urn:workos:oauth:grant-type:magic-auth:code` | key | `invitation_token` accepted |
| `authenticateWithEmailVerification` | `… urn:workos:oauth:grant-type:email-verification:code` | key | |
| `authenticateWithTotp` | `… urn:workos:oauth:grant-type:mfa-totp` | key | |
| `authenticateWithOrganizationSelection` | `… urn:workos:oauth:grant-type:organization-selection` | key | An inactive membership: 400 `invalid_organization_id` |
| JWKS (`getJwksUrl`) | `GET /sso/jwks/{client_id}` | public | 404 `entity_not_found` for an unknown client |
| Discovery | `GET /user_management/{client_id}/.well-known/openid-configuration` | public | The five fields WorkOS returns |
| `getLogoutUrl` / `signOut` | `GET /user_management/sessions/logout?session_id&return_to` | public | Ends the session, its refresh tokens and the Keycloak browser session; `return_to` must be registered |
| `revokeSession` | `POST /user_management/sessions/revoke` | key | |
| `listSessions` | `GET /user_management/users/{id}/sessions` | key | Active sessions |

Access tokens carry `role` (first by priority), `roles` and the union of `permissions` for the
session's organization ([roles-and-permissions.md](roles-and-permissions.md)). `authentication_method` is `Password`, `MagicAuth`, `Passkey`, `SSO`,
`GoogleOAuth`, `MicrosoftOAuth`, `GitHubOAuth` or `AppleOAuth`.

Grants refused with `invalid_request` ("not supported by this server"): device code, Radar SMS/email, email completion.

Turning the methods on and off, the password policy, social providers, MFA and sessions in the admin
UI are in [authentication.md](authentication.md).

## Standalone SSO API

| SDK method | HTTP | Auth | Notes |
|---|---|---|---|
| `sso.getAuthorizationUrl` | `GET /sso/authorize` | public | `connection`, `organization` or `provider`; `state`, `login_hint`, PKCE |
| `sso.getProfileAndToken` | `POST /sso/token` | key, or PKCE verifier | 10-minute code; returns `access_token`, `expires_in` and `profile` |
| (IdP-initiated SAML, no SDK method) | `POST` to the connection's ACS URL, unsolicited | public | To the default application (or the RelayState's `client_id`): its sign-in endpoint with `connection_id` if it has one, else its default redirect URI (or a registered RelayState `redirect_uri`) with a `code` and no `state`, for `sso.getProfileAndToken`. A replayed assertion is refused. Off per connection with the identity provider's `workos.idp_initiated_sso=false` ([sso.md](sso.md#sign-in-started-at-the-identity-provider)) |
| `sso.getProfile` | `GET /sso/profile` | the SSO access token | Valid 10 minutes |
| `sso.getConnection`, `listConnections`, `deleteConnection` | `GET /connections/{id}`, `GET /connections`, `DELETE /connections/{id}` | key | Enterprise connections only; filters `organization_id`, `connection_type`, `domain`. Delete removes the Keycloak identity provider |
| (IdP-facing, no SDK method) | `POST /sso/saml/acs/{key}`, `GET /sso/saml/metadata/{key}`, `GET /sso/oidc/callback/{key}` | public | WorkOS's SSO URL formats, for connections migrated from WorkOS ([migrating-from-workos.md](migrating-from-workos.md)): on a domain of yours that moves with DNS, the IdP keeps the ACS URL or redirect URI it has; otherwise it adds the same path on the SSO host. Unknown key: 404 `entity_not_found` |

## Users, factors, codes

| SDK method | HTTP | Notes |
|---|---|---|
| `getUser`, `getUserByExternalId` | `GET /user_management/users/{id}`, `…/external_id/{external_id}` | |
| `listUsers` | `GET /user_management/users` | `email`, `organization_id` (active members), cursors |
| `createUser` | `POST /user_management/users` | Password checked by Keycloak's policy; 400 `password_strength_error`; duplicate 400 `user_creation_error` |
| `updateUser` | `PUT /user_management/users/{id}` | Names, `name`, `email` (unverified unless `email_verified` comes with it), `email_verified`, `password`, `external_id`, `locale`, `metadata` (a `null` value removes a key). `password_hash` is refused |
| `deleteUser` | `DELETE /user_management/users/{id}` | 200, empty. Memberships, sessions and every row of the extension go with it |
| `createMagicAuth`, `getMagicAuth` | `POST /user_management/magic_auth`, `GET …/{id}` | Creates an unverified user for an unknown email. With `invitation_token`, accepts the invitation |
| `getEmailVerification`, `sendVerificationEmail`, `verifyEmail` | `GET /user_management/email_verification/{id}`, `POST …/users/{id}/email_verification/send`, `…/confirm` | |
| `createPasswordReset`, `getPasswordReset`, `resetPassword` | `POST /user_management/password_reset`, `GET …/{id}`, `POST …/confirm` | 15-minute token; reset ends every session |
| `multiFactorAuth.createUserAuthFactor`, `listUserAuthFactors` | `POST`/`GET /user_management/users/{id}/auth_factors` | TOTP only |
| `multiFactorAuth.getFactor`, `deleteFactor`, `challengeFactor`, `verifyChallenge` | `/auth/factors/{id}`, `…/challenge`, `/auth/challenges/{id}/verify` | |

## Organizations and domains

| SDK method | HTTP | Notes |
|---|---|---|
| `organizations.createOrganization` | `POST /organizations` | `name`, `domain_data` (or the older `domains`), `external_id`, `metadata` |
| `getOrganization`, `getOrganizationByExternalId`, `listOrganizations` | `GET /organizations/{id}`, `…/external_id/{external_id}`, `GET /organizations` | `domains` filter, cursors |
| `updateOrganization` | `PUT /organizations/{id}` | Name, metadata, `external_id`; `domain_data` replaces the domain set |
| `deleteOrganization` | `DELETE /organizations/{id}` | 202 `Accepted`; done when it returns (D-37) |
| `organizationDomains.createOrganizationDomain`, `getOrganizationDomain`, `verifyOrganizationDomain`, `deleteOrganizationDomain` | `POST /organization_domains`, `GET …/{id}`, `POST …/{id}/verify`, `DELETE …/{id}` | DNS TXT at `_org-domain-ownership.<domain>` holding `verification_token` (D-38). NS-14 uniqueness by default (D-30) |

Organizations, members, invitations, domains and their policies in the admin UI are in
[organizations.md](organizations.md).

## Memberships

| SDK method | HTTP | Notes |
|---|---|---|
| `createOrganizationMembership` | `POST /user_management/organization_memberships` | `role_slug` or `role_slugs`; default role otherwise. An existing membership is returned; an inactive one is reactivated |
| `getOrganizationMembership`, `listOrganizationMemberships` | `GET …/{id}`, `GET …` | `user_id` and/or `organization_id`; `statuses` of `active`, `inactive`, `pending` (default active) |
| `updateOrganizationMembership` | `PUT …/{id}` | Roles |
| `deleteOrganizationMembership` | `DELETE …/{id}` | 200, empty |
| `deactivateOrganizationMembership`, `reactivateOrganizationMembership` | `PUT …/{id}/deactivate`, `…/reactivate` | Deactivating ends the member's sessions in that organization |

## Roles and permissions

| SDK method | HTTP |
|---|---|
| `authorization.createEnvironmentRole`, `listEnvironmentRoles`, `getEnvironmentRole`, `updateEnvironmentRole` | `POST`/`GET /authorization/roles`, `GET`/`PATCH /authorization/roles/{slug}` |
| `setEnvironmentRolePermissions`, `addEnvironmentRolePermission` | `PUT`/`POST /authorization/roles/{slug}/permissions` |
| `createOrganizationRole`, `listOrganizationRoles`, `getOrganizationRole`, `updateOrganizationRole`, `deleteOrganizationRole` | `/authorization/organizations/{id}/roles[/{slug}]` |
| `setOrganizationRolePermissions`, `addOrganizationRolePermission`, `removeOrganizationRolePermission` | `…/roles/{slug}/permissions[/{permission}]` |
| `createPermission`, `listPermissions`, `getPermission`, `updatePermission`, `deletePermission` | `/authorization/permissions[/{slug}]` |
| (older route) | `GET /organizations/{id}/roles` |

Environment roles cannot be deleted through the API (WorkOS has no such route); the admin UI deletes them (D-59).
Roles, priority and the token's claims in the admin UI are in [roles-and-permissions.md](roles-and-permissions.md).

## Invitations

| SDK method | HTTP | Notes |
|---|---|---|
| `sendInvitation` | `POST /user_management/invitations` | `email`, `organization_id`, `role_slug`, `expires_in_days` (1–30, default 7), `inviter_user_id`. Email through a Keycloak template (`workos-invitation.ftl`) |
| `getInvitation`, `findInvitationByToken`, `listInvitations` | `GET …/{id}`, `…/by_token/{token}`, `GET …` | `email`, `organization_id`, cursors |
| `acceptInvitation`, `revokeInvitation`, `resendInvitation` | `POST …/{id}/accept`, `…/revoke`, `…/resend` | |

## Directory Sync

| SDK method | HTTP | Notes |
|---|---|---|
| `directorySync.listDirectories`, `getDirectory` | `GET /directories`, `GET /directories/{id}` | `organization_id`, `search` (part of the name or the type), `domain` (deprecated: one of the organization's domains), cursors. As WorkOS, this list's cursors are absolute: `after` lists newer directories and `before` older ones whatever the `order`, and a `limit` above 100 is read as 100 (D-101) |
| `deleteDirectory` | `DELETE /directories/{id}` | 202 `Accepted`. `dsync.deleted`; the directory's users and groups go; the members stay, with their status and roles, no longer `directory_managed` |
| The Python SDK's `list_directory_users`, `get_directory_user` | `GET /directories/{id}/users`, `GET /directories/{id}/users/{userId}` | `group`, `idp_id` (exact), `email` (any case), cursors. Only users the IdP has not deactivated (or deactivated with `dsync-inactive-users = keep`, then `state: inactive`; an Okta directory's deactivated users are gone either way, as on WorkOS). `roles`/`role` are the membership's. No `groups` array |
| The Python SDK's `list_directory_groups`, `get_directory_group` | `GET /directories/{id}/groups`, `GET /directories/{id}/groups/{groupId}` | `user`, cursors |
| `directorySync.listUsers`, `getUser`, `listGroups`, `getGroup` (Node); deprecated in the Python SDK as `list_users`, `get_user`, `list_groups`, `get_group` | `GET /directory_users[/{id}]`, `GET /directory_groups[/{id}]` | `directory` or `group` (users), `directory` or `user` (groups) is required, and `idp_id` and `email` need `directory`, with WorkOS's 422s. Each user carries its `groups`; the lists carry `listMetadata` too. An unknown group answers WorkOS's bare 404 `{"message":"Not Found"}` |

As WorkOS, the user and group lists page with absolute cursors (`after` newer, `before` older,
whatever the `order`) and refuse a `limit` above 100 with 422 (D-102). `POST /directories/{id}/sync`
(Google Workspace) answers 501.

## Admin Portal

| SDK method | HTTP | Notes |
|---|---|---|
| `adminPortal.generateLink` | `POST /portal/generate_link` | Intents `sso` (Phase Two idp-wizard's SSO wizards), `dsync` (idp-wizard's SCIM wizard for the directory's type: Okta, Entra ID or generic SCIM; its provider list while the organization has no directory) and `domain_verification` (Phase Two admin portal, domains). The link is single use, for 5 minutes |

## Events and webhooks

| SDK method | HTTP | Notes |
|---|---|---|
| `events.listEvents` | `GET /events` | `events` (required), `after`, `range_start`, `range_end`, `organization_id`, `limit`. Oldest first. Kept 30 days |
| `webhooks.createWebhookEndpoint`, `listWebhookEndpoints`, `updateWebhookEndpoint`, `deleteWebhookEndpoint` | `/webhook_endpoints[/{id}]` | HTTPS endpoints; `events`, `status` |
| `webhooks.constructEvent` (Node), `webhooks.verify_event` (Python) | none: local | Verifies this server's `WorkOS-Signature` |

Endpoints, signatures, deliveries and retries in the admin UI are in
[events-and-webhooks.md](events-and-webhooks.md).

Events produced: `user.created/updated/deleted`, `organization.created/updated/deleted`,
`organization_domain.created/updated/deleted/verified`,
`organization_membership.created/updated/deleted`, `invitation.created/accepted/revoked/resent`,
`role.created/updated/deleted`, `organization_role.created/updated/deleted`,
`permission.created/updated/deleted`, `session.created/revoked`,
`authentication.password_succeeded/_failed`, `authentication.magic_auth_succeeded/_failed`,
`authentication.sso_succeeded`, `authentication.oauth_succeeded`, `authentication.passkey_succeeded`,
`connection.deleted`, `dsync.deleted`, and from Directory Sync's SCIM writes `dsync.activated` and
`dsync.user.created/updated/deleted`, `dsync.group.created/updated/deleted` and
`dsync.group.user_added/user_removed`, plus `dsync.token.created/revoked` on the Events API only (not
on webhooks, as WorkOS).

Sealed sessions (`loadSealedSession`, `authenticate`, `refresh`, `getLogoutUrl`, and
`session: { sealSession }` on every grant) need no extra endpoint.

## Stated limits

Differences from real WorkOS that an application can observe.

**Sign-in (unchanged from the proof of concept)**
- Password policy is Keycloak's (here: length 10–72, not the email or username). Real WorkOS also rejects breached passwords (`password_pwned`) and weak ones by zxcvbn (`password_too_weak`).
- One-time codes: latest code only, three misses lock, 10-minute lifetime, single use. TOTP follows the realm OTP policy.
- WorkOS's per-email rate limit on authenticate is not reproduced; Keycloak brute-force protection applies per user.
- Headless sign-in does not run the Keycloak authentication flow (D-08).
- Refresh replay: the same successor for 30 s, then `invalid_grant`. Real WorkOS still returned it at 300 s (D-27).
- A user with a verified TOTP factor is always challenged; in WorkOS that is an environment setting (D-27).
- Access tokens can be used until they expire after sign-out or revocation, as with WorkOS.
- `impersonator`, `oauth_tokens`, `entitlements`, `feature_flags` are never returned.
- Several environments are told apart by hostname; TLS must end at a proxy in front of Keycloak, or each environment needs its own certificate (D-20).

**Writes**
- Deletes are immediate; WorkOS's are asynchronous (D-37).
- A domain another organization has verified cannot be added or verified (NS-14); real WorkOS allows it. The setting `domain-uniqueness=off` gives WorkOS's behaviour (D-30).
- `verifyOrganizationDomain` checks DNS once, now. `organization_domain.verification_failed` never fires (D-38).
- `Idempotency-Key` replays are honoured; real WorkOS ignores the key on these endpoints (D-29).
- `GET /organizations` without `order` pages as `order=desc`; real WorkOS has a different cursor convention there. The SDKs always send `order` (D-32).
- Connections and factors are paged in memory; connections are ordered by first sight, since Keycloak keeps no creation time for identity providers (D-32).
- Users need no name; `name` is its own field (D-40). Names are optional in every environment.

**Roles**
- Several roles per membership are on by default; in WorkOS it is off until enabled (D-33).
- Role priority: environment roles oldest first, then organization roles, the default role last, until a team member reorders them in the admin UI, for the environment or for one organization (D-59).
- Environment roles cannot be deleted through the API (as in WorkOS); the admin UI deletes them, moving their holders to the default role and emitting `role.deleted` (D-59).

**Invitations and status**
- No user and no pending membership exists for an invited address until it has an account (D-31).
- An invitation is redeemed only by its exact address; WorkOS also accepts another address of the same corporate domain (D-39).
- Hosted sign-up for an invited address needs sign-up to be allowed in the realm; a token does not open a closed sign-up.
- A new person who signs up on the hosted page verifies the address through Keycloak's email, whatever WorkOS's ten-minute rule would have granted.
- Pending invitations of a deleted organization become `revoked` (D-37).

**Admin Portal**
- The portal session is a Phase Two session of the organization's synthetic admin user. `return_url` and `success_url` are not used, and `revoke_link` is unsupported (D-44).

**Events and webhooks**
- Webhook delivery is at least once. Retry timing differs from WorkOS's (D-43).
- Events for the out-of-scope products are accepted as names and never fire.
- `authentication.*` events carry no IP address or user agent for hosted sign-ins.

**Standalone SSO**
- `role`, `roles`, `groups` and `custom_attributes` of a profile are empty; `raw_attributes` holds what Keycloak's mappers kept (D-45).

## Leaks: where Phase Two's own surfaces ignore this state (NS-03)

State kept here that Phase Two's token mappers, portal, API, SCIM server or idp-wizard do not know
about. None was promoted to keycloak-orgs.

| State | Kept in | What ignores it |
|---|---|---|
| Membership `inactive` | Member attribute `workos.status` | Phase Two's organization token mappers and `/orgs/me` still list the organization; its portal shows the member as a member; its API lets the member act. Only this extension's sign-in, switch and lists exclude them |
| Membership `pending` | `WOS_INVITATION` | Phase Two shows the invitation row, never a pending member |
| Invitation token, expiry, state | `WOS_INVITATION` | Phase Two's invitation has none. Its required action and `/orgs/me/invitations` accept a mirrored invitation without the token, even past expiry; the listener then undoes an expired one (NS-10). Its own invitation email carries no token link |
| Role permissions | Realm role attribute; `WOS_ORG_ROLE` | Phase Two's role mapper emits role names only. Its portal can edit a role's description but shows no permissions |
| Environment roles | Realm roles | Phase Two treats the mirrored organization roles as ordinary per-organization roles: its portal can delete one in a single organization, which removes it from members there until it is granted again |
| Default role | Realm attribute | Members added in Phase Two get no role there; they read as the default role here |
| Domain uniqueness (NS-14) | Enforced in this API | Phase Two's API and portal let a second organization add and verify the same domain. Logged; routing then picks neither |
| Domain object ID, strategy, timestamps | `WOS_ORG_DOMAIN` | Phase Two has only the name and the verified flag |
| Organization `created_at`, `updated_at` | `WOS_ORG` | Phase Two has none; changes made in Phase Two that raise no event do not move `updated_at` |
| Session organization | `WOS_SESSION` | Phase Two's active-organization attribute and mapper are unrelated and never read |
| Events for Phase Two changes | `WOS_EVENT`, through the listener | Phase Two paths that raise no Keycloak admin event are not heard (appendix C §A10): member attribute changes, IdP link and unlink, individual domain add or remove, organization config, invitation resend. Invitation acceptance through Phase Two is heard through its user event and settled just after the request |
| SCIM-provisioned members | Phase Two SCIM | They appear as members with `directory_managed: true`, the default role unless the directory maps groups to roles (then the highest-priority role their groups map to, all of them with multiple roles, else the default role; set in the admin UI's API, `PUT /dashboard/directories/{id}/groups/{groupId}/role`) and their directory user's `custom_attributes`; deleting such a membership answers 422 `organization_membership_directory_managed`, as on WorkOS. A member the IdP first writes after being added another way becomes directory-managed too. A SCIM `active:false` or `DELETE` makes the membership `inactive` and ends the user's sessions in the organization; the Keycloak user stays enabled. A SCIM create for an address that already has a user links to that user when they are a member of the organization (a directory set up again finds its members) or their email is on one of its verified domains, as WorkOS's Directory Provisioning links by email; their names and email stay theirs. Anyone else is refused with 409, where WorkOS would invite them |
| Directory users are users (D-2) | `WOS_DIRECTORY_USER`, a Keycloak user each | Keycloak has no user outside the environment's users, so every directory user is also a user with a `directory_managed` membership, as on WorkOS with Directory Provisioning on. An application that used Directory Sync without AuthKit sees them in `GET /user_management/users`; they cannot sign in until they have a credential or an SSO connection |
| One directory per organization | The organization's SCIM component | WorkOS allows several directories in one organization; Phase Two's SCIM server has one endpoint per organization, so a second directory is refused (409) |
| Directory groups and their role mappings | `WOS_DIRECTORY_GROUP`, `WOS_DIRECTORY_GROUP_MEMBER` | They are not organization roles or Keycloak groups: Phase Two's portal, API and token mappers see only the roles the mappings give members. Phase Two's own SCIM URL answers groups from the same tables |
| Directory user state, `RAW`, custom attributes | `WOS_DIRECTORY_USER` | The Keycloak user holds only what Metatavu's server stores (the address and the names); a deactivated directory user's Keycloak user stays enabled |
| Admin Portal `return_url`, `success_url` | `WOS_PORTAL_LINK` | idp-wizard and the admin portal have no such links |
