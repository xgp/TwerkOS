---
title: A WorkOS stand-in for CI, in one container · TwerkOS
description: Run your app's sign-in, organization and permission tests in CI against TwerkOS: a fresh server per run, seeded from a template, on the unchanged WorkOS SDK. No shared staging environment and no API key in your CI secrets.
link: WorkOS in CI
group: Use cases
---
# A WorkOS stand-in for CI, in one container

WorkOS is hosted, so every test run that touches sign-in reaches out to it. Teams share one staging environment between every branch and job, or create environments through WorkOS's API for each run and clean them up afterwards. A shared environment collects users and organizations from earlier runs. Every job needs a real API key, and a slow or rate-limited service fails tests that have nothing wrong with them.

TwerkOS answers the WorkOS API from a container in the CI job. It starts empty, takes its environment, organizations, users, roles, permissions, client ID and API key from a JSON template in your repository, and is ready about ten seconds after `docker run`. Your app and its tests use the same WorkOS SDK calls. When the job ends, the container and everything the tests did go with it.

<div class="cta"><a class="btn primary" href="docs/ci-testing.html">Testing in CI</a><a class="btn" href="https://github.com/xgp/TwerkOS/tree/main/demo/ci">The example on GitHub</a><a class="btn" href="https://youtu.be/i9wPS-htLfY" rel="noopener">Watch the video</a></div>

## What your tests get

- **The same state on every run.** A template describes it: two organizations, an admin and a member, the permissions your app checks. Nothing carries over from the last run.
- **Fixed IDs and keys in the workflow file.** The template sets the client ID and the API key. They work only on a server the job throws away, so they need no secret store.
- **The unchanged SDK.** `@workos-inc/node`, the Python and Go SDKs and AuthKit for Next.js take an API hostname. That is the only setting that changes.
- **No network.** Nothing in the container calls WorkOS. With the base image's usage statistics switched off, as the examples do, it calls nothing else either, and the same tests pass on a Docker network with no route to the internet.
- **Isolation for parallel jobs.** Each job starts its own container.

## Three steps

**1. A template** in your repository, with the state your tests expect:

```json
{
  "environments": [{
    "name": "CI", "hostname": "localhost", "origin": "http://localhost:8080",
    "permissions": [{ "slug": "billing:manage", "name": "Manage billing" }],
    "roles": [{ "slug": "admin", "name": "Admin", "permissions": ["billing:manage"] }],
    "applications": [{ "client_id": "client_01C1TEST000000000000000000", "name": "App under test",
                       "redirect_uris": ["http://localhost:3000/callback"] }],
    "api_keys": [{ "name": "CI key", "value": "sk_test_TwerkOSCiKeyNotASecret00000000000" }],
    "organizations": [{ "name": "Acme", "domains": ["acme.test"] }],
    "users": [{ "email": "alice@acme.test", "password": "ci-password-alice",
                "memberships": [{ "organization": "Acme", "role": "admin" }] }]
  }]
}
```

**2. A step** that starts TwerkOS with it and waits until the API answers the template's key:

```yaml
- run: |
    docker run -d --name twerkos -p 8080:8080 -e PHASETWO_ANALYTICS_DISABLED=true \
      -v "$PWD/test/twerkos:/opt/keycloak/data/twerkos-import:ro" \
      quay.io/garth/twerkos:20261219205750 start-dev
    timeout 120 bash -c 'until curl -sf -o /dev/null -H "Authorization: Bearer sk_test_TwerkOSCiKeyNotASecret00000000000" http://localhost:8080/organizations; do sleep 1; done'
```

**3. Your tests**, with the SDK pointed at `localhost:8080`:

```js
const workos = new WorkOS('sk_test_TwerkOSCiKeyNotASecret00000000000', {
  clientId: 'client_01C1TEST000000000000000000', apiHostname: 'localhost', port: 8080, https: false,
});
const auth = await workos.userManagement.authenticateWithPassword({
  clientId, email: 'alice@acme.test', password: 'ci-password-alice',
});
// auth.accessToken carries role "admin" and permissions ["billing:manage"]
```

## What you can test

| | How |
|---|---|
| Sign-in with a password, and its failures | `authenticateWithPassword` |
| The access token's organization, role and permissions | the token's `org_id`, `role`, `roles` and `permissions` claims |
| Users, organizations and memberships your tests create | the User Management and Organizations APIs |
| Magic Auth without an inbox | `getMagicAuth` returns the code |
| Invitations, roles, domains | the same APIs as on WorkOS |
| Events your app reads | the Events API, from a cursor |
| AuthKit's hosted sign-in, in a browser | Playwright on the hosted page, then `authenticateWithCode` |
| Webhooks | an endpoint the container can reach, signed as WorkOS signs them |

TwerkOS's own repository runs this example on every image it publishes: seven API tests and one hosted sign-in in Chromium.

## Also on a laptop

The same container and template give each developer a local WorkOS API with known users, so an app runs and its tests pass without an internet connection or a shared account. The [quickstart](docs/quickstart.md) is the longer version, with the admin UI.

## Limits

The tests check your app against TwerkOS, which answers the WorkOS operations listed in [supported operations](docs/supported-operations.md) in WorkOS's wire format. Products TwerkOS does not implement, such as Audit Logs, Fine-Grained Authorization and Vault, are not there to test ([not implemented](docs/not-implemented.md)). If your production runs on WorkOS, keep a few smoke tests against a WorkOS staging environment.

## Next steps

- [Testing in CI](docs/ci-testing.md): the full guide, with GitHub Actions, GitLab CI and service containers.
- [Environment templates](docs/templates.md): every field.
- [Self-hosted and air-gapped](self-hosted-workos.md): the same server in production, inside your own network.
