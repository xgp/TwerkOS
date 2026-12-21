---
title: An open source, self-hosted WorkOS alternative · TwerkOS
description: TwerkOS answers the WorkOS API on Keycloak, on your own servers. Apps on the WorkOS SDKs run by changing configuration, and a migration keeps every WorkOS ID and password.
link: WorkOS alternative
---
# An open source, self-hosted WorkOS alternative

TwerkOS is a server that answers the WorkOS API, built on [Keycloak](https://www.keycloak.org). You run it on your own infrastructure. Apps written for AuthKit and the WorkOS SDKs run against it by changing configuration: the API hostname, and the API key if you like. It is open source under the Apache License 2.0.

A migration copies one WorkOS environment into TwerkOS with every WorkOS ID kept, so the `org_`, `user_`, `om_` and `conn_` IDs in your database stay valid. Users keep their passwords.

It covers part of WorkOS, not all of it. Read [what is not implemented](#what-is-not-implemented) before you decide.

<div class="cta"><a class="btn primary" href="docs/quickstart.html">Quickstart</a><a class="btn" href="docs/migrating-from-workos.html">Migration guide</a></div>

## Who it suits

- Teams that use AuthKit sign-in, User Management, Organizations, roles and permissions, invitations, SSO and Directory Sync from SCIM identity providers, and want them on their own servers.
- Teams that want their users, credentials and signing keys in their own database, in a region they choose.
- Teams that already run Keycloak, or are ready to run it: TwerkOS is Keycloak with extensions, hosted the way Keycloak is hosted.
- Teams that want to extend sign-in themselves. Every part of Keycloak can be extended through its service-provider interfaces (SPIs).
- Teams that sell to customers who cannot use a hosted identity service: governments, healthcare, payments, closed and air-gapped networks ([self-hosted and air-gapped](self-hosted-workos.md)).
- Teams that want a WorkOS API in CI, started fresh for each test run ([WorkOS in CI](workos-in-ci.md)).

## Who it does not suit

- Teams that rely on Google Workspace or HRIS directories, Audit Logs, Fine-Grained Authorization, Vault, Radar or another WorkOS product that TwerkOS does not implement (the list is below).
- Teams that want a managed service with an uptime SLA and a support plan. TwerkOS is software you operate. Nobody runs it for you.
- Teams that do not want to run a database and a Java service, or keep them patched and backed up.
- Apps built on SDKs that have not been tested against it (see below). They may work, but nobody has checked.

## What works unchanged

TwerkOS covers AuthKit sign-in and the Organizations, User Management, roles, invitations, Directory Sync, Admin Portal link, Events and webhook operations. Directory Sync takes SCIM from Okta, Entra ID and other SCIM clients on WorkOS's own SCIM URLs ([Directory Sync](docs/directory-sync.md)). Acceptance suites run these unchanged SDKs against it:

| SDK | Version |
|---|---|
| `@workos-inc/node` | 12.4.0, and 12.3.0 as a regression pin |
| `@workos-inc/authkit-nextjs` | 4.6.3 |
| `workos` (Python) | 10.9.0 |
| `workos` (Ruby) | 11.1.0, and 5.26.0 |

The API answers in WorkOS's wire format: IDs, field order, errors and pagination. Events and webhooks are signed the way WorkOS signs them. The Go, PHP, Java, .NET and other SDKs call the same API but have not been run against TwerkOS. The browser SDKs `authkit-js` and `authkit-react` are not tested.

Because it is Keycloak underneath, apps that speak plain OpenID Connect, OAuth 2.0 or SAML can use the same environment. SAML and OIDC brokering, MFA (TOTP) and passkeys come from Keycloak.

The full list, operation by operation, is in [Supported operations](docs/supported-operations.md).

## What is not implemented

These WorkOS products have no routes in TwerkOS. Calls to them answer `501 unsupported_operation`, so an app gets one clear error, not a partial result.

- Directory Sync from Google Workspace and HRIS systems (SCIM directories are implemented)
- Audit Logs
- Fine-Grained Authorization (resource-scoped checks and role assignments). Roles and permissions (RBAC) are implemented.
- Groups
- Vault
- Radar
- Feature flags
- Widgets
- Pipes
- Connect (OAuth applications, M2M)
- Agents
- API keys for your app's own customers
- The older Passwordless API (Magic Auth is implemented)
- Waitlists, IT contacts and Stripe entitlements

Some dashboard features have no counterpart either, among them JWT templates, Actions, log streams and SMS MFA factors. The complete list, with the closest thing Keycloak or Phase Two offers for each, is in [What is not implemented](docs/not-implemented.md).

## How migration works

You run it from the admin UI's Migration section.

1. **Connect.** Paste a WorkOS API key. TwerkOS only reads with it: it lists objects and follows the Events API. It writes nothing to WorkOS.
2. **Import.** Organizations, users, memberships, roles, domains, pending invitations, SSO connections, SCIM directories and webhook endpoints come across with their IDs. Imports send no email, invitation or webhook. Imported webhook endpoints stay disabled until cutover.
3. **Sync.** TwerkOS follows the WorkOS Events API, so changes made on WorkOS keep arriving until you are ready.
4. **Cut over.** Work through a checklist built from live state, then move DNS. The sync keeps following WorkOS for a day by default. Until then, rolling back is moving DNS back.

Passwords move as exported bcrypt, argon2id or PBKDF2 hashes. Without a hash, a user's first sign-in checks the password with WorkOS once. An SSO connection on a hostname you own moves with DNS. Any other needs one URL added by the customer's IdP admin, and TwerkOS writes the message for them. A SCIM directory's IdP changes its base URL; TwerkOS learns the IdP's existing token by checking it with WorkOS the first time the IdP uses it.

Some things do not move, because WorkOS does not release them: sessions and refresh tokens, TOTP factors, OIDC client secrets, Audit Logs and event history. Users sign in again and enroll in MFA again. Google Workspace and HRIS directories stay on WorkOS.

You can try the import first against a spare environment. It needs only an API key and changes nothing on WorkOS. See [Try it first](docs/migrating-from-workos.md#try-it-first).

## Next steps

- [Quickstart](docs/quickstart.md): run TwerkOS on your laptop in about ten minutes.
- [Migrating from WorkOS](docs/migrating-from-workos.md): the full guide.
- [Hosting it in production](docs/production.md): stateless nodes and one Postgres database.
- [TwerkOS vs WorkOS](twerkos-vs-workos.md): a side-by-side table, including where WorkOS is the better choice.
