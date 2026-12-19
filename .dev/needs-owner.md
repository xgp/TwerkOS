# Needs the owner

Only things the agent could not do itself. Each item says what is needed and what it unblocks.
Everything else is built and recorded in `progress.md`.

**Open now:** §19, Directory Sync: Okta and Entra ID runs after Phase 2. §8, a real Apple sign-in (skipped for now by the owner). §11 and §12, two admin UI
P2 items that need a decision (IdP Attributes, Test SSO). §9, the admin UI questions
from step 0, were decided on 2026-12-01 and are kept as a record. Optional: §5, removing what
the captures left in the WorkOS Demo environment. Everything else below is done and kept as a record
of what was set up in the owner's accounts.

## 1–2. Okta and Microsoft Entra ID: done (2026-11-15)

With the owner's go-ahead, both apps were set up through the owner's Chrome, and P1/P3 are recorded
for each (`conformance/evidence/twerkos/providers/P1-P3-Okta.json`, `P1-P3-Entra.json`).

| | Okta | Entra |
|---|---|---|
| Where | org <okta-org> | tenant <tenant-id> |
| App | "TwerkOS PoC env-c". The app left by the first, refused attempt was fixed in place | "TwerkOS PoC env-c", non-gallery |
| SSO / reply URL | `http://localhost:8090/realms/env-c/broker/okta-saml/endpoint` | `http://localhost:8090/realms/env-c/broker/entra-saml/endpoint` |
| Entity ID / audience | `http://localhost:8090/realms/env-c` | same |
| Claims | NameID email; `email`, `firstName`, `lastName` (`user.profile.*`) | NameID `user.mail`; `email` = `user.mail` |
| Assigned | the owner's Okta test user | the owner's guest account |
| Local org / domain | Okta / `phasetwo.io` | Entra / `entra-users.example` |

`bin/poc setup` re-adds both connections from the untracked `local/vendor-idps.sh`.

To record a run again, sign-in is in your own Chrome:

```
cd conformance
NODE_EXTRA_CA_CERTS=../local/caddy-root.crt node enterprise-owner-browser.mjs start Okta
# open the printed URL in Chrome and sign in
NODE_EXTRA_CA_CERTS=../local/caddy-root.crt node enterprise-owner-browser.mjs finish Okta
```

Or run `OWNER_SIGNIN=1 bin/poc test enterprise-idps` and sign in in the fresh Chrome window that
opens.

## 3. Google OAuth client: done (2026-11-15)

Set up with the owner's go-ahead:
- A dedicated project, `twerkos-poc`, in the phasetwo.io Google Cloud organization.
- Google Auth Platform: app "TwerkOS PoC", audience **Internal** (phasetwo.io accounts only, no
  verification needed). Agreeing to Google's API Services User Data Policy is part of that setup.
- Web client "TwerkOS PoC env-c", redirect URI
  `http://localhost:8090/realms/env-c/broker/google/endpoint`. Google takes `http://` only on
  `localhost`, so the real client is on env-c. env-a keeps its placeholder for the P2 routing check.

The client ID and secret are in the untracked `local/google-client.env`. `local/vendor-idps.sh`
adds the client to env-c after every `bin/poc setup`, using `stack/setup/add-google-idp.mjs`.

The owner's Google sign-in is recorded in `providers/P2-Google-signin.json`.

## 4. Real WorkOS captures: done (2026-11-15)

The owner created a test API key (`sk_test_`, "Demo" environment
`environment_01XXXXXXXXXXXXXXXXXXXXXXXX`, client `project_01XXXXXXXXXXXXXXXXXXXXXXXX`) and enabled
Email + Password and Magic Auth. The key is in the untracked `.env` and `local/workos-real.env`.

The findings and fixes are D-26 and D-27.

## Decided: refresh replay window (2026-11-15)

The owner chose to keep the 30 s window (D-27). Real WorkOS is more lenient; this stack stays stricter.

---

# Next scope

## 5. Left in the WorkOS Demo environment by the captures

WorkOS has no API to delete an environment role. The next-scope capture therefore left behind:

- the environment role `twerkos-capture-role`;
- the permission `twerkos-capture:read`.

Everything else it created (users, organizations, invitations, webhook endpoints) was deleted by the
run. **Needed:** delete the role and the permission in the WorkOS dashboard (Roles & Permissions), if
you want the environment as it was. Nothing depends on it; a later capture run reuses them.

## 6. Microsoft sign-in: done (2026-11-26)

- App registration "TwerkOS PoC env-c social" in tenant <tenant-id>, single
  tenant, client `<client-id>`, web redirect URI
  `http://localhost:8090/realms/env-c/broker/microsoft/endpoint`, one client secret ("twerkos env-c").
- Credentials are in the untracked `local/microsoft-client.env`; `local/vendor-idps.sh` adds the
  provider to env-c after every `bin/poc setup` (`stack/setup/add-social-idp.mjs`).
- The owner's sign-in is recorded in `extras/X4-Microsoft-signin.json`: method `MicrosoftOAuth`.

## 7. GitHub sign-in: done (2026-11-26)

- OAuth app "TwerkOS PoC env-c" under the owner's account, client `<client-id>`, callback
  `http://localhost:8090/realms/env-c/broker/github/endpoint`. The owner confirmed access so a client
  secret could be generated, and authorized the app.
- Credentials are in the untracked `local/github-client.env`, added to env-c the same way.
- The owner's sign-in is recorded in `extras/X4-GitHub-signin.json`: method `GitHubOAuth`.

To record either again (the sign-in is in your own Chrome):

```
cd conformance
NODE_EXTRA_CA_CERTS=../local/caddy-root.crt node enterprise-owner-browser.mjs start GitHub      # or Microsoft
# open the printed URL in Chrome and sign in
NODE_EXTRA_CA_CERTS=../local/caddy-root.crt node enterprise-owner-browser.mjs finish GitHub
```

Both providers return the same email for the owner. The second sign-in then meets Keycloak's
"Account already exists" page and links only after confirmation (D-14); for the recording, the local
env-c user made by the first sign-in was deleted before the second.

## 8. Apple sign-in: open (owner chose to skip it for now, 2026-11-26; confirmed 2026-12-01)

**State.** `provider=AppleOAuth` routes to `appleid.apple.com` (`extras/X4.json`, placeholder client
on env-b). A real sign-in is not recorded.

**Why it is not a click like the others.** Apple accepts only public HTTPS return URLs, never
`localhost` or `http`. An environment therefore has to be reachable from the internet under a host
name, and bound to that name. The agent did not expose the local stack on its own.

**What it takes.**
1. A public HTTPS host for one environment, for example a tunnel to Caddy, and that host set as the
   environment's hostname (`PUT /admin/realms/{realm}/workos/environment`).
2. In the Apple developer account: an App ID with Sign in with Apple, a Services ID whose domain is
   that host and whose return URL is `https://<host>/realms/<realm>/broker/apple/endpoint`, and a
   Sign in with Apple key (`.p8`).
3. A client secret: a JWT signed with that key (ES256, at most six months), placed with the Services
   ID in the `apple` identity provider (OpenID Connect, `workos.connection_type=AppleOAuth`, D-47).
4. `enterprise-owner-browser.mjs` gains `Apple`, and the sign-in is recorded as the others were.

**Unblocks.** The last part of X4.

## 9. Admin UI: questions from step 0: decided (2026-12-01)

From [admin-ui/validation.md](admin-ui/validation.md). The owner took the recommendation for 9.1 to
9.4. 9.5 was withdrawn when the owner moved branding to Auth.it's theme. The specs are written to
these answers.

### 9.1 The admin UI answers on every environment hostname

**Found (check 2).** Caddy proxies each environment hostname to the whole server, so
`https://env-a.localhost:8443/realms/master/twerkos/` and `/admin/master/console/` answer there too.
A customer-facing hostname then serves the team's admin UI and Keycloak's admin console.

**Recommendation.** The `twerkos` provider answers 404 when the request's host is an
environment hostname (the extension's `HostRealmResolver` already knows them). The operator guide
gains a reverse-proxy rule that sends `/admin/` and `/realms/master/` only on the admin host. The
local Caddyfile gets that rule in step 1.

**Decided:** as recommended.

### 9.2 Invite-only sign-up

**Found (check 6).** With `registrationAllowed=false`, an invited person without an account cannot
accept: Keycloak refuses `prompt=create` with "Registration not allowed".

**Recommendation.** Keep `registrationAllowed=true` and gate registration with a new authenticator,
`ext-workos-signup-gate`, which lets a registration through only when sign-up is on or the session
carries a pending invitation for that email (implementation spec §4.6). The "Sign up" link stays
visible unless the theme hides it.

**Decided:** the sign-up gate, as recommended.

**Alternative.** Create the user when the invitation is accepted, and send Keycloak's set-password
action. That reverses D-31 and adds an email round trip before the first sign-in.

### 9.3 Return and success URLs of the Admin Portal and the SSO wizard

**Found (check 4).** phasetwo-admin-portal 0.66 and idp-wizard 0.63 accept no return or success
URL. The wizard ends on "Setup is complete — you can close this window." WorkOS's `return_url` and
`success_url` and the dashboard's Admin Portal settings therefore have no effect.

**Recommendation.** Add an optional `return_url` to both apps, in the Phase Two repositories:
- the wizard shows a "Back to <app>" button on its completion step and in the header;
- the portal shows the same in its header;
- the URL travels in the portal-link token, so it cannot be injected through the query string.

The extension then passes the stored URL. Until then the dashboard marks the settings "not yet
used".

**Decided:** as recommended. The change is made in the Phase Two repositories.

**Built here (step 9, D-64):** the dashboard stores and shows the logo redirect and success URLs
(`_providerConfig.workos.portal.*`) marked "Not yet used". Nothing was changed in the Phase Two
repositories; the extension passes the URLs once a portal and wizard release reads them.

### 9.4 Organization SSO requirement in a Phase Two attribute

**Found (reading keycloak-orgs 0.197, not exercised).** Phase Two lets anyone holding the
organization role `manage-organization` rewrite organization attributes (`PUT
/realms/{realm}/orgs/{id}`). That includes the `org-admin-<orgId>` user that portal sessions run as.
D-14's `workos.require_sso` is such an attribute, so an organization's own admin could turn its SSO
requirement off through the Phase Two API.

**Recommendation.** Move the policy into the extension's `WOS_ORG` table in step 3, as the
implementation spec now says (§5.3). Confirm whether a fix is also wanted before then, for example
by ignoring the attribute when its last writer was not a realm admin.

**Decided:** wait for step 3; no interim change.

### 9.5 Radius and font tokens in the phasetwo-ui login theme: withdrawn

**Found (check 3).** keycloak-themes 0.94 emits `--radius` and `--font-sans` from
`_providerConfig.assets.theme.v2.radius` and `fontFamily`. The admin portal uses them; the
`phasetwo-ui` login theme does not (compiled Tailwind values). The older `attributes-v2` theme uses
none of the v2 tokens.

**Recommendation.** Fix phasetwo-ui in keycloak-themes to read both variables, as the portal does.
Until a release carries it, the extension writes overlay CSS for radius and font (implementation
spec §6), and removes it when the theme catches up.

**Withdrawn.** The owner asked whether the spec had chosen the wrong theme, and it had. Branding now
copies Auth.it:
- its Keycloakify theme and Keycloakify patch;
- the realm attribute `_providerConfig.branding.login`;
- its email providers.

The phasetwo-ui tokens no longer matter for sign-in pages (implementation spec §6;
[validation.md](admin-ui/validation.md) §3, owner review).

## 10. Branding display name renames the environment: decided and built (2026-12-01)

**Found (step 8).** The implementation spec maps the branding display name to the realm
`displayName`. The admin UI's environment switcher, the environment list and the team name also read
the realm `displayName`, so saving "Acme" as the display name of env-c shows "Acme" in the switcher
instead of "env-c". In WorkOS the environment names (Production, Staging) are separate from the
team's display name.

**Recommendation.** Give an environment its own name, a realm attribute
`_providerConfig.workos.environment-name` written when the environment is created or renamed, and
read it in `EnvironmentSummaries`, falling back to the realm name. The display name then only
brands sign-in pages, emails, the portal and the wizard. Built as the spec says until decided.

**Decided:** as recommended. Environments get their own name attribute; the branding display name
no longer renames the environment. Built (D-63): `_providerConfig.workos.environment-name`.

## 11. IdP Attributes page (admin UI step 11, P2): open

**Found.** The dashboard spec (§13) describes custom and predefined IdP attributes whose values are
returned in SSO profiles' `custom_attributes`. The implementation spec has no design for it, and
building it changes the WorkOS SSO API's profile output (today `custom_attributes` is not filled from
connection mappers).

**Recommendation.** Store the attribute list per environment (`_providerConfig.workos.idp-attributes`),
add an attribute-importer mapper per custom attribute on each connection (as Edit attribute mapping
does for the standard ones, into a user attribute `workos.custom.<name>`), and return those in
`custom_attributes` of `getProfile`/`getProfileAndToken` and of SSO sign-ins. Predefined attributes
stay off until asked for. Skipped until decided.

## 12. Test SSO page (admin UI step 11, P2): open

**Found.** WorkOS's Test SSO runs scenarios against a built-in Test Organization and Test Provider.
The build plan names the local stand-in corporate IdP (realm `corp`) as the Test Provider, but that
realm exists only in the local stack; a production server has no test IdP, and creating one per
environment (a realm or an external service) is not specified.

**Recommendation.** Ship an optional "Test Provider" as a second, hidden realm per server
(`twerkos-test-idp`) created by the operator setup, with one SAML client per environment and fixed
test users, and a Test SSO page that creates the Test Organization and runs the SP-initiated, guest
domain and error scenarios through the SSO API with a dashboard callback. Skipped until decided.

## 13. Webhook outbox: an unreachable endpoint delays every other delivery (found in step 11): open

**Found.** The outbox worker posts up to 25 due deliveries in one run, one after another, each with a
5-second connect and 10-second read timeout. Endpoints whose receiver is gone (here: endpoints a
test left behind, pointing at closed local ports) keep up to 12 retries each, so a run can spend
minutes on them while other environments' deliveries wait. The acceptance test E6 failed until the
endpoints were removed. This is the design since NS-13, not a change of the admin UI.

**Recommendation.** Post deliveries of different endpoints concurrently (a small pool per run), and
stop an endpoint's deliveries for a while after several consecutive connection failures (WorkOS
disables an endpoint after repeated failures and says so in the dashboard). Not changed here: it
alters delivery behaviour of the WorkOS API.

## 14. keycloak-orgs 0.200 refuses out-of-domain SSO profiles, including the standalone SSO API (found packaging the Docker image): open

**Found.** keycloak-orgs 0.200 (in `phasetwo-keycloak:26.8.2`, now the base of the stack and the
image) adds `ext-auth-org-domain-fbl-verifier` to every realm's first broker login flow
(GHSA-gvcc-4vw2-6wvr): an organization's identity provider cannot create or link an account for an
email outside the organization's domains. For AuthKit sign-ins this matches WorkOS, and the extension
now ends it with WorkOS's `access_denied` / `profile_not_allowed_outside_organization` before
keycloak-orgs's error page (`ext-workos-sso-domain-gate`, D-67; acceptance test N-P passes). For the
standalone SSO API (`sso.getAuthorizationUrl` → `getProfileAndToken`), WorkOS returns the profile of
any email the connection authenticates, and no organization membership is involved; here such a
sign-in is now refused with `access_denied`. No acceptance test covers an out-of-domain profile
through the SSO API.

**Recommendation.** Keep the refusal: it is a security fix, and the account it prevents is the
takeover path the advisory describes. If SSO API callers need out-of-domain profiles, the
way to get them without creating an account would be a separate first broker login flow for
SSO-API sign-ins that issues the profile without a Keycloak user; that is a design change in this
extension, not done here.

## 15. Publish the TwerkOS image (found writing the quickstart): decided and built (2026-12-02)

**Found.** The quickstart starts by building the image from this repository (several minutes, the
whole source tree). A published image would make it one `docker run`.

**Recommendation.** Publish `quay.io/phasetwo/twerkos:<version>` from CI on each tag, built by the
same `Dockerfile`, and change the quickstart's first step to a `docker pull`. Not done here: it needs
a registry repository and CI credentials.

**Decided.** The owner created `quay.io/garth/twerkos` and the repository secrets `QUAY_USERNAME` and
`QUAY_ROBOT_TOKEN`. `.github/workflows/image.yml` publishes every push to `main` for amd64 and arm64,
tagged with the UTC timestamp and `latest`. The quickstart pulls `latest`.

## 16. Migration from WorkOS: the owner's decisions O-1 to O-9 (plan §3): decided (2026-12-07)

The owner accepted every default below, and D-79 (an imported SP signing key turns signed
AuthnRequests on) and D-80 (requests name the new URL when the WorkOS one is not served here) as built.

The migration was built with every default of [migration-implementation-plan.md](migration-implementation-plan.md)
§3, unanswered: imports and the sync emit no events or webhooks (O-1); imported webhook endpoints are
disabled until cutover (O-2); no invitation emails, with "re-send pending invitations" at cutover
(O-3); the WorkOS key is stored encrypted until finish (O-4); "also accept this key" is an opt-in
checkbox (O-5); "last seen" comes only from requests TwerkOS served (O-6); `manage-users` and
`manage-realm` are needed (O-7); keycloak-bcrypt 1.8.0 is in the image (O-8); the fallback runs 14
days after cutover (O-9). Two refinements, recorded as decisions: imported invitations and webhook
endpoints keep their WorkOS IDs, tokens and secrets (D-76), and the fallback also runs before
cutover (D-77).

## 17. Migration: open questions about WorkOS (plan §11): open, for a paying customer to ask

WorkOS support does not answer accounts without a paid plan (owner, 2026-12-07), so these stay open
until a paying customer who is migrating asks them, or the behaviour can be seen in that customer's
account. Each changes what an operator can do, not the design. Until answered, the defaults in
brackets hold, and the migration guide does not depend on any answer.

- **The certificate endpoints** (`saml_idp_signing_certs`, `saml_sp_signing_cert`,
  `saml_sp_encryption_certs`) answer 404 "Connections API migration capabilities … not enabled for
  your environment" (D-70). Will WorkOS enable them for a migration, and do they return SP private
  keys? [The connection file supplies the IdP details; SP private keys only for connections moved to
  customer-owned key pairs.]
- **A bulk export of connection configuration** (IdP metadata URL, entity ID, SSO URL, OIDC client
  ID, each connection's ACS URL and SP entity ID). [The operator copies them from the dashboard.]
- **Whether WorkOS serves a connection whose `acs_url` override is on a customer domain** CNAMEd to
  WorkOS, so the new URL works before DNS moves. [Verification before DNS moves is the operator's
  word; after, a sign-in on the new URL verifies it.]
- **Whether existing connections moved to the custom API domain**, and the exact OIDC redirect URI
  and SP metadata URL formats. [Each connection's URL is read from the dashboard into the file.]
- **The environment's issuer mode.** [`client_id`; `issuer-mode: legacy` is available.]
- **`mfa_challenge` and `sso_required` ordering** on the password grant: observed only with MFA off
  (D-71); the development environment's dashboard offers no MFA switch (Authentication: Methods, Features, Add-ons). [mfa_challenge counts as a right password; sso_required does not.]

## 18. Migration: what was not built on 6 December: done (2026-12-07)

- **AuthnRequest signing with an imported SP signing key:** built (D-79). The import turns signed
  requests on; Keycloak's own code signs with the imported key through a session wrapper, with no
  second copy of Keycloak internals.
- **An OIDC sign-in through the migrated callback URL:** run in the rehearsal. It found that requests
  named the WorkOS URL even when that URL is on WorkOS's own host, which would send the browser back
  to WorkOS; fixed (D-80).
- **The conformance suites against a migrated environment:** 83 of 90 pass; the 7 others need data
  that `bin/poc setup` seeds, or an example app bound to env-m, or are correct for a migrated
  environment (progress.md, "Conformance suites against the migrated environment"). The browser
  suites that drive the example apps were not run against env-m.

## 19. Directory Sync: open (2026-12-17)

For [`directory-sync-plan.md`](directory-sync-plan.md). Nothing is built yet.

**Decisions: decided (2026-12-17).** The owner took the default for D-1 to D-6 in the plan's §3.
The one that most changes the design is **D-1**: whether SCIM groups come from
organization roles, as keycloak-orgs PR 544 built them, or from TwerkOS's own directory groups with
a group-to-role mapping. Decided: the latter. TwerkOS uses organization roles as WorkOS roles,
so PR 544's mapping would turn every IdP group into a WorkOS role, and it would let the IdP rename,
delete or fill roles such as `admin`.

**Things only the owner can do** (Phase 0):

- **A SCIM directory in the WorkOS development environment: done (2026-12-17).** The owner signed
  in to the dashboard in Chrome and the agent did the rest:
  - created the organization "TwerkOS SCIM Test" and a Custom SCIM v2.0 directory in the Demo
    environment;
  - stored its bearer token in `local/workos-scim-test.token`, untracked;
  - answered Phase 0.1–0.3 (plan §11; captures in `captures/dsync/`).

  The directory is kept for the migration rehearsal. Its two test users were deprovisioned; one
  group, "Engineering", remains.
- **Okta and Entra ID provisioning runs against WorkOS: done (2026-12-17).** The owner signed in to
  both consoles and pasted each directory's token into the IdP; the agent did the rest:
  - WorkOS organizations "TwerkOS SCIM Okta" (directory type `okta scim v2.0`) and "TwerkOS SCIM
    Entra" (`azure scim v2.0`, bearer token), tokens in `local/workos-scim-okta.token` and
    `local/workos-scim-entra.token`, untracked;
  - in Okta, the app "TwerkOS SCIM capture (WorkOS)", the group "SCIM Capture Platform" (renamed
    during the run) and its push; the test user was unassigned and is deactivated in WorkOS;
  - in Entra ID, the non-gallery app "TwerkOS SCIM capture (WorkOS)" with `externalId` remapped to
    `objectId` (WorkOS requires a GUID), scope "all users and groups" with provisioning **off**
    (only on-demand runs send anything), and the security group "SCIM Capture Engineering" (Alice
    Smith, KC Wizard Test);
  - answered Phase 0.8 (plan §11; captures in `captures/dsync/`).

  All of it is test data and can be deleted after the TwerkOS runs below, which reuse the two apps
  with a new Tenant URL and token.
- **Okta and Entra ID provisioning runs** against a deployed TwerkOS environment (the tenants of §1–2):
  **done (2026-12-18)** except the SCIM Validator, which failed in its own page before sending a
  request (P6.4 in `directory-sync-tasks.md`). Retried on 19 Dec 2026 with a new Entra-type directory on env-a
  (`local/twerkos-scim-validator.*`, the owner pasting the token): the page loaded the default
  attributes, then failed again with `reading 'split'`; its console shows its own backend's 500, and
  no request reached TwerkOS (the directory stayed `validating`). A fault of Microsoft's validator;
  retry when it is fixed (the owner chose to leave it open, 2026-12-19). The Okta app and the Entra app now point at TwerkOS
  directories on env-a; the Entra app's mapping is back to `objectId`.
  - Okta's "SCIM 2.0 Test App (OAuth Bearer Token)";
  - an Entra ID non-gallery app, once with Entra's default attribute mapping (`externalId` ←
    `mailNickname`) and once with WorkOS's (`objectId`);
  - in both, push users and a group, then deprovision.

  The public URL is the owner's Cloudflare tunnel to `http://localhost:8080` (hostname in `local/vendor-idps.sh`, untracked)
  (the local stack), so the agent runs these in Chrome after Phase 2, with the owner signed in. The
  same URL serves the Microsoft Entra SCIM Validator. [Without
  these runs, SCIM conformance rests on recorded request sequences and the scim-bridge rules.]
- **A base image with keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2** (Phase 0.9): **decided
  (2026-12-19)**: the owner moved both images to `phasetwo-keycloak:26.8.3.1797620458`, which ships
  keycloak-orgs 0.210 (0.211's one change does not touch TwerkOS) and keycloak-scim-server 1.10.0.2;
  the swap is gone (D-124). The current
  `phasetwo-keycloak:26.8.2` has 0.200 and 1.7.0.1; the newest builds (17 Dec 2026) have 0.205
  (26.8.2) and 0.207 (26.8.3), still with 1.7.0.1. [Default taken in P1.1: both Dockerfiles swap the
  two jars, pinned by SHA-256. When a release ships them, move the base digest and drop the swap.]
- **How WorkOS applies group-to-role mappings** (P3.3, D-99): **checked (2026-12-19)** in the owner's
  dashboard: (1) and (3) answered and built (D-125: directory users show the default role, a
  mapping change emits `dsync.user.updated`, clearing the last mapping resets to the default); (2)
  needs an environment with Directory Provisioning, which the Demo environment lacks. WorkOS's role assignment has no API,
  so it was not probed, and the documentation could not be read from the unattended run. Three
  questions for a WorkOS dashboard check on a test directory: (1) does a directory that maps no
  group still set its users' roles (to the default role), or leave them to the API; (2) is a role
  set through `PUT /user_management/organization_memberships/{id}` on a directory-managed
  membership overwritten at the next group change, or refused; (3) does a mapping change alone
  (no IdP request) update the memberships at once and emit `organization_membership.updated`, and
  does it also emit `dsync.user.updated`. [Defaults taken in D-99: (1) left to the API until the
  first mapping; (2) accepted, then overwritten at the next recomputation; (3) at once, with
  `organization_membership.updated` only.]
- **Run the Python SDK suite once** (P4.4b, 2026-12-18): **done (2026-12-18)**, 9 passed, 0 failed. The unattended runs cannot start Python:
  `bin/poc python` and every direct `pytest` call need approval. With the stack up (`bin/poc up &&
  bin/poc setup`), run `bin/poc python` once and commit what it writes under
  `conformance/evidence/python/` (or hand the failures to the next run). The three
  `test_k3_directory_sync_*` cases were checked without Python: every request they make, with the
  SDK's parameters, was replayed against env-c in Node (52/52), and the SDK's models, errors and
  paging were read against them. [Default taken: P4.4b is `[owner]` and the loop goes on with the
  Node evidence (P4.4c) and P4.5; P4.6's gate lists the Python run as not done until this is.]
- **Run the latest SDK set's app-driven suites once** (P4.4d, 2026-12-18): **done (2026-12-18)**, the seven suites green on 12.4.0 and the apps back on pins. The unattended run
  cannot restart the apps on the latest set: `SDK_SET=latest bin/poc apps` needs approval. With the
  stack up, run `SDK_SET=latest bin/poc apps`, then `SDK_SET=latest bin/poc test environments
  hosted providers custom-ui invitations portal matrix`, then `bin/poc apps` (back to pins), and
  commit `conformance/evidence/twerkos-latest/` and `RESULTS.md`. Until then `RESULTS.md`'s latest
  row counts those seven suites from the 2 December run; the eight suites that do not drive the
  apps passed on 12.4.0 on 18 December (85/0/2, P4.4c). [Default taken: P4.4d is `[owner]` and the
  loop goes on with P4.5; P4.6's gate lists this run as not done until it is.]
- **Fetch the third-party SCIM sources for Phase 6** (P6.1–P6.3, 2026-12-18): **done (2026-12-18)**, both sources are under `local/` and P6.1–P6.3 are back to `[ ]`. P6.1 turns
  the rules of WorkOS's `scim-bridge` `docs/workos-scim-requirements.md` into test cases, P6.2 runs
  `scim-bridge`'s demo mode against the stack, and P6.3 ports Okta's SCIM 2.0 spec and CRUD test
  files. None of the three exists on this machine, and the unattended run cannot fetch them:
  WebFetch, `gh api` and `git clone` of github.com/workos/scim-bridge all need approval. No default
  is possible: the rules cannot be written without the document. To unblock, either approve those
  fetches for one run, or put the sources where the run can read them (both under the git-ignored
  `local/`):
  - `git clone --depth 1 https://github.com/workos/scim-bridge.git local/scim-bridge` (P6.1 reads
    `docs/workos-scim-requirements.md`; P6.2 runs it, after its own `npm install` or build, which may
    also need approval);
  - Okta's "SCIM 2.0 Spec Test" and "SCIM 2.0 CRUD Test" files from
    developer.okta.com/standards/SCIM/SCIMFiles/ into `local/okta-scim-files/`.

  Then set P6.1–P6.3 back to `[ ]` in `directory-sync-tasks.md`. [Default taken: the three tasks
  are `[owner]`; the loop goes on with P6.5's gate (full suite, `progress.md` saying what Phase 6
  still lacks) and Phase 7.]
- **Directory users outside the organization's verified domains** (P6.2b, D-112, 2026-12-18):
  **decided (2026-12-19)**: (1) match WorkOS: a new directory user off the verified domains becomes a
  pending member with an invitation (task P9.1 in `directory-sync-tasks.md`, built as D-128); (2) an
  existing outsider stays refused with the 409. Deprovisioning matched to WorkOS's documentation
  (D-129, 19 Dec 2026).
- **idp-wizard's SCIM wizards stop at step 1 for an organization admin** (D-130, 2026-12-19): open,
  for Phase Two upstream. idp-wizard 0.68's first SCIM step reads `GET /realms/{realm}/orgs/config`,
  which keycloak-orgs 0.210 answers only to a realm manager, so an IT admin signed in by a portal
  link cannot continue. TwerkOS answers that read itself on environment hostnames (D-130). The
  owner files the issue (draft in `local/upstream-idp-wizard-scim-config.md`, untracked) on
  keycloak-orgs or idp-wizard; remove TwerkOS's route once a release fixes it.
- **Who writes a directory user's name to the user's profile** (D-129, 2026-12-19): **decided
  (2026-12-19): keep D-112**; the organization whose directory created the user writes its name. WorkOS's
  Directory Provisioning page says directory-provided names reach the user's profile only when the
  organization has domain capture on for the user's email domain (a verified domain alone is not
  enough), and never otherwise, even for users the directory created. TwerkOS (D-112) lets the
  organization whose directory created the user write the profile, and no other. Matching WorkOS
  would need Phase Two's equivalent of domain capture first.
  WorkOS's Directory Provisioning (AuthKit's documentation, read in P6.2b) adds a directory user
  whose email is not on one of the organization's verified domains as a **pending** member and
  emails them an invitation; they become a member only by accepting it. TwerkOS makes every new
  directory user an active member at once (Phase Two's SCIM create), whatever the domain, and
  refuses a create naming an existing user of the environment who is neither a member nor on a
  verified domain (Metatavu's 409), because adopting them would let an IdP claim any account by
  email. Two questions: (1) should a new directory user outside the verified domains be invited
  (pending, an invitation email) as on WorkOS, rather than made an active member; (2) should such
  an existing user get an invitation (201 to the IdP, the membership pending) instead of the 409.
  Both need the invitation path in the SCIM create, and (1) changes what every current directory
  does. [Default taken in D-112: neither; new users stay active members, existing outsiders stay
  refused.]
- **An Okta directory's deactivation under `dsync-inactive-users = keep`** (P6.3b, D-115,
  2026-12-18). **Not checkable by the agent (2026-12-19)**: WorkOS's "keep" (custom
  management flow) is turned on by WorkOS support, not in the dashboard (D-125). The default stands
  unless the owner asks support to turn it on in the Demo environment. On WorkOS's Okta test directory (an environment on the default, delete inactive
  users), `active: false` removes the SCIM user as a `DELETE` does: the directory user is gone from
  the API, `dsync.user.deleted`, and Okta's reassignment creates a new user. Whether WorkOS's
  "keep inactive users" setting changes that for Okta directories can be checked only by switching
  the setting in the WorkOS dashboard and rerunning `probe-dsync-okta-deactivation.mjs`.
  [Default taken in D-115: `keep` does not apply to Okta directories; their deactivated users are
  removed either way, since a kept inactive user would sit beside the new user Okta's reassignment
  creates.]
- **Run the migration rehearsal with its directory** (P7.5c, 2026-12-18). The rehearsal's WorkOS
  is now `stack/scripts/migration-rehearsal/workos-standin.mjs` (the emulator plus Directory
  Sync's routes and SCIM endpoint), and `run.mjs directories` checks the directory's migration.
  Running it needs two commands the loop may not run without approval: restarting the stack with
  the stand-in as WorkOS (`TWERKOS_MIGRATION_BASE_URL=http://host.docker.internal:4100 bin/poc
  up`) and stopping the earlier rehearsal's emulator on :4100 (`rehearse.sh` does it with
  `pkill`). Then `stack/scripts/migration-rehearsal/rehearse.sh` (no failed step) and `bin/poc up`
  again without the variable (and `bin/poc apps` if `bin/poc setup` ran). [Default taken: P7.5c is
  `[owner]`; the loop goes on with P7.5b and P7.6.]
