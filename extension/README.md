# keycloak-workos-compat

A Keycloak extension that serves the WorkOS AuthKit and User Management API from a realm, on top of
the Phase Two extensions, so that an application written against the WorkOS SDKs runs unchanged.
It is the provider JAR of the TwerkOS proof of concept; the repository README describes the whole
project, and `../docs/supported-operations.md` lists every operation and its limits.

## Quick start

```
../bin/poc up        # builds this JAR, starts Keycloak with the Phase Two extensions, Postgres, Mailpit, Caddy
../bin/poc setup     # creates the local environments
../bin/poc test      # the acceptance suite, through the unchanged WorkOS SDKs
```

The stack mounts `target/keycloak-workos-compat.jar` into the server's `providers/` directory
(`../stack/docker-compose.yml`).

## Compatibility

| | Version |
|---|---|
| Keycloak | 26.8.2 |
| keycloak-orgs (required at runtime, `provided` here) | 0.197 |
| Java | 21 |

## Install

Put the JAR in Keycloak's `providers/` directory beside the Phase Two extensions and run
`kc.sh build`. Keycloak's own `organization` feature must be disabled; Phase Two organizations
replace it.

## Build, format, test

```
mvn clean install                               # unit tests and the container tests (Docker required)
mvn test -Dtest=WorkOSApiTest#createGetListDeleteOrganization
mvn verify -Pcypress-tests,integration-tests    # what CI runs: adds coverage and the database matrix
mvn spotless:apply                              # google-java-format; checked at compile
```

Run Maven on JDK 21.

## Features

### An environment

A realm becomes a WorkOS environment when it is bound to a hostname. Requests for that hostname on
WorkOS root paths (`/user_management/...`, `/organizations`, ...) are routed to the realm; the API
answers on no other host. Applications (client IDs) and API keys belong to one environment.

### Operator API

`/admin/realms/{realm}/workos`, with a Keycloak admin token. Reads need `view-realm`, writes
`manage-realm`. Every write raises an admin event (resource types `WORKOS_*`).

| Method | Path | Description | Success |
|---|---|---|---|
| GET | `environment` | The environment: `{id, type, realm, hostname, origin}`; 404 when the realm is not an environment | 200 |
| PUT | `environment` | Bind the realm: `{"hostname", "origin"}`. Gives it an `environment_…` ID (once), enables the event listener, creates the default role and the admin UI's team role grants. Safe to repeat | 204 |
| GET | `config` | The settings that are set: `{"config": {...}}` | 200 |
| PUT | `config` | Set settings. A null value removes a key; absent keys are left alone; an unknown key is refused | 204 |
| DELETE | `config` | Remove every setting | 204 |
| POST | `applications` | Create or update an application: `{"client_id", "name", "redirect_uris", "logout_redirect_uris", "initiate_login_uri"}` | 201, `Location` |
| POST | `api-keys` | Create an API key: `{"name"}`. The response is the only place the value appears | 201, `Location` |
| PUT | `organizations/{orgId}/domains/{domain}/verified` | Mark a domain of a Phase Two organization verified by hand | 204 |
| POST | `purge` | Run the purge now; returns rows deleted per table | 200 |
| POST | `reconcile` | Settle invitations and organizations against Phase Two now | 204 |
| GET | `environments` | On the admin realm only (`/admin/realms/master/workos/environments`): the environments the caller can see, `{object: "list", data: [{id, name, type, realm, hostname}]}`. Any admin token; filtered as Keycloak filters its realm list | 200 |
| GET | `team` | On the admin realm only: `{object: "team", name, member_count}` for the admin UI's team menu; 403 for a caller without a `dashboard-*` role | 200 |
| * | `dashboard/…` | The admin UI's API (`src/main/resources/openapi/dashboard.yaml`); each route checks one permission area of `../docs/admin-ui/keycloak-implementation-spec.md` §2.2 | |

### Settings of an environment

Realm attributes named `_providerConfig.workos.<key>`, written through `config` above.

| Key | Default | Description |
|---|---|---|
| `default-role` | `member` | Slug of the role a new membership receives when none is given |
| `multiple-roles` | `true` | `false` limits a membership to one role |
| `domain-uniqueness` | on | `off` lets several organizations verify one domain, as WorkOS does |
| `dns-resolver` | system | Resolver for domain verification, e.g. `dns://10.0.0.2:53` |
| `invitation-url` | hosted sign-in | Application URL an invitation link points at |
| `default-client-id` | first application | Client ID for links that name no application |
| `webhooks.allow-http` | `false` | `true` accepts `http://` webhook endpoints (local development) |
| `webhooks.retry-seconds` | `5,30,120,600,3600,14400,43200` | Seconds before retry 1, 2, 3...; the last value repeats |
| `access-token-seconds` | `300` | Lifetime of a session access token |
| `session-max-seconds` | `2592000` (30 days) | Maximum lifetime of a session |
| `password-reset-url` | none | Application URL a password reset link points at; the token is appended |
| `environment-type` | `staging` | `staging` or `production`; drives the admin UI's staging and production rules, and the Sandbox Developer team role |

`_providerConfig.workos.hostname` is the binding itself and is set by `PUT environment`;
`_providerConfig.workos.environment-id` is the environment's ID, set once at the first binding.

### Team roles of the admin UI

Binding an environment, and changing its `environment-type`, maintains five composite realm roles in
the master realm: `dashboard-admin`, `dashboard-developer`, `dashboard-sandbox-developer`,
`dashboard-support`, `dashboard-support-viewer`. Each grants a fixed set of the environment's
`<realm>-realm` client roles (`core/TeamRoles`, admin UI spec UI-D3). A master user holding one is a
team member of the admin UI (`../dashboard`).

Attributes named `workos.*` on users, organizations, roles, clients and identity providers are not
settings: they hold the WorkOS data kept on those objects (`../docs/data-model.md`).

### Server settings

| Environment variable | Default | Description |
|---|---|---|
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_THREADS` | `4` | Size of the background pool |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_HOST_RELOAD_SECONDS` | `15` | How often host bindings are re-read |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_OUTBOX_INTERVAL_MILLIS` | `1000` | Pause between webhook outbox runs |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_PURGE_INTERVAL_SECONDS` | `3600` | Pause between purge runs |

### WorkOS API

Served at the environment's hostname on WorkOS's own paths, authenticated by the environment's API
key. The operations, their limits and the known gaps are in `../docs/supported-operations.md`;
anything else under a WorkOS root path answers 501 `unsupported_operation`. The contract is
WorkOS's (their published OpenAPI document), so this extension publishes none of its own.

### Events and webhooks

Writes are recorded in an event log and delivered to webhook endpoints from an outbox in the
database, signed `WorkOS-Signature: t=<ms>, v1=<HMAC-SHA256 of "t.body">`. Retries are scheduled in
the row, so they survive a restart. The realm event listener `ext-event-workos` reports changes made
outside the WorkOS API (admin console, Phase Two API and portal).

### Email

One-time codes, password resets and invitations are template pairs under
`theme-resources/templates/{html,text}/workos-*.ftl` with strings in
`theme-resources/messages/messages_en.properties`, sent through Keycloak's email template provider
after the request commits.

## Where this extension departs from the Phase Two conventions

| Convention | Here | Why |
|---|---|---|
| `first`/`max` pagination, 201 + `Location`, Keycloak error bodies | WorkOS cursors, statuses and error envelopes on the WorkOS API | The contract is WorkOS's; unchanged SDKs depend on it. The operator API follows the convention |
| Representations as Lombok classes | Ordered maps for WorkOS objects | Field order, explicit nulls and state-dependent fields are compared with captures of the real service. The operator API uses representation classes |
| Admin event on every mutation | WorkOS events and webhooks for WorkOS API writes | The caller is an API key, not an admin user. Operator API writes do raise admin events |
| Model interface, provider, adapter and SPI per entity | Service classes in `core/` over the entities | The tables are bookkeeping of this extension with no other consumer; the REST layer does not touch entities |
| Cypress for browser pages | Playwright, in `../conformance` | The acceptance suite drives the hosted pages through the WorkOS SDKs and example apps |
| Timestamps as `TIMESTAMP` | Epoch milliseconds (`BIGINT`) | As Keycloak's own tables; WorkOS timestamps carry milliseconds |

## License

Apache License 2.0; see `../LICENSE`. keycloak-orgs, which this extension requires, is under the
Elastic License 2.0.
