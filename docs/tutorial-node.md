# Run your WorkOS Node.js app on self-hosted Keycloak by changing its API hostname

If your Node.js app uses the WorkOS SDK, you can run it against a server on your own machine by
changing where the SDK sends its requests. The SDK calls, the routes and the IDs stay the same.

The server is TwerkOS: Keycloak with Phase Two's extensions, plus one more extension that answers
the WorkOS API. This tutorial builds a small Express app with `@workos-inc/node` 12.4.0: AuthKit
sign-in, then a list of organizations and users. It takes about ten minutes.

You need Docker and Node.js 22 or later.

## 1. Start TwerkOS with a demo template

The demo template creates two environments (Staging and Production), two organizations, a few users
and an application with a known client ID and API key.

```
mkdir -p twerkos-demo/templates && cd twerkos-demo
curl -fsSL -o templates/demo.json https://raw.githubusercontent.com/xgp/TwerkOS/main/demo/templates/demo.json

docker run --name twerkos -p 8080:8080 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
  -v "$PWD/templates:/opt/keycloak/data/twerkos-import:ro" \
  quay.io/garth/twerkos:latest start-dev
```

It is ready when the log says `Applied the template demo.json`, after about 30 seconds. Each
environment answers on its own hostname: Staging is `staging.localhost:8080`.

Every password and key in the demo template is public, so use it only to try things out.

**Port 8080 or 3000 taken?** Add `-e TWERKOS_PORT=<port>` with `-p <port>:8080`, and
`-e AUTHKIT_APP_PORT=<port>` for the app, before the first start. The template uses them in the
environment's hostname and the app's redirect URI.

## 2. Create the app

In a new folder next to `twerkos-demo`:

```
mkdir workos-node && cd workos-node
npm init -y
npm install --save-exact @workos-inc/node@12.4.0 express@5.3.0
```

Save this as `server.mjs`:

```js
import express from 'express';
import { WorkOS } from '@workos-inc/node';

const {
  WORKOS_API_KEY,
  WORKOS_CLIENT_ID,
  WORKOS_REDIRECT_URI,
  WORKOS_API_HOSTNAME,
  WORKOS_API_PORT,
  WORKOS_API_HTTPS,
  PORT = '3000',
} = process.env;

// The only TwerkOS-specific part: where the SDK sends its requests.
const workos = new WorkOS(WORKOS_API_KEY, {
  clientId: WORKOS_CLIENT_ID,
  apiHostname: WORKOS_API_HOSTNAME,
  port: WORKOS_API_PORT ? Number(WORKOS_API_PORT) : undefined,
  https: WORKOS_API_HTTPS !== 'false',
});

const app = express();

app.get('/', (req, res) => {
  res.send('<a href="/login">Sign in</a> | <a href="/organizations">Organizations</a> | <a href="/users">Users</a>');
});

app.get('/login', (req, res) => {
  const url = workos.userManagement.getAuthorizationUrl({
    provider: 'authkit',
    clientId: WORKOS_CLIENT_ID,
    redirectUri: WORKOS_REDIRECT_URI,
  });
  res.redirect(url);
});

app.get('/callback', async (req, res) => {
  try {
    const { user, organizationId } = await workos.userManagement.authenticateWithCode({
      clientId: WORKOS_CLIENT_ID,
      code: String(req.query.code),
    });
    res.send(`<p>Signed in as ${user.email} (${user.id}), organization ${organizationId ?? 'none'}</p>`);
  } catch (err) {
    res.status(400).send(`Sign-in failed: ${err.message}`);
  }
});

app.get('/organizations', async (req, res) => {
  const { data } = await workos.organizations.listOrganizations();
  res.json(data.map((o) => ({ id: o.id, name: o.name })));
});

app.get('/users', async (req, res) => {
  const { data } = await workos.userManagement.listUsers();
  res.json(data.map((u) => ({ id: u.id, email: u.email })));
});

app.listen(Number(PORT), () => console.log(`Listening on http://localhost:${PORT}`));
```

Apart from the three options passed to `new WorkOS`, this is the same code you would write for WorkOS.
The Node SDK does not read the API hostname from the environment, so an app that calls
`new WorkOS(key)` needs this one change. If you leave `WORKOS_API_HOSTNAME` unset, the SDK talks to
`api.workos.com` as usual.

## 3. Point it at TwerkOS

Create `.env`:

```
WORKOS_API_KEY=sk_test_TwerkOSDemoStagingKeyNotASecret0000
WORKOS_CLIENT_ID=client_01DEM0STAG1NG0000000000000
WORKOS_REDIRECT_URI=http://localhost:3000/callback
WORKOS_API_HOSTNAME=staging.localhost
WORKOS_API_PORT=8080
WORKOS_API_HTTPS=false
```

The last three lines are the whole difference from running against WorkOS. The app passes them to
the SDK's own `apiHostname`, `port` and `https` options.

## 4. Sign in

```
node --env-file=.env server.mjs
```

Open http://localhost:3000 and choose **Sign in**. The app sends you to TwerkOS's hosted sign-in
page. Sign in as `dana@acme.test` with the password `correct horse battery staple`. Dana belongs to
two organizations, so the page asks which one. Choose Acme, and the app shows:

```
Signed in as dana@acme.test (user_01…), organization org_01…
```

![The hosted page asking Dana to choose an organization](images/authkit-organization.png)

Then open http://localhost:3000/organizations for Acme and Globex, and
http://localhost:3000/users for the three Staging users. The same key works with curl:

```
curl -H "Authorization: Bearer sk_test_TwerkOSDemoStagingKeyNotASecret0000" \
  http://staging.localhost:8080/organizations
```

## What was checked

This app was run on December 16, 2026, against the published `latest` TwerkOS image: the sign-in
link redirected to the hosted page, a scripted sign-in as Dana went through the password and
organization pages and back to `/callback`, `authenticateWithCode` returned Dana with Acme's ID, and
both lists returned the demo data. `@workos-inc/node` 12.4.0 is also in TwerkOS's certified set, so
its test suites run through this SDK version.

## What changes for a real deployment?

- Run TwerkOS with Postgres and your own hostname, with HTTPS
  ([docker.md](docker.md)). Then set `WORKOS_API_HOSTNAME` to that hostname
  and drop `WORKOS_API_PORT` and `WORKOS_API_HTTPS`.
- Use an API key and client ID of your own environment, and register your real redirect URI on the
  application in the admin UI.
- This example skips what a real app needs after `authenticateWithCode`: a `state` check and a
  session. The SDK's sealed sessions (`loadSealedSession` and friends) are in TwerkOS's supported
  list; this tutorial does not use them.
- It covers the operations listed in
  [supported operations](supported-operations.md). Anything else answers
  501, and those are listed in [not implemented](not-implemented.md).
  Feature guides: [sign-in methods](authentication.md), [single sign-on](sso.md),
  [organizations](organizations.md), [roles and permissions](roles-and-permissions.md),
  [Directory Sync](directory-sync.md), [events and webhooks](events-and-webhooks.md) and
  [branding](branding.md).

## Already have users on WorkOS?

The admin UI has a Migration section that imports a WorkOS environment with every ID kept, so the
`user_…` and `org_…` IDs in your database still match, and your app keeps its client ID. Users keep
their passwords. Sessions do not move, so users sign in again once. With *Also accept this key*,
your app can keep its `WORKOS_API_KEY` too, and then the API hostname is the only setting that
changes. It only reads from WorkOS with your API key and writes nothing there, so you can try it in a spare environment and
delete it afterwards. The [migration guide](migrating-from-workos.md) and a
[4.5 minute video](https://youtu.be/PWrVoE1HgZk) cover it.

## Clean up

```
docker rm -f twerkos
```

Next: the [quickstart](quickstart.md) has the admin UI and more to try. Questions and issues are
welcome on [GitHub](https://github.com/xgp/TwerkOS/issues).
