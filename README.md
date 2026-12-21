# TwerkOS

TwerkOS is a self-hosted, open-source stand-in for [WorkOS](https://workos.com), built on [Keycloak](https://keycloak.org) with [Phase Two's](https://phasetwo.io) extensions. Applications written
for WorkOS AuthKit and the WorkOS SDKs run against it by changing only their configuration, and teams
manage it from an admin UI that uses WorkOS's concepts and terms.

**Try it with your agent.** Paste this into Claude Code or another coding agent:

```
Start TwerkOS locally using the setup guide at https://raw.githubusercontent.com/xgp/TwerkOS/main/docs/quickstart.md
```

Or follow [the quickstart](docs/quickstart.md) yourself: one `docker run`, then the admin UI, a plain
OpenID Connect app and WorkOS's AuthKit example, in about ten minutes. The docs are also on
[twerk.dev](https://twerk.dev/).

[![A one-minute tour: the admin UI with two environments, organizations, branding the sign-in pages, a plain OpenID Connect app, WorkOS's AuthKit example on the unchanged SDK, and the user's sessions](docs/images/demo.gif)](docs/images/demo.mp4)

*A one-minute tour of the quickstart's demo, at 1.5× speed. [Full-quality video (MP4)](docs/images/demo.mp4).*

**Narrated videos:** [a three-minute walkthrough of TwerkOS](https://youtu.be/geaFM2q8nUs) ·
[migrating from WorkOS, in four and a half minutes](https://youtu.be/PWrVoE1HgZk) ·
[Directory Sync, in three and a half minutes](https://youtu.be/KTgUUGqxK2Y) ·
feature tours of [SSO](https://youtu.be/rpNpQNXBV4g), [sign-in methods](https://youtu.be/Y0e48zBADeI),
[organizations](https://youtu.be/SAeA5oU0xcs), [roles and permissions](https://youtu.be/k8I9XWm9atw),
[events and webhooks](https://youtu.be/MtiZo2_FdKc) and [branding](https://youtu.be/Yr8iJRtjUwE) ·
use cases: [TwerkOS in CI](https://youtu.be/i9wPS-htLfY) and
[self-hosted and air-gapped](https://youtu.be/iJ5EbTn5GVI) ·
[all of them, as a playlist](https://www.youtube.com/playlist?list=PLXvUguLTXIFE)

## Two more uses

- **A WorkOS stand-in for CI.** Start TwerkOS in the job with a template of the organizations,
  users, roles and keys your tests expect, and run your app's tests against it on the unchanged SDK:
  a fresh server per run, no shared staging environment, no API key in your CI secrets
  ([docs/ci-testing.md](docs/ci-testing.md), the example in [`demo/ci`](demo/ci)).
- **Self-hosted and air-gapped.** For customers who cannot use a hosted identity service, TwerkOS
  runs the WorkOS API inside their own network with no connection out
  ([docs/self-hosted-and-air-gapped.md](docs/self-hosted-and-air-gapped.md), checked by
  [`demo/air-gapped`](demo/air-gapped)).

## Deploy

Run it on a cloud platform with its own Postgres ([docs/deploy.md](docs/deploy.md)):

[![Deploy to Render](https://render.com/images/deploy-to-render-button.svg)](https://render.com/deploy?repo=https://github.com/xgp/TwerkOS)
[![Deploy on Railway](https://railway.com/button.svg)](https://railway.com/deploy/t8WBvx)

On Fly.io, `fly launch` with [deploy/fly/fly.toml](deploy/fly/fly.toml); on Coolify,
[deploy/coolify/twerkos.yaml](deploy/coolify/twerkos.yaml). Each environment needs a hostname of its
own, so add a custom domain before you create the first one.

---

## What is built, and how

[Keycloak](https://www.keycloak.org) is an open-source identity and access management server. It
keeps users, credentials and sessions. It runs sign-in for OpenID Connect, OAuth 2.0 and SAML
applications, and brokers sign-in to other identity providers. Everything in it can be extended
through service-provider interfaces (SPIs). TwerkOS uses
[Phase Two's Keycloak](https://github.com/p2-inc/phasetwo-containers), which adds organizations
(keycloak-orgs), an SSO setup wizard (idp-wizard), an Admin Portal, magic links and email themes. On
top of that, it adds one extension, an admin UI and a sign-in theme:

| WorkOS concept | In TwerkOS |
|---|---|
| Environment (Staging, Production) | A Keycloak realm, with its own hostname. A pre-matching filter routes WorkOS API paths (`/user_management/…`, `/organizations/…`) on that hostname to the realm |
| WorkOS API | The extension's REST resources, answering WorkOS's wire format (IDs, field order, errors, pagination), checked by acceptance suites through the unchanged SDKs. What it does not cover answers 501 ([not-implemented.md](docs/not-implemented.md)) |
| Users, organizations, memberships, roles | Keycloak users, Phase Two organizations and their roles, with WorkOS IDs and fields stored as attributes ([organizations.md](docs/organizations.md), [roles-and-permissions.md](docs/roles-and-permissions.md), [data-model.md](docs/data-model.md)) |
| AuthKit hosted sign-in | Keycloak authentication flows and a Keycloakify sign-in theme, bridged to WorkOS's `authorize` / `authenticate`. Codes use PKCE, and tokens are signed with the realm's keys ([authentication.md](docs/authentication.md)) |
| SSO connections, Admin Portal | Keycloak identity providers (SAML and OIDC), set up through Phase Two's idp-wizard and Admin Portal ([sso.md](docs/sso.md)) |
| Directory Sync (SCIM) | Phase Two's organization SCIM endpoint, on WorkOS's `/scim/v2.0/…` URL, with the extension's directory users, groups, group-to-role mappings, tokens and `dsync.*` events ([directory-sync.md](docs/directory-sync.md)) |
| Applications, API keys | Keycloak clients with `client_…` IDs; hashed `sk_…` keys in the extension's tables |
| Sessions, events, webhooks | The extension's own tables, fed by Keycloak's event listener; webhooks go through an outbox with retries ([events-and-webhooks.md](docs/events-and-webhooks.md)) |
| Dashboard and team | A React admin UI served by Keycloak from the master realm. Team members are master-realm users; their team roles grant Keycloak admin permissions on each environment |

![The admin UI: an organization's page, with its domain, policies and Admin Portal setup](docs/images/admin-organization.png)

It is checked with unchanged SDKs: `@workos-inc/node` 12.4.0 and `@workos-inc/authkit-nextjs` 4.6.3,
`workos` (Python) 10.9.0, `workos` (Ruby) 11.1.0 and 5.26.0, and `@workos-inc/node` 12.3.0 as a
regression pin. The claim covers the
operations in [supported-operations.md](docs/supported-operations.md); the last runs are in
[conformance/evidence/RESULTS.md](conformance/evidence/RESULTS.md).

## Why Keycloak

- **Open source core.** Keycloak is Apache-licensed and a CNCF project, with no per-user pricing and
  no closed core. TwerkOS is Apache-licensed too.
- **Security hardened over a decade.** Keycloak has been in production since 2014 at very large
  deployments. It has a public security process and regular releases. TwerkOS adds WorkOS's API on
  top of it; it does not replace Keycloak's credential, session or token handling.
- **Full protocol compliance.** OpenID Connect (Keycloak is OpenID certified), OAuth 2.0 with PKCE,
  SAML 2.0, identity brokering, WebAuthn passkeys and OTP. Applications that speak these protocols
  can use the same environment as WorkOS-SDK applications (step 4 of the quickstart does).
- **You own the stack.** It runs on your infrastructure, with your database, your signing keys and
  your users' data. You can extend any part of it with Keycloak's SPIs.

## Migrating from WorkOS

The admin UI's **Migration** section moves one WorkOS environment into a TwerkOS environment:
organizations, users, memberships, roles, domains, invitations, SSO connections, SCIM directories and
webhook endpoints, **keeping every WorkOS ID**, then follows the WorkOS Events API until you move DNS.
Users keep their passwords (imported bcrypt, argon2id or PBKDF2 hashes, and a check against WorkOS at
first sign-in). SSO connections keep their SP entity ID and keep working on an ACS URL on a hostname
you own; the others need one URL added by their IdP admin, with a prepared message. A SCIM
directory's IdP changes only its base URL when TwerkOS learns its WorkOS token. Apps keep their client
ID, stored IDs and, optionally, their API key. Sessions, MFA factors, OIDC client secrets and
non-SCIM directories do not move. The guide is [docs/migrating-from-workos.md](docs/migrating-from-workos.md).

**Try it before you decide.** A WorkOS API key is all it needs, and TwerkOS only reads with it: it
lists objects and follows the Events API, and writes nothing to WorkOS. Imports send no email,
invitation or webhook, and imported webhook endpoints stay disabled until cutover. Run the import into
a spare environment, see what came across and what each app and SSO connection would have to change,
then delete the environment ([Try it first](docs/migrating-from-workos.md#try-it-first)).

[![The Migration section's status page after an import: 118 records mirrored, the live sync following WorkOS](docs/images/admin-migration.png)](https://youtu.be/PWrVoE1HgZk)

*The migration video: the Migration section run against WorkOS's emulator, narrated. [Watch on YouTube](https://youtu.be/PWrVoE1HgZk).*

## Documentation

| Read | For |
|---|---|
| [docs/quickstart.md](docs/quickstart.md) | Try it locally, by hand or with a coding agent |
| [docs/deploy.md](docs/deploy.md) | Deploy to Render, Railway, Fly.io or Coolify |
| [docs/production.md](docs/production.md) | Host it in production: stateless Keycloak nodes, one database, scaling |
| [docs/docker.md](docs/docker.md) | The image, its settings and the first start (`quay.io/garth/twerkos`) |
| [docs/templates.md](docs/templates.md) | Environment templates: environments, users and team members from a JSON file |
| [docs/ci-testing.md](docs/ci-testing.md) | Testing in CI: a fresh TwerkOS per run, seeded from a template, on GitHub Actions, GitLab CI and others |
| [docs/self-hosted-and-air-gapped.md](docs/self-hosted-and-air-gapped.md) | Self-hosted and air-gapped: every outbound connection, moving the image in, internal CAs |
| [docs/migrating-from-workos.md](docs/migrating-from-workos.md), [docs/migration-connection-file.md](docs/migration-connection-file.md) | Moving a WorkOS environment in, with its IDs; the SSO connection file and its JSON Schema |
| [docs/supported-operations.md](docs/supported-operations.md), [docs/not-implemented.md](docs/not-implemented.md) | What the WorkOS API covers, and what it does not |
| [docs/authentication.md](docs/authentication.md) | Sign-in methods: passwords and their policy, Magic Auth, passkeys, social providers, MFA, sessions |
| [docs/organizations.md](docs/organizations.md) | Organizations: members and roles, invitations, switching organizations, domains and their policies |
| [docs/roles-and-permissions.md](docs/roles-and-permissions.md) | Roles and permissions: environment and organization roles, priority, the token's claims |
| [docs/branding.md](docs/branding.md) | Branding: the hosted pages and emails, the editor, SMTP and the email switches |
| [docs/events-and-webhooks.md](docs/events-and-webhooks.md) | Events and webhooks: the Events API, endpoints and signatures, deliveries and retries |
| [docs/sso.md](docs/sso.md) | Single Sign-On: SAML and OIDC connections, the setup wizard, sign-in by domain, JIT, requiring SSO |
| [docs/directory-sync.md](docs/directory-sync.md) | Directory Sync: setting up a SCIM directory, Okta and Entra ID, roles from groups, events |
| [docs/admin-ui-differences.md](docs/admin-ui-differences.md) | Where the admin UI differs from WorkOS's dashboard |
| [docs/data-model.md](docs/data-model.md) | What the extension stores, and what stays in Keycloak |
| [extension/README.md](extension/README.md) | The extension: settings, operator API, configuration keys |
| [.dev/](.dev/README.md) | For contributors: design decisions, specifications, plans and the development stack |

## Layout

| Path | What |
|---|---|
| `extension/` | The Keycloak provider JAR (Java 21, Keycloak 26.8.3, keycloak-orgs 0.210). Built to the Phase Two extension standards (`extension/README.md`, `extension/CLAUDE.md`). Routing filter, `workos` realm resource and operator API, JPA store, token issuer, hosted bridge, headless grants; management writes, roles, invitations, portal links, event log, webhook outbox, Keycloak event listener, purge job |
| `stack/` | Docker Compose for development: Postgres, Keycloak (Phase Two's image), Caddy (TLS), Mailpit. `setup/` builds the environments |
| `deploy/`, `render.yaml` | Cloud deployments: Fly.io, Coolify and Railway files, and Render's Blueprint at the root ([docs/deploy.md](docs/deploy.md)) |
| `Dockerfile`, `docker/` | The image, built from source on `quay.io/phasetwo/phasetwo-keycloak`, and a production Compose file with Postgres ([docs/docker.md](docs/docker.md)) |
| `demo/` | The quickstart's demo template and its OpenID Connect app ([docs/quickstart.md](docs/quickstart.md)); `demo/ci`, the CI example ([docs/ci-testing.md](docs/ci-testing.md)); `demo/air-gapped`, the check with no route out ([docs/self-hosted-and-air-gapped.md](docs/self-hosted-and-air-gapped.md)) |
| `apps/` | Scripts to fetch the upstream example app and WorkOS's custom-UI example, each with only its SDK pins changed; the org-switch harness app; the outbound-request observer |
| `conformance/` | Acceptance suites through the unchanged SDKs (`node:test`, Playwright driving Google Chrome; `sdk-latest/` for the latest Node set, `python/` for the Python SDK, `ruby/` for the Ruby SDK), evidence, report |
| `site/` | The website for GitHub Pages ([twerk.dev](https://twerk.dev/)): the landing page and `docs/` in the same style ([site/README.md](site/README.md)) |
| `tools/` | The webhook sample builder; the scripts behind the docs' screenshots, the demo video and the narrated walkthrough, migration and Directory Sync videos, and the feature videos with their example app, Kestrel (`tools/media/`) |
| `.dev/` | Contributor material: decisions, specifications, plans, the development stack's guide, captures |
| `bin/poc` | One entry point |

## Development

Contributors: start with [.dev/README.md](.dev/README.md), which indexes the design decisions, the
specifications and the development stack's guide.

Prerequisites: Docker, Java 21+, Maven, Node 22+, Google Chrome; `uv` and Python 3.13 for the Python suite.

```
bin/poc up          # build the extension, start the stack (https://env-a.localhost:8443, https://env-b.localhost:8443, http://localhost:8090)
bin/poc setup       # create environments env-a to env-d (with their roles and permissions) and the stand-in corporate IdP; writes local/stack.json (untracked: API keys)
bin/poc apps        # example app :3000 (env-a), :3001 (env-b), :3004 (env-c); switch harness :3002; custom UI :5176 (env-d)
bin/poc test        # all suites on the regression pins; writes conformance/evidence/twerkos/
SDK_SET=latest bin/poc apps && SDK_SET=latest bin/poc test   # the same on the latest SDK set; writes conformance/evidence/twerkos-latest/
bin/poc python      # the Python SDK suite against env-c; writes conformance/evidence/python/
bin/poc ruby        # the Ruby SDK suites (11.1.0 and 5.26.0) against env-d, in a container; writes conformance/evidence/ruby/
bin/poc emulator    # headless and directory-sync against @workos/emulate, for comparison
bin/poc down
```

`bin/poc setup` issues new API keys, so run `bin/poc apps` after it. The app servers trust the
stack's local CA through `NODE_EXTRA_CA_CERTS` (set by the scripts). Keycloak admin:
`https://kc.localhost:8443/admin` (admin/admin, local only). Mail: `http://127.0.0.1:18025`.

Test users (password `correct horse battery staple`): `dana@acme.test` (Acme admin, Umbrella and
Globex member), `solo@umbrella.test` (Umbrella admin), `nobody@example.test` (no organization);
at the corporate IdP: `sam@globex.test`, `gina@globex.test`, `ian@initech.test`, `olly@outside.test`.

Licence: Apache License 2.0, see `LICENSE`. The Phase Two extensions in the base image (keycloak-orgs and others) keep their own licences.
