# Progress

**Milestone: checkpoints 1–4 attempted and recorded.** Open items are only those in
`NEEDS_OWNER.md`: nothing open. Okta, Entra, Google and real WorkOS captures were completed with the
owner on 2026-11-15, and the owner kept the 30 s refresh replay window (D-27).

"Met" means a recorded run against the unchanged SDK packages (`@workos-inc/authkit-nextjs`
4.6.3, `@workos-inc/node` 12.3.0) with issuer validation on. Evidence paths are under
`conformance/evidence/twerkos/`; the last run's table is `conformance/evidence/RESULTS.md`.

| Checkpoint | State |
|---|---|
| Step 0 ground truth | Done with the owner's test key. Authenticated captures cover sign-in, step-ups, refresh and the replay window, Magic Auth, TOTP and `sso_required` (`captures/workos-real/authenticated/`). Six differences were fixed (D-26, D-27). Four are kept as stated limits, among them the shorter refresh replay window, which the owner kept |
| 1 Routing | Done. Pre-matching filter works once it stops touching the database (D-04); reverse-proxy fallback not needed |
| 2 Hosted spine | Done |
| 3 Headless core | Done |
| 4 Providers and remaining headless | Done for generic SAML, generic OIDC, Okta, Entra and Google |

## Criteria

### Option 1 (hosted) — `hosted/`

| # | Criterion | Status | Evidence |
|---|---|---|---|
| 1 | Example app differs from upstream only in environment values | **Met, with one caveat**: upstream pins authkit-nextjs 2.12.0, so the SDK pins were also changed (D-10). No source changes | `hosted/C1.json` |
| 2 | No request to a WorkOS host during J1–J5 | Met (browser requests and every TCP connection of the app server) | `hosted/C2-C3-C4-J1.json` |
| 3 | Cookie set, protected page shows email | Met | same |
| 4 | Token verifies; `iss` = `WORKOS_ISSUER`; `sid`, `auth_time`, `org_id`, `role`, `permissions` | Met | same |
| 5 | Two simultaneous refreshes return the same new token | Met | `hosted/C5.json` |
| 6 | Replay at 5 s → same successor; at 40 s after successor use → 400 `invalid_grant`; app signs out | Met as written. Real WorkOS was observed to be more lenient: same successor still at 300 s. The owner kept 30 s (D-27) | `hosted/C6.json` |
| 7 | Switch: `org_id`/`role` follow target; other browser keeps its own after refresh | Met (switch harness, D-10) | `hosted/C7-J3.json` |
| 8 | After sign-out, sign-in prompts for credentials | Met | `hosted/C8.json` |
| 9 | After revocation, signed out within one access-token lifetime | Met (60 s token in env-a) | `hosted/C9.json` |

| Negative case | Status | Evidence |
|---|---|---|
| Wrong `code_verifier` | Met: `invalid_grant`; contract: the code stays unspent | `hosted/NC1-NC2.json` |
| Code replayed | Met | same |
| Unregistered `redirect_uri` | Met: 400, no redirect | `hosted/NC3.json` |
| `state` altered | Met: SDK rejects, no session | `hosted/NC4.json` |
| Key of one environment with client of another | Met | `environments/N-E-cross-key.json` |
| Switch to non-member org | Met: `organization_membership_not_found`, not rotated | `hosted/NC6.json` |
| Token with another key or issuer | Met: app discards the session | `hosted/NC7.json` |
| Switch into SSO-only org from password session | Met: browser sent to the IdP, no token for that org first (D-12) | `hosted/NC8.json` |
| `return_to` unregistered | Met: 400, no redirect | `hosted/NC9.json` |

### Headless (H) — `headless/`

| # | Status | Notes |
|---|---|---|
| H1 password, one org; refresh, switch, sign-out | Met | |
| H2 wrong password | Met | |
| H3 email verification | Met (code also read from Mailpit) | |
| H4 TOTP sign-in | Met | |
| H5 enrolment (`multiFactorAuth.createUserAuthFactor` in node 12.3.0; `enrollAuthFactor` does not exist there) | Met | criterion wording corrected |
| H6 organization selection | Met | |
| H7 Magic Auth, sign-up, latest code only | Met | |
| H8 password reset ends sessions, verifies email | Met | |
| H9 createUser, strength error shape, duplicate | Met, against the real WorkOS shapes (D-26) | strength rules are Keycloak's |
| H10 `sso_required` | Met: 400 and body as captured from real WorkOS (D-27) | |
| H11 pending token per step | Met | |

All 11 headless negative cases: met (`headless/N-H-*.json`), plus one added case found in review:
a member removed from the session's organization loses it (D-24).

### Providers (P) — `providers/`

| # | Status | Notes |
|---|---|---|
| P1 `connection_id` / `organization_id` routing | Met for generic OIDC, generic SAML, Okta and Entra. The Okta and Entra runs were signed in by the owner in their own Chrome (`enterprise-owner-browser.mjs`) | `providers/P1.json`, `providers/P1-P3-Okta.json`, `providers/P1-P3-Entra.json` |
| P2 Google | Met. Routing (env-a placeholder), plus a real Google sign-in by the owner on env-c: method `GoogleOAuth`, verified email, valid token | `providers/P2.json`, `providers/P2-Google-signin.json` |
| P3 first enterprise sign-in → verified member, method SSO | Met for OIDC, SAML, Okta and Entra | `providers/P3-*.json`, `providers/P1-P3-*.json` |
| P6 (added) a second user signing in through a connection in a still-signed-in browser replaces the first | Met. Found during the Okta run; fixed (D-25) | `providers/P6-second-user-same-browser.json` |
| P4 domain routing from the hosted page | Met | `providers/P4.json` |
| P5 `listConnections` | Met | `providers/P5.json` |
| Negatives: outside domain, existing unverified account, cross-env connection, tampered SAML/OIDC | Met | `providers/N-P-*.json` |

### Environments (E) — `environments/`

| # | Status |
|---|---|
| E1 own host, key, client, signing key, issuer | Met |
| E2 same email = two users; lists never cross | Met |
| E3 app rejects the other environment's token | Met |
| Negatives: cross key/client, cross tokens/codes/pending, cross-host client → not found | Met |
| TLS at Keycloak with per-environment hosts | **Stated requirement**: 421 on cross-host connection reuse; TLS must end at a proxy or use one certificate per host (D-20, `captures/xp04-tls-direct.txt`) |

### Custom UI (CU): `custom-ui/`

The WorkOS custom-UI example (`workos/workos-custom-ui-authkit-example`), with source unchanged and
only its SDK pin moved to 12.3.0, against env-d (D-28).

| # | Status |
|---|---|
| CU1 email-first SSO detection (`listConnections({ domain })`) | Met, after a fix: the `domain` filter was missing |
| CU2 password, one organization; session role and permissions | Met |
| CU3 organization picker; SSO-only organization refused | Met |
| CU4 Magic Auth | Met |
| CU5 enterprise SSO from email detection, OIDC and SAML | Met |
| CU6 Google route | Met (reaches accounts.google.com) |
| CU7 organization switch through the sealed session | Met |
| CU8 transparent refresh of an expired token | Met |
| CU9 sign-out through the logout URL | Met |
| CU10 sign-in endpoint (`provider=authkit`) | Met |
| CU11 no request to WorkOS | Met |

Not covered: dashboard-initiated impersonation (needs the WorkOS dashboard).

### Rule 4 (unsupported operations)

Met: unsupported operations answer 501 `unsupported_operation` through the SDK (`environments/R4-unsupported.json`).

## Emulator comparison

The target-agnostic headless suite also runs against `@workos/emulate` 0.20.0 (`bin/poc emulator`).
Differences, all on the emulator's side by its own documentation or by the real captures:
- it does not verify TOTP codes against the secret (enrolment and TOTP checks fail there);
- it accepts the password grant without a client secret, where real WorkOS answers 400 `invalid_client` (captured);
- it omits `permissions` when a role has none;
- after a user leaves the session's organization, a refresh naming no organization still returns the old `org_id` there; this stack drops it (D-24).

## Other checks

- Unit tests for the pure helpers (`mvn test` in `extension/`): 6 passed.
- XP-04 routing experiment: `stack/scripts/xp04-routing.sh`; TLS-at-Keycloak experiment: `stack/scripts/xp04-tls-direct.sh` → `captures/xp04-tls-direct.txt`.
