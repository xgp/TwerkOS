# User guide: exploring TwerkOS locally

This guide gets you from a cold start to clicking through each sign-in path, calling the API
through the unchanged SDKs (sign-in and the management operations), and reading what Keycloak
stored. For results and design choices, see [progress.md](progress.md) and
[decisions.md](decisions.md); for what is supported, [supported-operations.md](../docs/supported-operations.md).

## 1. Start it

Prerequisites: Docker, Java 21+, Maven, Node 22+ and Google Chrome. The custom-UI example needs `pnpm`; the Python suite needs `uv`.

```
bin/poc up       # build the extension JAR, start Postgres, Keycloak, Caddy and Mailpit; copies Caddy's CA to local/caddy-root.crt
bin/poc setup    # (re)create realms corp, env-a, env-b, env-c, env-d; writes local/stack.json (API keys, IDs; untracked)
bin/poc apps     # start the four Next.js apps and the custom-UI example in the background (SDK_SET=latest for the latest SDK set)
```

- **Always run `bin/poc apps` after `bin/poc setup`.** Setup issues new API keys, and the apps
  read them when they start.
- Setup deletes and rebuilds the realms, so you can run it again to reset all data. Deleting a realm
  also removes its rows in the extension's tables.
- Setup creates each environment's roles and permissions through the WorkOS API itself
  (`admin` and `member`, with the permissions the proof of concept had as a fixed table).
- To stop everything: `bin/poc down`. To stop only the apps: `bin/poc stop-apps`.
- To check what is running:
  - `docker compose -f stack/docker-compose.yml ps`
  - `lsof -iTCP:3000-3004 -sTCP:LISTEN`

## 2. URLs

### Apps (the WorkOS client side)

| URL | What | Environment |
|---|---|---|
| http://localhost:3000 | Upstream AuthKit Next.js example app. Only its `.env.local` and SDK pins differ from upstream | env-a |
| http://localhost:3001 | The same app, as a separate copy | env-b |
| http://localhost:3002 | Switch harness: shows org, role, sid, token `iat` and permissions; has a "Switch to …" button per membership, plus Sign out | env-a |
| http://localhost:3004 | The example app over plain HTTP. This is the environment set up for Okta and Entra | env-c |
| http://localhost:5176 | WorkOS's custom-UI example (React + Hono), source unchanged; see §8a | env-d (answers as `api.workos.com`) |

### Keycloak, through Caddy (the WorkOS API side)

| URL | What |
|---|---|
| https://env-a.localhost:8443 | env-a's "WorkOS API host". Each environment has its own hostname |
| https://env-b.localhost:8443 | env-b |
| http://localhost:8090 | env-c, plain HTTP |
| https://kc.localhost:8443/admin | Keycloak admin console. Log in as `admin` / `admin` (local only) |
| https://idp.localhost:8443/realms/corp/account | Stand-in corporate IdP (realm `corp`). It plays Globex (OIDC) and Initech (SAML) |
| http://127.0.0.1:28080 | Keycloak directly, without Caddy. Use this for admin scripts. WorkOS paths do not resolve here, because there is no environment hostname |
| http://127.0.0.1:18025 | Mailpit. Magic Auth codes, email-verification codes, password-reset links, invitations and the hosted page's emailed sign-in codes arrive here |
| https://env-a.localhost:8443/realms/env-a/wizard/ and `…/portal/` | Phase Two's idp-wizard and admin portal. Admin Portal links (`adminPortal.generateLink`) land here |

### WorkOS endpoints per environment

Shown for env-a. For the other environments, swap the host and the client ID:

| | |
|---|---|
| Client ID | env-a `client_01TWERK0SENVA0000000000AAA`; env-b `client_01TWERK0SENVB0000000000BBB`; env-c `client_01TWERK0SENVC0000000000CCC` |
| Issuer (`WORKOS_ISSUER`) | `https://env-a.localhost:8443/user_management/client_01TWERK0SENVA0000000000AAA` |
| Discovery | `https://env-a.localhost:8443/user_management/client_01TWERK0SENVA0000000000AAA/.well-known/openid-configuration` |
| JWKS | `https://env-a.localhost:8443/sso/jwks/client_01TWERK0SENVA0000000000AAA` |
| Authorize | `https://env-a.localhost:8443/user_management/authorize?...` |
| Authenticate | `POST https://env-a.localhost:8443/user_management/authenticate` |
| API key | `node -p 'require("./local/stack.json").envs["env-a"].apiKey'` |

[supported-operations.md](../docs/supported-operations.md) lists every supported endpoint. Any other WorkOS
path returns 501 `unsupported_operation`; for example, `curl -k https://env-a.localhost:8443/audit_logs/events`.

### The browser certificate warning

Pages on `:8443` use Caddy's internal CA, which your browser does not trust. On the first visit to
`env-a.localhost:8443` or `env-b.localhost:8443`, choose **Advanced → Proceed**. In Chrome, you can
instead type `thisisunsafe` on the warning page.

If you would rather trust the CA, add `local/caddy-root.crt` to your keychain yourself. Remove it
again when you are done.

env-c (`:3004` and `:8090`) is plain HTTP and needs neither step. Use it if you want no warnings at
all.

The app servers already trust the CA through `NODE_EXTRA_CA_CERTS`, which the scripts set.

## 3. Accounts

Every password is `correct horse battery staple`. The users exist separately in each of env-a,
env-b and env-c, with different IDs.

| User | Where | Memberships |
|---|---|---|
| `dana@acme.test` | env realms | Acme **admin**, Umbrella member, Globex member. Also linked to the Globex IdP |
| `solo@umbrella.test` | env realms | Umbrella **admin** only |
| `nobody@example.test` | env realms | None |
| `sam@globex.test`, `gina@globex.test` | corp IdP | They become Globex members on their first SSO sign-in |
| `ian@initech.test` | corp IdP (SAML) | Becomes an Initech member on first sign-in |
| `olly@outside.test` | corp IdP | Outside any verified domain, so they get no membership |
| Your Okta test user (`@phasetwo.io`) | Okta (env-c) | Becomes an Okta member on first sign-in |
| Your Entra guest user (`@entra-users.example`) | Entra (env-c) | Becomes an Entra member on first sign-in |

Organizations in each environment:

| Organization | Verified domain | Sign-in |
|---|---|---|
| Acme | `acme.test` | Password |
| Umbrella | `umbrella.test` | Password |
| Globex | `globex.test` | **SSO only** (`workos.require_sso=true`), through `globex-oidc` (generic OIDC) |
| Initech | `initech.test` | Through `initech-saml` (generic SAML) or password |

- Roles: each environment starts with the environment roles `admin` and `member` (the default role),
  with permissions. More roles, organization roles and permissions are made through the API
  (`workos.authorization.*`); a membership can hold several.
- Social providers: Google is on env-a and env-d (placeholder client) and on env-c (your real
  client). Microsoft and GitHub are on env-c with your real apps, and with Apple on env-b as
  placeholders for the routing checks (needs-owner.md §6–8).
- Access tokens last 60 s in env-a and 300 s elsewhere. The short env-a lifetime is set so you can
  watch refreshes happen.
- `local/stack.json` holds the Keycloak IDs of the organizations and users. The API returns
  WorkOS-style IDs instead (`org_01…`, `user_01…`), which the extension maps to the Keycloak IDs.

## 4. Walkthroughs in the browser

Use a fresh incognito window for each walkthrough, or sign out between them. Keycloak keeps its
own browser session.

1. **Hosted sign-in with one organization.**
   - Open http://localhost:3000 and click **Sign in**.
   - You land on env-a's Keycloak login page. Enter `solo@umbrella.test`, then the password.
   - Back in the app, the account page shows the user.
2. **Organization picker.** Do the same as `dana@acme.test`. She has several memberships, so a
   picker appears after the password.
   - Choosing Acme or Umbrella finishes sign-in.
   - Choosing Globex sends dana to the Globex IdP, because Globex is SSO-only.
3. **Switching organizations and refresh.**
   - Sign in at http://localhost:3002 as dana and pick Acme. The page shows `org`, `role=admin`,
     `sid` and `iat`.
   - Click **Switch to Umbrella**. `org` and `role` change to Umbrella and `member`, and `sid`
     stays the same.
   - Wait a minute and reload. `iat` moves, because the 60 s token was refreshed.
   - Click **Switch to Globex**. The browser goes to the corp IdP, and no Globex token is issued
     before that.
4. **Enterprise SSO by email domain (OIDC).**
   - In a new incognito window, sign in at :3000 as `sam@globex.test`.
   - Home-IdP discovery sends you to `idp.localhost` (the corp realm). Log in there with the same
     password.
   - Sam returns signed in as a Globex member, with method SSO.
5. **Enterprise SSO over SAML.** Do the same with `ian@initech.test`.
6. **Outside a verified domain.** `olly@outside.test` cannot reach an organization through SSO.
7. **Sign out.** Use the app's sign-out. Signing in again asks for the password, because the
   Keycloak browser session was ended too.
8. **Environment isolation.**
   - http://localhost:3001 is env-b.
   - dana there is a different user, with a different ID and different organization IDs.
   - A token or cookie from :3000 is not accepted at :3001.
9. **Mail-based flows.**
   - On the hosted page, after the email step, **Try Another Way → Email OTP** sends a six-digit code
     to Mailpit and signs you in with it (`authentication_method` `MagicAuth`).
   - Headless Magic Auth, email verification and password reset are in section 5. Their codes and
     links appear in Mailpit too.
10. **Google.**
    - With no real client configured, the Google button reaches `accounts.google.com` but cannot
      complete.
    - To set up a real client, see needs-owner.md §3. Then run
      `GOOGLE_CLIENT_ID=… GOOGLE_CLIENT_SECRET=… bin/poc setup`.
11. **Invitation.** Send one (section 5), open the link from the email in Mailpit. An invited
    address with no account lands on sign-up (email and names, verify the address, set a password)
    and comes back as a member of the organization; an existing user signs in and is a member.
12. **Admin Portal.** `adminPortal.generateLink({ organization, intent: 'sso' })` (section 5) returns
    a link that opens Phase Two's idp-wizard for that organization, once, within five minutes.
    `intent: 'domain_verification'` opens the admin portal's domains screen.
13. **Passkey.** On env-c (http://localhost:3004; WebAuthn needs a trusted origin), give a user the
    required action "Webauthn Register Passwordless" in the admin console, sign in once to register
    a passkey, then sign in again with **Try Another Way → Passkey**.

## 5. The API through the Node SDK

From the repo root, run Node from `conformance/`, which has `@workos-inc/node` 12.3.0 installed (the
regression pin). `conformance/sdk-latest/` has 12.4.0; run from there to use it.

```
cd conformance && NODE_EXTRA_CA_CERTS=../local/caddy-root.crt node --input-type=module
```

```js
import { WorkOS } from '@workos-inc/node';
import { readFileSync } from 'node:fs';
const st = JSON.parse(readFileSync('../local/stack.json')).envs['env-a'];
const workos = new WorkOS(st.apiKey, { apiHostname: st.host, port: 8443, https: true, clientId: st.clientId });

// password sign-in (solo has one org, so it completes directly)
const r = await workos.userManagement.authenticateWithPassword({
  clientId: st.clientId, email: 'solo@umbrella.test', password: 'correct horse battery staple' });
console.log(r.user.email, r.organizationId, r.accessToken.slice(0, 40));

// refresh, then switch organization (dana)
const d = await workos.userManagement.authenticateWithPassword({
  clientId: st.clientId, email: 'dana@acme.test', password: 'correct horse battery staple' }).catch(e => e);
// dana has several orgs → error code organization_selection_required with a pending_authentication_token
console.log(d.rawData ?? d);

// Magic Auth: the code arrives in Mailpit (http://127.0.0.1:18025)
await workos.userManagement.createMagicAuth({ email: 'solo@umbrella.test' });
// then: await workos.userManagement.authenticateWithMagicAuth({ clientId: st.clientId, email: 'solo@umbrella.test', code: '123456' })

// directory reads
console.log((await workos.organizations.listOrganizations()).data.map(o => o.name));
console.log((await workos.sso.listConnections()).data.map(c => [c.name, c.type]));

// management writes
const org = await workos.organizations.createOrganization({ name: 'Hand made', metadata: { tier: 'gold' } });
const user = await workos.userManagement.createUser({ email: 'someone@example.test', password: 'correct horse battery staple', emailVerified: true });
const m = await workos.userManagement.createOrganizationMembership({ organizationId: org.id, userId: user.id, roleSlug: 'admin' });
await workos.userManagement.deactivateOrganizationMembership(m.id);   // ends the member's sessions in that organization
await workos.userManagement.reactivateOrganizationMembership(m.id);

// roles and permissions
await workos.authorization.createPermission({ slug: 'reports:read', name: 'Read reports' });
await workos.authorization.createEnvironmentRole({ slug: 'auditor', name: 'Auditor' });
await workos.authorization.setEnvironmentRolePermissions('auditor', { permissions: ['reports:read'] });

// invitation (the email is in Mailpit), portal link, events
const inv = await workos.userManagement.sendInvitation({ email: 'invitee@example.test', organizationId: org.id });
console.log(inv.acceptInvitationUrl);
console.log((await workos.adminPortal.generateLink({ organization: org.id, intent: 'sso' })).link);
console.log((await workos.events.listEvents({ events: ['organization.created', 'invitation.created'] })).data.map(e => e.event));
```

For env-c, use `port: 8090, https: false`.

`conformance/tests/headless.test.mjs` exercises every sign-in flow: TOTP enrolment, organization
selection, email verification, password reset, `sso_required`, and the negative cases. The
`management`, `roles`, `invitations`, `portal`, `events` and `extras` suites do the same for the
other operations, and `conformance/python/test_python_sdk.py` shows the Python SDK. They are the best
reference for how each call is made.

### Raw HTTP

```
KEY=$(node -p 'require("./local/stack.json").envs["env-a"].apiKey')
curl --cacert local/caddy-root.crt -H "Authorization: Bearer $KEY" https://env-a.localhost:8443/user_management/users
curl --cacert local/caddy-root.crt -H "Authorization: Bearer $KEY" https://env-a.localhost:8443/organizations
```

Paste an access token into jwt.io, or decode it with `node -p`. You will see `iss`, `sid`,
`org_id`, `role`, `roles` and `permissions`. The app logs every token it receives to
`local/outbound/<port>-tokens.jsonl` (untracked).

## 6. Seeing what was built, from the inside

### Keycloak admin console

Open https://kc.localhost:8443/admin and log in as `admin` / `admin`. Pick realm **env-a**:

| Where | What to look at |
|---|---|
| Realm settings → Attributes, or the realm JSON | The `_providerConfig.workos.*` attributes: hostname binding and the environment settings listed in `extension/README.md` |
| Realm settings → Events | The `ext-event-workos` event listener, which adopts and reports changes made outside the WorkOS API |
| Realm roles | Environment roles: marked `workos.role=true`, with `workos.permissions` |
| Clients → `client_01TWERK0SENVA…` | The WorkOS application: attribute `workos.application=true`, the registered redirect, logout and initiate-login URIs |
| Organizations (Phase Two) | Acme, Umbrella, Globex and Initech, with their domains, members, roles (each environment role mirrored as an organization role, beside Phase Two's own administrative roles), invitations, and `workos.require_sso` on Globex. Organizations made through the API appear here too |
| Identity providers | `globex-oidc`, `initech-saml` and `google` (env-b also `microsoft`, `github`, `apple`). The config shows `home.idp.discovery.org` and `workos.connection_type` |
| Authentication → `workos browser` | The browser flow: home-IdP discovery, then the first factor (password, passkey or emailed code), then conditional OTP |
| Sessions, Users | The Keycloak side of a hosted sign-in |

### Database

The extension stores its own data in tables prefixed `WOS_`: sessions, refresh tokens, auth
codes, pending auths, one-time codes, password resets, factors, challenges, API keys and the ID
map; and, since the next scope, organization shadows and domain objects, permissions and
organization roles, invitations, the event log, webhook endpoints and their outbox, idempotency
records, portal links and SSO tokens. [data-model.md](../docs/data-model.md) explains each table.

```
docker exec -it twerkos-postgres-1 psql -U keycloak keycloak -c '\dt wos_*'
docker exec -it twerkos-postgres-1 psql -U keycloak keycloak -c 'select * from wos_session order by 1 desc limit 5'
```

### Logs

| | |
|---|---|
| Keycloak | `docker compose -f stack/docker-compose.yml logs -f keycloak` |
| Apps | `local/logs/app-3000.log` (also -3001, -3002, -3004) |
| Every outbound request and TCP connection the app servers made | `local/outbound/<port>.jsonl`. This shows that nothing went to a WorkOS host |

### Code

| Path | What |
|---|---|
| `extension/src/main/java/io/phasetwo/keycloak/workos/routing/` | Maps an environment hostname plus a WorkOS path to `/realms/{realm}/workos/...` |
| `.../resource/WorkOSRoot.java` | Sign-in, users, organizations, memberships, connections, the SSO API, and the 501 catch-all |
| `.../resource/AuthorizationResource.java`, `DomainsResource.java`, `InvitationsResource.java`, `PortalResource.java`, `EventsResource.java`, `WebhookEndpointsResource.java` | The other areas, one resource each |
| `.../resource/Api.java`, `.../core/Keyset.java` | Key check and `Idempotency-Key`; database list pages with WorkOS cursors |
| `.../resource/WorkOSAdminResource.java`, `.../representation/` | The operator API at `/admin/realms/{realm}/workos` |
| `.../core/Hosted.java` | Hosted bridge: authorize, Keycloak login, picker, WorkOS code |
| `.../core/Headless.java` | Password, Magic Auth, TOTP, email-verification and org-selection grants |
| `.../core/Sessions.java`, `Tokens.java` | Refresh rotation, replay grace, switching, token issuing |
| `.../core/Orgs.java`, `Users.java`, `Members.java`, `Roles.java`, `Invitations.java`, `Portal.java`, `SsoApi.java` | The management operations |
| `.../core/Events.java`, `Webhooks.java` | The event log and the webhook outbox worker |
| `.../events/`, `.../core/Reconcile.java`, `Cleanup.java`, `Purge.java` | The Keycloak listener, reconciliation with Phase Two, cleanup and the purge job |
| `stack/setup/setup.mjs` | Exactly how each environment is configured |

## 7. Tests and evidence

```
bin/poc test                      # all suites on the regression pins (node 12.3.0); ~25 min; writes conformance/evidence/twerkos/
bin/poc test headless hosted      # selected suites
SDK_SET=latest bin/poc apps       # the same apps on the latest SDK set (node 12.4.0), in local/latest/
SDK_SET=latest bin/poc test       # all suites on the latest set; writes conformance/evidence/twerkos-latest/
bin/poc python                    # the Python suite (workos 10.9.0) against env-c; writes conformance/evidence/python/
bin/poc emulator                  # headless and directory-sync (seeded, no SCIM) against @workos/emulate, for comparison
```

Suites:

| Suite | Covers |
|---|---|
| `environments`, `headless`, `hosted`, `providers`, `enterprise-idps`, `custom-ui` | The proof of concept (progress.md, first half) |
| `groundwork` | Database pagination, purge, listener cleanup, `Idempotency-Key`, the captures |
| `management` | Organization, domain, user, membership and connection writes |
| `roles` | Environment roles, organization roles, permissions, several roles |
| `invitations` | Invitations (API, headless, hosted, Phase Two adoption) and membership status |
| `portal` | Admin Portal links into Phase Two's idp-wizard and admin portal |
| `events` | The event log, webhook endpoints, signed delivery, retries, restart |
| `directory-sync` | Directory Sync: a directory provisioned through WorkOS's SCIM URL, every `directorySync` method (current and deprecated), the `dsync.*` webhooks, delete |
| `directory-ui` | Playwright smoke of the admin UI's Directory Sync pages on env-c (`admin-ui/e2e/directory-sync.spec.ts`; no SDK, so the same on both sets; needs `bin/poc ui` after a UI change) |
| `okta-scim` | Okta's SCIM 2.0 test files ported (`conformance/scim/okta-scim.test.mjs`, plain `fetch`, no SDK): the SPEC file on a generic directory, the CRUD file on an Okta directory (D-114, D-115) |
| `authkit-js` | `@workos-inc/authkit-react` 0.16.3 on `@workos-inc/authkit-js` 0.20.5 in a single-page app (`apps/authkit-spa`, :5177) on env-c, in devMode: sign-in, refresh, reload, a dead refresh token, sign-out, all through CORS on `POST /user_management/authenticate` (D-136; [apps/authkit-spa/README.md](../apps/authkit-spa/README.md)) |
| `extras` | Standalone SSO API, passkeys, hosted emailed code, social provider routing |
| `matrix` | Which SDK versions the suites and the apps actually loaded |

- Results go to `conformance/evidence/RESULTS.md`, one column per SDK set. Per-check JSON evidence goes
  under `conformance/evidence/twerkos/` (pins), `twerkos-latest/` and `python/`.
- The SDK set is chosen by `SDK_SET` (`pins`, the default, or `latest`). The apps must be started with
  the same value: `SDK_SET=latest bin/poc apps` copies them to `local/latest/` and installs
  `@workos-inc/node` 12.4.0 there; nothing else about them changes.
- `enterprise-idps` skips Okta and Entra unless `OWNER_SIGNIN=1`, because they need you to sign in. Their recorded runs are in `providers/P1-P3-*.json`.
- The hosted tests drive your installed Chrome through Playwright, using a throwaway profile.
  They do not touch your own Chrome profile.
- `management` starts a small DNS server on UDP 5354 for the domain-verification checks, and `events`
  starts webhook receivers on this machine and restarts the Keycloak container once (about 30 s).
- `groundwork` turns Postgres statement logging on for a moment to show that each list page is one
  bounded query.
- Tests change state: they create users, organizations, roles, invitations and events. Run
  `bin/poc setup && bin/poc apps` to return to a clean baseline.
- Unit tests: `cd extension && mvn test`.

### Trying the new operations by hand

```
cd conformance && NODE_EXTRA_CA_CERTS=../local/caddy-root.crt node -e '
const { WorkOS } = require("./sdk-latest/node_modules/@workos-inc/node");
const e = require("../local/stack.json").envs["env-a"];
const w = new WorkOS({ apiKey: e.apiKey, clientId: e.clientId, apiHostname: e.host, port: e.port });
(async () => {
  const org = await w.organizations.createOrganization({ name: "Hand made" });
  const inv = await w.userManagement.sendInvitation({ email: "someone@example.test", organizationId: org.id });
  console.log(org.id, inv.acceptInvitationUrl);            // the email is in Mailpit: http://127.0.0.1:18025
  console.log((await w.adminPortal.generateLink({ organization: org.id, intent: "sso" })).link);
  console.log((await w.events.listEvents({ events: ["organization.created", "invitation.created"] })).data.length);
})();'
```

Environment settings (default role, several roles, domain uniqueness, DNS resolver, webhook rules,
invitation URL, token lifetime) are set through the operator API:

```
curl -X PUT http://127.0.0.1:28080/admin/realms/env-a/workos/config -H "Authorization: Bearer <admin token>" \
  -H 'content-type: application/json' -d '{"config":{"multiple-roles":"false"}}'
```

The settings and the rest of the operator API are listed in `extension/README.md`. A value of
`null` removes a setting; `GET` on the same path shows what is set.

## 8. Okta and Entra (env-c)

Both are set up and connected to env-c: see needs-owner.md §1–2 for the app settings.

**Signing in.**
1. Open http://localhost:3004 in your own Chrome, where your Okta or Microsoft session lives.
2. Click **Sign in**.
3. Enter an email in the connection's domain:
   - `…@phasetwo.io` goes to Okta, as your Okta test user;
   - `…@entra-users.example` goes to Entra.
4. Home-IdP discovery sends you to the IdP. You return as a member of the local "Okta" or "Entra"
   organization.

**Other setup details.**
- `bin/poc setup` re-adds both connections from the untracked `local/vendor-idps.sh`.
- env-c runs on plain `localhost:8090`, because Entra accepts `http://` reply URLs only for
  `localhost` (D-19).

**Recording a run again.** `node conformance/enterprise-owner-browser.mjs start|finish Okta|Entra|Google|Microsoft|GitHub`.
See needs-owner.md for the exact commands.

**Microsoft and GitHub sign-in.** Both are on env-c with your own apps (needs-owner.md §6–7):
`local/vendor-idps.sh` adds them from `local/microsoft-client.env` and `local/github-client.env`
through `stack/setup/add-social-idp.mjs`.

**Adding another SAML IdP.**
```
node stack/setup/add-saml-idp.mjs env-c <alias> '<metadata URL>' <OrgName> <email domain> <ConnectionType>
```
Then add the same line to `local/vendor-idps.sh` so it survives setup.

## 8a. Custom UI example (env-d)

`bin/poc apps` also starts WorkOS's custom-UI example: frontend http://localhost:5176, API server
:3007. Its source is unchanged.
- The example can't be pointed at another API host, so env-d answers as `api.workos.com` (D-28).
- The example's server reaches it through the strict proxy `stack/workos-proxy.mjs` on :3128.

**In any browser:** email-first sign-in with a password or a magic code works. Only the example's
server talks to the API. For example:
- `solo@umbrella.test` signs in with a password;
- `dana@acme.test` shows the organization picker;
- the magic code arrives in Mailpit.

**SSO, Google, sign-out and the sign-in endpoint** send the browser to `api.workos.com`. Use a
throwaway Chrome profile through the pass-through proxy:

```
"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" --user-data-dir="$(mktemp -d)" \
  --proxy-server=http://127.0.0.1:3129 --ignore-certificate-errors http://localhost:5176
```

`--ignore-certificate-errors` is needed because Caddy's local CA signs `api.workos.com`. Keep it to
the throwaway profile.

Try `sam@globex.test` (OIDC) or `ian@initech.test` (SAML) at the corporate IdP.

**Logs:**
- the server's proxy connections: `local/logs/workos-proxy-3128.jsonl`;
- the server's own log: `local/logs/custom-ui-server.log`.

**Suite:** `bin/poc test custom-ui`.

## 8b. Migration from WorkOS (env-m)

The rehearsal of [migration-implementation-plan.md](migration-implementation-plan.md) §10 moves a
seeded WorkOS emulator into a fresh environment, `env-m` (`https://env-m.localhost:8443`, with the SSO
host alias `https://sso-m.localhost:8443`):

```
TWERKOS_MIGRATION_BASE_URL=http://host.docker.internal:4100 bin/poc up   # the migration reads the emulator
bin/poc setup
stack/scripts/migration-rehearsal/rehearse.sh   # seeds and starts the emulator on :4100, then steps 1-6
```

It writes `local/migration-rehearsal/` (the seed, a password CSV of rehearsal users, the connection
file, `result.json`). Step 2 runs in the admin UI (`admin-ui/e2e/migration.spec.ts`); the SSO sign-in
uses the `corp` realm as the IdP: the SAML connection's ACS URL is on the SSO host alias, and the
OIDC connection's redirect URI is on WorkOS's host with the new URL added. To run the conformance
suites against the migrated environment afterwards:

```
node stack/scripts/migration-rehearsal/run.mjs conformance-ready   # env-m gets env-a's stack-local settings
cd conformance && NODE_EXTRA_CA_CERTS=../local/caddy-root.crt TWERKOS_ENVS=env-a=env-m node --test tests/management.test.mjs
```

Evidence of a mapped run goes to `conformance/evidence/twerkos-env-m/`. Without
`TWERKOS_MIGRATION_BASE_URL` the stack reads `https://api.workos.com`. Live probes of a real WorkOS
account are in `stack/scripts/workos-live/` (they read `.env`).

## 9. Troubleshooting

| Symptom | Fix |
|---|---|
| App shows an auth error or `invalid_client` after a setup | Run `bin/poc apps`. The apps hold the old API keys |
| `*.localhost` doesn't resolve | Chrome and curl resolve it to 127.0.0.1 themselves. Other tools may need `/etc/hosts` entries for env-a, env-b, kc and idp `.localhost` (env-c is plain `localhost`) |
| Port in use on start | The stack uses 8443, 8090, 28080 and 18025, and the apps use 3000–3004. Free them, or edit `stack/docker-compose.yml` |
| Signed in as the wrong user, or straight through without a prompt | Keycloak's browser session is still alive. Sign out in the app, or use a new incognito window |
| Redirected to the IdP when you expected the password page | The email's domain belongs to an SSO-only organization (Globex). This is intended |
| Signed out after about a minute in env-a | Check the app log. A refresh failure signs you out, and the token lifetime there is 60 s |
| Changes to the extension don't show up | Run `bin/poc up`. It rebuilds the JAR and restarts Keycloak; the data survives |
