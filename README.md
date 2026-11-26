# TwerkOS

A proof of concept: a Keycloak extension set that lets an application built on WorkOS AuthKit run
against Keycloak with Phase Two extensions, changing only its configuration. Target SDKs:
`@workos-inc/authkit-nextjs` 4.6.3 and `@workos-inc/node` 12.3.0, unchanged. The claim is limited to
the operations in [docs/supported-operations.md](docs/supported-operations.md).

| Read | For |
|---|---|
| [docs/user-guide.md](docs/user-guide.md) | URLs, accounts and walkthroughs for trying it locally |
| [docs/progress.md](docs/progress.md) | Status and the criterion-by-criterion results |
| [docs/data-model.md](docs/data-model.md) | What the extension stores, why each table exists, and what stays in Keycloak |
| [docs/decisions.md](docs/decisions.md) | Where the plan was open or wrong, and what was done instead |
| [docs/needs-owner.md](docs/needs-owner.md) | What only the owner can do |
| [conformance/evidence/RESULTS.md](conformance/evidence/RESULTS.md) | The last recorded run, this stack next to the WorkOS emulator |
| [docs/implementation-plan.md](docs/implementation-plan.md), `research-output/` | The plan and research this was built from |
| [docs/next-scope-analysis.md](docs/next-scope-analysis.md), [docs/next-scope-decisions.md](docs/next-scope-decisions.md), [docs/next-scope-agent-prompt.md](docs/next-scope-agent-prompt.md) | The next scope (toward a fuller WorkOS clone): analysis, the owner's decisions, and the implementing agent's brief |

## Layout

| Path | What |
|---|---|
| `extension/` | The Keycloak provider JAR (Java 21, Keycloak 26.8.2, keycloak-orgs 0.197). Routing filter, `workos` realm resource, JPA store, token issuer, hosted bridge, headless grants |
| `stack/` | Docker Compose: Postgres, Keycloak (+ Phase Two providers), Caddy (TLS), Mailpit. `setup/` builds the environments |
| `apps/` | Scripts to fetch the upstream example app and WorkOS's custom-UI example, each with only its SDK pins changed; the org-switch harness app; the outbound-request observer |
| `conformance/` | Acceptance suites through the unchanged SDKs (`node:test`, Playwright driving Google Chrome), evidence, report |
| `captures/` | Ground truth: real WorkOS public responses, emulator shapes, the TLS experiment |
| `bin/poc` | One entry point |

## Run it

Prerequisites: Docker, Java 21+, Maven, Node 22+, Google Chrome.

```
bin/poc up          # build the extension, start the stack (https://env-a.localhost:8443, https://env-b.localhost:8443, http://localhost:8090)
bin/poc setup       # create environments env-a, env-b, env-c and the stand-in corporate IdP; writes local/stack.json (untracked: API keys)
bin/poc apps        # example app :3000 (env-a), :3001 (env-b), :3004 (env-c); switch harness :3002; custom UI :5176 (env-d)
bin/poc test        # all suites against this stack; writes conformance/evidence/
bin/poc emulator    # the target-agnostic suites against @workos/emulate, for comparison
bin/poc down
```

`bin/poc setup` issues new API keys, so run `bin/poc apps` after it. The app servers trust the
stack's local CA through `NODE_EXTRA_CA_CERTS` (set by the scripts). Keycloak admin:
`https://kc.localhost:8443/admin` (admin/admin, local only). Mail: `http://127.0.0.1:18025`.

Test users (password `correct horse battery staple`): `dana@acme.test` (Acme admin, Umbrella and
Globex member), `solo@umbrella.test` (Umbrella admin), `nobody@example.test` (no organization);
at the corporate IdP: `sam@globex.test`, `gina@globex.test`, `ian@initech.test`, `olly@outside.test`.

Licence: Elastic License 2.0 (source-available).
