# Admin UI: where it differs from WorkOS

Where the admin UI behaves differently from WorkOS's dashboard, and why. A difference is either
explained in the admin UI's own help text or listed here. Section numbers refer to the admin UI's
implementation specification, which contributors find in
[.dev/admin-ui/keycloak-implementation-spec.md](../.dev/admin-ui/keycloak-implementation-spec.md).

## Not shown in the UI

| Area | Difference | Spec | Why |
|---|---|---|---|
| Team | One Keycloak installation is one team. There are no projects; every environment belongs to the one implicit project. | §1 UI-D2 | Team members are master-realm users (owner decision §11.1). |
| Team | The Admin team role also holds administration rights in the master realm (`create-realm`, master `manage-users`, `view-users`, `view-events`, `view-realm`), so an Admin can use Keycloak's admin console there. | §1 UI-D3 | Keycloak's cross-realm administration is granted from master. The owner kept the master realm (§11.1). |
| Sign-in pages | The hosted sign-in pages are Keycloak's login theme (`twerkos`, copied from Auth.it) with the environment's branding, not AuthKit's React pages. The sequence (email first, then a method) is AuthKit's ([authentication.md](authentication.md)). | §4 UI-D7, §6 | Keycloak renders every hosted page. |
| Domain policy | A sign-in method that a domain policy does not allow can still be offered by the sign-in page when the theme does not hide it; it is then refused after use (`policy_method_not_allowed`) with a message. | §4.4 | Keycloak lists a flow's alternatives for everyone; the check runs after the method (D-60). |
| Users | Users who signed in before the sign-in count existed show "Inactive" until their next sign-in. | §5.2 | The count starts with the extension version that keeps it (D-58). |
| Invitations | An invitation of an address without an account has no user page until it is accepted: the user is created at acceptance, where WorkOS creates it with the invitation. The organization's Users tab shows it as a Pending row. | §5.5 | D-31, validated in step 0 (check 7). |
| Roles | Role priority, the default role and role deletion now behave as WorkOS's; D-34's fixed priority is gone. Listed for the record: there is no remaining difference ([roles-and-permissions.md](roles-and-permissions.md)). | §5.6 | D-59. |
| SSO connections | Guided setup is Phase Two's idp-wizard, not WorkOS's provider-specific screens; its provider list is idp-wizard's. The connection ID is the extension's `conn_…` mapping of the identity provider alias ([sso.md](sso.md)). | §5.7 UI-D8 | Configuration first: the wizard exists. |
| SSO connections | A connection is Active only when the identity provider is enabled and configured (SAML: SSO URL and certificate; OIDC: issuer and client ID). The Sessions tab and attribute-mapping editing are P2. | §5.7 | D-64. |
| Branding ([branding.md](branding.md)) | Custom CSS targets the theme's `data-element` attributes; WorkOS's `data-hak-page` selectors do not exist. | §6 | The theme is not AuthKit. The editor's help names the `data-element` values. |
| Branding | Colours and fonts apply to the Admin Portal; the SSO setup wizard shows the logo and the display name only and keeps Phase Two's palette. | §6 | idp-wizard 0.63 reads only those keys (validated in step 0). |
| Emails | Emails → Events (the delivery log) is P2; when built it records `submitted` or `failed`, with no Delivered or Bounced status and no suppressions, because SMTP gives no delivery feedback. | §8 | SMTP only. |

## Also different, decided while building

| Area | Difference | Decision |
|---|---|---|
| Environments | An environment's name is its own (`_providerConfig.workos.environment-name`); the branding display name does not rename it. | D-63 |
| Events | The event log keeps 30 days (WorkOS's dashboard documents 90). Finished webhook deliveries are kept 30 days. | D-64 |
| Webhooks | Test events are synthetic payloads with the keys of WorkOS's event schemas; they are deliveries only, not events of the log. | D-64 |
| Emails | There is no "Default (installation)" provider: an environment without SMTP sends no email, and the card says so. | D-64 |
| Activity Log | Entries are Keycloak admin events, named with WorkOS-style action names by a table in the admin UI; actions with no WorkOS counterpart get names of the same form (`user.updated_branding`), and Keycloak's own admin-console events are `keycloak.<operation>_<type>`. Sign-ins of team members (`user.login_succeeded`) are not listed: they are login events, not admin events. The Source filter offers Dashboard UI, Keycloak admin console and API (no MCP). | D-65 |
| Team | Revoking access removes the team role and ends the member's sessions; the master user remains unless the invitation was never accepted. Invitations are Keycloak's execute-actions email (set a password, verify the email), valid 7 days. | D-65 |
| Team | The team name and the Admin Portal support email are saved by an Admin (master `manage-users`); the support email is written to every environment whose settings the Admin can change. | D-65 |
| Impersonation | The impersonated sign-in goes through the application's Initiate login URI and its own authorize request, so the application must have one; the session lasts 60 minutes and reports `authentication_method: Impersonation`. | D-66 |
| Directory Sync | An organization has at most one directory, set up from its Features card ("Set up") or by the IT admin through the Admin Portal; WorkOS's dashboard can add several. The directory's page has Users, Groups, Role assignment, Attributes, Tokens, Settings, Events and Delete tabs. | D-104, D-105 |
| Directory Sync | Guided setup for the IT admin is idp-wizard's SCIM wizard (Okta, Entra ID or generic SCIM), not WorkOS's portal screens. Before a directory exists the link opens the wizard's provider list, which offers SSO too. A directory the wizard makes is `generic scim v2.0` until Okta's first request names it, or until the Settings tab changes the type (Entra ID sends nothing that tells). The wizard shows Phase Two's SCIM URL, which works as WorkOS's does. | D-107 |
| Directory Sync | The Settings tab adds Phase Two's five SCIM switches (enabled, email as username, link IdP, adopt federated users, manage all users) beside the name and type. | D-105 |
| Directory Sync | Tokens are generated here (`se_…`, shown once, two at most); for a migrated directory the IdP's WorkOS token can also be entered, and is checked with WorkOS first. | D-89, D-120 |
| Directory Sync | The Events tab is the Events page limited to `dsync.*` events of the directory's organization since the directory was made: events carry the organization, not the directory. | D-105 |
| Directory Sync | Attribute mappings and the environment's custom attributes (Authentication → Directory Sync) apply to a user on the IdP's next write of that user; saving does not recompute existing users. | D-104 |
| Directory Sync | A directory-managed membership shows a "Directory managed" badge. When the directory maps groups to roles, the membership's role cannot be edited here; removing the membership is refused with WorkOS's message. | D-106 |
| Directory Sync | Migration → Directories lists each migrated directory: its WorkOS and new SCIM URLs, what the IdP admin changes, the token's status, mapped users and groups, and group-to-role mappings inferred from the imported roles, which the operator confirms. | D-122, D-123 |
| Analytics | Counted from the application sessions of this server (UTC), not from an analytics pipeline; a user is new in the period their account was created. | D-66 |
| Emails → Events | Statuses are Submitted, Failed and Not sent (the type is switched off): SMTP gives no delivery feedback. | D-66 |

## Shown in the UI's help text

| Difference | Spec | Where |
|---|---|---|
| The password policy applies at sign-up, reset and to passwords set by an admin. | §4.1 | Methods → Email + Password dialog |
| The breached-password check fails open when the API is unreachable. | §4.2 | Methods → Email + Password dialog |
| MFA Off still asks users who enrolled an authenticator app for a code (D-27). | §4.3 | Features → Multi-Factor Authentication |
| There are no shared demo credentials. | §4.5 | Providers |
| Sign-in pages are always hosted; there is no headless-only switch. | §4.6 | Features → Hosted UI |
| Languages without a translation fall back to English. | §4.6 | Features → Localization |
| Admin Portal return and success URLs are stored, not yet used. | §5.8 | Admin Portal ("Not yet used") |
| An API key is shown once; the server keeps a hash. | §7 | API Keys, Create API key |
| SMTP only; API providers are reached through their SMTP credentials. | §8 | Emails → Providers |
| Custom domains are an operator task. | §9.3 | Domains |
| The dashboard's own sign-in (SSO, required MFA) is configured in Keycloak's admin console. | §10 | Team settings → Authentication |
| Your own name, password and MFA are changed in Keycloak's account console. | §10 | Account |
