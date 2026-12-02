# Try TwerkOS with Docker

One image holds everything: Phase Two's Keycloak 26.8.2 (`quay.io/phasetwo/phasetwo-keycloak`, with
keycloak-orgs, idp-wizard and the Admin Portal), plus the TwerkOS extension, admin UI and sign-in
theme. You need Docker and nothing else: the image builds from this repository's source.

The defaults are for a laptop: plain HTTP on port 8080, the admin user `admin` / `admin`, and one
environment called Staging. Do not expose this setup to the internet as it is (see
[Before you go further](#before-you-go-further)).

## Build the image

```
docker build -t twerkos .
```

Run it from the repository root. The first build takes several minutes, because it downloads Maven
and npm dependencies; later builds reuse them.

## Option 1: one container, embedded H2 database

```
docker run --name twerkos -p 8080:8080 twerkos
```

Wait for `Made admin an Admin of the team` in the log (about 30 seconds). The lines before it name
the environment and its application's client ID. To keep the data between runs, add a volume:

```
docker run --name twerkos -p 8080:8080 -v twerkos-data:/opt/keycloak/data twerkos
```

H2 is for trying it only. It is a single file inside the container, and Keycloak does not support it
in production.

## Option 2: Docker Compose with Postgres

[`docker/docker-compose.yml`](../docker/docker-compose.yml) runs the same image against Postgres 17,
with [Mailpit](https://mailpit.axllent.org/) to catch the emails:

```
docker compose -f docker/docker-compose.yml up -d --build
docker compose -f docker/docker-compose.yml logs -f twerkos     # Ctrl-C when it has started
```

The first start takes about a minute longer than with H2: Keycloak rebuilds itself once for Postgres.
Stop it with `docker compose -f docker/docker-compose.yml down`; add `-v` to delete the database too.

## What you get

| URL | What |
|---|---|
| http://localhost:8080/realms/master/twerkos/ | The TwerkOS admin UI. Sign in as `admin` / `admin` |
| http://127.0.0.1:8080 | The Staging environment: its WorkOS API and its hosted sign-in pages |
| http://localhost:8080/admin/ | Keycloak's own admin console (`admin` / `admin`) |
| http://localhost:8025 | Mailpit (Compose only): every email the server sends |

The admin UI and an environment are told apart by hostname: an environment answers the WorkOS API
only on its own hostname, and the admin UI answers only on a hostname that no environment uses.
That is why the admin UI is at `localhost` and Staging at `127.0.0.1`. Both are your own machine.

## First steps

1. Open http://localhost:8080/realms/master/twerkos/ and sign in as `admin` / `admin`. You are an
   Admin of the team, in the Staging environment.
2. **Applications.** Staging has one application, "Default application", whose redirect URI is
   `http://localhost:3000/callback` (the AuthKit Next.js example's). Copy its client ID
   (`client_…`; the server log also prints it), and add your own app's callback URL under
   **Redirects** if it differs.
3. **API Keys → Create API key.** Copy the key (`sk_…`); it is shown once.
4. Point your app's WorkOS SDK at Staging instead of `api.workos.com`:

   ```
   WORKOS_API_KEY=sk_...
   WORKOS_CLIENT_ID=client_...
   WORKOS_API_HOSTNAME=127.0.0.1
   WORKOS_API_PORT=8080
   WORKOS_API_HTTPS=false
   ```

   In code, `new WorkOS(apiKey, { clientId, apiHostname: '127.0.0.1', port: 8080, https: false })`
   (Node) or `WorkOSClient(api_key=..., client_id=..., base_url='http://127.0.0.1:8080/')` (Python).

A quick check with curl:

```
curl -s -H "Authorization: Bearer sk_..." http://127.0.0.1:8080/organizations
```

[supported-operations.md](supported-operations.md) lists what the API answers;
[docs/admin-ui/](admin-ui/README.md) describes the admin UI.

### Email

With Compose, set the environment's SMTP server in the admin UI under **Emails → Providers**: host
`mailpit`, port `1025`, any sender address. Messages then appear at http://localhost:8025. With the
single container there is no mail server; use your own SMTP server there, or skip email.

For team invitations (**Team → Members**), set the master realm's SMTP server the same way in
Keycloak's admin console (Realm settings → Email).

## Settings

Every setting has a default, so none is required. Pass changes with `-e NAME=value` (docker run) or
under `environment:` (Compose).

| Variable | Default | What |
|---|---|---|
| `KC_BOOTSTRAP_ADMIN_USERNAME` | `admin` | The first admin of the master realm. Created at the first start only |
| `KC_BOOTSTRAP_ADMIN_PASSWORD` | `admin` | Its password. Change it, or change it afterwards in the admin console |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_ENVIRONMENT` | `Staging` | The environment the first start creates, if there is none. Empty: create none |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_TYPE` | `staging` | `staging` or `production` |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_HOSTNAME` | `127.0.0.1` | The hostname its WorkOS API answers on (no port) |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_ORIGIN` | `http://127.0.0.1:8080` | Its public URL: the issuer, sign-in pages and emailed links use it |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_TEAM_ADMIN` | `admin` | The master-realm user made an Admin of the TwerkOS team |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_REDIRECT_URI` | `http://localhost:3000/callback` | The redirect URI of the environment's first application. Empty: no application |
| `KC_DB` | `dev-file` (H2) | `postgres` (or another database Keycloak supports), with `KC_DB_URL`, `KC_DB_USERNAME`, `KC_DB_PASSWORD` |
| `KC_HTTP_ENABLED` | `true` | Plain HTTP on 8080 |
| `KC_HOSTNAME_STRICT` | `false` | Answer on any hostname. The environments' hostnames are bound in TwerkOS itself |

The image's other defaults are in [`docker/keycloak.conf`](../docker/keycloak.conf). Any Keycloak
option can be changed the same way (`KC_*` variables or command-line flags after the image name).

The first start runs once per database. It creates the environment only when the server has none,
and it never runs again after it has finished, so a renamed environment or a changed team is left
alone. After the first start, change the environment's hostname and origin in the admin UI
(**Settings** of the environment), and create more environments from the environment switcher.

### Another port or hostname

The environment's origin is fixed at the first start. To publish on port 9090, for example:

```
docker run -p 9090:8080 \
  -e KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_ORIGIN=http://127.0.0.1:9090 \
  twerkos
```

To reach the environment from other containers or machines, give it a hostname they resolve, e.g.
`SEED_HOSTNAME=auth.example.test` and `SEED_ORIGIN=http://auth.example.test:8080`, and keep a
different name (or `localhost`) for the admin UI.

## Before you go further

- Change the admin password, and set `KC_BOOTSTRAP_ADMIN_*` to something else for a new database.
- Use Postgres, not H2.
- Serve HTTPS: put a TLS proxy in front (with `KC_PROXY_HEADERS=xforwarded`) or set Keycloak's
  `KC_HTTPS_CERTIFICATE_FILE` and `KC_HTTPS_CERTIFICATE_KEY_FILE`, and set `KC_HOSTNAME`.
- The master realm (the admin UI and Keycloak's admin console) answers on every hostname here. The
  development stack (`stack/`) shows how a proxy restricts it to the admin hostname.
