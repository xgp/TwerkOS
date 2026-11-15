# WorkOS compatibility on Keycloak and Phase Two
## Gap analysis and research guide

**Research date: 15 November 2026. Status: feasibility research, not an implementation specification.**

### Overall assessment

**A useful AuthKit-compatible authentication and B2B identity service looks technically plausible on Keycloak plus Phase Two. A complete WorkOS clone is a substantially larger undertaking.** The promising target is an explicitly versioned subset of WorkOS contracts, usable through unmodified upstream SDKs after endpoint and credential configuration changes.

The evidence supports proceeding to focused research, not claiming drop-in compatibility. No compatibility server was built, no SDK was executed against a replacement, and no authenticated WorkOS tenant experiments were performed. The assessment distinguishes documented features, source observations, engineering inferences, and unresolved questions.

Five conclusions guide the next phase:

1. **Endpoint redirection is viable for important clients.** Node and browser JavaScript expose host configuration; Next.js exposes environment settings. This removes an obvious obstacle but does not establish behavioral compatibility. [S03][S04][S05][S06]
2. **Authentication requires a stateful compatibility implementation.** AuthKit has its own JSON authentication responses, pending-authentication errors, JWT claims, session handling, and organization selection. Renaming Keycloak endpoints is insufficient. [S07][S08][S09]
3. **Phase Two offers strong reusable B2B capabilities.** Organizations, organization roles, invitations, domain discovery, IdP configuration, and portal experiences provide useful foundations. Their resource models and authorization rules still need translation. [S20][S22][S23][S24]
4. **SCIM is present, but Directory Sync remains a significant gap.** Keycloak 26.8 promotes realm SCIM to supported; Phase Two documents experimental organization-scoped SCIM. WorkOS additionally exposes normalized directory objects and events, with a distinct optional bridge into AuthKit users. [S25][S26][S27][S28]
5. **“All WorkOS libraries” extends beyond REST.** WorkOS Widgets use GraphQL. FGA, Radar, Pipes, Vault, feature flags, and platform provisioning are separate product domains that need explicit inclusion decisions. [S30][S31][S32][S33][S34][S35][S36]

### 1. Define the compatibility promise first

Use these levels independently; avoid a single unsupported “WorkOS-compatible” label.

| Level | Proposed meaning | What it does not establish |
|---|---|---|
| Functional equivalence | Applications can obtain comparable identity capabilities through a different integration | WorkOS SDK compatibility |
| SDK compatibility | Named upstream packages and versions work after supported configuration changes | Every endpoint or older SDK version |
| Wire compatibility | Selected requests, responses, errors, redirects, cookies, JWTs, and events match an explicit contract | Migration of existing credentials and sessions |
| Behavioral compatibility | Lifecycle transitions, policy enforcement, retries, concurrency, and side effects match | Entire WorkOS commercial service |
| Migration compatibility | Existing application data references and supported credentials can be moved | Exportability of all WorkOS-held secrets or uninterrupted sessions |
| Full product parity | All selected WorkOS products and operating workflows have replacements | A realistic initial project boundary |

**Recommended initial research target:** Node SDK + AuthKit JavaScript/React + AuthKit Next.js; hosted sign-in replacement; user/organization/membership/invitation management; enterprise SSO; portal links; core RBAC; lifecycle events. Evaluate headless authentication and Directory Sync as distinct expansions.

“Compatible with AuthKit” should mean the application-facing SDK contract remains usable with a replacement hosted authentication experience. It should not imply that WorkOS’s hosted AuthKit service itself can be downloaded or pointed at Keycloak. The hosted UI is an external step in the documented redirect/code-exchange flow. [S10]

The proposed change envelope should allow a new API hostname, credentials, client ID, issuer configuration, callback registration, and new IdP metadata where necessary. Requiring application code changes, package forks, or rewritten business logic must be reported separately.

### 2. Evidence and version baseline

The Keycloak administration guide retrieved during this survey identifies **26.8.2**. Its 26.8 release notes explicitly promote SCIM to supported. Do not base this project on older claims that Keycloak has no native SCIM. [S18][S25]

Repository snapshots below were resolved from their default branches. Manifest versions describe the inspected source tree, **not verified npm/Maven release availability**. Main-branch features must not be silently attributed to an older deployed Phase Two image.

| Repository | Snapshot commit | Source manifest / observation |
|---|---|---|
| workos/workos-node | `afe688dbfbab36c477ba928bc97db6ea188644f1` | `@workos-inc/node` 12.3.0 |
| workos/authkit-js | `182c9a65897800b9e257b01b7034130d2ce91f31` | `@workos-inc/authkit-js` 0.20.5 |
| workos/authkit-nextjs | `6dd859eb4aa53a7bb10d8bd14e0c21980dce2267` | `@workos-inc/authkit-nextjs` 4.6.3 |
| p2-inc/keycloak-orgs | `1fbe5cb987ff5d2bb602ffd355c9d53886833dcc` | 0.198-SNAPSHOT; Keycloak dependency 26.8.0 |
| p2-inc/idp-wizard | `24714892d33b469e7337f5aa01656b56c705e65d` | Public repository and license inspected |
| p2-inc/phasetwo-admin-portal | `e055ea897464c02cc6612c79f84ddd95115ea4c0` | Public repository and license inspected |

Source files and manifests are linked in [S03]–[S06], [S20]–[S24], and [S56]. The critical JavaScript HTTP client and Node user-management source were rechecked at the recorded commits.

**Evidence labels used below:**

- **D:** documented in official vendor documentation.
- **S:** observed in public repository source or repository documentation.
- **I:** engineering inference from those sources.
- **U:** unresolved; requires deeper source work or runtime evidence.

This is a broad survey with targeted source inspection of the principal JavaScript path. Other language SDKs are inventoried, not certified. No percentage-of-parity estimate is justified yet.

### 3. Keep three tenant models separate

WorkOS environments, Keycloak realms, and customer organizations are different boundaries. A useful candidate mapping is **one Keycloak realm per application environment, with many customer organizations inside it**. This is a hypothesis to evaluate, not an imposed architecture.

| WorkOS concept | Candidate representation | Research issue |
|---|---|---|
| Team / project | Separate control-plane records | Ownership, administrators, project-wide settings, environment creation |
| Environment | Keycloak realm plus compatibility configuration | Issuer and API-key isolation; shared settings across environments |
| Application / client ID | Compatibility client registry mapped to Keycloak clients | Do not collapse AuthKit applications and Connect applications without checking semantics |
| AuthKit user | Realm user plus external-ID mapping | Unique email, identity linking, timestamp and metadata semantics |
| Organization | Phase Two organization **or** native Keycloak organization | Choose one authoritative model; do not maintain two independently writable graphs |
| Organization membership | Membership plus compatibility lifecycle record where needed | Stable `om_...` ID, status, roles, provenance, custom attributes |
| SSO connection | Broker IdP plus organization association and connection record | Connection status, provider identity, raw attributes, validation, multiple associations |
| Directory / directory user | Separate directory identity records linked when appropriate | A directory identity is not automatically a login identity |
| Session | Keycloak session plus compatibility state if required | Active organization, refresh family, public session ID, revocation |
| API key | Dedicated scoped credential record | Environment management keys differ from customer application API keys |

The environment/control-plane distinction is documented in AuthKit for Platforms. WorkOS memberships are first-class resources with their own IDs and active/inactive/pending states. [S37][S12]

**Important mismatch:** Phase Two’s active-organization documentation stores selection in `org.ro.active`, a user attribute, and says switching creates a new session. AuthKit JavaScript passes `organization_id` during refresh and can fall back to sign-in. Treat reuse as conditional: investigate separate devices, browser tabs, concurrent applications, reauthentication, and whether changing one context affects another. [S21][S04]

### 4. Feature gap matrix

“Foundation” means reusable machinery exists; it does not mean WorkOS compatibility exists. Effort is qualitative: **M** = bounded mapping plus behavior work; **H** = substantial state/policy design; **XL** = separate subsystem or broad provider program. These are research priorities, not delivery estimates.

| Feature / contract | Existing foundation | Remaining gap and provisional assessment | Evidence |
|---|---|---|---|
| Hosted sign-in/sign-up | Keycloak browser flows and themes | Replacement UI must preserve authorize parameters, redirects, cancellation, errors, invitations, and selection. **H** | D/I: S10, S18 |
| Password login, reset, email verification | Native credentials and required actions | WorkOS headless objects and continuation tokens need explicit state handling. A direct password grant is not a general browser-flow bridge. **H** | D/I: S08, S39 |
| Magic Auth | Phase Two email OTP / magic-link extension | WorkOS Magic Auth is a six-digit emailed code with documented expiry; magic-link functionality alone is not parity. Map issuance, consumption, resend, and account creation. **M–H** | D: S11, S40 |
| Passkeys / MFA | Keycloak passkeys, OTP, recovery features | Enrollment and factor APIs, user verification policy, challenge lifecycle, RP domain, recovery, and headless management. **H** | D/I: S41, S42, S43 |
| Social login / identity linking | Keycloak brokers and first-login flows | Match provider catalog and verified-email linking; avoid assuming matching email is sufficient proof. **H** | D/I: S13, S18 |
| Enterprise SSO | Keycloak SAML/OIDC brokering | WorkOS connection/profile model; IdP-initiated flow, relay state, certificate lifecycle, raw attributes and provider-specific quirks. **M–H** | D/I: S14, S22 |
| Standalone SSO API | Same broker engine | Separate profile/code-exchange contract from AuthKit; preserve applications that own their user database. **H** | D: S14 |
| User CRUD / search | Keycloak Admin API | Stable public IDs, filters, pagination, metadata merge/deletion, external-ID uniqueness, timestamps and response omission rules. **M** | D/I: S15, S19 |
| Organizations / memberships | Phase Two first-class entities; native alternative | Preserve membership identity and activation lifecycle; deactivation must not become deletion or global user disablement by accident. **H** | D/S/I: S12, S20 |
| Invitations / onboarding | Phase Two invitations | Compare accept/resend/revoke, existing users, invited roles, token lookup, expiry, pending memberships and duplicate operations. **M–H** | S/I: S20, S44 |
| Domain verification / discovery | Phase Two verified domains and IdP discovery | Verification is distinct from policy ownership. WorkOS allows shared verified domains with constrained domain-policy ownership. **H** | D: S16, S22 |
| Organization authentication policies | Configurable flows; organization associations | Enforce SSO/MFA requirements on login, refresh and switching, including guests and cross-organization cases. **H** | D/I: S16, S08 |
| Organization switching | Phase Two active-org feature | Reconcile user-level attribute with per-authentication context and refresh semantics. **H; early gate** | S/I: S21, S04 |
| RBAC | Organization roles; realm/client roles | Environment roles, custom roles, immutable slugs, permissions, defaults, multiple roles and group assignments need a mapping model. **H** | D/I: S17, S20 |
| Tokens / JWKS | Keycloak token machinery and keys | WorkOS claim shape, public IDs, issuer, JWKS route, signing rotation, template constraints, omitted claims. **H** | D/S/I: S09, S44 |
| Sessions / refresh / logout | Native session lifecycle | Cookie mode, sealed SDK sessions, refresh replay grace, transient failure classification, revocation scope. **H; early gate** | D/S/I: S04, S45 |
| Admin Portal links | Phase Two portal and wizard action-token links | WorkOS intent, external-user revocation, expiry, return/success URL and session scope differ. **M–H** | D: S23, S24 |
| WorkOS Widgets | Phase Two provides comparable user/admin screens | Unchanged widgets need GraphQL and token contracts, not merely the same visual features. Endpoint configurability remains unverified. **H–XL** | D/U: S30, S31 |
| Inbound SCIM | Supported native realm SCIM; experimental Phase Two org SCIM | Provider conformance, auth, organization isolation, PATCH/filter behavior, deprovisioning and group constraints. **H** | D/S: S25, S26, S18 |
| Directory Sync | SCIM and LDAP foundations | Separate directory graph, normalized REST objects, events, provider/HRIS adapters, reconciliation and status monitoring. **XL** | D/I: S27 |
| Directory Provisioning | Org SCIM creates members; other primitives | WorkOS links directory identities into users/memberships with provenance and separate deprovisioning behavior. **H** | D/S/I: S26, S28 |
| Events / webhooks | Keycloak listeners; Phase Two event/webhook APIs | WorkOS schemas, signatures, delivery guarantees, cursor replay, retention, retries and transaction completeness. **H** | D: S29, S46, S47, S48 |
| Application Audit Logs | Phase Two accepts application events | Schema validation/versioning, organization isolation, search/export/retention and streams remain unproven. **H–XL** | D/I: S49, S50 |
| Actions / synchronous hooks | Keycloak authenticators and SPIs | Signed callback contract, decision timing, timeout/failure policy and response validation. Events alone cannot substitute for a pre-login decision. **H** | D/I: S38, S51 |
| Customer API keys | Service-account/token primitives | User/org key issuance, validation, permissions, lifecycle and widget management are a separate credential model. **H** | D/I: S52 |
| Connect / OAuth / M2M / CLI | Keycloak protocol server and client management | Translate application/credential ownership, claims, consent, discovery and CLI flows; survey MCP-specific contracts. **M–H** | D/I: S36, S53 |
| Fine-grained authorization | Keycloak Authorization Services | WorkOS hierarchical resources, assignment and discovery semantics are not proven equivalent to Keycloak policies/UMA. **XL** | D/I: S32, S54 |
| Radar | Brute-force controls; Phase Two CAPTCHA integration | Device/behavior risk evaluation, attempts/lists and challenge behavior require a distinct risk service or declared exclusion. **XL** | D/I: S33, S55 |
| Pipes | Broker token storage/retrieval is adjacent | Connected account ownership, shared connections, provider credentials and token maintenance are broader than login brokering. **XL** | D/I: S34, S51 |
| Vault | Secret integration is adjacent | Application encryption/storage, key context, versions and BYOK are a separate service. **XL** | D/I: S35 |
| Feature flags | Attributes and claim mappers are primitives | Targeting/evaluation and management APIs; a static claim is only a limited substitute. **H** | D/I: S57 |
| Platform / dashboard operations | Realm/client administration; Phase Two hosted capabilities | Public project/team/environment control plane and developer UX need separate scope. **H–XL** | D/I: S37, S40 |

Other catalog surfaces to inventory rather than silently omit: waitlists, impersonation, custom email providers/templates, JWT templates, AuthKit groups, agent registrations/blueprints/instances/sessions, API Gateway, analytics, integration add-ons, CLI/MCP administration, and legacy passwordless APIs. Their presence in the catalog is established; complete contracts were not audited in this survey. [S01][S02][S44][S58]

### 5. SDK and library research inventory

The official index includes ten backend SDK families, seven AuthKit entries, and native iOS/Android SDKs. The session-resilience guide and public repository also identify SvelteKit; do not assume the landing-page index is exhaustive. [S59][S60]

| Client surface | Survey finding | Follow-up requirement |
|---|---|---|
| Node `workos-node` | Source inspected; `apiHostname`, `https`, `port`; shared management and auth transport | Extract methods, serializers, exceptions, pagination, retries and local helpers |
| Browser `authkit-js` | Source inspected; configurable hostname; JSON authenticate, PKCE, credentialed fetch | Real browser cookie/CORS and refresh behavior |
| React `authkit-react` | Docs expose `apiHostname`, session claims, organization switching | Pin dependency graph and verify wrapper passes configuration everywhere |
| Next.js `authkit-nextjs` | Docs expose API host/port/HTTPS and expected issuer | Middleware/server/client paths, callback cookies, organization switch, keyless mode |
| Remix `authkit-remix` | Official inventory | Transport inheritance, sealed cookies, loaders and error handling |
| React Router `authkit-react-router` | Framework-mode integration documented | Version-specific loader/action and browser behavior |
| Astro `@workos/authkit-astro` | Docs identify shared `@workos/authkit-session` dependency | Inspect shared session package and environment propagation |
| TanStack `@workos/authkit-tanstack-react-start` | Docs identify distinct package naming | SSR/server functions, cookie behavior and shared dependencies |
| SvelteKit `authkit-sveltekit` | Public repo and resilience documentation | Hooks, runtime config, session transport and version status |
| Python `workos-python` | Official custom-domain guide documents `base_url` | Typed models, sync/async surfaces, errors and auto-pagination |
| Ruby `workos-ruby` | Guide documents `api_hostname` | Client configuration propagation and error types |
| PHP `workos-php` | Guide documents `baseUrl` | Management/auth endpoint coverage and serialization |
| Laravel `workos-php-laravel` | Official inventory | Framework configuration, package dependencies and middleware |
| Go `workos-go` | Official inventory | Per-client/module endpoint settings and transport injection |
| Java/Kotlin `workos-kotlin` | Official Java SDK entry | Builder configuration, DTO strictness, auth/session API coverage |
| .NET `workos-dotnet` | Official inventory | Base URL/HTTP-client injection, converters and exceptions |
| Elixir `workos-elixir` | Official inventory | Config scope, transport adapters, atom/string handling and errors |
| Rust `workos-rust` | Official inventory | Builder endpoint settings, enums, optional fields and retry behavior |
| iOS `workos-ios` | Docs describe public-client PKCE helpers | Base endpoint, system browser, redirect handling and secure token storage |
| Android `workos-android` | Docs describe public-client PKCE | Endpoint overrides, browser handoff, callbacks and token storage |
| `@workos-inc/widgets` | React widgets backed by GraphQL | Public endpoint override, persisted queries, schema, authorization tokens and assets |
| WorkOS CLI / MCP / other automation | Listed in product docs; not source audited | Decide whether these are compatibility targets or administration replacements |

Sources: [S03]–[S06], [S30][S31][S59]–[S65]. For rows marked only “official inventory,” endpoint configurability and feature coverage remain **U**. Do not infer universal compatibility from Node.

Also inspect the **server-side** development surfaces: Keycloak Admin REST/OpenAPI, native organization APIs, realm resource SPI, authentication/required-action/action-token/event SPIs, Phase Two extension API schema and its generated clients, portal/wizard calls into those APIs, and any private-SPI dependencies. These determine the implementation seams and upgrade burden. [S19][S20][S51][S66]

#### Observed minimum browser contract

The pinned `authkit-js/src/http-client.ts` establishes these concrete paths and behaviors: [S04]

| Operation | Observed contract | Why it matters |
|---|---|---|
| Begin sign-in | `GET /user_management/authorize` | Query includes client ID, callback, provider, state and PKCE; optional org/connection/login hints and invitation/reset tokens |
| Exchange code | JSON `POST /user_management/authenticate` | Authorization-code grant with `code_verifier`; return serialized WorkOS user/session fields |
| Refresh / switch | Same JSON endpoint, `grant_type=refresh_token` | Optional `organization_id`; production cookie mode omits refresh token from body and includes credentials |
| Logout | `/user_management/sessions/logout` | Session ID and optional return URL |
| Server JWT verification | Node constructs `/sso/jwks/{clientId}` | Keycloak’s normal certificate path alone does not satisfy that client |

This is a **minimum seed**, not the entire REST inventory. The Node user-management source additionally exposes user/identity, membership, invitation, session, API-key and waitlist methods. [S44]

A hostname override is not a documented arbitrary base-path override in the inspected Node/browser constructors. Therefore a realm provider at `/realms/{realm}/...` will likely need an external root-path routing strategy. Test routing, host-to-environment resolution, and public issuer generation before selecting an implementation boundary.

### 6. Highest-risk semantic gaps

#### Authentication state and cookie ownership

Keep three states distinct: the browser’s Keycloak login session; the AuthKit-compatible access/refresh session; and the application’s SDK-managed sealed session cookie. A backend helper can manipulate an application cookie locally without any server endpoint. Implementing a REST route for every similarly named SDK helper would be a category error. [S07][S44]

The core research decision is whether compatibility tokens are issued directly through Keycloak extensions or through a facade with its own refresh-family records. Compare revocation, logout propagation, signing keys, session quotas, restart behavior and upgrade coupling. Do not disable verification or forge a WorkOS issuer to make a demo pass.

#### Rotation is more precise than “single-use refresh tokens”

The session-token reference says refresh tokens are single-use; the more detailed resilience guide specifies a **30-second replay grace period returning the same rotated tokens**. Preserve both facts in the contract: normal rotation plus an explicit concurrent-retry exception. [S09][S45]

A Keycloak reuse counter is not automatically equivalent to time-bounded replay returning identical results. This is an inference requiring source and runtime investigation. Propose tests for duplicate refresh across nodes, switching organizations during retry, stale cookies, terminal invalid_grant, and transient 408/429/5xx responses.

#### Membership lifecycle and identity authority

A membership is not just a Boolean relationship. WorkOS documents deactivation/reactivation, no-op behavior and event side effects. [S12] Determine whether the chosen Phase Two model can preserve all of this or requires supplementary records.

Separately evaluate user creation from password/social/SSO/SCIM/invitation paths. WorkOS’s verified-email linking rules and organization/domain policies can interact; copying Keycloak’s default first-broker-login configuration does not establish equivalence. [S13][S16]

#### Directory identities must remain separate

WorkOS Directory Sync can operate without creating AuthKit users. Directory Provisioning is a separate integration that links directory identities into AuthKit memberships. [S28] A facade that eagerly maps every directory user into a realm login user could create unwanted access or mishandle deletion.

Research at least three layers independently: inbound SCIM compatibility; normalized directory user/group API and events; policies linking those records to login users and memberships. HRIS/API connectors add a fourth layer.

Native Keycloak SCIM and Phase Two org SCIM are separate implementations with different scope. The current native guide says organization-group membership cannot be managed through its SCIM API. That constraint needs explicit handling, not an assumption that “SCIM supported” resolves the organization use case. [S18][S26]

#### Portal parity and widget parity differ

A returned portal URL can lead to Phase Two’s portal/wizard if its authorization and navigation semantics are reproduced. That offers functional reuse. Unmodified WorkOS Widgets require their own browser-facing contract: GraphQL schema/operations, token authorization, CORS, and possibly persisted-query negotiation. [S23][S24][S30][S31]

#### Events must describe authoritative changes

Applications may rely on events to provision their own authorization/database state. Translate source events into WorkOS resources consistently, including changes made outside the facade through Keycloak or the Phase Two portal. Determine whether all mutation paths can be observed after commit, with replay and deduplication. This is an architectural requirement inferred from the syncing contract, not a claim that Phase Two currently implements a WorkOS-style outbox. [S29][S46][S47][S48]

### 7. Research work packages for follow-up agents

These briefs are independently assignable. They request research and proposed experiments; **they do not authorize building the compatibility product**.

| ID / priority | Research question and starting sources | Required deliverable and exit evidence | Dependencies |
|---|---|---|---|
| R01 / P0 | What exact SDK versions and endpoint contracts define the target? Start S03–S06, S44, S59–S65 | Machine-readable method/route inventory with field/error/auth details; configuration matrix; list every hard-coded host and local-only helper. Every selected method classified. | None |
| R02 / P0 | Where should the facade run, and how does a request select its environment? S19, S37, S51, S56 | Compare realm-provider-only, provider+gateway, and external facade+provider. Trace hostname, API key and client ID to realm. Document mismatch rejection and root-route/JWKS/issuer handling. | R01 |
| R03 / P0 | Can code exchange, cookies, refresh and logout satisfy unchanged clients? S04, S07–S10, S45 | State diagrams; token/session ownership proposal; browser/SSR test plan including replay grace and revocation. Identify any SDK fork requirement. | R01, R02 |
| R04 / P0 | What is the authoritative organization/membership model? S12, S18, S20, S21 | Field-by-field native-vs-Phase Two comparison; lifecycle mapping; ID registry proposal; concurrent org-switch analysis. Show how two sessions retain independent tenant authorization. | R01 |
| R05 / P0 | Which UI/headless authentication flows map safely? S08, S11, S13, S16, S39–S43 | Transition table for password, social, email OTP, MFA, passkeys, reset, verification, linking and reauthentication; classify every error continuation and policy checkpoint. | R03, R04 |
| R06 / P1 | Can SSO and portal contracts reuse existing components? S14, S22–S24 | Connection/profile mapping; portal-intent/link/revocation matrix; public vendor wizard inventory. Proposed Okta, Entra and generic SAML/OIDC cases including IdP-initiated sign-in and rollover. | R02, R04, R05 |
| R07 / P1 | What remains after native/org SCIM reuse? S18, S25–S28 | Three-way WorkOS/native/Phase Two SCIM matrix; separate directory schema; provider conformance cases; deprovisioning blast-radius analysis. Include non-SCIM connectors as explicit backlog. | R04 |
| R08 / P1 | Can RBAC and groups preserve organization semantics? S17, S20, S32, S54 | Role/permission/group mapping, slug uniqueness/defaults, direct-vs-group assignment precedence and claims matrix. Separate RBAC from resource-level FGA. | R04 |
| R09 / P1 | Can events and audit data be complete and replayable? S29, S46–S50 | Event-name/payload/signature mapping; mutation-path coverage; ordering/retry/replay/retention contract; outbox options and audit query/export gap. | R02, R04, R07 |
| R10 / P1 | Can upstream Widgets run unchanged? S30, S31, S64 | Exact package/version, license and endpoint override evidence; downloaded schema/operation inventory; token types and persisted-query behavior. Clear REST-only no-go assessment. | R01, R04, R08 |
| R11 / P1 | What are the identity extension contracts beyond login? S36–S38, S52, S53, S58 | Separate matrices for Actions, customer API keys, Connect/M2M, CLI/MCP and agent lifecycle; list primitives versus new records/services. | R02, R03, R08 |
| R12 / P2 | What does broader product parity cost structurally? S32–S35, S57 | Independent recommendations for FGA, Radar, Pipes, Vault and flags: implement, integrate another engine, or exclude. Do not present adjacent Keycloak features as equivalent. | R08, R11 |
| R13 / P0 | Can the intended distribution truthfully be open source? S20, S24, S40, S56, S67 | Per-component/version license inventory; public/private feature map; contribution-rights questions; alternative dependency plans. Decision record for licensing boundary. | None |
| R14 / P1 | Can existing WorkOS customers migrate? S09, S13, S15, S41, S68 | Export/import capability evidence, ID preservation plan, credential/session limitations, domain and SAML changes; staged cutover and rollback research. Distinguish SDK compatibility from migration feasibility. | R03–R07, R13 |
| R15 / P0 | How will compatibility be demonstrated and maintained? All selected contracts | Versioned acceptance matrix, golden-response capture plan, security/lifecycle cases, upgrade policy and unsupported-feature behavior. No “passes” without actual evidence. | R01; integrates all |

Each agent should produce a short conclusion, evidence table with URL/commit/date, supported/partial/missing/unknown classification, proposed mapping, counterexamples, proposed experiments, and unresolved decisions. Provide citations beside claims, including negative claims; “not found in this survey” is different from “does not exist.”

Suggested order: R01/R02/R03/R04/R13 establish feasibility and scope; R05–R11 deepen features; R14 and R15 integrate the results. R12 remains a separately costed expansion. R15 should begin its evidence framework early, even though its final matrix depends on the other work.

### 8. Contract inventory and proposed acceptance scenarios

For each endpoint or GraphQL operation, record:

| Field | Required detail |
|---|---|
| Identity | Product, SDK method, package version, HTTP method/path or GraphQL operation |
| Authorization | Environment secret, public PKCE client, user token, widget token, portal token |
| Input | Body/query/header shape, defaults, null vs omission, normalization, validation |
| Output | Status, headers, cookies, field types, ordering, pagination and timestamps |
| Errors | Code, status, body, retry classification and resulting SDK exception |
| State | Preconditions, transition, idempotency and concurrent requests |
| Effects | Emails, sessions, events, invitations, group/role changes |
| Isolation | Environment, organization, client and user boundary checks |
| Evidence | Official documentation, pinned source, or authorized observation |
| Gap | Existing primitive, required adaptation, unresolved behavior, acceptance test |

Proposed acceptance scenarios for a later authorized conformance phase:

1. Unmodified Next.js login, callback, protected page, refresh and logout.
2. React/browser PKCE on localhost and production same-site HTTPS; credentialed refresh without a body token.
3. Backend authorization-code exchange with secret authentication and public-client PKCE without a server secret.
4. Wrong verifier, replayed code, unregistered redirect, state mismatch and wrong environment/client combinations.
5. Pending email verification, MFA enrollment/challenge and organization selection resume correctly.
6. Two organizations with different sign-in policies; switching requires the target organization’s authentication assurance.
7. Two devices/tabs with distinct organization context; concurrent refresh must not leak roles across organizations.
8. Duplicate refresh inside/outside the documented grace window; timeout/429/5xx preserve the intended session behavior.
9. Membership deactivation/reactivation, repeat calls, directory-managed membership changes and downstream event effects.
10. SAML/OIDC SSO with IdP-initiated sign-in, guest email, shared domains and signing certificate change.
11. Portal intent/expiry/revocation and return URL restrictions.
12. SCIM create/PATCH/filter/group/deactivate/reactivate and identity collisions across directories.
13. Pagination under insert/delete, field omission/null differences and SDK error decoding.
14. Webhook signature verification by unchanged upstream SDK; duplicate delivery and Events API replay.
15. Mutations via Keycloak admin, Phase Two portal and compatibility API produce consistent visible state.
16. Signing-key rotation, restart, multiple nodes, rolling upgrades and clock skew.
17. Optional widget operations run without requests escaping to WorkOS endpoints.
18. Migration preserves application references or explicitly documents remapping and mandatory reauthentication.

These are research test requirements, not results. Derive expected outcomes from the selected WorkOS version before writing assertions.

### 9. Architectural options to evaluate

| Option | Potential benefit | Principal uncertainty |
|---|---|---|
| Realm resource provider | Direct access to Keycloak models and transactions; single deployment | Root-path SDK routing; SPI coupling; browser-flow/token integration |
| Realm provider plus thin gateway | Root WorkOS paths and host routing outside Keycloak while retaining model access | Trust boundary, forwarded origin, API-key routing and error propagation |
| External compatibility service plus narrow provider | Independent API evolution and optional subsystem services | Duplicated state, distributed transactions, revocation and lifecycle consistency |

Keycloak explicitly supports custom REST endpoints through `RealmResourceProviderFactory` and `RealmResourceProvider`, and documents authentication, action-token and event extension points. [S51] This supports the proposed direction technically. It does not show that every WorkOS contract belongs inside the Keycloak process.

**Working recommendation:** research a Keycloak extension with explicit external route handling first, but keep the decision open until R02/R03 resolve root routes, issuer behavior and session ownership. Avoid implementing bulk audit storage, connector polling or a risk engine inside authentication request threads by default.

Whatever boundary is chosen, nominate one writer for each canonical resource. Supplementary ID/lifecycle records may be necessary; two independently authoritative user/organization stores would create a much harder consistency problem.

### 10. Licensing, reproducibility and migration boundaries

The inspected `COPYING` files in keycloak-orgs, idp-wizard and phasetwo-admin-portal contain **Elastic License 2.0**, including a managed-service restriction. WorkOS Node/AuthKit JavaScript/Next.js manifests identify MIT. [S56][S67] The project must decide whether “open source” means an unrestricted open-source distribution or a source-available distribution incorporating ELv2 components.

For a Phase Two-led project, licensing may be a controllable business decision, but the survey does not establish ownership of every contribution or the ability to relicense the whole dependency graph. Have the rights inventory establish that before promising a license. Do not infer a third-party right to operate a hosted clone from public repository availability.

Phase Two also documents that its hosted control plane and some vendor-specific wizards are not public. A runnable distribution must identify which providers and screens are actually included in public artifacts. [S40]

Migration is a separate problem from protocol compatibility. The WorkOS migration page describes migration **into** AuthKit; it is not evidence of a comprehensive export path out. [S68] Investigate password-hash export, MFA seeds, passkey records/RP IDs, provider secrets and active sessions individually. Domain-bound passkeys especially require explicit domain continuity or re-enrollment analysis. [S41]

### 11. Conflicts and unknowns to preserve

| Observation | Why it cannot be silently resolved | Next action |
|---|---|---|
| Session-token example uses `iss=https://api.workos.com`; Next.js docs describe `.../user_management/{clientId}` | Could represent different generations or documentation drift | Capture issuer/discovery/JWKS for selected SDK and environment; keep issuer validation enabled |
| Metadata guide says auth responses omit metadata; authentication example includes it | Response visibility is security-relevant and SDK deserialization may differ | Compare serializers and authorized response fixtures |
| Token reference says single-use; resilience guide adds replay grace | Simplified description is insufficient for concurrency | Include both normal rotation and grace behavior in contract |
| Main-branch Phase Two org SCIM is experimental | Deployment image may not contain the observed feature | Pin artifact version and dependency graph |
| Keycloak SCIM support status changed over 2026 | Older guidance is stale | Use selected version’s release/admin documentation |
| SvelteKit appears outside the main SDK index | One index is not exhaustive | Reconcile repositories, package registries and documentation |
| Widget token and Widgets API token endpoints both appear | Do not assume their scopes and sessions are interchangeable | Trace actual package calls and token validation |
| Wizard documentation and hosted feature availability differ | Public functionality may be smaller than hosted functionality | Inventory included vendor modules and licenses |

Sources: [S05][S07][S09][S15][S25][S26][S30][S31][S40][S45][S60].

### 12. Decision gates

Proceed toward a prototype only after the research establishes:

- **SDK gate:** the selected clients can reach the replacement through supported configuration, or required forks are explicitly accepted.
- **Session gate:** code exchange, issuer/JWKS, cookie refresh, organization context and revocation have a coherent mapping.
- **Data gate:** one authoritative organization model and a complete membership/ID lifecycle.
- **Scope gate:** a published supported-feature list, including whether Widgets and Directory Sync are included.
- **Distribution gate:** reproducible public dependencies and an agreed licensing boundary.
- **Evidence gate:** acceptance scenarios have expected outcomes backed by sources or authorized observations.

The recommended first proof target, if subsequently authorized, is a single upstream Next.js example and a React SPA using the same replacement service, with SSO, two organizations, a policy-sensitive organization switch, invitation acceptance, refresh concurrency and logout. This probes the largest compatibility risks much earlier than implementing the whole CRUD catalog.

## Source register

All links were retrieved or inspected on 15 November 2026 unless described only as a follow-up target. Documentation is mutable; use the recorded repository commits for reproducible source research. Source IDs throughout the guide link to primary documentation or repositories.

[S01]: https://workos.com/docs
[S02]: https://workos.com/docs/reference
[S03]: https://github.com/workos/workos-node/blob/afe688dbfbab36c477ba928bc97db6ea188644f1/src/workos.ts
[S04]: https://github.com/workos/authkit-js/blob/182c9a65897800b9e257b01b7034130d2ce91f31/src/http-client.ts
[S05]: https://github.com/workos/authkit-nextjs/tree/6dd859eb4aa53a7bb10d8bd14e0c21980dce2267
[S06]: https://workos.com/docs/custom-domains/auth-api
[S07]: https://workos.com/docs/reference/authkit/authentication
[S08]: https://workos.com/docs/reference/authkit/authentication-errors
[S09]: https://workos.com/docs/reference/authkit/session-tokens
[S10]: https://workos.com/docs/authkit/hosted-ui
[S11]: https://workos.com/docs/authkit/magic-auth
[S12]: https://workos.com/docs/reference/authkit/organization-membership
[S13]: https://workos.com/docs/authkit/identity-linking
[S14]: https://workos.com/docs/sso
[S15]: https://workos.com/docs/authkit/metadata
[S16]: https://workos.com/docs/authkit/organization-policies
[S17]: https://workos.com/docs/authkit/roles-and-permissions
[S18]: https://www.keycloak.org/docs/latest/server_admin/index.html
[S19]: https://www.keycloak.org/docs-api/latest/rest-api/index.html
[S20]: https://github.com/p2-inc/keycloak-orgs/tree/1fbe5cb987ff5d2bb602ffd355c9d53886833dcc
[S21]: https://github.com/p2-inc/keycloak-orgs/blob/1fbe5cb987ff5d2bb602ffd355c9d53886833dcc/docs/active-organization.md
[S22]: https://phasetwo.io/docs/organizations/identity-providers/
[S23]: https://workos.com/docs/admin-portal
[S24]: https://phasetwo.io/api/create-portal-link/
[S25]: https://www.keycloak.org/2026/10/keycloak-2680-released
[S26]: https://github.com/p2-inc/keycloak-orgs/blob/1fbe5cb987ff5d2bb602ffd355c9d53886833dcc/docs/scim.md
[S27]: https://workos.com/docs/directory-sync
[S28]: https://workos.com/docs/authkit/directory-provisioning
[S29]: https://workos.com/docs/events
[S30]: https://workos.com/docs/widgets-api
[S31]: https://workos.com/docs/reference/widgets-api
[S32]: https://workos.com/docs/fga
[S33]: https://workos.com/docs/authkit/radar
[S34]: https://workos.com/docs/pipes
[S35]: https://workos.com/docs/vault
[S36]: https://workos.com/docs/authkit/connect
[S37]: https://workos.com/docs/authkit/platforms
[S38]: https://workos.com/docs/authkit/actions
[S39]: https://phasetwo.io/docs/authentication/sign-in-methods/
[S40]: https://phasetwo.io/docs/introduction/open-source/
[S41]: https://workos.com/docs/authkit/passkeys
[S42]: https://workos.com/docs/authkit/mfa
[S43]: https://www.keycloak.org/server/features
[S44]: https://github.com/workos/workos-node/blob/afe688dbfbab36c477ba928bc97db6ea188644f1/src/user-management/user-management.ts
[S45]: https://workos.com/docs/authkit/session-resilience
[S46]: https://workos.com/docs/events/data-syncing/webhooks
[S47]: https://workos.com/docs/events/data-syncing/events-api
[S48]: https://phasetwo.io/docs/audit-logs/webhooks/
[S49]: https://workos.com/docs/audit-logs
[S50]: https://phasetwo.io/docs/audit-logs/api/
[S51]: https://www.keycloak.org/docs/latest/server_development/index.html
[S52]: https://workos.com/docs/authkit/api-keys
[S53]: https://workos.com/docs/authkit/cli-auth
[S54]: https://www.keycloak.org/docs/latest/authorization_services/index.html
[S55]: https://phasetwo.io/docs/security/turnstile/
[S56]: https://github.com/p2-inc/keycloak-orgs/blob/1fbe5cb987ff5d2bb602ffd355c9d53886833dcc/pom.xml
[S57]: https://workos.com/docs/feature-flags
[S58]: https://workos.com/docs/authkit/agent-registration
[S59]: https://workos.com/docs/sdks
[S60]: https://github.com/workos/authkit-sveltekit
[S61]: https://workos.com/docs/sdks/ios
[S62]: https://workos.com/docs/sdks/android
[S63]: https://workos.com/docs/sdks/authkit-astro
[S64]: https://workos.com/docs/widgets/quick-start
[S65]: https://workos.com/docs/sdks/authkit-tanstack-start
[S66]: https://phasetwo.io/api/
[S67]: https://github.com/p2-inc/keycloak-orgs/blob/1fbe5cb987ff5d2bb602ffd355c9d53886833dcc/COPYING
[S68]: https://workos.com/docs/authkit/migrations

| Sources | Contents |
|---|---|
| [S01], [S02], [S59] | WorkOS product, API and SDK inventories |
| [S03], [S04], [S05], [S44] | Principal SDK transport and session source |
| [S06]–[S17] | Authentication, organization, policy and metadata contracts |
| [S18], [S19], [S25], [S43], [S51], [S54] | Keycloak capabilities, APIs and extension mechanisms |
| [S20]–[S24], [S26], [S39], [S40], [S48], [S50], [S55], [S56], [S66], [S67] | Phase Two reuse candidates, behavior, availability and license |
| [S27]–[S38], [S45]–[S47], [S49], [S52], [S53], [S57], [S58] | Directory, event, session and broader-product contracts |
| [S60]–[S65] | Additional framework/mobile/widget surfaces |
| [S41], [S42], [S68] | Passkeys, MFA and migration boundaries |

Additional inspected primary sources:

- [AuthKit React API](https://workos.com/docs/sdks/authkit-react)
- [React Router integration](https://workos.com/docs/sdks/authkit-react-router)
- [Widget token endpoint](https://workos.com/docs/reference/widgets)
- [Widget authorization tokens](https://workos.com/docs/widgets/tokens)
- [WorkOS pagination](https://workos.com/docs/reference/pagination) and [errors](https://workos.com/docs/reference/errors)
- [Phase Two IdP Wizard documentation](https://phasetwo.io/docs/organizations/idp-wizard/)
- [Pinned IdP Wizard repository](https://github.com/p2-inc/idp-wizard/tree/24714892d33b469e7337f5aa01656b56c705e65d) and [license](https://github.com/p2-inc/idp-wizard/blob/24714892d33b469e7337f5aa01656b56c705e65d/COPYING)
- [Pinned Admin Portal repository](https://github.com/p2-inc/phasetwo-admin-portal/tree/e055ea897464c02cc6612c79f84ddd95115ea4c0) and [license](https://github.com/p2-inc/phasetwo-admin-portal/blob/e055ea897464c02cc6612c79f84ddd95115ea4c0/COPYING)
- [Node manifest](https://github.com/workos/workos-node/blob/afe688dbfbab36c477ba928bc97db6ea188644f1/package.json), [AuthKit JS manifest](https://github.com/workos/authkit-js/blob/182c9a65897800b9e257b01b7034130d2ce91f31/package.json), [Next.js manifest](https://github.com/workos/authkit-nextjs/blob/6dd859eb4aa53a7bb10d8bd14e0c21980dce2267/package.json)
- [AuthKit browser client state machine](https://github.com/workos/authkit-js/blob/182c9a65897800b9e257b01b7034130d2ce91f31/src/create-client.ts)
- [Phase Two application-event endpoint catalog](https://phasetwo.io/api/category/events/)
- [Elastic license FAQ](https://www.elastic.co/licensing/elastic-license/faq)

