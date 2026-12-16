# Deploy to a cloud platform

TwerkOS runs as one container (`quay.io/garth/twerkos`) with a Postgres database. This page sets it up
on Render, Railway, Fly.io or Coolify, each with one TwerkOS instance and the platform's own Postgres.
[docker.md](docker.md) covers the image and its settings, and [production.md](production.md) covers
running more than one instance.

| Platform | Start | Roughly, per month |
|---|---|---|
| Render | [![Deploy to Render](https://render.com/images/deploy-to-render-button.svg)](https://render.com/deploy?repo=https://github.com/xgp/TwerkOS) | $31 |
| Railway | [![Deploy on Railway](https://railway.com/button.svg)](https://railway.com/new/template/[TEMPLATE_CODE]?utm_medium=integration&utm_source=button&utm_campaign=twerkos) | $10 to $15, by usage |
| Fly.io | `fly launch` with [`deploy/fly/fly.toml`](../deploy/fly/fly.toml) | $17 |
| Coolify | [`deploy/coolify/twerkos.yaml`](../deploy/coolify/twerkos.yaml) on your own server | Your server's cost |

Every setup sets the same things: the database, `KC_HOSTNAME` as the platform's https URL,
`KC_HTTP_ENABLED=true` and `KC_PROXY_HEADERS=xforwarded` (TLS ends at the platform's proxy), and a
generated password for the bootstrap admin. The files pin a timestamp tag of the image. To upgrade,
change the tag and redeploy.

## One hostname, and one more for each environment

The platform gives the service one hostname, such as `twerkos-abcd.onrender.com`,
`twerkos-production.up.railway.app` or `twerkos.fly.dev`. TwerkOS uses it as the admin hostname: the
admin UI and Keycloak's admin console are there.

Each environment needs a hostname of its own: TwerkOS picks the environment by the request's
hostname, and the admin UI is served only on a hostname that no environment uses. Do not give an
environment the admin hostname: the server accepts it, and the admin UI then answers 404 (Keycloak's
admin console at `/admin/master/console/` still works).

So before you create the first environment, add a custom domain, such as `auth.example.com`, to the
same service:

| Platform | Add a custom domain |
|---|---|
| Render | The service's **Settings → Custom Domains**, then a CNAME record to the `onrender.com` hostname |
| Railway | The service's **Settings → Networking → Custom Domain**, then the CNAME record Railway shows |
| Fly.io | `fly certs add auth.example.com`, then the DNS records it prints |
| Coolify | Add `https://auth.example.com:8080` to the twerkos service's **Domains** (comma separated), with a DNS record to your server |

Then create the environment in the admin UI with that hostname. Its origin defaults to
`https://<hostname>`. Add one domain for each further environment.

## Render

[![Deploy to Render](https://render.com/images/deploy-to-render-button.svg)](https://render.com/deploy?repo=https://github.com/xgp/TwerkOS)

The button reads the Blueprint [`render.yaml`](../render.yaml): a web service from the image (1 CPU,
2 GB) and a Render Postgres database (the smallest instance, 1 GB of storage), in Oregon. Change the
region and plans on the Blueprint page before you apply it.

- The service's start command builds `KC_DB_URL` from the database's connection string, and sets
  `KC_HOSTNAME` to `https://<service>.onrender.com` unless you set `KC_HOSTNAME` yourself.
- The health check is `/realms/master` on port 8080. Render checks only the public port, and
  Keycloak's `/health/ready` is on port 9000.
- The bootstrap admin is `admin`. Its password is `KC_BOOTSTRAP_ADMIN_PASSWORD` in the service's
  **Environment** tab.

Cost, from [Render's pricing](https://render.com/pricing) on 2026-12-16: the `1c-2g` web service is
$25 a month, the `0.1c-256mb` database $6 and its storage $0.30 per GB, so about $31 on the Hobby
workspace plan ($0). The 512 MB web plans are too small for Keycloak.

## Railway

[![Deploy on Railway](https://railway.com/button.svg)](https://railway.com/new/template/[TEMPLATE_CODE]?utm_medium=integration&utm_source=button&utm_campaign=twerkos)

The template has two services: **Postgres** (Railway's database) and **TwerkOS** (the image, with a
generated domain on port 8080 and the health check path `/realms/master`). TwerkOS's variables are
in [`deploy/railway/twerkos.env`](../deploy/railway/twerkos.env):

```
PORT=8080
KC_HTTP_ENABLED=true
KC_PROXY_HEADERS=xforwarded
KC_HOSTNAME=https://${{RAILWAY_PUBLIC_DOMAIN}}
KC_DB_URL=jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}
KC_DB_USERNAME=${{Postgres.PGUSER}}
KC_DB_PASSWORD=${{Postgres.PGPASSWORD}}
KC_DB_POOL_MAX_SIZE=20
JAVA_OPTS_KC_HEAP=-Xms256m -Xmx768m
KC_BOOTSTRAP_ADMIN_USERNAME=admin
KC_BOOTSTRAP_ADMIN_PASSWORD=${{secret(32)}}
```

To set it up by hand instead: create a project, add a Postgres database, add a service from the image
`quay.io/garth/twerkos:<tag>`, paste the variables into its **Variables → Raw Editor**, generate a
domain for port 8080 under **Settings → Networking**, and set **Healthcheck Path** to
`/realms/master`. The bootstrap admin's password is `KC_BOOTSTRAP_ADMIN_PASSWORD` in the service's
variables.

`JAVA_OPTS_KC_HEAP` caps Keycloak's heap at 768 MB. Without it, Keycloak sizes the heap from the
memory limit, which on Railway is the plan's maximum, and the bill follows.

Cost, from [Railway's pricing](https://railway.com/pricing) on 2026-12-16: usage-based, at $10 per GB
of memory and $20 per vCPU a month. With the heap capped, TwerkOS uses about 1 GB and Postgres about
0.1 GB, so expect $10 to $15 a month. The Hobby plan ($5 a month, $5 of usage included) is the smallest that
fits: the Free plan allows 0.5 GB per service.

## Fly.io

Fly has no deploy button. With [flyctl](https://docs.fly.io/flyctl/install/), signed in:

```
mkdir twerkos-fly && cd twerkos-fly
curl -fsSLO https://raw.githubusercontent.com/xgp/TwerkOS/main/deploy/fly/fly.toml
fly launch --copy-config --no-deploy --ha=false --name <app> --region <region>
fly mpg create --name <app>-db --region <region>
```

`fly mpg create` asks for a plan; Developer is enough to try it. Open the cluster's **Connection** tab
in the Fly dashboard and copy the direct connection string (`postgresql://<user>:<password>@<host>:<port>/<database>`).
TwerkOS needs the direct one: the pooled one goes through PgBouncer. Then:

```
ADMIN_PASSWORD="$(openssl rand -base64 24)"; echo "$ADMIN_PASSWORD"   # keep it: Fly shows secrets' names only
fly secrets set \
  KC_DB_URL='jdbc:postgresql://<host>:<port>/<database>' \
  KC_DB_USERNAME='<user>' KC_DB_PASSWORD='<password>' \
  KC_HOSTNAME='https://<app>.fly.dev' \
  KC_BOOTSTRAP_ADMIN_PASSWORD="$ADMIN_PASSWORD"
fly deploy
```

If the connection string ends with query parameters such as `?sslmode=require`, keep them on
`KC_DB_URL`. The bootstrap admin is created at the first start only, so a password set afterwards
changes nothing.

[`fly.toml`](../deploy/fly/fly.toml) runs one Machine (shared-cpu-2x, 2 GB) that is never stopped,
checks `/realms/master` on port 8080 for routing and `/health/ready` on port 9000, and sets
`KC_DB_POOL_MAX_SIZE=10` for the Developer plan's connection limit.

Cost, from [Fly's pricing](https://docs.fly.io/about/pricing) on 2026-12-16: the Machine is $13.39
a month and Managed Postgres Developer $4 (5 GB included), so about $17. Managed Postgres Basic, for
real use, is $38 plus $0.28 per GB.

## Coolify

[`deploy/coolify/twerkos.yaml`](../deploy/coolify/twerkos.yaml) is a Compose file in the format of
Coolify's service templates: TwerkOS and Postgres 17, with Coolify's generated values for the admin
URL (`SERVICE_URL_TWERKOS`), the database user and password, and the bootstrap admin's password.

In Coolify:

1. **New Resource**, then one of:
   - **Docker Compose Empty**: paste the file's contents.
   - **Public Repository**: `https://github.com/xgp/TwerkOS`, build pack **Docker Compose**, Docker
     Compose Location `/deploy/coolify/twerkos.yaml`.
2. Give the twerkos service its domain, for example `https://admin.auth.example.com:8080` (the port is
   the container's), or keep the one Coolify generates.
3. Deploy. The bootstrap admin is `admin`. Its password is `SERVICE_PASSWORD_ADMIN` in the resource's
   **Environment Variables**.

Cost: Coolify is free to self-host. [Coolify Cloud](https://coolify.io/pricing/) is $5 a month for
two of your servers (2026-12-16). Either way, you pay for the server: give TwerkOS and Postgres about
1.5 GB of memory.

## First sign-in

1. Open `https://<admin hostname>/realms/master/twerkos/` and sign in as `admin` with the bootstrap
   password above.
2. Add a custom domain for the first environment ([above](#one-hostname-and-one-more-for-each-environment)),
   then follow [the first start](docker.md#first-start): create the environment, set the master
   realm's SMTP server, invite your team.

## Security

- **Replace the bootstrap admin.** It is temporary: create a permanent admin, give that person the
  Admin team role, and delete the `admin` user.
- **Never run `start-dev` or the quickstart's demo template in public.** `start-dev` turns off the
  production checks, and the demo template creates users with known passwords and fixed API keys.
- **The master realm answers on every hostname.** On these platforms there is no proxy of your own to
  refuse `/realms/master` and `/admin` on environment hostnames ([docker.md](docker.md)), so give
  every team member a strong password.
- **Back up the database.** It holds everything (users, keys, sessions, migrations). Turn on the
  backups your platform offers, and take one before each upgrade.
- **One instance.** These setups run one TwerkOS instance. Read [production.md](production.md) before
  adding more.
