# Running the TwerkOS image

The image (`Dockerfile`) is Phase Two's Keycloak (`quay.io/phasetwo/phasetwo-keycloak:26.8.3`, with
keycloak-orgs, keycloak-scim-server, idp-wizard and the Admin Portal) plus the TwerkOS extension, admin UI and sign-in
theme, and [keycloak-bcrypt](https://github.com/leroyguillaume/keycloak-bcrypt) 1.8.0 (Apache-2.0,
pinned by digest and checked with `gh attestation verify` in the build) for bcrypt password hashes
imported from WorkOS ([migrating-from-workos.md](migrating-from-workos.md)). It holds only what TwerkOS needs ([`docker/keycloak.conf`](../docker/keycloak.conf)):

- Keycloak's own organizations turned off (Phase Two's replace them);
- the health endpoints on port 9000;
- the email providers that apply an environment's branding;
- TwerkOS's organization SCIM server for Directory Sync
  (`spi-organization-scim-server-provider--provider=twerkos`). Keycloak then loads only that
  provider of the SPI, so overriding the option with another provider turns Directory Sync off.

Directory Sync needs keycloak-orgs 0.210 and keycloak-scim-server 1.10.0.2, which the base image
(the build of 18 December 2026, pinned by digest) ships.

There is no admin account, no environment, no HTTP-only mode and no demo data. Every deployment sets
those itself. To try it on a laptop, follow the [quickstart](quickstart.md).

## The image

`quay.io/garth/twerkos`, for linux/amd64 and linux/arm64. Every push to `main` publishes a build
(`.github/workflows/image.yml`), tagged with its UTC time (`yyyymmddHHMMSS`, e.g. `20261202120000`)
and as `latest`. Pin a timestamp tag in production; `latest` moves.

To build it yourself from a clone: `docker build -t twerkos .` (about ten minutes the first time).

## Production

For running several nodes, the database, the proxy, upgrades and sizing, see
[production.md](production.md). This section covers the image itself.

The default command is `start --optimized`. The image is pre-built for Postgres, so it starts in a
few seconds. [`docker/docker-compose.yml`](../docker/docker-compose.yml) is a working example:

```
cp docker/.env.example docker/.env      # fill it in; set TWERKOS_TAG to a timestamp tag
docker compose -f docker/docker-compose.yml --env-file docker/.env up -d
```

What a deployment sets:

| Setting | What |
|---|---|
| `KC_DB_URL`, `KC_DB_USERNAME`, `KC_DB_PASSWORD` | Postgres. For another database, also set `KC_DB` and run `start` without `--optimized`: it rebuilds once at start |
| `KC_HOSTNAME` | The admin hostname as a URL, e.g. `https://admin.auth.example.com`. The TwerkOS admin UI and Keycloak's admin console are there |
| TLS | Either a proxy in front of port 8080, with `KC_HTTP_ENABLED=true` and `KC_PROXY_HEADERS=xforwarded`; or Keycloak's own TLS on 8443, with `KC_HTTPS_CERTIFICATE_FILE` and `KC_HTTPS_CERTIFICATE_KEY_FILE` |
| `KC_BOOTSTRAP_ADMIN_USERNAME`, `KC_BOOTSTRAP_ADMIN_PASSWORD` | A temporary first admin, created at the first start only. Replace it with a permanent admin |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_MIGRATION_BASE_URL` | Only to test a migration against a WorkOS stand-in; the default is `https://api.workos.com` |
| `PHASETWO_ANALYTICS_DISABLED` | `true` stops the anonymous usage statistics of Phase Two's base image (the version, and counts of realms, users, organizations, clients and identity providers, sent to `stats.authit.dev`). See [self-hosted-and-air-gapped.md](self-hosted-and-air-gapped.md#outbound-connections) |

Every environment has its own hostname (`auth.example.com`, `auth-staging.example.com`, …). Point
each hostname at the proxy as well, and send its requests to the same container. The proxy should
pass the original `Host` header, because TwerkOS picks the environment by hostname.

The master realm, which serves the admin UI and Keycloak's admin console, answers on every hostname
that reaches the container. To keep it on the admin hostname only, have the proxy refuse
`/realms/master`, `/admin/master` and `/admin/realms/master` on the environment hostnames. The
development stack's [`stack/Caddyfile`](../stack/Caddyfile) does this.

### First start

1. Sign in to `https://<admin hostname>/realms/master/twerkos/` as the bootstrap admin.
2. The admin UI offers **Create your first environment**. The admin who creates it becomes the
   team's first Admin.
3. Invite the rest of the team under **Team → Members**. Invitations are emails, so set the master
   realm's SMTP server first, in Keycloak's admin console (Realm settings → Email).
4. Replace the bootstrap admin with a permanent one, and give that person the Admin team role.

Alternatively, mount environment templates ([templates.md](templates.md)) to create environments
and team members at the first start.

### Health

`GET http://<container>:9000/health/ready`. The image's `HEALTHCHECK` uses it.

## Settings of the extension

Server-wide settings of the TwerkOS extension, as environment variables (all optional):

| Variable | Default | What |
|---|---|---|
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_TEMPLATE_DIR` | `/opt/keycloak/data/twerkos-import` | Where environment templates are read from |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_THREADS` | `4` | Background pool size |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_HOST_RELOAD_SECONDS` | `15` | How often environment hostnames are re-read (other nodes' changes) |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_OUTBOX_INTERVAL_MILLIS` | `1000` | Webhook outbox interval |
| `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_PURGE_INTERVAL_SECONDS` | `3600` | Purge interval |

Everything else is configured per environment, in the admin UI.
