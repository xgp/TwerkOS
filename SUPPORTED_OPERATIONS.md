# Supported operations

The compatibility claim: **AuthKit sign-in compatible with `@workos-inc/authkit-nextjs` 4.6.3 and
`@workos-inc/node` 12.3.0, for the operations below.** It is not general WorkOS compatibility.

Any other path under a WorkOS API root (`/user_management`, `/sso`, `/organizations`,
`/organization_domains`, `/connections`, `/auth`, `/api_keys`, `/portal`, `/directories`,
`/directory_users`, `/directory_groups`, `/events`, `/webhook_endpoints`, `/audit_logs`,
`/authorization`, `/widgets`, `/vault`, `/passwordless`, `/feature-flags`, `/sdk`, `/radar`,
`/agents`, `/connect`, `/data-integrations`, `/x`, `/oauth2`, `/authkit`, `/flag_rules`,
`/flag_targets`) answers **501** `{"code":"unsupported_operation","message":"<METHOD> <path> is not supported by this server. …"}`.
501 is not in the Node SDK's retry list, so the caller sees one clear failure.

Auth column: **key** = environment API key as `Authorization: Bearer`; **public** = no key;
**key or public** = `client_id` plus PKCE without a key, or with the key as `client_secret`.

## Sign-in

| Operation (SDK method) | HTTP | Auth | Notes |
|---|---|---|---|
| `getAuthorizationUrl` / AuthKit sign-in | `GET /user_management/authorize` | public | `provider=authkit`, `provider=GoogleOAuth` (also Microsoft/GitHub/Apple if configured), `connection_id`, `organization_id`; `login_hint`, `screen_hint=sign-up`, `prompt`, `max_age`, `state`, S256 PKCE. `invitation_token` refused. Unknown client or unregistered `redirect_uri`: 400 page, no redirect. A connection or SSO-organization selector (or `prompt=login`) ends the browser's Keycloak session before the IdP sign-in (D-25) |
| `authenticateWithCode` | `POST /user_management/authenticate` `authorization_code` | key or public | PKCE-bound codes need the verifier; codes without PKCE need the key. 5-minute, single-use |
| `authenticateWithRefreshToken` (incl. `switchToOrganization`) | `… refresh_token` | key or public | Rotation, 30 s replay grace (WorkOS's is longer, D-27), `organization_id` switch; 400 `sso_required` with `authkit_redirect_url` for SSO-only organizations |
| `authenticateWithPassword` | `… password` | key | Keycloak brute-force protection applies |
| `authenticateWithMagicAuth` | `… urn:workos:oauth:grant-type:magic-auth:code` | key | |
| `authenticateWithEmailVerification` | `… urn:workos:oauth:grant-type:email-verification:code` | key | |
| `authenticateWithTotp` | `… urn:workos:oauth:grant-type:mfa-totp` | key | |
| `authenticateWithOrganizationSelection` | `… urn:workos:oauth:grant-type:organization-selection` | key | |
| JWKS (`getJwksUrl`, used by every verifier) | `GET /sso/jwks/{client_id}` | public | 404 `entity_not_found` for an unknown client |
| Discovery | `GET /user_management/{client_id}/.well-known/openid-configuration` | public | The five fields WorkOS returns |
| `getLogoutUrl` / `signOut` | `GET /user_management/sessions/logout?session_id&return_to` | public | Ends the session, its refresh tokens and the Keycloak browser session; `return_to` must be registered |
| `revokeSession` | `POST /user_management/sessions/revoke` | key | |
| `listSessions` | `GET /user_management/users/{id}/sessions` | key | Active sessions |

Grants refused with `invalid_request` ("not supported by this server"): device code, Radar SMS/email, email completion.

## Users, factors, codes

| SDK method | HTTP | Notes |
|---|---|---|
| `getUser` | `GET /user_management/users/{id}` | |
| `listUsers` | `GET /user_management/users` | `email`, `organization_id`, cursors |
| `createUser` | `POST /user_management/users` | Password checked by Keycloak's policy; 400 `password_strength_error` with `errors` (`password_too_short` with `minimum_length`, …); duplicate 400 `user_creation_error` with `errors[0].code` `email_not_available`, as captured from real WorkOS |
| `createMagicAuth`, `getMagicAuth` | `POST /user_management/magic_auth`, `GET …/{id}` | Creates an unverified user for an unknown email |
| `getEmailVerification` | `GET /user_management/email_verification/{id}` | |
| `sendVerificationEmail`, `verifyEmail` | `POST /user_management/users/{id}/email_verification/send`, `…/confirm` | |
| `createPasswordReset`, `getPasswordReset`, `resetPassword` | `POST /user_management/password_reset`, `GET …/{id}`, `POST …/confirm` | 15-minute token; reset ends every session |
| `multiFactorAuth.createUserAuthFactor`, `listUserAuthFactors` | `POST`/`GET /user_management/users/{id}/auth_factors` | TOTP only |
| `multiFactorAuth.getFactor`, `deleteFactor`, `challengeFactor`, `verifyChallenge` | `/auth/factors/{id}`, `/auth/factors/{id}/challenge`, `/auth/challenges/{id}/verify` | |

## Organizations and connections (read-only)

| SDK method | HTTP |
|---|---|
| `organizations.getOrganization`, `listOrganizations` | `GET /organizations/{id}`, `GET /organizations` |
| `getOrganizationMembership`, `listOrganizationMemberships` | `GET /user_management/organization_memberships/{id}`, `GET /user_management/organization_memberships` |
| `sso.getConnection`, `sso.listConnections` | `GET /connections/{id}`, `GET /connections` (enterprise connections only, as WorkOS; filters `organization_id`, `connection_type`, `domain`) |

Sealed sessions (`loadSealedSession`, `authenticate`, `refresh`, `getLogoutUrl`, and `session: { sealSession }` on every grant) need no extra endpoint: they combine the grants above with JWKS. They are exercised by the custom-UI example (D-28).

Organizations, memberships, roles and connections are configured in Keycloak / Phase Two by hand
(PD-08); write operations on them are not supported.

## Stated limits

- Password policy is Keycloak's (here: length 10–72, not the email or username). The error shape is WorkOS's. Real WorkOS also rejects breached passwords (`password_pwned`, with `occurrences`) and weak ones by zxcvbn (`password_too_weak`, with `warning` and `suggestions`); neither check is reproduced.
- One-time codes: latest code only, three misses lock, 10-minute lifetime (Magic Auth and email verification), single use. TOTP follows the realm OTP policy (SHA-1, 6 digits, 30 s).
- WorkOS's per-email rate limit on authenticate is not reproduced; Keycloak brute-force protection applies per user. The caller's `ip_address` is used for accounting only on API-key calls.
- Headless sign-in does not run the Keycloak authentication flow (DECISIONS.md D-08), so flow-level customisations apply to hosted sign-in only.
- Membership status is `active` or absent (no `inactive`/`pending`). Two fixed roles, `admin` and `member`; static permissions.
- Refresh replay: a rotated refresh token returns the same successor for 30 s after that successor's first use, then `invalid_grant`. Real WorkOS was observed still returning the successor 300 s later (D-27); this stack is stricter.
- MFA: a user with a verified TOTP factor is always challenged. In WorkOS that depends on the environment's MFA setting (D-27).
- Access tokens can be used until they expire (300 s by default; env-a is set to 60 s) after sign-out or revocation, as with WorkOS.
- Lists are cursor-paginated in memory: fine for hand-configured data sets, not for large directories.
- `impersonator`, `oauth_tokens`, `entitlements`, `feature_flags` are never returned.
- Several environments are told apart by hostname; TLS must end at a proxy in front of Keycloak, or each environment needs its own certificate (DECISIONS.md D-20).
