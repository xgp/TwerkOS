# Migrating an existing WorkOS installation to TwerkOS

Status: exploration, 5 Dec 2026. Nothing here is implemented. Each claim says where it comes from:
TwerkOS code (`file:line`), Keycloak source, the WorkOS docs/OpenAPI (fetched 5 Dec 2026), or
`p2-inc/workos-keycloak-migrator` (the "migrator"). Inferences are marked as such.

## Short answers

1. **Bulk migration plus a sync.** Yes, and it is simpler than the migrator, because TwerkOS
   already stores WorkOS IDs as attributes and uses them when present (`Directory.java:43,93-100`).
   A bulk import that writes those attributes keeps every `user_`, `org_`, `om_` and `conn_` ID, so
   the customer's database needs no remapping. For the sync, poll the WorkOS **Events API** instead
   of receiving webhooks: it is ordered, has a cursor, keeps 90 days and needs no public endpoint.
   Passwords come from a WorkOS support export (bcrypt), backed by a lazy check against WorkOS at
   first sign-in.
2. **Client compatibility.** For apps on the WorkOS SDKs and for custom code calling the WorkOS
   API: mostly yes, once the API hostname points at TwerkOS. The paths, request and response
   formats, JWKS path and discovery path match. These things still change: the API key (today
   only `sk_test_` keys can be imported), the webhook secret, and the issuer for environments in
   WorkOS's "legacy" issuer mode. Every user signs in again, because WorkOS sessions cannot be
   carried over. Generic OIDC libraries that use **WorkOS Connect** (`/.well-known/openid-configuration`
   and `/oauth2/*` on the AuthKit domain) are not compatible today; those paths answer 501.
3. **Enterprise SSO.** Not today. TwerkOS hands IdPs Keycloak broker URLs
   (`/realms/{realm}/broker/{alias}/endpoint`), and WorkOS uses `/sso/saml/acs/{key}`. A reverse
   proxy rewrite alone does not work, because Keycloak checks the SAML `Destination` against its own
   URL (`SAMLEndpoint.java:846-851`). Serving the old URLs needs a small Keycloak IdP subclass (see
   [SSO connections](#sso-connections)). Even then, only connections whose ACS URL is on a hostname
   the customer owns (a WorkOS custom domain) can move without the IdP admin. Connections on
   `auth.workos.com`, the default, need one change at each IdP. We can make that change small and
   permanent.

## What has to move

**Exportable through the API** means the WorkOS API returns it. **Support** means a request to
support@workos.com. **Gone** means WorkOS does not release it at all.

| Item | Source in WorkOS | TwerkOS today | Keeps WorkOS ID? | Notes |
|---|---|---|---|---|
| Organizations (name, external_id, metadata, stripe id) | API `GET /organizations` | Supported | Yes, if written to attribute `workos.id` | `POST /organizations` mints a new ID, so import must write attributes directly |
| Organization domains (verified state) | API, on the org | Supported, DNS TXT | Stored in `WOS_ID_MAP` | Needs an import path that marks them verified without a fresh DNS check. TwerkOS domains are unique across orgs by default; set `domain-uniqueness=off` if the source has duplicates |
| Users (profile, email_verified, external_id, metadata, locale) | API `GET /user_management/users` | Supported | Yes, attribute `workos.id` | `createUser` mints IDs and refuses `password_hash` (`Users.java:145-147`) |
| Password hashes | **Support** only. CSV `email,password_hash,first_name,last_name` (WorkOS "export from WorkOS" guide) | Not supported | n/a | `$2b$10$` bcrypt for passwords set in WorkOS. Imported hashes pass through (`$scrypt$`, `$firebase-scrypt$`, `$argon2id$`, `$pbkdf2$`). WorkOS's own wrappers (`$bcrypt-pbkdf2-*`, `$bcrypt-ssha*`) cannot be converted. Keycloak has no bcrypt provider built in; [keycloak-bcrypt](https://github.com/leroyguillaume/keycloak-bcrypt) adds one (see [Passwords](#passwords)) |
| OAuth identities (Google, GitHub, Microsoft) | API `GET /users/{id}/identities` | Supported as Keycloak federated identities | n/a | The social IdP needs the customer's own OAuth client. WorkOS's shared dev OAuth apps do not carry over |
| Organization memberships, role and multiple roles | API `GET /organization_memberships` | Supported | Yes, attribute `workos.org_membership_id` | Keep `status` (inactive, pending); the migrator drops it |
| Environment roles, organization roles, permissions | API `/authorization/*` | Supported | Role IDs: `WOS_ID_MAP` | The migrator reads only the first page of roles; paginate |
| Invitations (pending) | API `GET /invitations` | Supported | No (minted) | Re-send after cutover, because tokens and links change |
| Applications: client IDs, redirect URIs, logout URIs | Dashboard (no API) | Supported | **Yes**, a given client_id is accepted (`Environment.java:217-222`) | Copy redirect URIs by hand or from a dashboard export |
| API keys | Dashboard; secret shown once | Supported | **No** for `sk_live_` (`ApiKeys.java:24-31` accepts `sk_test_` only, via templates) | A small change: accept any value and store its hash (lookup is already by hash, `ApiKeys.java:124`) |
| Webhook endpoints | API `GET /webhook_endpoints`; secret not readable | Supported | No | Receivers get a new secret. Delivery retry timing differs |
| SSO connections (SAML, OIDC) | Partly by API; see [SSO connections](#sso-connections) | Supported as Keycloak org IdPs | Yes, IdP config `workos.id` | No create API in TwerkOS; created by idp-wizard or Keycloak |
| SAML IdP signing certs | API `GET /connections/{id}/saml_idp_signing_certs` | n/a | | Public certificates |
| SAML IdP entity ID, SSO URL, metadata URL | Dashboard or support (not in the API: `GET /connections/{id}` returns only id, org, type, name, state, domains, timestamps) | n/a | | Often the customer's IdP admin can give the metadata URL again |
| SAML SP signing and encryption **private** keys | **Gone** ("WorkOS holds the corresponding private key, which is never exposed") | n/a | | Matters only if the IdP checks signed AuthnRequests or encrypts assertions |
| OIDC client secret | **Gone** (write-only) | n/a | | The IdP admin issues a new secret, or the customer still has it |
| Directory Sync (SCIM) connections, directory users and groups | API for data; bearer token **gone** | Supported (SCIM server and the `/directories`, `/directory_users`, `/directory_groups` routes); import not yet | | The import is Phase 7 of `directory-sync-plan.md`; the token can be kept (see Directories (SCIM) below) |
| MFA factors (TOTP) | **Gone** (secrets never exported) | TOTP supported | | Users re-enroll |
| Sessions, refresh tokens | **Gone** | n/a | | Every user signs in again (refresh tokens are looked up by hash, `Sessions.java:148-150`) |
| Branding (logo, colors) | Dashboard | Supported (`Branding.java`) | | Re-upload |
| Email templates and sending domain | Dashboard and DNS | Templates supported | | New SMTP and DNS records |
| Audit Logs | API | **Not supported** (501) | | Export and archive; nothing to import into |
| Events history | Events API, 90 days | Events API, 30 days | No | Event IDs and cursors restart |
| FGA, Vault, Pipes, Radar, feature flags | | Not supported | | Out of scope |

## Integrations to change

### Apps on the WorkOS SDKs or custom code calling the WorkOS API

| What the app uses | If the customer has a WorkOS custom API domain and moves its DNS to TwerkOS | If the app uses `api.workos.com` |
|---|---|---|
| API base | No change | Set `apiHostname` (Node), `api_hostname` (Ruby), `base_url` (Python), `baseUrl` (PHP). D-28 shows that binding `api.workos.com` itself behind a proxy also works, but that is for tests, not production |
| `WORKOS_API_KEY` | Changes until `sk_live_` import is added | Same |
| `WORKOS_CLIENT_ID` | No change (preserved) | No change |
| JWT verification via `getJwksUrl` | No change; keys are fetched at runtime and `kid` is new | Same |
| `iss` check | No change if the environment uses WorkOS's default "ClientId" issuer mode (`https://<host>/user_management/<client_id>`, matching `Ctx.java:38-40`). **Changes** if it uses legacy mode (`iss` = `https://api.workos.com`) | `WORKOS_ISSUER` changes |
| Sealed session cookies (authkit-nextjs and others) | Old cookies fail at the next refresh, so the user signs in again | Same |
| Stored `user_`, `org_`, `om_`, `conn_` IDs | Valid if the import keeps IDs | Same |
| `getAuthorizationUrl`, `authenticateWith*`, logout, `generateLink` | Same paths | Same |

Not covered: WorkOS's `iss` contains the environment's default client ID even when the token came
from another client. TwerkOS uses the token's own client ID (`Ctx.java:38`). This matters only for
environments with more than one AuthKit client.

### Generic OIDC libraries

- **Against the per-client discovery URL**
  (`https://<api host>/user_management/<client_id>/.well-known/openid-configuration`): TwerkOS
  serves it (`WorkOSRoot.java:278`). It needs checking that the documents list the same endpoints.
- **Against WorkOS Connect / the AuthKit-as-OAuth-server** (`https://<authkit domain>/.well-known/openid-configuration`,
  `/oauth2/authorize|token|jwks|userinfo`, also used for MCP auth with DCR): **not served**. To
  keep these clients unchanged, TwerkOS would have to serve those paths on the AuthKit hostname.
  Keycloak's own OIDC endpoints could do most of the work behind a path mapping, but `iss` would
  have to be the AuthKit origin.

### AuthKit hosted UI domain

The AuthKit domain is `*.authkit.app` by default, or a custom one such as `auth.example.com`. Apps
reach the hosted UI through `/user_management/authorize` on the API host, so most apps are
unaffected. What breaks is any direct link to AuthKit pages (`/sign-in`, `/sign-up`, invitation
and reset links in emails already sent, bookmarks). TwerkOS's hosted pages live under
`/realms/{realm}/...` (`Hosted.java:254-282`). If the customer owns the AuthKit domain, a few
redirects (`/sign-in` and `/sign-up` to `/user_management/authorize`) would cover the common links.

### Webhook receivers and Events API consumers

- **Webhook receivers:** the URL stays the same. The secret changes, and the event list is
  narrower (`supported-operations.md:139-146`; no `dsync.*`, `connection.activated`, `magic_auth.*`
  and others).
- **Events API consumers:** the cursor resets, and event IDs start again.

### Enterprise IdPs and directories

These are the integrations owned by the customer's customers. They are covered in detail in the
next two sections.

### Email and DNS

- Email: a new sending domain, or the existing one with new SPF/DKIM records.
- DNS: move the custom API domain, the AuthKit domain and the Admin Portal domain to TwerkOS, with
  TLS. TwerkOS binds one hostname per realm, so more than one hostname per environment needs a
  proxy in front (`.dev/decisions.md:217-225`).

## SSO connections

### The URLs WorkOS gives an IdP

From the WorkOS IdP setup guides:

| Item | Default | With a WorkOS custom API domain |
|---|---|---|
| SAML ACS URL | `https://auth.workos.com/sso/saml/acs/{external_key}` | `https://<custom domain>/sso/saml/acs/{external_key}` (inferred from "your custom domain will act as the ACS URL") |
| SAML SP entity ID | `https://auth.workos.com/{external_key}`, or a per-connection override | Not documented |
| OIDC redirect URI | Shown in the dashboard; the format is not documented | Not documented |
| OIDC IdP-initiated logout | `https://auth.workos.com/sso/oidc/idp-logout/{external_key}` | |
| SCIM base | `https://api.workos.com/scim/v2.0/<segment>` | `https://<custom domain>/scim/v2.0/<segment>`. Directories created before the custom domain stay on `api.workos.com`. The segment is the directory's `external_key` (confirmed 17 Dec 2026) |

The docs do not say whether existing connections move to the custom domain automatically. For
each connection, the ACS URL in the WorkOS dashboard is the source of truth.

**What this means.**
- Connections on `auth.workos.com` cannot be served by anyone but WorkOS. Each of those IdPs needs
  one change, whatever we build.
- Connections on a customer-owned domain could move with no IdP change, **if** TwerkOS answers on
  the same URL.

### What TwerkOS does today

From `Connections.java:147-170` and the Keycloak source:

- **ACS URL and OIDC redirect URI:** `{origin}/realms/{realm}/broker/{alias}/endpoint`.
- **SP metadata:** `.../endpoint/descriptor`.
- **SP entity ID:** configurable per IdP (Keycloak's `entityId`). It can be set to the old
  WorkOS value today, so the audience check passes.
- **ACS path:** fixed. Keycloak validates:
  - the response `Destination` against `Urls.identityProviderAuthnResponse(baseUri, alias, realm)`
    (`SAMLEndpoint.java:321,481,846-851`)
  - the assertion audience and the `Recipient` against that `Destination` (`SAMLEndpoint.java:684-691,1100-1104`)

  So a proxy that rewrites `/sso/saml/acs/{key}` to the broker path fails: the IdP signed
  `Destination=https://auth.example.com/sso/saml/acs/{key}`, and Keycloak expects the broker URL.
- **AuthnRequest:** Keycloak sends `AssertionConsumerServiceURL` = the broker URL
  (`SAMLIdentityProvider.java:147,176`). Entra ID rejects a request ACS URL that is not registered
  (AADSTS50011). Okta ignores it unless "other requestable SSO URLs" is on.

### What it would take to answer on the old URLs

This is a design, checked against the source but not run.

1. **Routing.** Add `sso` subpaths to the root filter. `POST /sso/saml/acs/{key}` and the OIDC
   callback are forwarded inside the server to `/realms/{realm}/broker/{alias}/endpoint`. Look the
   alias up by a new IdP config field (`workos.external_key`, or the full legacy ACS URL).
2. **A SAML IdP subclass** (`workos-saml`, extending `SAMLIdentityProvider` and its factory), with
   an optional per-IdP `legacyAcsUrl`:
   - `callback()` builds `SAMLEndpoint` with a `DestinationValidator` subclass that also accepts
     `legacyAcsUrl`. The constructor takes the validator (`SAMLIdentityProvider.java:122-129`).
   - `performLogin()` passes an `AuthenticationRequest` whose redirect URI is `legacyAcsUrl`, so
     the AuthnRequest names the URL the IdP has registered.
   - The SP metadata descriptor publishes `legacyAcsUrl`.
3. **An OIDC IdP subclass** with `legacyRedirectUri`, used in both the authorize request and the
   token request (`AbstractOAuth2IdentityProvider.java:579`, plus the token request in its
   `Endpoint`).
4. **The import** sets `entityId` to WorkOS's SP entity ID and `legacyAcsUrl` /
   `legacyRedirectUri` to the WorkOS values, read from the dashboard per connection.

This is the same thing WorkOS offers for migrating *into* WorkOS:
- `POST/PATCH /connections` accepts `saml_options.acs_url` ("custom ACS URL override"),
  `sp_entity_id`, `sp_signing_key_pair`, `sp_encryption_key_pairs` and `oidc_options.redirect_uri`.
- Their import guide says to use them "to avoid IdP-side reconfiguration".
- We would be building the same feature on our side.

### Certificates

- **SP signing key:** only matters if the IdP checks signed AuthnRequests, which is rare and off by
  default in Okta and Entra. If it does, the IdP needs the new certificate, or the IdP must read SP
  metadata from a URL we serve.
- **SP encryption key:** if the IdP encrypts assertions to WorkOS's certificate, the new server
  cannot decrypt them. The IdP must take the new certificate.
- **Do this while still on WorkOS:** move each such connection onto a customer-owned key pair with
  `PATCH /connections` (`sp_signing_key_pair`, `sp_encryption_key_pairs`, both write-only and
  importable). The rotation happens on WorkOS, under the customer's control, and the same key then
  moves to TwerkOS. The import has to put that key in a Keycloak key provider scoped to the IdP.
  Today the SP uses the realm's key, so this is new work.
- **IdP signing certs:** public, readable from the API. Nothing to do.

### Making the unavoidable IdP change as small as possible

For connections on `auth.workos.com`:

1. **Before cutover**, give every connection a customer-owned ACS URL, e.g.
   `https://sso.example.com/sso/saml/acs/{external_key}`. Keep the external key and the SP entity
   ID unchanged.
2. **Ask each IdP admin to add that URL** next to the old one, not to replace it.
   - Entra ID allows several reply URLs.
   - Okta allows "other requestable SSO URLs".
   - Google Workspace and some smaller IdPs allow only one, and need a short coordinated switch.

   The ask is one field, with no new certificate, no new entity ID and no new metadata.
3. **Point `sso.example.com` at WorkOS first** (through a WorkOS custom domain, if WorkOS accepts
   it as that connection's ACS URL), so the new URL works before the move. Then point it at
   TwerkOS at cutover. *Unconfirmed: whether WorkOS will serve a connection on an overridden
   `acs_url` host. Ask WorkOS.*
4. After that, the IdP never needs touching again, whichever server answers.

IdP-initiated sign-in posts to the IdP's default ACS. It follows whichever URL the admin makes the
default.

OIDC connections: the redirect URI changes the same way (most IdPs allow several). The client
secret has to be issued again by the IdP admin unless the customer kept it.

### Directories (SCIM)

*Revised 17 Dec 2026 by [`directory-sync-plan.md`](directory-sync-plan.md) §7, which has the
details.* The first version of this section said both the URL and the token must change. Three
findings change that:

- The token cannot be exported, but it need not change. TwerkOS can store it when someone enters
  it, or check the token the IdP presents against WorkOS's SCIM endpoint on first use and keep its
  hash. WorkOS's own `scim-bridge` keeps the IdP's token the same way ("change the URL and keep the
  credential"). A WorkOS directory confirmed the check on 17 Dec 2026: 200 with the token, 401
  without, and no change to the directory.
- The IdP holds SCIM ids (`scim_user_…`, `scim_group_…`) that the REST API does not expose: it has
  only `directory_user_…`/`directory_group_…`. But WorkOS's SCIM endpoint returns them, with the
  full SCIM records, to anyone holding the token. With the token, TwerkOS maps them onto the
  imported users and groups by `externalId`, so the IdP's existing `PUT`, `PATCH` and `DELETE`
  requests find their users and nothing is re-provisioned.
- The SCIM URL is `…/scim/v2.0/{external_key}`. It moves with DNS only for directories on a custom
  API domain that existed before the directory was created. Those can migrate with no IdP change.
  Directories on `api.workos.com` need the base URL changed, and nothing else.

One exception, found on a WorkOS Entra ID directory the same day: WorkOS preselects **OAuth client
credentials** as the authentication method for new Entra directories. TwerkOS does not offer that
method yet, so an Entra directory that kept it changes its Tenant URL and moves to a bearer token
in Entra (plan §7.4, §12).

TwerkOS still has no Directory Sync API (501) until that plan is built.

## Bulk migration and sync

### Order

The migrator's order works (`Main.java:148-155`):

1. environment roles
2. organizations
3. organization roles
4. domains
5. connections (stubs completed from the dashboard export)
6. users
7. identities
8. memberships
9. invitations

### Writing to TwerkOS

The WorkOS create endpoints mint new IDs, so the import cannot just replay the WorkOS API against
TwerkOS. Two options:

- **An operator import API** under `/admin/realms/{realm}/workos/import`, next to the existing
  operator API (`WorkOSAdminResource.java`). It takes WorkOS objects as WorkOS returns them, writes
  the `workos.id` attributes and `WOS_ID_MAP` rows, and accepts `password_hash` in the formats
  WorkOS exports. **Recommended:** it keeps the mapping in one place, and it can be tested with the
  conformance captures we already have.
- Keycloak's admin API plus attribute writes, as the migrator does. It works, but it has to repeat
  TwerkOS's storage rules (where each ID lives) outside TwerkOS.

### Carry over from the migrator

- `workos.id` as the key, with email or name only as a fallback, and SKIPPED on a conflicting
  `workos.id`
- a cursor per step, saved after each page, for resume
- an API-key fingerprint guard, so the import cannot pull from the wrong environment
- a hash of each source object, so re-runs skip unchanged ones
- rate limits with `Retry-After`

### Fix while porting

- paginate roles
- keep membership `status`
- keep the membership ID on the membership (`workos.org_membership_id`, `Directory.java:434-444`),
  not on the user
- store the connection ID under `workos.id`, the key TwerkOS reads
- do not swallow role-grant failures

### Sync: Events API, not webhooks

The migrator's webhook path does not actually apply most events:
- `WebhookEventRouter` is never called.
- Organization, membership, role and connection events are only logged
  (`WorkOSWebhookResource.java:95-105`).
- There is no ordering and no dedupe.

Polling `GET /events` avoids all three problems:
- Events come oldest first, with an `after` cursor stored in a realm attribute.
- A failed batch is retried from the same cursor, and event IDs give dedupe for free.
- It needs no inbound HTTPS endpoint during the transition.
- Start the cursor just before the bulk run begins (`range_start`), so changes during the bulk run
  are replayed.

Events to apply: `user.*`, `organization.*`, `organization_domain.*`, `organization_membership.*`,
`role.*`, `organization_role.*`, `invitation.*`, `connection.*`.

WorkOS emits no event for:
- password changes
- MFA enrollment
- connection configuration edits (only activated, deactivated and deleted)
- redirect URI or branding changes

Those are handled at cutover (passwords, below) or frozen during the window (configuration).

### Passwords

1. Request the hash export from WorkOS support close to cutover. Import the hashes with the users.
   Bcrypt needs a Keycloak `PasswordHashProvider`; Keycloak has none built in. The policy already
   keeps maxLength 72 for this (`PasswordPolicies.java:29`).

   **Bcrypt provider: [keycloak-bcrypt](https://github.com/leroyguillaume/keycloak-bcrypt)**
   (Apache-2.0, v1.8.0, needs Keycloak 26.0 or later; TwerkOS runs 26.8.2). From its README:
   - It verifies `$2a$`, `$2b$` and `$2y$` hashes, so WorkOS's `$2b$10$` hashes import as they are.
   - A hash is imported as a password credential with `secretData` `{"value":"$2b$10$..."}` and
     `credentialData` `{"hashIterations":10,"algorithm":"bcrypt"}` (cost read from the hash).
   - A credential whose algorithm or cost differs from the realm's policy is rehashed on the next
     successful login. So the realm can keep Keycloak's default algorithm: imported users are
     checked with bcrypt once, then moved to the default. Only the jar is needed, not its policy.
   - It is one jar for `providers/`, built with signed release attestations
     (`gh attestation verify`). Add it to the TwerkOS `Dockerfile` pinned to a version.

   **To test (not done yet):**
   - A WorkOS `$2b$10$` hash, imported with the credential format above, signs in through the
     TwerkOS `authenticate` endpoint (password grant) and the AuthKit-style login page.
   - After that sign-in, the stored credential's algorithm is the realm default, not bcrypt.
   - With the realm on the default algorithm, the bcrypt provider is still looked up by the
     credential's own `algorithm` (the rehash claim depends on this).
   - A wrong password is refused, and brute-force detection counts it.
   - Passwords over 72 bytes: bcrypt truncates them, so a WorkOS user with a longer password signs
     in with the first 72 bytes only. Check what WorkOS did with those, and whether the TwerkOS
     maxLength 72 policy blocks the sign-in before the hash is checked.
   - Sign-in time at cost 10 (one bcrypt check plus one rehash) against the default algorithm.
2. Passwords changed after the export are caught at first sign-in after cutover. If the local check
   fails and the user has a `workos.password_pending` flag, TwerkOS calls WorkOS
   `POST /user_management/authenticate` (password grant). On success it stores the password, then
   clears the flag.
   - This runs inside TwerkOS's own `authenticate`, with no external REST federation.
   - Unlike the migrator (`WorkOSHttpClient.java:239-252`), treat `mfa_challenge`,
     `email_verification_required`, `organization_selection_required` and `sso_required` as
     *password correct* responses. They all mean the password was accepted.
3. Clear every flag, and turn the fallback off, a fixed time after cutover. Users who never signed
   in reset their password.

### Cutover

1. Freeze configuration changes in the WorkOS dashboard.
2. Let the event sync catch up.
3. Move DNS (API domain, AuthKit domain, SSO domain).
4. Swap the API key in apps.
5. Keep event sync running against WorkOS for a short tail, for writes that reached WorkOS before
   DNS settled.
6. Stop it.

Rolling back before the tail ends means moving DNS back. Writes made on TwerkOS in the meantime are
not synced back. The migrator has no rollback either.

## Work this would need in TwerkOS, in order of value

1. Operator import API that keeps IDs, with `password_hash` (bcrypt first) and a bcrypt hash
   provider ([keycloak-bcrypt](https://github.com/leroyguillaume/keycloak-bcrypt), to be tested).
2. Accept `sk_live_` (any) API keys on import.
3. Legacy SSO URLs: `/sso/saml/acs/{key}` and the OIDC callback, routed to SAML and OIDC IdP
   subclasses with `legacyAcsUrl`/`legacyRedirectUri`, plus per-IdP SP key pairs.
4. Events API sync job, with lazy password check against WorkOS.
5. An option for legacy issuer mode (`iss` = origin).
6. Directory Sync API on keycloak-orgs SCIM.
7. WorkOS Connect paths (`/.well-known/openid-configuration`, `/oauth2/*`) on the AuthKit host,
   for generic OIDC and MCP clients.
8. AuthKit page redirects (`/sign-in`, `/sign-up`) on the AuthKit host.

## Questions for WorkOS support

- Did existing connections move to the custom API domain when it was added, or do they keep
  `auth.workos.com`?
- What are the exact OIDC redirect URI and SP metadata URL formats, with and without a custom
  domain?
- Which issuer mode is the environment in?
- Will they export connection configuration (IdP metadata URL, entity ID, SSO URL, OIDC client
  ID) in bulk?
- Will WorkOS serve a connection whose `acs_url` override is on a customer domain CNAMEd to them?
