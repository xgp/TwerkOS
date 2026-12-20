# Self-hosted and air-gapped

WorkOS runs only as a hosted service. Some customers cannot use one. A government agency, a
pharmaceutical company or a payments processor may need user identities and credentials to stay on
servers it controls, in a region or network it chooses. Some networks have no route to the internet
at all. An app that sells to these customers on WorkOS has to give up the sale or keep a second sign-in
system for them.

TwerkOS answers the WorkOS API from your own servers. The app's WorkOS SDK calls do not change: AuthKit
sign-in, organizations, roles and permissions, SSO, Directory Sync, events and webhooks. It runs
inside the customer's network, or yours, and once its usage statistics are switched off
([below](#outbound-connections)) nothing in it calls out.

[![Self-hosted and air-gapped: TwerkOS and its tests on a Docker network with no route out](images/self-hosted-and-air-gapped-video.png)](https://youtu.be/iJ5EbTn5GVI)

*A narrated tour: who needs it, what stays inside, every outbound connection and how to switch it off, the example run on a closed Docker network, and moving the image in, two and a half minutes. [Watch on YouTube](https://youtu.be/iJ5EbTn5GVI).*

- **No hosted dependency.** No account, license server or update check. The admin UI, the hosted
  sign-in pages, the Admin Portal and the emails are served by TwerkOS itself. The one report it
  sends by default, Phase Two's anonymous usage statistics, is switched off with one setting
  ([below](#outbound-connections)).
- **Your database.** Users, password hashes, sessions, signing keys and events are in a Postgres
  database you run, back up and encrypt.
- **Open source.** Apache License 2.0, on Keycloak, which is used in regulated and government
  deployments. The code can be reviewed and built.
- **One app, two deployments.** The same app runs on WorkOS for most customers and on TwerkOS for
  the ones who need it, with the API's address and keys as the only difference.

## What runs where

| Part | What it is |
|---|---|
| TwerkOS | The container image `quay.io/garth/twerkos` (Keycloak with Phase Two's extensions and TwerkOS's), one or more nodes |
| Postgres | The only stateful part ([production.md](production.md#the-database)) |
| A proxy or load balancer | TLS, one hostname per environment plus the admin hostname ([docker.md](docker.md#production)) |
| An SMTP server | Optional: invitations, Magic Auth codes and password resets are emailed through it |

How to run it with several nodes, health checks and upgrades is in [production.md](production.md).
Everything there applies inside a closed network.

## Outbound connections

These are all the features that connect to another host. Apart from the first, each is off unless
you turn it on, or goes only to a host you name:

| Feature | Connects to | In a closed network |
|---|---|---|
| Phase Two's anonymous usage statistics, from the base image (on by default) | `stats.authit.dev`: the version and build, and the numbers of realms, users, organizations, clients and identity providers. No names, emails or other user data | Set `PHASETWO_ANALYTICS_DISABLED=true`. The log then says `Anonymous usage statistics collection is disabled.` Without it, the attempt fails and logs a warning, and nothing else is affected |
| Breached-password check (the **Strong** password preset) | `api.pwnedpasswords.com` (only the first five characters of the password's SHA-1 hash) | Leave it off, or point it at a mirror with `KC_SPI_PASSWORD_POLICY_WORKOS_PWNED_PWNED_URL`. If the service cannot be reached, the check lets the password through after two seconds and logs a warning |
| A Google font in the branding | The **browser** loads `fonts.googleapis.com` | Keep the default system font, or a generic family (sans-serif, serif, mono). The page then loads nothing from outside |
| Social sign-in (Google, Microsoft, GitHub…) | The provider | Leave them off |
| SSO connections | The customer's identity provider: its metadata URL, and for OIDC its token endpoint | Use an IdP inside the network (AD FS, Keycloak, PingFederate), or enter its metadata as a file |
| Webhook endpoints | The URLs you register | Register endpoints inside the network |
| Email | Your SMTP server | An SMTP relay inside the network |
| Migration from WorkOS | `api.workos.com` | Run the migration where WorkOS can be reached, then move the database ([below](#moving-from-workos)) |

Nothing else connects out. The admin UI's links to this documentation open twerk.dev in the
browser, and nothing breaks without them.

## Get the image into the network

On a machine with internet access, pull a timestamp tag and save it:

```
docker pull quay.io/garth/twerkos:20261219205750
docker save quay.io/garth/twerkos:20261219205750 | gzip > twerkos-20261219205750.tar.gz
docker pull postgres:17 && docker save postgres:17 | gzip > postgres-17.tar.gz
```

Move the files in the way your network allows, then load them, or push them to the registry inside
the network:

```
docker load < twerkos-20261219205750.tar.gz
docker tag quay.io/garth/twerkos:20261219205750 registry.internal/twerkos:20261219205750
docker push registry.internal/twerkos:20261219205750
```

`skopeo copy --all docker://quay.io/garth/twerkos:20261219205750 oci-archive:twerkos.tar` does the same
without Docker, and keeps both architectures (linux/amd64 and linux/arm64). Record the digest
(`docker inspect --format '{{index .RepoDigests 0}}'`) and check it on the other side. Upgrades
come in the same way: a new tag, then the steps in [production.md](production.md).

To build the image from source instead, clone the repository and run `docker build -t twerkos .` on
a connected machine. The build fetches Maven and npm packages and its base images.

## Configure it for a closed network

The settings of [docker.md](docker.md#production), with your own names and certificates:

```
KC_DB_URL=jdbc:postgresql://db.internal/twerkos
KC_DB_USERNAME=twerkos
KC_DB_PASSWORD=…
KC_HOSTNAME=https://admin.auth.internal
KC_HTTP_ENABLED=true                       # TLS ends at the proxy
KC_PROXY_HEADERS=xforwarded
KC_TRUSTSTORE_PATHS=/opt/keycloak/conf/internal-ca.pem   # your CA, for IdPs, SMTP and webhooks
PHASETWO_ANALYTICS_DISABLED=true          # no usage statistics
```

- **Internal certificate authority.** `KC_TRUSTSTORE_PATHS` lists PEM files or directories that
  Keycloak trusts for its outbound TLS: identity providers, the SMTP server and webhook endpoints
  signed by your own CA ([Keycloak: Configuring trusted certificates](https://www.keycloak.org/server/keycloak-truststore)).
- **Hostnames.** Each environment answers on its own hostname (`auth.internal`,
  `auth-staging.internal`). Add them to the internal DNS and to the proxy, which passes the `Host`
  header on.
- **Email.** Set each environment's SMTP server in the admin UI (**Emails → Providers**), and the
  master realm's in Keycloak's admin console for team invitations.
- **The password policy.** The default policy (10 characters minimum, not the email) needs nothing
  outside. Choose **Strong** only with a mirror of the breached-password service, or accept that its
  check is skipped.
- **First start.** As in [docker.md](docker.md#first-start), or with a template that creates the
  environments and the team ([templates.md](templates.md)).

## Check it yourself

[`demo/air-gapped/docker-compose.yml`](../demo/air-gapped/docker-compose.yml) runs TwerkOS in
production mode with Postgres on a Docker network marked `internal`, which has no route out of
the machine. A third container on the same network runs the [CI example's](ci-testing.md) tests
against it. The WorkOS SDK signs users in, reads roles and permissions and lists events, and
Chromium signs a user in on the hosted page. The browser test fails if the page loads anything from
any host but TwerkOS. Afterwards, `docker compose -f demo/air-gapped/docker-compose.yml logs twerkos`
shows no attempt to reach another host.

```
docker pull postgres:17 && docker pull mcr.microsoft.com/playwright:v1.66.1-noble
docker pull quay.io/garth/twerkos:latest
(cd demo/ci && npm ci)
docker compose -f demo/air-gapped/docker-compose.yml up --abort-on-container-exit --exit-code-from tests
docker compose -f demo/air-gapped/docker-compose.yml down -v
```

The images are pulled first because nothing can be pulled from inside the internal network.

## Moving from WorkOS

A customer moving from WorkOS can keep every WorkOS ID and password ([migrating-from-workos.md](migrating-from-workos.md)).
The migration reads WorkOS's API, so it runs on a TwerkOS that can reach `api.workos.com`. For a
closed network, run it on a connected server through the cutover, then restore that database
inside the network with `pg_dump` and `pg_restore`. TwerkOS keeps nothing outside the database.

## What you take on

Running TwerkOS yourself means you operate it: patches, backups, monitoring and on-call. Nobody runs
it for you. It covers part of WorkOS, not all of it ([not-implemented.md](not-implemented.md)), and
an app that uses a product TwerkOS does not implement needs another answer for that product.
