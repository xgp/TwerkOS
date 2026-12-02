# TwerkOS

A proof of concept, in two scopes so far: a Keycloak extension set that lets an application built on WorkOS AuthKit run
against Keycloak with Phase Two extensions, changing only its configuration, and that answers the
WorkOS Organizations, User Management, roles, invitations, Admin Portal link, Events and webhook
operations on top of the same Keycloak and Phase Two data.

Unchanged SDKs it is checked with: `@workos-inc/node` 12.4.0 and `@workos-inc/authkit-nextjs` 4.6.3
(latest), `workos` (Python) 10.9.0, and `@workos-inc/node` 12.3.0 as a regression pin. The claim is
limited to the operations in [docs/supported-operations.md](docs/supported-operations.md). What is
missing is in [docs/not-implemented.md](docs/not-implemented.md).

| Read | For |
|---|---|
| [docs/user-guide.md](docs/user-guide.md) | URLs, accounts and walkthroughs for trying it locally |
| [docs/progress.md](docs/progress.md) | Status and the criterion-by-criterion results, for the proof of concept and the next scope |
| [docs/next-scope-criteria.md](docs/next-scope-criteria.md) | The next scope's acceptance criteria and what the real captures corrected |
| [docs/data-model.md](docs/data-model.md) | What the extension stores, why each table exists, and what stays in Keycloak |
| [docs/decisions.md](docs/decisions.md) | Where the plan was open or wrong, and what was done instead |
| [docs/needs-owner.md](docs/needs-owner.md) | What only the owner can do |
| [conformance/evidence/RESULTS.md](conformance/evidence/RESULTS.md) | The last recorded runs: regression pins, latest SDK set, Python |
| [docs/admin-ui/](docs/admin-ui/README.md) | The next phase, not built yet: a WorkOS-style admin UI on Keycloak. The specifications and the build plan |
| [docs/implementation-plan.md](docs/implementation-plan.md), `research-output/` | The plan and research this was built from |
| [docs/next-scope-analysis.md](docs/next-scope-analysis.md), [docs/next-scope-decisions.md](docs/next-scope-decisions.md), [docs/next-scope-agent-prompt.md](docs/next-scope-agent-prompt.md) | The next scope (management writes, roles, invitations, Admin Portal, events and webhooks), now built: the analysis, the owner's decisions with their outcome, and the brief the work was done to |

## Layout

| Path | What |
|---|---|
| `extension/` | The Keycloak provider JAR (Java 21, Keycloak 26.8.2, keycloak-orgs 0.200). Built to the Phase Two extension standards (`extension/README.md`, `extension/CLAUDE.md`). Routing filter, `workos` realm resource and operator API, JPA store, token issuer, hosted bridge, headless grants; management writes, roles, invitations, portal links, event log, webhook outbox, Keycloak event listener, purge job |
| `stack/` | Docker Compose for development: Postgres, Keycloak (Phase Two's image), Caddy (TLS), Mailpit. `setup/` builds the environments |
| `Dockerfile`, `docker/` | The image, built from source on `quay.io/phasetwo/phasetwo-keycloak`, and a production Compose file with Postgres ([docs/docker.md](docs/docker.md)) |
| `demo/` | The quickstart's demo template and its OpenID Connect app ([docs/quickstart.md](docs/quickstart.md)) |
| `apps/` | Scripts to fetch the upstream example app and WorkOS's custom-UI example, each with only its SDK pins changed; the org-switch harness app; the outbound-request observer |
| `conformance/` | Acceptance suites through the unchanged SDKs (`node:test`, Playwright driving Google Chrome; `sdk-latest/` for the latest Node set, `python/` for the Python SDK), evidence, report |
| `captures/` | Ground truth: real WorkOS responses (`workos-real/next-scope/` for writes, roles, invitations, events and webhook deliveries), emulator shapes, the TLS experiment |
| `bin/poc` | One entry point |

## Try it

[docs/quickstart.md](docs/quickstart.md) takes about ten minutes, with Docker and Node only:

- one `docker run` with the embedded database and a demo template (Staging and Production
  environments, organizations, users, a team);
- the admin UI;
- a plain OpenID Connect app on Keycloak's standard flow;
- WorkOS's AuthKit Next.js example on the unchanged WorkOS SDK.

It ends with a prompt to hand the whole setup to a coding agent. To run the image in production, see
[docs/docker.md](docs/docker.md).

## Run it (development)

Prerequisites: Docker, Java 21+, Maven, Node 22+, Google Chrome; `uv` and Python 3.13 for the Python suite.

```
bin/poc up          # build the extension, start the stack (https://env-a.localhost:8443, https://env-b.localhost:8443, http://localhost:8090)
bin/poc setup       # create environments env-a to env-d (with their roles and permissions) and the stand-in corporate IdP; writes local/stack.json (untracked: API keys)
bin/poc apps        # example app :3000 (env-a), :3001 (env-b), :3004 (env-c); switch harness :3002; custom UI :5176 (env-d)
bin/poc test        # all suites on the regression pins; writes conformance/evidence/twerkos/
SDK_SET=latest bin/poc apps && SDK_SET=latest bin/poc test   # the same on the latest SDK set; writes conformance/evidence/twerkos-latest/
bin/poc python      # the Python SDK suite against env-c; writes conformance/evidence/python/
bin/poc emulator    # the target-agnostic suites against @workos/emulate, for comparison
bin/poc down
```

`bin/poc setup` issues new API keys, so run `bin/poc apps` after it. The app servers trust the
stack's local CA through `NODE_EXTRA_CA_CERTS` (set by the scripts). Keycloak admin:
`https://kc.localhost:8443/admin` (admin/admin, local only). Mail: `http://127.0.0.1:18025`.

Test users (password `correct horse battery staple`): `dana@acme.test` (Acme admin, Umbrella and
Globex member), `solo@umbrella.test` (Umbrella admin), `nobody@example.test` (no organization);
at the corporate IdP: `sam@globex.test`, `gina@globex.test`, `ian@initech.test`, `olly@outside.test`.

Licence: Apache License 2.0, see `LICENSE`. The Phase Two extensions in the base image (keycloak-orgs and others) keep their own licences.
