# What Auth.it contributes

Auth.it was an earlier Phase Two product: a WorkOS/Clerk-style admin UI on Keycloak. It lived in two
repositories:
- `auth.it`: the React UI and a Keycloakify login theme;
- `authit-extensions`: the Keycloak extensions behind the UI.

Both were reviewed on 2026-12-01 to decide what the TwerkOS admin UI reuses. The decisions this
review feeds are in [keycloak-implementation-spec.md](keycloak-implementation-spec.md).

## 1. Ideas carried forward

| Auth.it idea | Where it was | Used here as |
|---|---|---|
| **Features**: settings stored as realm attributes and edited through one GET/PUT per feature (`/admin/realms/{realm}/ext-admin/features/{feature}`, body `{feature, enabled, config}`) | `FeaturesResource` | Settings groups at `/dashboard/settings/{group}` (implementation §3). The attributes live under `_providerConfig.workos.*`, and Keycloak's own fields are used where Keycloak already models the setting. |
| **Flow switches**: authenticator conditions that read a realm attribute (`ext-auth-conditional-realm-attribute`), plain on/off (`ext-auth-conditional-onoff`), and "a user is identified" (`ext-auth-conditional-hasuser`) | `auth/` | Not reused as such. Methods are switched by changing an execution's requirement (UI-D7), which needs no custom condition, and policy decisions use two purpose-built authenticators (`ext-workos-policy-gate`, `ext-workos-policy-check`). The attribute condition remains an option if a later flow needs it. |
| **Passkey prompt**: a required action that adds the passkey registration when the passkey feature is enabled and required | `AddPasskeyRequiredAction` | `ext-workos-passkey-prompt` for WorkOS's progressive enrolment, with "Not now" (14 days) and "Don't ask again". |
| **API secrets** as confidential clients with a service account, marked by client attributes; the creator can grant only roles they hold | `ApiSecret`, `SecretsResource` | Not needed for environment API keys, which the extension already has (hashed, WorkOS format). The "grant only what you hold" rule is worth keeping in mind if non-Admin team members are ever allowed to invite. |
| **Events wrapper**: one endpoint over Keycloak login events and admin events with date and type filters | `ExtEventsResource` | The query parameters of the team Activity Log (implementation §9.4). |
| **Hiding service accounts** from user lists | `OrgFilteringUserProvider` | Not reused. It replaced the JPA user provider (factory ID `jpa`), which is invasive. Keycloak's user search already excludes service accounts by default (implementation §5.2). |
| **Branding** as a realm attribute read by the login theme and passed to email templates; the logo attached inline to emails | `BrandingResource`, `EmailAttribute`, `EmailAttachment` | Kept as Auth.it built it (owner decision after step 0): the Keycloakify theme with its keycloakify patch, `_providerConfig.branding.login`, and the email attributes and attachment providers. Assets go into a table and are served by URL, not stored as base64 in the attribute. |
| **Event emails** (notify the user on credential changes and lockouts) | `eventEmail` feature | Out of scope. WorkOS has no equivalent setting. |
| **Live branding preview** as React mocks of the login pages and emails | `auth.it` `themes/screens/sso-kc.tsx`, `email-preview.tsx` | The P1 preview (implementation §6.2). |
| **UI components**: table with paging and filters, auth-method card, copy-and-reveal secret, modal, switch, colour picker, file picker, badges, detail headers | `apps/frontend/src/app/components` | Adapted in build step 2. The owner allowed copying (implementation §11.2). The Auth.it components are built on Headless UI; the TwerkOS UI uses Radix UI primitives, so behaviour and styling are ported onto Radix rather than copied as they are. |
| **Generated API clients**, one per API, with per-environment base URL and token | `openapi-config/`, `store/empty-apis/` | One generated client from `dashboard.yaml`. No per-environment token exchange is needed, because the master token administers every realm (UI-D2). |

## 2. Not carried forward

- **Deployment token exchange and per-cluster base URLs.** Auth.it ran each environment as a
  Phase Two cloud deployment. TwerkOS environments are realms of one Keycloak.
- **Billing, plans and custom domains via the cloud API.** Out of scope.
- **Direct use of the Keycloak and Phase Two admin APIs from the browser for every object.**
  Replaced by the dashboard API, which returns WorkOS's object format (UI-D5).

## 3. Defects found, so they are not repeated

**`authit-extensions`**:
- **Magic-link lifetime key.** The magic-link token lifetime is written to and read from a
  misspelled attribute (`tokenLifepan`), while the GET reports `tokenLifespan`. A changed lifetime
  never takes effect.
- **MFA type.** The type (`email` or `app`) is stored but nothing reads it.
- **Unvalidated feature updates.** Session values and password-policy rules are written without
  range checks, and the password-policy string is built by concatenating untrusted keys.
- **Branding images in realm attributes.** Images stored as base64 data URIs in a realm attribute
  enlarge the realm representation on every admin read and cache load.

**`auth.it`**:
- **Token refresh.**
  - The refresh path throws after a successful re-exchange, so the request still fails.
  - The exchange call passes the wrong argument name.
- **Environment switch.** The switch dispatches nothing: the action creators are called without
  `dispatch`, and the cache is not reset.
- **Generated clients.** Generated files are hand-patched, so the patches are lost on regeneration.
- **Feature naming.** `register` and `registration` are used inconsistently between path and schema.
- **Tests and CI.** No tests and no CI remain.

The TwerkOS build plan requires:
- tests for each of these areas: settings validation, token handling, environment switching;
- a contract test between the OpenAPI file and the resource classes;
- no hand edits to generated code.
