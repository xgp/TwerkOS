# Admin UI: specifications

The admin UI gives adopters an administrative UI that uses WorkOS's concepts and terms, so that
moving from WorkOS does not mean learning Keycloak's admin console. It is built; these documents are
the specification it was built from.

![The admin UI's overview of the Staging environment](../../docs/images/admin-overview.png)

| Read | For |
|---|---|
| [keycloak-implementation-spec.md](keycloak-implementation-spec.md) | What each area of the admin UI does and how it is built on Keycloak, Phase Two's extensions and this repository's extension. Decisions UI-D1 to UI-D10, every "Differs from WorkOS" point, and the owner's decisions on the open questions. |
| [build-plan.md](build-plan.md) | Ordered steps with deliverables and tests, starting with step 0, which validates the assumptions on the local stack. |
| [validation.md](validation.md) | Step 0: the eleven assumptions checked on the local stack, with evidence, and the spec corrections they caused. |
| [authit-review.md](authit-review.md) | What the earlier Auth.it UI and extensions contribute, and the defects not to repeat. |

## The structure of the solution

- **One single-page app**, served by Keycloak from the master realm at
  `/realms/master/twerkos/`. Team members sign in to the master realm. Team roles (Admin,
  Developer, Sandbox Developer, Support, Support Viewer) are master composite roles over each
  environment realm's admin roles.
- **One environment is one realm**, as it already is for the WorkOS-compatible API. A new setting
  marks each environment as staging or production.
- **A dashboard API inside the existing extension** (`/admin/realms/{realm}/workos/dashboard/…`)
  returns objects in WorkOS's format through the same services as the public API. It authenticates with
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
- **Out**: the products already listed in [not-implemented.md](../../docs/not-implemented.md) §1, plus
  projects, billing, custom email API providers, email suppressions and WorkOS's notifications.
