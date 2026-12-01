# Admin UI (WorkOS dashboard clone): specifications

The next phase gives adopters an administrative UI that works like the WorkOS dashboard, so that
moving from WorkOS does not mean learning Keycloak's admin console. Nothing here is built yet.
These documents are the specification a coding agent builds from.

| Read | For |
|---|---|
| [workos-dashboard-spec.md](workos-dashboard-spec.md) | What the WorkOS dashboard does, page by page: fields, defaults, rules, confirmations. Observed in a WorkOS staging environment and checked against the WorkOS docs. Each area is marked P1, P2 or Out. |
| [keycloak-implementation-spec.md](keycloak-implementation-spec.md) | How each part is built on Keycloak, Phase Two's extensions and this repository's extension. Decisions UI-D1 to UI-D10, every "Differs from WorkOS" point, and the owner's decisions on the open questions. |
| [build-plan.md](build-plan.md) | Ordered steps with deliverables and tests, starting with step 0, which validates the assumptions on the local stack. |
| [validation.md](validation.md) | Step 0: the eleven assumptions checked on the local stack, with evidence, and the spec corrections they caused. |
| [authit-review.md](authit-review.md) | What the earlier Auth.it UI and extensions contribute, and the defects not to repeat. |

## The shape of the solution

- **One single-page app**, served by Keycloak from the master realm at
  `/realms/master/twerkos/`. Team members sign in to the master realm. Team roles (Admin,
  Developer, Sandbox Developer, Support, Support Viewer) are master composite roles over each
  environment realm's admin roles.
- **One environment is one realm**, as it already is for the WorkOS-compatible API. A new setting
  marks each environment as staging or production.
- **A dashboard API inside the existing extension** (`/admin/realms/{realm}/workos/dashboard/…`)
  returns WorkOS-shaped objects through the same services as the public API. It authenticates with
  Keycloak admin tokens, never with API keys.
- **Configuration before code.** Sign-in methods are switched in the environment's Keycloak browser
  flow. The password policy, registration, locales, SMTP, client session lifetimes and CORS are
  Keycloak's own settings. Branding uses the Keycloakify login theme copied from Auth.it, driven by
  one JSON realm attribute. SSO setup uses Phase Two's idp-wizard.
- **Small extensions where needed:**
  - two policy authenticators (domain and organization policies, MFA);
  - two password-policy providers (zxcvbn score, breached passwords);
  - a passkey-prompt required action;
  - a sign-up gate authenticator (invite-only sign-up);
  - the login theme and email branding providers copied from Auth.it;
  - an asset store;
  - the redirect wildcard matcher;
  - dashboard-only views over data the extension already keeps (events, webhook deliveries, API
    keys).

## Scope

- **In P1**: Overview, Organizations (policies, JIT, domains, members, invitations, custom roles,
  setup links, SSO connection view), Users, Authentication (methods, providers, features),
  Authorization, Applications, API keys, Branding, Emails (configuration, SMTP), Events, Webhooks,
  Admin Portal settings, Domains (read-only), and Team settings with the Activity Log.
- **In P2**: impersonation, JWT templates, the real-theme preview and Split layout, SSO sign-in
  consent, attribute and group-role mapping, SSO sessions, the email log, analytics, IdP
  attributes, Test SSO, search, and more OAuth providers.
- **Out**: the products already listed in [not-implemented.md](../not-implemented.md) §1, plus
  projects, billing, custom email API providers, email suppressions and WorkOS's notifications.
