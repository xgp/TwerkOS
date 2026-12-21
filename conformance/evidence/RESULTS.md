# Acceptance results

Generated 2026-12-21T21:06:35.796Z by `conformance/report.mjs` from the JUnit output of the last run of each set.

| Run | Passed | Failed | Skipped |
|---|---|---|---|
| Regression pins: @workos-inc/node 12.3.0, authkit-nextjs 4.6.3 (`evidence/twerkos/`) | 147 | 0 | 2 |
| Latest: @workos-inc/node 12.4.0, authkit-nextjs 4.6.3 (`evidence/twerkos-latest/`) | 142 | 0 | 2 |
| Python: workos 10.9.0 (`evidence/python/`) | 9 | 0 | 0 |
| Ruby: workos 11.1.0 (`evidence/ruby/`) | 12 | 0 | 0 |
| Ruby: workos 5.26.0 (`evidence/ruby/`) | 11 | 0 | 0 |

Skipped checks are the Okta and Entra sign-ins that need the owner at the browser (`OWNER_SIGNIN=1`); their recorded runs are in `evidence/twerkos/providers/`.

## authkit-js

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| AJ1 sign-in: the hosted page, then the code exchange as a browser fetch, allowed by CORS | passed | not run |
| AJ2 getAccessToken: the application's issuer and a session; forceRefresh rotates the refresh token | passed | not run |
| AJ3 reload: the session comes back from the stored refresh token | passed | not run |
| AJ4 a dead refresh token: the 400 is readable, so the session ends once instead of retrying | passed | not run |
| AJ5 sign-out: back to the app signed out, and the hosted page asks again | passed | not run |

## custom-ui

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| CU1 email-first: an address in a connection's domain is sent to SSO, any other to credentials (listConnections domain filter) | passed | passed |
| CU2 password, one organization: dashboard, session with organization, role and permissions | passed | passed |
| CU3 several organizations: the picker lists them; choosing one signs in to it; an SSO-only one is refused | passed | passed |
| CU4 Magic Auth: code sent by email, verified in the UI, signed in | passed | passed |
| CU5 enterprise SSO (OIDC) from email-first detection: IdP sign-in, callback, member of the connection's organization | passed | passed |
| CU5 enterprise SSO (SAML) from email-first detection: IdP sign-in, callback, member of the connection's organization | passed | passed |
| CU6 Google: the example's Google route reaches accounts.google.com | passed | passed |
| CU7 organization switch (sealed-session refresh with organizationId), CSRF-protected | passed | passed |
| CU8 expired access token (60 s in env-d): the session endpoint refreshes transparently and re-seals the cookie | passed | passed |
| CU9 sign out: the logout URL (api.workos.com) ends the session and returns to the app | passed | passed |
| CU10 sign-in endpoint (/api/auth/initiate): hosted sign-in through provider=authkit, back to the app | passed | passed |
| CU11 nothing reached WorkOS: every connection of the example's server went to the local proxy, which mapped api.workos.com to this stack | passed | passed |

## directory-sync

| Check | Pins (12.3.0) | Latest (12.4.0) | WorkOS emulator 0.20.0 |
|---|---|---|---|
| DS1 a directory made in the dashboard API, provisioned through WorkOS's SCIM URL with its token: linked, its users and groups on the API | passed | passed | passed |
| DS2 directories: listDirectories (organization, search, paging), getDirectory, the wire's field order and 404 | passed | passed | FAILED: Expected values to be strictly deep-equal: + actual - expected    [     'directory_01MA3YQQK6M0TSG7AX26694CZG', -   'directory_01MA3YQQJF3XRKCHW08Y30TY04'   ] |
| DS3 directory users and groups: listDirectoryUsers/Groups and getDirectoryUser/Group with their filters, paging and 404s | passed | passed | FAILED: Not Found |
| DS4 the deprecated methods the SDK still has: listUsers, getUser (with groups), listGroups, getGroup | passed | passed | FAILED: Expected values to be strictly deep-equal: + actual - expected    [     'object', -   'id',     'directory_id',     'organization_id',     'idp_id', -   'email' |
| DS5 the IdP's changes: an update, a deactivation (hidden from the API, D-3), a member removed, a group renamed and deleted | passed | passed | skipped: the emulator has no SCIM endpoint; its directories come only from its seed file |
| DS6 dsync.* webhooks: each verified by the SDK, the ones the writes call for, data keys as in WorkOS's OpenAPI document; the same events on the Events API | passed | passed | FAILED: dsync event data against @workos/openapi-spec 0.164.0 + actual - expected  + [ +   'dsync.user.created: not in the schema groups; required but absent -', +   'd |
| DS7 deleteDirectory: dsync.deleted, the directory and its users gone from the API and from SCIM, the member kept | passed | passed | FAILED: expected 404 entity_not_found, got 404 not_found "Not Found" |

## directory-ui

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| directory sync: set up from Features, users and groups, a directory user, roles, attributes, tokens, settings, events, delete | passed | passed |
| directory sync: the environment's settings page, and dsync.* among the event types | passed | passed |
| migration directories › env-a's tracker is empty | passed | passed |
| migration directories › the tracker: IdP change, token, status, contact, message, send | passed | passed |
| migration directories › group roles inferred from the imported memberships (D-123): shown, some confirmed | passed | passed |

## enterprise-idps

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| P1 P3 (Okta) connection_id sends the browser to Okta; first sign-in creates a verified member, method SSO | skipped: needs the owner to sign in at Okta: OWNER_SIGNIN=1, or conformance/enterprise-owner-browser.mjs (recorded: providers/P1-P3-*.json) | skipped: needs the owner to sign in at Okta: OWNER_SIGNIN=1, or conformance/enterprise-owner-browser.mjs (recorded: providers/P1-P3-*.json) |
| P1 P3 (Microsoft Entra ID) connection_id sends the browser to Microsoft Entra ID; first sign-in creates a verified member, method SSO | skipped: needs the owner to sign in at Microsoft Entra ID: OWNER_SIGNIN=1, or conformance/enterprise-owner-browser.mjs (recorded: providers/P1-P3-*.json) | skipped: needs the owner to sign in at Microsoft Entra ID: OWNER_SIGNIN=1, or conformance/enterprise-owner-browser.mjs (recorded: providers/P1-P3-*.json) |

## environments

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| E1 two environments, each with its own hostname, API key, client ID, signing key and issuer | passed | passed |
| E2 the same email in both environments is two unrelated users; user and organization lists never cross | passed | passed |
| E3 an application configured for env-a rejects an access token minted by env-b | passed | passed |
| N-E API key of one environment with the client ID of the other: refused | passed | passed |
| N-E refresh token, authorization code and pending token from one environment are refused by the other | passed | passed |
| N-E one environment's client ID on the other's hostname: authorize, JWKS and discovery are not found | passed | passed |
| env-c (plain HTTP, for Okta/Entra in the owner's browser): hosted sign-in works with issuer validation on | passed | passed |
| R4 unsupported operations return a clear error through the SDK (no partial or silent behaviour) | passed | passed |

## events

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| E1 each write through the API appends one event, with the data keys of its schema in the WorkOS OpenAPI document | passed | passed |
| E2 listEvents: oldest first, the after cursor, ranges, the organization filter, the envelope | passed | passed |
| E3 changes made outside the API reach the log through the listener | passed | passed |
| E4 webhook endpoints: create (secret), list, get, update, delete; E-N3 their validation | passed | passed |
| E5 a delivery whose WorkOS-Signature the unchanged SDK accepts; E7 unsubscribed and disabled endpoints receive nothing; E-N5 tampering fails verification | passed | passed |
| E6 delivery is durable: a failing endpoint is retried with back-off, and a delivery pending at a restart is made after it; G7 the listener survives the restart | passed | passed |
| E-N1, E-N2, E-N4, E-N6 event negative cases | passed | passed |

## extras

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| X1 standalone SSO API: authorize by connection and by organization, getProfileAndToken, getProfile | passed | passed |
| X-N1..N5 SSO API negative cases | passed | passed |
| X3 hosted Magic Auth: the hosted page emails a six-digit code and signs the user in with it; authentication_method MagicAuth | passed | passed |
| X2 passkeys: a user with a registered passkey signs in on the hosted page without a password; authentication_method Passkey | passed | passed |
| X4 provider=MicrosoftOAuth, GitHubOAuth and AppleOAuth route to the provider; X-N5 a provider that is not configured comes back as an error | passed | passed |

## groundwork

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| G1 lists page through the database: 250 organizations, 120 users and memberships, each row exactly once in both orders, one bounded query per page | passed | passed |
| G2, G3 WorkOS cursor semantics; limit and order validation | passed | passed |
| G4 a row added or removed between two pages neither repeats nor hides another row | passed | passed |
| G5 the purge job removes expired and used rows past their retention, and nothing still valid | passed | passed |
| G6, G7 deleting a user in the Keycloak admin console removes the extension's rows and ends their sessions; the listener is enabled for every environment | passed | passed |
| G8 Idempotency-Key: a replay returns the first response and creates nothing; key hashed, response encrypted; G-N1..N3 | passed | passed |
| G-N4 a cursor of another environment is an empty page | passed | passed |

## headless

| Check | Pins (12.3.0) | Latest (12.4.0) | WorkOS emulator 0.20.0 |
|---|---|---|---|
| H1 password sign-in: one org, verified, no MFA; session refreshes, switches and signs out like a hosted one | passed | passed | FAILED: The expression evaluated to a falsy value:    assert.ok(Array.isArray(claims.permissions)) |
| H2 wrong password: invalid_credentials as a code and a message, no tokens | passed | passed | passed |
| H3 unverified email: email_verification_required, emailed code completes the sign-in, method Password | passed | passed | passed |
| H4 TOTP: mfa_challenge lists the factor; challenge + authenticateWithTotp completes | passed | passed | FAILED: Expected values to be strictly equal:  false !== true |
| H5 enrolment: factor listed and challenged only after its enrolment challenge is verified | passed | passed | FAILED: Expected values to be strictly equal:  false !== true |
| H6 several memberships: organization_selection_required, selection scopes the session with that role | passed | passed | passed |
| H7 Magic Auth: existing user signs in; unknown email creates an unverified user; a second code retires the first | passed | passed | passed |
| H8 password reset: new password works, old fails, every session ends, email verified | passed | passed | passed |
| H10 SSO-required organization: password sign-in returns sso_required with connection IDs, no tokens | passed | passed | not run |
| H11 pending token works only on its own grant; misuse leaves it usable | passed | passed | FAILED: Expected values to be strictly equal: + actual - expected  + 'organization_selection_required' - 'mfa_challenge' |
| N-H pending token with another client ID or another environment's API key is refused and not advanced | passed | passed | skipped: needs two environments |
| N-H one-time code reused after success: one_time_code_previously_used | passed | passed | passed |
| N-H three wrong codes then the right one: too_many_attempts until a new code; expired code: one_time_code_expired | passed | passed | passed |
| N-H TOTP with a challenge of another user: user_mismatch, no session | passed | passed | FAILED: expected the call to fail |
| N-H password, Magic Auth and TOTP grants without the API key are refused | passed | passed | FAILED: password + actual - expected  + undefined - 'invalid_client' |
| N-H repeated wrong passwords: Keycloak brute-force lock applies even to the right password | passed | passed | skipped: Keycloak behaviour |
| N-H organization-selection naming a non-member organization: organization_membership_not_found, no session | passed | passed | passed |
| N-H disabled user: no tokens and the same answer for right and wrong passwords | passed | passed | skipped: disabling a user is not in the WorkOS API |
| N-H Magic Auth code for one email used with another: refused | passed | passed | passed |
| N-H password reset token reused, or used after 15 minutes: refused | passed | passed | passed |
| N-H a member removed from the session's organization: naming it fails, otherwise the organization is dropped | passed | passed | FAILED: Expected values to be strictly equal: + actual - expected  + 'org_01MA3YQR9FA57KZ81PJQ6P6FRJ' - undefined |

## hosted

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| C1 example app source differs from upstream only in configuration (SDK pins and .env.local) | passed | passed |
| C2 C3 C4 J1: sign-in on the hosted page; cookie set; protected page shows the email; token verifies with issuer; no WorkOS host contacted | passed | passed |
| C5 two simultaneous refreshes of one refresh token both succeed with the same new refresh token | passed | passed |
| C6 replay 5 s after rotation returns the same successor; 40 s after the successor was used it is invalid_grant and the app signs the user out | passed | passed |
| C7 J3 switch: token org and role follow the target; a second browser in the other organization keeps its own after refresh | passed | passed |
| C8 after sign-out, visiting sign-in prompts for credentials again | passed | passed |
| C9 after revocation the next refresh fails terminally and the app shows the user signed out within one access-token lifetime | passed | passed |
| NC1 NC2 wrong code_verifier is invalid_grant and leaves the code unspent; a replayed code is rejected | passed | passed |
| NC3 unregistered redirect_uri is rejected before any redirect | passed | passed |
| NC4 state altered in transit: the SDK rejects the callback and no session is created | passed | passed |
| NC6 switch to an organization the user is not a member of: organization_membership_not_found; refresh token not rotated | passed | passed |
| NC7 token signed by a different key, or with a different issuer: the app treats the session as invalid | passed | passed |
| NC8 switch into an SSO-only organization from a password session: browser goes to sign in; no token for that organization first | passed | passed |
| NC9 return_to pointing at an unregistered host is rejected | passed | passed |

## invitations

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| I1 sendInvitation: fields, default expiry and role, a templated email, a Phase Two row while pending; I9 token stored hashed and encrypted | passed | passed |
| I2 get, find by token, list by organization and by email, resend | passed | passed |
| I3 revoke, I4 accept: states, the Phase Two row removed, the Phase Two membership with the invitation's roles | passed | passed |
| I5 headless: a password sign-in with the invitation token accepts it and lands in the organization; createMagicAuth with the token accepts for that email | passed | passed |
| I6 hosted: getAuthorizationUrl with invitationToken signs an existing user in as a member; the emailed link takes a new person through sign-up into the organization | passed | passed |
| I7 expiry: the state reads expired, the token is refused, the Phase Two row is removed | passed | passed |
| I8 NS-10: an invitation made in Phase Two is adopted; a mirrored one accepted through Phase Two is marked accepted, or undone if it had expired | passed | passed |
| I-N1..N9 invitation negative cases | passed | passed |
| S1–S4 deactivate and reactivate: status, sessions ended, not a member for sign-in, switch and listing; roles kept | passed | passed |
| S5 pending: an open invitation of an existing user shows as a pending membership that keeps its ID | passed | passed |
| S-N1..N4 status negative cases | passed | passed |

## management

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| W1 createOrganization: name, domains, external_id, metadata; a Phase Two organization | passed | passed |
| W2 get, get by external ID, update (name, metadata with null removal, external_id to null, domain_data replace) | passed | passed |
| W3 deleteOrganization: 202 Accepted, then gone with its memberships, invitations and sessions | passed | passed |
| W4 listOrganizations with the domains filter | passed | passed |
| W-N1..N7 organization negative cases | passed | passed |
| W5, W6 organization domains: create (pending, dns, token), get, verify without a record, delete | passed | passed |
| W7 a domain verified through its DNS TXT record becomes verified, and routing follows it | passed | passed |
| W8 NS-14: a domain another organization has verified cannot be added or verified; with the setting off, WorkOS's behaviour applies | passed | passed |
| W9 a conflict made out of band in Phase Two is logged, and domain routing picks neither organization | passed | passed |
| W-N8..N11 domain negative cases | passed | passed |
| W10, W12 updateUser: names, metadata, external_id, locale, email_verified, password; get by external ID | passed | passed |
| W11 email change: unverified unless vouched for; the new address signs in, the old one does not | passed | passed |
| W13 deleteUser: 200, then gone with memberships, sessions and every row of the extension | passed | passed |
| W-N12..N16 user negative cases | passed | passed |
| W14, W15 createOrganizationMembership: default role, given role, object fields; an existing one is returned, an inactive one reactivated | passed | passed |
| W16 updateOrganizationMembership (role, several roles) and deleteOrganizationMembership | passed | passed |
| W17 deleteConnection removes the identity provider | passed | passed |
| W-N17..N21 membership negative cases | passed | passed |

## matrix

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| K2 the suites and the apps run on the pins SDK set, unchanged | passed | not run |
| K1 the suites and the apps run on the latest SDK set, unchanged | not run | passed |

## okta-scim

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| OS1 Okta SCIM 2.0 SPEC Test: the twelve requests and assertions of Okta's file, on a generic directory | passed | passed |
| OS2 Okta SCIM 2.0 CRUD Test: assign, update, deactivate, reactivate and unassign as Okta's client sends them, read back as Okta's file reads them, on an Okta directory | passed | passed |

## portal

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| P1 generateLink({ intent: "sso" }): the link opens the idp-wizard for that organization, signed in; P3 the token is stored hashed | passed | passed |
| P2 intent domain_verification lands on the admin portal's domains screen for that organization | passed | passed |
| P4 intent dsync opens idp-wizard for that organization (its SCIM wizards; the provider list before a directory exists) | passed | passed |
| P-N1..N5 portal negative cases | passed | passed |

## providers

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| P1 connection_id sends the browser to that IdP; organization_id of an organization with a connection sends it to its IdP | passed | passed |
| P2 provider=GoogleOAuth sends the browser to Google; the hosted page offers Google | passed | passed |
| P3 (OIDC) first enterprise sign-in creates a verified user and a membership; session scoped to the organization, method SSO | passed | passed |
| P3 (SAML) first enterprise sign-in creates a verified user and a membership; session scoped to the organization, method SSO | passed | passed |
| P4 an email in the verified domain of an SSO-required organization is routed to its IdP from the hosted page | passed | passed |
| P5 listConnections shows each enterprise connection with its organization, type and state; Google is not listed | passed | passed |
| P7 just-in-time provisioning off (admin UI): a new SSO user of the verified domain is refused with organization_membership_required; on again, provisioned | passed | passed |
| N-P enterprise sign-in with an email outside the organization's verified domains is not joined to it | passed | passed |
| N-P enterprise sign-in matching an existing account whose email is unverified does not link without verification | passed | passed |
| N-P connection_id from another environment is refused before any redirect | passed | passed |
| N-P tampered OIDC state or SAML response: sign-in fails at Keycloak and no code is issued | passed | passed |
| P6 a second sign-in through a connection, as a different user, in a browser that is still signed in replaces the first (found with Okta after Entra) | passed | passed |

## roles

| Check | Pins (12.3.0) | Latest (12.4.0) |
|---|---|---|
| R1 an environment role is a marked Keycloak realm role, mirrored into every organization, old and new, made here or in Phase Two | passed | passed |
| R2 environment roles: list, get, update, set and add permissions; permission slugs are role attributes | passed | passed |
| R3 permissions: create, list, get, update, delete (taken off every role) | passed | passed |
| R4 organization roles: create, list (environment roles first), get, update, permissions, delete; legacy route | passed | passed |
| R5, R6 a membership with several roles: role, roles and the union of permissions in the token; changes show on refresh | passed | passed |
| R7 the default role goes to memberships created without one, and can be changed per environment | passed | passed |
| R-N1..N6, N8, N9 role and permission negative cases | passed | passed |
| R-N7 with several roles disabled for the environment, role_slugs is refused as WorkOS refuses it | passed | passed |

## python (workos 10.9.0)

| Check | Result |
|---|---|
| test_python_sdk | passed |
| test_python_sdk | passed |
| test_python_sdk | passed |
| test_python_sdk | passed |
| test_python_sdk | passed |
| test_python_sdk | passed |
| test_python_sdk | passed |
| test_python_sdk | passed |
| test_python_sdk | passed |

## ruby (workos 11.1.0)

| Check | Result |
|---|---|
| spec.latest.directory_sync_spec | passed |
| spec.latest.directory_sync_spec | passed |
| spec.latest.directory_sync_spec | passed |
| spec.latest.k3_spec | passed |
| spec.latest.k3_spec | passed |
| spec.latest.k3_spec | passed |
| spec.latest.k3_spec | passed |
| spec.latest.k3_spec | passed |
| spec.latest.k3_spec | passed |
| spec.latest.sso_spec | passed |
| spec.latest.sso_spec | passed |
| spec.latest.sso_spec | passed |

## ruby (workos 5.26.0)

| Check | Result |
|---|---|
| spec.v5.k3_spec | passed |
| spec.v5.k3_spec | passed |
| spec.v5.k3_spec | passed |
| spec.v5.k3_spec | passed |
| spec.v5.k3_spec | passed |
| spec.v5.k3_spec | passed |
| spec.v5.k3_spec | passed |
| spec.v5.keygen_sso_spec | passed |
| spec.v5.keygen_sso_spec | passed |
| spec.v5.keygen_sso_spec | passed |
| spec.v5.keygen_sso_spec | passed |
