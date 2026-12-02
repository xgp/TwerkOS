# Next scope: toward fuller WorkOS API compatibility

**Prepared 26 November 2026, after the proof of concept recorded in [progress.md](progress.md).**
Analysis only. The decisions taken on it are in [next-scope-decisions.md](next-scope-decisions.md).

> **Status, 26 November 2026: Tier 1 and Tier 2 are built.** §1 below describes the project *before*
> that work and is kept as the starting point. For the current state see
> [progress.md](progress.md#next-scope), [supported-operations.md](../docs/supported-operations.md) and
> [data-model.md](../docs/data-model.md) §6. Tier 3 (Directory Sync, Audit Logs) remains open, as §4 step 5
> says.

The goal is not all of WorkOS. It is the part that Keycloak and Phase Two's extensions
(keycloak-orgs 0.197, idp-wizard, phasetwo-admin-portal, keycloak-events, keycloak-magic-link,
keycloak-scim-server) make cheap to build.

## 1. What exists today

A Keycloak extension (`extension/`, about 3.5k lines of Java) lets an app built on WorkOS AuthKit
run against Keycloak with Phase Two extensions. The only changes to the app are configuration. The
SDKs are unchanged: `@workos-inc/authkit-nextjs` 4.6.3 and `@workos-inc/node` 12.3.0.

- **Routing.** A pre-matching filter sends WorkOS root paths to a realm resource. The realm is
  chosen by hostname, and each realm is one environment (D-03, D-04).
- **Data split.** The extension reads live from Keycloak and keycloak-orgs: users, organizations,
  domains, memberships, roles, IdPs and OTP credentials. Its own `WOS_*` tables hold only what
  Keycloak has no place for:
  - sessions bound to one organization
  - refresh rotation with a 30 s replay grace
  - hosted-bridge state and codes
  - headless pending steps
  - one-time codes, password resets, factors and challenges
  - API keys and public IDs

  [data-model.md](../docs/data-model.md) has the details.
- **Hosted sign-in.** It runs through Keycloak's own browser flow, then mints codes in WorkOS's format
  and tokens. It has an organization picker, and switching into an SSO-only organization goes
  through `authkit_redirect_url`.
- **Headless grants.** These are implemented directly against Keycloak's models, without
  Keycloak's authentication flow (D-08):
  - password, Magic Auth, email verification, TOTP and organization selection
  - the enrolment, reset and sign-up APIs
- **Read-only management.** Organizations, memberships and connections can be read but not
  written.
- **Verified.** Hosted criteria 1–9, headless H1–H11, five providers (generic SAML, generic OIDC,
  Okta, Entra, Google), environment isolation, and WorkOS's custom-UI example unchanged. These were
  checked against real WorkOS captures and against `@workos/emulate`.
- **Excluded by PD-08 to PD-15.** These answer 501:
  - writes, invitations and membership status
  - environment roles and permissions, and the Admin Portal
  - Directory Sync, Events and webhooks, Audit Logs and Widgets
  - SPA SDKs
- **Known gaps** ([data-model.md](../docs/data-model.md) §6): lists are paginated in memory, there is no
  purge job, and user deletion does not cascade to the extension's rows.

## 2. Cross-cutting decisions

| # | Decision | Why it matters | Recommendation |
|---|---|---|---|
| X1 | Which write paths are supported | If Phase Two's admin portal, idp-wizard or SCIM can write alongside the WorkOS API, state kept outside keycloak-orgs can drift from Phase Two's view | The WorkOS API is the main write path. Phase Two's UIs stay usable, and a Keycloak event listener reconciles |
| X2 | Extension tables or keycloak-orgs changes | Building here first keeps Phase Two untouched. The cost is that Phase Two's own tokens, portal and SCIM ignore the extension's state, such as `inactive` | Build here and list each leak. Move an item to keycloak-orgs only when a leak matters |
| X3 | Roles and permissions model | WorkOS has environment roles with permission slugs, several roles per member, and organization roles. Phase Two has per-org roles without permissions. The migrator puts permissions in role descriptions | Realm roles with permissions in role attributes, mirrored into each organization as Phase Two org roles. Agree it with the migrator |
| X4 | Pagination | Phase Two offers offset paging only | Real cursors (keyset) through JPQL, or opaque offset cursors that are unstable while data changes |
| X5 | Write-side behaviour and `Idempotency-Key` | Response formats for writes are not yet confirmed. The Node SDK sends `Idempotency-Key` on POSTs | Confirm the write operations' responses. Decide whether to honour the key |
| X6 | What the compatibility claim covers | Today it is "AuthKit sign-in". Other server SDKs call the same API. `authkit-js` is blocked because its cookie contract is unpublished (GAP-07) | Grow the claim to the Organizations and User Management API. Certify SDKs explicitly |

## 3. Features by how much Keycloak and Phase Two already provide

### Tier 1: thin translation

| Feature | Maps onto | Note |
|---|---|---|
| Organizations create, update and delete; `metadata`, `external_id` | keycloak-orgs model; org attributes (`workos.metadata.*`) | No `created_at` in Phase Two; store it as an attribute |
| `/organization_domains` create, get, verify, delete | keycloak-orgs domains and DNS TXT verification | Phase Two allows the same domain in several organizations; uniqueness is a decision |
| `updateUser`, `deleteUser`, email change, metadata | Keycloak user model | Deletion needs the cleanup listener |
| Memberships create, update role, delete (active only) | Phase Two members and roles | |
| `deleteConnection` | Keycloak IdP removal | |
| Hosted extras: passkeys, more social providers, email OTP, branding | Keycloak WebAuthn, brokers, keycloak-magic-link, Phase Two themes | Mostly configuration, because hosted sign-in runs Keycloak's flow |
| Standalone SSO API (`/sso/authorize`, `/sso/token`, `/sso/profile`) | Hosted bridge and brokering | Where `raw_attributes` comes from is open |

### Tier 2: a Phase Two base with different semantics

| Feature | Phase Two base | Work |
|---|---|---|
| Invitations (send, get, list, revoke, resend, accept; `invitation_token` on authorize and grants) | Invitation rows and email; no token, expiry or state; rows deleted on resolution | Own invitation table; Phase Two membership created on accept |
| Membership `inactive` and `pending`; deactivate and reactivate | Per-member attributes | Store status, enforce it in the extension's token and session paths |
| RBAC: environment roles, permissions, several roles | Per-org roles, several per member | Depends on X3 |
| Admin Portal links (`sso`, `domain_verification`) | `portal-link`, idp-wizard, admin-portal domains screen | The link signs in as a real, often synthetic, admin user and cannot be revoked. Other intents have no backing |
| Events API (`/events`, cursor) and WorkOS-signed webhooks | keycloak-events: different payload and signature, non-durable retries, coverage gaps (appendix C §A10) | Own durable event log, emitted from the extension's write paths plus a listener |

### Tier 3: possible, low leverage

- **Directory Sync.** It would be built on Phase Two's experimental SCIM, which has three problems:
  - it supports users only; Groups answer 501
  - `active:false` disables the user across the whole realm
  - the SCIM server is third-party code
- **Audit Logs.** Keycloak provides nothing comparable, so this would be a standalone store and
  export.

### Out

Widgets, Fine-Grained Authorization, Vault, Radar, feature flags, HRIS connectors, impersonation
from the dashboard, and the SPA SDK (`authkit-js`).

## 4. Suggested order

1. **Groundwork.**
   - Settle X1, X4 and X5.
   - Make pagination database-backed.
   - Add a purge job and a user-deletion listener.
2. **Tier 1 writes,** and the roles model (X3).
3. **Invitations and membership status,** then Admin Portal for the `sso` and
   `domain_verification` intents.
4. **Events and webhooks.** By then most writes go through the extension, so it can emit most
   events itself.
5. **Reassess** Directory Sync and Audit Logs.
