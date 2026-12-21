# Testing in CI

WorkOS is a hosted service, so an app's tests in CI either share a WorkOS staging environment or
create environments through WorkOS's API for each run. A shared environment carries state from one
run to the next, and every job needs a real API key in its secrets. Creating environments per run
is slow, and the test has to clean up after itself.

TwerkOS runs in the CI job instead: one container, started fresh for each run, with the
environments, organizations, users, roles and API keys your tests expect already in it. Your app
uses the same WorkOS SDK calls; only the API's address changes. When the job ends the container goes,
and with it everything the tests did.

[![TwerkOS in CI: a template, a container and the example's tests passing](images/ci-testing-video.png)](https://youtu.be/i9wPS-htLfY)

*A narrated tour: the template, starting the container, the SDK tests, a browser test of the hosted sign-in, and the GitHub Actions and GitLab CI files, two and a half minutes. [Watch on YouTube](https://youtu.be/i9wPS-htLfY).*

- **Fresh every run.** `start-dev` keeps its data in the container, so a new container starts empty
  and the [template](templates.md) gives it the same state each time.
- **Fixed IDs and keys.** A template sets the client ID and the API key, so they can sit in the
  workflow file. They work only on that throwaway server.
- **Fast.** The server is ready about 10 seconds after `docker run` once the image is pulled.
- **Offline.** Nothing in it calls WorkOS, so tests do not fail because a service is slow or
  rate-limits them. [`demo/air-gapped`](../demo/air-gapped) runs the same tests with no route to the
  internet at all.

[`demo/ci`](../demo/ci) is a working example: a template, seven tests on the unchanged
`@workos-inc/node` and one end-to-end test of AuthKit's hosted sign-in.
[`.github/workflows/ci-example.yml`](../.github/workflows/ci-example.yml) runs it against every
image TwerkOS publishes.

## 1. Describe the state your tests expect

A template is a JSON file. This one ([`demo/ci/templates/ci.json`](../demo/ci/templates/ci.json))
makes one environment, answering the WorkOS API on `localhost`, with two permissions, an Admin role
that has them, an application, an API key, two organizations and two users:

```json
{
  "environments": [
    {
      "name": "CI",
      "realm": "ci",
      "type": "staging",
      "hostname": "${TWERKOS_HOSTNAME:-localhost}",
      "origin": "http://${TWERKOS_HOSTNAME:-localhost}:${TWERKOS_PORT:-8080}",
      "permissions": [
        { "slug": "billing:manage", "name": "Manage billing" },
        { "slug": "members:invite", "name": "Invite members" }
      ],
      "roles": [
        { "slug": "admin", "name": "Admin", "description": "Manages the organization",
          "permissions": ["billing:manage", "members:invite"] }
      ],
      "applications": [
        { "client_id": "client_01C1TEST000000000000000000", "name": "App under test",
          "redirect_uris": ["http://localhost:3000/callback"], "logout_uris": ["http://localhost:3000/"],
          "cors_origins": ["http://localhost:3000"] }
      ],
      "api_keys": [
        { "name": "CI key (public: only for a throwaway CI server)",
          "value": "sk_test_TwerkOSCiKeyNotASecret00000000000" }
      ],
      "organizations": [
        { "name": "Acme", "domains": ["acme.test"] },
        { "name": "Globex", "domains": ["globex.test"] }
      ],
      "users": [
        { "email": "alice@acme.test", "password": "ci-password-alice", "first_name": "Alice", "last_name": "Admin",
          "memberships": [ { "organization": "Acme", "role": "admin" } ] },
        { "email": "bob@acme.test", "password": "ci-password-bob", "first_name": "Bob", "last_name": "Member",
          "memberships": [ { "organization": "Acme" } ] }
      ]
    }
  ]
}
```

- The `client_id` and the API key `value` are yours to choose. A key is `sk_test_` and 32 or more
  letters or digits. Every value in the file is public to anyone who can read your repository, so use
  the template only for a server that the job throws away.
- `cors_origins` lets a single-page app on `http://localhost:3000` call the WorkOS API from the
  browser, as `@workos-inc/authkit-react` and `@workos-inc/authkit-js` do for the code exchange and
  the refresh. Leave it out if your app signs in on its server.
- The environment answers on `hostname`. `localhost` needs no DNS or `/etc/hosts` entry in CI. For
  more environments, use names under `.localhost` (`tenant-a.localhost`), which Linux runners resolve
  to the runner itself.
- Every section and its fields are in [templates.md](templates.md). What the template does not set,
  your tests can create through the API, as they would on WorkOS.

## 2. Start TwerkOS in the job

```
docker run -d --name twerkos -p 8080:8080 -e PHASETWO_ANALYTICS_DISABLED=true \
  -v "$PWD/templates:/opt/keycloak/data/twerkos-import:ro" \
  quay.io/garth/twerkos:20261219205750 start-dev
timeout 120 bash -c 'until curl -sf -o /dev/null -H "Authorization: Bearer sk_test_TwerkOSCiKeyNotASecret00000000000" http://localhost:8080/organizations; do sleep 1; done'
```

The server applies the template while it starts. The loop waits until the WorkOS API answers with
the template's key, which means both that the server is up and that the template was applied. Wait
for that rather than for the health check or a log line: the health check can pass a moment before
the API answers. A template that fails is logged with the reason (`was not applied`), the key never
works, and the loop times out; `docker logs twerkos` shows why. The example has the same wait in
Node ([`demo/ci/wait-for-twerkos.mjs`](../demo/ci/wait-for-twerkos.mjs), `npm run wait`).

`PHASETWO_ANALYTICS_DISABLED=true` stops the anonymous usage statistics that Phase Two's base image
sends ([self-hosted-and-air-gapped.md](self-hosted-and-air-gapped.md#outbound-connections)), so that
CI runs report nothing.

Pin a timestamp tag (see [docker.md](docker.md#the-image)) so that a new TwerkOS build does not change your
tests' results under you.

### GitHub Actions

```yaml
jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Start TwerkOS with the CI template
        run: |
          docker run -d --name twerkos -p 8080:8080 -e PHASETWO_ANALYTICS_DISABLED=true \
            -v "$PWD/test/twerkos:/opt/keycloak/data/twerkos-import:ro" \
            quay.io/garth/twerkos:20261219205750 start-dev
          timeout 120 bash -c 'until curl -sf -o /dev/null -H "Authorization: Bearer sk_test_TwerkOSCiKeyNotASecret00000000000" http://localhost:8080/organizations; do sleep 1; done'
      - uses: actions/setup-node@v4
        with:
          node-version: 22
      - run: npm ci
      - run: npm test
        env:                       # whatever settings your app reads; these are the tutorials'
          WORKOS_API_HOSTNAME: localhost
          WORKOS_API_PORT: 8080
          WORKOS_API_HTTPS: false
          WORKOS_API_KEY: sk_test_TwerkOSCiKeyNotASecret00000000000
          WORKOS_CLIENT_ID: client_01C1TEST000000000000000000
      - name: The server's log
        if: failure()
        run: docker logs twerkos
```

TwerkOS starts in a step, not as a `services:` container, because a service starts before the
checkout and so cannot mount the template from your repository.

### GitLab CI, CircleCI and other service containers

Where the CI system starts the server as a service, build the template into an image of your own,
so that nothing needs mounting:

```dockerfile
FROM quay.io/garth/twerkos:20261219205750
COPY test/twerkos/ /opt/keycloak/data/twerkos-import/
ENV PHASETWO_ANALYTICS_DISABLED=true
CMD ["start-dev"]
```

```yaml
# .gitlab-ci.yml
test:
  image: node:22
  services:
    - name: registry.example.com/my-app/twerkos-ci:latest
      alias: twerkos
  variables:
    TWERKOS_HOSTNAME: twerkos          # the template's environment answers on the service's name
    WORKOS_API_HOSTNAME: twerkos
    WORKOS_API_PORT: "8080"
    WORKOS_API_HTTPS: "false"
  script:
    - npm ci
    - until curl -sf -o /dev/null -H "Authorization: Bearer sk_test_TwerkOSCiKeyNotASecret00000000000" http://twerkos:8080/organizations; do sleep 1; done
    - npm test
```

The service's variables reach the template (`${TWERKOS_HOSTNAME:-localhost}`), so the environment
answers on the service's name.

## 3. Point the SDK at it

The same settings as in development ([the tutorials](tutorial-node.md)):

| SDK | Setting |
|---|---|
| `@workos-inc/node` | `new WorkOS(key, { apiHostname: 'localhost', port: 8080, https: false })` |
| `@workos-inc/authkit-nextjs` | `WORKOS_API_HOSTNAME=localhost`, `WORKOS_API_PORT=8080`, `WORKOS_API_HTTPS=false` |
| `workos` (Python) | `WORKOS_BASE_URL=http://localhost:8080` |
| `workos-go` | `workos.WithBaseURL("http://localhost:8080")` |
| `workos` (Ruby) 11.x | `WorkOS::Client.new(api_key: key, base_url: "http://localhost:8080")` |
| `workos` (Ruby) 5.x | `WORKOS_API_HOSTNAME`; always HTTPS on port 443, so TwerkOS needs that hostname behind TLS |

Use the template's API key and client ID. Your app's code does not change.

## 4. What tests can do without a browser

Most of an app's auth tests need no browser, because the WorkOS API signs users in directly. The
example's tests ([`demo/ci/test/auth.test.mjs`](../demo/ci/test/auth.test.mjs)):

| Test | How |
|---|---|
| The seeded organizations exist | `organizations.listOrganizations()` |
| An admin's token carries the role and its permissions | `userManagement.authenticateWithPassword()`, then the access token's `role` and `permissions` |
| A member does not get `billing:manage` | the same, for Bob |
| A wrong password is refused | `authenticateWithPassword()` rejects |
| A user the test creates, made an admin | `createUser()`, `createOrganizationMembership({ roleSlug: 'admin' })`, then sign-in |
| Magic Auth without an inbox | `createMagicAuth()`, then `getMagicAuth(id)` returns the `code`, then `authenticateWithMagicAuth()` |
| The changes are events | `events.listEvents({ events: ['user.created'] })` |

```
cd demo/ci && npm ci && npm test
```

Keycloak's brute-force protection is on in every environment: after five wrong passwords the user
waits a minute. A test that checks lockout can rely on it. Other tests should not reuse a user that
such a test locks out.

## 5. AuthKit's hosted sign-in in a browser

An app that sends users to AuthKit's hosted page can test the whole sign-in with Playwright, without
running the app: the test opens the SDK's authorization URL, signs in on TwerkOS's hosted page, and
takes the code from the browser's request to the app's callback
([`demo/ci/e2e/hosted-sign-in.test.mjs`](../demo/ci/e2e/hosted-sign-in.test.mjs)):

```js
const callback = page
  .waitForRequest((r) => r.url().startsWith('http://localhost:3000/callback'))
  .then((r) => new URL(r.url()).searchParams.get('code'));
await page.goto(workos.userManagement.getAuthorizationUrl({
  provider: 'authkit', clientId, redirectUri: 'http://localhost:3000/callback',
}));
await page.getByLabel('Email').fill('alice@acme.test');
await page.getByRole('button', { name: /sign in/i }).click();
await page.locator('#password').fill('ci-password-alice');
await page.getByRole('button', { name: /sign in/i }).click();
const auth = await workos.userManagement.authenticateWithCode({ clientId, code: await callback });
```

The hosted page asks for the email first and the password on the next page. The test also checks
that the page loads nothing from anywhere but TwerkOS. To test your app itself, run it as usual and
let the browser follow the redirect into it.

```
cd demo/ci && npx playwright install --with-deps chromium && npm run test:e2e
```

## Email, webhooks and the rest

- **Email.** Without SMTP, nothing is sent, and the API still returns Magic Auth codes. To test the
  emails themselves, run [Mailpit](https://mailpit.axllent.org) next to TwerkOS, set it as the
  environment's SMTP server in the admin UI ([branding.md](branding.md#emails)), and read the messages
  from Mailpit's API.
- **Webhooks.** A webhook endpoint must be reachable from the container: on Linux runners, start
  TwerkOS with `--add-host host.docker.internal:host-gateway` and register
  `http://host.docker.internal:<port>/webhooks`. Often it is simpler to read the Events API
  ([events-and-webhooks.md](events-and-webhooks.md)), which needs nothing listening.
- **Parallel jobs.** Each job starts its own container, so jobs never share state. Within one job,
  tests that must not see each other's users can use separate environments in the template, each on
  its own `.localhost` hostname.
- **Resources.** The container uses about 800 MB of memory. The image is about 650 MB; cache it or
  pull it from a registry close to your runners.

## What it does not tell you

These tests check your app against TwerkOS, which answers in WorkOS's wire format for the operations
in [supported-operations.md](supported-operations.md). They say nothing about the WorkOS products
TwerkOS does not implement ([not-implemented.md](not-implemented.md)). If your production runs on
WorkOS, keep a few smoke tests against a WorkOS staging environment as well.
