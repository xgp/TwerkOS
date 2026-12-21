# Environment templates

A template is a JSON file that describes environments and team members. When the server starts, it
applies every `*.json` file in its template directory, `/opt/keycloak/data/twerkos-import` in the
image, in name order. The directory is empty in the image, so nothing happens unless you mount a
file there.

Each file is applied once per database. The master realm records it
(`_providerConfig.workos.template.<file name>`), so a restart does not repeat it, and changes made
afterwards in the admin UI are kept. An environment whose realm exists already is skipped. If a file
fails, the whole file is rolled back, the server logs the error, and it tries again at the next
start.

[`demo/templates/demo.json`](../demo/templates/demo.json) is the template of the
[quickstart](quickstart.md), and [`demo/ci/templates/ci.json`](../demo/ci/templates/ci.json) the
one of [testing in CI](ci-testing.md).

## Using one

```
docker run ... -v "$PWD/demo/templates:/opt/keycloak/data/twerkos-import:ro" twerkos ...
```

Another directory: set `KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_TEMPLATE_DIR`.

## Variables

Any string can name an environment variable of the server: `${NAME}`, or `${NAME:-default}` for a
default. The demo template uses `${TWERKOS_PORT:-8080}` in the origins and `${TWERKOS_DEMO_PASSWORD}` for
the team members' password.

## Format

```jsonc
{
  "team": {
    "name": "TwerkOS demo",                      // the team's name (the master realm's display name)
    "members": [                                 // master-realm users with a team role
      { "email": "admin@demo.test", "password": "…", "first_name": "Ada", "last_name": "Admin",
        "role": "admin" }                        // admin, developer, sandbox-developer, support, support-viewer
    ]
  },
  "environments": [
    {
      "name": "Staging",                         // the environment's name in the admin UI
      "realm": "staging",                        // optional; default: from the name
      "type": "staging",                         // staging or production
      "hostname": "staging.localhost",           // where its WorkOS API answers (no port)
      "origin": "http://staging.localhost:8080", // its public URL: issuer, sign-in pages, emailed links
      "permissions": [                           // created first, so that roles can name them
        { "slug": "billing:manage", "name": "Manage billing", "description": "…" }  // name: default the slug
      ],
      "roles": [                                 // environment roles besides `member`
        { "slug": "admin", "name": "Admin", "description": "…", "permissions": ["billing:manage"] }
      ],
      "applications": [                          // WorkOS applications (client IDs)
        { "client_id": "client_…",               // optional; default: a new ID
          "name": "AuthKit example",
          "redirect_uris": ["http://localhost:3000/callback"],
          "logout_uris": ["http://localhost:3000/"],
          "initiate_login_uri": "http://localhost:3000/login",
          "cors_origins": ["http://localhost:3000"] }  // origins a browser SDK (authkit-js) calls from; absent keeps the current ones
      ],
      "api_keys": [                              // optional fixed values: sk_test_ and 32+ letters or digits
        { "name": "Demo key", "value": "sk_test_…" }
      ],
      "oidc_clients": [                          // plain Keycloak clients of the standard flow (public, PKCE)
        { "client_id": "oidc-demo", "name": "OIDC demo app",
          "redirect_uris": ["http://localhost:3001/callback"],
          "post_logout_redirect_uris": ["http://localhost:3001/"] }
      ],
      "organizations": [
        { "name": "Acme", "domains": ["acme.test"] }        // domains are verified
      ],
      "users": [
        { "email": "dana@acme.test", "password": "…", "first_name": "Dana", "last_name": "D",
          "email_verified": true,                           // default true
          "memberships": [ { "organization": "Acme", "role": "admin" } ] }  // role: default `member`
      ]
    }
  ]
}
```

The team section is applied after the environments, because the team roles exist once an environment
exists. A team member who already exists keeps their password and gets the role.

## Security

A template is for data you are willing to have on that server. Passwords and API key values in a file
are readable by anyone who can read the file, and they work. The demo template's are public: never
apply it to a server you use for anything else. For a production server, create environments and team
members in the admin UI, or write a template without secrets and set the passwords afterwards.
