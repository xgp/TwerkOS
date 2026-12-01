# Admin UI: build plan

The order of work for a coding agent building the WorkOS-style admin UI. What to build is in
[workos-dashboard-spec.md](workos-dashboard-spec.md), and how to build it in
[keycloak-implementation-spec.md](keycloak-implementation-spec.md). Each step lists its
deliverables and the tests that prove it is done. Steps are in dependency order. A step is not
done until its tests pass in CI (`mvn verify -Pcypress-tests,integration-tests` for the extension,
`pnpm test` plus Playwright for the SPA) and the existing acceptance suites still pass
(`bin/poc test`, `bin/poc python`).

## Working rules for the agent

- Read `CLAUDE.md`, `extension/CLAUDE.md`, `extension/README.md`, and the two specs before writing
  code.
- Build every Keycloak extension change, new or existing, to the Phase Two Keycloak extension skill
  (`.claude/skills/keycloak-extension/` in the bridge-extensions repository).
  - Read its `SKILL.md` router first, then only the references the step needs.
  - Tick their checklists before calling a step done.
  - The skill governs package layout, AutoService, JBossLog, google-java-format, Liquibase
    changelogs, entities, admin events, settings, tests and the security review.
  - If the skill is not reachable from the agent's working directory, stop and ask for its path.
    Do not guess the conventions.
- Keep the security rules: no weakening of issuer, signature, PKCE, redirect, isolation, hashing or
  encryption checks. A failing test is fixed in the code.
- Record each decision that departs from the specs in `docs/decisions.md` (next free D-number), and
  each owner question in `docs/needs-owner.md`.
- Git: commit as `xgp <244253+xgp@users.noreply.github.com>`, with no AI attribution. Commit at the
  end of each step; push only when the owner asks.
- Secrets stay in `local/` and `.env`, which are untracked.
- Do not run `mvn clean` while the stack is serving tests.
- Out-of-scope pages are not built, and their navigation items are not shown.

---

## Step 0: validate the assumptions (PoC checks, no product code)

Run each check against the local stack (`bin/poc up && bin/poc setup`). Write the results to
`docs/admin-ui/validation.md` as: the check, what was run, the result, and the consequence for the
specs. Correct the specs where a check fails.

1. **Cross-realm admin from master.**
   - Setup: create a master user with only the composite `dashboard-support-viewer` built from
     `env-a-realm` client roles.
   - Expected: `GET /admin/realms/env-a/users` succeeds; `PUT` fails; and a `PUT` to the extension's
     `/admin/realms/env-a/workos/config` returns 403. (validated in step 0: the `GET` returns 200,
     because the operator API grants reads to `view-realm`.)
2. **Static SPA from a `RealmResourceProvider` in master.**
   - Read the skill's `references/web-apps.md`.
   - Check how `phasetwo-admin-portal-0.66.jar` serves `theme/portal/login/resources/index.html`.
   - Prototype a 10-line provider serving one `index.html` at `/realms/master/twerkos/`,
     with a SPA fallback (unknown paths return `index.html`).
3. **The Phase Two attributes theme.** From `keycloak-themes-0.94.jar` (`LoginThemeCss`,
   `AssetsResourceProvider`, `attributes-v2/login/template.ftl`), list:
   - the exact attribute keys for colours (light and dark), radius, font, logo, favicon and custom
     CSS;
   - whether appearance and logo display are supported.

   Set them on env-a and screenshot the login page.
4. **Admin portal and idp-wizard branding.** Which realm attributes do they read? Can the wizard be
   opened at a given provider (deep link)? Which return or success URL parameters does it honour?
5. **keycloak-orgs.**
   - Is there an IdP mapper that assigns org roles from a claim or attribute?
   - Which realm-management roles do its admin endpoints check, and do they accept a master-realm
     admin?
6. **Invite-only registration.** With `registrationAllowed=false`, does accepting a hosted
   invitation for a new email still create the account? Run through the extension's invitation
   bridge.
7. **Invitation side effects.** Does `POST /user_management/invitations` with an `organization_id`
   create the user and a pending membership at once, as WorkOS does (observed)? Record the
   difference if not.
8. **Flow toggles.** Set `auth-password-form` to DISABLED in `workos browser` and check that the
   hosted sign-in still offers the passkey and email code. Then restore it.
9. **Per-client session settings.** Set `client.session.max.lifespan` and `access.token.lifespan` on
   an application's client and check what Keycloak and the extension's token issuer use today.
10. **Email templates per hosted flow.** List every email Keycloak or the extension sends during
    hosted sign-up, verification, reset, Magic Auth and invitation, and which provider sends each.
11. **Broker redirect URI on the environment host.** Is
    `https://env-a.localhost:8443/realms/env-a/broker/google/endpoint` routed?

**Done when** `validation.md` covers all 11 checks, the specs are corrected, and any new owner
question is in `needs-owner.md`.

**Done (2026-12-01).** Results in [validation.md](validation.md): 6 PASS, 4 PARTIAL, 1 FAIL
(invite-only registration). The corrections are in the implementation spec and in the steps below,
marked "(validated in step 0)".

---

## Step 1: skeletons

### Extension
- `DashboardResource` under `WorkOSAdminResource` (`@Path("dashboard")`), with the permission
  helper of spec §2.2 and the list/error conventions of §2.1.
- Master-realm resource: `GET /admin/realms/master/workos/environments`.
- `dashboard.yaml` (OpenAPI) with the first routes. A contract test checks that every
  `@Path`/method in `DashboardResource` appears in the YAML.

### New Maven module `dashboard/`
- Packages `admin-ui/dist` into `theme/twerkos/…`.
- Provides a `RealmResourceProvider` (`twerkos`) that serves files from the theme `twerkos-dashboard`,
  falls back to `index.html` (a static resource, no FreeMarker, no reflection), serves the SPA's
  environment as `env.json`, and sets the headers:
  - `Content-Security-Policy: default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'`;
  - `X-Content-Type-Options: nosniff`;
  - `Referrer-Policy: no-referrer`;
  - `X-Frame-Options: DENY`, `Strict-Transport-Security` and `X-Robots-Tag: none`.

  (validated in step 0) Keycloak's security-headers filter overwrites the CSP unless the provider
  calls `SecurityHeadersProvider.options().skipHeaders()`, after which it must set all six headers
  itself. Declare AutoService in `annotationProcessorPaths` (JDK 23+).
- Serves only in the master realm (404 elsewhere).

### New SPA `admin-ui/` (pnpm)
- React 19, Vite, TypeScript strict, Tailwind 4, Radix UI primitives, React Router 7, TanStack
  Query, and `openapi-typescript` + `openapi-fetch` generated from `dashboard.yaml`.
- `oidc-spa` against realm master, client `twerkos`.

### Stack and setup
- `bin/poc setup` creates the `twerkos` client and the `dashboard-*` composite roles, and
  adds the test team member `admin@team.test` (password in `local/`).
- `bin/poc ui` builds the SPA and the module.

**Tests**
- Extension: a container test calls `GET /dashboard/ping` as a Support Viewer (200) and without a
  token (401).
- SPA: Playwright signs in and sees the shell with the environment switcher listing env-a to env-d.
- Module: a container test loads `/realms/master/twerkos/`, a deep route and an asset, checks the six
  headers (the CSP exactly), and gets 404 on `/realms/env-a/twerkos/` and on a `..` path
  (validated in step 0).
- The access token of a team member carries the `dashboard-*` role the SPA keys its controls on.

**Done (2026-12-01).** Built as above, with these differences (D-56):
- `ping` returns the caller's permission areas, and the SPA hides controls from them;
- `TeamRoles.sync` maintains the team roles when an environment is bound;
- each environment has an ID and an `environment-type`;
- the `twerkos` client carries `kc-admin-api`;
- the Caddyfile keeps the master realm on the admin host;
- the stack's base image is pinned by digest.

Tests:
- `DashboardResourceTest` (5) and `DashboardContractTest`;
- the module's `DashboardResourceProviderTest` (4);
- Playwright `admin-ui/e2e`;
- `bin/poc test` on the regression pins: 127 passed, 0 failed, 2 skipped (owner sign-ins).

---

## Step 2: shell and shared components

- **Layout**:
  - top bar with the environment switcher and avatar menu;
  - left navigation with only the P1 items of dashboard spec §2;
  - footer team menu;
  - routes `/:environmentId/...`.
- **Components**, adapted from Auth.it where noted in [authit-review.md](authit-review.md):
  - Table: search, filter chips, sort, cursor pagination, row menu, empty state.
  - DetailHeader: avatar initials, title, ID chip with copy, extra chips.
  - Tabs that follow the URL.
  - Card: title, description, summary rows, actions.
  - StatusBadge.
  - Dialog: dirty tracking, Save disabled until changed, field-level server errors.
  - ConfirmDialog with type-to-confirm.
  - SecretOnce dialog.
  - MaskedSecret chip.
  - JsonViewer: read-only, line numbers, copy.
  - MasterDetail list.
  - Toasts.
- Theming: neutral palette, light/dark, own logo and name ("TwerkOS"). No WorkOS assets.
- Role-aware controls: hide write controls the token's roles cannot use. The server still enforces.

**Tests**
- Component unit tests (Vitest + Testing Library) for Table paging, Dialog dirty state and
  ConfirmDialog.
- Playwright: navigate every P1 route, and confirm that a Support Viewer sees no write buttons.

**Done (2026-12-01).**
- **Shell:** searchable environment switcher, P1-only navigation, footer team menu (team name from
  `env.json`, role from the token), and Light/Dark/System appearance.
- **Components:** in `admin-ui/src/ui`, with an unlisted gallery at `/{environment_id}/_ui` for
  review.
- **Placeholder pages** name the step that fills them, and show their main action only to callers
  with the permission (`data-write`).
- **Tests:** Vitest (8) for Table paging and sort, Dialog dirty state and field errors, and
  ConfirmDialog. Playwright (5): every P1 route, Support Viewer without write controls, the
  dialogs, dark mode, and deep-link reload.

---

## Step 3: Organizations (dashboard spec §4; implementation §5.1, §5.3–§5.5, §5.8)

- **API**: organizations (list with filters, create, get, update, delete with confirm), domains
  (add verified, delete with confirm, validation), metadata, domain policy, organization policy,
  JIT, members (list, add existing users, edit role, deactivate, reactivate, remove), invitations
  (list, create, resend, revoke), and setup links (create, get, revoke, invite by email).
- **Runtime**: replace D-14's fixed rule with the domain-policy, organization-policy and JIT
  settings. Defaults keep today's behaviour, so the existing suites pass unchanged.
- **Storage** (validated in step 0): new columns on `WOS_ORG` and `IN_DOMAIN_POLICY` on
  `WOS_ORG_DOMAIN` in a new dated changelog (implementation §5.3), not keycloak-orgs attributes;
  a `PostMigrationEvent` back-fill reads `workos.require_sso`.
- **Invitations** (validated in step 0): D-31 stands. The Users tab shows invitations of addresses
  without an account as Pending rows built from `WOS_INVITATION`.
- **UI**: list, Features tab, Users tab, Invites tab, Settings tab, and the IT contact dialog.

**Tests**
- Extension: unit tests for domain validation (public suffix, reserved TLDs, consumer domains).
- Extension: container tests for each policy and JIT combination:
  - domain auto-membership on and off;
  - SSO JIT on and off;
  - guest SSO required;
  - domain policy method restrictions;
  - one-domain-per-policy conflict (409).
- Playwright: create an org, add a domain (verified), edit both policies, invite a user (pending
  membership shows), resend, revoke, add an existing user, change role, deactivate, delete the org.
- Events: the expected WorkOS events appear in the event store for each action.

**Done (2026-12-01).** Built as above, with these differences (D-57):
- automatic membership is off by default and needs a verified email, so D-14's behaviour stays the
  default;
- the domain policy's methods and the MFA flags are stored and shown; step 6's authenticators enforce
  them;
- setup links last 30 days, are reusable until revoked, and are shown once;
- the organization list filters by search (name or domain) only;
- the acceptance tests W7 and W9 set the SSO requirement through the dashboard API, and providers P7
  tests SSO JIT off and on through the stand-in corporate IdP.

Built:
- **Extension:** `resource/dashboard/DashboardOrganizations`, `DashboardInvitations`,
  `DashboardUsers` (search for the Add user dialog), `DashboardCall` (error mapping, rollback, admin
  events); `core/OrgPolicies`, `core/UserViews`; setup links in `core/Portal`; `util/DomainNames`;
  changelog `jpa-changelog-workos-20261201.xml` with the start-up back-fill.
- **SPA:** the Organizations list and the organization page with the Features, Users, Invites, Roles
  (read-only until step 5) and Settings tabs, and every dialog of dashboard spec §4.3–§4.9 and §4.13.

Tests:
- `DomainNamesTest` (5), `DashboardOrganizationsTest` (9), `DashboardContractTest`;
- Vitest (12);
- Playwright `e2e/organizations.spec.ts` (2);
- `bin/poc test`: pins 128 passed, 0 failed, 2 skipped (the new P7 included); latest 127/0/2; Python 6/0/0.

---

## Step 4: Users (dashboard spec §5; implementation §5.2)

- **Event listener**: sign-in count and last sign-in attributes.
- **API**: list, search, create (policy-checked password), get, update, delete (confirm),
  authentication methods (list, send reset, mark compromised, delete passkey or TOTP), sessions
  (list, revoke), and events.
- **UI**: Users tab, Invitations tab, user detail with the Details, Sessions and Events tabs, and
  memberships.

**Tests**
- Container: sign-in increments the count; "Inactive" before the first sign-in.
- Container: service-account users are absent from the list.
- Playwright: create a user, sign in as them through the example app, then check Active, the
  sign-in count and the session listed. Revoke the session and check that the app's refresh fails.

**Done (2026-12-01).** Built as above, with these differences (D-58):
- the sign-in count is incremented where every application session starts, not by the event
  listener, so a hosted sign-in counts once;
- events record the public ID of their user (`WOS_EVENT.USER_ID`, changelog
  `jpa-changelog-workos-20261202.xml`), for the user's Events tab;
- a password reset sent from the dashboard emits no WorkOS event, as through the API;
- steps 3 and 4 are one commit.

Built:
- **Extension:** `resource/dashboard/DashboardUsers` (list with Active/Inactive, create, get, edit,
  metadata, delete with `DELETE USER`, password reset, mark compromised, delete passkey or TOTP,
  memberships, sessions with revoke, events), the environment's invitations in
  `DashboardInvitations`; `core/Users.create` (moved from the WorkOS resource), `core/UserViews`
  (methods, sign-in count), `Events.forUser`.
- **SPA:** the Users page with the Users and Invitations tabs, Create user (Generate, shown once),
  Invite user, and the user page with the Details, Sessions and Events tabs.

Tests:
- `DashboardUsersTest` (5): the count and Inactive before the first sign-in, service accounts absent,
  create/edit/metadata/methods/delete, session revoke with the refresh failing, memberships and the
  environment's invitations;
- Playwright `e2e/users.spec.ts` (3): create a user, sign in through the example app, Active with one
  sign-in and the session listed, revoke it and the app shows the user signed out;
- `bin/poc test` (steps 3 and 4 together): pins 128 passed, 0 failed, 2 skipped; latest 127/0/2; Python 6/0/0.

---

## Step 5: Authorization (dashboard spec §7; implementation §5.6)

- **Roles**: CRUD, set default, priority (environment and organization), delete (holders move to the
  default role; `role.deleted` fires).
- **Permissions**: CRUD.
- **Organization custom roles**: CRUD with the `org-` prefix and a per-organization priority list.
- **Multiple roles toggle.**
- **UI**: Authorization pages, the organization Roles tab, and the Edit membership role dialog
  (radio or checkboxes).

**Tests**
- Container: deleting a role reassigns its holders.
- Container: priority decides the role when SSO groups map to several (once group mapping exists;
  until then, a unit test of the resolver).
- Regression: the existing role suites pass.
- Update `docs/not-implemented.md` (role deletion and priority are no longer gaps) and record a
  decision superseding D-34.

**Done (2026-12-01).** Built as above (D-59):
- **Extension:** `resource/dashboard/DashboardAuthorization` (roles, default, priority, delete,
  permissions, multiple roles), custom-role routes in `DashboardOrganizations`; `core/Roles` gains
  the priority lists, the resolver `Roles.order`, `setDefaultRole`, `deleteEnvRole`,
  `deleteOrgRoleMovingHolders`, `setMultipleRoles`; changelog `jpa-changelog-workos-20261203.xml`.
- **SPA:** Roles (Create role with Create more, Edit role, Set as default, Delete role, Edit priority by
  drag and drop or arrows), Permissions, Configuration, and the organization Roles tab with custom
  roles and its own priority.
- **Docs:** `not-implemented.md` and `supported-operations.md` no longer list role deletion and
  priority as gaps; D-59 supersedes D-34's priority and deletion rules.

Tests:
- `RolesOrderTest` (3, the resolver), `DashboardAuthorizationTest` (3): deleting a role reassigns its
  holders and emits `role.deleted`, priority changes the membership's role, the organization's own
  list, custom roles, multiple roles off;
- Playwright `e2e/authorization.spec.ts`;
- `bin/poc test`: pins 128 passed, 0 failed, 2 skipped; latest 127/0/2; Python 6/0/0.

---

## Step 6: Authentication settings (dashboard spec §6; implementation §4)

1. **Flow ownership** (UI-D7): create and repair the flow, toggle executions, and validate that at
   least one method stays enabled.
2. **Password**:
   - presets and custom rules mapped to the Keycloak policy string;
   - the `workos-zxcvbn` and `workos-pwned` policy providers, with a stub HIBP server in tests.
3. **Passkeys**: WebAuthn passwordless policy from the environment hostname; the
   `ext-workos-passkey-prompt` required action.
4. **Magic Auth** toggle.
5. **MFA** Off, Optional and Required, through `ext-workos-policy-check`.
6. **Domain and organization policy authenticators** (`ext-workos-policy-gate` and
   `ext-workos-policy-check`), and the theme attribute `workosAllowedMethods`.
7. **Providers**: Google, Microsoft, GitHub, Apple (migrate to the `apple` provider), GitLab,
   LinkedIn. The broker redirect URI is shown.
8. **Features**: sign-up, invitation expiry, localization, and the read-only Hosted UI card.
   (validated in step 0) Sign-up off is `_providerConfig.workos.signup.enabled=false` plus the new
   authenticator `ext-workos-signup-gate` in the `workos registration` flow; realm
   `registrationAllowed` stays `true` (implementation §4.6).
9. **UI**: the Methods, Providers and Features pages with every dialog of the dashboard spec.

**Tests**
- Unit: policy-string round trips for every preset and custom combination.
- Unit: zxcvbn thresholds.
- Unit: pwned fail-open and the k-anonymity request format (only a 5-character prefix leaves the
  server).
- Container: each method toggled off disappears from sign-in, and using it is refused by the check.
- Container: MFA Required enrols at the next sign-in; a passkey satisfies MFA.
- Container: an SSO-only domain policy redirects to the IdP; organization `guestSso` refuses a guest
  password sign-in with `sso_required`.
- Playwright: the example app signs in with password, Magic Auth and passkey (virtual
  authenticator) under the settings set through the UI.
- Container (validated in step 0): with sign-up off, an invited new address registers through the
  hosted invitation, and a visitor without an invitation gets `signup_disabled`.
- Regression: all existing acceptance suites, run with the default settings.

**Done (2026-12-01).** Built as above, with these differences (D-60):
- binding builds the flows (`stack/setup/setup.mjs` leaves them to the extension);
- the sign-up gate is an authenticator plus a form action that admits only the invited address;
- a method a domain policy does not allow is refused after use; Keycloak's theme still lists it until
  step 8's theme hides it;
- the browser-level tests are Playwright tests on env-c, because the extension's test image lacks the
  Phase Two authenticators the flow uses.

Built:
- **Extension:** `core/Flows` (UI-D7), `core/PasswordPolicies`, `core/Providers`, `core/SignInPolicies`;
  `auth/` (`SignupGateAuthenticatorFactory`, `SignupGateFormActionFactory`,
  `PolicyGateAuthenticatorFactory`, `PolicyCheckAuthenticatorFactory`,
  `PasskeyPromptRequiredActionFactory` with `workos-passkey-prompt.ftl`); `policy/`
  (`ZxcvbnPasswordPolicyProviderFactory`, `PwnedPasswordPolicyProviderFactory`);
  `resource/dashboard/DashboardAuthentication` (methods, password, passkeys, Magic Auth, flow repair,
  providers, sign-up, invitation expiry, MFA, localization). zxcvbn4j is shaded into the JAR.
- **SPA:** the Methods, Providers and Features pages with their dialogs (password presets and custom
  rules with the complexity buttons, passkeys with progressive enrolment, provider credentials with the
  redirect URI, Apple's fields, MFA modes, localization).

Tests:
- Unit: `PasswordPoliciesTest` (5: every preset and custom combination round-trips),
  `PasswordPolicyProvidersTest` (3: zxcvbn thresholds, the five-character prefix, fail-open);
- `DashboardAuthenticationTest` (5): the flows at bind and an idempotent repair, toggles with
  `at_least_one_method`, the policy string, write-only provider secrets, features;
- Playwright `e2e/authentication.spec.ts` (5): Magic Auth off and password off change the hosted
  sign-in; the passkey prompt registers a passkey (virtual authenticator) and a passkey sign-in passes
  MFA Required while a password user must enrol; a domain policy refuses a password; SSO-only sends
  the browser to the connection; sign-up off refuses a visitor (`signup_disabled`) and lets an invitee
  register;
- `bin/poc test` (after `bin/poc setup`, so the extension built every flow): pins 128 passed, 0 failed, 2 skipped; latest 127/0/2; Python 6/0/0.

---

## Step 7: Applications and API keys (dashboard spec §8–§9; implementation §7)

- **Applications**: CRUD (default protected), redirect URIs with a default, sign-out URIs with a
  default, initiate login URI, sign-up/invitation/reset URLs, per-application session settings
  (Keycloak client attributes read by the token issuer), and CORS origins.
- **Redirect matcher** (UI-D10) with the staging/production rules, plus the wildcards setting.
- **API keys**: list, create with expiry, edit expiry (Immediately = revoke), last used, created by,
  application, last four characters stored.
- **UI**: application pages, the API Keys page, and the Overview `.env` block.

**Tests**
- Unit: matcher tests, with the WorkOS documented examples and the attack cases of implementation
  §7.
- Container:
  - production refuses an `http` redirect;
  - staging accepts `http://localhost:3000/callback`;
  - a wildcard default is refused;
  - a wildcard URI is accepted in staging and refused in production (`wildcard_disabled`);
  - an expired key returns 401;
  - per-application access-token lifetime appears in `exp`;
  - (validated in step 0: the extension's issuer ignores client attributes today) the
    per-application maximum session ends the session, and a refresh after the inactivity timeout
    fails (new `WOS_SESSION.LAST_REFRESHED_AT`).
- Regression: `bin/poc test` on both SDK sets and `bin/poc python`.

**Done (2026-12-01).** Built as above, with these differences (D-61):
- CORS origins are exact (no wildcards);
- the sign-up URL is stored and shown, not used by the hosted bridge;
- the default application is pinned when the dashboard creates another.

Built:
- **Extension:** `util/RedirectRules` (UI-D10), `core/Applications`, defaults, wildcards and the
  application's own pages in `core/Clients`, client lifetimes in `core/Tokens` and `core/Sessions` with
  the inactivity timeout, API key expiry, last use, creator and application in `core/ApiKeys`;
  `resource/dashboard/DashboardApplications`, `DashboardApiKeys`, `GET /dashboard/overview`; changelog
  `jpa-changelog-workos-20261204.xml`.
- **SPA:** Applications list and detail (Details with the `.env` block, Redirects with the URI list
  dialogs and page URLs, Sessions with durations and CORS, API keys), the API Keys page (create with
  expiry, shown once, edit expiration with Immediately), and the Overview's `.env` block and counts.

Tests:
- `RedirectRulesTest` (4): schemes, wildcard rules, WorkOS's documented matches, attacks;
- `DashboardApplicationsTest` (4): production refuses `http` and wildcards, staging accepts both and
  a wildcard matches at sign-in (and stops matching in production), a wildcard default is refused,
  the access-token lifetime in `exp`, the maximum session, a refresh after the inactivity timeout
  fails, an expired key is 401;
- Playwright `e2e/applications.spec.ts`;
- `bin/poc test` (both SDK sets and Python): pins 128 passed, 0 failed, 2 skipped; latest 127/0/2; Python 6/0/0.

---

## Step 8: Branding (dashboard spec §10; implementation §6)

- **Asset store**: table, upload endpoint with limits and SVG sanitising, and serving endpoint.
- **Login theme** (owner decision 2026-12-01, implementation §6):
  - copy Auth.it's Keycloakify theme (`auth.it/apps/keycloak-theme`, `libs/branding-theme`) into a
    new pnpm module `login-theme/`, with keycloakify pinned at 11.11.3 and Auth.it's
    `patches/keycloakify@11.11.3.patch`, which lets only `_providerConfig.branding.login` through
    `realm.attributes`;
  - rename the theme `twerkos`, add the missing fields (`appearance`, `logoDisplay`,
    `logoIconLight/Dark`, `termsUrl`, `privacyUrl`, `customCss`, `data-element` hooks);
  - build it into a provider JAR with the extension, and set it as `loginTheme` in the environment
    call.
- **Branding settings**: the `branding` group reads and writes `_providerConfig.branding.login` (JSON,
  validated field by field). It also writes the derived keys the admin portal and wizard read
  (`_providerConfig.assets.theme.v2.*`, `_providerConfig.assets.{logo,favicon,appicon}.url`,
  `_providerConfig.wizard.appName`) and the realm `displayName`.
- **Email branding**: as in Auth.it:
  - copy `EmailAttribute` (`AttributesBuilderProvider`: `branding` in every template) and
    `EmailAttachment` (`MessageBuilderProvider`: CID logo);
  - run Phase Two's `freemarker-plus-mustache` template provider (through the extension's subclass
    with the email toggles) and the `ext-email-override` sender;
  - change the stack's `--spi-email-template-provider` and the extension's three `workos-*`
    templates to use `branding`.
- **UI**: the overview page and the full-screen editor with the mock preview of five pages and the
  email preview; Copy from environment; Reset.

**Tests**
- Unit: asset limits and SVG sanitising (scripts and external references removed).
- Playwright: change the colours and logo in the editor, save, then open the example app's sign-in
  and compare computed styles. Switch to dark mode and compare.
- Snapshot: email HTML contains the logo CID and the display name.
- Container (validated in step 0): the sign-in page's `kcContext.realm.attributes` holds exactly
  `_providerConfig.branding.login`, and another realm attribute set for the test is absent from the
  page source. This guards the Keycloakify patch across upgrades.

**Done (2026-12-01).** Built as above, with these differences (D-62):
- images are URLs of the environment's asset store, including the email logo;
- the inline logo goes in a `multipart/related` part with the HTML;
- Copy from environment does not copy images; Reset keeps the sign-up flag;
- the display name is still the realm display name, which also named the environment
  (needs-owner §10). Since D-63 the environment has its own name,
  `_providerConfig.workos.environment-name`.

Built:
- **Extension:** `core/Assets` and `util/SvgSanitizer` with `GET /realms/<realm>/workos/assets/{id}`;
  `core/Branding` (validation, derived keys, theme selection, Reset); `email/` (`EmailAttribute`,
  `EmailAttachment` copied from Auth.it, `WorkOSEmailTemplateProviderFactory`);
  `resource/dashboard/DashboardBranding` (branding, uploads, email preview); the three `workos-*`
  HTML templates branded; changelog `jpa-changelog-workos-20261205.xml`.
- **login-theme/:** Auth.it's theme and Keycloakify patch, named `twerkos`, with the added fields
  and `data-element` hooks (`login-theme/README.md`); built by `bin/poc up` and `bin/poc ui`.
- **SPA:** the Branding page (preview and values) and the full-screen editor (Global styles, Page
  settings, Custom CSS; five page previews in light and dark; email preview; Copy from environment;
  Reset; Undo all).
- **Tests:** `AssetsTest`, `DashboardBrandingTest` (uploads, validation, derived keys, Reset,
  permissions, and the sign-in page's attributes), `e2e/branding.spec.ts` (editor → hosted sign-in in
  light and dark, email preview, real email with the inline logo).

---

## Step 9: Emails, Events, Webhooks, Admin Portal settings, Domains (dashboard spec §11–§14)

- **Emails**: configuration toggles (mailer and template-provider wrapper), the SMTP provider card,
  and the test email.
- **Events**: filters, detail pane, export.
- **Webhooks**: endpoint CRUD, deliveries list and detail, resend, test events from captured
  samples, disable/enable, secret reveal (audited), delete with confirm.
- **Admin Portal settings**: logo redirect and success URLs stored and shown. (validated in step 0)
  The portal 0.66 and wizard 0.63 accept no return or success URL, so they are not applied until the
  owner decides (needs-owner).
- **Domains**: the read-only page.
- **SSO connection page** (implementation §5.7): read view, rename, enable/disable, delete, Edit
  configuration, and Configure manually opening idp-wizard at
  `/realms/{realm}/wizard/wizard/{providerId}/{protocol}?org_id={phaseTwoOrgUuid}`, the target of
  `Portal.launch` (validated in step 0).

**Tests**
- Container: an email toggle off means no mail in Mailpit and the WorkOS event still emitted.
- Container: test event delivery is marked test; resend creates a new delivery; secret reveal is in
  the admin events.
- Playwright: create an endpoint pointing at the existing outbound observer, send a test event, and
  see "Delivered" with the response; disable the endpoint and see no delivery.
- Playwright: Configure manually opens the wizard; after completing the stand-in corporate IdP
  setup, the connection shows Active.

**Done (2026-12-01).** Built as above, with these differences (D-64):
- the Emails → Events log is P2 and not shown; Emails opens on Providers;
- an email switched off is decided when it is asked for, not when the background send runs;
- deliveries are kept 30 days (was 7) for the delivery log; the event log keeps its 30 days, not the
  spec's 90 (the WorkOS API's own retention);
- test-event samples are captured payloads where a capture exists (12 of 45 types) and synthesized in
  the same shapes for the rest, with fresh IDs;
- Edit configuration reads metadata and discovery documents with Keycloak's importer; `http` is accepted
  in staging only;
- the connection page has no Sessions tab (P2), and the organization page lists disabled connections.

Built:
- **Extension:** `core/Connections`, `core/DeveloperSettings`, event search and export in `core/Events`,
  deliveries, resend, test events and the secret reveal in `core/Webhooks`, the wizard deep link in
  `core/Portal` (`WOS_PORTAL_LINK.PROVIDER`/`PROTOCOL`); `resource/dashboard/DashboardEvents`,
  `DashboardWebhooks`, `DashboardConnections`, `DashboardEmails`, `DashboardAdminPortal`, the `domains`
  route; changelog `jpa-changelog-workos-20261206.xml`; `workos/webhook-samples.json`
  (`tools/webhook-samples.py`).
- **SPA:** Emails (Providers with the SMTP dialog and Send test email, Configuration with the toggles),
  Events (search, event types, date range, export, master–detail, the event page), Webhooks (list,
  Create endpoint with the event tree, the endpoint page with Send Test Event, Update, Disable, Delete,
  the secret reveal, and the deliveries with filters, Live/Test, detail and Resend), Admin Portal ("Not
  yet used"), Domains, the SSO connection page and Configure manually on the organization's Features
  tab.

Tests:
- `DashboardDeveloperTest` (9): an email switched off sends nothing and its event is emitted, the test
  email and SMTP validation, test events marked test with the receiver's answer, Live/Test, resend,
  the audited reveal, a disabled endpoint, delete; event filters, paging and export; the connection
  page (OIDC discovery through Keycloak's importer, PKCE, rename, disable/enable events, delete), a
  SAML connection by hand with the certificate expiry, Configure manually's wizard deep link; Admin
  Portal validation and Domains; a Support Viewer refused on every write route;
- Vitest `webhooks.test.ts` (4);
- Playwright `e2e/developer.spec.ts` (3): a test event Delivered with HTTP 200 at a receiver, a
  disabled endpoint receives nothing; Configure manually through idp-wizard against the corp IdP, the
  connection Active; emails, Admin Portal and Domains.

---

## Step 10: Team settings and the Activity Log (dashboard spec §15; implementation §9.4, §10)

- **Team**: members list, invite (master user with `executeActionsEmail`), change role, reset MFA,
  revoke access (type the email), and last-Admin protection.
- **Activity log**: admin events from master and the environments, with the mapping table to
  WorkOS-style action names.
- **Environment creation** (Admin): create the realm, the environment record, the flow and the
  roles, with admin events enabled.

**Tests**
- Container: removing the last Admin is refused.
- Playwright: invite a member (mail in Mailpit), accept, sign in as Support Viewer, and confirm the
  member is read-only.
- The activity log lists the actions taken in the earlier steps' tests with the mapped names.

**Done (2026-12-01).** Built as above, with these differences (D-65):
- team routes are a sub-resource of the admin realm's `workos/team` (members, settings, activity);
  `environments` gains `POST`;
- the last-Admin rule counts Admins who have accepted their invitation;
- revoking access removes the team role and ends the member's sessions (the user is deleted only
  when the invitation was never accepted);
- Admin also gets master `view-events` and `view-realm` (the Activity Log reads master's admin
  events), binding turns on admin events with details (90 days) on the environment and on master;
- the team name and the support email are saved with master `manage-users`; the support email goes
  to every environment the caller manages;
- an Account page shows the profile and links to Keycloak's account console for the password and
  MFA (dashboard spec §15 Account), which the admin UI does not reimplement;
- the stack's master realm sends mail through Mailpit (`stack/setup/setup.mjs`).

Built:
- **Extension:** `core/Team` (members, invite with Keycloak's execute-actions email, resend, role,
  MFA reset, revoke, last Admin), `core/Activity` (admin events of master and the environments the
  caller may view; `enable` for admin events), `core/Environments` (realm creation through Keycloak's
  `RealmManager`, then binding); `resource/dashboard/DashboardTeam`; `POST environments` in
  `WorkOSAdminResource`; `TeamRepresentation` gains the caller's role and permissions.
- **SPA:** Team settings (Settings, Members with Invite, Change role, Reset MFA, Resend, Revoke
  access, the Activity Log with the action-name table `pages/team/activity.ts`, filters, detail and
  export), Account, and Create environment in the environment switcher.

Tests:
- `DashboardTeamTest` (5): invitations by email, the last Admin, resend, role change, reset MFA,
  revoke (the token stops working); a Support Viewer reads and cannot write; the Activity Log names
  the actor and environment and hides realms whose events the caller cannot view; an Admin creates
  an environment (admin events on, the creator can work in it, 409 and 422); team settings;
- Vitest `activity.test.ts` (3);
- Playwright `e2e/team.spec.ts` (3): an invited Support Viewer accepts by email (Mailpit), signs in
  and has no write control, is revoked; the Activity Log shows `user.created_organization` with the
  actor and source; an Admin creates an environment.

---

## Step 11 (P2): the rest of the in-scope list

Each item is built after P1 is accepted, with its own tests:
- user impersonation;
- JWT templates (editor and token issuer);
- the real-theme branding preview;
- Split layout;
- last-used badge;
- SSO sign-in consent;
- attribute mapping editing;
- groups → roles mapping, with keycloak-orgs' `oidc-advanced-org-role-idp-mapper` and
  `saml-advanced-org-role-idp-mapper` managed by the dashboard API, which also emits the
  membership event the mappers do not (validated in step 0);
- SSO sessions tab;
- the Emails → Events log;
- Analytics (from Keycloak login events);
- IdP Attributes page;
- Test SSO page (using the stand-in corporate IdP as the Test Provider);
- Search;
- the other OAuth providers (Intuit, Salesforce, Slack, Vercel, Xero).

**Partly done (2026-12-01).** Built, each with its own tests (D-66):
- **user impersonation**: the setting, the Admin role's `impersonation` grant, Impersonate user on
  the user page; a one-time link on the environment host leaves a 5-minute cookie and opens the
  default application's Initiate login URI; the next authorize gets a code at once; the 60-minute
  session carries the impersonator (`act` claim, `impersonator` in the authenticate response, the
  Impersonated marker in the user's sessions);
- **JWT templates**: `util/JwtTemplate` (a Liquid subset), applied by the token issuer, reserved claims
  protected; the editor with variables and a preview;
- **attribute mapping editing** through the identity provider's attribute-importer mappers (SAML
  `idpId` as NameID or an attribute; OIDC `sub` fixed);
- **the SSO connection's Sessions tab**: sign-ins through the connection, and failed ones with the
  error explained when the environment stores Keycloak events;
- **Emails → Events**: `WOS_EMAIL_LOG` (submitted, failed, not_sent), 30 days;
- **Analytics**: active, new and returning users per day or week and the active organizations, from
  the application sessions;
- **Search** in the top bar: users, organizations and connections by name, email or ID;
- **the other OAuth providers**: Intuit, Salesforce, Slack, Vercel and Xero as templates on
  Keycloak's OIDC provider, with endpoints from their discovery documents; `provider=<Name>OAuth`
  (GitLab and LinkedIn too) routes through the provider table.

Not built in this pass, in list order:
- **the real-theme branding preview**, **Split layout** and **the last-used badge**: changes to the
  `login-theme` (a rendering endpoint that substitutes a draft for the realm attribute, a second
  layout, and a cookie plus a badge) that were not reached;
- **SSO sign-in consent**: a new post-broker authenticator with its own page in the theme;
- **groups → roles mapping**: the keycloak-orgs mappers plus the post-broker step that applies role
  priority and emits `organization_membership.updated`, which changes every environment's sign-in
  flow;
- **IdP Attributes** and **Test SSO**: need decisions not in the specs (`docs/needs-owner.md` §11 and
  §12).

Tests: `DashboardP2Test` (7: JWT template, providers, email log, analytics, search, attribute
mapping, impersonation), `JwtTemplateTest` (3), `SupportViewerWritesTest` (now 84 write routes; the
JWT preview is a read), extension suite 116/0/0; Vitest 22; Playwright `e2e/p2.spec.ts` (3) and the
full e2e suite; `bin/poc test`: pins 128/0/2, latest 128/0/2, Python 6/0/0 (after removing webhook
endpoints a review test had left behind, needs-owner §13).

---

## Acceptance for the admin UI as a whole (P1)

1. A team member signs in to `https://kc.localhost:8443/realms/master/twerkos/`, picks
   env-a, and can do every P1 task of the dashboard spec without opening the Keycloak admin
   console.
2. Every change made in the UI takes effect in the unchanged example apps (sign-in methods, policy,
   branding, redirects, sessions, roles), shown by the Playwright suites of steps 3 to 9.
3. The existing acceptance suites pass on both SDK sets and on Python, with the default settings.
4. A Support Viewer can read and cannot write, enforced server-side (container tests for each write
   route).
5. Each "Differs from WorkOS" line of the implementation spec is either in the UI's help text or in
   `docs/admin-ui/differences.md`, written at the end.
6. Public-repository hygiene holds:
   - no owner names, home paths, tenant IDs or WorkOS environment IDs in tracked files;
   - no WorkOS logos or assets in the SPA.

**Result (2026-12-01, after step 10).** Every criterion passes:

| # | Criterion | Result | Evidence |
|---|---|---|---|
| 1 | Every P1 task without Keycloak's admin console | PASS | The P1 pages of dashboard spec §3–§15 are built (steps 3 to 10). Two things stay in Keycloak's own consoles by design and say so in the UI: the dashboard's own SSO and required MFA (Team settings → Authentication) and a team member's own password and MFA (Account, Keycloak's account console, not the admin console). Playwright `shell.spec.ts` opens every P1 route. |
| 2 | UI changes take effect in the unchanged example apps | PASS | Playwright: `authentication.spec.ts` (methods, MFA, passkeys, domain policy, sign-up), `branding.spec.ts` (hosted sign-in in light and dark, email), `applications.spec.ts` (redirects, sessions), `authorization.spec.ts` (roles), `users.spec.ts` (session revoke), `organizations.spec.ts`, `developer.spec.ts` (webhooks, SSO wizard). |
| 3 | The acceptance suites pass on both SDK sets and Python, default settings | PASS | After step 10: pins 128/0/2, latest 128/0/2, Python 6/0/0 (the two skips are the owner's own sign-ins). |
| 4 | A Support Viewer reads and cannot write, server-side | PASS | `SupportViewerWritesTest` sends every write route of `dashboard.yaml` (83 routes, unknown IDs) as a Support Viewer: all 403, so each checks its permission before any lookup. The one POST that writes nothing (the email preview) is a read. Each step's container tests also check its reads. |
| 5 | Every "Differs from WorkOS" line is in the UI or in `differences.md` | PASS | [differences.md](differences.md): 12 not shown in the UI, 12 shown (with where), and the departures decided while building. |
| 6 | Public-repository hygiene | PASS | No owner names, home paths, tenant IDs or WorkOS environment IDs in tracked files (`git grep`; the conformance evidence a run writes is restored after it); the SPA has no image assets of its own besides its mark (`Logo.tsx`), and none of WorkOS's. |

The owner's go-ahead for step 11 was given with the request that built steps 9 and 10.

