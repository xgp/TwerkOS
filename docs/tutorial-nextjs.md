# Run your WorkOS AuthKit Next.js app on self-hosted Keycloak, with no code changes

If your Next.js app uses WorkOS AuthKit, you can run it against a server on your own machine by
changing its environment variables. The code, the SDK and the routes stay the same.

The server is TwerkOS: Keycloak with Phase Two's extensions, plus one more extension that answers
the WorkOS API. This tutorial runs WorkOS's own [AuthKit Next.js
example](https://github.com/workos/next-authkit-example) against it, in about ten minutes.

You need Docker, git and Node.js 22 or later.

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

## 2. Get the AuthKit example

```
git clone https://github.com/workos/next-authkit-example.git authkit-app && cd authkit-app
git checkout fe32ebf9830735b53426b22d2d4d5cb19d0547ab
npm install && npm install --save-exact @workos-inc/authkit-nextjs@4.6.3 @workos-inc/node@12.4.0
```

The pins are the commit and SDK versions TwerkOS is tested with. Nothing else in the app changes.

## 3. Point it at TwerkOS

Create `.env.local`:

```
WORKOS_CLIENT_ID=client_01DEM0STAG1NG0000000000000
WORKOS_API_KEY=sk_test_TwerkOSDemoStagingKeyNotASecret0000
WORKOS_COOKIE_PASSWORD=demo-cookie-password-at-least-32-characters
NEXT_PUBLIC_WORKOS_REDIRECT_URI=http://localhost:3000/callback
WORKOS_API_HOSTNAME=staging.localhost
WORKOS_API_PORT=8080
WORKOS_API_HTTPS=false
```

The last three lines are the whole difference from running against WorkOS. In production they
become your own hostname, with HTTPS.

## 4. Sign in

```
npm run dev
```

Open http://localhost:3000, choose **Sign in**, and sign in as `dana@acme.test` with the password
`correct horse battery staple`. Dana belongs to two organizations, so the hosted sign-in page asks
which one. Choose Acme, and the app says "Welcome back, Dana".

![The hosted page asking Dana to choose an organization](images/authkit-organization.png)

The same API key works with curl:

```
curl -H "Authorization: Bearer sk_test_TwerkOSDemoStagingKeyNotASecret0000" \
  http://staging.localhost:8080/organizations
```

## What's behind it?

The admin UI is at http://localhost:8080/realms/master/twerkos/ (`admin@demo.test` /
`demo-admin-password`). It uses WorkOS's terms: environments, organizations, applications, API keys,
SSO connections. Under it is Keycloak, so the same environment also serves plain OpenID Connect and
SAML apps, and you can change sign-in methods, MFA and branding there.

![The admin UI](images/admin-organization.png)

A few things to know:

- It covers the operations listed in [supported operations](supported-operations.md).
  Anything else answers 501, and those are listed in [not implemented](not-implemented.md).
- It is tested through the unchanged `@workos-inc/authkit-nextjs`, `@workos-inc/node` and the
  Python SDK.
- Feature guides: [sign-in methods](authentication.md), [single sign-on](sso.md),
  [organizations](organizations.md), [roles and permissions](roles-and-permissions.md),
  [Directory Sync](directory-sync.md), [events and webhooks](events-and-webhooks.md) and
  [branding](branding.md).

## Already have users on WorkOS?

The admin UI has a Migration section that imports a WorkOS environment with every ID kept, so the
`user_…` and `org_…` IDs in your database still match. Users keep their passwords, and your app
keeps its client ID. It only reads from WorkOS with your API key and writes nothing there, so you can try it in a
spare environment and delete it afterwards. The [migration guide](migrating-from-workos.md)
and a [4.5 minute video](https://youtu.be/PWrVoE1HgZk) cover it.

## Clean up

```
docker rm -f twerkos
```

Next: the [quickstart](quickstart.md) has the admin UI and more to try. Questions and issues are
welcome on [GitHub](https://github.com/xgp/TwerkOS/issues).
