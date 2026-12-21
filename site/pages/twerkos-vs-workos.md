---
title: TwerkOS vs WorkOS, compared · TwerkOS
description: A side-by-side comparison of TwerkOS and WorkOS: hosting, pricing model, data location, SDK compatibility, products covered and support, including where WorkOS is the better choice.
link: TwerkOS vs WorkOS
---
# TwerkOS vs WorkOS

WorkOS is a managed service that covers more products and comes with support plans and an uptime SLA. TwerkOS is open source software you run yourself, on Keycloak. It answers part of the WorkOS API, so apps on the tested WorkOS SDKs move to it by changing configuration. Choose WorkOS if you want someone else to run it or you need the products TwerkOS lacks. Choose TwerkOS if you want the covered features on your own servers and with no usage-based fees.

| | WorkOS | TwerkOS |
|---|---|---|
| What it is | A managed identity service with its own API and SDKs | A Keycloak server with an extension that answers WorkOS's API |
| Hosting | Run by WorkOS. Nothing to operate | Run by you: a container image and a Postgres database, on any infrastructure ([production guide](docs/production.md)) |
| Pricing model | Usage-based: first 1 million monthly active users free, then per million; SSO and Directory Sync per connection; add-ons such as a custom domain and Audit Logs | No license fee (Apache 2.0). You pay for servers, the database and the time to run them |
| Data location | WorkOS's infrastructure | Your database, in the region you choose, with your own signing keys |
| SDKs | All WorkOS SDKs | Tested unchanged: `@workos-inc/node` 12.4.0 (and 12.3.0), `@workos-inc/authkit-nextjs` 4.6.3, `workos` for Python 10.9.0, `workos` for Ruby 11.1.0 and 5.26.0. Other SDKs call the same API but are not tested |
| Products covered | AuthKit, SSO, Directory Sync, Audit Logs, Radar, Fine-Grained Authorization, Vault, feature flags and more | AuthKit sign-in, User Management, Organizations, roles and permissions, invitations, SSO, Directory Sync for SCIM directories (Okta, Entra ID, generic SCIM), Admin Portal links for SSO, Directory Sync and domain verification, Events and webhooks ([supported operations](docs/supported-operations.md)) |
| Not covered | Not applicable | Google Workspace and HRIS directories, Audit Logs, Fine-Grained Authorization, Radar, Vault, feature flags, Connect and others answer 501 ([full list](docs/not-implemented.md)) |
| Admin | WorkOS's dashboard | An admin UI in WorkOS's terms, plus Keycloak's admin console ([differences](docs/admin-ui-differences.md)) |
| Customization | Dashboard settings, JWT templates, Actions | Keycloak's themes, settings and extension points (SPIs). No JWT templates or Actions |
| Support | Standard support free, Scale and Enterprise plans for a fee | Open source: GitHub issues and pull requests. No support plan |
| Uptime SLA | 99.99% uptime SLA on WorkOS's Annual Credits plan | None. Your uptime is what you run |
| Getting there | Not applicable | A migration imports one WorkOS environment with every ID kept ([guide](docs/migrating-from-workos.md)) |

WorkOS details are from [workos.com/pricing](https://workos.com/pricing), checked 16 December 2026.

## Where WorkOS is better

- **It is a managed service.** WorkOS operates the service. With TwerkOS that work is yours: a database to back up, nodes to upgrade, and someone to answer when sign-in fails at night.
- **It covers more products.** Google Workspace and HRIS directories, Audit Logs, Fine-Grained Authorization, Radar, Vault, feature flags, Widgets, Pipes and Connect are WorkOS products that TwerkOS does not implement.
- **It has an SLA and support plans.** TwerkOS has neither.
- **Every SDK is supported.** TwerkOS has been tested with the Node, Next.js, Python and Ruby SDKs only.
- **Dashboard features.** JWT templates, Actions, log streams and SMS MFA factors have no counterpart in TwerkOS.

## Where TwerkOS is better

- **Your infrastructure, your data.** Users, credentials, sessions and signing keys are in your database. You choose where it runs.
- **No usage-based fees.** Costs follow your servers, not your monthly active users or SSO connection count.
- **Open source, end to end.** TwerkOS and Keycloak are both Apache 2.0, with no closed core. You can read and change any part of it.
- **Keycloak underneath.** Keycloak has run in production since 2014, is OpenID certified and is a CNCF project. Sign-in, credentials, sessions and tokens are Keycloak's, and plain OpenID Connect, OAuth 2.0 and SAML apps can use the same environment as your WorkOS SDK apps.

## Moving between them

The migration from WorkOS keeps every `org_`, `user_`, `om_`, `conn_` and `directory_` ID, keeps users' passwords, and runs a live sync from WorkOS until you move DNS. Before the sync's tail ends (a day by default), rolling back is moving DNS back. Writes made on TwerkOS in that time are not copied to WorkOS. You can [try the import first](docs/migrating-from-workos.md#try-it-first) with an API key, without changing anything on WorkOS.

See also: [An open source WorkOS alternative](workos-alternative.md), [Keycloak vs WorkOS](keycloak-vs-workos.md).
