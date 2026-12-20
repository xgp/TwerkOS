# Quickstart: try TwerkOS on your laptop

TwerkOS is Keycloak with Phase Two's extensions, set up to answer the WorkOS API, and with an admin UI
that uses WorkOS's concepts and terms. In about ten minutes you will:

1. start TwerkOS in one container, with the embedded H2 database;
2. load a demo template: two environments (Staging and Production), organizations, users and a team;
3. sign in to the admin UI and move between the environments;
4. sign in to a plain OpenID Connect app through Keycloak's standard flow, and watch the sign-in
   change as you change the authentication settings;
5. sign in to WorkOS's AuthKit Next.js example, which uses the unchanged WorkOS SDK.

**Coding agents:** carry out the steps in [Copy this prompt](#copy-this-prompt) at the end of this page.

**You need:** Docker, curl, git and Node.js 22 or later (for the two apps). You do not need a copy
of the TwerkOS repository.

## 1. Get the demo files

Make a folder for the demo, and download the demo template and the OpenID Connect app into it:

```
mkdir -p twerkos-demo/templates && cd twerkos-demo
curl -fsSL -o templates/demo.json https://raw.githubusercontent.com/xgp/TwerkOS/main/demo/templates/demo.json
curl -fsSL -o oidc-app.mjs https://raw.githubusercontent.com/xgp/TwerkOS/main/demo/oidc-app/server.mjs
```

## 2. Start TwerkOS with the demo template

The image is published at `quay.io/garth/twerkos` for amd64 and arm64. `latest` is the newest build
of `main`, and every build also has a timestamp tag. From the `twerkos-demo` folder:

```
docker run --name twerkos -p 8080:8080 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
  -v "$PWD/templates:/opt/keycloak/data/twerkos-import:ro" \
  quay.io/garth/twerkos:latest start-dev
```

- `start-dev` is Keycloak's development mode: plain HTTP, any hostname, and the embedded H2 database.
- The two `-e` settings create Keycloak's first admin, for Keycloak's own admin console.
- The `-v` setting mounts the demo template. The server applies every template in that directory
  once, at start ([templates.md](templates.md)).

It is ready when the log says `Applied the template demo.json`, after about 30 seconds.

**Port 8080 taken?** Publish another port and tell the template about it, for example
`-p 9090:8080 -e TWERKOS_PORT=9090`. Then use 9090 wherever this guide says 8080.

**Keep the data between runs?** Add `-v twerkos-h2:/opt/keycloak/data/h2`. Without it, removing the
container removes the data.

**Building from source instead?** In a clone of the repository, `docker build -t twerkos .`, then use
`twerkos` in place of `quay.io/garth/twerkos:latest`.

### What the demo template creates

| | Staging (`http://staging.localhost:8080`) | Production (`http://production.localhost:8080`) |
|---|---|---|
| Organizations | Acme (`acme.test`), Globex (`globex.test`) | Acme |
| Users (password `correct horse battery staple`) | `dana@acme.test` (Acme admin, Globex member), `gil@globex.test`, `nobody@example.test` | `dana@acme.test` |
| Application | "AuthKit example", `client_01DEM0STAG1NG0000000000000`, redirect `http://localhost:3000/callback` | "AuthKit example", `client_01DEM0PR0D0000000000000000` |
| API key | `sk_test_TwerkOSDemoStagingKeyNotASecret0000` | none; create one in the admin UI |
| OIDC client | `oidc-demo`, redirect `http://localhost:3001/callback` | none |

The team has two members, both with the password `demo-admin-password`:

- `admin@demo.test`, an Admin;
- `support@demo.test`, a Support Viewer, who can only read.

Every password and key here is public. Use this template only on a server you are trying out.

Each environment answers on its own hostname. Browsers, curl and Node send `*.localhost` names to
your own machine. If yours does not (`ping staging.localhost` fails), add this line to `/etc/hosts`:
`127.0.0.1 staging.localhost production.localhost`.

## 3. The admin UI

Open **http://localhost:8080/realms/master/twerkos/** and sign in as `admin@demo.test` /
`demo-admin-password`.

- You start in **Staging**. The environment switcher at the top left moves you to **Production**,
  which has its own users, organizations and settings.

  ![The admin UI's overview of Staging, with the environment switcher open on Staging and Production](images/admin-environments.png)

- Look around: **Organizations** (Acme, Globex), **Users**, **Applications** (client IDs, redirect
  URIs), **API Keys**, **Authentication**, **Branding**, **Events**.
- Sign out (avatar, top right) and sign in as `support@demo.test` to see what a read-only team role
  sees.
- Keycloak's own admin console is at http://localhost:8080/admin (`admin` / `admin`). Each
  environment is a realm there.

## 4. Sign in through Keycloak's standard flow

`oidc-app.mjs` is a minimal OpenID Connect app with no dependencies. It uses the authorization code
flow with PKCE, checks the ID token's signature, and shows the tokens.

```
node oidc-app.mjs
```

Open **http://localhost:3001**, choose **Sign in**, and sign in as `dana@acme.test` /
`correct horse battery staple`. The app shows the ID token and the access token.

![The OIDC demo app, signed in as dana@acme.test, showing the ID token's claims](images/oidc-app.png)

Now change how Staging signs people in, and use **Sign in again** after each change:

- **Authentication → Methods:** turn off Password, or turn on Magic Auth (emailed codes need email;
  see [Email](#email-optional)).

  ![Authentication methods: Single Sign-On, Email + Password, Passkeys and Magic Auth](images/admin-authentication.png)

- **Authentication → Features:** make multi-factor authentication required. Dana is asked to set up
  an authenticator app at the next sign-in.
- **Branding:** change the colours or upload a logo. The sign-in pages change at once.

  ![The branding editor with a logo, a violet button and a tinted page, and its preview](images/admin-branding.png)

  ![Staging's sign-in page with that branding](images/signin-branded.png)

- **Authentication → Features → Sign-up:** turn it off, then use **Sign up** in the app.

The app talks to Staging on port 8080. If you published another port, start it with
`OIDC_ISSUER=http://staging.localhost:<port>/realms/staging`. If port 3001 is taken, start it with
`PORT=<free port>`, and give the TwerkOS container `-e OIDC_APP_PORT=<free port>` before its first
start, so the template registers that redirect URI.

## 5. Sign in to an AuthKit app with the WorkOS SDK

WorkOS's [AuthKit Next.js example](https://github.com/workos/next-authkit-example) runs unchanged; only
its configuration points at TwerkOS instead of `api.workos.com`. Get it at the commit TwerkOS is tested
with, on the SDK versions TwerkOS is tested with:

```
git clone https://github.com/workos/next-authkit-example.git authkit-app && cd authkit-app
git checkout fe32ebf9830735b53426b22d2d4d5cb19d0547ab
npm install && npm install --save-exact @workos-inc/authkit-nextjs@4.6.3 @workos-inc/node@12.4.0
```

Create `authkit-app/.env.local`:

```
WORKOS_CLIENT_ID=client_01DEM0STAG1NG0000000000000
WORKOS_API_KEY=sk_test_TwerkOSDemoStagingKeyNotASecret0000
WORKOS_COOKIE_PASSWORD=demo-cookie-password-at-least-32-characters
NEXT_PUBLIC_WORKOS_REDIRECT_URI=http://localhost:3000/callback
WORKOS_API_HOSTNAME=staging.localhost
WORKOS_API_PORT=8080
WORKOS_API_HTTPS=false
```

Then, in `authkit-app`:

```
npm run dev
```

Open **http://localhost:3000**, choose **Sign in**, and sign in as `dana@acme.test`. Dana belongs to
two organizations, so the hosted page asks which one; choose Acme. The app says "Welcome back, Dana".

![The hosted page asking Dana to choose Acme or Globex](images/authkit-organization.png)

![The AuthKit example: "Welcome back, Dana"](images/authkit-signed-in.png)

More to try:

- Call the API with the same key:
  `curl -H "Authorization: Bearer sk_test_TwerkOSDemoStagingKeyNotASecret0000" http://staging.localhost:8080/organizations`
- In the admin UI, **Users → Dana → Sessions** shows the app's session. Revoke it, and the app signs
  Dana out at its next token refresh.

  ![Dana's sessions in the admin UI](images/admin-user-sessions.png)

- Point the app at Production: create an API key there (**API Keys**), then set
  `WORKOS_CLIENT_ID=client_01DEM0PR0D0000000000000000`, the new key and
  `WORKOS_API_HOSTNAME=production.localhost`.

## Email (optional)

Magic Auth codes, email verification, password resets and invitations need an SMTP server. Mailpit
catches them all:

```
docker network create twerkos-demo
docker network connect twerkos-demo twerkos
docker run -d --name twerkos-mailpit --network twerkos-demo -p 8025:8025 axllent/mailpit
```

In the admin UI, under **Emails → Providers**, set host `twerkos-mailpit`, port `1025`, no
authentication, and any sender address. Do this in each environment that should send email. The
emails appear at http://localhost:8025.

## Clean up

```
docker rm -f twerkos twerkos-mailpit; docker network rm twerkos-demo
```

Stop the two apps with Ctrl-C, and delete the `twerkos-demo` folder.

## Next

- Tutorials for your own app's SDK: [AuthKit Next.js](tutorial-nextjs.md), [Node.js](tutorial-node.md),
  [Python](tutorial-python.md) and [Go](tutorial-go.md).
- [docker.md](docker.md): run the same image in production, with Postgres and your own hostnames.
- [templates.md](templates.md): write your own environment template.
- [ci-testing.md](ci-testing.md): the same container in your CI, seeded for your app's tests.
- [self-hosted-and-air-gapped.md](self-hosted-and-air-gapped.md): run it where a hosted service is
  not allowed, or in a network with no route out.
- [supported-operations.md](supported-operations.md): the WorkOS API operations TwerkOS answers.
- Feature guides: [sign-in methods](authentication.md), [single sign-on](sso.md),
  [organizations](organizations.md), [roles and permissions](roles-and-permissions.md),
  [Directory Sync](directory-sync.md), [events and webhooks](events-and-webhooks.md) and
  [branding](branding.md).

## Copy this prompt

Give this to a coding agent (Claude Code, for example). It needs no copy of the repository. It sets
everything up, checks it, and tells you where to click.

````text
Set up a local TwerkOS demo, following https://github.com/xgp/TwerkOS/blob/main/docs/quickstart.md.
Work in a new folder named twerkos-demo in the current directory.

1. Check the prerequisites: Docker running, curl, git, Node.js 22 or later. Stop and tell me if one
   is missing.
2. Pick ports. TwerkOS needs one (default 8080), the OIDC demo app 3001, the AuthKit example 3000.
   For each port in use (lsof -iTCP:<port> -sTCP:LISTEN), choose a free one instead and use it
   everywhere below: TWERKOS_PORT for TwerkOS, OIDC_APP_PORT for the OIDC app, AUTHKIT_APP_PORT
   for the AuthKit example. Do not stop anything that is already running.
3. Check that staging.localhost and production.localhost resolve to this machine (for example,
   node -e "require('dns').lookup('staging.localhost', console.log)"). If not, tell me the
   /etc/hosts line to add and wait.
4. In twerkos-demo, download the demo files:
   curl -fsSL -o templates/demo.json --create-dirs https://raw.githubusercontent.com/xgp/TwerkOS/main/demo/templates/demo.json
   curl -fsSL -o oidc-app.mjs https://raw.githubusercontent.com/xgp/TwerkOS/main/demo/oidc-app/server.mjs
5. If a container named twerkos exists, ask me before removing it. Then, from twerkos-demo, start
   TwerkOS (H2, development mode) with the demo template:
   docker run -d --name twerkos -p <TWERKOS_PORT>:8080
     -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin
     -e TWERKOS_PORT=<TWERKOS_PORT> -e OIDC_APP_PORT=<OIDC_APP_PORT> -e AUTHKIT_APP_PORT=<AUTHKIT_APP_PORT>
     -v "$PWD/templates:/opt/keycloak/data/twerkos-import:ro"
     quay.io/garth/twerkos:latest start-dev
   Wait until docker logs twerkos shows "Applied the template demo.json". If it shows "was not
   applied" or an ERROR, show me the lines and stop.
6. Check the WorkOS API: curl -s -H "Authorization: Bearer sk_test_TwerkOSDemoStagingKeyNotASecret0000"
   http://staging.localhost:<TWERKOS_PORT>/organizations must list Acme and Globex.
7. Start the OIDC demo app in the background, from twerkos-demo:
   OIDC_ISSUER=http://staging.localhost:<TWERKOS_PORT>/realms/staging PORT=<OIDC_APP_PORT> node oidc-app.mjs
   Check that http://localhost:<OIDC_APP_PORT>/ answers 200.
8. Set up the AuthKit example in twerkos-demo/authkit-app:
   git clone https://github.com/workos/next-authkit-example.git authkit-app
   cd authkit-app && git checkout fe32ebf9830735b53426b22d2d4d5cb19d0547ab
   npm install && npm install --save-exact @workos-inc/authkit-nextjs@4.6.3 @workos-inc/node@12.4.0
   Write authkit-app/.env.local with exactly these lines (use your ports):
   WORKOS_CLIENT_ID=client_01DEM0STAG1NG0000000000000
   WORKOS_API_KEY=sk_test_TwerkOSDemoStagingKeyNotASecret0000
   WORKOS_COOKIE_PASSWORD=<32 or more random characters>
   NEXT_PUBLIC_WORKOS_REDIRECT_URI=http://localhost:<AUTHKIT_APP_PORT>/callback
   WORKOS_API_HOSTNAME=staging.localhost
   WORKOS_API_PORT=<TWERKOS_PORT>
   WORKOS_API_HTTPS=false
   Start it in the background from authkit-app: npx next dev -p <AUTHKIT_APP_PORT>. Check that
   http://localhost:<AUTHKIT_APP_PORT>/ answers 200.
9. Tell me, with the ports you chose:
   - Admin UI: http://localhost:<TWERKOS_PORT>/realms/master/twerkos/ (admin@demo.test /
     demo-admin-password); the environment switcher at the top left has Staging and Production.
   - OIDC demo app (Keycloak's standard flow): http://localhost:<OIDC_APP_PORT>; sign in as
     dana@acme.test / correct horse battery staple, then change Staging's Authentication settings
     in the admin UI and use "Sign in again".
   - AuthKit example (WorkOS SDK): http://localhost:<AUTHKIT_APP_PORT>; sign in as dana@acme.test
     and choose Acme.
   - Keycloak's admin console: http://localhost:<TWERKOS_PORT>/admin (admin / admin).
   - How to stop everything: docker rm -f twerkos, and stop the two background apps.
   The demo passwords and API key are public; this setup is for trying TwerkOS only.
````
