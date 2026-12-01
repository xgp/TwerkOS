# Admin UI on Keycloak: implementation specification

How each part of the WorkOS dashboard ([workos-dashboard-spec.md](workos-dashboard-spec.md)) is
built on Keycloak, Phase Two's extensions and this repository's extension (`extension/`). The order
of work and the acceptance tests are in [build-plan.md](build-plan.md). What Auth.it contributes
is in [authit-review.md](authit-review.md).

**Guiding rules** (the owner's):

1. **Configuration first.** Use Keycloak configuration, then Phase Two extensions, and add a small
   SPI implementation only where neither does the job.
2. **Name every difference.** Where Keycloak behaves differently from WorkOS, keep Keycloak's
   behaviour and record the difference in the "Differs from WorkOS" lines below and in the UI's help
   text where a user would notice.
3. **Security is not weakened.** Issuer and signature checks, PKCE, exact redirect matching,
   environment isolation, hashed API keys and encrypted secrets all stay as they are. A test that
   fails is fixed in the code.
4. **No WorkOS branding.** The UI reproduces WorkOS's layout and terminology, not its name, logo or
   visual identity.
5. **Extensions follow the Phase Two Keycloak extension skill.** The skill is in the
   bridge-extensions repository at `.claude/skills/keycloak-extension/`. It applies to new code in
   `extension/`, to the new `dashboard/` module, and to any change to an existing extension. Read
   its router (`SKILL.md`) and then the references the task needs:

   | Work | Reference |
   |---|---|
   | Dashboard API | `rest-resource.md` |
   | New tables | `jpa-storage.md` |
   | Policy authenticators, passkey prompt, flow provisioning | `authenticators.md` |
   | Password policies, email templates and branding | `email-themes.md` |
   | Settings | `realm-config.md` |
   | SPA served by Keycloak | `web-apps.md` |
   | Tests | `testing.md` |
   | Before merging | `security-review.md` |

   Tick each reference's checklist before calling the work done.

Decisions are numbered **UI-D1, UI-D2, …** so the build plan and later records in
[decisions.md](../decisions.md) can refer to them.

---

## 1. Architecture

```
 Browser ── admin UI SPA (React) ──► https://kc.<host>/realms/master/twerkos/   (static files)
    │  OIDC code + PKCE, public client "twerkos" in realm master
    ▼
 Keycloak 26.8.2 (+ Phase Two providers + keycloak-workos-compat)
    ├─ /admin/realms/master/workos/environments          environment list and creation (new)
    ├─ /admin/realms/{env-realm}/workos/dashboard/...     dashboard API (new, admin-authenticated)
    ├─ /admin/realms/{env-realm}/workos/...               existing operator API
    ├─ /admin/realms/...                                  standard Keycloak admin API (sparingly)
    └─ /realms/{env-realm}/idp-wizard, /portal            Phase Two idp-wizard and admin portal
```

**UI-D1: one SPA, served by Keycloak.** The admin UI is a static single-page app packaged in a
provider JAR (`dashboard/`, new Maven module) and served by a `RealmResourceProvider` at
`/realms/master/twerkos/`. Phase Two's admin portal and idp-wizard are packaged the same
way. There is no separate web server to run, and the SPA and the APIs share an origin, so no CORS
configuration is needed. Local development runs the SPA on Vite with a proxy to Keycloak.

**UI-D2: dashboard sign-in through the master realm.**
- Team members are users of the master realm. The SPA signs in with the public client
  `twerkos` (standard flow, PKCE S256, exact redirect URI
  `https://kc.<host>/realms/master/twerkos/*`, web origin `+`) and calls the admin APIs
  with the master access token.
- Cross-realm administration from master is Keycloak's own mechanism: each realm has a
  `<realm>-realm` client in master whose roles grant administration of that realm.
- Differs from WorkOS: one Keycloak installation is one team. There are no projects; every
  environment belongs to the one implicit project.

**UI-D3: team roles are master composite roles.** The environment-creation call maintains these
roles:

| Team role | Master realm composite | Grants on each environment realm (`<realm>-realm` client roles) |
|---|---|---|
| Admin | `dashboard-admin` | all `manage-*` and `view-*` roles plus `create-realm` and master `manage-users` (team management) |
| Developer | `dashboard-developer` | `manage-realm`, `manage-users`, `manage-clients`, `manage-identity-providers`, `manage-events`, and all `view-*` |
| Sandbox Developer | `dashboard-sandbox-developer` | the Developer set on staging environments; `view-*` only on production |
| Support | `dashboard-support` | `manage-users`, `view-users`, `view-realm`, `view-events`, `view-clients` |
| Support Viewer | `dashboard-support-viewer` | `view-users`, `view-realm`, `view-events` |

- The SPA reads the roles from the token only to hide controls. The dashboard API enforces every
  check with `AdminPermissionEvaluator` (§2.2).
- Differs from WorkOS: Keycloak also grants the master realm's own administration to `dashboard-admin`.
  The owner may prefer a dedicated "team" realm with no master rights; see the open questions in
  §11.

**UI-D4: an environment is a realm with a WorkOS environment record.**
- The environment list is the set of realms that have the extension's environment configuration
  (`_providerConfig.workos.hostname` and an `environment_…` ID) *and* that the caller may view.
- A new setting `_providerConfig.workos.environment-type` (`staging` | `production`, default
  `staging`) drives the staging/production rules in this document.
- The SPA's URL carries the WorkOS environment ID (`/{environment_id}/organizations`), as WorkOS's
  does. `GET /admin/realms/master/workos/environments` returns `{id, name, type, realm, hostname}`
  for each environment the caller may view.

**UI-D5: the SPA speaks WorkOS objects through a dashboard API.**
- The dashboard API is a new sub-resource of the extension's admin resource:
  `/admin/realms/{realm}/workos/dashboard/…`.
- It returns the same WorkOS-shaped representations the public API returns (`user`,
  `organization`, `organization_membership`, `invitation`, `role`, `event`, …). It reuses the
  extension's `core` services, so the WorkOS-ID ↔ Keycloak-ID mapping and WorkOS semantics live in
  one place.
- It adds dashboard-only views (settings groups, delivery logs, counts) that WorkOS's public API
  does not have.
- Authentication is a Keycloak admin token, never an environment API key. An API key is a secret
  for servers and must not live in a browser.
- Rejected alternative: the SPA calling Keycloak and Phase Two admin APIs directly and mapping
  objects in TypeScript, as Auth.it did. That duplicates the ID mapping and WorkOS semantics in a
  second language, and bypasses the extension's event and webhook production.

**UI-D6: settings are realm attributes under `_providerConfig.workos.*`.**
- This is the extension's existing convention, and also Auth.it's "Features" pattern.
- Settings that Keycloak already models are written to Keycloak's own fields, not duplicated: the
  password policy, `registrationAllowed`, locales, SMTP, flow executions, client fields. The
  dashboard API reads them back from those fields.
- Each settings group is one GET/PUT pair (§3), validated server-side, and emits a Keycloak admin
  event.

---

## 2. Dashboard API conventions

### 2.1 Shape
- JSON in WorkOS style: `snake_case` fields, lists as `{"data": [...], "list_metadata": {"before",
  "after"}}`, and cursor pagination with `limit` (default 25, max 100).
- Errors reuse the extension's `Respond` helpers: 400 `{code, message, errors[]}`, 403, 404,
  409 `conflict`, 422 validation with field names (`errors: [{field, code, message}]`) so dialogs
  can show the message under the field.
- Writes return the updated object.
- Every write records a Keycloak admin event:
  - `ResourceType.CUSTOM`, resource path `workos/dashboard/<path>`;
  - the representation, with secrets removed.

  These admin events feed the Activity Log (§9.4).

### 2.2 Permission checks

| Area | Read | Write |
|---|---|---|
| Users, organizations, memberships, invitations, user sessions | `requireViewUsers` | `requireManageUsers` |
| Events, webhook deliveries, activity | `requireViewEvents` | — |
| Webhook endpoints, test events, resend | `requireViewEvents` | `requireManageRealm` |
| Settings, branding, emails, roles, permissions, Admin Portal settings | `requireViewRealm` | `requireManageRealm` |
| Applications, API keys | `requireViewClients` | `requireManageClients` and `requireManageRealm` |
| SSO connections | `requireViewIdentityProviders` | `requireManageIdentityProviders` |
| Environments (master) | `requireViewRealm` per realm | `create-realm` in master |
| Team members (master) | master `requireViewUsers` | master `requireManageUsers` |

### 2.3 OpenAPI
- The dashboard API is described in `extension/src/main/resources/openapi/dashboard.yaml`.
- The SPA's client is generated from it (`openapi-typescript` plus `openapi-fetch`, or RTK Query
  codegen; see the build plan).
- A contract test checks that every implemented route is in the file.

---

## 3. Settings model

Each group is exposed at `GET/PUT /dashboard/settings/{group}`. The **Stored in** column is the
source of truth.

| Group | Fields (UI name → API) | Stored in |
|---|---|---|
| `password` | enabled, preset (`strong` \| `custom`), min_length, require_upper/lower/number/symbol, min_complexity (1–4), reject_breached, history_enabled, history_size | Keycloak `passwordPolicy` string (`length`, `upperCase`, `lowerCase`, `digits`, `specialChars`, `passwordHistory`, plus `workos-zxcvbn(n)` and `workos-pwned`, see §4.2); `enabled` is the flow execution requirement (§4.1) |
| `passkeys` | enabled, progressive_enrollment | flow execution (§4.1); `_providerConfig.workos.passkeys.progressive` |
| `magic_auth` | enabled | flow execution (§4.1) |
| `sso` | signin_consent | `_providerConfig.workos.sso.signin-consent` (P2) |
| `providers/{slug}` | enabled, credentials (`own`), client_id, client_secret (write-only), scopes[], return_tokens; Apple: team_id, service_id (client_id), key_id, private_key (write-only) | the Keycloak identity provider with alias = slug; `return_tokens` → `storeToken` |
| `signup` | enabled | realm `registrationAllowed` |
| `invitations` | expiry_days (1–30) | `_providerConfig.workos.invitations.expiry-days` (new; the extension uses it as the default) |
| `mfa` | mode (`off` \| `optional` \| `required`) | the flow's OTP subflow and required action (§4.3); `_providerConfig.workos.mfa.mode` |
| `localization` | enabled, fallback_locale | realm `internationalizationEnabled`, `supportedLocales` (every locale Keycloak ships), `defaultLocale` |
| `impersonation` | enabled | `_providerConfig.workos.impersonation.enabled` (P2) |
| `roles` | multiple_roles | existing `_providerConfig.workos.multiple-roles` |
| `emails` | magic_auth, invitation, email_verification, password_reset (booleans) | `_providerConfig.workos.emails.<type>.enabled` (new; default true) |
| `smtp` | host, port, from, from_display_name, reply_to, auth, user, password (write-only), starttls, ssl | realm `smtpServer` |
| `admin_portal` | logo_redirect_url, success_url_sso, success_url_domain_verification | `_providerConfig.workos.portal.*` (new; the portal-link code uses them as defaults) |
| `branding` | §6 | §6 |

Rules:
- A PUT validates the whole group and applies it in one transaction.
- Write-only secrets are returned as `"********"` when set, and are kept when a PUT sends that
  placeholder back.

---

## 4. Authentication: methods, providers, features

The environment's browser flow is the one `bin/poc setup` builds today (`workos browser`, see
`stack/setup/setup.mjs`). In the dashboard API it becomes an extension-owned flow (UI-D7).

**UI-D7: the extension owns the environment's browser flow.** On `PUT /workos/environment` (and on
an explicit `POST /dashboard/settings/flow/repair`), the extension creates or repairs a flow with
the alias `workos browser`:

```
workos browser
├─ Cookie                                           ALTERNATIVE
├─ Home IdP Discovery (Phase Two)                   ALTERNATIVE   (verified domain → org IdP; D-14)
└─ workos forms                                     ALTERNATIVE
   ├─ Username form (email)                         REQUIRED
   ├─ ext-workos-policy-gate (new)                  REQUIRED      (§4.4)
   ├─ workos first factor                           REQUIRED
   │  ├─ Password form                              ALTERNATIVE ⇄ DISABLED   ← password.enabled
   │  ├─ Passkey (webauthn-authenticator-passwordless)  ALTERNATIVE ⇄ DISABLED ← passkeys.enabled
   │  └─ Email code (ext-email-otp)                 ALTERNATIVE ⇄ DISABLED   ← magic_auth.enabled
   ├─ workos mfa                                    CONDITIONAL   (§4.3)
   │  ├─ Condition – user configured                REQUIRED
   │  └─ OTP form                                   REQUIRED
   └─ ext-workos-policy-check (new)                 REQUIRED      (§4.4)
```

- Toggling a method changes only that execution's requirement, through `AuthenticationManagement`
  in one transaction. No flow is rebuilt.
- At least one first-factor method or an SSO-capable organization must remain enabled; otherwise
  the PUT returns 422 (`at_least_one_method`).
- Differs from WorkOS: the sign-in pages are Keycloak's login theme with branding (§6), not
  AuthKit's React pages. The sequence (email first, then a method) matches AuthKit's.

### 4.1 Methods

| WorkOS method | Keycloak mechanism | Notes and differences |
|---|---|---|
| Email + Password | `auth-password-form` execution; realm password policy | Turning it off also removes the password field from registration: the realm's registration flow `workos registration` gets its "Password validation" form action set to DISABLED. *Differs:* the policy applies at registration, reset **and** admin-set passwords. |
| Passkeys | `webauthn-authenticator-passwordless` execution; realm `webAuthnPolicyPasswordless*`: RP ID = environment hostname, user verification `required`, resident key `required`, attestation `none` | Progressive enrollment: a new required action `ext-workos-passkey-prompt`, adapted from Auth.it's `AddPasskeyRequiredAction`. It is triggered for users with a password and no passkey when the setting is on. It offers "Add passkey", "Not now" (re-prompt after 14 days, user attribute `workos.passkey-prompt-at`) and "Don't ask again". |
| Magic Auth | `ext-email-otp` execution (the six-digit code already used by the hosted bridge, NS-15) | Code lifetime stays 10 minutes. |
| Single Sign-On | Phase Two Home IdP Discovery plus org IdPs (keycloak-orgs) | The "Redirect URI is missing" warning is computed from the default application (§7). Sign-in consent is P2: a new authenticator `ext-workos-sso-consent` in the post-broker-login flow shows the IdP email and origin, and Deny returns `error=signin_consent_denied` to the application. |

### 4.2 Password policy

| WorkOS rule | Keycloak |
|---|---|
| Minimum length | `length(n)` (plus the existing `maxLength(72)`, kept because of bcrypt-compatible imports) |
| Uppercase, lowercase, number, symbol | `upperCase(1)`, `lowerCase(1)`, `digits(1)`, `specialChars(1)` |
| Password history N | `passwordHistory(n)`, n ≤ 10 |
| Minimum complexity (zxcvbn 1–4) | **new** `PasswordPolicyProvider` `workos-zxcvbn(n)` using `zxcvbn4j` (MIT). Its error message reuses WorkOS's wording ("Password is too weak"). |
| Reject breached passwords | **new** `PasswordPolicyProvider` `workos-pwned`: HaveIBeenPwned range API with k-anonymity, SHA-1 prefix of 5 characters, a 2-second timeout, and **fail-open** when the API is unreachable, logged at WARN. The base URL is configurable (SPI config `pwned-url`) so tests can point at a stub. |
| Strong preset | `length(10) and workos-zxcvbn(3) and workos-pwned` |

- The existing `notEmail` and `notUsername` rules stay in both presets.
- Differs: with fail-open, a breached password can get through while the API is down. This is
  documented in the UI help text.

### 4.3 Multi-factor authentication

| Mode | Flow | Effect |
|---|---|---|
| Off | `workos mfa` subflow DISABLED; required action `CONFIGURE_TOTP` not default | No OTP prompt. *Differs (D-27):* a user who already has a verified TOTP factor is still challenged when the mode is Off. Keycloak cannot ignore an enrolled credential without a custom condition, so the subflow stays CONDITIONAL on "user configured" even in Off. The UI says so. |
| Optional | subflow CONDITIONAL on "user configured" | Enrolled users are challenged. Organization and domain policies can require enrolment (§4.4). |
| Required | subflow CONDITIONAL on "user configured"; `ext-workos-policy-check` adds `CONFIGURE_TOTP` for users without OTP | Every non-SSO user enrols at the next sign-in and is challenged at every sign-in. |

- In every mode, SSO and brokered sign-ins skip this subflow, because they go through the broker
  flows and not the browser flow's forms. That matches WorkOS ("does not apply to SSO users").
- A passkey sign-in with user verification counts as MFA: `ext-workos-policy-check` skips the OTP
  requirement when the first factor was a passkey.

### 4.4 Domain and organization policies (new authenticators)

**`ext-workos-policy-gate`** (after the username form):
1. Resolves the email's domain. If an organization includes it in its **domain policy**, the gate
   loads the policy (§5.3) and stores the allowed methods in the auth note
   `workos.allowed-methods`.
2. If the only allowed method is SSO, it redirects to that organization's IdP. Home IdP Discovery
   already does this for verified domains with an IdP; the gate covers the case "SSO required by
   policy" when HIDP is configured not to force it.
3. It sets the login-form attribute `workosAllowedMethods`, which the branded theme uses to hide
   disallowed buttons (§6).

**`ext-workos-policy-check`** (after the first factor):
1. Reads which first factor succeeded. The executions record it in the auth note
   `workos.auth-method`, which the extension already keeps for `auth_method`.
2. Rejects with `policy_method_not_allowed` when that method is not in `workos.allowed-methods`.
3. Applies MFA requirements (environment Required, domain policy MFA, organization policy MFA for
   the organization being signed in to) by adding `CONFIGURE_TOTP` and forcing the OTP step.
4. Applies organization-policy SSO (`domainSso`, `guestSso`) when the sign-in names an organization
   (`organization_id` or the organization-selection step) and the user did not come through that
   organization's IdP. The result is `sso_required`, the same error the API returns today.

- Differs from WorkOS: Keycloak always shows the first-factor alternatives the flow allows for
  everyone. A disallowed method may still be visible while the theme does not hide it; it is then
  refused after use with a clear message. Hiding through `workosAllowedMethods` is P1 in the
  branded theme.

### 4.5 Providers (social)

| Provider (slug) | Keycloak `providerId` | Notes |
|---|---|---|
| Google (`google`) | `google` | scopes → `defaultScope`; `return_tokens` → `storeToken` |
| Microsoft (`microsoft`) | `microsoft` | |
| GitHub (`github`) | `github` | |
| Sign in with Apple (`apple`) | `apple` (from `apple-identity-provider-1.17.0.jar`, shipped in the Phase Two image) | Team ID, Service ID, Key ID and private key map to that provider's config. The stack's current `apple` alias uses generic OIDC and is migrated. |
| GitLab (`gitlab`) | `gitlab` | |
| LinkedIn (`linkedin`) | `linkedin-openid-connect` | |
| Intuit, Salesforce, Slack, Vercel, Xero | `oidc` with the provider's discovery URL (Slack, Salesforce, Xero, Intuit) or `oauth2` | P2. Each needs a tested template. |

- The provider row shows the Keycloak broker redirect URI
  `https://<env-host>/realms/<realm>/broker/<slug>/endpoint`. The environment hostname is expected
  to route `/realms/<realm>/…` through the extension's routing filter; step 0 checks this.
- **"Demo credentials" do not exist.** The radio is replaced by a note: "This server has no shared
  demo credentials; enter your app's credentials." *Differs.*
- The name and picture refresh on each sign-in: the IdP `syncMode` is `FORCE` for `firstName`,
  `lastName` and `picture` through attribute-importer mappers. The email follows WorkOS's rule; see
  the extension's existing broker handling.

### 4.6 Features

| WorkOS feature | Implementation |
|---|---|
| Hosted UI | Always on. The card is read-only: "Sign-in pages are always hosted by this server." *Differs:* there is no headless-only mode switch. The headless API is always available too. |
| Sign-up | `registrationAllowed`. An invite-only app: with sign-up off, the hosted invitation acceptance still registers the invited email. The extension's invitation bridge must create the user before Keycloak's registration check; the build plan checks this in step 0. |
| Invitations expiry | `_providerConfig.workos.invitations.expiry-days`; the API's `expires_in_days` overrides it per call. |
| MFA | §4.3 |
| Localization | Keycloak internationalization. Fallback = `defaultLocale`. *Differs:* the hosted pages and emails use Keycloak's message bundles plus the extension's three templates. Locales Keycloak has no bundle for fall back to English. |
| User impersonation (P2) | The extension, not Keycloak's built-in impersonation (which creates a Keycloak account session, not an application session with `act`). The dashboard API `POST /dashboard/users/{id}/impersonate {reason, organization_id}`: (1) requires the setting on and the caller to have the Keycloak `impersonation` role; (2) mints a one-time code for the default application with `act: {sub: <team member>, reason}`; (3) redirects to the application's Initiate login URI, which completes the code exchange; (4) emits `session.created` with `impersonator`. Sessions last 60 minutes. |
| JWT template (P2) | A Liquid-subset renderer in the extension's token issuer (`Tokens.java`). Allowed variables are `user.*`, `organization.*`, `organization_membership.*` and `application.*`, with `||` defaults. Output is merged into the access token's claims, and reserved claims cannot be overwritten. Stored at `_providerConfig.workos.jwt-template`. The editor preview calls `POST /dashboard/settings/jwt-template/preview {user_id}`. |

---

## 5. Organizations, users, memberships, invitations, roles

Everything here goes through the extension's `core` services and keycloak-orgs.

### 5.1 Organizations
- List, create, update and delete use `core/Orgs`. Filters:
  - SSO provider and status: the org's IdPs from keycloak-orgs;
  - user count: members.
- **Domains**: added from the dashboard as **verified** (WorkOS behaviour; the operator API already
  has `PUT …/domains/{domain}/verified`). Validation:
  - a syntactically valid hostname;
  - the public-suffix list (`com.google.guava:guava`'s `InternetDomainName`; rejects bare suffixes
    and reserved TLDs such as `.example`, `.test`, `.invalid`, `.localhost`);
  - consumer domains (`gmail.com`, … from a bundled list) are rejected with `consumer_domain`;
  - the existing `domain-uniqueness` setting applies.
- **Metadata**: up to 10 ASCII pairs, enforced server-side (keys ≤ 40 characters, values ≤ 500 —
  WorkOS's API limits).
- **Delete**: requires `confirm: "DELETE ORGANIZATION"` in the request body as well as in the UI,
  so a scripted call cannot skip the confirmation by accident. The same holds for the other
  type-to-confirm deletes.

### 5.2 Users
- List and search: `core/Users`. Keycloak's user search already excludes service-account users
  (`UserModel.INCLUDE_SERVICE_ACCOUNT` defaults to false). The dashboard API also excludes users
  marked internal (`workos.internal=true`), such as the idp-wizard's helper accounts if any are
  found in step 0.
- **Status Active/Inactive, sign-in count, last sign-in**: the extension's event listener
  (`ext-event-workos`) updates the user attributes `workos.sign-in-count` and
  `workos.last-sign-in-at` on every successful `LOGIN`, `CODE_TO_TOKEN` of the hosted bridge, and
  headless grant. "Inactive" = no sign-in recorded. *Differs:* users who signed in before this
  change show "Inactive" until their next sign-in.
- **Create user**:
  - The password is checked against the realm policy.
  - "Generate" creates 20 random characters client-side and shows them once.
  - The email is unverified.
- **Authentication methods**: read from Keycloak credentials (`password`, `otp`,
  `webauthn-passwordless`) and federated identities.
  - "Send password reset email" calls the extension's password-reset path (`core/PasswordResets`),
    which emits WorkOS events.
  - "Mark password as compromised" adds the `UPDATE_PASSWORD` required action and records
    `workos.password-compromised-at`.
  - "Delete passkey" and "Delete TOTP" remove the credential.
- **Sessions tab**: the extension's session records (`WosSessionEntity`), joined with Keycloak user
  sessions. Revoke ends both.
- **Events tab**: the extension's event store filtered by `user_id`.
- **Delete**: `confirm: "DELETE USER"`.

### 5.3 Organization policies and JIT
Stored per organization in the extension's organization record. Add columns to `WosOrgEntity`
through a new changelog, or use keycloak-orgs organization attributes if the record has no place;
step 0 decides.

| Policy | Fields | Default |
|---|---|---|
| Domain policy | included_domains[] (subset of the org's verified domains; at most one org per domain per environment, otherwise 409 `domain_policy_conflict`), mfa_required, auto_membership, allowed_methods[] | when the first domain is verified: all domains included, auto_membership true, allowed = all env methods; when the first SSO connection becomes active: allowed = [sso] (WorkOS behaviour) |
| Organization policy | domain_sso_required, guest_sso_required, mfa_required | false |
| JIT | sso_jit | true |

Runtime:
- `auto_membership` and `sso_jit` replace the fixed rule of D-14:
  - SSO JIT: an org-IdP sign-in creates the membership with the default role when on, and refuses
    with `organization_membership_required` when off;
  - domain auto-membership: any sign-in with an included domain creates the membership when on.
- This is implemented in the extension's broker and sign-in handling (`core/Members`,
  `core/Hosted`), with tests for each combination.

### 5.4 Memberships
- Edit role(s): one role, or several when multiple roles is on, with at least one.
- Deactivate and reactivate: membership status `inactive`/`active`. Deactivating revokes the user's
  sessions for that organization.
- Remove: deletes the membership.
- These use `core/Members` and emit `organization_membership.updated`/`deleted`.

### 5.5 Invitations
`core/Invitations`.
- The dashboard sends invitations for the **default application**, as WorkOS does.
- An invitation with an organization creates the pending membership and the user, as observed in
  WorkOS. The extension's current behaviour is checked in step 0, and aligned if it creates them
  only at acceptance.
- Resend and revoke (pending only, otherwise 400 `invite_not_pending`).
- Staging quota: 100 sends per 24 h per environment, 429 `rate_limit_exceeded`, counted in the
  existing idempotency/rate tables.

### 5.6 Roles and permissions
- Environment roles are realm roles with the extension's role metadata (`core/Roles`), as today.
- Permissions are `WosPermissionEntity`. Organization custom roles are `WosOrgRoleEntity`, with the
  slug prefix `org-` enforced.
- New:
  - **Priority order**: a `priority` column on roles (environment and per-organization lists),
    edited by drag-and-drop through `PUT /dashboard/roles/priority {slugs:[…]}`. *Differs (D-34):*
    priority today is fixed; this replaces it.
  - **Set as default**: replaces `_providerConfig.workos.default-role`.
  - **Delete role**: holders move to the default role in the same transaction, and
    `role.deleted` fires. This closes the gap listed in not-implemented §3.
  - **Multiple roles toggle**: the existing setting. Turning it off keeps each membership's
    highest-priority role.

### 5.7 SSO connections

**UI-D8: connections are configured in Phase Two's idp-wizard. The dashboard shows them and offers
a few direct edits.**

- **Configure manually**:
  1. The dashboard API creates an Admin Portal session for the organization, as the signed-in team
     member: `POST /dashboard/organizations/{id}/connections/setup` returns a single-use portal URL
     (intent `sso`, the existing D-44 mechanism).
  2. The SPA opens it in a new tab.
  3. The provider picked in the dialog is passed through to the wizard so it opens at that
     provider's wizard where one exists (step 0 checks the wizard's deep-link parameter).
  4. The provider list is the set of wizards in the idp-wizard JAR, not WorkOS's list.
- **Connection page**, read from the Keycloak identity provider of the organization:

| WorkOS field | Keycloak source |
|---|---|
| SAML SP Entity ID | IdP config `entityId` (default: realm issuer) |
| ACS URL | `https://<env-host>/realms/<realm>/broker/<alias>/endpoint` |
| SP Metadata | `…/broker/<alias>/endpoint/descriptor` |
| Metadata URL / Entity ID / SSO URL / certificate | `metadataDescriptorUrl` / `idpEntityId` / `singleSignOnServiceUrl` / `signingCertificate`, with the expiry parsed from the certificate |
| OIDC discovery, client ID, client secret | `issuer` and the import of `/.well-known/openid-configuration`, `clientId`, `clientSecret` (write-only) |
| OIDC auth method, algorithm, userinfo, PKCE | `clientAuthMethod`, `validateSignature`/algorithm, `disableUserInfo`, `pkceEnabled` and `pkceMethod=S256` |
| Status Active/Inactive | IdP enabled **and** configuration complete (SSO URL and certificate, or issuer and client ID) |
| Attribute mapping | the IdP's attribute-importer mappers for `email`, `firstName`, `lastName` and the NameID or `sub` subject (P2 editing; P1 read-only) |
| Groups → roles | P2. IdP mappers that set org roles; step 0 checks what keycloak-orgs provides for org-role mapping from IdP claims |
| Sessions tab | P2: Keycloak `IDENTITY_PROVIDER_LOGIN` and `…_ERROR` events for the alias, with the error explained |

- **Direct edits in P1**: rename (IdP `displayName`), enable/disable, delete (`confirm:
  "DELETE CONNECTION"`), and Edit configuration with the WorkOS form fields. The fields map 1:1 to
  the Keycloak IdP config above, so the form is small. The wizard stays the guided path.
- *Differs:* WorkOS's provider-specific setup screens are replaced by idp-wizard's. The connection
  ID shown is the extension's `conn_…` mapping of the IdP alias (existing).

### 5.8 Admin Portal setup links
- The existing `WosPortalLinkEntity` gains `kind = setup`, a 30-day expiry and an intents list
  (`sso`, `domain_verification`).
- At most one active setup link per organization: creating a second returns 409 unless the first is
  revoked.
- Revoking also ends portal sessions started from the link (Keycloak user sessions of the portal
  client for that link's helper user; see D-44).
- Inviting an IT contact sends the link by email with the extension's mailer (new template
  `portal-setup-link`). The link is shown in full only at creation; afterwards the dashboard shows
  its state, expiry and Revoke. This matches WorkOS's announced "shown once" change.
- Environment Admin Portal settings (logo redirect, success URLs) are the `admin_portal` group
  (§3). They are passed to the portal and the idp-wizard as their return URLs; step 0 checks which
  parameters they accept.

---

## 6. Branding

**UI-D9: branding uses Phase Two's attributes login theme, with WorkOS-named controls on top.**
- Phase Two's `keycloak-themes` (0.94, in the image) provides:
  - the login theme `attributes-v2`, whose CSS is generated from realm attributes
    (`_providerConfig.assets.login.*` design tokens with light and dark values and derived colours,
    class `LoginThemeCss`);
  - logo and favicon attributes (`_providerConfig.assets.logo.url`, …);
  - custom login CSS;
  - Mustache email templates with branding attributes.
- Setting the environment's `loginTheme` to `attributes-v2` and writing those attributes gives a
  branded login without new theme code.

| WorkOS control | Attribute(s) | Notes |
|---|---|---|
| Page background (light, dark) | token `background` (light, dark) | step 0 pins the exact attribute key names from `LoginThemeCss` |
| Button background | token `primary` | |
| Button text | token `primary-foreground` | |
| Links | token `accent` (or `ring` if links use it; step 0) | |
| Corner radius None…Full | token `radius` = 0, 0.25, 0.5, 0.75, 9999 rem | |
| Font family | token `font`, plus a Google Fonts `<link>` | the font list is a fixed allow-list (no arbitrary URLs) |
| Preferred appearance | token `appearance` (`light`, `dark`, `system`) | if the theme has no switch: the extension serves a small CSS overlay |
| Logo, Logo icon, Favicon (light, dark) | the extension's asset store (§6.1); `_providerConfig.assets.logo.url` = the served URL | |
| Logo display | `_providerConfig.workos.branding.logo-display` | theme template option; step 0 checks support, otherwise an overlay template |
| Display name | realm `displayName` (and `displayNameHtml` cleared) | used by Keycloak pages and emails |
| Terms, Privacy URLs | `_providerConfig.workos.branding.terms-url`, `privacy-url` | rendered by the overlay template |
| Custom CSS (per element) | concatenated into Phase Two's custom-CSS attribute | element selectors are documented for the Keycloak theme (§6.2); WorkOS's `data-hak-page` selectors do not exist (*differs*) |
| Layout Split, content panel | P2 | needs an overlay template |
| Last used sign-in badge | P2 | needs a cookie and template support |

### 6.1 Assets
- A new table `WOS_ASSET` holds `id`, `realm`, `kind`, `variant` (light/dark), `content_type`,
  `bytes`, `sha256` and `created_at`.
- Assets are served at `/realms/<realm>/workos/assets/<id>` with
  `Cache-Control: public, max-age=31536000, immutable`; the ID changes when the content does.
- Limits:
  - logo and logo icon ≤ 400 KB, at least 160 px high, icon 1:1, types PNG, JPEG, SVG;
  - favicon ≤ 100 KB, at least 32×32, types PNG, JPEG, GIF, SVG, WebP, AVIF, ICO.
- SVG is sanitised: no scripts, no external references, no event handlers.
- This avoids Auth.it's base64-in-realm-attribute approach (authit-review §3).
- Email logos are attached inline (CID), from Auth.it's `EmailAttachment` idea, so mail clients
  that block remote images still show them.

### 6.2 Preview and editor
- **P1**: the editor previews a React mock of the Sign-in, Sign-up, Magic code, Password reset and
  Accept invitation pages. The mock is built from the same tokens, as Auth.it's `sso-kc.tsx` did.
  Emails preview with the Mustache template rendered server-side:
  `POST /dashboard/branding/preview/email {template, draft}`.
- **P2**: a real preview. The extension renders the actual login template with draft attributes at
  `/realms/<realm>/workos/branding/preview/<page>?draft=<id>`, the draft being stored for 1 hour, in
  an iframe.
- "Copy from environment": `GET` another environment's branding (the caller needs view-realm
  there), shown as a diff, then saved.
- "Reset to defaults": deletes the attributes.
- Admin Portal branding: the Phase Two admin portal and idp-wizard read realm branding; step 0 checks
  which attributes they honour. Until then the dashboard shows the Admin Portal tab with a note on
  what applies.

---

## 7. Applications, redirects, sessions, CORS, API keys

Applications are the extension's existing model: a Keycloak client per WorkOS client ID
(`ApplicationRepresentation`). New dashboard operations:

| Dashboard field | Stored in | Rules |
|---|---|---|
| Name | client `name` | |
| Default application | `_providerConfig.workos.default-client-id` (existing) | cannot be deleted |
| Redirect URIs + default | the extension's application record (existing `redirect_uris`), plus a `default` flag | default required; a wildcard cannot be default; the last URI cannot be removed |
| Initiate login URI | existing `initiate_login_uri` | |
| Sign-out URIs + default | existing `logout_redirect_uris`, plus a `default` flag | |
| Sign-up URL, User invitation URL, Password reset URL | new per-application fields; fall back to the existing environment settings (`invitation-url`, `password-reset-url`) and the hosted defaults | the radio "hosted / custom" = null / URL |
| Maximum session length, inactivity timeout, access token duration | client attributes `client.session.max.lifespan`, `client.session.idle.timeout`, `access.token.lifespan` (Keycloak-native); the extension's token issuer reads them, falling back to `session-max-seconds` and `access-token-seconds` | > 0; token ≤ max session; idle < max session |
| CORS allowed web origins | client `webOrigins` | as for redirect URIs below |

**UI-D10: redirect and CORS rules follow WorkOS, implemented in the extension.**
- **Staging**: `http` and `localhost` are allowed, and wildcard URIs are accepted.
- **Production**: `https` only, except `http://127.0.0.1`/`[::1]` with any port (RFC 8252).
- **Wildcards**:
  - only `*` in the left-most host label, with an optional prefix or suffix, one per URI;
  - not on a public-suffix domain;
  - matching `[A-Za-z0-9_-]+` within one label;
  - port wildcards only on loopback.
- The matcher lives in the extension's redirect check (today an exact match) and is unit-tested
  with WorkOS's documented examples and with attacks: `*.example.com` against `evil.com/.example.com`,
  `a.b.example.com`, userinfo and encoded dots.
- Keycloak's own client redirect URIs stay exact (the bridge callback), so the wildcard never
  reaches Keycloak's matcher.
- This tightens nothing and loosens only where WorkOS does, under these tests.
- Owner decision (§11.3): the setting `_providerConfig.workos.redirects.wildcards` defaults to on in
  staging and off in production. When it is off, wildcard URIs are refused with 422 `wildcard_disabled`.

**API keys** (`core/ApiKeys`, hashed):
- **Created once, shown once, in every environment.** *Differs:* WorkOS staging lets you view a key
  again; this server stores only a hash, so it cannot.
- New fields if absent: `expires_at`, `last_used_at` (updated at most once a minute per key),
  `created_by` (the team member's ID and display name) and `application` (the client ID).
- Expiration options: Never, 1 h, 24 h, 3 d, 7 d, Immediately. Immediately = revoke, which emits
  the existing admin event.
- The list shows the masked key as `sk_test_…<last4>`. The last four characters are stored at
  creation, since the hash cannot produce them.

---

## 8. Emails

| Dashboard | Implementation |
|---|---|
| Configuration toggles | `_providerConfig.workos.emails.<type>.enabled`. The extension's mailer (`core/Emails`) checks the toggle before sending invitation, Magic Auth, email-verification and password-reset mail. The WorkOS event is always emitted. Keycloak-native emails (Keycloak's own verify-email and reset actions when used by the hosted pages) follow the same toggle through a wrapper `EmailTemplateProvider` that skips the send when the toggle is off. Step 0 lists which templates Keycloak sends in each hosted flow. |
| Provider | **SMTP only** (realm `smtpServer`), shown as one provider card "SMTP" plus "Default (installation)" when the realm has no SMTP. "Send test email" = Keycloak's `testSMTPConnection` to the signed-in team member's email. *Differs:* the SES, Postmark, Resend, SendGrid, Mailgun and Cloudflare API providers are not offered; each of them offers SMTP credentials that work here. |
| Templates | Content comes from branding (display name, logo, colours) through Phase Two's Mustache email theme. Template HTML is not editable, as in WorkOS. |
| Events (P2) | A new `WOS_EMAIL_LOG` table, written by the mailer and the wrapper: type, recipient, template, status `submitted` or `failed` with the error, and time. 30-day retention, purged by the existing purge job. *Differs:* no Delivered/Bounced status and no suppressions, because SMTP gives no delivery feedback. |

---

## 9. Events, webhooks, activity

### 9.1 Events
- The extension's event store (`WosEventEntity`), already WorkOS-shaped.
- The dashboard API adds filters by event names, date range, `organization_id` and `user_id`, plus
  export (CSV and JSON lines).
- Retention: the existing purge job; the setting `_providerConfig.workos.events.retention-days` has
  a default of 90.

### 9.2 Webhooks
- The extension's endpoints and outbox (`WosWebhookEndpointEntity`, `WosWebhookDeliveryEntity`).
- New dashboard operations:
  - list deliveries per endpoint, with filters for status (`scheduled`, `in_progress`, `delivered`,
    `failed`, `canceled`) and event name, and search by event or delivery ID;
  - delivery detail: attempt number, request body, response status and body (the first 4 KB are
    stored);
  - resend (a new delivery of the same event);
  - send a test event: a sample payload per event type, from `captures/workos-real/next-scope` with
    the IDs replaced, marked `test` so the Live/Test filter separates them;
  - disable/enable;
  - reveal the signing secret (`requireManageRealm`, audited);
  - delete (`confirm: "DELETE ENDPOINT"`).
- The URL rules stay: HTTPS, and no private or loopback targets unless
  `webhooks.allow-http` is set for local tests (existing).
- The event list for the endpoint dialog is the set the extension can produce (`core/Events`),
  grouped by object. Names the server never produces are not offered (not-implemented §3).

### 9.3 Domains page
Read-only, built from the environment record:

| Card | Value |
|---|---|
| AuthKit | the environment hostname |
| Authentication API | the environment hostname |
| Admin Portal | `https://<env-host>/realms/<realm>/portal` |
| Email | the SMTP `from` domain |

*Differs:* custom domains are an operator task (DNS plus the TLS proxy); the page says so and links
to the operator guide.

### 9.4 Activity log (team)
- Keycloak admin events from the master realm (team and environment changes) and from each
  environment realm, through the dashboard API with `requireViewEvents`.
- Admin events must be enabled with representation details on every environment realm; the
  environment-creation call sets `adminEventsEnabled` and `adminEventsDetailsEnabled`.
- The SPA maps `operationType` and `resourcePath` to WorkOS-style action names with a table, for
  example `CREATE workos/dashboard/organizations` → `user.created_organization`.
- Retention: Keycloak's admin-event expiration, set to 90 days.
- Auth.it's events wrapper (`ExtEventsResource`) is the model for the query parameters.

---

## 10. Team settings
- **Members**: master realm users with one of the `dashboard-*` roles.
  - Invite: create the master user with `executeActionsEmail` (UPDATE_PASSWORD, VERIFY_EMAIL),
    7-day link lifespan.
  - Change role, Reset MFA (delete OTP credentials), Revoke access (type the email).
  - At least one `dashboard-admin` must remain (409).
- **Team name**: the master realm `displayName`.
- **Admin Portal support email**: `_providerConfig.workos.portal.support-email` on each environment.
- **Authentication (dashboard SSO, MFA required)**: Keycloak's own master realm settings (identity
  providers, OTP policy, required action). *Differs:* the dashboard does not configure them; the
  page links to the Keycloak admin console for the master realm.

---

## 11. Owner decisions (2026-12-01)

1. **Team members live in the master realm** (UI-D2 as written). No separate team realm.
2. **Auth.it code may be copied** into this Apache-2.0 repository. The owner is the copyright
   holder of `auth.it` and `authit-extensions`. Copied files keep a header line naming their origin.
3. **Redirect and sign-out URI wildcards: on in staging, off in production.**
   - `_providerConfig.workos.redirects.wildcards` defaults to `true` for `environment-type=staging`
     and `false` for `production`.
   - In production, the dialog says "Wildcards are disabled for production environments on this
     server".
   - Turning wildcards on in production is a later owner decision, after reviewing the matcher and
     its attack tests (UI-D10).
4. **The breached-password check is on in the Strong preset and fails open.**
   - When the API is unreachable, the password is accepted and a warning is logged.
   - The check can be turned off in the Custom preset.
   - The HIBP base URL is configurable for tests (§4.2).
