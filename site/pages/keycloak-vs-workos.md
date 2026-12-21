---
title: Keycloak vs WorkOS, and the bridge between them · TwerkOS
description: Keycloak is open source identity software you run. WorkOS is a managed API with B2B concepts like organizations and SSO connections. TwerkOS is Keycloak that answers WorkOS's API.
link: Keycloak vs WorkOS
---
# Keycloak vs WorkOS

Keycloak is open source identity and access management software that you run yourself. WorkOS is a managed service with an API and SDKs built around B2B concepts: organizations, memberships, SSO connections and an Admin Portal for your customers' IT admins. If you like Keycloak's openness but your app is written for WorkOS, or you want WorkOS's concepts on your own servers, TwerkOS sits between them: it is Keycloak, with WorkOS's API and terms on top.

## The two, side by side

| | Keycloak | WorkOS |
|---|---|---|
| What it is | An identity server: users, credentials, sessions, sign-in for OpenID Connect, OAuth 2.0 and SAML apps, and brokering to other identity providers | A managed API and SDKs for sign-in, organizations, SSO and more |
| How your app talks to it | Standard protocols (OpenID Connect, OAuth 2.0, SAML) and Keycloak's admin REST API | WorkOS's REST API and SDKs |
| Main concepts | Realms, clients, users, identity providers, authentication flows | Environments, organizations, memberships, roles, SSO connections, Admin Portal |
| Hosting | You run it | WorkOS runs it |
| License and price | Apache 2.0, a CNCF project, no per-user pricing | Usage-based |
| Extending it | Service-provider interfaces (SPIs) for any part of it, and themes | Dashboard settings, JWT templates and Actions |

Keycloak has run in production since 2014, has a public security process and regular releases, and is OpenID certified. Choosing plain Keycloak means writing your app against standard protocols and Keycloak's own model. If your app already uses the WorkOS SDKs, that is a rewrite of its sign-in and organization code.

## TwerkOS: Keycloak with WorkOS's API

TwerkOS runs [Phase Two's Keycloak](https://github.com/p2-inc/phasetwo-containers), which adds organizations, an SSO setup wizard, an Admin Portal, magic links and email themes. On top it adds one extension that answers the WorkOS API in WorkOS's wire format, an admin UI in WorkOS's terms, and a sign-in theme. Each WorkOS concept maps to a Keycloak one:

| WorkOS concept | In TwerkOS |
|---|---|
| Environment (Staging, Production) | A Keycloak realm, with its own hostname |
| WorkOS API | The extension's REST resources, in WorkOS's wire format |
| Users, organizations, memberships, roles | Keycloak users and Phase Two organizations and roles, with WorkOS IDs stored as attributes |
| AuthKit hosted sign-in | Keycloak authentication flows and a sign-in theme |
| SSO connections, Admin Portal | Keycloak identity providers (SAML and OIDC), set up through Phase Two's SSO wizard and Admin Portal |
| Applications, API keys | Keycloak clients with `client_` IDs, and hashed `sk_` keys |
| Events, webhooks | The extension's own tables, fed by Keycloak's event listener, with retries |
| Dashboard | An admin UI served by Keycloak |

So you get both at once:

- **From Keycloak:** your own servers and database, Apache 2.0, sign-in, credentials, sessions and token handling, SAML and OIDC brokering, MFA and passkeys, and SPIs to extend it. Plain OpenID Connect and SAML apps can use the same environment.
- **From WorkOS:** the API your app already calls, tested with the unchanged `@workos-inc/node`, `@workos-inc/authkit-nextjs`, Python `workos` and Ruby `workos` SDKs, and the concepts your team already knows.

TwerkOS does not cover all of WorkOS. Google Workspace and HRIS directories, Audit Logs, Fine-Grained Authorization, Radar, Vault and other products answer 501. See [what is not implemented](docs/not-implemented.md) and [where WorkOS is still the better choice](twerkos-vs-workos.md#where-workos-is-better).

## If you are on WorkOS today

A migration imports one WorkOS environment into TwerkOS with every ID and password kept, then follows WorkOS's Events API until you move DNS. You can try it first with an API key, without changing anything on WorkOS.

- [Quickstart](docs/quickstart.md): run it on your laptop in about ten minutes.
- [Migrating from WorkOS](docs/migrating-from-workos.md)
- [What is stored where](docs/data-model.md): the extension's tables, and what stays in Keycloak.
- [An open source WorkOS alternative](workos-alternative.md): who TwerkOS suits, and who it does not.
