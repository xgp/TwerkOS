# Acceptance results

Generated 2026-11-16T21:42:59.015Z by `conformance/report.mjs` from the JUnit output of the last run.

This stack: 67 passed, 0 failed, 2 skipped.

## custom-ui

| Check | This stack | WorkOS emulator 0.20.0 |
|---|---|---|
| CU1 email-first: an address in a connection's domain is sent to SSO, any other to credentials (listConnections domain filter) | passed | not run |
| CU2 password, one organization: dashboard, session with organization, role and permissions | passed | not run |
| CU3 several organizations: the picker lists them; choosing one signs in to it; an SSO-only one is refused | passed | not run |
| CU4 Magic Auth: code sent by email, verified in the UI, signed in | passed | not run |
| CU5 enterprise SSO (OIDC) from email-first detection: IdP sign-in, callback, member of the connection's organization | passed | not run |
| CU5 enterprise SSO (SAML) from email-first detection: IdP sign-in, callback, member of the connection's organization | passed | not run |
| CU6 Google: the example's Google route reaches accounts.google.com | passed | not run |
| CU7 organization switch (sealed-session refresh with organizationId), CSRF-protected | passed | not run |
| CU8 expired access token (60 s in env-d): the session endpoint refreshes transparently and re-seals the cookie | passed | not run |
| CU9 sign out: the logout URL (api.workos.com) ends the session and returns to the app | passed | not run |
| CU10 sign-in endpoint (/api/auth/initiate): hosted sign-in through provider=authkit, back to the app | passed | not run |
| CU11 nothing reached WorkOS: every connection of the example's server went to the local proxy, which mapped api.workos.com to this stack | passed | not run |

## enterprise-idps

| Check | This stack | WorkOS emulator 0.20.0 |
|---|---|---|
| P1 P3 (Okta) connection_id sends the browser to Okta; first sign-in creates a verified member, method SSO | skipped: needs the owner to sign in at Okta: OWNER_SIGNIN=1, or conformance/enterprise-owner-browser.mjs (recorded: providers/P1-P3-*.json) | not run |
| P1 P3 (Microsoft Entra ID) connection_id sends the browser to Microsoft Entra ID; first sign-in creates a verified member, method SSO | skipped: needs the owner to sign in at Microsoft Entra ID: OWNER_SIGNIN=1, or conformance/enterprise-owner-browser.mjs (recorded: providers/P1-P3-*.json) | not run |

## environments

| Check | This stack | WorkOS emulator 0.20.0 |
|---|---|---|
| E1 two environments, each with its own hostname, API key, client ID, signing key and issuer | passed | not run |
| E2 the same email in both environments is two unrelated users; user and organization lists never cross | passed | not run |
| E3 an application configured for env-a rejects an access token minted by env-b | passed | not run |
| N-E API key of one environment with the client ID of the other: refused | passed | not run |
| N-E refresh token, authorization code and pending token from one environment are refused by the other | passed | not run |
| N-E one environment's client ID on the other's hostname: authorize, JWKS and discovery are not found | passed | not run |
| env-c (plain HTTP, for Okta/Entra in the owner's browser): hosted sign-in works with issuer validation on | passed | not run |
| R4 unsupported operations return a clear error through the SDK (no partial or silent behaviour) | passed | not run |

## headless

| Check | This stack | WorkOS emulator 0.20.0 |
|---|---|---|
| H1 password sign-in: one org, verified, no MFA; session refreshes, switches and signs out like a hosted one | passed | FAILED: The expression evaluated to a falsy value:&#10;&#10;  assert.ok(Array.isArray(claims.permissions)) |
| H2 wrong password: invalid_credentials in the code/message shape, no tokens | passed | passed |
| H3 unverified email: email_verification_required, emailed code completes the sign-in, method Password | passed | passed |
| H4 TOTP: mfa_challenge lists the factor; challenge + authenticateWithTotp completes | passed | FAILED: Expected values to be strictly equal:&#10;&#10;false !== true |
| H5 enrolment: factor listed and challenged only after its enrolment challenge is verified | passed | FAILED: Expected values to be strictly equal:&#10;&#10;false !== true |
| H6 several memberships: organization_selection_required, selection scopes the session with that role | passed | passed |
| H7 Magic Auth: existing user signs in; unknown email creates an unverified user; a second code retires the first | passed | passed |
| H8 password reset: new password works, old fails, every session ends, email verified | passed | passed |
| H9 createUser: can sign in; weak password -> password_strength_error with errors; duplicate refused | passed | passed |
| H10 SSO-required organization: password sign-in returns sso_required with connection IDs, no tokens | passed | skipped: needs an SSO-required organization with a connection, which the emulator only takes from a seed file |
| H11 pending token works only on its own grant; misuse leaves it usable | passed | FAILED: Expected values to be strictly equal:&#10;+ actual - expected&#10;&#10;+ 'organization_selection_required'&#10;- 'mfa_challenge' |
| N-H pending token with another client ID or another environment's API key is refused and not advanced | passed | skipped: needs two environments |
| N-H one-time code reused after success: one_time_code_previously_used | passed | passed |
| N-H three wrong codes then the right one: too_many_attempts until a new code; expired code: one_time_code_expired | passed | passed |
| N-H TOTP with a challenge of another user: user_mismatch, no session | passed | FAILED: expected the call to fail |
| N-H password, Magic Auth and TOTP grants without the API key are refused | passed | FAILED: password&#10;+ actual - expected&#10;&#10;+ undefined&#10;- 'invalid_client' |
| N-H repeated wrong passwords: Keycloak brute-force lock applies even to the right password | passed | skipped: Keycloak behaviour |
| N-H organization-selection naming a non-member organization: organization_membership_not_found, no session | passed | passed |
| N-H disabled user: no tokens and the same answer for right and wrong passwords | passed | skipped: disabling a user is not in the WorkOS API |
| N-H Magic Auth code for one email used with another: refused | passed | passed |
| N-H password reset token reused, or used after 15 minutes: refused | passed | passed |
| N-H a member removed from the session's organization: naming it fails, otherwise the organization is dropped | passed | FAILED: Expected values to be strictly equal:&#10;+ actual - expected&#10;&#10;+ 'org_01M7GK7JVWKW9VDDRBD1D1KQV9'&#10;- undefined |

## hosted

| Check | This stack | WorkOS emulator 0.20.0 |
|---|---|---|
| C1 example app source differs from upstream only in configuration (SDK pins and .env.local) | passed | not run |
| C2 C3 C4 J1: sign-in on the hosted page; cookie set; protected page shows the email; token verifies with issuer; no WorkOS host contacted | passed | not run |
| C5 two simultaneous refreshes of one refresh token both succeed with the same new refresh token | passed | not run |
| C6 replay 5 s after rotation returns the same successor; 40 s after the successor was used it is invalid_grant and the app signs the user out | passed | not run |
| C7 J3 switch: token org and role follow the target; a second browser in the other organization keeps its own after refresh | passed | not run |
| C8 after sign-out, visiting sign-in prompts for credentials again | passed | not run |
| C9 after revocation the next refresh fails terminally and the app shows the user signed out within one access-token lifetime | passed | not run |
| NC1 NC2 wrong code_verifier is invalid_grant and leaves the code unspent; a replayed code is rejected | passed | not run |
| NC3 unregistered redirect_uri is rejected before any redirect | passed | not run |
| NC4 state altered in transit: the SDK rejects the callback and no session is created | passed | not run |
| NC6 switch to an organization the user is not a member of: organization_membership_not_found; refresh token not rotated | passed | not run |
| NC7 token signed by a different key, or with a different issuer: the app treats the session as invalid | passed | not run |
| NC8 switch into an SSO-only organization from a password session: browser goes to sign in; no token for that organization first | passed | not run |
| NC9 return_to pointing at an unregistered host is rejected | passed | not run |

## providers

| Check | This stack | WorkOS emulator 0.20.0 |
|---|---|---|
| P1 connection_id sends the browser to that IdP; organization_id of an organization with a connection sends it to its IdP | passed | not run |
| P2 provider=GoogleOAuth sends the browser to Google; the hosted page offers Google | passed | not run |
| P3 (OIDC) first enterprise sign-in creates a verified user and a membership; session scoped to the organization, method SSO | passed | not run |
| P3 (SAML) first enterprise sign-in creates a verified user and a membership; session scoped to the organization, method SSO | passed | not run |
| P4 an email in the verified domain of an SSO-required organization is routed to its IdP from the hosted page | passed | not run |
| P5 listConnections shows each enterprise connection with its organization, type and state; Google is not listed | passed | not run |
| N-P enterprise sign-in with an email outside the organization's verified domains is not joined to it | passed | not run |
| N-P enterprise sign-in matching an existing account whose email is unverified does not link without verification | passed | not run |
| N-P connection_id from another environment is refused before any redirect | passed | not run |
| N-P tampered OIDC state or SAML response: sign-in fails at Keycloak and no code is issued | passed | not run |
| P6 a second sign-in through a connection, as a different user, in a browser that is still signed in replaces the first (found with Okta after Entra) | passed | not run |
