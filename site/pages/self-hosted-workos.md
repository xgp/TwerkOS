---
title: The WorkOS API, self-hosted or air-gapped · TwerkOS
description: For customers who cannot use a hosted identity service (governments, healthcare and pharma, payments, closed networks), TwerkOS runs the WorkOS API inside their own network, with no connection out. Your app's WorkOS SDK calls stay the same.
link: Self-hosted and air-gapped
group: Use cases
---
# The WorkOS API, self-hosted or air-gapped

Some of your customers cannot use a hosted identity service. A government agency, a hospital group, a pharmaceutical company or a payments processor may need its users' identities, credentials and sign-in records to stay on servers it controls, in a region it chooses, under its own audits. Some run networks with no route to the internet at all. WorkOS runs only as a hosted service, so an app built on it either loses these customers or keeps a second sign-in system for them.

TwerkOS answers the WorkOS API from inside their network. The app's WorkOS SDK calls stay the same: AuthKit sign-in, organizations, roles and permissions, SSO, Directory Sync, events and webhooks. Only the API's address and keys differ between the customers on WorkOS and the ones on TwerkOS.

<div class="cta"><a class="btn primary" href="docs/self-hosted-and-air-gapped.html">Self-hosted and air-gapped guide</a><a class="btn" href="docs/production.html">Production</a><a class="btn" href="https://youtu.be/iJ5EbTn5GVI" rel="noopener">Watch the video</a></div>

## Who it is for

- **Governments and the public sector**, where data residency and sovereignty rules apply, or the network is closed.
- **Healthcare, life sciences and pharma**, with validated systems and audits that cover every service holding user data.
- **Payments and finance**, where every system in the cardholder or customer data path is in scope.
- **Defense, energy and industrial sites** with air-gapped networks.
- **Large enterprises** whose security reviews rule out a third-party identity provider for an on-premises deployment of your product.

## What stays inside

- **Everything is served by TwerkOS.** The admin UI, AuthKit's hosted sign-in pages, the Admin Portal for the customer's IT admins and the emails come from the same server, with no CDN, license server or account.
- **The data is in their database.** Users, password hashes, sessions, signing keys and events are in a Postgres database they run, back up and encrypt.
- **Every outbound connection is listed and can be switched off.** The few features that reach another host (a breached-password check, Google fonts in the branding, social sign-in, Phase Two's anonymous usage statistics) are each off or one setting away from off. SSO, Directory Sync, webhooks and email go only to the customer's own identity provider, endpoints and SMTP relay. [The full list](docs/self-hosted-and-air-gapped.md#outbound-connections).

## Checked with no route out

The repository has a check you can run: TwerkOS in production mode on Postgres, on a Docker network marked internal, with a third container running the WorkOS SDK and a browser against it. Users sign in through the API and on the hosted page, tokens carry their roles and permissions, and events are listed. The browser test fails if the hosted page loads anything from anywhere but TwerkOS, and the server's log shows no attempt to reach another host.

```
docker compose -f demo/air-gapped/docker-compose.yml up --abort-on-container-exit --exit-code-from tests
…
tests-1  | TwerkOS answers at http://twerkos:8080
tests-1  | ✔ Alice signs in on the hosted page and the app gets her session (1865.532126ms)
tests-1  | ✔ the template seeded the organizations (37.125584ms)
…
tests-1  | ℹ tests 8
tests-1  | ℹ pass 8
tests-1  | ℹ fail 0
```

## Deploying it in a closed network

1. **Bring in the image.** Pull a timestamp tag on a connected machine, `docker save` it, move it in, and `docker load` it or push it to the internal registry. Check the digest on both sides.
2. **Run it like Keycloak.** One or more stateless nodes behind the customer's proxy, one Postgres database, their certificate authority in `KC_TRUSTSTORE_PATHS`, a hostname per environment in their DNS.
3. **Turn off what reaches out.** `PHASETWO_ANALYTICS_DISABLED=true`, no Google font in the branding, no social providers, and the breached-password check off or pointed at a mirror.
4. **Connect their systems.** Their identity provider for SSO (AD FS, Keycloak, PingFederate, or any SAML or OIDC provider inside the network), their SCIM client for Directory Sync, their SMTP relay, and your app's webhook endpoints.

Upgrades come in the same way as the first image. A customer moving from WorkOS can keep every WorkOS ID and password: the [migration](docs/migrating-from-workos.md) runs on a connected server, and its database then moves inside.

## What you take on

TwerkOS is software that you or your customer operate: patches, backups, monitoring and on-call. It is open source under the Apache License 2.0 and built on [Keycloak](https://www.keycloak.org). It covers the WorkOS products listed in [supported operations](docs/supported-operations.md), not all of them ([not implemented](docs/not-implemented.md)).

## Next steps

- [Self-hosted and air-gapped](docs/self-hosted-and-air-gapped.md): the outbound connections, the image transfer and the settings.
- [Hosting it in production](docs/production.md): stateless nodes, one database, health checks and upgrades.
- [WorkOS in CI](workos-in-ci.md): the same server as a stand-in for your tests.
