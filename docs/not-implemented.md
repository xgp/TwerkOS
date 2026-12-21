# What is not implemented

The parts of WorkOS this server does not provide. The other half, what it does provide, is in
[supported-operations.md](supported-operations.md).

**How this list was made.** Every route that `@workos-inc/node` 12.4.0 calls was compared with the
routes of the extension (`extension/src/main/java/io/phasetwo/keycloak/workos/resource/`). Sections
1 to 3 come from that comparison and from the code; a sample of the routes was also called on the
local stack and answered 501. Section 4 covers WorkOS features that have no route in the SDK
(dashboard settings and hosted services); it is written from the product's documentation, not from a
test.

**What a caller sees.** A route that is not implemented answers 501:

```json
{"code": "unsupported_operation", "message": "<METHOD> <path> is not supported by this server. …"}
```

The SDKs do not retry a 501, so the application gets one clear error. Nothing listed here returns a
partial or empty success, with the exceptions named in §3 (parameters that are accepted and ignored,
events that are accepted as names and never fire).

## 1. Whole products

None of the routes of these products exist. The route prefixes are recognised, so they answer 501
on an environment's hostname.

| Product | SDK namespace | Routes | Closest thing in Phase Two today |
|---|---|---|---|
| Audit Logs | `auditLogs` | `/audit_logs/events`, `/audit_logs/exports`, `/audit_logs/actions/{action}/schemas`, `/organizations/{id}/audit_logs_retention` | Keycloak's own event store; not exposed in WorkOS's format |
| Fine-Grained Authorization | `authorization` (resources, `check`, role assignments) | `/authorization/resources`, `/authorization/organizations/{id}/resources/…`, `/authorization/organization_memberships/{id}/check`, `…/role_assignments`, `/authorization/groups/{id}/role_assignments` | None. Roles and permissions (RBAC) are implemented; resource-scoped authorization is not |
| Groups | `groups` | `/organizations/{id}/groups` and members of a group | None |
| Vault | `vault` | `/vault/v1/kv`, `/vault/v1/keys/*` | None |
| Radar | `radar` | `/radar/attempts`, `/radar/lists/*`, `/user_management/radar_challenges`, and the `radar-sms` and `radar-email` grants | Keycloak brute-force protection per user |
| Feature flags | `featureFlags` | `/feature-flags`, `/flag_rules`, `/flag_targets`, `/sdk/feature-flags`, `/organizations/{id}/feature-flags`, `/user_management/users/{id}/feature-flags` | None. The `feature_flags` claim is never in a token |
| Widgets | `widgets` | `/widgets/token` | None |
| Pipes (data integrations, connected accounts) | `pipes` | `/data-integrations/*`, `/organizations/{id}/connected_accounts/*`, `/organizations/{id}/data_providers`, the same under `/user_management/users/{id}` | None |
| Connect (OAuth applications, M2M) | `connect` | `/connect/applications`, `/connect/client_secrets`, `/oauth2/token`, `/authkit/oauth2/complete`, `/user_management/users/{id}/authorized_applications/{id}` | Keycloak clients, created through Keycloak or through the operator API (`POST /admin/realms/{realm}/workos/applications`) |
| Agents | `agents` | `/agents/blueprints`, `/agents/instances`, `/agents/sessions`, `/agents/registrations`, `/agents/credentials/validate`, `/agents/claims/attempts` | None |
| API keys for an application's own customers | `apiKeys`, `organizations.createOrganizationApiKey`, user API keys | `/api_keys/validations`, `/api_keys/{id}`, `/organizations/{id}/api_keys`, `/user_management/users/{id}/api_keys` | None. The environment's own API key is made through the operator API |
| Passwordless (the older API) | `passwordless` | `/passwordless/sessions`, `…/{id}/send` | Magic Auth (`/user_management/magic_auth`) is implemented |
| Waitlists | `userManagement` waitlists | `/user_management/waitlists`, `/user_management/waitlist_entries` | None |
| IT contacts | `organizations` IT contacts | `/organizations/{id}/it_contacts` and invite/revoke | None |
| Entitlements (Stripe) | (claim only) | no route | None. The `entitlements` claim is never in a token, and `stripe_customer_id` is not kept |

Also outside what is covered:

- **Browser SDKs outside devMode.** `@workos-inc/authkit-react` 0.16.3 and `@workos-inc/authkit-js`
  0.20.5 are tested in devMode only, where the refresh token is kept in the browser's
  `localStorage`; devMode is their default for an app on `localhost` or `127.0.0.1` (D-136). With
  devMode off, the default for any other app, authkit-js sends the refresh without a token in the
  body and expects the server to keep the refresh token in an `HttpOnly` cookie on the API's host,
  with a `workos-has-session` cookie the app can read on a domain both share. TwerkOS sets neither
  cookie and reads no token from a cookie, so the refresh answers 400 `Missing refresh_token.` and
  the session ends at the first refresh or reload. Until this is built, set `devMode: true` in the
  provider, or sign in on the app's server. The tested SDKs are `@workos-inc/node`,
  `@workos-inc/authkit-nextjs`, the Python `workos`, the Ruby `workos`, and the two browser SDKs in
  devMode. The Go, PHP, Java, .NET and other SDKs call the same API but have not been run against
  this server.
- **MCP authorization** (AuthKit as the authorization server for MCP servers, dynamic client
  registration, the `/oauth2/*` authorization-server routes).

## 2. Missing operations inside implemented products

| Area | Not implemented | Route | Note |
|---|---|---|---|
| Sign-in | Device authorization (CLI sign-in) | `POST /user_management/authorize/device`, grant `urn:ietf:params:oauth:grant-type:device_code` | The grant is refused with 400 `invalid_request` |
| Sign-in | Email completion grant | grant `urn:workos:oauth:grant-type:email-completion` | Refused with 400 `invalid_request` |
| Sign-in | Radar challenges by SMS or email | grants `radar-sms:code`, `radar-email:code` | Refused with 400 `invalid_request` |
| Sign-in | Headless passkey registration and sign-in | (WorkOS has no public route either) | Passkeys work on the hosted page only |
| Users | `listIdentities` | `GET /user_management/users/{id}/identities` | The linked providers are in Keycloak (federated identities); they are not returned |
| Users | Import with `password_hash` | `POST`/`PUT /user_management/users` | Refused with 400 `password_hash_not_supported`. Import hashes through Keycloak |
| Users | Impersonation | dashboard feature | The `impersonator` field and `act` claim are never returned |
| MFA | Standalone factor enrolment | `POST /auth/factors/enroll` | Enrol through `POST /user_management/users/{id}/auth_factors`. Reading, deleting, challenging and verifying a factor under `/auth/*` are implemented |
| MFA | SMS factors | `type: "sms"` | TOTP only |
| SSO | SSO logout (RP-initiated logout at the identity provider) | `POST /sso/logout/authorize`, `GET /sso/logout` | Sign-out ends the local and Keycloak sessions, not the session at the customer's identity provider |
| SSO | Creating or changing a connection through the API | (WorkOS has no route; it is done in the dashboard or the Admin Portal) | Connections are made in idp-wizard (through `adminPortal.generateLink`, intent `sso`) or in Keycloak ([sso.md](sso.md)). Get, list and delete are implemented |
| Organizations | Listing all domains | `GET /organization_domains` | 501. Domains are read through the organization or by ID |
| Roles | Deleting an environment role through the API | `DELETE /authorization/roles/{slug}` | 501. WorkOS has no such route either (404). The admin UI deletes roles (D-59) |
| Admin Portal | Intents `audit_logs`, `log_streams`, `certificate_renewal` | `POST /portal/generate_link` | 501. Only `sso`, `dsync` and `domain_verification` |
| Admin Portal | `revokeLink` | `POST /portal/revoke_link` | 501 (D-44) |
| Directory Sync | Starting a Google Workspace sync | `POST /directories/{id}/sync` | 501. Only SCIM directories exist here |
| Directory Sync | Google Workspace, HRIS (BambooHR, Workday, Rippling and others) and file directories | (set up in WorkOS's dashboard) | None. A migration lists them as staying on WorkOS |
| Directory Sync | Several directories in one organization | (dashboard) | One SCIM directory per organization (Phase Two's SCIM server has one endpoint each); a second is refused with 409 |
| Directory Sync | SCIM authentication by OAuth client credentials | (dashboard) | Bearer tokens only: the directory's own (`se_…`), or, for a migrated directory, the IdP's WorkOS token checked against WorkOS ([directory-sync.md](directory-sync.md)) |

## 3. Accepted, with no effect

These do not fail, so an application will not notice them from an error.

**Parameters**

- `domain_hint`, `provider_scopes` and `provider_query_params` on `GET /user_management/authorize`
  and `GET /sso/authorize` are ignored. Scopes sent to a social provider are the ones configured on
  the Keycloak identity provider.
- `return_url` and `success_url` on `adminPortal.generateLink` are stored and not used (D-44).
- `allow_profiles_outside_organization` on an organization is always `false`.
- `oauth_tokens` (the provider's access and refresh tokens) is never part of an authentication
  response.

**Events.** These names are accepted by `events.listEvents` and by webhook endpoints, and never
fire:

- `email_verification.created`, `magic_auth.created`, `password_reset.created`,
  `password_reset.succeeded`
- `authentication.email_verification_succeeded`, `authentication.mfa_succeeded`
- `connection.activated`, `connection.deactivated`
- `organization_domain.verification_failed` (D-38)

Not produced at all: the failure events for SSO, OAuth, passkey, MFA and email verification
(`authentication.sso_failed` and the like), and every event of a product in §1 (`api_key.*`, `flag.*`, `group.*`, `vault.*`, `waitlist_user.*` and others). The events that are
produced are listed in [supported-operations.md](supported-operations.md#events-and-webhooks).

**Profile fields.** `role`, `roles`, `groups` and `custom_attributes` of a standalone SSO profile are
empty (D-45). `authentication.*` events carry no IP address or user agent for hosted sign-ins.

## 4. Dashboard and hosted features

WorkOS features that have no route in the SDK. None has a counterpart in this server; where
something comparable exists, it is in Keycloak or in the operator API, with Keycloak's behaviour,
not WorkOS's. The admin UI covers most of this section; where it behaves differently from WorkOS's
dashboard is in [admin-ui-differences.md](admin-ui-differences.md).

| WorkOS feature | Here |
|---|---|
| Dashboard (users, organizations, connections, events, logs) | None. Keycloak's admin console and Phase Two's admin portal show the same data in their own terms |
| Environment and API key management, staging and production environments | The operator API: one realm per environment (`/admin/realms/{realm}/workos`) |
| AuthKit branding, custom domains for AuthKit, the Admin Portal and email | The admin UI's branding editor over Keycloak's login and email themes ([branding.md](branding.md)); the environment's hostname |
| Authentication settings per environment (methods on or off, MFA required, password rules, sign-up on or off) | The admin UI's Authentication section ([authentication.md](authentication.md)). A user with a verified TOTP factor is always challenged (D-27) |
| Breached and weak password checks (`password_pwned`, `password_too_weak`) | The password policy of the admin UI's Methods page (a zxcvbn score and haveibeenpwned) |
| Per-email rate limits on sign-in | Keycloak brute-force protection |
| JWT templates (custom access-token claims) | The admin UI's JWT template (Authentication → Features), with a subset of WorkOS's template language |
| Actions (custom logic on sign-up and sign-in) | None |
| Log streams (events to Datadog, Splunk, S3) | None |
| Custom email providers and custom emails by event (send your own) | Keycloak's SMTP settings and the three templates of this extension |
| Session settings in the dashboard (lifetimes, inactivity) | The settings `access-token-seconds` and `session-max-seconds` |
| Configurable redirect URIs, sign-out redirects and CORS origins in the dashboard | The admin UI's application settings, and the application call of the operator API (`redirect_uris`, `logout_redirect_uris`, `cors_origins`). CORS origins apply to `POST /user_management/authenticate`, the one route a browser SDK calls with `fetch` (D-136); every other route answers without CORS headers |
| Domain policies set in the dashboard (who may join by domain, which sign-in methods a domain allows) | The admin UI's domain and organization policies ([organizations.md](organizations.md)); automatic membership is off until turned on (D-57) |
| WorkOS's hosted Admin Portal screens | Phase Two's idp-wizard and admin portal, opened by the portal link |

## 5. Behaviour that differs

Operations that are implemented but do not behave exactly as WorkOS's do (delete timing, refresh
replay window, domain uniqueness, invitation matching, webhook retry timing and others) are listed
under "Stated limits" in [supported-operations.md](supported-operations.md#stated-limits). State
that Phase Two's own interfaces do not see is under "Leaks" in the same document.
