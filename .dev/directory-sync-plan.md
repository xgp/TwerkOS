# Implementation plan: Directory Sync

**Status: draft for the project owner to review. Nothing here is implemented.** Written 17 Dec 2026
on branch `directory-sync-plan`, as the separate plan that
[`migration-implementation-plan.md`](migration-implementation-plan.md) §11 calls P9.

Inputs, in order of authority when they disagree:

1. the instructions given to the implementer
2. the owner's answers to [§3 Decisions for the owner](#3-decisions-for-the-owner)
3. this plan
4. the sources in [§13](#13-sources), read on 17 Dec 2026

Read [`../extension/CLAUDE.md`](../extension/CLAUDE.md) before writing code. Its constraints (wire
contract, isolation, secrets, side effects after commit, changelog rules, the marked uses of
internal APIs) apply to everything here and are not repeated.

The design comes from reading source and documentation. **None of it has been run.** Phase 0 tests
the parts most likely to be wrong. When the plan is wrong, change course, record the finding and
the new decision in `decisions.md` (next free number: D-81), and keep going.

## Contents

1. [Goal](#1-goal)
2. [Scope](#2-scope)
3. [Decisions for the owner](#3-decisions-for-the-owner)
4. [What the building blocks do](#4-what-the-building-blocks-do)
5. [Design](#5-design)
6. [The WorkOS API](#6-the-workos-api)
7. [Migration from WorkOS](#7-migration-from-workos)
8. [Admin UI](#8-admin-ui)
9. [Documentation](#9-documentation)
10. [Tests](#10-tests)
11. [Phases](#11-phases)
12. [Risks and open questions](#12-risks-and-open-questions)
13. [Sources](#13-sources)

## 1. Goal

1. An organization's IT admin connects their identity provider (Okta, Entra ID, any SCIM 2.0
   client) to a TwerkOS environment, through the Admin Portal or with an endpoint and token that
   the operator hands them. Users and groups the IdP pushes become Keycloak users, Phase Two
   organization members and directory groups.
2. Applications read them through WorkOS's Directory Sync API and its events and webhooks
   (`dsync.*`), with the unchanged SDKs, as they do against WorkOS.
3. Directory-provisioned users get AuthKit memberships with `directory_managed: true`, roles from
   group-to-role mappings, and deactivation when the IdP removes them, as WorkOS's Directory
   Provisioning does.
4. A WorkOS environment migrated into TwerkOS brings its directories along. The IdP keeps the
   resource IDs it stored. Its admin changes at most the base URL. For directories on a custom
   domain that moves with DNS, and whose token TwerkOS learns, nothing changes on the IdP (§7).

**Done** means: the phases' tests pass in the container tests and the acceptance suite, an Okta and
an Entra ID tenant provision into a TwerkOS environment end to end, and one migration rehearsal
(§11, Phase 7) passes, recorded in `progress.md`.

## 2. Scope

| In | Out (later or never) |
|---|---|
| `GET /directories`, `GET`/`DELETE /directories/{id}` | `POST /directories/{id}/sync` (Google Workspace only; answers 501) |
| `GET /directories/{id}/users[/{userId}]`, `GET /directories/{id}/groups[/{groupId}]` | Provider-API and file directories: Google Workspace, HRIS (Workday, BambooHR, …), S3 and SFTP |
| Deprecated `GET /directory_users[/{id}]`, `GET /directory_groups[/{id}]` (the SDKs' old methods use them) | OAuth client-credentials SCIM authentication (§12; bearer tokens first) |
| `dsync.activated`, `dsync.deleted`, `dsync.user.*`, `dsync.group.*`, `dsync.group.user_added/removed`, and `dsync.token.created/revoked` on the Events API | Directory user `raw_attributes` beyond what the IdP sent (WorkOS stopped returning data in April 2026) |
| SCIM 2.0 endpoint per directory, at `/scim/v2.0/{external_key}` on the environment's hostname and at Phase Two's `/realms/{realm}/scim/v2/organizations/{orgId}` | SCIM bulk operations (`/Bulk`), which WorkOS does not support either |
| Bearer tokens: two active per directory, generate and revoke | Customer-defined SCIM schemas beyond the core User, enterprise extension and Group |
| Directory Provisioning: `directory_managed` memberships, group-to-role mappings, custom attributes on memberships | Several directories in one organization (Phase Two keeps one SCIM configuration per organization; WorkOS's emulator also allows one) |
| Admin Portal intent `dsync`, through idp-wizard's SCIM wizards | |
| Migration: import, live sync, token carry-over, directory tracker, cutover checklist | |
| Admin UI: directory pages, organization card, settings, migration tracker | |

## 3. Decisions for the owner

The owner decided D-1 to D-6 on 17 Dec 2026, each as the default below. D-7 is a fact, not a choice.
D-1 is the one that most changes the design; it is the only one that touches keycloak-orgs PR 544.

| # | Question | Decided |
|---|---|---|
| D-1 | SCIM groups: serve them from keycloak-orgs 0.211's organization roles (PR 544), or from TwerkOS's own directory groups with group-to-role mappings? | **TwerkOS's own directory groups** (§5.4). TwerkOS uses Phase Two organization roles as WorkOS roles (`data-model.md` §6), so PR 544 would turn every IdP group into a WorkOS role that shows in tokens, in `GET /authorization/organizations/{id}/roles` and in `organization_membership.role`. It would also show WorkOS roles such as `admin` and `member` to the IdP as groups that the IdP can rename, delete or fill. WorkOS keeps the two apart and joins them with a mapping. PR 544 stays useful to Phase Two users without TwerkOS; TwerkOS overrides the six group methods, as PR 544 itself does |
| D-2 | Are users a SCIM directory provisions always environment users (AuthKit users)? | **Yes.** Keycloak has no user that is not a user. TwerkOS behaves as WorkOS does with Directory Provisioning on: every directory user is also a user with a `directory_managed` membership. An environment that used Directory Sync without AuthKit sees these users in `GET /user_management/users`. They cannot sign in until they have a credential or an SSO connection. Listed in `supported-operations.md` under leaks |
| D-3 | What happens when the IdP sends `active: false`, or deletes a user? | **As WorkOS does by default for environments made after 19 Oct 2023:** the directory user is deleted (`dsync.user.deleted`), the membership is deactivated (`organization_membership.updated`, status `inactive`) and the user's sessions in that organization are revoked. The Keycloak user is not disabled (today a SCIM `active:false` disables it realm-wide). An environment setting `dsync-inactive-users` = `delete` (default) or `keep` (state `inactive`, `dsync.user.updated`) covers WorkOS's "custom management flow" |
| D-4 | Does the SCIM endpoint accept the IdP's existing WorkOS token by checking it against WorkOS (§7.3)? | **Yes, for migrated directories only, until the migration is finished plus 14 days** (same window as O-9 of the migration plan). A token WorkOS accepts is stored as an Argon2id hash. Nothing is written to WorkOS: the check is one `GET /Users?count=1` on the directory's WorkOS SCIM URL |
| D-5 | Who can manage directories in the admin UI? | **The SSO connections area** (`view_identity_providers` / `manage_identity_providers`), plus `manage_users` for deleting a directory, which removes memberships' `directory_managed` flags |
| D-6 | Directory `type` for directories made in TwerkOS | **From the wizard the IT admin used** (`okta scim v2.0`, `azure scim v2.0`, otherwise `generic scim v2.0`), corrected to `okta scim v2.0` when the first request carries Okta's `User-Agent` (`Okta SCIM Client 1.0.0`, Phase 0.8). Entra ID sent none that WorkOS recorded, so the wizard is the only source for `azure scim v2.0`. The admin UI can change it |
| D-7 | How are the SCIM resource ids the IdP holds carried over? | **Read from WorkOS's own SCIM endpoint with the directory's token** (§7.3). Phase 0.2 showed they are `scim_user_…`/`scim_group_…`, which the REST API does not expose. This covers WorkOS's own "migrated" directories too. Without the token the ids cannot be read, and the IdP re-matches users on a full sync (§7.4) |

## 4. What the building blocks do

### 4.1 keycloak-scim-server (Metatavu) 1.10.0.2

An organization-level SCIM 2.0 server at `/realms/{realm}/scim/v2/organizations/{organizationId}/`
(`/ServiceProviderConfig`, `/ResourceTypes`, `/Schemas`, `/Users`, `/Groups`). The facts the
design depends on, each read in the source at tag v1.10.0 plus `develop` at `5cd5b2b` (the build
Phase Two published as 1.10.0.2):

- **Pluggable organization backend.** `ScimResources` asks `session.getProvider(
  OrganizationScimServerProvider.class)` (SPI `organizationScimServerProvider`) for an
  `OrganizationScimServer`. Every endpoint is a public method of that class taking an
  `OrganizationScimContext`: `createUser`, `updateUser`, `patchUser`, `listUsers`, `findUser`,
  `deleteUser`, the six group methods and `verifyPermissions`. A provider with a higher `order()`
  becomes the default, and a subclass can override any method. keycloak-orgs PR 544 does exactly
  this for groups.
- **Authentication** (`AbstractScimServer.verifyPermissions`): `KEYCLOAK` (a realm access token with
  `scim-access`), or `EXTERNAL`, which picks by header: HTTP Basic against a username and a PHC
  hash, or a bearer token checked as a JWT (issuer, audience, JWKS) or against a PHC-hashed shared
  secret. Each request is checked again; there are no sessions.
- **Which users SCIM sees.** Users created through SCIM get the realm role `scim-managed`. Only those
  are listed, read, patched or deleted unless `SCIM_MANAGE_ALL_USERS` is on. **The server never
  creates the role.** If the realm has none, creates succeed without it, `GET /Users` fails and
  every delete answers 403. In organization mode the user must also be a member.
- **Attributes.** It stores `userName` (or the email when `SCIM_EMAIL_AS_USERNAME`), the first
  `emails` value, `name.givenName`, `name.familyName` and `active` on the Keycloak user, and any
  attribute whose name equals a user-profile attribute. Everything else in a `POST` or `PUT` is
  dropped without an error. **A `PATCH` on any other path answers 400** ("Unsupported attribute"):
  `title`, `displayName`, `externalId`, `name.formatted`, `phoneNumbers[…]`, `addresses[…]` and the
  enterprise extension's `department`, `employeeNumber` and `manager`, which Entra ID's default
  mapping sends. `externalId` is stored only if the user profile has an `externalId` attribute.
- **`active: false`** disables the Keycloak user (realm-wide).
- **Filters.** `eq` on stored attributes, exact and case-insensitive since 1.9.2; `startIndex` is
  1-based; `count` is capped at 200.
- **Delete.** `DELETE /Users/{id}` calls `OrganizationScimContext.removeMember`; with keycloak-orgs
  that revokes the membership and keeps the Keycloak account.
- **Adoption** (`SCIM_ADOPT_FEDERATED_USERS`, new in 1.10.0): a create that clashes with a member
  who signed in through one of the organization's IdPs takes that account over, when the IdP link
  identifies the requested user.
- **Admin events.** It sends `AdminEvent`s itself, synchronously and inside the transaction, to the
  realm's enabled listeners (so `ext-event-workos` gets them), with `authDetails.userId =
  "SCIM_CLIENT"`: `USER` create/update/delete, and `ORGANIZATION_MEMBERSHIP` create/delete with path
  `organizations/{orgId}/members[/{userId}]`. The representation is attached only when the realm
  has admin event details on.
- **Group PATCH** answers 204 unless `attributes` is given, and is applied as a whole or not at all.

### 4.2 keycloak-orgs 0.211 (PRs 543 and 544)

- **PR 543** moved to keycloak-scim-server 1.10.0.1 and implemented the new abstract methods:
  `isManagedMember` = membership (so a SCIM `DELETE` still revokes membership),
  `getIdentityProviderAliases` = the organization's IdPs, and the settings `manage_all_users` and
  `adopt_federated_users` (component keys `SCIM_MANAGE_ALL_USERS`, `SCIM_ADOPT_FEDERATED_USERS`,
  default off) in the org SCIM API.
- **PR 544** (includes #545) moved to 1.10.0.2. The Phase Two provider is now id `phasetwo`,
  `order()` 100, so it no longer collides with keycloak-scim-server's own `default` provider for
  Keycloak organizations. It serves `/Groups` from the organization's roles: create, rename and
  delete roles, grant and revoke them through `members`, with the default organization roles hidden
  and refused. It sends `ORGANIZATION_ROLE` and `ORGANIZATION_ROLE_MAPPING` admin events.
- **Configuration storage.** One `ComponentModel` per organization in the realm, with **id equal to
  the organization ID**, provider type `org.keycloak.storage.UserStorageProvider`, provider
  `Organization SCIM` (`DefaultScimConfigurationProvider`, `OrgScimUserStorageProvider`). Its config
  is a string multimap holding `ORGANIZATION_ID`, `ENABLED`, `SCIM_AUTHENTICATION_MODE`,
  `SCIM_EXTERNAL_*`, `SCIM_BASIC_AUTH_*`, `SCIM_LINK_IDP`, `SCIM_EMAIL_AS_USERNAME`,
  `SCIM_MANAGE_ALL_USERS`, `SCIM_ADOPT_FEDERATED_USERS`. **An update through Phase Two's API copies
  only those keys onto the existing model and leaves other keys alone**
  (`DefaultScimConfigurationProvider.copyConfigToModel`). So TwerkOS can keep its own keys on the
  same component, and they survive edits from the Phase Two admin console or idp-wizard.
- **API.** `GET`/`POST`/`PUT`/`DELETE /realms/{realm}/orgs/{orgId}/scim`, 404 unless the realm flag
  `_providerConfig.orgs.config.scimEnabled` is on. Secrets are hashed with Argon2id on write.
- **0.211 on Maven Central**, with keycloak-scim-server 1.10.0.2 (checked 17 Dec 2026).

### 4.3 What TwerkOS has today

- `extension/pom.xml` pinned keycloak-orgs **0.200** before Phase 1. The base image
  `quay.io/phasetwo/phasetwo-keycloak:26.8.2` ships `keycloak-orgs-0.200.jar` and
  **`keycloak-scim-server-1.7.0.1.jar`** (listed from the image on 17 Dec 2026). Phase 1 (P1.1)
  moved the pom to 0.211 and 1.10.0.2 and swaps the two jars in both Dockerfiles (Phase 0.9).
- `/directories`, `/directory_users`, `/directory_groups` are WorkOS roots in
  `WorkOSRootPathFilter`, and fall through to `WorkOSRoot`'s 501 catch-all. `scim` is not a root.
- `Portal.generate` answers 501 for `dsync`. `Events.known()` accepts `dsync.*` names that never fire.
- `Directory.membershipJson` hard-codes `directory_managed: false` and `custom_attributes: {}`.
- `WorkOSEventListener` already turns `USER` and organization membership admin events into `user.*`
  and `organization_membership.*` events, so SCIM writes today produce those, never `dsync.*`.
- idp-wizard 0.65 in the image already has SCIM wizards (`scim/scim`, `okta/scim`,
  `entraid/scim`). They check the realm flag, generate a token in the browser, `PUT` the org SCIM
  configuration and show `{authServerUrl}/realms/{realm}/scim/v2/organizations/{orgId}/`.
- Migration: `GET migration/directories` lists WorkOS directories read-only, and the admin UI says
  "Directory Sync (SCIM) is not available yet".

### 4.4 What WorkOS does

Summarised from the research notes; the details are in §6 and §7.

- **No create or update API.** Directories are made in the dashboard or the Admin Portal (`dsync`).
  WorkOS generates the endpoint and the bearer token (`se_…`, shown once, two active at most).
- **The SCIM ids WorkOS gives the IdP are not the Directory Sync ids.** A user create answers
  `"id": "scim_user_…"`, a group create `"id": "scim_group_…"`, and group `members[].value` are
  `scim_user_…`. The REST API has `directory_user_…`/`directory_group_…` and does not expose the
  SCIM ids (`raw_attributes` is `{}`). WorkOS's guide to implementing a generic SCIM client shows
  `directory_user_…` ids in its examples; Phase 0.2 on a real directory showed otherwise
  (`captures/dsync/workos-generic-scim.json`). The SCIM ids can be read back from WorkOS's SCIM
  endpoint with the directory's token (§7.3).
- **SCIM URL** `https://api.workos.com/scim/v2.0/<segment>`, or on a custom Authentication API
  domain `https://<domain>/scim/v2.0/<segment>`. Directories created before the custom domain stay
  on `api.workos.com`. **The segment is the directory's `external_key`** (Phase 0.1), which
  `GET /directories/{id}` returns.
- **`idp_id` is the SCIM `externalId`.** Filters WorkOS supports: `userName eq`, `externalId eq`,
  groups `displayName eq`. Okta sends no `externalId` for groups; WorkOS then sets the group's
  `idp_id` to its `displayName` (Phase 0.8).
- **An `azure scim v2.0` directory refuses a user whose `externalId` is not a GUID**: 400,
  `scimType` `invalidValue`, "externalId must be a Microsoft Entra object ID (a GUID) for Azure
  SCIM v2.0 directories." Entra's default mapping sends `mailNickname`, so every working WorkOS
  Entra directory has been remapped to `externalId` ← `objectId`, and `idp_id` is the Entra object
  ID (Phase 0.8). A missing `externalId` is refused the same way (D-113).
- **An `okta scim v2.0` directory refuses a user whose `externalId` is not an Okta user ID**
  (`00u` and 17 letters or digits, missing included): 400 `invalidValue`, "externalId must be an
  Okta user ID (e.g. `00u...`) for Okta SCIM v2.0 directories.", on create, PUT and PATCH (D-113).
- **Reactivation mints a new directory user.** `active: false` deletes the directory user
  (`dsync.user.deleted`). A later `active: true` on the same SCIM id gives a new
  `directory_user_…` id and `dsync.user.created` (Phase 0.8, Entra).
- **Entra directories have two authentication methods** in the dashboard: bearer token, and OAuth
  client credentials, which is the one preselected (§12).
- **Directory Provisioning** creates AuthKit users and memberships with `directory_managed: true`,
  maps groups to roles (highest priority wins, or all with multiple roles), copies
  `custom_attributes` to the membership, deactivates memberships and revokes sessions on
  deprovision, and refuses `DELETE` of a directory-managed membership with 422
  `organization_membership_directory_managed`.

## 5. Design

### 5.1 One SCIM server, owned by Metatavu, with a TwerkOS backend

```
IdP ──HTTPS──▶ https://{env host}/scim/v2.0/{external_key}/Users …            (WorkOS URL)
               https://{env host}/realms/{realm}/scim/v2/organizations/{orgId}/Users …   (Phase Two URL)
                    │  WorkOSRootPathFilter rewrites the first to /realms/{realm}/workos/scim/v2.0/…,
                    │  whose WorkOSScimResource calls ScimResources' methods with the segment (D-84)
                    ▼
        keycloak-scim-server ScimResources (JAX-RS, parsing, filters, paging)
                    │  session.getProvider(OrganizationScimServerProvider)  → "twerkos" (order 200)
                    ▼
        TwerkOSScimServer extends Metatavu's OrganizationScimServer, holding Phase Two's
          ├─ getScimContext: {external_key} → organization (or an org ID on the Phase Two URL),
          │                  then Phase Two's getScimContext
          ├─ verifyPermissions: TwerkOS tokens, then Phase Two's, then the WorkOS check (§7.3)
          ├─ Users: translate ids, split PATCH, delegate to Phase Two/Metatavu, record the directory user
          ├─ Groups: served from TwerkOS's directory groups (D-1)
          └─ emit dsync.* (core/Events, same transaction) and recompute roles
```

- A new `scim/` package in the extension: `TwerkOSScimServerProviderFactory` (id `twerkos`,
  `order()` 200, `@AutoService(OrganizationScimServerProviderFactory.class)`), the provider and the
  server. Phase 0.4 showed `order()` 200 alone wins over `phasetwo` (100) and `default` with no
  configuration. The image also sets `KC_SPI_ORGANIZATION_SCIM_SERVER_PROVIDER__PROVIDER=twerkos`
  (the SPI is `organizationScimServerProvider`; Phase 1's `ScimProviderOrderTest` checks the
  option), so the choice does not rest on `order()` alone. With the option set, Keycloak loads only
  the named factory of the SPI, so `phasetwo` and `default` are not started (D-83, found in P1.3).
- **Delegate to Phase Two; do not subclass its server.** Phase Two's provider returns an anonymous
  `OrganizationScimServer` and keeps `createScimContext` private (keycloak-orgs 0.211). The TwerkOS
  provider extends `PhasetwoOrganizationScimServerProvider`, takes Phase Two's server from
  `super.getScimServer(session)`, and returns its own subclass of Metatavu's
  `OrganizationScimServer`. That subclass inherits Metatavu's user code (creation, adoption,
  membership, IdP linking), calls Phase Two's server for `getScimContext`, and replaces the group
  methods (D-1). Phase 0.4–0.5 built exactly this (branch `dsync-spike`). Every override is marked `// keycloak-orgs
  0.211:` or `// keycloak-scim-server 1.10.0.2:` as the existing internal-API uses are.
- **No fork of either project**, per the working rule to build in this repo first. §12 lists the
  upstream changes that would let TwerkOS remove code later.
- The Phase Two URL keeps working, so idp-wizard's SCIM wizards and the Phase Two admin console's
  SCIM tab work unchanged against a TwerkOS environment. Both URLs hit the same backend, the same
  ids and the same events.

### 5.2 Routing

- Add `scim` to `WORKOS_ROOTS`. For `/scim/v2.0/{external_key}/{rest}` on an environment hostname,
  `WorkOSRootPathFilter` rewrites to `/realms/{realm}/workos/scim/v2.0/{external_key}/{rest}`, as
  for every WorkOS root, and `WorkOSRoot#scim` hands it to `scim/WorkOSScimResource`, which calls
  the organization endpoints of Metatavu's `ScimResources` with the key as the organization ID.
  (A rewrite straight to `/realms/{realm}/scim/v2/organizations/…` answers 500 in RESTEasy
  Reactive: D-84, found in P1.4.) The filter stays on the event loop with no lookup: the key is
  resolved later, in the session.
- `getScimContext(session, segment)`: if the segment is an organization ID with a SCIM component, use it;
  otherwise look it up (`WOS_ID_MAP` kind `directory_key`, the `external_key` → organization ID). Unknown keys
  answer SCIM 404.
- The context's base URI is the URL the request came in on, so `meta.location` and the `Location`
  header name the WorkOS-style URL to an IdP that uses it (`WorkOSScimResource` sets the session
  attribute `workos.scim-base`; `getScimContext` rebuilds Phase Two's context on it).
- `/scim/v2/…` (without `.0`) is not routed: WorkOS uses `v2.0` only.

### 5.3 Directory users

**Storage: a new table `WOS_DIRECTORY_USER`** (changelog `jpa-changelog-workos-<date>.xml`):

| Column | Meaning |
|---|---|
| `ID` | `directory_user_…`, the REST API's id |
| `SCIM_ID` | `scim_user_…`, the SCIM resource id the IdP stores (unique per directory) |
| `REALM_ID`, `ORG_ID` | Isolation, and the organization the directory belongs to |
| `DIRECTORY_ID` | `directory_…` (the component's `workos.directory.id`) |
| `USER_ID` | Keycloak user ID |
| `IDP_ID` | SCIM `externalId` (nullable; WorkOS requires the key and allows `null`) |
| `STATE` | `active`, `suspended`, `inactive`; internally also `deleted` and `removed` (D-94) |
| `RAW` | The SCIM user as the IdP last described it (JSON, §5.3.2) |
| `CUSTOM_ATTRIBUTES` | Computed from `RAW` and the environment's mappings (JSON) |
| `CREATED_AT`, `UPDATED_AT` | |

Unique on (`DIRECTORY_ID`, `USER_ID`) and (`DIRECTORY_ID`, `SCIM_ID`); (`DIRECTORY_ID`, `IDP_ID`) has a plain index and is not unique, as on WorkOS (D-86, D-94); index on (`REALM_ID`,
`DIRECTORY_ID`, `ID`) for keyset paging. A user attribute could not hold this: one user can be in
directories of several organizations.

#### 5.3.1 Ids

- WorkOS keeps two ids per user: `scim_user_…` for the IdP and `directory_user_…` for the API
  (Phase 0.2). TwerkOS does the same. Outgoing: every SCIM user body's `id` becomes the row's
  `SCIM_ID`, and `meta.location` follows. Incoming `/Users/{id}` and group `members[].value` are
  translated from `SCIM_ID` back to the Keycloak user ID before Phase Two's code runs.
- Both are minted on create (`Ids.id("scim_user")`, `Ids.id("directory_user")`), so new
  directories behave like WorkOS, and on first sight of a user SCIM shows that no row describes
  (provisioned through Phase Two's URL before TwerkOS). An incoming id that is not `scim_user_…` is
  passed on as a Keycloak ID, so IdPs provisioned before TwerkOS keep working (D-91, P2.5). Imported directories keep WorkOS's `directory_user_…` ids and
  learn the `scim_user_…` ids (§7.3).
- **Phase 0.5 (done):** the entities of create, find, list and PATCH are Metatavu's `User` and
  `UsersList` objects, not serialised JSON, so TwerkOS rewrites them before they are written. The
  spike rewrote `id`, `meta.location` and the `Location` header and translated `/Users/{id}` back;
  a find, a list and a PATCH by the new id worked.
- **Rebuild `meta`, do not patch it.** Metatavu's `meta.location` uses the organization ID path
  and the realm's hostname; its `Location` header doubles `v2/`
  (`…/organizations/{orgId}/v2/Users/{id}`); `meta.created` and `lastModified` are fixed epoch
  numbers (`1742947200000`), not the row's times. TwerkOS writes `meta` from the row:
  `location` on `https://{env host}/scim/v2.0/{external_key}/Users/{scim id}` (or the Phase Two
  URL when the request came on it), ISO 8601 timestamps, `resourceType`.

#### 5.3.2 Attributes and PATCH

- **`RAW` is the IdP's view.** On `POST` and `PUT`, `RAW` is the request body (`User` with its
  `additionalProperties`, serialised). On `PATCH`, TwerkOS applies the operations to `RAW` itself
  (`scim/ScimPatch`, RFC 7644 §3.5.2 paths including value filters such as
  `emails[type eq "work"].value` and the enterprise extension's URN-prefixed paths).
- **What the IdPs send** (Phase 0.8, `captures/dsync/okta-to-workos.json` and
  `entra-to-workos.json`). Okta changes a profile with a full `PUT` that echoes `id`, `meta` and
  `groups` from the last response; deactivates with a pathless `replace` of `{active: false}`;
  renames a group with a pathless `replace` of `{id, displayName}`. Entra ID sends one operation per
  attribute, capitalised (`Add`, `Replace`), with `active` as the string `"True"`/`"False"`, and the
  enterprise extension by URN path. `ScimPatch` treats `op` case-insensitively, accepts pathless
  operations whose value is an object, and reads `"True"`/`"False"` as booleans; read-only
  attributes in a `PUT` (`id`, `meta`, `groups`) are ignored. The lenient rules (an `eq` filter
  that matches nothing creates the element, Entra ID's bare `manager` id) are D-90.
- **What Metatavu sees.** TwerkOS passes on only the operations whose path Metatavu stores (§4.1),
  so Entra ID's default PATCHes no longer fail with 400. The rest live in `RAW` only. `active` is
  never passed on (D-3).
- **Directory user fields** come from `RAW`, as Phase 0.2 observed on WorkOS: `email` (primary
  `emails` value, else the first `work`, else the first `home`, null when that is not an address;
  `userName` when it is an email and no entry has a value; D-108), `first_name`/`last_name`
  (`name.givenName`/`familyName`), `name` (`displayName` or `name.formatted`; `null` when the IdP
  sends neither, not built from the parts), `idp_id` (`externalId`). The deprecated fields are
  always empty on WorkOS today: `job_title` and `username` `null`, `emails` `[]`, even when the IdP
  sends `title` and `userName`. `title` and the enterprise extension reach the application only
  through custom attribute mappings.
- **`raw_attributes`** is returned as `{}`, as WorkOS does (Phase 0.2).
- A PATCH that changes nothing WorkOS maps still emits `dsync.user.updated`, with
  `previous_attributes: {}` (Phase 0.2).
- **`custom_attributes`** come only from mappings (D-92): WorkOS answered `{}` for users sent with
  the enterprise extension when nothing was mapped. Mappings are an environment setting
  (`_providerConfig.workos.dsync-custom-attributes`, JSON `[{name, path}]`) with per-directory
  overrides on the component (§5.6). WorkOS's predefined names (`department_name`,
  `employee_number`, `manager_id`, `cost_center_name`, …) may leave out the path and read the
  enterprise extension; any other name gives a SCIM path. A mapped attribute the user lacks is
  `null`. `core/DirectoryUserFields` computes them, and the other fields, when the IdP writes the
  user.
- `role` and `roles` come from §5.4.

#### 5.3.3 Writes

| SCIM request | TwerkOS | Phase Two / Metatavu |
|---|---|---|
| `POST /Users` | Mint the id, store `RAW`. Refuse an `externalId` that is not the IdP's user ID (a GUID for `azure scim v2.0`, `00u…` for `okta scim v2.0`, missing included; also on PUT and PATCH) with WorkOS's 400 (D-113) | Creates the Keycloak user (grants `scim-managed`), adds the membership, links the IdP when `SCIM_LINK_IDP` |
| `POST`, `PUT`, `PATCH` naming another user's `userName` (case-insensitive; deactivated users count, deleted ones do not) | 409 `uniqueness`, `Another user already exists with this username '…'`, before Metatavu (D-109) | Not called |
| `POST`, `PUT`, `PATCH` or reactivation whose chosen email another **active** user has (case-insensitive) | 409 `uniqueness`, `Another user already exists with this email '…'`; a deactivated user's email is free (D-109) | Not called; its copy carries no `emails` |
| `POST` whose `userName` or email already names one Keycloak user outside the directory, who is a member of the directory's organization (a deleted directory's user, an invited or signed-up member) or whose email is on one of its verified domains (another organization's directory user, a user who signed up) | The user is taken, as WorkOS's Directory Provisioning links a directory user to the user with its email: new ids and `RAW`, `scim-managed`, the membership added or made directory-managed and active, 201. The Keycloak user's profile and IdP links untouched; the membership marked `workos.directory_adopted`, so this directory's later writes reach only the directory user, unless a directory of the same organization made the user (`workos.directory_org`) (D-112) | Not called (Phase Two's own adoption of IdP-linked members still runs first) |
| `POST` naming any other existing user of the environment | Refused: an IdP must not claim an account by email. WorkOS invites such a user (pending membership); owner question (D-112) | 409 `User already exists with username` |
| `POST` on an `azure scim v2.0` directory whose `externalId` names one of its SCIM users, active or deactivated, not deleted | A PUT to that user, with a PUT's checks and events: the create's body, the same SCIM id, 201; a deactivated user reactivated (a new `directory_user_…` id, back in its groups), an active one updated, as WorkOS does (D-116) | Its update stores the attributes |
| `POST` for a user the IdP deleted (`removed`) | New `scim_user_…` and `directory_user_…` ids, the membership reactivated, 201, as WorkOS does (D-94) | Its update stores the attributes |
| `active: true` (PUT or PATCH) on a deleted directory user | The SCIM id stays; a new `directory_user_…` id and `dsync.user.created` (WorkOS, Phase 0.8); the membership is reactivated | Not told |
| `PUT`, `PATCH` | Update `RAW`, recompute fields; strip `active` and unstored paths | Updates the stored attributes |
| `active: false` (PUT or PATCH) | D-3: delete the row or set it `inactive`; deactivate the membership; revoke the organization's sessions. On an `okta scim v2.0` directory, as `DELETE` (`removed`, whatever `dsync-inactive-users` says), as WorkOS does (D-115) | Not told: the Keycloak user stays enabled |
| `DELETE /Users/{id}` | The directory user is deleted (`removed`); the SCIM resource answers 404 after and is left out of lists; membership and sessions as for `active: false` (D-94) | Not called: the membership stays, inactive, as WorkOS keeps it |

Membership: `workos.directory_managed=true` and `workos.directory_id` on the Phase Two membership
attributes (the same place `workos.status` lives). `Directory.membershipJson` reads them instead of
the hard-coded `false`, and `custom_attributes` from the directory user.
`DELETE /user_management/organization_memberships/{id}` on a directory-managed membership answers
422 `organization_membership_directory_managed`.

P2.8 (D-95): every successful SCIM create, PUT and PATCH marks the membership (`Members.manage`),
not only a create. The listener cannot report a SCIM membership (Phase Two's admin event comes
before `RAW` is written), so it leaves `SCIM_CLIENT` membership events to `ScimUsers`, which emits
`organization_membership.created` after the write. The 422's message is the WorkOS emulator's.

P2.7a (D-93): `scim/ScimUsers` does the `RAW`, PATCH-split and `externalId` rows above. A PATCH
left with no operation Metatavu stores is not passed on; a PUT is passed on with the Keycloak user's
own `enabled`, since Metatavu writes `enabled = active` on every PUT. A second directory user with
the same `externalId` is accepted, as on WorkOS (D-94, which withdrew D-93's 409).

P2.7b (D-94): the state follows `RAW`'s `active` after every write (`ScimUsers.lifecycle`); the
membership follows each transition through `Members.setStatus`. SCIM's `active` is the directory
user's. Rows are kept in states `deleted` (deactivated, still a SCIM resource) and `removed` (SCIM
`DELETE`, and an Okta directory's deactivation, D-115).

Lookup filters: `userName eq` goes to Metatavu. `externalId eq` is answered from `IDP_ID`, because
Metatavu stores `externalId` only with a user-profile attribute. It must never reach Metatavu: on
1.10.0.2 it answers 500 (an uncaught `UnsupportedUserPath`, Phase 0.5), and Okta and Entra send it
before every create.

Phase 0.5 also confirmed on 1.10.0.2: `POST` drops `title` and `externalId` silently; `PATCH` of
`title` answers 400 `invalidPath`; `PATCH` `active` `"False"` (a string) is accepted and disables
the Keycloak user realm-wide, which D-3 replaces.

### 5.4 Directory groups (default for D-1)

Tables `WOS_DIRECTORY_GROUP` (`ID` = `directory_group_…`, `SCIM_ID` = `scim_group_…`, `REALM_ID`, `ORG_ID`,
`DIRECTORY_ID`, `IDP_ID` = `externalId`, `NAME` = `displayName`, `RAW`, `ROLE_SLUG` nullable,
`CREATED_AT`, `UPDATED_AT`; unique on (`DIRECTORY_ID`, `SCIM_ID`), plain indexes on `NAME` and
`IDP_ID`, D-97) and `WOS_DIRECTORY_GROUP_MEMBER` (`GROUP_ID`, `DIRECTORY_USER_ID`, `REALM_ID`,
`CREATED_AT`; PK on the first two; `jpa-changelog-workos-20261218.xml`).

- The six group methods are overridden and served from these tables (`scim/ScimGroups`). The
  behaviour follows WorkOS's (a live probe, `captures/dsync/workos-groups.json`, D-98), and
  Metatavu's where WorkOS was not probed: `displayName eq` (exact), `externalId eq` and `id eq`
  filters, 1-based paging, `attributes`/`excludedAttributes`, PATCH answers 204, all-or-nothing
  PATCH through `ScimPatch`, members only from this directory's users. A new group may not take
  another's identity, its current `externalId` else its current `displayName` (409, D-110), so a
  name repeats only among groups with an `externalId`; renames are not checked; a PUT or PATCH
  with another group's `externalId` answers 409 (not Metatavu's 409 on a name). A `displayName` and
  member values are non-empty strings, and a body over 2,000 KB answers 413 (D-110). An unknown
  member is dropped, not a 400. On Phase Two's URL Metatavu's `Group` drops
  `externalId` (D-98). `IDP_ID` without an `externalId` keeps the create's name through renames,
  as WorkOS's `idp_id` does (D-100).
- **Role mappings.** A group maps to one role slug (`ROLE_SLUG`). A directory-managed membership's
  roles are recomputed when its groups or a mapping change: the mapped role with the highest
  priority (the environment's role order, `RolesOrder`), or every mapped role when the environment
  allows multiple roles, else the default role. Roles are granted as today, through the Phase Two
  organization roles with the same name (`Members`), so tokens and `organization_membership.role`
  work unchanged. The directory user's `role`/`roles` are the same values.
  P3.3 (D-99, `core/DirectoryRoles`): a directory decides roles only once it maps a group (the
  first mapping recomputes every directory user; clearing the last leaves roles as they are), and
  recomputes on member changes and deletes of mapped groups, mapping changes and every SCIM user
  write; one `organization_membership.updated` per change. The mapping is set through
  `PUT /dashboard/directories/{id}/groups/{groupId}/role`, built ahead of P5.1 with
  `GET …/groups`.
- **D-1 alternative**, if the owner chooses PR 544: drop the override and the tables, read groups
  from organization roles, show `directory_group_…` ids through `WOS_ID_MAP`, and hide TwerkOS's
  environment-role copies from SCIM (they are not among PR 544's hidden defaults). Role mapping is
  then by name only.

### 5.5 Directories

**A directory is the organization's SCIM `ComponentModel`.** No new table. TwerkOS adds its keys to
the same component, which Phase Two's update keeps (§4.2):

| Component key | Value |
|---|---|
| `workos.directory.id` | `directory_…` |
| `workos.directory.external_key` | The URL segment for `/scim/v2.0/{external_key}`, as on WorkOS (Phase 0.1). New directories: 16 random alphanumeric characters, as WorkOS mints them. Migrated: WorkOS's |
| `workos.directory.name` | Display name |
| `workos.directory.type` | `generic scim v2.0`, `okta scim v2.0`, `azure scim v2.0`, … (D-6) |
| `workos.directory.state` | As observed on WorkOS (Phase 0.2): `unlinked` when created; `validating` once a token exists; `linked` on the first SCIM write, with `dsync.activated` (a `GET` does not activate it). Shown as `unlinked` while `ENABLED` is false, without changing the stored state (D-87) |
| `workos.directory.created_at`, `workos.directory.updated_at`, `workos.directory.last_request_at` | ISO 8601; `last_request_at` written at most every five minutes (D-87) |
| `workos.directory.token` (multivalued, at most 2) | `{id, hash, suffix, created_at, source}` as JSON: `id` `directory_token_…`, `hash` Argon2id PHC (Phase Two's encoder), `suffix` last 3 characters as WorkOS's `token_suffix`, `source` `generated`, `entered` or `workos` (§7.3). A generated token is `se_` and 25 base62 characters, as WorkOS's (D-89) |
| `workos.directory.custom_attributes` | Per-directory mapping overrides (JSON) |
| `workos.directory.workos_scim_url` | Migrated directories only: WorkOS's SCIM URL for the token check (D-4). The check stops with the migration's password fallback, read from the migration row, so no `workos_check_until` key (D-119) |

Phase Two's keys are set by TwerkOS when it creates a directory: `ENABLED=true`,
`SCIM_AUTHENTICATION_MODE=EXTERNAL`, `SCIM_EMAIL_AS_USERNAME=true` (WorkOS users are keyed by
email), `SCIM_LINK_IDP=true` when the organization has an SSO connection, `SCIM_MANAGE_ALL_USERS=
false`, `SCIM_ADOPT_FEDERATED_USERS=true` (a user who signed in by SSO before provisioning is taken
over instead of a 409, which is what WorkOS's Directory Provisioning does by email). The admin UI
shows these four switches on the directory's settings tab. Phase Two's own validation refuses
`EXTERNAL` without a secret or JWKS (a 500); until its first token such a directory answers 401, as
WorkOS does, and the token check of P2.3 builds the context itself (D-88).

- **A directory created elsewhere** (idp-wizard, the Phase Two console or the orgs API) has a
  component without `workos.directory.id`. TwerkOS fills its keys the first time it reads it: on a
  SCIM request that passed authentication, a directory list or the admin UI (`core/Directories`,
  D-87). Its name is the organization's, its type `generic scim v2.0` until Okta's `User-Agent`
  says otherwise, and its `created_at` is that moment. Keycloak's admin component endpoint does not
  show TwerkOS's keys (it drops undeclared ones); the admin UI reads them through
  `GET /dashboard/organizations/{id}/directory`. A secret set
  there stays valid as Phase Two's `SCIM_EXTERNAL_SHARED_SECRET`; the admin UI lists it as a token
  with an unknown suffix.
- **Listing** walks the realm's components with provider `Organization SCIM`, in memory with
  `Keyset.of` (as connections do). Filters `organization_id` and `search` (name).
- **Tokens.** `verifyPermissions` checks the bearer against TwerkOS's token hashes, then Phase
  Two's credential (Metatavu's own check) when the configuration has one, else 401 (D-89), then, for migrated directories in their window, WorkOS
  (§7.3). Generating a token returns it once; revoking removes the hash. Both emit
  `dsync.token.created`/`dsync.token.revoked` on the Events API (not webhooks, as WorkOS).
- **Delete** (`DELETE /directories/{id}`, admin UI): emit `dsync.deleted` (state `deleting`),
  remove the component, the directory users and groups, clear `workos.directory_managed` from
  memberships and leave them active, as WorkOS does. No `dsync.user.deleted` events. Answers 202.
  The Keycloak users stay.
- **Realm setup.** Environment creation and a `PostMigrationEvent` back-fill (idempotent, as for
  the existing back-fills) turn on `_providerConfig.orgs.config.scimEnabled` and create the realm
  role `scim-managed` (§4.1: the SCIM server never creates it).

### 5.6 Configuration and data, summarised

| Where | What |
|---|---|
| SCIM `ComponentModel` per organization | The directory (§5.5) and Phase Two's SCIM settings |
| `WOS_DIRECTORY_USER`, `WOS_DIRECTORY_GROUP`, `WOS_DIRECTORY_GROUP_MEMBER` | Directory users and groups (§5.3, §5.4) |
| `WOS_ID_MAP` | Kinds `directory` (id → org ID) and `directory_key` (`external_key` → org ID) for routing and `GET /directories/{id}` |
| Membership attributes | `workos.directory_managed`, `workos.directory_id` |
| Realm attributes `_providerConfig.workos.*` | `dsync-inactive-users` (`delete`/`keep`), `dsync-custom-attributes` (JSON) |
| Realm | `_providerConfig.orgs.config.scimEnabled=true`, role `scim-managed` |
| `WOS_MIGRATION_DIRECTORY` (migration only) | Tracker rows, as `WOS_MIGRATION_CONNECTION` (§7.5) |

Every new table is listed in `WorkOSEntityProvider`, added to `AbstractDbCompatibilityTest`, and
cleaned up on realm, organization and user removal (`core/Cleanup`, `WorkOSEventListenerFactory`).

### 5.7 Events

- `core/Dsync` (new) builds the payloads with WorkOS's field order and emits through `Events.emit`
  in the SCIM request's transaction, so a failed SCIM write emits nothing.
- `dsync.user.updated` and `dsync.group.updated` carry `previous_attributes`: shallow root-field
  and `custom_attributes` differences, `null` for an attribute new in this snapshot.
- Directory `state` in event payloads uses `active`/`inactive` where REST uses `linked`/`unlinked`
  (a WorkOS quirk the Node SDK maps).
- The order of an initial sync is whatever the IdP sends. WorkOS emitted `group.user_added`
  before `group.created` when a group was created with members (Phase 0.2 and 0.8); TwerkOS emits
  `group.created` first, which no SDK test depends on.
- `WorkOSEventListener` keeps emitting `user.created`/`updated` and
  `organization_membership.created`/`updated` for the same writes, as WorkOS with Directory
  Provisioning does. It recognises SCIM writes (`authDetails.userId == "SCIM_CLIENT"`, no
  `clientId`) to leave their `ORGANIZATION_MEMBERSHIP` events to `scim/ScimUsers`, which emits the
  membership's events after it has written `RAW` and marked the membership directory-managed (D-95).
- **Phase 0.6 (done):** a SCIM create sends `CREATE USER users/{id}` and `CREATE
  ORGANIZATION_MEMBERSHIP organizations/{orgId}/members` (details `email`, `username`); a PATCH
  sends `UPDATE USER users/{id}`. They reach `ext-event-workos`, which is on the environment's
  listener list: it emitted `user.created` but **no `organization_membership.created`**, because it
  parses `orgs/{id}/…`. Phase 2 teaches the listener the `organizations/{id}/members[/{uid}]` path.
  `{orgId}` is the Phase Two organization ID (a UUID); the WorkOS `org_…` ID is its `workos.id`
  attribute.
- Add the names to `Events.TYPES`. `conformance/lib/event-schemas.mjs` already reads their schemas
  from `@workos/openapi-spec`.
- P2.9 (D-96): one `dsync.user.*` event per SCIM write, decided by whether the WorkOS API shows the
  directory user before and after (`active`/`inactive`); `dsync.activated` from
  `Directories.seen`, ahead of the first user's event; token events from `Directories`, on the
  Events API only; event ids monotonic so that events of one request keep their order.
- P3.4 (D-100, from a live probe, `captures/dsync/workos-group-events.json`): `dsync.group.*` from
  `ScimGroups` through `Dsync`, one per real change (no event for a repeated add, a removal of a
  non-member, or a rename to the same name); no `user_removed` when a member is deactivated or
  deleted or its group is deleted; `user_added` again for each group of a reactivated user, after
  its `dsync.user.created`. `raw_attributes` only in `created` and `deleted`. A group's `idp_id`
  does not follow a rename.

## 6. The WorkOS API

A `DirectoriesResource` (sub-resource of `WorkOSRoot`, before the catch-all) and `core/Directories`.

| Operation | Notes |
|---|---|
| `GET /directories` | `organization_id`, `search` (name or type, any case), `domain` (deprecated; the Python SDK still sends it: match an organization domain), `limit` default 10 (above 100 read as 100), `before`, `after`, `order`. WorkOS's cursors on this list are absolute, not relative to `order` (D-101, from a live probe) |
| `GET /directories/{id}` | 404 `entity_not_found` |
| `DELETE /directories/{id}` | 202, §5.5; memberships lose `directory_managed`, each with `organization_membership.updated` (D-101) |
| `POST /directories/{id}/sync` | 501 `unsupported_operation` (Google Workspace only) |
| `GET /directories/{directoryId}/users[/{userId}]` | Filters `group`, `idp_id` (exact), `email` (any case). No `groups` array. Absolute cursors as on the directory list, but a `limit` above 100 is 422 (D-102, from a live probe). Users deactivated with `delete` are hidden |
| `GET /directories/{directoryId}/groups[/{groupId}]` | Filter `user`. Paged as the users (D-102) |
| `GET /directory_users[/{id}]` | Deprecated, but what the Node SDK's `listUsers`/`getUser` call. `directory` or `group` required; `idp_id`/`email` need `directory` (WorkOS's 422s, D-102). With `groups`; lists carry `listMetadata` too |
| `GET /directory_groups[/{id}]` | Deprecated (Node's `listGroups`/`getGroup`). `directory` or `user`; an unknown id is a bare 404 `{"message":"Not Found"}` (D-102) |

P4.2: `core/DsyncApi` serves the four user and group routes, `DirectoriesResource` the current
ones and `DeprecatedDsyncResource` (mounted twice by `WorkOSRoot`) the deprecated ones.
| `POST /portal/generate_link` intent `dsync` | §8.3 |

**Field order**, as WorkOS answered on 17 Dec 2026 (Phase 0.2, `captures/dsync/`). It differs
from the OpenAPI spec's order, and the live answer wins. The Python SDK raises on a missing
required key, so every required key is always present, `null` when empty:

- Directory: `object, id, organization_id, name, external_key, type, state, created_at,
  updated_at`. No `domain` and no `metadata` on a directory whose organization has no domain.
  None of the three test directories' organizations has a domain, so one that has is still
  unchecked (P4.1's probe; adding a domain to a test organization was left to the owner).
- Directory user: `object, id, directory_id, organization_id, idp_id, email, first_name,
  last_name, name, job_title, username, emails, state, raw_attributes, custom_attributes,
  created_at, updated_at, roles, role`, plus `groups` on the deprecated routes.
- Directory group: `object, id, idp_id, directory_id, organization_id, name, created_at,
  updated_at, raw_attributes`.
- Event `data` keys come back from WorkOS's Events API in alphabetical order. TwerkOS keeps
  whatever order its other events use; no SDK depends on it.
- Events: `dsync.activated` is the directory without `domain` plus `domains: [{object:
  "organization_domain", id, domain}]`; `dsync.deleted` drops `domains` and `external_key`;
  `dsync.group.user_added/removed` is `{directory_id, user, group}`. `dsync.user.deleted` carries
  the user as it was (`state: "active"`). WorkOS sent `dsync.group.user_added` before
  `dsync.group.created` for a group created with a member.

Remove `directories`, `directory_users` and `directory_groups` from `not-implemented.md` and the
501 checks (§10.4).

## 7. Migration from WorkOS

### 7.1 What the IdP holds, and what can be carried over

| The IdP holds | Carried over? |
|---|---|
| SCIM resource ids (`scim_user_…`, `scim_group_…`) in `PUT`/`PATCH`/`DELETE` and group `members[].value` | **Yes, once the token is known**: from WorkOS's SCIM endpoint (§7.3), which answers `GET /Users`, `/Users/{id}` and `/Groups` with the ids and the full SCIM records. Not from the REST API, which has only `directory_user_…`/`directory_group_…` (D-7) |
| `externalId`, names, emails, state, custom attributes, groups and members | **Yes**, from `/directories/{id}/users` and `/groups` (with `?group=` for members). The full SCIM record (`RAW`) only from the SCIM endpoint, since `raw_attributes` is `{}` |
| Group-to-role mapping table | **No API.** Inferred (D-123, P7.6a): for each group, the one role besides the default that every member holds, unless a larger group of the same role holds all its members. The tracker lists inferred mappings and how many memberships confirming them would change; the operator confirms them (`POST /dashboard/migration/directories/{id}/role-mappings`) |
| The bearer token (`se_…`) | **Never exported.** Learned three ways (§7.3) |
| The base URL | **Only on a custom API domain that moves with DNS.** `api.workos.com` cannot be redirected |
| OAuth client-credentials setup | **No.** The client secret is not exported, and TwerkOS does not offer the method yet (§12). WorkOS preselects it for new Entra directories, so a migrated Entra directory that uses it changes authentication in Entra (Tenant URL, then bearer token) as well as the base URL |

### 7.2 Import and sync

- **Import steps `directories`, `directory_users`, `directory_groups`**, after `memberships`
  (`Importer.STEPS`; three steps, each paged with its own cursor, D-117):
  1. `directories`: `GET /directories`. For each SCIM-type directory (a type ending in `scim
     v2.0`): create the organization's SCIM component with the §5.5 keys and WorkOS's id, name,
     type, state, `external_key` and timestamps; `ENABLED=true`; no token yet. Provider-API and
     file directories are recorded as skipped "not supported" for the tracker (P7.4).
  2. `directory_users`: `GET /directories/{id}/users` (every user the API shows: active, and
     inactive under WorkOS's `keep`). Match each to the environment user by email (Directory
     Provisioning made them AuthKit users, already imported by the `users` step) when the
     organization has the user as a member or the email is on one of its verified domains, D-112's
     rule; another user with that email fails the item as a conflict. Create the Keycloak user and
     membership when there is none (D-2). Grant `scim-managed`. Write the row with WorkOS's id,
     `idp_id`, state, times and `custom_attributes`, and `RAW` built from the REST fields; mark the
     membership `directory_managed`.
  3. `directory_groups`: `GET /directories/{id}/groups`, then `GET /directories/{id}/users?group=…`
     for members. Rows keep WorkOS's ids; members exactly as WorkOS lists them.
  4. `SCIM_ID` is NOT NULL and unique, so it holds a placeholder `scim_user_…`/`scim_group_…`
     with `IMPORTED = unmapped` until the token is known and §7.3 sets WorkOS's id (`mapped`). An
     IdP write through TwerkOS clears `unmapped` (the IdP then holds TwerkOS's id).
- Through `core/` import entry points (`Directories.importDirectory`, `DirectoryUsers.importUser`,
  `DirectoryGroups.importGroup`), idempotent with the source hash, as the other kinds. Imports emit
  no events (the migration plan's O-1).
- **Live sync** (`EventSync`): a `dsync` family. `dsync.activated` and `dsync.deleted` re-read the
  directory; `dsync.user.*` and `dsync.group.*` re-read the user or group (404 = deleted);
  `user_added`/`user_removed` re-read the group's members. **A directory stops following WorkOS
  once the IdP talks to TwerkOS** (tracker status `verified`, §7.5): from then on TwerkOS is the
  source, and a `dsync.deleted` from WorkOS (the customer cleaning up) does not delete it. Built
  in P7.2 (D-118): handlers go through the import entry points; a gone user is `removed`, a gone
  group deleted, a gone directory deleted as `DELETE /directories/{id}` does; conflicts and
  non-SCIM directories are recorded `ignored` with the reason; `verified` is read from the
  directory's `last_request_at` (`Directories.verified`).
- `WorkOSStub` gains `/directories/{id}`, `/directories/{id}/users`, `/groups`, the deprecated
  routes, `dsync.*` events and a SCIM endpoint (§7.3).

### 7.3 The token: three ways to learn it

1. **Entered.** The operator, or the IT admin through a tracker link, pastes the token the IdP
   holds. TwerkOS checks it against WorkOS's SCIM URL (as in 3) before storing it. This is the
   method WorkOS's own `scim-bridge` uses ("Existing IdP bearer token"). Built in P7.3b (D-120):
   `POST /dashboard/directories/{id}/tokens` with `value`, `ScimTokenCheck.enter`, stored with
   `source: entered`; no window, refusals not cached, the directory's rate shared with method 3;
   a directory made in TwerkOS answers 422 `not_migrated` (nothing to check against).
2. **Generated.** A new TwerkOS token, which the IdP admin enters with the new URL.
3. **Checked against WorkOS on first use** (D-4). A migrated directory in its window that receives
   a bearer token matching no stored hash sends one `GET {workos_scim_url}/Users?count=1` with that
   token. If WorkOS answers 200, the token is stored (Argon2id, `source: workos`) and the request
   goes on; otherwise 401. Failures are cached by token hash for 5 minutes and rate-limited per
   directory. The token is never logged. This is the same pattern as the WorkOS password fallback
   (`FallbackTest`), and it writes nothing to WorkOS. Phase 0.3 confirmed it on WorkOS: 200 with a
   valid token, 401 otherwise, and a `GET` does not change the directory's state. Built in P7.3a
   (D-119, `core/migration/ScimTokenCheck`): the window is the password fallback's
   (`Migration.fallbackOpen`); WorkOS unreachable, a 429 or 5xx, or the directory's checks over 10
   a minute answer 503 and are not cached; a token just accepted is kept as accepted for 5 minutes
   so concurrent requests do not store it twice; a directory that already has two tokens learns no
   third.

**Mapping the SCIM ids.** While TwerkOS holds the token in clear (the moment it is entered or
checked), it reads WorkOS's SCIM endpoint with it, read-only:

- a background job pages `GET {workos_scim_url}/Users` and `/Groups` (1-based `startIndex`,
  `count` 100) and matches each resource to an imported row by `externalId` (= `idp_id`), then by
  `userName` or the primary email for users and by `displayName` for groups. It sets `SCIM_ID` and
  `RAW`;
- a request that names a `scim_user_…`/`scim_group_…` id with no `SCIM_ID` match, while the token
  is still held, is resolved first with `GET {workos_scim_url}/Users/{id}` (Phase 0.2 confirmed
  WorkOS answers it), matched the same way, and then served.

Only the token's hash is kept, so the job runs in the request that learned the token and in the
background for as long as that request's copy is held in memory (one job per directory, then
dropped). A restart before it finishes leaves the rest to the lazy path, which works again on the
next request after a restart because each request carries the token. TwerkOS never stores the
token in clear. Built in P7.3c (D-121, `core/migration/ScimIdMapping`, from a live read probe):
the job starts after the commit of the request where WorkOS accepted the token (either method),
one page per transaction; users match by `externalId`, else among rows without an `IDP_ID` by
`userName` then email; groups by `externalId`, else by `displayName`; the lazy path uses the
request's bearer only when it is the IdP's WorkOS token (stored `workos` or `entered`), never one
TwerkOS generated, and is rate-limited per directory with WorkOS's 404s cached.

Methods 3 and the mapping work only while WorkOS still serves the directory, so the cutover
checklist warns about any directory whose token is still unknown or whose ids are not all mapped,
and the customer must not delete the WorkOS directory before its tracker row says `verified`.

### 7.4 What the IdP admin has to do

| The directory's SCIM URL | Token | IdP change | How close to zero |
|---|---|---|---|
| On a custom domain that moves to TwerkOS with DNS | Learned (§7.3, 1 or 3) | **None** | Zero: TwerkOS serves `/scim/v2.0/{external_key}` (Phase 0.1) and maps the SCIM ids with the token |
| `api.workos.com` | Learned (1 or 3) | **Base URL only** | One field; no re-provisioning, because the SCIM ids are mapped and `externalId` is kept |
| Any | Entra directory on OAuth client credentials | Base URL and authentication method (bearer token); the SCIM ids are mapped if the operator reads them with a bearer token generated for the WorkOS directory | Until TwerkOS offers OAuth client credentials (§12) |
| `api.workos.com` or custom domain | Not learned in time | Base URL, a new token, and a full sync from the IdP | The SCIM ids cannot be read without the token. Okta and Entra match existing users by `userName`/`externalId` on a full sync; TwerkOS answers both filters (§5.3.3) |

Directories set up before the customer added a custom API domain are on `api.workos.com` even if
the domain exists. The tracker shows each directory's WorkOS SCIM URL (from Phase 0.1's mapping)
and says which row of this table applies. The URL is `…/scim/v2.0/{external_key}` on
`api.workos.com`, or on the custom domain when the directory was created after it.

### 7.5 Tracker and cutover

- `WOS_MIGRATION_DIRECTORY`: `DIRECTORY_ID`, status `not_started`, `sent`, `url_changed`,
  `verified`; `TOKEN_SOURCE`; users and groups mapped / total; contact; timestamps. Same statuses and endpoints as `SsoTracker`.
- `verified` is set by the first authenticated SCIM request that arrives at TwerkOS for the
  directory, as `SsoTracker.signInArrived` does for connections. That request already writes the
  directory's `last_request_at`, which the live sync reads as `verified` (D-118); the tracker row
  should agree with it.
- The IT admin message gives the new URL, says the token stays the same (when learned or to be
  checked), and asks them to keep provisioning on. When the token is not known it gives a new
  token and asks for a full sync.
- Cutover checklist (`Cutover.checklist`): directories not `verified` on `api.workos.com` (warning,
  as connections are); directories whose token is unknown (warning: method 3 stops when WorkOS's
  directory is deleted or the window ends).
- The migration UI's `NOT_CARRIED` list keeps "SCIM bearer tokens" with the note "unless entered or
  checked against WorkOS".

Built in P7.4a (D-122, `core/migration/DirectoryTracker`): the table keeps only the operator's
status (`not_started`, `sent`, `url_changed`), contact, note, sent time and the verified time;
`TOKEN_SOURCE` and the mapped counts are read from the directory (its tokens' sources, the rows'
`IMPORTED`), not copied. `verified` is the directory's `last_request_at` (`Directories.verified`),
not settable by hand, so the tracker and the live sync cannot disagree; `Directories.seen` records
its time. Token status is `known` (a `workos` or `entered` token), `checked_on_first_use` (none,
window open), `generated` (only TwerkOS's) or `unknown`; the §7.4 row is `none` (WorkOS's SCIM URL
on a hostname of this environment), `base_url`, or `base_url_new_token_full_sync` (token neither
known nor checkable). The message never carries a token: a generated one goes through the
operator's own channel. The checklist's two warnings count only directories not yet verified.
Non-SCIM directories the import skipped are listed as `skipped`.

## 8. Admin UI

### 8.1 Pages and components (`admin-ui/`)

| Where | What |
|---|---|
| Organization → Features tab | A **Directory Sync** card beside Single Sign-On: the directory's name, type and state, user and group counts, last request; or "Set up" (manual) and "Invite IT admin" (setup link with `dsync`) |
| `directories/:directoryId` (new route) | Header: name, type, state, organization, endpoint URL (copy), created. Tabs: **Users** (search, state, groups; a user opens the directory user with its fields, `custom_attributes` and the raw SCIM record), **Groups** (members, mapped role), **Role assignment** (group → role mapping, default role), **Attributes** (custom attribute mappings for this directory), **Tokens** (generate, shown once; revoke; at most 2; source and suffix), **Settings** (name, type, enabled, email as username, link to the organization's IdP, adopt users who signed in by SSO, manage all members), **Events** (the Events page filtered to `dsync.*` and this directory), **Delete** |
| Authentication → Directory Sync (or Configuration) | Environment settings: inactive users `delete`/`keep` (D-3), custom attribute definitions |
| Users → user | Memberships show "Directory managed" and the directory; the role is read-only when it comes from a mapping |
| Organization → Users tab | "Directory managed" badge; removing such a member is refused with WorkOS's message |
| Admin Portal page | The `dsync` intent in setup links |
| Events and Webhooks | `dsync.*` in the event type filters and webhook subscriptions |
| Migration → Directories | Replace the "not available yet" page with the tracker, modelled on `MigrationSsoPage`: per directory the WorkOS URL, the new URL, the table row of §7.4 that applies, token status and source, "enter token", status, contact, send message, CSV |

### 8.2 Dashboard API (`dashboard.yaml`, checked by `DashboardContractTest`)

`DashboardDirectories`: `GET/POST /dashboard/organizations/{id}/directory` (create in TwerkOS),
`GET/PATCH/DELETE /dashboard/directories/{id}`, `GET …/users`, `GET …/users/{userId}`,
`GET …/groups`, `PUT …/groups/{groupId}/role`, `GET/POST …/tokens`, `DELETE …/tokens/{tokenId}`,
`GET/PUT /dashboard/directory-sync/settings`. Migration: `GET /dashboard/migration/directories`
becomes the tracker, plus `PATCH …/{id}`, `POST …/{id}/send`, `POST …/{id}/token`. Permissions
per D-5; `SupportViewerWritesTest` covers the new write routes.

P5.1 (D-104): the directory routes and the settings exist; their lists page as the dashboard's
(newest first, relative cursors), not with the WorkOS API's absolute cursors. Mapping changes
apply to a directory user on the IdP's next write of it. The migration routes come with P7.4
(built in P7.4a, D-122: `GET …/directories[/{id}]` with `skipped` and the message, `PATCH`,
`POST …/send`, `POST …/token` sharing `DashboardDirectories.enterToken`, answering the tracker
row).

P5.2a: the directory object of the dashboard also carries `user_count` (directory users the WorkOS
API lists) and `group_count`, for the Features card. The card's "Invite IT admin" is the existing IT
contact card until P5.4 adds `dsync` to setup links.

P5.2c (D-105): the Events tab is the Events page limited to `dsync.*` names, the directory's
organization and the time since the directory was made, through the existing event filters; events
have no directory filter, and need none while an organization has one directory.

P5.3 (D-106): the dashboard's organization members and user memberships lists add
`directory_id` and `role_from_directory` to each membership; the admin UI hides the role edit when
the directory decides the roles, and leaves the refusal of a removal to the server's 422.

### 8.3 Admin Portal `dsync`

- `Portal.SUPPORTED` gains `dsync`. `generate_link` and setup links accept it.
- `launch` sends the IT admin to idp-wizard's SCIM wizards (`/wizard/wizard/{okta|entraid|scim}/
  scim?org_id=`), as `sso` sends them to the SSO wizards. The wizard chooses the provider and
  writes the SCIM configuration; TwerkOS fills its directory keys on first read (§5.5).
- The wizard shows the Phase Two URL, which works (§5.1). Showing the `/scim/v2.0/{external_key}` URL needs
  the wizard to read an endpoint from the server; that is an idp-wizard change, listed in §12, and
  not needed for the first release.
- The wizard step that checks `scimEnabled` passes because the environment turns it on (§5.5).

P5.4 (D-107): the wizard is picked by the directory's type (`okta`, `entraid`, otherwise `scim`);
an organization with no directory yet goes to the wizard's provider list with `org_id`, since the
link cannot know the provider. The admin UI's IT contact dialog offers Directory Sync.

## 9. Documentation

| File | Change |
|---|---|
| `docs/directory-sync.md` (new) | Setting up a directory (admin UI, Admin Portal), the endpoint URLs, tokens, Okta and Entra ID steps (the attribute mappings Entra ID needs), role assignment, custom attributes, events, what differs from WorkOS |
| `docs/supported-operations.md` | The Directory Sync operations and events; leaks: directory users are always users (D-2), one directory per organization, groups and roles, SCIM-provisioned members are now `directory_managed` (replaces line 217) |
| `docs/not-implemented.md` | Remove the Directory Sync row; keep `POST /directories/{id}/sync`, HRIS and Google Workspace, OAuth client-credentials, several directories per organization; Admin Portal row loses `dsync`; events list loses `dsync.*` |
| `docs/migrating-from-workos.md` | Directories: what moves, the §7.4 table, the token options, the tracker |
| `docs/data-model.md` | The new tables, component keys, membership attributes and realm settings (§5.6) |
| `docs/admin-ui-differences.md` | Directory pages compared with WorkOS's dashboard |
| `docs/tutorial-*.md` | Drop "Directory Sync is not there yet" (Go, Next.js, Node, Python) |
| `docs/quickstart.md`, `docs/docker.md`, `docs/production.md` | Only if the image or settings change in a way users see (the SPI option, the new jar versions) |
| `README.md` | Add Directory Sync to the WorkOS concept table |
| `extension/README.md`, `extension/CLAUDE.md` | `scim/` package, `DirectoriesResource`, `core/Directories`, `core/Dsync`, the tables, the new settings, the new tests, the new marked internal-API sites |
| `site/pages/*.md`, `site/build.mjs` (LLMS summary) | Coverage claims |
| `.dev/decisions.md` | D-81 onward as the work finds them |
| `.dev/progress.md`, `.dev/user-guide.md` | Checkpoints; `user-guide.md:69` stops using `/directories` as its 501 example |
| keycloak-orgs `docs/scim.md` | Nothing required. If §12's upstream changes are made, there |

## 10. Tests

### 10.1 Unit

- `ScimPatchTest`: RFC 7644 PATCH on `RAW`, with request fixtures taken from Entra ID's and Okta's
  documented requests (add/replace/remove, value filters, URN paths, path-less `value` maps,
  `active` as boolean and as the string `"False"` that Entra sends).
- `DirectoryUserFieldsTest`: `RAW` → directory user fields and `custom_attributes`.
- `DsyncPayloadsTest`: field order and required keys of every object and event against the SDKs'
  fixtures (workos-node `src/directory-sync/fixtures/*.json`, workos-python
  `tests/fixtures/directory*.json`, `dsync_*.json`), copied into test resources with their source
  noted.
- `RoleMappingTest`: priority, multiple roles, default role, mapping changes.
- `PreviousAttributesTest`, `DirectoryTokensTest` (two tokens, hash, revoke, suffix).

### 10.2 Container tests (`AbstractTestBase`)

`deps[]` gains keycloak-scim-server 1.10.0.2 and keycloak-orgs 0.211.

- `ScimProvisioningTest`: Entra-style and Okta-style request sequences against both URLs (create,
  filter, PATCH with unstored paths, deactivate, delete, re-provision), checking the SCIM answers,
  the directory user, the membership and the events.
- `ScimGroupsTest`: groups, members, role mappings and their effect on tokens and memberships.
- `ScimAuthTest`: TwerkOS tokens, Phase Two shared secret, wrong token, revoked token, disabled
  directory, another environment's token (isolation), another organization's key.
- `DirectoryApiTest`: the REST routes through raw HTTP (paging, filters, deprecated routes, 404s,
  delete).
- `ScimProviderOrderTest`: the `twerkos` provider wins over `phasetwo` and Keycloak's `default`.
- `DirectoryCleanupTest`: realm, organization and user removal.
- Migration (`migration/`): `ImportTest` (directories step, ids kept), `SyncTest` (`dsync` family,
  stop after `verified`), `ScimTokenCheckTest` (method 3 against `WorkOSStub`'s SCIM endpoint:
  good, bad, cached failure, window over), `TrackerCutoverTest` (directory rows and checklist).
- Update `WorkOSApiTest.unsupportedOperationsSaySo` (directories are no longer 501; `POST
  /directories/{id}/sync` is).
- Database matrix: the new tables in `AbstractDbCompatibilityTest`.

### 10.3 SCIM conformance (third-party)

- **WorkOS `scim-bridge`** (github.com/workos/scim-bridge): its `docs/workos-scim-requirements.md`
  is the most precise public list of what WorkOS's SCIM server accepts and refuses. Turn each rule
  into a case in `ScimProvisioningTest`. Its demo mode (`DEMO_MODE=true`, a simulated IdP) can be
  pointed at a TwerkOS directory as a client: `node stack/scripts/scim-bridge-demo.mjs` (the
  "scim-bridge demo" organization of the stack's env-c, its directory made again each run, D-112) and `… workos`
  (WorkOS's generic test directory), D-111.
- **Microsoft Entra SCIM Validator** (scimvalidator.microsoft.com): needs a public URL. Run it
  against a deployed TwerkOS environment before release and after SCIM server upgrades; record the
  result in `conformance/evidence/`. Needs the owner (§12).
- **Okta's SCIM 2.0 spec and CRUD test files** (developer.okta.com/standards/SCIM/SCIMFiles/),
  ported to `conformance/scim/okta-scim.test.mjs` (`bin/poc test okta-scim`; `OKTA_SCIM_TARGET=workos`
  against WorkOS's test directories), D-114. The CRUD file's Okta API steps are replaced by the SCIM
  requests Okta sends for them; where WorkOS fails Okta's file (an Okta directory forgets a
  deactivated user), the suite asserts WorkOS's answer.
- **IdP fixtures** (Phase 0.8): `captures/dsync/okta-to-workos.json` and `entra-to-workos.json`
  hold the requests Okta and Entra ID sent WorkOS, and what WorkOS answered and emitted. Replay
  each as a case in `ScimProvisioningTest` and compare TwerkOS's events with WorkOS's.
- **Real IdPs:** the owner's Okta and Entra ID tenants (`needs-owner.md` §1–2) provision a
  directory end to end, including group push and deprovision, against the local stack through the
  owner's Cloudflare tunnel to `http://localhost:8080`, whose hostname (in the untracked
  `local/vendor-idps.sh`) becomes the environment's hostname. The same URL serves the Entra SCIM Validator. Recorded in `progress.md`.
- Metatavu's own test suite runs upstream; TwerkOS does not repeat it.

### 10.4 Acceptance (`../conformance`, unchanged SDKs)

- New `tests/directory-sync.test.mjs` (`@workos-inc/node` 12.3.0 and 12.4.0): seed through SCIM
  (`raw()` calls to the SCIM endpoint with a token from the dashboard API), then every
  `directorySync` method, current and deprecated, and the `dsync.*` webhooks checked with
  `event-schemas.mjs`.
- `python/test_python_sdk.py`: `list_directories` (with and without `domain`), `get_directory`,
  `list_directory_users/groups`, the deprecated methods and `delete_directory`. The Python SDK's
  strict `from_dict` catches missing keys.
- Flip the 501 checks: `tests/environments.test.mjs:138-158`, `tests/portal.test.mjs:106`,
  `tests/roles.test.mjs:216-217`, `python/test_python_sdk.py:182-187`.
- `bin/poc emulator directory-sync`: the same suite against `@workos/emulate` 0.20.0 as a
  differential check of the REST and event layer only (it has no SCIM endpoint, its directory user
  lacks `name`, `roles`, `emails` and `job_title`, and its data comes from a seed file). Done in
  P4.5 (D-103): the suite seeds the emulator with DS1's data and skips the SCIM steps. The emulator
  fails five checks, each where it differs from WorkOS's captures.
- Add `directory-sync` to `bin/poc test`'s default suites.

## 11. Phases

Each phase ends with its tests green and a `progress.md` entry.

### Phase 0: ground truth (do first)

| # | Check | How | Plan depends on it in |
|---|---|---|---|
| 0.1 | **Done 17 Dec 2026.** The WorkOS SCIM URL segment | A generic SCIM directory in the WorkOS development environment: the endpoint `…/scim/v2.0/<segment>` has the directory's `external_key` as segment | §5.5, §7 |
| 0.2 | **Done 17 Dec 2026.** What WorkOS returns for directory users, groups and events | Two users and a group provisioned with `curl`, a PATCH, an `active: "False"` and a DELETE; read back through the API and Events API. Findings: SCIM ids are `scim_user_…`/`scim_group_…`, not the API ids; field order differs from the spec; deprecated fields empty; `raw_attributes` `{}`; state `unlinked` → `validating` (token) → `linked` (first write); `active:false` and DELETE both give `dsync.user.deleted`. Captures in `captures/dsync/workos-generic-scim.json` | §4.4, §5.3, §5.5, §6, §7 |
| 0.3 | **Done 17 Dec 2026.** Checking a token against WorkOS | `GET /Users?count=1`: 200 with the token, 401 with a wrong one; no state change. `ServiceProviderConfig` also needs the token. `GET /Users/{scim id}` works | §7.3 |
| 0.4 | **Done 17 Dec 2026.** A `twerkos` `OrganizationScimServerProvider` with order 200 is chosen over `phasetwo` and `default` | Container spike (`ScimSpikeTest`, branch `dsync-spike`) on keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2: chosen with no configuration. A segment resolved from an organization attribute, and an overridden `verifyPermissions` with a fallback to the configured secret, both worked. Phase Two's server cannot be subclassed; delegate to it | §5.1 |
| 0.5 | **Done 17 Dec 2026.** Overriding the user methods and rewriting response entities | Same spike: create, find, list and PATCH entities are objects and rewritable. Metatavu's `meta` is wrong (doubled `v2/` in `Location`, fixed timestamps), so TwerkOS rebuilds it; `externalId eq` answers 500 | §5.3.1, §5.3.3 |
| 0.6 | **Done 17 Dec 2026.** The admin events SCIM sends, and what `ext-event-workos` makes of them | Same spike: `users/{id}` and `organizations/{orgId}/members`, user `SCIM_CLIENT`; the listener emits `user.created` but not `organization_membership.created` | §5.7 |
| 0.7 | **Done 18 Dec 2026** (P6.2, D-111). WorkOS `scim-bridge` demo mode can act as an IdP against a TwerkOS directory | Run it locally. Its IdP simulator drives only the bundled demo directory, but sends to `PUBLIC_URL`, so `stack/scripts/scim-bridge-demo.mjs` runs the bridge unchanged with `PUBLIC_URL` at a forwarder to the target directory. On the stack and on WorkOS's test directory every request answered alike, and the API's end state matched the simulator's. Found: WorkOS's event stream coalesces changes made seconds apart (TwerkOS keeps one event per change); a second directory's users got Metatavu's environment-wide 409, now taken by their organization or its verified domain (P6.2b, D-112) | §10.3 |
| 0.8 | **Done 17 Dec 2026.** What Okta and Entra ID send, and their `User-Agent` | An Okta SCIM 2.0 app and an Entra ID non-gallery app provisioning to WorkOS directories of type `okta scim v2.0` and `azure scim v2.0`; requests read from each directory's Logs tab. Okta: `User-Agent` `Okta SCIM Client 1.0.0`, `PUT` for changes, no group `externalId`. Entra: no `User-Agent` recorded, a GUID `externalId` required by WorkOS, capitalised ops and string booleans, one member per group PATCH, reactivation gives a new directory user id. Captures in `captures/dsync/okta-to-workos.json`, `entra-to-workos.json` | D-6, §4.4, §5.3, §7.4, §10.3 |
| 0.9 | **Done 17 Dec 2026.** A base image with keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2; otherwise replace the two jars in `Dockerfile` and `stack/Dockerfile` | The providers of the newest `phasetwo-keycloak` tags, read from the registry: the last 26.8.2 build has keycloak-orgs 0.205, 26.8.3 has 0.207, both with keycloak-scim-server 1.7.0.1. No image has 0.211, so both Dockerfiles keep the pinned base and swap the two jars from Maven Central, pinned by SHA-256 (`ADD --checksum`), the old ones emptied rather than removed (D-81). Moving the base also moves every other Phase Two extension, so it waits for a release with 0.211 | Phase 1 |

### Phase 1: foundations

**Done 17 Dec 2026** (`progress.md`, Directory Sync). Routing went under `/workos` instead of a
rewrite to Phase Two's path (D-84). Still to check on the stack after its next restart: see
`progress.md`.

- keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2 in `pom.xml`, the images and `deps[]`
  (branch `dsync-spike` has the `pom.xml` and `deps[]` lines). Jars Maven fetches on this host are
  written mode 660 (umask 0007), and the container cannot read them; `getDeps()` makes every
  resolved jar world-readable, as it does for `target/test-providers`.
  Re-read every `// keycloak-orgs 0.200:` site and re-run the full suite on the bump alone, before
  any Directory Sync code (D-67's "as the image ships it" now means 0.211).
- Realm setup: `scimEnabled` and `scim-managed` at creation and in the back-fill.
- The `twerkos` provider delegating everything to Phase Two's server (no behaviour change yet), and
  the `scim` root in `WorkOSRootPathFilter`.
- Tests: `ScimProviderOrderTest`, a create-and-delete through both URLs.

### Phase 2: directories and users

**Done 18 Dec 2026** (`progress.md`, Directory Sync; D-86 to D-96). Checked on the stack
through WorkOS's SCIM URL since P4.6 (`progress.md`, Phase 4).

- Component keys, tokens, `verifyPermissions`, states, `WOS_DIRECTORY_USER`, id translation, `RAW`
  and `ScimPatch`, the write table of §5.3.3, `directory_managed` memberships, D-3.
- `dsync.activated`, `dsync.user.*`, `dsync.token.*`.
- Tests: §10.1 except roles, `ScimProvisioningTest`, `ScimAuthTest`.

### Phase 3: groups and roles

**Done 18 Dec 2026** (`progress.md`, Directory Sync; D-97 to D-100). Checked on the stack
through WorkOS's SCIM URL since P4.6 (`progress.md`, Phase 4).

- `WOS_DIRECTORY_GROUP[_MEMBER]`, the group overrides, role mappings and recomputation,
  `dsync.group.*`. (If D-1 goes the other way: the PR 544 variant of §5.4.)
- Tests: `ScimGroupsTest`, `RoleMappingTest`.

### Phase 4: WorkOS API

**Done 18 Dec 2026** (`progress.md`, Directory Sync; D-101 to D-103). Phases 1 to 4 run on the
stack through WorkOS's SCIM URL (the `directory-sync` suite); Phase Two's SCIM URL is still unchecked
there.

- `DirectoriesResource`, deprecated routes, delete, `POST …/sync` 501, membership 422, field order.
- Tests: `DirectoryApiTest`, `DsyncPayloadsTest`, the acceptance suites of §10.4, the 501 flips.

### Phase 5: admin UI and Admin Portal

**Done 18 Dec 2026** (`progress.md`, Directory Sync; D-104 to D-107). The Playwright smoke is
`bin/poc test directory-ui`.

- §8.1 (except Migration), §8.2 (except migration routes), §8.3.
- Tests: dashboard tests per area, `DashboardContractTest`, `SupportViewerWritesTest`, Playwright
  smoke of the directory page in `bin/poc test`.

### Phase 6: SCIM conformance

**Done 18 Dec 2026** (`progress.md`, Directory Sync; D-108 to D-116). Okta's SCIM files are
`bin/poc test okta-scim`; the Entra SCIM Validator failed in its own page and is still to run
(P6.4).

- §10.3: scim-bridge rules as tests, Okta's files, the Entra validator and the real tenants.

### Phase 7: migration

**Done 18 Dec 2026** (`progress.md`, Directory Sync; D-117 to D-123), except the rehearsal's run
with a directory (P7.5c, the owner's: it needs the stack restarted with the stand-in as WorkOS).
Inferred group-to-role mappings (§7.1) are confirmed by the operator, never applied on import.

- §7: import step, `dsync` sync family, token methods, tracker, checklist, the Migration →
  Directories page, `WorkOSStub` additions.
- Rehearsal, added to the migration plan's §10: seed the stub with a SCIM directory (users,
  groups, a mapped role); import; change a user in the stub and see it arrive; send a SCIM `PATCH`
  with the "old" token to `/scim/v2.0/{segment}` and see it accepted through the check, the
  directory turn `verified` and sync stop following WorkOS; cut over.

### Phase 8: documentation

**Done 18 Dec 2026** (`progress.md`, Directory Sync: Phase 8 and the summary). P8.2's final gate:
full extension suite 268/0, `bin/poc test` 142/0/2 on the pins, `bin/poc python` 9/0. Phases 0 to
8 are done; what is left is the owner's (`needs-owner.md` §19: P7.5c, the Entra SCIM Validator).

- §9, in the same change as the behaviour where possible; whatever is left, here.

## 12. Risks and open questions

**Risks.**

- **Overriding a third-party server's methods.** The `twerkos` provider depends on the public
  methods of `OrganizationScimServer` and Phase Two's provider in 1.10.0.2 and 0.211; 1.9.0 and
  1.10.0.2 each added abstract methods. Mark each override, pin both versions, and run
  `ScimProvisioningTest` on every bump.
- **Response rewriting** (ids, `meta.location`) misses a body Metatavu adds later. Phase 0.5, and a
  test that fails on any `id` in a SCIM response that is not a `directory_…` id.
- **The token check against WorkOS** is a credential check against a third party. It runs only for
  migrated directories in their window, writes nothing, and never logs or stores the token in
  clear. It still sends the customer's token to WorkOS, which already has it.
- **`SCIM_ADOPT_FEDERATED_USERS` on by default** hands an SSO-created account to the SCIM user whose
  IdP link identifies it. That is what WorkOS does by email; Metatavu's checks (link subject or
  username equals the request) are stricter. Documented in `docs/directory-sync.md`.
- **Group renames** do not rename roles under D-1's default (the mapping is by id), which is
  safer than PR 544's behaviour.

**Open questions** (Phase 0 answers most):

- What WorkOS returns for a directory whose organization has a domain (`domain`, `metadata`).
- Whether WorkOS answers a non-provisioning environment's directory user with `role` at all.
- The exact SCIM → directory user mapping WorkOS uses (0.2).

**Upstream changes that would remove TwerkOS code later** (not needed for this plan):

- keycloak-scim-server: an option to ignore unknown attributes on PATCH, as POST already does;
  `externalId` storage without a user-profile attribute; a hook to choose the SCIM resource id;
  `additionalProperties` on `Group`, as `User` has, so `externalId` reaches a group method on any
  URL (D-98).
- keycloak-orgs: a switch to turn PR 544's groups-as-roles off per organization; letting
  `ComponentScimConfig` carry provider-defined keys explicitly.
- idp-wizard: read the SCIM endpoint URL from the server instead of building it, so the wizard
  shows `/scim/v2.0/{external_key}`.

- **OAuth client credentials is WorkOS's preselected method for Entra directories** (Phase 0.8).
  Every Entra directory that kept it is outside zero-touch migration until TwerkOS offers it (§7.4).
  The import step records each directory's method if the API shows it, and the tracker counts them;
  if many directories use it, OAuth client credentials moves from later work into this plan.

**Later work.** OAuth client-credentials SCIM authentication (Metatavu's `EXTERNAL_JWT` with the
environment as issuer and a client per directory, or `KEYCLOAK` mode); Google Workspace and HRIS
directories (polling connectors; nothing in Keycloak or Phase Two does this); several directories
per organization (needs a component per directory, not per organization, in keycloak-orgs).

## 13. Sources

- keycloak-orgs: PRs [#543](https://github.com/p2-inc/keycloak-orgs/pull/543),
  [#544](https://github.com/p2-inc/keycloak-orgs/pull/544), `docs/scim.md`, `src/main/java/io/
  phasetwo/service/scim/` at v0.211.
- keycloak-scim-server: [README](https://github.com/Metatavu/keycloak-scim-server) at `develop`
  `5cd5b2b` (upgrade notes 1.8.0 to 1.10.0), `AbstractScimServer`, `ScimResources`,
  `organization/OrganizationScimServer`, `OrganizationUserController`, `UsersController`,
  `metadata/MetadataController`, `adminEvents/AdminEventController`.
- idp-wizard `apps/wizard-v2/wizards/{scim,okta,entraid}/scim.json` (main), and the 0.65 jar in the
  base image.
- WorkOS: the OpenAPI spec in `.dev/emulator` (`@workos/openapi-spec` 0.164.0); `@workos/emulate`
  0.20.0 (`docs/behavior.md`, `docs/seeding.md`); workos-node v12.4.0 `src/directory-sync/`;
  workos-python v10.9.0 `src/workos/directory_sync/`; workos.com/docs/directory-sync,
  /reference/directory-sync, /events, /custom-domains/auth-api;
  workos.com/guide/implementing-a-generic-scim-client; github.com/workos/scim-bridge
  (`docs/migration-guide.md`, `docs/workos-scim-requirements.md`).
- TwerkOS: `migration-from-workos.md` §Directories, `migration-implementation-plan.md` §11, the code
  paths cited above.
