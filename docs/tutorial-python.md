# Run your WorkOS Python (Flask) app on self-hosted Keycloak, with no code changes

If your Python app uses the WorkOS SDK, you can run it against a server on your own machine by
changing one setting: the SDK's `base_url`. The SDK calls, the routes and the IDs stay the same.

The server is TwerkOS: Keycloak with Phase Two's extensions, plus one more extension that answers
the WorkOS API. This tutorial builds a small Flask app with the `workos` package, version 10.9.0:
AuthKit sign-in, then a list of organizations and users. It takes about ten minutes.

You need Docker and Python 3.10 or later.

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
mkdir workos-python && cd workos-python
python3 -m venv .venv && source .venv/bin/activate
pip install workos==10.9.0 flask==3.1.3
```

Save this as `app.py`:

```python
import os

from flask import Flask, redirect, request
from workos import WorkOSClient

# The only TwerkOS-specific part: base_url, where the SDK sends its requests.
workos = WorkOSClient(
    api_key=os.environ["WORKOS_API_KEY"],
    client_id=os.environ["WORKOS_CLIENT_ID"],
    base_url=os.environ.get("WORKOS_BASE_URL", "https://api.workos.com"),
)
REDIRECT_URI = os.environ["WORKOS_REDIRECT_URI"]

app = Flask(__name__)


@app.get("/")
def home():
    return '<a href="/login">Sign in</a> | <a href="/organizations">Organizations</a> | <a href="/users">Users</a>'


@app.get("/login")
def login():
    url = workos.user_management.get_authorization_url(
        provider="authkit", redirect_uri=REDIRECT_URI
    )
    return redirect(url)


@app.get("/callback")
def callback():
    auth = workos.user_management.authenticate_with_code(code=request.args["code"])
    return f"<p>Signed in as {auth.user.email} ({auth.user.id}), organization {auth.organization_id}</p>"


@app.get("/organizations")
def organizations():
    page = workos.organizations.list_organizations()
    return [{"id": o.id, "name": o.name} for o in page.data]


@app.get("/users")
def users():
    page = workos.user_management.list_users()
    return [{"id": u.id, "email": u.email} for u in page.data]
```

This is the same code you would write for WorkOS. The SDK also reads `WORKOS_BASE_URL` from the
environment by itself, so an app that builds its client with `WorkOSClient()` and no arguments
needs no change at all.

## 3. Point it at TwerkOS

Create `.env`:

```
export WORKOS_API_KEY=sk_test_TwerkOSDemoStagingKeyNotASecret0000
export WORKOS_CLIENT_ID=client_01DEM0STAG1NG0000000000000
export WORKOS_REDIRECT_URI=http://localhost:3000/callback
export WORKOS_BASE_URL=http://staging.localhost:8080
```

The last line is the whole difference from running against WorkOS.

## 4. Sign in

```
source .env
flask --app app run --port 3000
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
organization pages and back to `/callback`, `authenticate_with_code` returned Dana with Acme's ID,
and both lists returned the demo data. The Python `workos` 10.9.0 is also in TwerkOS's certified
set for the server API, so its test suites run through this SDK version.

## What changes for a real deployment?

- Run TwerkOS with Postgres and your own hostname, with HTTPS
  ([docker.md](docker.md)). Then `WORKOS_BASE_URL` becomes
  `https://<your hostname>`.
- Use an API key and client ID of your own environment, and register your real redirect URI on the
  application in the admin UI.
- Run Flask behind a production server (gunicorn, for example), not `flask run`.
- This example skips what a real app needs after `authenticate_with_code`: a `state` check and a
  session.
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
your app can keep its `WORKOS_API_KEY` too, and then `WORKOS_BASE_URL` is the only setting that
changes. It only reads from WorkOS with your API key and writes nothing there, so you can try it in a spare environment and
delete it afterwards. The [migration guide](migrating-from-workos.md) and a
[4.5 minute video](https://youtu.be/PWrVoE1HgZk) cover it.

## Clean up

```
docker rm -f twerkos
```

Next: the [quickstart](quickstart.md) has the admin UI and more to try. Questions and issues are
welcome on [GitHub](https://github.com/xgp/TwerkOS/issues).
