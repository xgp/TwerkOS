# Admin UI: step 0 validation

The eleven checks of [build-plan.md](build-plan.md) step 0, run on the local stack (Keycloak 26.8.2,
the Phase Two providers of `quay.io/phasetwo/phasetwo-keycloak:26.8.2`, keycloak-orgs 0.197, this
repository's extension) on 2026-12-01, after `bin/poc up && bin/poc setup`.

**How to read it.** Each check names the spec sections it supports ("impl" is
[keycloak-implementation-spec.md](keycloak-implementation-spec.md), "dash" is
[workos-dashboard-spec.md](workos-dashboard-spec.md)), what was run, the result, the facts
observed, and the consequence. Corrections made to the specs are marked "(validated in step 0)"
there.

**Evidence.** The scripts and their outputs are in the untracked `local/step0/`:
`checkNN-*.mjs|sh` and `out-checkNN*.txt`, screenshots in `local/step0/shots/`. Each script restores
what it changes. JARs were read from the image (`docker create` + `docker cp`) and decompiled with
CFR 0.152 into `local/step0/src/`; file references below are to the JAR contents.

**Versions read.** keycloak-themes 0.94, phasetwo-admin-portal 0.66, phasetwo-idp-wizard 0.63,
keycloak-magic-link 0.94, keycloak-orgs 0.197. The sibling sources in bridge-extensions are older
(themes 0.91-SNAPSHOT, portal 0.64-SNAPSHOT, wizard 0.58-SNAPSHOT), so the JARs are the authority;
the wizard source was used only to read route names, which the 0.63 bundle was checked to contain.

## Summary

| # | Check | Result | In one line |
|---|---|---|---|
| 1 | Cross-realm admin from master | PASS | A master composite of `env-a-realm` roles reads env-a and nothing else; writes are 403. Reads of the extension's operator API are allowed (view-realm), as its README says. |
| 2 | Static SPA from a realm resource in master | PASS | The prototype serves files, falls back to `index.html`, and 404s outside master. Keycloak overwrites the response's CSP unless the provider calls `SecurityHeadersProvider.options().skipHeaders()`. |
| 3 | Phase Two attributes theme | PARTIAL → replaced | Phase Two's keys (`_providerConfig.assets.theme.v2.*`) style only the colours of `phasetwo-ui`, and nothing in `attributes-v2`. On owner review, branding follows Auth.it instead: its Keycloakify theme with `_providerConfig.branding.login`, verified on the stack (§3, owner review). |
| 4 | Admin portal and idp-wizard | PARTIAL | Portal reads logo, favicon, v2 tokens and portal colours; wizard reads logo, display name and app name. Deep link `…/wizard/wizard/{providerId}/{protocol}?org_id=`. No return or success URL is honoured by either. |
| 5 | keycloak-orgs | PASS | `oidc-advanced-org-role-idp-mapper`, `saml-advanced-org-role-idp-mapper` and `oidc-hardcoded-org-role-idp-mapper` grant org roles at broker sign-in; the membership shows the role, but no WorkOS event says so. Admin endpoints need `view-organizations`/`manage-organizations` on `<realm>-realm` and accept a master admin. |
| 6 | Invite-only registration | FAIL | With `registrationAllowed=false` the hosted invitation ends on "We are sorry... Registration not allowed". |
| 7 | Invitation side effects | PASS (difference stands) | Nothing but the invitation and its Phase Two mirror row is created at send time: D-31, unchanged. |
| 8 | Flow toggles | PARTIAL | With `auth-password-form` DISABLED, sign-in goes from the email step to the emailed code. The passkey path was not exercised: Keycloak lists a passkey only for users who have one, toggle or not. |
| 9 | Per-client session settings | PARTIAL | Keycloak's own token endpoint honours `access.token.lifespan` and the client session attributes; the extension's issuer ignores them (realm settings only, no idle timeout). |
| 10 | Emails per hosted flow | PASS | Seven templates from three senders; see the table. The stack uses the FreeMarker template provider, so Phase Two's Mustache email theme is not active. |
| 11 | Broker redirect URI on the environment host | PASS | `/realms/{realm}/broker/{alias}/endpoint` reaches Keycloak on the environment host; the SAML descriptor advertises it. |

Regression after the checks and the restore: see [the last section](#regression).

---

## 1. Cross-realm admin from master

**Supports** impl UI-D2, UI-D3, §2.2; build plan step 1.

**Ran** `local/step0/check01-cross-realm.mjs`, then `check01b-followups.mjs` (which also deletes the
user and role). A master role `dashboard-support-viewer`, composite of the `env-a-realm` client roles
`view-users`, `view-realm`, `view-events`, assigned to a new master user; token by password grant on
`admin-cli`; calls on the direct port.

**Result: PASS.**

| Call | Status |
|---|---|
| `GET /admin/realms/env-a/users` | 200 |
| `PUT /admin/realms/env-a/users/{id}` | 403 `{"error":"HTTP 403 Forbidden"}` |
| `GET /admin/realms/env-a/workos/config` | **200** |
| `PUT /admin/realms/env-a/workos/config` | 403 |
| `GET /admin/realms/env-a/workos/environment` | 200 |
| `GET /admin/realms/env-b/users` (no env-b roles) | 403 |
| `GET /admin/realms/master/users` | 403 |
| `GET /admin/realms` | 200, lists `env-a` only |

- The token has no `resource_access` claim; Keycloak evaluates the composite at request time. A role
  change applies to the next request, not the next token.
- The plan expected 403 on `GET …/workos/config`. The operator API grants reads to `view-realm`
  (extension README), which the Support Viewer has. That matches impl §2.2 (settings: read
  `requireViewRealm`). The plan's expectation was wrong, not the server.
- `GET /admin/realms` filters to the realms the caller can see, which is what the environment
  switcher needs.

**Consequence.** Spec holds. Build plan step 0 item 1 corrected: the 403 is expected on the `PUT`.

## 2. Static SPA from a realm resource in master

**Supports** impl UI-D1, §1; build plan step 1 (`dashboard/` module).

**Read** the skill's `references/web-apps.md` and the portal's `PortalResourceProvider` (0.66):
- a catch-all `@GET @Path("{path:.+}")` router (regex `@Path`s are unreliable under RESTEasy
  Reactive);
- static prefixes (`asset-manifest|logo|manifest|static|locales|favicon|assets`) read with
  `Theme.getResourceAsStream` from theme `theme/portal/login/resources/…`;
- everything else rendered as the FreeMarker template `portal.ftl`, through reflection into
  `FreeMarkerLoginFormsProvider.processTemplate` so that an `environment` JSON string can be
  injected.

**Ran** a throwaway provider, `local/step0/spa-proto/` (one class, about 40 lines, AutoService). It
was copied into the running container, tested with `local/step0/check02-spa.sh` and
`check02-browser.mjs`, then removed, and Keycloak restarted. Theme `twerkos` (type `login`) holds
`resources/index.html` and `resources/assets/app.js`. `index.html` is served as a plain resource, so
there is no reflection.

**Result: PASS**, with two findings.

| Request on `https://kc.localhost:8443` | Status |
|---|---|
| `/realms/master/twerkos/` and `/realms/master/twerkos` | 200 `text/html` |
| `/realms/master/twerkos/organizations/org_123/users` | 200, the shell (SPA fallback); in Chrome the module script runs and reads the route |
| `/realms/master/twerkos/assets/app.js` | 200 `text/javascript` |
| `/realms/master/twerkos/assets/missing.js` | 404 |
| `/realms/master/twerkos/assets/..%2f..%2ftheme.properties` | 404 |
| `/realms/env-a/twerkos/` | 404 (master only) |

1. **Keycloak replaces the CSP.** The response's `Content-Security-Policy` came back as the realm's
   default `frame-src 'self'; frame-ancestors 'self'; object-src 'none';`.
   `DefaultSecurityHeadersProvider.addHtmlHeaders` writes every realm browser-security header with
   `putSingle`. Calling `session.getProvider(SecurityHeadersProvider.class).options().skipHeaders()`
   in the provider made the planned CSP arrive intact. With `skipHeaders()` the provider must set
   every header itself: `Strict-Transport-Security`, `X-Frame-Options` and `X-Robots-Tag`, as well as
   the three of the plan.
2. **The admin UI answers on every hostname.** `https://env-a.localhost:8443/realms/master/twerkos/`
   returned 200. So do `/admin/master/console/` (200) and the master realm's endpoints, because
   Caddy proxies each environment host to the whole server. This is not new, but it now exposes the
   admin UI on customer-facing hostnames. Owner question in `needs-owner.md`.

- JDK 23+ no longer runs annotation processors found on the class path. The prototype needed
  `<proc>full</proc>` for AutoService. The extension's POM already lists
  `annotationProcessorPaths`; the new module must too.
- The environment the SPA needs (realm, base URL, auth server URL) can be served as JSON from the
  same provider (`/realms/master/twerkos/env.json`). The portal's reflection into a private
  FreeMarker method is then unnecessary.

**Consequence.** Impl UI-D1 and build plan step 1 corrected: shell as a static theme resource, no
FreeMarker or reflection; `skipHeaders()` plus the full header set; `annotationProcessorPaths`. The
admin-host question is in `needs-owner.md`.

## 3. Phase Two attributes theme

**Supports** impl UI-D9, §6; dash §10.

**Read** `LoginThemeCss`, `AssetsResourceProvider` and `theme/attributes-v2/login/template.ftl`
(keycloak-themes 0.94), and the `phasetwo-ui` login theme in the same JAR.

**Ran** `local/step0/check03-theme.mjs` and `check03b-diagnose.mjs`. They set the attributes on env-a
and screenshot the hosted sign-in under `loginTheme` `attributes-v2` and `phasetwo-ui`, in light and
dark (Playwright `colorScheme`), reading computed styles. Screenshots:
`shots/check03-{attributes-v2,phasetwo-ui}-{light,dark}.png`.

**Attribute keys (exact).**

| Purpose | Realm attribute | Served as |
|---|---|---|
| Colour tokens, light | `_providerConfig.assets.theme.v2.<token>`; tokens `background`, `foreground`, `primary`, `primaryForeground`, `secondary`, `secondaryForeground`, `muted`, `mutedForeground`, `border`; derived when unset: `card`, `cardForeground`, `accent` (from `muted`), `accentForeground`, `input`, `ring` (from `primary`) | `--background`, `--primary`, … under `:root` in `GET /realms/{realm}/assets/css/login.css` |
| Colour tokens, dark | the same key with `dark` + capitalised token, e.g. `_providerConfig.assets.theme.v2.darkBackground`, `…darkPrimary` | the same variables under `.dark`; `primary` and `secondary` fall back to the light value, foregrounds get automatic contrast |
| Radius | `_providerConfig.assets.theme.v2.radius` (a length: `0`, `px`, `rem`, `em`) | `--radius` |
| Font | `_providerConfig.assets.theme.v2.fontFamily` | `--font-sans` |
| Logo, favicon, app icon | `_providerConfig.assets.logo.url`, `…favicon.url`, `…appicon.url` (URLs) | 303 from `/realms/{realm}/assets/img/{logo,favicon,appicon}`; default: the theme's `img/default-*.svg` |
| Custom CSS | `_providerConfig.assets.login.css` | appended to `login.css` |
| Legacy colours | `_providerConfig.assets.login.{primaryColor,secondaryColor,backgroundColor}[-dark]` | PatternFly `--pf-v5-*` variables |

Values are validated: colours must be hex, a keyword, or a CSS colour function; anything else is
dropped.

**Observed.**

| | attributes-v2 | phasetwo-ui |
|---|---|---|
| Loads `assets/css/login.css` | yes (`<link>`) | yes (added by script, id `dynamic-realm-css`) |
| `background`/`primary` tokens | **no effect**: its CSS uses only `--pf-v5-global-*` (legacy keys) | applied: page `#fef3c7`, button `#e11d48`; dark `#1c1917` / `#f59e0b` |
| Dark mode | class `pf-v5-theme-dark`; the generated `.dark {}` block never matches | class `dark` on `<html>`, from `prefers-color-scheme`; a toggle button is shown |
| `radius`, `fontFamily` | no effect | `--radius: 1rem` and `--font-sans` are set on `:root` but **not consumed**; buttons keep `rounded-md` (6px), body keeps "Inter var" |
| Logo / favicon | logo as a CSS background behind the display name; favicon link | `<img>` of `assets/img/logo` in the side panel; favicon link |
| Custom CSS | applied (`#kc-page-title` exists) | applied, but its DOM differs: no `#kc-page-title`; ids `kc-form-login`, `username`, `kc-registration`, `kc-social-providers` |
| Layout | single card | split: form on a `primary` panel, logo on the right (screenshot) |
| Appearance setting (light/dark/system) | none | none: follows the OS, with a user toggle |
| Logo display options | none | none |

phasetwo-ui also lists every enabled identity provider of the realm as a button, including the
organization IdPs (Globex SSO, Initech SSO). The policy gate (impl §4.4) and the theme attribute
`workosAllowedMethods` will need to hide those too.

**Result: PARTIAL.** The keys are pinned, but the spec named the wrong theme and prefix, and three
WorkOS controls (radius, font, appearance) have no working attribute in either theme.

**Consequence (first pass).** Impl UI-D9 and §6 were corrected to `phasetwo-ui` with CSS overlays.
The owner review below superseded that.

### Owner review: Auth.it's theme (2026-12-01)

The owner asked whether the spec should instead use the theme Auth.it's theme builder drove. **Read**:
- `auth.it/apps/keycloak-theme` (Keycloakify 11, theme `authit-keycloakify`, version 1.0.47);
- its `src/login/theme.tsx`;
- `authit-extensions` `BrandingResource`, `EmailAttribute` and `EmailAttachment`;
- `auth.it/patches/keycloakify@11.11.3.patch`.

**Ran** `local/step0/check03c-authit-theme.mjs` with two built JARs (`THEME=…`), each on env-a and
then removed:

| JAR | `kcContext.realm.attributes` | Branding applied |
|---|---|---|
| `auth.it/apps/keycloak-theme/dist_keycloak` (theme `authit-keycloak-theme`, built 2025-12-06, before the patch) | `null` | no: theme defaults (button `#0284c7`, radius 4px) |
| `authit-extensions/libs` (theme `authit-keycloakify`, 2025-12-12, built with the patch) | one key | yes: light page `#fef3c7`, button `#e11d48`, radius 16px; dark `#1c1917` / `#f59e0b`; serif fonts, green links, 24px card radius (`shots/check03c-authit-keycloakify-light.png`) |

**Facts.**
- Branding is one realm attribute, `_providerConfig.branding.login`, holding JSON with WorkOS-shaped
  fields:
  - colours, light and dark: `pageBackground`, `containerBackground`, `textColor`,
    `buttonBackground`, `buttonText`, `links`;
  - `borderRadius`, `containerBorderRadius`, `titleFont`, `textFont`;
  - logo, favicon and background image, light and dark.
- Keycloakify's generated template normally drops `realm.attributes` from the page. Auth.it's pnpm
  patch of keycloakify 11.11.3 lets that one key through and no other: a probe attribute set
  beside it did not appear in the page source.
- The theme listed only the social provider (Google), not the organization IdPs.
- Missing WorkOS controls: preferred appearance (Auth.it follows the OS), logo display, logo icon,
  layout, legal links, custom CSS.
- Emails: Auth.it ran Phase Two's `freemarker-plus-mustache` template provider and its
  `ext-email-override` sender. Its `EmailAttribute` (an `AttributesBuilderProvider`, called for every
  template) adds `branding`; its `EmailAttachment` (a `MessageBuilderProvider`) attaches the logo
  inline.

**Consequence (owner decision, 2026-12-01: "copy how we did it in Auth.it").** Impl UI-D9, §6, §8
and build plan step 8 rewritten:
- the theme and the patch are copied into a new `login-theme/` module, renamed `twerkos`;
- the missing controls are added there;
- the dashboard writes `_providerConfig.branding.login`, plus the derived Phase Two keys the
  portal and wizard read;
- emails use Auth.it's two providers.

Owner question 9.5 (radius and font in phasetwo-ui) is withdrawn.

## 4. Admin portal and idp-wizard

**Supports** impl §5.7, §5.8, §3 (`admin_portal`), §6.2; dash §4.10, §13.

**Read** `PortalResourceProvider`, `PortalEnvironment`, `PortalFeatures` (portal 0.66);
`WizardResourceProvider`, `WizardResourceProviderFactory`, `WizardConfig` (wizard 0.63); the
wizard-v2 route files and the 0.63 bundle. **Ran** `local/step0/check04-portal-wizard.mjs`:
attributes on env-a, `POST /portal/generate_link` for `sso` and `domain_verification` with
`return_url` and `success_url`, the links followed in Chrome, and wizard deep links in the signed-in
session. Screenshots: `shots/check04-*.png`.

**Branding read.**

| | Portal (`/realms/{realm}/portal/`, server-side `environment` JSON) | Wizard (`/realms/{realm}/wizard/config.json`) |
|---|---|---|
| Logo / favicon / app icon | `_providerConfig.assets.{logo,favicon,appicon}.url` | `_providerConfig.assets.logo.url` |
| Name | realm `displayName` | realm `displayName`; `_providerConfig.wizard.appName` (shown as the title) |
| Colours | every `_providerConfig.assets.theme.v2.*` key, passed as `styles.v2`, **applied** (background, primary, radius and font all visible, `shots/check04-portal-domain_verification.png`); legacy `_providerConfig.assets.portal.primaryColor{100…900}`, `secondaryColor{800,900}`, `css` | none (Phase Two default palette) |
| Feature flags | `_providerConfig.portal.<feature>` (`orgDomainsEnabled`, `orgSsoEnabled`, …) | `_providerConfig.wizard.{apiMode,enableGroupMapping,enableLdap,enableDashboard,emailAsUsername,trustEmail,usernameMapperImport}` |

**Deep link (wizard v2, the default; `_providerConfig.wizard.version` selects v1).** Base
`/realms/{realm}/wizard/` (`<base href>` in `wizard-v2.ftl`); routes `/wizard/$providerId` (protocol
picker) and `/wizard/$providerId/$protocol`; search parameter `org_id` (the **Phase Two
organization UUID**, not the WorkOS `org_…` ID).

| URL (signed in through an `sso` portal link) | Shows |
|---|---|
| `/realms/env-a/wizard/wizard/okta` | Okta protocol picker |
| `/realms/env-a/wizard/wizard/okta/saml` | "Pick an organization" |
| `/realms/env-a/wizard/wizard/okta/saml?org_id={uuid}` | the Okta SAML steps, 1 to 6 (`shots/check04-wizard-deeplink-okta-saml.png`) |
| `/realms/env-a/wizard/wizard/nope/saml` | redirected to the provider list |

Provider IDs are those of the wizard's `data/providers` (e.g. `entraid`, `okta`, `google`, `auth0`,
`adfs`, `pingfederate`, `onelogin`, `jumpcloud`, `saml`, `openid`), each with its protocols.

**Return and success URLs.**
- Neither SPA reads a return, redirect or success URL: none of `returnUrl`, `return_url`,
  `success_url` occurs in either bundle.
- The wizard ends on "Setup is complete — you can close this window."
- The extension stores `return_url` and `success_url` on the portal link (`WosPortalLinkEntity`) but
  does not use them; `Portal.launch` always targets `/wizard/` or
  `/portal/organizations/{id}/domains`.
- In the run, neither page showed either URL.

**Result: PARTIAL.** Branding and the deep link are pinned. Return and success URLs are not
supported anywhere.

**Consequence.** Impl §5.7, §5.8, §6.2 and the `admin_portal` group corrected:
- the setup call builds the target `…/wizard/wizard/{providerId}/{protocol}?org_id={uuid}` in
  `Portal.launch`;
- portal branding needs no extra attributes;
- success and logo-redirect URLs are kept and shown, but are *Differs* until the wizard and portal
  accept them, or the extension serves a "done" page. Owner question in `needs-owner.md`.

## 5. keycloak-orgs: IdP-to-org-role mapping and admin role checks

**Supports** impl §5.7 (Groups → roles, P2), §5.6, UI-D3.

**Read** `broker/OrgRoleMapper`, `broker/oidc/mappers/AdvancedClaimToOrgRoleMapper`,
`broker/saml/mappers/AdvancedAttributeToOrgRoleMapper`, `broker/provider/HardcodedOrgRoleMapper`,
`resource/OrganizationAdminAuth`, `resource/AbstractAdminResource`.

**Ran** `local/step0/check05-org-role-mapper.mjs`:
1. added an `oidc-advanced-org-role-idp-mapper` to env-a's `globex-oidc` (claim `email` =
   `sam@globex.test` → org `Globex`, role `admin`, `org_add=true`, `syncMode=FORCE`);
2. signed sam in through the corp IdP via `/user_management/authorize?organization_id=…`;
3. read the session, the membership and the events;
4. removed the mapper.

The admin-role part ran in check 1.

**IdP mappers (exact).**

| Mapper ID | IdPs | Config keys |
|---|---|---|
| `oidc-advanced-org-role-idp-mapper` ("Advanced Claim to Org Role") | `oidc`, `keycloak-oidc` | `claims` (JSON list of `{key, value}`, all must match), `are.claim.values.regex`, `org`, `org_role`, `org_add` |
| `saml-advanced-org-role-idp-mapper` | `saml` | `attributes`, `are.attribute.values.regex`, `org`, `org_role`, `org_add` |
| `oidc-hardcoded-org-role-idp-mapper` | any | `org`, `org_role`, `org_add` |

- `org` is the organization **name** (`getOrganizationByName`), not its ID; a rename breaks the
  mapper.
- One mapper grants one role.
- On update sync, the advanced mappers revoke the role when the claim no longer matches.
- Grants go straight to the Phase Two role model, which is where the extension keeps membership
  roles (`core/Roles`).

**Observed.**
- Session for Globex with `role: admin`, `roles: ["admin"]`.
- `GET /user_management/organization_memberships` showed status `active` with role `admin`.
- The event log showed `organization_membership.created` and `organization_membership.updated`,
  each with roles `[member]`. **No event carried `admin`.** The mapper's grant bypasses the
  extension's events, and the multiple-roles setting and role priority are not consulted.

**Admin role checks.**
- keycloak-orgs authenticates the bearer token in its issuing realm.
- For a master token it uses `realm.getMasterAdminClient()` (`env-a-realm` in master), otherwise
  `realm-management`.
- It checks that client's roles `view-organizations`, `manage-organizations`, `create-organization`,
  or the per-organization roles (`view-organization`, `manage-organization`, `view-members`, …) held
  in that organization.
- A missing role is **401**, not 403 (`NotAuthorizedException`).
- With only view-users, view-realm and view-events: `GET /realms/env-a/orgs` 200 `[]` (filtered to
  organizations the caller belongs to), `GET /orgs/{id}` 401.
- After adding `env-a-realm` `view-organizations`: list and members 200, `PUT /orgs/{id}` 401.
- A master admin is accepted.

**Result: PASS.**

**Consequence.**
- Impl §5.7 corrected (validated in step 0). P2 groups → roles uses these mappers, created and
  edited by the dashboard API, which owns the mapping table (`org` by name, renamed with the
  organization). It also emits `organization_membership.updated` for the grant, through
  `ext-event-workos` or a post-broker step.
- Impl UI-D3 notes that the team composites need `view-organizations` / `manage-organizations`
  only if the SPA calls Phase Two directly. It does not (UI-D5).

## 6. Invite-only registration

**Supports** impl §4.6 (Sign-up), §3 (`signup`); dash §6.4.

**Ran** `local/step0/check06-07-invitations.mjs`:
1. set env-a `registrationAllowed=false`;
2. sent an invitation to a new address in Acme;
3. opened the hosted authorize URL carrying `invitation_token` (what the application's Initiate
   login URI does with the emailed link);
4. repeated with `registrationAllowed=true`;
5. restored the setting.

Screenshot `shots/check06-registration-off.png`.

**Observed.** `/user_management/authorize?…&invitation_token=…` → 302 to
`/realms/env-a/protocol/openid-connect/auth?…&login_hint=<invited email>&prompt=create` (the bridge
sends an invitee without an account to sign-up, `core/Hosted`). Keycloak answers **"We are sorry...
Registration not allowed"**. With `registrationAllowed=true` the registration form
(`#kc-register-form`) appears, as in the suite's I6.

**Result: FAIL.** The bridge does not create the user, and Keycloak checks `registrationAllowed`
before any registration flow runs.

**Consequence.** Impl §4.6 and the `signup` row of §3 corrected (validated in step 0):
- the sign-up setting becomes `_providerConfig.workos.signup.enabled`;
- realm `registrationAllowed` stays `true` on every environment;
- a new authenticator `ext-workos-signup-gate`, the first REQUIRED execution of the environment's
  registration flow, lets the registration through only when sign-up is on or the authentication
  session comes from a pending invitation of the same email (via the bridge's `WOS_AUTH_REQUEST`
  `INVITATION_ID`), and otherwise shows "Sign-up is disabled";
- the theme's "Sign up" link stays visible unless the overlay hides it (*differs*).

The alternative, creating the user at acceptance with a set-password action, is in the owner
question. Build plan step 6 gains the test.

## 7. Invitation side effects

**Supports** impl §5.5; dash §4.8, §4.7.

**Ran** the first half of `check06-07-invitations.mjs`: `POST /user_management/invitations
{email: <new address>, organization_id: <Acme>}`, then the WorkOS API, the Keycloak admin API and the
Phase Two API.

**Observed.**
- 201 with `state: "pending"`.
- No Keycloak user, and `GET /user_management/users?email=` returns 0.
- No membership of the organization for the address.
- One Phase Two invitation row (the mirror kept for the portal).

**Result: PASS.** The extension behaves as **D-31** decided ("Invitations do not create users;
`pending` exists for existing users only"). Real WorkOS creates the user and a pending membership
(captured, `captures/workos-real/next-scope/invitations.json`). D-31 keeps the difference because a
pre-created user without credentials could not use Keycloak's sign-up page. Check 6 confirms that
constraint.

**Consequence.** Impl §5.5 corrected: no alignment, D-31 stands. The dashboard's organization Users
tab lists open invitations of addresses without an account as **Pending** rows (from
`WOS_INVITATION`), and invitations of existing users as their real pending membership.

## 8. Flow toggles

**Supports** impl UI-D7, §4.1; dash §6.2.

**Ran** `local/step0/check08-flow-toggle.mjs`: env-a's `workos first factor` subflow,
`auth-password-form` set to DISABLED, the hosted sign-in for `solo@umbrella.test`, then restored to
ALTERNATIVE. `BASELINE=1` runs the same path without the toggle. Screenshots `shots/check08-*.png`.

**Observed.**

| | After the email step | "Try another way" |
|---|---|---|
| Baseline (all ALTERNATIVE) | password form | Password; Email OTP |
| `auth-password-form` DISABLED | "Enter access code" (`ext-email-otp`); the code mail "Your access code for env-a" arrived | not shown (one usable method left) |

- The requirement change took effect at once (no cache to clear), and was restored by the same
  call (`PUT …/flows/{alias}/executions`).
- `webauthn-authenticator-passwordless` is ALTERNATIVE in both runs but is listed only for a user
  with a passkey credential (`configuredFor`). A user without one is never offered "sign in with a
  passkey", toggled or not.

**Result: PARTIAL.** The toggle works and the email code remains. The passkey path was not
exercised (no virtual authenticator in this check).

**Consequence.** Spec holds for the toggle mechanics. Impl §4.1 notes (validated in step 0) that a
passkey is offered only to users who have one; enrolment is the passkey-prompt required action.
Build plan step 6 already has the virtual-authenticator test.

## 9. Per-client session settings

**Supports** impl §7 (session rows); dash §8.2.

**Ran** `local/step0/check09-client-sessions.mjs`:
1. set `access.token.lifespan=120`, `client.session.max.lifespan=600` and
   `client.session.idle.timeout=300` on env-a's application client (with direct grants briefly
   enabled for the comparison);
2. obtained tokens from Keycloak's own token endpoint and from the extension (`POST
   /user_management/authenticate`, password);
3. read the session row;
4. restored the client.

**Observed.**

| Issuer | Access token `exp − iat` | Session |
|---|---|---|
| Keycloak `/realms/env-a/protocol/openid-connect/token` | **120 s** (client attribute) | `refresh_expires_in` 300 s (client idle timeout) |
| Extension `/user_management/authenticate` | **60 s** (realm `_providerConfig.workos.access-token-seconds`) | `WOS_SESSION.EXPIRES_AT − CREATED_AT` = 2,592,000 s (30 days, `session-max-seconds` default) |

- The application client is a **public** client (`publicClient: true`).
- The extension has no inactivity timeout at all.

**Result: PARTIAL.** The attribute names are right and Keycloak honours them, but the extension's
issuer, which issues every application token, does not read them yet.

**Consequence.** Impl §7 corrected (validated in step 0):
- the session rows are new work in `core/Tokens.lifetimeSeconds()` and
  `core/Sessions.maxSessionMs()` (client attribute, then the environment setting);
- the inactivity timeout is a new check at refresh, against the session's last refresh time (a new
  `LAST_REFRESHED_AT` column, `UPDATED_AT` if it already tracks refreshes).

Build plan step 7 already tests `exp`; it gains an idle-timeout test.

## 10. Emails sent per hosted flow

**Supports** impl §8, §3 (`emails`), §6 (email branding); dash §11.

**Read** the extension's `core/Emails` callers, keycloak-magic-link's `MagicLink`, and keycloak-themes'
`FreeMarkerAndMustacheEmailTemplateProvider` and `theme/mustache/email`. **Ran** `bin/poc test`
with Mailpit emptied first, then grouped the messages by subject.

| Flow | Template | Sender | Subject key → subject seen |
|---|---|---|---|
| Hosted sign-up (and invitation sign-up), `verifyEmail=true` | `email-verification.ftl` | Keycloak (`EmailTemplateProvider.sendVerifyEmail`, VERIFY_EMAIL required action) | `emailVerificationSubject` → "Verify email" |
| Hosted "Forgot password?" | `password-reset.ftl` | Keycloak (reset-credentials flow) | `passwordResetSubject` → "Reset password" (from the bundle; not sent in the run) |
| Hosted Magic Auth (email code) | `otp-email.ftl` | keycloak-magic-link (`ext-email-otp`, `MagicLink.sendOtpEmail`) | `otpSubject` (or `otpSubjectWithCode`) → "Your access code for env-a" |
| API Magic Auth code, API email-verification code | `workos-code.ftl` | extension (`OneTimeCodes` → `Emails`) | `workosMagicAuthSubject` → "Your sign-in code", `workosEmailVerificationSubject` → "Verify your email address" |
| API password reset | `workos-password-reset.ftl` | extension (`PasswordResets`) | `workosPasswordResetSubject` → "Reset your password" |
| Invitation (API or dashboard) | `workos-invitation.ftl` | extension (`Invitations`) | `workosInvitationSubject` → "You have been invited to join {org}" |
| First broker sign-in linking an existing account (D-14) | `identity-provider-link.ftl` | Keycloak (`IdpEmailVerificationAuthenticator`) | `identityProviderLinkSubject` → "Link {0}" (from the bundle; not sent in the run) |

Mail captured in Mailpit during the full `bin/poc test` run (91 messages, grouped by subject;
`local/step0/out-check10-mail.txt`):

| Count | Subject | Template |
|---|---|---|
| 61 | You have been invited to join {org} | `workos-invitation.ftl` |
| 16 | Your sign-in code | `workos-code.ftl` (Magic Auth) |
| 7 | Reset your password | `workos-password-reset.ftl` |
| 4 | Verify your email address | `workos-code.ftl` (email verification) |
| 2 | Your access code for {env} | `otp-email.ftl` (magic-link, hosted Magic Auth) |
| 1 | Verify email | `email-verification.ftl` (Keycloak, the hosted invitation sign-up of I6) |

The suite never sends Keycloak's "Reset password" (it does not drive the hosted "Forgot password?"
page) or "Link {0}" (account linking by email). Those two rows come from the code and from the
Keycloak 26.8.2 message bundle (`emailVerificationSubject=Verify email`,
`passwordResetSubject=Reset password`, `identityProviderLinkSubject=Link {0}`), not from a capture.

- The stack runs `--spi-email-template-provider=freemarker`, so Phase Two's
  `freemarker-plus-mustache` provider and its Mustache email theme are **not active** today. (The
  owner review in §3 brings the provider back for its attributes-builder SPI, as Auth.it used it.)
- If enabled, Mustache templates exist only for Keycloak's own emails and magic-link's
  (`email-verification`, `password-reset`, `otp-email`, `executeActions`, `identity-provider-link`,
  …). They receive `realmName`, `user`, `url` and `locale`: **no logo or colour variables**.
- The extension's `workos-*` templates have no Mustache version; the provider falls back to
  FreeMarker for them.

**Result: PASS.** The list is complete from the code; five of its seven rows were also seen in the run.

**Consequence.** Impl §8 corrected (validated in step 0, then revised with the owner's theme
decision):
- the email toggles cover four Keycloak or magic-link templates (`email-verification`,
  `password-reset`, `otp-email`, `identity-provider-link`) and the extension's three;
- they are applied by the extension's subclass of Phase Two's `FreeMarkerAndMustacheEmailTemplateProvider`;
- branding reaches every template as in Auth.it, through Phase Two's attributes-builder and
  message-builder SPIs (`EmailAttribute`, `EmailAttachment`), not through Phase Two's Mustache
  theme, which carries no branding variables.

## 11. Broker redirect URI on the environment host

**Supports** impl §4.5, §5.7 (ACS URL); dash §6.3.

**Ran** `local/step0/check11-broker-route.sh`.

| URL | Status |
|---|---|
| `https://env-a.localhost:8443/realms/env-a/broker/google/endpoint` | 400, Keycloak's broker page: "Missing state parameter in response from identity provider." (routed; a real IdP response carries state) |
| `…/broker/globex-oidc/endpoint` | 400, same page |
| `…/broker/initech-saml/endpoint/descriptor` | 200 `application/xml`, ACS `Location="https://env-a.localhost:8443/realms/env-a/broker/initech-saml/endpoint"` |
| `…/broker/nope/endpoint` | 404 `{"error":"Identity Provider [nope] not found."}` |
| `https://env-a.localhost:8443/realms/env-a/.well-known/openid-configuration` | 200, issuer `https://env-a.localhost:8443/realms/env-a` |

- The routing filter rewrites only WorkOS root paths. `/realms/…` passes through, and the realm's
  `frontendUrl` makes Keycloak build broker URLs on the environment host.
- The enterprise suites already complete sign-ins on these URLs, including Okta and Entra on env-c.
- As in check 2, another environment's realm path also answers on this host
  (`https://env-a.localhost:8443/realms/env-b/broker/microsoft/endpoint` → 400 from env-b).

**Result: PASS.**

**Consequence.** Spec holds. Impl §4.5 drops "step 0 checks this".

## Regression

After the checks, `bin/poc setup` recreated env-a to env-d (undoing every attribute the checks set),
the step 0 SPA prototype was removed from the server, and `bin/poc apps` and `bin/poc test` ran on
the regression pins (@workos-inc/node 12.3.0). Result line of `conformance/report.mjs`:

```
| Regression pins: @workos-inc/node 12.3.0, authkit-nextjs 4.6.3 (`evidence/twerkos/`) | 127 | 0 | 2 |
```

127 passed, 0 failed, 2 skipped. The skipped tests are the Okta and Entra sign-ins, which need the
owner's browser (`OWNER_SIGNIN=1`), as before. X2 (hosted passkey sign-in with a registered passkey)
passed in this run. It covers the passkey path that check 8 left unexercised, with the default flow
rather than with the password form disabled. The latest SDK set and the Python suite were not
re-run; their rows in the report are from the previous evidence.
