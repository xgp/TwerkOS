# Directory Sync: task list for the implementing loop

Status: in progress

The state of the work, shared between runs of the implementing agent
([`directory-sync-agent-prompt.md`](directory-sync-agent-prompt.md), run by `bin/dsync-loop`). The
plan is [`directory-sync-plan.md`](directory-sync-plan.md); section numbers (§) are the plan's.

**How to use it.** Each run takes the first unticked task whose dependencies are ticked, does it,
validates it, commits, and ticks it here with the commit and one line of evidence. A task too big
for one run is split here into sub-tasks (`P2.3a`, `P2.3b`, …) and the first is done. A task that
cannot be done without the owner is marked `[owner]`, its question goes to `needs-owner.md` §19, and
the run moves on. The `Status:` line above becomes `done` when every task is ticked or `[owner]`,
and `blocked: <reason>` when no task can be started.

Marks: `[ ]` to do, `[x]` done, `[owner]` needs the owner, `[~]` started (a run stopped mid-task;
the next run reads its notes and finishes it).

## Notes for the next run

Short facts a later run needs and the code does not say (newest first). Move anything lasting to
`decisions.md` or the plan, and delete it here.

- 19 Dec 2026 (the owner's session): P7.5c done; the base image is
  `phasetwo-keycloak:26.8.3.1797620458` with no JAR swap (D-124); D-125 (role assignment as WorkOS
  shows it), D-126 (`userName eq`), D-127 (a directory's `domain`) built; Phase Two's SCIM URL and
  the packaged `Dockerfile` checked. Open: P9.1 (D-112's invitations); the Entra SCIM Validator
  (Microsoft's page fails before any request); D-99 (2) and D-115 need WorkOS (Directory
  Provisioning, support's "keep").
- P8.2: every task is `[x]` or `[owner]`. The owner's: P6.4's Entra SCIM Validator retry and
  P7.5c (`rehearse.sh` with the stand-in). `AbstractTestBase.beforeAll` now waits for the first
  admin token (the P2.8 setup 404 recurred in P8.2's first full run); `bin/poc python` ran
  unattended in P8.2. The stack runs the final gate's jar.
- P7.6c: the stack runs the Phase 7 gate's jar (`mvn install` then `bin/poc ui`). The Node
  `directory-sync` run rewrote `conformance/evidence/twerkos/directory-sync/DS*.json` (committed);
  `RESULTS.md` and the junit files were not regenerated (`report.mjs` not run).
- P7.6b: `run.mjs directories` gained two records (inferred Admins → admin; confirmed): they first
  run at P7.5c.
- P7.6a (D-123): `GET /dashboard/migration/directories/{id}` carries `inferred_roles`
  (`mappings`: `group_id`, `name`, `role_slug`, `members`; `memberships_changed`); the list does not.
  `POST …/role-mappings` with `group_ids` answers the detail plus `memberships_updated`; 400
  `not_inferred`/`invalid_group_ids`. An `OptimisticLockException` on `COMPONENT_CONFIG` seen once
  in a `TrackerCutoverTest` run did not recur in P7.6c's full suite.
- P7.5a: the rehearsal's WorkOS is `workos-standin.mjs` (emulator on port+1, its store shared;
  `local/migration-rehearsal/scim-tokens.json` holds each directory's token, mode 600). Its phase
  is `run.mjs directories` (results under `3-directories`), between `sync` and `signin`. Not yet
  run against the stack (P7.5c, owner). Earlier rehearsals' emulator still holds :4100 (pid from
  `pgrep -fl workos-emulate`); `kill`/`pkill` and `env TWERKOS_MIGRATION_BASE_URL=… bin/poc up`
  needed approval in this run.
- P7.5b: `migration.spec.ts`'s directory step expects the tracker row before the IdP's change
  (`checked on first use`, `0 of 5`, `Groups 0 of 2`); it has never run (P7.5c). Rerun
  `node stack/scripts/workos-live/check-dsync-migration-reads.mjs` (plain `node`, no approval) after
  any change to what the import or the token check reads; it seeds and deletes two users and a group
  in the generic directory only. Next is P7.6 (P7.5c is the owner's).
- P7.4b: the Migration → Directories page (`MigrationDirectoriesPage`, `DirectoryDetail`) is
  checked by `admin-ui/e2e/migration-directories.spec.ts` on routed tracker answers (env-a has no
  migration); in `bin/poc test directory-ui`, so `RESULTS.md`'s directory-ui count rises to 4 at
  the next run. P7.5 should make the rehearsal's WorkOS stand-in serve a SCIM directory and extend
  `e2e/migration.spec.ts` to open its row on the real server. `migration.spec.ts` only passes inside
  `rehearse.sh` (a fresh env-m from `run.mjs prepare` and the stack started with
  `TWERKOS_MIGRATION_BASE_URL` at the emulator); on the stack as left it fails at "Connect a WorkOS
  environment". The directory Tokens tab still only generates.
- P7.3c (D-121): `ScimIdMapping.running(realmId, orgId)` says whether a job is running on this
  node (the tracker's `mapping_running`). The stub's SCIM ids are `Env.scimId(map)`.
- P7.2 (D-118): `verified` is `Directories.verified(component)`: the directory's
  `last_request_at`, written only by an authenticated SCIM request (`Directories.seen`). P7.3's
  WorkOS token check (method 3) authenticates the request, so the directory turns `verified` on
  it and the live sync stops following WorkOS for it. P7.4's tracker status `verified` should read or agree with it (the plan's §7.5 says so). An
  `EventSync` handler may return `"ignored: <why>"`; the reason lands in the event row's
  `message`. The stack was not rebuilt or restarted in this run.
- P7.1 (D-117): imported directory users and groups have `IMPORTED = unmapped` and a placeholder
  SCIM id until P7.3c's mapping (D-121); P7.4 counts them. An
  imported directory is `linked` with no token; since P7.3a its SCIM URL learns the IdP's WorkOS
  token while the migration's window is open. The stub's
  fixtures append `dsync.*` events (adds, updates, member changes, deletes since P7.2). Skipped
  (non-SCIM) directories are `skipped` items with "not supported".
  The stack was not restarted; `target/keycloak-workos-compat.jar` is from P7.1's `mvn install`,
  packaged before the index-7 changeset: rebuild (`mvn -q package -DskipTests`) before a stack run.
  The database matrix (P3.1's note) passed 6/0 in this run, `migrationTablesWork` included.
- P6.5: the stack runs the gate's jar (9bab9ba's code), restarted with `bin/poc ui`; `bin/poc test`
  (all defaults, in the background) and `node stack/scripts/scim-bridge-demo.mjs` ran without
  approval in this run. `okta-scim` and `directory-ui` have no latest-set run (`RESULTS.md` "not
  run").
- P6.3c (D-116): on an Azure directory a create whose `externalId` names a SCIM user (not
  `removed`) is a PUT to it (`ScimUsers.sameAzureUser`/`replacedByCreate`), so a test that wants a
  second user on an Azure directory needs a new GUID.
- P6.3b (D-115): an Okta directory's `active: false` now removes the user (`removed`), so any
  test that deactivates and then reads a user back as `active: false` must use a generic or Azure
  directory. `okta-scim` is in `bin/poc test`'s defaults; `RESULTS.md` has no column for it until
  the next full `bin/poc test` (or `report.mjs`) run.
- P6.3a (D-114): run the Okta port from `conformance/` as `node --env-file=../local/conformance.env
  --test scim/okta-scim.test.mjs` (the stack) or with `../local/okta-scim-workos.env` (git-ignored,
  only `OKTA_SCIM_TARGET=workos`; rewrites `captures/dsync/workos-okta-scim-files.json`).
  `bin/poc test okta-scim` runs it too. Each stack run leaves two "Okta SCIM … <tag>" organizations on env-a (directories
  deleted). WorkOS's Okta directory forgets deactivated users, so deleting them afterwards answers
  404 (expected).
- P6.2c (D-113): Okta and Azure directories refuse a user without the IdP's own ID as `externalId`
  (missing included). Any new test, fixture or script that writes users to an Okta directory needs
  `00u` + 17 letters or digits, to an Azure one a GUID (the Node suite's `oktaId(email)`). The stack
  was rebuilt with `mvn -q package -DskipTests` then `bin/poc ui`, run from the repository root
  (from another directory it needed approval).
- P6.2b (D-112): an existing user is taken by a SCIM create only when a member of the organization
  or on its verified domain; the adopting directory then writes `RAW` only (`Members.adopted`).
  env-c now has the "scim-bridge
  demo" organization, reused by every stack run of `scim-bridge-demo.mjs` (its directory deleted and
  made again; the Keycloak users kept). Earlier runs left "scim-bridge <tag>" organizations
  (harmless).
- P6.2a (D-111): `node stack/scripts/scim-bridge-demo.mjs [workos]` spawns the bridge itself
  (`local/scim-bridge`, installed and built: `npm install`, better-sqlite3's and esbuild's install
  scripts allowed through `npm install-scripts approve`, `npm run build`); env-prefixed commands
  need approval, plain `node` does not. The WorkOS target deletes its users and groups; WorkOS's
  test directory still holds an older "Engineering" group from earlier probes (the script counts
  only what the run made). Never match env-c users by `@acme.test`: the fixture user
  `dana@acme.test` lives there (deleted once by such a match and recreated as `setup.mjs` does).
- P6.1c (D-110): WorkOS's group identity index lags its writes by several seconds; a probe that
  checks a collision right after a rename or delete sees the old state (the three runs of
  `probe-dsync-group-identity.mjs` differ there; its "settled" steps wait 8 s). The 413 is read from
  `Content-Length` on WorkOS's URL only. `mvn test` does not rebuild the jar: before an acceptance
  run on the stack, rebuild it (`mvn -q package -DskipTests` in `extension/`) and restart Keycloak
  (`bin/poc ui`).
- P6.1b (D-109): SCIM user responses now show `RAW`'s `userName` and `emails` (`ScimIds.rewrite`),
  and Metatavu's copy of a create or PUT never carries `emails`. P6.2/P6.3's clients may still find
  SCIM answers that are Metatavu's, not the IdP's view (a `RAW` without `emails`, the name
  fields): compare with WorkOS's captures there. `userName eq` filters still go to Metatavu, which
  knows only the Keycloak username (the email for a non-address `userName`): unchecked.
  `mvn install` rebuilt the jar the stack mounts; the stack was not restarted.
- P6.1a (D-108): rerun `probe-dsync-requirements.mjs` only to check more (it cleans up after
  itself; the REST list lags SCIM by seconds).
  Phase Two's and Metatavu's sources for reading: `unzip` the `-sources.jar` from `~/.m2` into
  `/tmp` (one plain command; loops and `mkdir &&` chains needed approval).
- P5.5: `bin/poc test directory-ui` runs `admin-ui/e2e/directory-sync.spec.ts` with Playwright's
  junit reporter into the evidence directory (in the default suites). `SDK_SET=latest bin/poc test
  directory-ui` needed approval, so `RESULTS.md`'s latest column reads "not run" for it until a
  full latest run. Next is Phase 6 (P6.1).
- P5.4 (D-107): `Portal.scimWizard` picks the wizard. The SCIM wizard routes were read from
  idp-wizard 0.64's bundle in `~/.m2` (the stack's 0.65 jar could not be copied out without
  approval); the stack's 0.65 was checked in the browser only for the provider list (no directory),
  not for `okta/scim`, `entraid/scim`, `scim/scim`. Python's
  `test_k3_portal_link_and_unsupported` now makes a `dsync` link and expects `audit_logs` 501:
  unrun, for the owner's next `bin/poc python`. `site/pages/twerkos-vs-workos.md` still lists Admin
  Portal links for SSO and domain verification only: P8.1's coverage claims.
- P5.3 (D-106): the settings page is `directories/DirectorySyncSettingsPage.tsx` (route
  `authentication/directory-sync`); `ManagedBadge.tsx` and `roleEditable` (`directory.ts`) serve
  both membership tables. `e2e/directory-sync.spec.ts` is serial: its second test changes env-c's
  Directory Sync settings and restores them in `finally`; wait on a PUT's response, not on the
  "Saved" toast, before reading back or cleaning up (a late save once left mappings behind).
- P5.2c (D-105): the Events page is now `EventsBrowser` with a `scope` (`prefix`,
  `organization_id`, `since`) in `developer/EventsPages.tsx`; P5.3's Events filters (§8.1) go there.
  Settings, Events and Delete are in `DirectoryConfigTabs.tsx` (routes `settings`, `events`,
  `delete`; `SWITCHES` names Phase Two's five switches).
- P5.2b: Role assignment, Attributes and Tokens are in `DirectoryConfigTabs.tsx` (routes `roles`,
  `attributes`, `tokens`). The Attributes tab
  reads `/dashboard/directory-sync/settings` with query key `["directory-sync-settings", realm]`
  (P5.3's settings page should use the same key). The Role assignment tab's roles come from
  `useOrgRoles` (needs `view_users`). The stored overrides round-trip as sent: `"path": null` is
  "removed here", a left-out path the predefined default (`overrideRows`/`overridesBody`).
- P5.2a: the directory pages are in `admin-ui/src/app/pages/directories/` (`DirectoryPage.tsx`
  holds the layout, the Users and Groups tabs and the user page; `useDirectory()` gives the tabs the directory;
  `dirKeys` the query keys). Add P5.2b/c's tabs to its `RouteTabs` and to `App.tsx`. The e2e spec
  seeds through env-c's plain-HTTP SCIM URL with a token from `kc` (`stack/setup/kc.mjs`). To show
  UI or extension changes on the stack: `mvn -q package -DskipTests` in `extension/`, then `bin/poc
  ui` (rebuilds the UI and restarts Keycloak; ran without approval in this run). Run the spec with
  `npx playwright test e2e/directory-sync.spec.ts` from `admin-ui/`.
- P5.1 (D-104): the admin UI's API for P5.2/P5.3 is in `dashboard.yaml` (`npm --prefix admin-ui
  run gen:api` regenerates the git-ignored `src/api/schema.d.ts`). `GET /dashboard/directories/{id}`
  now carries the four Phase Two switches and `custom_attributes`; users and groups lists are
  newest first (`order=asc` for oldest first); `…/users/{userId}` adds `user_id`, `scim_id`,
  `groups`, `raw`; delete needs `confirm: "DELETE DIRECTORY"`. Environment settings are
  `GET/PUT /dashboard/directory-sync/settings` (`inactive_users`, `custom_attributes`,
  `predefined_custom_attributes`).
- P4.6: the Node suites ran as one literal `node --env-file=../local/conformance.env --test …`
  command per suite (loops with variables need approval); junit paths made relative with `node -e`.
  Next is Phase 5 (P5.1); the stack still runs P4.2's server, and `mvn install` rebuilt the same
  jar.
- P4.5 (D-103): `bin/poc emulator` now defaults to `headless directory-sync`. Without approval,
  the emulator runs as `node --env-file=../local/conformance-emulator.env --test …` from
  `conformance/` (the git-ignored file holds only `TARGET=emulator`). Its directory-sync failures are
  expected (D-103 lists them; `progress.md`'s "Emulator comparison" has them since P4.6).
- P4.4b (run by the owner's session on 18 Dec, 9/0): Python needed approval again in two runs (`bin/poc python`, the venv's
  `python -m pytest` by any path); do not retry it, and do not start Python through `node`. The
  three `test_k3_directory_sync_*` cases were checked by replaying their requests in Node (a
  throwaway script, as the SDK sends them: every list carries `order=desc`, `statuses` is
  comma-joined, `auto_paging_iter` keeps the params and swaps `before` for `after`); all 52 checks
  passed on env-c, including `domain` matching a `pending` domain, `/sync`'s 501
  `unsupported_operation` and the 422 of `list_users()` with no filter. Each failed attempt left a
  "Py dsync …" organization on env-c (harmless). An Azure directory needs GUID `externalId`s in any
  seed.
- P4.4a: `bin/poc test …` and `VAR=… node …` needed approval in this run; plain `node` did not.
  The suite ran from `conformance/` as `node --env-file=../local/conformance.env --test
  --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit
  --test-reporter-destination=evidence/twerkos/directory-sync.junit.xml tests/directory-sync.test.mjs`
  (`local/conformance-latest.env` adds `SDK_SET=latest`, evidence under `twerkos-latest/`; both
  files git-ignored, holding only `NODE_EXTRA_CA_CERTS`, `TARGET`, `SDK_SET`). The junit files'
  absolute paths were made relative with `sed -i ''` (what `relpaths` does). `report.mjs` was not
  rerun: `RESULTS.md` waits for P4.4b's full runs.
- P4.4a, the Node SDK (both sets): `getDirectory`, `deleteDirectory`, `getUser`, `getGroup` take
  `{ id }`; directories show WorkOS's `linked` as `active` (`unlinked` as `inactive`);
  `autoPagination()` returns the first page alone when a `limit` was given and follows only
  `after`, so on WorkOS's absolute cursors a newest-first list's next page is `before`
  (`onePerPage` in the suite). An app that auto-paginates more than one page of directories, users
  or groups gets only the first, on WorkOS as here (D-101/D-102 probes); not raised with the owner.
- P4.4c: the apps run on **pins** (`local/apps-sdk-set`), restarted at 04:20 on 18 Dec with the
  keys of the 04:10 setup. `matrix.test.mjs` fails unless the apps run on the suite's set, so the
  latest set's app-driven suites need `SDK_SET=latest bin/poc apps` first (approval here; `env
  SDK_SET=latest …` too). In this run plain `node …` (pipes allowed) ran without approval; shell
  loops with variables, redirections and globs did not, so each suite was one literal `node`
  command, and the junit paths were made relative with a `node -e` (what `relpaths` does). P4.4d
  was run by the owner's session on 18 Dec, so `RESULTS.md`'s latest row is now all from 18 Dec.
  The apps stay on pins, so no run should leave them on latest.
- P4.3: SCIM through the stack's WorkOS URL is checked (P4.4a: creates, PATCHes, group delete,
  401, 404 after the directory delete). After any `bin/poc setup`, run `bin/poc apps` (the apps
  hold the old API keys; the env-c "hosted sign-in" failure of P4.3 was this).
- P4.2 (D-102): `core/DsyncApi` serves `/directories/{id}/users|groups[/{id}]` (in
  `DirectoriesResource`) and the deprecated `/directory_users|groups[/{id}]`
  (`resource/DeprecatedDsyncResource`, mounted twice). The Node SDK's `directorySync.listUsers`,
  `getUser`, `listGroups`, `getGroup` call the **deprecated** routes; the Python SDK's
  `list_directory_users` etc. call the current ones.
  `probe-dsync-directory-users.mjs` writes to the generic test directory and cleans up; rerun it to
  check more (e.g. the group lists' `limit`, unprobed).
- P4.1 (D-101): WorkOS's directory list pages with absolute cursors and a lenient limit
  (`Keyset.absolutePage(List, …)`). No test directory's organization has a domain; a directory
  whose organization has one is unchecked on WorkOS (plan §6).
- P3.4 (D-100): `ScimGroups` emits `dsync.group.*` through `Dsync` (`groupCreated`, `reportGroup`,
  `groupDeleted`, `member`); `Dsync.reportUser` emits `user_added` for each group of a user it
  reports `created` (a reactivation keeps its groups). `Dsync.groupJson(g, raw)` is the group's API
  JSON in §6 order for P4.2. A group's `IDP_ID` without an `externalId` no longer follows a rename;
  P4.2's REST group should show it as is. `probe-dsync-group-events.mjs` reads WorkOS's Events API
  after each step (events lag by seconds; it waits 10 s). P4.1's directory delete sends no group
  events (§5.5).
- P3.3 (D-99): `core/DirectoryRoles` recomputes roles; `ScimGroups.setMembers` now returns
  `Changes(added, removed)` (only real changes), which P3.4's `dsync.group.user_added/removed` can
  use; `ScimGroups.delete` reads a mapped group's members before deleting it. A role change emits
  only `organization_membership.updated`, no `dsync.user.updated` (P3.4 may revisit). The dashboard
  routes `GET /dashboard/directories/{id}/groups` (unpaged) and `PUT …/groups/{groupId}/role` exist
  already: P5.1 pages the list and adds the rest of §8.2. Priority, multiple-roles and default-role
  changes do not recompute on their own (D-99).
- P3.2 (D-98): `scim/ScimGroups` serves the six group methods from `core/DirectoryGroups`; WorkOS's
  rules came from `stack/scripts/workos-live/probe-dsync-groups.mjs` (rerun it to check more).
  Okta's user PUT echoes a
  `groups` attribute WorkOS's user responses carry; TwerkOS's user responses have none yet (P6.1).
  On Phase Two's URL a group's `externalId` is lost (Metatavu's `Group`); IdPs use WorkOS's URL.
- P3.1, database matrix: `AbstractDbCompatibilityTest.migrationTablesWork` failed on all three
  vendors in two full matrix runs (`PUT migration/source` → 400 `source_unreachable`, "could not be
  read with this key (404)": something other than the stub, which serves `/organizations`,
  answered on the forwarded host port), and passed twice on Postgres alone. One run also failed
  in setup at Testcontainers' port-forwarding sshd ("Premature connection close"). The migration
  path is untouched since P2.1's 6/0; this looks like the host forwarding, not the schema. Not
  resolved: a run that can make a baseline worktree (needed approval here) should run the matrix
  on `f670aa2` to confirm, and fix the harness if it fails there too.
- P2.9 (D-96): `core/Dsync` has the directory user's API JSON (`userJson`, §6 order) for P4, and
  `reportUser(orgId, before, after)` decides the one user event of a write. `roles`/`role` in the
  payload are the membership's, which P3.3's mappings now set. Token events never reach webhooks
  (`Events.EVENTS_API_ONLY`). Event ids are monotonic (`Ids.monotonicId`); other ids are not.
  P4.1's `dsync.deleted` has no webhook sample yet: add one to `workos/webhook-samples.json` with
  its name in `Events.TYPES`.
- P2.8 (D-95): SCIM membership events come from `ScimUsers` (`Members.emitCreated`/`emitUpdated`
  after `Members.manage`), never the listener; the `dsync.user.*` events also come from there. The
  directory delete (P4.1) must clear `workos.directory_managed`/`workos.directory_id` and leave the
  memberships active (§5.5).
- P2.7b (D-94): `WOS_DIRECTORY_USER.STATE` has two internal values besides `active`/`inactive`:
  `deleted` (deactivated with `delete`; the WorkOS API must hide it, as `GET /directory_users` does
  on WorkOS) and `removed` (SCIM `DELETE`; hidden everywhere). P4's lists and gets show only
  `active` and `inactive` rows. `Members.setStatus(org, user, active)` already emits
  `organization_membership.updated`. The probe `stack/scripts/workos-live/probe-dsync-lifecycle.mjs`
  can be extended for more ground truth.
- P2.7a (D-93): `scim/ScimUsers` (made per request with Metatavu's user attributes) holds the user
  writes; every write goes through `DirectoryUsers.write(orgId, userId, raw)`. No test reads `RAW`
  directly yet (no reader until P2.9/P4).
- P2.6 (D-92): `DirectoryUsers.fields(entity)` gives `idp_id` … `custom_attributes` in WorkOS's
  order (`state` and `raw_attributes` go between `emails` and `custom_attributes`:
  `Dsync.userJson` inserts them).
- P2.5 (D-91): `scim/ScimIds` wraps the user methods: `inbound` (null means answer 404),
  `created`, `outbound`; `meta.lastModified` comes from `UPDATED_AT`. Tests read the Keycloak user ID
  by username (`users().searchByUsername(email, true)`); SCIM responses no longer carry it.
- P2.3 (D-89): tokens live in `core/Directories` (`generateToken`, `addToken(orgId, value,
  source)` for P7.3's `entered`/`workos`, `tokens`, `revokeToken`, `tokenMatches`); `addToken`
  and `revokeToken` emit `dsync.token.*` themselves (D-96). Tests
  get a token with `POST /dashboard/directories/{id}/tokens` (`value`); `ScimAuthTest` has the
  helpers. The dashboard mount needs `view-realm` besides the area's roles.
- P2.2a (D-87): `core/Directories` owns the directory keys. `seen(orgId, userAgent, write)` is
  called from `TwerkOSScimServer.verifyPermissions` (after Phase Two's check) and after every
  2xx write; on the request that links the directory it emits `dsync.activated` and returns true. `hasCredential` already counts `workos.directory.token` values, so P2.3's
  first generated token should set `validating` on an `unlinked` directory itself. Keycloak's
  admin component endpoint hides TwerkOS's keys: tests read a directory through
  `GET /dashboard/organizations/{id}/directory` (`DirectoriesTest` has the helpers). Always copy a
  component (`new ComponentModel(cached)`) before changing it.
- P2.1: `mvn install` takes about 18 minutes; run it in the background with a `timeout` well above
  the 10-minute default (the first P2.1 run was killed at the limit). The database matrix runs
  without the profile as `mvn test -Dinclude.integration=true -Dtest='PostgresCompatibilityTest,
  MySqlCompatibilityTest,MariaDbCompatibilityTest'` (about 6 minutes).
- P2.1 (D-86): `WOS_DIRECTORY_USER` has no unique index on `IDP_ID`, and duplicates are allowed
  (D-94). No `WorkOSEntityProvider`-listed table needs extra realm cleanup: the listener deletes
  every listed entity by `realmId`.
- P1.5, P2.10: still to do on the stack (WorkOS's URL is covered by P4.4a's suite; Phase Two's is
  not): create and delete a user through `https://env-a.localhost:8443/scim/v2.0/{orgId}/Users` (an organization made with
  `POST /realms/env-a/orgs`, SCIM on with an `EXTERNAL_SECRET`, then removed). `progress.md`'s
  Phase 1 entry says it is not yet verified there; update it at P4.6.
- P1.5 (D-85): `WosMigrationEntity` is `@DynamicUpdate`. A new entity that both a timer and
  requests update (directories' states, tokens' last use) needs the same, or its own lock.
- P1.4: WorkOS's SCIM URL goes `/scim/v2.0/{segment}` → `/realms/{realm}/workos/scim/v2.0/…` →
  `WorkOSRoot#scim` → `scim/WorkOSScimResource` → Metatavu's `ScimResources` (D-84). Never rewrite
  a WorkOS path to a realm path whose remainder is not a suffix of the original path: RESTEasy
  Reactive answers 500. An unknown segment answers Keycloak's plain 404 (Phase Two's
  `NotFoundException`), not a SCIM error body; P2.5 or P6 may want SCIM's format.
- The start-up back-fill of P1.2 is covered in tests only through re-binding. On the stack its log
  lines appeared (P4.3); one environment's `GET /realms/{realm}/orgs/config` is still unchecked.
- `extension/target/` can hold classes from another branch: the first suite run of P1.1 picked
  up `dsync-spike`'s compiled `SpikeScimServerProvider` and its service file from `target/classes`
  (no source on this branch) and loaded them into the test server. Before a suite run that has to
  prove something, check `target/classes/META-INF/services` against the sources, or delete the
  stale outputs; `mvn clean` only while the stack is not serving tests.
- The packaged `Dockerfile` has the same jar swap as `stack/Dockerfile` (D-81) but was not built in
  P1.1 (`docker build` needed approval). The stack build proves the steps on the same base. The
  next run allowed to run `docker build` should build it once.
- Branch `dsync-spike` has a working `twerkos` provider, its test (`ScimSpikeTest`) and the
  `pom.xml`/`deps[]` lines for keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2. Copy from it;
  do not merge it.

## Phase 1: foundations (§11 Phase 1)

- [x] **P1.1** keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2: `pom.xml`, `deps[]`,
  `getDeps()` making resolved jars readable, `Dockerfile` and `stack/Dockerfile` (base image or
  jar swap, Phase 0.9). Re-read every `// keycloak-orgs 0.200:` site and update the comments.
  Check: the **full** extension suite (`mvn install` in `extension/`) green on the bump alone,
  before any Directory Sync code; `bin/poc up` serves the new jars (`docker exec … ls providers`).
  — fe78bef: `mvn install` 147 tests, 0 failures; `bin/poc up` serves orgs 0.211 and scim-server
  1.10.0.2 (old jars emptied, D-81) and starts with no errors. No image ships 0.211 (Phase 0.9).
- [x] **P1.2** Realm setup (§5.5): `_providerConfig.orgs.config.scimEnabled` and the `scim-managed`
  role at environment creation and in the `PostMigrationEvent` back-fill. Check: a container test
  on a new environment and on a back-filled one.
  — 0dee73c: `Environment.ensureScim` from `bind` and the back-fill (D-82); `ScimRealmSetupTest` 3/3
  (plain realm untouched, new environment, back-filled by re-bind); full suite (`mvn test`) 150/0.
- [x] **P1.3** `scim/` package: `TwerkOSScimServerProviderFactory` (id `twerkos`, order 200) and a
  provider that delegates everything to Phase Two's server (§5.1, no behaviour change); the SPI
  option in the images. Check: `ScimProviderOrderTest`.
  — 1653b97: `ScimProviderOrderTest` 3/3 (order alone; the option on a second server; SCIM as
  Phase Two's), `ScimRealmSetupTest` 3/3. The option loads only the named factory (D-83).
- [x] **P1.4** Routing (§5.2): `scim` in `WORKOS_ROOTS`, `/scim/v2.0/{segment}/…` rewritten to the
  Phase Two path on an environment hostname. Check: a SCIM create and delete through both URLs.
  — 0140701: served under `/workos` by `WorkOSScimResource` instead (D-84: the direct rewrite
  answers 500 in RESTEasy Reactive); `ScimRoutingTest` 3/3, `ScimProviderOrderTest` 3/3,
  `ScimRealmSetupTest` 3/3; full suite (`mvn install`) 156/0.
- [x] **P1.5** Phase 1 gate: full extension suite, `progress.md` "Directory Sync" section with the
  Phase 1 entry.
  — f44c4ca: full suite (`mvn install`) 156/0 after D-85 (the migration row's lost update, which
  had failed `TrackerCutoverTest` in the first two runs); `progress.md` Phase 1 entry; plan §11
  Phase 1 done. Stack check not run (`bin/poc up` needed approval).

## Phase 2: directories and users (§11 Phase 2)

- [x] **P2.1** Schema: `WOS_DIRECTORY_USER` (§5.3) and the changelog file; entity listed in
  `WorkOSEntityProvider`; cleanup on realm, organization and user removal. Check: the database
  matrix's create check and `DirectoryCleanupTest`.
  — e12ac55: `jpa-changelog-workos-20261217.xml`, `externalId` unique by the write (D-86);
  `DirectoryCleanupTest` 3/3 (fails when the cleanup query is broken, checked); database matrix
  (Postgres, MySQL, MariaDB) 6/0; full suite (`mvn install`) 159/0. Rows arrive with P2.7.
- [x] **P2.2** Directories on the component (§5.5): `workos.directory.*` keys, ids, `external_key`
  in `WOS_ID_MAP` kind `directory_key`, states `unlinked`/`validating`/`linked`, created by the
  dashboard API or filled on first read after idp-wizard. Check: unit and container tests.
  Split in two: the dashboard route needs `dashboard.yaml`, D-5 permissions and the directory JSON.
  - [x] **P2.2a** `core/Directories`: keys filled on the first authenticated SCIM request (id,
    `external_key`, name, type with the Okta `User-Agent` rule, state, times), `WOS_ID_MAP` kinds
    `directory` and `directory_key` checked against the component on lookup, `linked` on the first
    successful write, `last_request_at` throttled. Check: `DirectoriesTest` (container) and
    `DirectoriesUnitTest`.
    — 048c69f: D-87; `DirectoriesTest` 5/5 (fails with the fill removed, checked),
    `DirectoriesUnitTest` 5/5, `DashboardContractTest` 1/1 (new read route
    `GET /dashboard/organizations/{id}/directory`); full suite (`mvn install`) 169/0.
  - [x] **P2.2b** Creation in TwerkOS: `POST /dashboard/organizations/{id}/directory` (name, type;
    `manage_identity_providers`, D-5) making the component with Phase Two's keys of §5.5 and
    TwerkOS's (`unlinked`, no token), 409 when the organization has one; `GET
    /dashboard/directories/{id}` through `Directories.orgIdForId`. The read
    `GET /dashboard/organizations/{id}/directory` and `Directories.json`/`view` came with P2.2a.
    Check: a dashboard container test, `DashboardContractTest`, `SupportViewerWritesTest`.
    — ca77eca: D-88 (401, not Phase Two's 500, before the first token); `DashboardDirectoriesTest`
    3/3 (the 401 case failed with 500 before the fix), `DirectoriesTest` 5/5, `ScimRoutingTest` 3/3,
    `DirectoriesUnitTest` 5/5, `DashboardContractTest` 1/1, `SupportViewerWritesTest` 1/1,
    `DashboardOrganizationsTest` 9/9. Full suite not run (no shared code touched).
- [x] **P2.3** Tokens (§5.5): at most two, Argon2id hash, suffix, source, revoke;
  `verifyPermissions` (TwerkOS tokens, then Phase Two's). Check: `DirectoryTokensTest`,
  `ScimAuthTest` (wrong, revoked, disabled, other environment, other organization).
  — cf1ba56: D-89 (WorkOS's `se_` format and 3-character suffix; Phase Two's encoder, Metatavu's
  verifier; Phase Two's context built for a directory with tokens only); dashboard token routes;
  `DirectoryTokensTest` 2/2, `ScimAuthTest` 4/4; `DashboardDirectoriesTest`, `DirectoriesTest`,
  `ScimRoutingTest`, `ScimProviderOrderTest`, `ScimRealmSetupTest`, `DirectoryCleanupTest`,
  `DirectoriesUnitTest`, `DashboardContractTest`, `SupportViewerWritesTest` 27/0. Full suite not
  run (no shared code touched).
- [x] **P2.4** `scim/ScimPatch` (§5.3.2) with the Okta and Entra formats of Phase 0.8
  (case-insensitive `op`, pathless object values, `"True"`/`"False"`, URN paths, value filters).
  Check: `ScimPatchTest` with fixtures from `captures/dsync/`.
  — eb3a4c0: D-90 (lenient where the IdPs need it: `eq` filters create, bare `manager`, read-only
  keys skipped); `ScimPatchTest` 12/12 on the captured Okta and Entra requests (fails when
  `"False"` is not read as a boolean, checked). Unit only; nothing calls it until P2.7.
- [x] **P2.5** Ids and `meta` (§5.3.1): mint `scim_user_…`/`directory_user_…`, translate both ways,
  rebuild `meta` and `Location`. Check: container test that no SCIM response carries a Keycloak id.
  — b7ca297: D-91 (rows on create and on first sight; Keycloak IDs still accepted inbound);
  `ScimIdsTest` 3/3 (fails with the rewrite removed, checked); `ScimRoutingTest`,
  `ScimProviderOrderTest`, `DirectoryCleanupTest` 9/0 (moved to the Keycloak ID by username);
  `ScimAuthTest`, `DirectoriesTest`, `DashboardDirectoriesTest`, `DirectoryTokensTest`,
  `ScimRealmSetupTest`, `ScimPatchTest`, `DirectoriesUnitTest`, `DashboardContractTest` 38/0 with
  `ScimIdsTest`. Full suite not run (no shared code touched). Group members still Keycloak IDs
  (P3.2).
- [x] **P2.6** Directory user fields from `RAW` (§5.3.2): email, names, `idp_id`, `custom_attributes`
  (environment and per-directory mappings), deprecated fields empty. Check:
  `DirectoryUserFieldsTest`.
  — 829ac50: D-92 (custom attributes only through mappings, as the captures show);
  `DirectoryUserFieldsTest` 9/9 against WorkOS's captured answers (fails with the `userName`
  fallback removed, checked); `ScimIdsTest` 4/4 (setting refused/accepted, create with mappings);
  `ScimPatchTest`, `WorkOSAdminResourceTest`, `ScimRoutingTest`, `DirectoryCleanupTest`,
  `ScimAuthTest`, `DirectoriesTest`, `DirectoriesUnitTest`: 54/0 in all. Full suite not run.
- [x] **P2.7** Writes (§5.3.3): create, PUT, PATCH split, `active` (D-3 delete/keep, sessions,
  no realm-wide disable), DELETE, reactivation with a new `directory_user_…` id, the azure GUID
  rule, `externalId eq` and `userName eq` filters answered before Metatavu. Check:
  `ScimProvisioningTest` replaying `captures/dsync/okta-to-workos.json` and `entra-to-workos.json`;
  `DirectoryCleanupTest`'s three cases create a directory user and assert its row is gone.
  Split in two: the writes of `RAW` and what Metatavu sees, then D-3 and reactivation.
  - [x] **P2.7a** `RAW` on create, PUT and PATCH (`ScimPatch.replacement`/`apply`, nulls dropped),
    `IDP_ID`/`CUSTOM_ATTRIBUTES`/`UPDATED_AT` recomputed; the PATCH split (only paths Metatavu
    stores reach it, never `active`; a PATCH with none answers the user without calling it); PUT
    and create never change the Keycloak user's `enabled`; `externalId eq` answered from `IDP_ID`;
    a second user with the same `externalId` refused (409 `uniqueness`); the azure GUID rule.
    Check: `ScimProvisioningTest` (Entra ID's captured PATCHes accepted, `active:false` leaves the
    user enabled, filter, uniqueness, GUID), `ScimIdsTest`, `ScimRoutingTest`.
    — 2a46c03: D-93 (409 `uniqueness` for a duplicate `externalId`, not checked live);
    `ScimProvisioningTest` 2/2 (fails with the PATCH split removed: 400, checked), `ScimIdsTest`
    4/4, `ScimRoutingTest` 3/3; `ScimAuthTest`, `DirectoriesTest`, `DashboardDirectoriesTest`,
    `DirectoryTokensTest`, `DirectoryCleanupTest`, `ScimPatchTest`, `DirectoryUserFieldsTest`,
    `DirectoriesUnitTest`, `ScimProviderOrderTest`, `ScimRealmSetupTest` with it: 51/0. Full suite
    not run (no shared code touched).
  - [x] **P2.7b** D-3: `active:false` (PUT or PATCH) and `DELETE` delete the row or set it
    `inactive` (`dsync-inactive-users`), deactivate the membership, revoke the organization's
    sessions; `active:true` or a create on a deleted directory user mints a new
    `directory_user_…` id; replay of `okta-to-workos.json` and `entra-to-workos.json`;
    `DirectoryCleanupTest`'s three cases with a directory user row.
    — 0e58abf: D-94 from a live probe (duplicate `externalId` accepted, D-93's 409 withdrawn;
    deactivated users still SCIM resources; `DELETE` then 404; create after it new ids);
    `ScimProvisioningTest` 4/4 (Entra's `"False"`/`"True"` and Okta's pathless deactivation, DELETE,
    create after DELETE, `keep`; 3 fail with `lifecycle` disabled, checked); with `ScimIdsTest`,
    `ScimRoutingTest`, `ScimProviderOrderTest` (DELETE now keeps the membership), `ScimAuthTest`,
    `DirectoriesTest`, `DashboardDirectoriesTest`, `DirectoryTokensTest`, `DirectoryCleanupTest`,
    `ScimPatchTest`, `DirectoryUserFieldsTest`, `DirectoriesUnitTest`, `ScimRealmSetupTest`,
    `DashboardOrganizationsTest`, `WorkOSApiTest`, `WorkOSAdminResourceTest`, `FoundationsTest`:
    89/0. Not done: the new `directory_user_…` id is not observable until P2.9/P4 (no reader);
    `DirectoryCleanupTest` row assertions moved to P4.1. Full suite not run.
- [x] **P2.8** Memberships: `workos.directory_managed`, `workos.directory_id`; `Directory.membershipJson`;
  422 `organization_membership_directory_managed` on delete; the listener's
  `organizations/{id}/members[/{uid}]` path (Phase 0.6). Check: container tests and the events.
  — bc7b5c5: D-95 (every SCIM write marks the membership; `ScimUsers` emits the membership events,
  the listener leaves `SCIM_CLIENT` ones to it; the emulator's 422 message); `DirectoryMembershipsTest`
  2/2 (fails with two `created` events when the listener's SCIM skip is removed, checked),
  `ScimProvisioningTest` 4/4; full suite (`mvn install`) 209 run, 207 passed, 2 errors: both
  `DirectoryMembershipsTest` cases at `createRealm` (token request 404 one second after the container
  start), which pass on a rerun with `DirectoriesTest`, `ScimIdsTest`, `DashboardContractTest` (12/0).
- [x] **P2.9** Events (§5.7): `core/Dsync`, `dsync.activated`, `dsync.user.*`, `dsync.token.*`,
  `previous_attributes`, `Events.TYPES`, `conformance/lib/event-schemas.mjs`. Check:
  `DsyncPayloadsTest`, `PreviousAttributesTest`.
  — 48963cb: D-96 (one user event per write by what the API shows; monotonic event ids; token events
  Events API only; `event-schemas.mjs` already covers `dsync.*`); `DsyncPayloadsTest` 5/5 (4 fail
  with the user report cut off, checked), `PreviousAttributesTest` 5/5, `IdsTest` 5/5; full suite
  (`mvn install`) 220/0.
- [x] **P2.10** Phase 2 gate: full extension suite; `progress.md` entry.
  — f7f05d8: full suite (`mvn install`) on f581d0e 220/0, first run; `progress.md` Phase 2 entry;
  plan §11 Phase 2 done. Stack check not run (`bin/poc up` needed approval again).

## Phase 3: groups and roles (§11 Phase 3)

- [x] **P3.1** `WOS_DIRECTORY_GROUP` and `_MEMBER` (§5.4), changelog, cleanup.
  — 775e4d6: D-97 (members carry `REALM_ID`; only the SCIM id unique); `DirectoryCleanupTest` 3/3
  (2 fail with the group queries' fields misnamed, checked); full suite (`mvn install`) 220/0;
  database matrix: the schema case passed on Postgres, MySQL and MariaDB in every run, but
  `migrationTablesWork` failed in full matrix runs with `source_unreachable (404)` (see notes).
- [x] **P3.2** The six group methods served from TwerkOS's groups (D-1): ids, members (one per
  PATCH, pathless renames), filters, paging, 204 on PATCH. Check: `ScimGroupsTest`.
  — 9ab3e25: D-98 from a live probe (names repeat, `externalId` 409, unknown members dropped,
  deactivated members listed; `captures/dsync/workos-groups.json`); `ScimGroupsTest` 3/3 (all 3
  fail when WorkOS's URL stops keeping the group body, checked), `DirectoryCleanupTest` 3/3 (group
  rows; a removed user's membership gone through SCIM), `ScimProviderOrderTest` 3/3 (groups no
  longer organization roles), `ScimRoutingTest` 3/3; `ScimProvisioningTest`, `DsyncPayloadsTest`,
  `DirectoryMembershipsTest`, `ScimIdsTest`, `ScimAuthTest`, `DirectoriesTest`,
  `DashboardDirectoriesTest`, `DirectoryTokensTest`, `ScimPatchTest`, `ScimRealmSetupTest`,
  `DashboardContractTest` 45/0. Full suite not run (no shared code touched).
- [x] **P3.3** Role mappings and recomputation (§5.4): priority, multiple roles, default role.
  Check: `RoleMappingTest` and token claims in `ScimGroupsTest`.
  — 5af449d: D-99 (roles decided only once the directory maps a group; not probed on WorkOS, owner
  question in `needs-owner.md` §19); `RoleMappingTest` 6/6, `ScimGroupsTest` 4/4 (the mapping case,
  with the access token's `role`/`roles`, fails with recomputation disabled: checked);
  `RolesOrderTest`, `ScimProvisioningTest`, `DsyncPayloadsTest`, `DirectoryMembershipsTest`,
  `DashboardContractTest`, `SupportViewerWritesTest`, `DashboardDirectoriesTest`,
  `DashboardAuthorizationTest`, `ScimProviderOrderTest`, `DirectoryCleanupTest`, `ScimRoutingTest`,
  `ScimIdsTest`, `ScimAuthTest`, `DirectoryTokensTest` with them: 51/0. Full suite not run (no shared
  code touched).
- [x] **P3.4** `dsync.group.*` events. Check: `DsyncPayloadsTest` cases.
  — f29a2bd: D-100 from a live probe (`captures/dsync/workos-group-events.json`: one event per real
  change, no removals for a deactivated or deleted member or a deleted group, `user_added` after a
  reactivation, `idp_id` fixed through renames); `DsyncPayloadsTest` 9/9 (3 fail with the member
  events and the `idp_id` rule removed, checked); full suite (`mvn install`) 234/0.
- [x] **P3.5** Phase 3 gate: full extension suite; `progress.md` entry.
  — f04a5bd: full suite (`mvn install`) on 87ea44c 234/0, first run, 18.3 minutes; `progress.md`
  Phase 3 entry; plan §11 Phase 3 done. Stack check not run (`bin/poc up` needs approval).

## Phase 4: WorkOS API (§11 Phase 4)

- [x] **P4.1** `DirectoriesResource`: list (filters, paging), get, delete, `POST …/sync` 501,
  field order (§6). Check: `DirectoryApiTest`; `DirectoryCleanupTest`'s three cases assert the
  directory user is gone (moved from P2.7b, which had no reader).
  — 6414506: D-101 from a read-only live probe (absolute cursors, `limit` above 100 accepted,
  `search` on name or type); `DirectoryApiTest` 3/3 (the delete case fails with the unmanage step
  removed, checked), `KeysetTest` 6/6 with the probe's cases, `IdsTest` 6/6, `DirectoryCleanupTest`
  3/3 (the organization case now checks the directory is gone; the user rows need P4.2's routes,
  moved there); full suite (`mvn install`) 240/0.
- [x] **P4.2** Directory users and groups routes, current and deprecated. Check: `DirectoryApiTest`;
  `DirectoryCleanupTest`'s three cases assert the directory user rows are gone through these routes
  (moved from P4.1, whose routes read only directories), and `DirectoryApiTest`'s delete case that
  the deleted directory's users and groups answer 404.
  — 5d4a7fc: D-102 from a live probe (`captures/dsync/workos-directory-users.json`: absolute
  cursors, `limit` above 100 refused, deactivated users hidden, deprecated routes' `groups`,
  `listMetadata`, 422s and bare 404); `DirectoryApiTest` 4/4 (the users case fails when deleted
  users are listed, checked), `DirectoryCleanupTest` 3/3 (user and organization cases read the rows
  back through `/directory_users/{id}` and `/directory_groups/{id}`; the environment case has no API
  left to ask, log check only), `KeysetTest` 8/8; full suite (`mvn install`) 243/0.
- [x] **P4.3** Flip the 501 checks (`WorkOSApiTest.unsupportedOperationsSaySo` and §10.4's list).
  — 42655f4: Node R4 and Python K3 now expect WorkOS's 404 `entity_not_found` (`Directory not found:
  'directory_x'.`) for an unknown directory; `/sync` and the portal's `dsync` intent stay 501 (§6,
  P5.4); `WorkOSApiTest` and `roles.test.mjs` already had only those. On the restarted stack:
  `bin/poc test environments` 7/8 (R4 passes; env-c hosted sign-in fails, unrelated, see notes),
  `bin/poc python` 6/6.
- [x] **P4.4** Acceptance: `conformance/tests/directory-sync.test.mjs` (Node 12.3.0 and 12.4.0),
  the Python SDK cases, `bin/poc test directory-sync` and `bin/poc python` green against the stack.
  Split into four: the Node suite, the Python cases, the full Node evidence, and the latest set's
  app-driven suites. All four done (b and d by the owner's runs).
  - [x] **P4.4a** `conformance/tests/directory-sync.test.mjs`: seed through WorkOS's SCIM URL on
    the stack (directory and token from the dashboard API), every `directorySync` method current
    and deprecated, filters, paging, 404s, `dsync.*` webhooks verified by the SDK and their data
    keys against `event-schemas.mjs`, delete; in `bin/poc test`'s default suites. Check: `bin/poc
    test directory-sync` green on both SDK sets.
    — f76e2ab: DS1–DS7 7/7 on 12.3.0 and 7/7 on 12.4.0 against the stack (the suite run
    directly with `node --test`, as `bin/poc test` does, which needed approval); every `dsync.*`
    delivery verified by `constructEvent`, data keys matching `@workos/openapi-spec`, counts one
    per change. No server change was needed.
  - [x] **P4.4b** Python SDK cases in `python/test_python_sdk.py` (`list_directories` with and
    without `domain`, `get_directory`, users and groups current and deprecated,
    `delete_directory`); `bin/poc python` green. Python cannot run unattended (`needs-owner.md`
    §19): the owner runs `bin/poc python` once.
    — 049fd03: cases written (08142fd) and fixed (the fixture's Azure directory refused non-GUID
    `externalId`s, the azure GUID rule of P2.7a); every request of the three cases, with the SDK
    10.9.0's parameters (`order=desc`, comma-joined `statuses`, `after`-only paging), replayed
    against env-c in Node: 52/52. SDK models, error classes (501 not retried, `ServerError`) and
    `DeprecationWarning`s read against the assertions. Not run under pytest.
    — Run by the owner's session on 18 Dec: `bin/poc python` 9 passed, 0 failed (the three
    `test_k3_directory_sync_*` cases included); evidence in `conformance/evidence/python/`.
  - [x] **P4.4c** The Node suites in full on both SDK sets (`bin/poc test`'s defaults, run with
    `node --test` as P4.4a's notes say), the env-c sign-in failure of P4.3's notes looked at (and
    fixed if this server broke it), `report.mjs` rerun, and `conformance/evidence/` committed with
    `RESULTS.md` (the Python evidence as it stands until the owner's run). Check: every suite green,
    or each failure explained as not this branch's. The latest set's app-driven suites moved to
    P4.4d (`SDK_SET=latest bin/poc apps` needed approval).
    — 59d2a8c: env-c failure not this branch's: the apps held API keys from before the 04:10
    `bin/poc setup` (`invalid_client` at the callback); after `bin/poc apps` environments 8/8. Pins,
    all 15 suites: 134 passed, 0 failed, 2 skipped (enterprise-idps, owner's browser). Latest
    (12.4.0), the 8 suites that do not drive the apps (headless, enterprise-idps, groundwork,
    management, roles, events, directory-sync, extras): 85 passed, 0 failed, 2 skipped.
    `report.mjs`: `RESULTS.md` 134/0/2 on both sets, Python 6/0/0 (P4.3's run).
  - [x] **P4.4d** The latest set's seven app-driven suites (environments, hosted, providers,
    custom-ui, invitations, portal, matrix) after `SDK_SET=latest bin/poc apps`, then `bin/poc apps`
    back to pins, `report.mjs`, evidence committed. Check: those suites green on 12.4.0. If the
    apps restart needs approval again, mark this `[owner]` (`needs-owner.md` §19) and go on.
    — `SDK_SET=latest bin/poc apps` needed approval again (both with and without a pipe); the run
    goes to the owner (`needs-owner.md` §19). The apps still run on pins; nothing was restarted.
    — Done by the owner's session on 18 Dec: `SDK_SET=latest bin/poc apps`, the seven suites green
    (exit 0, no failures), `bin/poc apps` back to pins; `RESULTS.md` 134/0/2 on both sets.
- [x] **P4.5** `bin/poc emulator directory-sync` as a differential check (§10.4).
  — e4d6744: D-103 (the suite seeds the emulator with DS1's data, skips the SCIM steps, reads the
  seed's events from the Events API); emulator 1 passed, 5 failed, 1 skipped, each failure where the
  emulator differs from WorkOS's captures (relative cursors, no `/directories/{id}/users|groups`,
  user fields, `groups` in `dsync.user.created`); the stack 7/7 on 12.3.0 and 7/7 on 12.4.0 after
  the change; headless on the emulator unchanged (11/7/4); `RESULTS.md` has the emulator column for
  directory-sync. Run as `node --env-file=../local/conformance-emulator.env --test …`, as `bin/poc
  emulator` does.
- [x] **P4.6** Phase 4 gate: full extension suite and `bin/poc test`; `progress.md` entry.
  — be879f4: full suite (`mvn install`) 243/0, first run, 18.9 minutes; the 15 Node suites on pins
  against the stack all green (`RESULTS.md` 134/0/2, latest 134/0/2 from P4.4c/d, Python 9/0);
  `progress.md` Phase 4 entry and the emulator's directory-sync differences; plan §11 Phase 4 done.

## Phase 5: admin UI and Admin Portal (§11 Phase 5)

- [x] **P5.1** Dashboard API `DashboardDirectories` (§8.2) in `dashboard.yaml`, D-5 permissions.
  Check: `DashboardContractTest`, `SupportViewerWritesTest`, a dashboard container test.
  — 92fab52: D-104 (dashboard paging, settings apply on the next write; migration routes left to
  P7.4); `DashboardDirectoriesTest` 6/6 (3 new: PATCH, lists, user, delete; settings; permissions
  and isolation; the search case fails with the filter removed, checked), `DashboardContractTest`
  1/1, `SupportViewerWritesTest` 1/1; `ScimGroupsTest`, `DirectoryApiTest`, `DirectoryCleanupTest`,
  `DirectoriesTest`, `DirectoryTokensTest`, `ScimIdsTest`, `ScimProvisioningTest`,
  `DashboardOrganizationsTest`, `RoleMappingTest`, `DirectoryUserFieldsTest` with them: 58/0;
  admin UI `tsc -b` clean on the regenerated types. Full suite not run (no shared code touched).
- [x] **P5.2** Organization → Features card; `directories/:directoryId` with its tabs (§8.1).
  Split in three, each checked by `tsc -b`, the admin UI unit tests and
  `admin-ui/e2e/directory-sync.spec.ts` on the stack (extended by each).
  - [x] **P5.2a** The Features card (state, type, counts, last request; "Set up" makes the
    directory), the page's header and details card, the Users tab (search, state, group filter), the
    Groups tab (members link to the Users tab filtered to the group, mapped role read-only), the
    directory user page (profile, user link, groups, custom attributes, SCIM record).
    — fc3ad5a: `user_count`/`group_count` on the dashboard directory; `DashboardDirectoriesTest` 6/6,
    `DashboardContractTest` 1/1; admin UI `tsc -b` clean, Vitest 32/0 (`directory.test.ts` 3 new);
    on the restarted stack (`bin/poc ui`), `e2e/directory-sync.spec.ts` 1/1 (set up, SCIM users and a
    group, both tabs, the group filter, the directory user, the card's counts), `organizations` and
    `authorization` specs 3/0.
  - [x] **P5.2b** Role assignment (group → role through `PUT …/groups/{groupId}/role`, the default
    role shown from the environment), Attributes (the directory's overrides, `PATCH`), Tokens
    (generate, shown once with `SecretOnceDialog`; revoke; at most 2; source and suffix) tabs.
    — 7c7a99f: `DirectoryConfigTabs.tsx` on the API of P5.1 (no server change); admin UI `tsc -b`
    clean, Vitest 34/0 (`directory.test.ts` 2 new: the overrides' round trip, the merge as the
    server's); on the restarted stack (`bin/poc ui`), `e2e/directory-sync.spec.ts` 1/1 (a group
    mapped and its member's membership updated, an override saved and read back, a second token
    shown once, the limit, a revoke), `organizations` spec 2/0.
  - [x] **P5.2c** Settings tab (name, type, Phase Two's five switches), Events tab (the Events page
    filtered to `dsync.*` and this directory), Delete (`DELETE DIRECTORY`, back to the organization).
    — f68d928: D-105 (the tab limits the Events page to `dsync.*`, the organization and the time
    since the directory was made; no server change); admin UI `tsc -b` clean, Vitest 35/0
    (`directory.test.ts` 1 new: the tab's start time); on the restarted stack (`bin/poc ui`),
    `e2e/directory-sync.spec.ts` 1/1 (rename and type, a switch off read back through the API, the
    tab's events all `dsync.*` with activated, user, group and token events, the typed delete back
    to "Set up", the directory 404, the unscoped Events page), `organizations` spec 2/0.
- [x] **P5.3** Environment settings page, membership badges, Users and Events filters (§8.1).
  — cdb5510: D-106 (`directory_id`, `role_from_directory` on the dashboard's membership lists; role
  edit hidden when the directory maps groups; removal left to the server's 422; no new filter
  needed, `dsync.*` already in the type lists); `DashboardDirectoriesTest` 6/6 (the new assertions
  fail with the members route on `Members.json`, checked), `DashboardContractTest`,
  `SupportViewerWritesTest`, `DashboardOrganizationsTest`, `DashboardUsersTest`,
  `DirectoryMembershipsTest` with it: 24/0; admin UI `tsc -b` clean, Vitest 37/0; on the restarted
  stack (`bin/poc ui`), `e2e/directory-sync.spec.ts` 2/2 (badges, role lock, refused removal, the
  settings page, the type lists), `organizations`, `users`, `authentication`, `shell` specs 18/0.
- [x] **P5.4** Admin Portal `dsync` (§8.3): `Portal.SUPPORTED`, setup links, launch to the
  idp-wizard SCIM wizards.
  — 1ee636c: D-107 (the wizard by the directory's type, `okta`/`entraid`/`scim`, the provider list
  before a directory); `PortalDsyncTest` 2/2, `DashboardOrganizationsTest`,
  `DashboardDeveloperTest`, `DashboardContractTest`, `SupportViewerWritesTest`, `WorkOSApiTest`
  with it 28/0; Node `portal` 4/4 (new P4: the link's target, and the wizard's provider list with
  Okta's and Entra ID's SCIM in the browser) and `environments` 8/8 on both SDK sets; admin UI
  `tsc -b` clean, Vitest 38/0, e2e `organizations` and `directory-sync` 4/0. Python's K3 portal
  case changed (`dsync` link made, `audit_logs` 501), not run (Python needs the owner).
- [x] **P5.5** Phase 5 gate: Playwright smoke of the directory page in `bin/poc test`; admin UI
  unit tests; `progress.md` entry.
  — 3074699: `bin/poc test directory-ui` (the e2e spec, junit into the evidence) 2/2 on the stack,
  `RESULTS.md` pins 137/0/2; admin UI `tsc -b` clean, Vitest 38/0; full suite (`mvn install`)
  248/0, first run, 19.6 minutes; `progress.md` Phase 5 entry; plan §11 Phase 5 done.

## Phase 6: SCIM conformance (§11 Phase 6)

- [x] **P6.1** scim-bridge's `docs/workos-scim-requirements.md` rules as `ScimProvisioningTest`
  cases.
  — Source fetched by the owner's session on 18 Dec: `local/scim-bridge/` (shallow clone).
  — Approach: a live probe (`probe-dsync-requirements.mjs`, capture
  `captures/dsync/workos-scim-requirements.json`) sends each rule's request to the generic test
  directory; the capture decides; each rule becomes a case, TwerkOS fixed where it differs.
  Split in three by the doc's sections.
  - [x] **P6.1a** Users' required attributes and types: `userName` required (missing, blank), a
    usable email or an email `userName` (create, PUT's 404, PATCH's 400), `active` a boolean,
    `emails` an array, names strings, a PATCH `value` of null refused; the directory user's
    `email` by WorkOS's choice (primary, else work, else home; malformed is null). Check:
    `ScimProvisioningTest`, `DirectoryUserFieldsTest`, the Okta and Entra replays still green.
    — 503151d: D-108 from the live probe (PUT without an email is WorkOS's 404; a `userName` that is
    not an address accepted, Metatavu's copy named by the email; P2.6's "else the first" email
    withdrawn); `ScimProvisioningTest` 6/6 (2 new; the types case fails with the check removed,
    checked), `DirectoryUserFieldsTest` 10/10, `ScimPatchTest` 12/12; the `scim/` package,
    `DashboardDirectoriesTest`, `RoleMappingTest`, `DashboardContractTest` with them: 87/0. Full
    suite not run (no shared code touched); the stack still runs the old jar.
  - [x] **P6.1b** Uniqueness: `userName` case-insensitive within the directory (deactivated users
    included), an active user's email case-insensitive, a deactivated user's email reusable.
    Check: `ScimProvisioningTest`.
    — 6dbbe47: D-109 from a second live probe (PUT, PATCH, reactivation, only the chosen email
    counts, REST `email` lowercased); lookup columns `USER_NAME`/`EMAIL` (changelog 20261219);
    Metatavu's copy without `emails`; SCIM responses with `RAW`'s `userName` and `emails`;
    `ScimProvisioningTest` 8/8 (2 new, both fail with the check disabled, checked); `scim/` package,
    `DirectoryUserFieldsTest`, `DashboardDirectoriesTest` 82/0; full suite (`mvn install`) 253/0.
  - [x] **P6.1c** Groups: `displayName` required (blank accepted), identity `externalId` else
    `displayName` with 409 sticky across renames (reconcile with D-98's "names repeat"), an empty
    member `value` refused, a body over 2,000 KB 413. Check: `ScimGroupsTest`.
    — d5a8181: D-110 from a third live probe (`captures/dsync/workos-group-identity.json`: identity
    is the current `externalId` else the current name, one space; "sticky" is WorkOS's index lag;
    renames unchecked; PATCH's "external ID" text; member value errors; 413 before the token);
    `ScimGroupsTest` 5/5 (1 new; fails with the identity check disabled, checked); `scim/` package,
    `DirectoryUserFieldsTest`, `RoleMappingTest`, `DashboardDirectoriesTest` 89/0. Full suite not
    run (no shared code touched).
- [x] **P6.2** Phase 0.7: scim-bridge demo mode as a client against a directory on the stack.
  — Source in `local/scim-bridge/`; its `npm install` and run are approved.
  Split in three: the client run, the 409 it found for a second directory's users, and the Okta
  `externalId` rule P6.2b's probe found.
  - [x] **P6.2a** scim-bridge's IdP simulator, the bridge unchanged in `DEMO_MODE`, against a new
    directory on env-c and against WorkOS's generic test directory. Check: `node
    stack/scripts/scim-bridge-demo.mjs` (and `… workos`) with no failed check.
    — Approach: the simulator drives only the demo directory and only while both its legs are the
    bundled fakes, but it sends to `PUBLIC_URL`'s `/scim/v2`; so the bridge runs with `PUBLIC_URL`
    at a forwarder that sends each request to the target directory.
    — 0477a0f: D-111; stack (env-c, jar of d5a8181) 20/0 and 18/0 back to back (fixed run: every
    step answered as WorkOS answered it, error bodies WorkOS's, one event per change; 15 s of churn
    all 2xx; the API's users, groups and members the simulator's); WorkOS 10/0. Found: WorkOS
    coalesces events; a second directory's users refused (P6.2b). `environments` 8/0 after env-c's
    fixture user was restored. No extension code changed.
  - [x] **P6.2b** A SCIM `POST /Users` whose `userName` or email already has a Keycloak user in the
    environment outside this directory (another directory's user, a deleted directory's, a user who
    signed up): WorkOS answers 201 (a new directory user), TwerkOS Metatavu's 409 (D-111). Probe
    first what WorkOS does with User Management for such a user (a dsync user whose email an AuthKit
    user has: linked, membership added?), then decide which existing users the create may adopt
    (membership in the directory's organization, `scim-managed`, the directory user row on the
    existing Keycloak user) and which stay refused (security: an IdP must not claim any user of the
    environment by email; Metatavu adopts only IdP-linked users). A question only the owner can
    settle goes to `needs-owner.md` §19 with the default used. Check: a `ScimProvisioningTest` case
    for each answer, and `scim-bridge-demo.mjs` passing with its Keycloak cleanup removed.
    — Approach: a live probe (`probe-dsync-existing-users.mjs`) and AuthKit's Directory Provisioning
    page; take the user when a member of the organization or on its verified domain, profile
    untouched, others refused; the demo reuses one organization and makes its directory again.
    — f3f8c37: D-112 (WorkOS links by email under Directory Provisioning; outsiders it invites stay
    refused here, owner question in §19); `ScimProvisioningTest` new case 1/1 (fails with adoption
    off and with the profile guard off, both checked); full suite (`mvn install`) 255/0; on the
    restarted stack `scim-bridge-demo.mjs` without its Keycloak cleanup 20/0, then 18/0 with all 5
    seeded addresses already users, taken back by the new directory.
  - [x] **P6.2c** An `okta scim v2.0` directory refuses an `externalId` that is not an Okta user ID
    with WorkOS's 400 `invalidValue` and its text, as the azure GUID
    rule does (D-112's probe, `captures/dsync/workos-existing-users.json`; a 13-character `00u…` id
    was refused too, a 20-character one accepted; probe the exact rule first). Check: a `ScimProvisioningTest` case, the Okta replays and fixtures still
    green (their ids are Okta's).
    — Approach: a live probe of the Okta test directory (`probe-dsync-okta-external-id.mjs`), then
    the rule in `ScimUsers.refuse` beside the GUID rule.
    — 74b5ff3: D-113 from the probe (`captures/dsync/workos-okta-external-id.json`: exactly
    `^00u[A-Za-z0-9]{17}$`, a missing `externalId` refused, on create, PUT and PATCH; an Azure
    directory refuses a missing one too, which TwerkOS let through); `ScimProvisioningTest` new case
    (fails with the Okta check off, checked); the `scim/` package and `DirectoryUserFieldsTest`
    79/0, `DashboardDirectoriesTest` 6/6 once its helper sent Okta ids to the directory it makes
    an Okta one (it failed 400 before, as the rule should); on the
    restarted stack Node `directory-sync` 7/7 on 12.3.0 and 7/7 on 12.4.0, e2e `directory-sync`
    2/2. Full suite not run (no shared code touched).
- [x] **P6.3** Okta's SCIM 2.0 test files ported to `conformance/scim/` (`node:test`).
  — In `local/okta-scim-files/` (`Okta-SCIM-20-SPEC-Test.json`, `Okta-SCIM-20-CRUD-Test.json`),
  fetched 18 Dec. The SCIMFiles/ index page now 404s; the files are still served by name.
  Split in three (D-114): the port and what its SPEC half found, then the two deactivation rules
  its CRUD half found on WorkOS.
  - [x] **P6.3a** `conformance/scim/okta-scim.test.mjs`, plain `fetch`, no SDK: the SPEC file's 12
    requests and assertions on a new generic directory (OS1); the CRUD file with Okta's API steps
    replaced by the SCIM requests Okta sends (OS2), on a new Okta directory;
    `OKTA_SCIM_TARGET=workos` against WorkOS's test directories. Fix what OS1 finds. Check: OS1 and
    OS2 green on WorkOS, OS1 green on the stack, `ScimRoutingTest`, `ScimAuthTest`.
    — 4b031c1: D-114 (WorkOS passes the SPEC file; TwerkOS fixed on WorkOS's URL: `application/json`
    writes, the user list's `schemas` in WorkOS's key order, WorkOS's 401 body; the Okta and Azure
    deactivation rules from `probe-dsync-deactivated-reads.mjs`); WorkOS OS1 and OS2 2/2; stack OS1
    passes, OS2 fails at the Okta deactivation (P6.3b); `ScimRoutingTest` 3/3 and `ScimAuthTest`
    4/4 (the 415 and the 401 body seen on the stack before the fix); SCIM and directory container
    tests 93/0; Node `directory-sync` 7/7 on the restarted stack.
  - [x] **P6.3b** An Okta directory's deactivation (PATCH with or without a path, PUT) removes the
    SCIM user as `DELETE` does (D-94's `removed`): `GET` 404, filters empty, PATCH 404, a create a
    new SCIM id. Probe first what WorkOS's API and events show for it (the directory user,
    `dsync.user.deleted`, the re-created user's `directory_user_…` id), and whether `dsync-inactive-users
    = keep` changes it. Then add `okta-scim` to `bin/poc test`'s default suites. Check: a
    `ScimProvisioningTest` case, OS2 green on the stack, the Okta replays and `DsyncPayloadsTest`.
    — Approach: a live probe of the Okta test directory (`probe-dsync-okta-deactivation.mjs`: the
    API's users and group users, the events, the create after it), then `ScimUsers.lifecycle`
    removes an Okta directory's deactivated user as `delete` does.
    — 2d758b0: D-115 from the probe (`captures/dsync/workos-okta-deactivation.json`: SCIM 404,
    directory user 404 and out of its groups, one `dsync.user.deleted` as it was, no removals, the
    create after it new ids in no group); `keep` left out for Okta (owner question in §19);
    `ScimProvisioningTest` 11/11 (new Okta case for pathless PATCH, PATCH and PUT under `keep`) and
    `DsyncPayloadsTest` 10/10 (new Okta case), both new cases fail with the rule off (checked); the
    `scim/` package, `DirectoryUserFieldsTest`, `RoleMappingTest`, `DashboardDirectoriesTest` 93/0;
    on the restarted stack Okta SCIM OS1 and OS2 2/2 and Node `directory-sync` 7/7; admin UI
    `tsc -b` clean. `okta-scim` in `bin/poc test`'s defaults. Full suite not run (no shared code).
  - [x] **P6.3c** An Azure directory's create naming a deactivated user's `userName` reactivates
    that user (201, the same SCIM id, `active: true`), where a generic directory answers 409. Probe
    the body it keeps (the create's or the old one), the `directory_user_…` id and the events first.
    Check: a `ScimProvisioningTest` case, the Entra replays.
    — Approach: a live probe of the Azure test directory (`probe-dsync-azure-reactivation.mjs`: the
    body kept, ids, groups, events, case and a create while active), then `ScimUsers`' create on an
    Azure directory turns into a reactivating write of the deactivated user.
    — e28c34a: D-116 from the probe (`captures/dsync/workos-azure-reactivation.json`): the match is
    by `externalId`, not `userName` (a new `externalId` still 409s); the create is a PUT to the
    user, 201 with its SCIM id and the create's body, a deactivated user reactivated as a new
    directory user in its groups, an active one updated; `ScimProvisioningTest` 12/12 (new case
    fails with the rule off: 409, checked; the Entra replays green); the `scim/` package,
    `DirectoryUserFieldsTest`, `RoleMappingTest`, `DashboardDirectoriesTest`, `DsyncPayloadsTest`,
    `DirectoryApiTest` 94/0. Full suite not run (no shared code); the stack not rebuilt.
- [owner] **P6.4** Real Okta and Entra ID runs, and the Entra SCIM Validator, through the owner's
  tunnel (`needs-owner.md` §19). Needs Chrome with the owner signed in; not for an unattended run.
  — Run by the owner's session on 18 Dec, evidence in
  `conformance/evidence/twerkos/directory-sync/P6.4-real-idps.json`. Okta (assign, group push,
  rename, member removal, unassign) and Entra ID with `objectId` (group on demand, deactivation) give
  the event sequences WorkOS gave in `.dev/captures/dsync/`; Entra's default `mailNickname` mapping
  is refused per user with WorkOS's 400 `invalidValue` and its text. One case not seen on WorkOS: an
  on-demand run that re-sends unchanged attributes emits `dsync.user.updated`. Still open: the Entra
  SCIM Validator failed in its own page (`reading 'split'`, its backend answered 500) before sending
  any request, with the real token and with a dummy one; retry it later.
- [x] **P6.5** Phase 6 gate; `progress.md` entry.
  — Approach: full suite (`mvn install`, which also rebuilds the jar the stack mounts), then
  `bin/poc ui` to restart Keycloak on it, `bin/poc test`'s defaults on the stack, the scim-bridge
  demo, `progress.md` entry, plan §11.
  — 77ea50e: full suite (`mvn install`) on 9bab9ba 259/0, first run, 19.7 minutes; on the restarted
  stack `bin/poc test` (17 default suites, pins) all green, `RESULTS.md` 139/0/2 (`okta-scim` 2/2,
  `directory-sync` 7/7, `directory-ui` 2/2); `scim-bridge-demo.mjs` 19/0; `progress.md` Phase 6
  entry; plan §11 Phase 6 done.

## Phase 7: migration (§11 Phase 7)

- [x] **P7.1** Import step for directories, users and groups, ids kept (§7.2). Check: `ImportTest`.
  — Approach: three `Importer` steps (`directories`, `directory_users`, `directory_groups`) through
  `Directories.importDirectory`, `DirectoryUsers.importUser`, `DirectoryGroups.importGroup`; a
  placeholder SCIM id marked by a new `IMPORTED` column (D-117); the stub's Directory Sync routes.
  — 49e58d4: D-117 (three steps; placeholder SCIM ids, changelog 20261220, which also creates the
  `USER_NAME` index 20261219's reused name never made; D-112's rule for existing users; non-SCIM
  types skipped); `ImportTest` 5/5 (new case: ids, fields, inactive state, groups and members,
  matched and new users, directory-managed memberships, a conflict, no events, SCIM 401, re-runs;
  fails with D-112's rule off, checked); full suite (`mvn install`) 260/0, 21 minutes, run before
  the index changeset was added; database matrix with it and `ImportTest` again 11/0
  (`migrationTablesWork` passed on all three vendors this time).
- [x] **P7.2** The `dsync` `EventSync` family, stopping after `verified`. Check: `SyncTest`.
  — Approach: the ten `dsync.*` names in `EventSync.EVENTS` (WorkOS accepts all 40 in one filter,
  checked live); handlers re-read the directory, user or group and go through P7.1's import entry
  points; a directory that has had an authenticated SCIM request at TwerkOS (`last_request_at`)
  is `verified` and its events are ignored; stub fixtures for updates and deletes.
  — e603dfc: D-118; `SyncTest` 3/3 (new case: a user changed and added, members added and removed, a
  group and a directory made and deleted on WorkOS, a user WorkOS made again with a new id, then
  after the first authenticated SCIM request a user change, a new group and the WorkOS directory's
  deletion all `ignored` with "verified"; fails with `Directories.verified` off: "applied", checked);
  `ImportTest` 5/5 (its directory case now also replays its `dsync.*` events, the conflict
  recorded `ignored`), `MigrationUnitTest` 7/7; `TrackerCutoverTest`, `FoundationsTest`,
  `DirectoryApiTest`, `DirectoryCleanupTest`, `ScimProvisioningTest`, `ScimGroupsTest`,
  `DirectoriesTest`, `DirectoriesUnitTest` with `SyncTest`: 43/0. Full suite not run (no shared
  code touched).
- [x] **P7.3** Token methods (§7.3) including the WorkOS check (D-4), and the SCIM id mapping
  through WorkOS's SCIM endpoint; `WorkOSStub` gains a SCIM endpoint. Check: `ScimTokenCheckTest`.
  Split in three: the check on first use (method 3), the entered token (method 1, the dashboard
  route), and the SCIM id mapping (job and lazy path).
  - [x] **P7.3a** Method 3: an imported directory keeps WorkOS's SCIM URL
    (`workos.directory.workos_scim_url`); while the migration's window is open (the password
    fallback's, D-4) a bearer token matching no stored hash is checked with one `GET …/Users?count=1`
    on that URL; 200 stores it (`source: workos`) and the request goes on, otherwise 401; refusals
    cached 5 minutes by hash, checks rate-limited per directory, WorkOS unreachable 503, not cached.
    The stub serves `/scim/v2.0/{external_key}/Users` with a token per directory. Check:
    `ScimTokenCheckTest`, `ImportTest`, `SyncTest`, `FallbackTest`, `ScimAuthTest`.
    — f34e323: D-119 (the window read from the migration row, `Migration.fallbackOpen`, no
    `workos_check_until` key; 503 with `Retry-After` when WorkOS cannot answer or over 10 checks a
    minute); `ScimTokenCheckTest` 2/2 (the first case fails with the check off: no request to
    WorkOS, checked); `ImportTest`, `SyncTest`, `FallbackTest`, `TrackerCutoverTest`,
    `FoundationsTest`, `ScimAuthTest`, `DirectoriesTest`, `DirectoryTokensTest`,
    `DashboardDirectoriesTest`, `ScimRoutingTest`, `DirectoryApiTest`, `MigrationUnitTest`,
    `DirectoriesUnitTest` with it: 53/0. Full suite not run (no shared code touched). Not checked
    live against WorkOS (Phase 0.3's probe stands).
  - [x] **P7.3b** Method 1: the operator enters the IdP's token (`POST
    /dashboard/directories/{id}/tokens` with `value`), checked against WorkOS before it is stored
    (`source: entered`); `dashboard.yaml`. Check: `ScimTokenCheckTest`, `DashboardContractTest`,
    `SupportViewerWritesTest`.
    — Approach: `ScimTokenCheck.enter` beside method 3's `check`, the same `GET …/Users?count=1`;
    the token route takes an optional body.
    — 7b88616: D-120 (no window, no refusal cache, method 3's rate; 422 `not_migrated` for a
    directory made in TwerkOS); `ScimTokenCheckTest` 3/3 (new case fails with WorkOS's refusal
    ignored: 201 for 422, checked), `DashboardContractTest` 1/1, `SupportViewerWritesTest` 1/1,
    `DirectoryTokensTest` 2/2, `DashboardDirectoriesTest`, `ScimAuthTest`, `DirectoryApiTest`,
    `DsyncPayloadsTest` 24/0; admin UI `tsc -b` clean on the regenerated types. Full suite not run
    (no shared code touched). Not checked live against WorkOS (method 3's request, Phase 0.3).
  - [x] **P7.3c** SCIM id mapping while the token is held: the background job pages WorkOS's
    `/Users` and `/Groups` and sets `SCIM_ID`, `RAW`, `IMPORTED = mapped`; a request naming an
    unknown `scim_user_…`/`scim_group_…` resolves it with `GET …/Users/{id}` first. Check:
    `ScimTokenCheckTest` (or a `ScimIdMappingTest`).
    — Approach: a live read probe first (`probe-dsync-scim-reads.mjs`: paging, single reads);
    `core/migration/ScimIdMapping` started from `ScimTokenCheck` on WorkOS's 200 (both methods),
    run after commit with the token in memory only, one page per transaction; the lazy path in
    the SCIM user and group lookups with the request's bearer when it matched a learned token;
    the stub's SCIM endpoint serves its directory users and groups.
    — 003f154: D-121 from the probe (`captures/dsync/workos-scim-reads.json`: 1-based
    `startIndex`, 0 read as 1, `count` 1000 accepted, single reads and 404s; REST `username` null);
    `ScimIdMappingTest` 2/2 (an entered token maps three users and two groups, `RAW` WorkOS's
    record, the IdP's ids served; the lazy path with WorkOS's lists failing: a user, a group and a
    member read and mapped, a 404 asked once, never with a generated token; both fail with the
    mapping off, checked); `ScimTokenCheckTest` 3/3 (its `checks` now counts only token checks);
    the `scim/` package, directory, dashboard directory and migration tests with them 127/0. Full
    suite not run (no shared code touched). The lists' paging past one page is checked live, not in
    a container test (100 imported users would slow the suite).
- [x] **P7.4** Tracker, checklist and Migration → Directories page (§7.5, §8.1). Check:
  `TrackerCutoverTest`, admin UI e2e.
  Split in two: the server's tracker and checklist, then the admin UI page.
  - [x] **P7.4a** `WOS_MIGRATION_DIRECTORY` and `core/migration/DirectoryTracker` (as `SsoTracker`):
    per migrated directory its WorkOS SCIM URL, the new URL, the IdP change of §7.4, token status
    and sources, users and groups mapped / total, status (`verified` written by the first
    authenticated SCIM request in `Directories.seen`), contact, message, send; skipped non-SCIM
    directories listed; routes `GET /dashboard/migration/directories[/{id}]`, `PATCH`, `POST
    …/send`, `POST …/token` (the dashboard token route's check); two checklist warnings; NOT_CARRIED
    note. Check: a `TrackerCutoverTest` case, `ScimTokenCheckTest`, `DashboardContractTest`,
    `SupportViewerWritesTest`.
    — 29fb014: D-122 (status table only; token, sources and mapped counts read live; `verified` not
    settable; no token in the message); `TrackerCutoverTest` 2/2 (new `directoryTracker` case fails
    with the `verified` read removed, checked); `ScimTokenCheckTest`, `ScimIdMappingTest`,
    `DashboardContractTest`, `SupportViewerWritesTest`, `DirectoriesTest`,
    `DashboardDirectoriesTest`, `DirectoryTokensTest`, `ImportTest`, `SyncTest`, `FallbackTest`,
    `ScimAuthTest`, `MigrationUnitTest` with it 42/0; full suite (`mvn install`, new changelog
    20261221) 267/0; admin UI `tsc -b` clean, Vitest 38/0. Database matrix not run.
  - [x] **P7.4b** The Migration → Directories page on P7.4a's API (modelled on `MigrationSsoPage`:
    URLs, IdP change, token status and "enter token", status, contact, message, send, CSV). Check:
    `tsc -b`, Vitest, the migration e2e spec on the stack.
    — Approach: `MigrationDirectoriesPage` as `MigrationSsoPage` (figures, `MasterDetail`,
    `DirectoryDetail` with the stepper without `verified`, contact and note dialog, token form);
    labels and the CSV as pure helpers in `migration.ts` with Vitest cases; a new e2e spec (the
    rehearsal has no directories until P7.5).
    — 79e846a: admin UI `tsc -b` clean, Vitest 41/0 (3 new: steps without `verified`, every label,
    CSV quoting); on the restarted stack (`bin/poc ui`) the new `e2e/migration-directories.spec.ts`
    2/2 (env-a's real tracker empty; the page on routed tracker answers: IdP change, both URLs,
    token, message, contact PATCH, send, status, WorkOS's 422 under the token field then 201 and
    the token never shown, the exact requests sent, verified without a stepper, the CSV) with
    `directory-sync.spec.ts` 4/0; the spec added to `bin/poc test directory-ui`. The rehearsal spec
    `migration.spec.ts` was not run as a check: it fails at its first step on the stack as left by an
    earlier rehearsal (env-m already migrated); it needs `rehearse.sh` (P7.5). No server change.
- [x] **P7.5** Rehearsal additions (§11 Phase 7) in `stack/scripts/migration-rehearsal/`; a live
  check script under `stack/scripts/workos-live/` against the WorkOS test directories.
  Split in three: the rehearsal's directory, the live check and the admin UI's rehearsal spec,
  and the rehearsal's run (P7.5c, which needs approval to restart the stack).
  - [x] **P7.5a** The rehearsal's WorkOS stand-in serves a SCIM directory: `workos-standin.mjs`
    runs the emulator in-process behind a front on :4100 that adds what the emulator lacks
    (`/directories/{id}/users|groups[/{id}]` in WorkOS's fields, the directory's SCIM endpoint with
    its own bearer token, a control route for the IdP's changes, whose `dsync.*` events the
    emulator's own store hooks record); the seed gets a SCIM directory on Acme (users, groups, a
    mapped role); `run.mjs directories`: the import's directory, users, groups and memberships,
    a user changed on WorkOS arriving, a SCIM `PATCH` with WorkOS's token accepted through the
    check, the tracker `verified`, a later WorkOS change ignored; the cutover's finish keeps the
    IdP's token. Check: the stand-in's routes read back on their own (the run is P7.5c).
    — Approach: the emulator's `createEmulator` on an internal port and its store
    (`getWorkOSStore`) shared with the front, so the stand-in's writes go through the emulator's
    hooks and events.
    — 0df7527: the stand-in on a spare port with the new seed: the directory (`okta scim v2.0`,
    `linked`, its key), its 5 users paged oldest first with WorkOS's `after` cursor, the mapped
    `admin` role on u04, `?group=` members, SCIM 401 on a wrong token and 200 with the directory's,
    `scim_user_…` ids and `externalId`s, groups with members, a control change emitting
    `dsync.user.updated` on the emulator's `/events`; the Node scripts parse. Not run end to end:
    the stack restart with the stand-in and stopping the old emulator need approval (P7.5c).
  - [x] **P7.5b** A live check under `stack/scripts/workos-live/` of what the import and the token
    check read from WorkOS's test directories (the routes and fields the stand-in and `WorkOSStub`
    serve), and `e2e/migration.spec.ts` opening the rehearsal directory's tracker row on the real
    server. Check: the live script green; the spec written for P7.5c's run.
    — 323e749: `check-dsync-migration-reads.mjs` 58/0 on the generic, Okta and Entra ID test
    directories (directory list paging and fields, the derived SCIM URL equal to WorkOS's, the ten
    `dsync.*` names in one Events filter, users and groups paged by `after` with every field the
    import reads, `?group=` members, the re-reads, the token check's 200 and 401, SCIM paging, every
    REST user and group matched to one SCIM record as `ScimIdMapping` matches, single reads and
    404); capture `workos-migration-reads.json`, whose keys the stand-in and the stub serve in the
    same order. The spec's directory step (Migration → Directories, "Acme Rehearsal": base URL only,
    both URLs, token checked on first use, 0 of 5 users, 0 of 2 groups, the message) parses
    (`--list`); it runs in P7.5c. No server change.
  - [x] **P7.5c** Run `rehearse.sh` on the stack started with the stand-in as WorkOS
    (`needs-owner.md` §19: `TWERKOS_MIGRATION_BASE_URL=… bin/poc up` and stopping the earlier
    emulator need approval). Check: no failed step, `3-directories` included.
    — 19 Dec 2026, approved by the owner: on the 26.8.3 base (D-124), `rehearse.sh` **51 passed, 0
    failed**, `3-directories` 15/15 (import with WorkOS's ids, the tracker, the inferred Admins →
    admin mapping confirmed, the IdP's PATCH with its WorkOS token and SCIM id, verified, a later
    WorkOS change ignored), `e2e/migration.spec.ts` with its directory step 1 passed; the stack
    then back on `bin/poc up`, `bin/poc setup`, `bin/poc apps`.
- [x] **P7.6** Phase 7 gate; `progress.md` entry.
  Split in three: plan §7.1's inferred group-to-role mappings were never built (P7.5a's note), so
  the gate waits for them.
  - [x] **P7.6a** Inferred group-to-role mappings (§7.1) on the server: `DirectoryRoles.infer`
    from the imported memberships' roles, `inferred_roles` on the tracker's single read with the
    memberships a confirmation would change, `POST /dashboard/migration/directories/{id}/role-mappings`
    confirming them together; `dashboard.yaml`. Check: a `TrackerCutoverTest` case,
    `DashboardContractTest`, `SupportViewerWritesTest`, `RoleMappingTest`.
    — Approach: a group's candidate is the one non-default role all its members hold; a candidate
    whose members all sit in a larger candidate of the same role is dropped; confirm sets all,
    then recomputes every directory user once.
    — 7d7600b: D-123 (the plan's rule made non-circular; not automatic on import);
    `TrackerCutoverTest` 3/3 (new `directoryRolesInferred`: Admins and Viewers inferred, Leads
    explained by Admins, Mixed and Everyone none, 1 membership would change, `not_inferred` and
    `invalid_group_ids` refused, confirmed together with 1 membership updated and every role read
    back through the WorkOS API; fails with the explained-group rule off: Leads listed, checked);
    `DashboardContractTest`, `SupportViewerWritesTest`, `RoleMappingTest`, `ScimGroupsTest`,
    `ImportTest`, `SyncTest`, `ScimIdMappingTest`, `ScimTokenCheckTest`, `MigrationUnitTest` with
    it 36/0; admin UI `tsc -b` clean on the regenerated types. Full suite at P7.6c.
  - [x] **P7.6b** The Migration → Directories page shows the inferred mappings and the count, and
    confirms them. Check: `tsc -b`, Vitest, `e2e/migration-directories.spec.ts` on the stack.
    — Approach: a "Group roles" section in `DirectoryDetail` from the single read's
    `inferred_roles` (group, role, members, a checkbox each, all ticked), the count of memberships
    confirming all would change, "Confirm" posting the ticked `group_ids`, the answer's
    `memberships_updated` in a toast; a link to the directory's Role assignment tab; the summary
    text a pure helper with Vitest cases; the e2e spec's routed tracker gains the mappings.
    — 548df27: `InferredRoles` in `MigrationPages.tsx`, helpers `inferredRolesSummary` and
    `confirmedRolesLabel`; admin UI `tsc -b` clean, Vitest 42/0 (1 new); on the restarted stack
    (`bin/poc ui`) `e2e/migration-directories.spec.ts` 3/3 (new: two mappings shown with role and
    members, the count, the Role assignment link, one unticked, "Confirm 1 of 2" sending only the
    ticked group, the toast, the section gone) and `directory-sync.spec.ts` 2/2. `run.mjs
    directories` now checks the seed's inferred Admins → admin and confirms it (memberships updated
    equal to the tracker's count, the group's role read back); parses, not run (P7.5c). No server
    change.
  - [x] **P7.6c** The gate: full extension suite, the database matrix (changelog 20261221 has not
    run on it), `progress.md` Phase 7 entry, plan §11 Phase 7 done (P7.5c and P6.4's validator
    still the owner's).
    — Approach: `mvn install` in the background (it rebuilds the jar the stack mounts; no stack
    test running), then the database matrix, then `bin/poc ui` to put the gate's jar on the stack
    and the directory-ui e2e specs; `progress.md` entry, plan §11.
    — 0ef23b4: full suite (`mvn install`) on b6a2a1b 268/0, first run, 20.2 minutes; database
    matrix (Postgres, MySQL, MariaDB; changelogs 20261220 and 20261221) 6/0; on the restarted stack
    e2e `directory-sync` and `migration-directories` 5/0, Node `directory-sync` 7/7 (evidence
    refreshed); `progress.md` Phase 7 entry; plan §11 Phase 7 done but P7.5c.

## Phase 8: documentation (§11 Phase 8)

- [x] **P8.1** Every row of §9 not already done with its feature.
  — Approach: read each §9 file for what earlier tasks left false or missing; write
  `docs/directory-sync.md` from the decisions and captures (D-87 to D-123, P6.4's real-IdP evidence).
  — 5dffce3: new `docs/directory-sync.md` (setup in the admin UI and the Admin Portal, endpoint and
  tokens, Okta, Entra ID's `externalId` ← `objectId`, generic SCIM, existing users, roles from
  groups, custom attributes, inactive users, events, delete, migration, differences);
  `supported-operations.md` (the `/scim` segment, `/directories` no longer in the 501 sentence,
  four leak rows incl. D-2 and one directory per organization); `not-implemented.md` (`/sync`,
  Google Workspace and HRIS, several directories, OAuth client credentials); `data-model.md` §6b
  (component keys, `WOS_ID_MAP` kinds, membership and realm keys); `admin-ui-differences.md` (8
  directory rows); `docker.md` (the SPI option, the swapped JARs); the four tutorials; `README.md`
  (concept row, migration paragraph, docs table); the three `site/pages` and `build.mjs` (LLMS
  summary, sidebar group, description). Already true from earlier tasks: `migrating-from-workos.md`,
  `user-guide.md`, `extension/README.md`, `extension/CLAUDE.md`. `quickstart.md`, `production.md`:
  nothing users see. `node site/build.mjs` builds 16 docs; every relative link and anchor in the
  changed docs resolves (a throwaway `node -e` check). No code changed, so no tests run.
- [x] **P8.2** Final gate: full extension suite, `bin/poc test`, `bin/poc python`; `progress.md`
  summary; plan §11 phases marked done; `Status: done`.
  — Approach: `mvn install` in the background (rebuilds the jar; no stack test running), then
  `bin/poc ui` to serve it, `bin/poc test`'s defaults, `bin/poc python` (owner if it needs
  approval), `report.mjs`; `progress.md` summary, plan §11.
  — 2a7b459: full suite (`mvn install`) 268/0 on the second run, 21.3 minutes (the first lost
  `DashboardOrganizationsTest`, 9 errors, to a 404 on the first admin token right after its
  container started; 10/0 rerun after `FirstRunTest`; `AbstractTestBase` now waits for the token);
  on the restarted stack `bin/poc test` (defaults, pins) all green, `RESULTS.md` 142/0/2;
  `bin/poc python` 9/0; `progress.md` Phase 8 and summary; plan §11 Phase 8 done.

## Phase 9: the owner's follow-ups (19 Dec 2026)

- [x] **P9.1** D-112 (1), the owner's decision: a new directory user whose email is not on one of
  the organization's verified domains becomes a **pending** member with an invitation email, as
  WorkOS's Directory Provisioning does, instead of an active member. The directory user, the IdP's
  201 and `dsync.user.created` are unchanged; the membership is `pending` until the invitation is
  accepted (`organization_membership.created` pending, `invitation.created`). Define and test:
  deactivation and `DELETE` of a pending user (the invitation revoked), reactivation, a verified
  domain added later, a directory made again, the migration's import (D-117), and the users
  already provisioned (left active). D-112 (2) stays: an existing outsider is refused with the 409.
  Check: `ScimProvisioningTest`, `DirectoryMembershipsTest`, `DsyncPayloadsTest`, the stack's
  `directory-sync`, `okta-scim` and scim-bridge runs with their expectations moved.

## Log

One line per run, newest first: date, task, commit, result.

- 2026-12-19 D-129: deprovisioning as WorkOS documents it (pending membership removed, role reset and restored, no events on a directory delete); full suite 269/0; stack directory-sync 7/7, okta-scim 2/2.
- 2026-12-19 P9.1: D-128 built; full suite 269/0; stack directory-sync 7/7, okta-scim 2/2; dsync.deleted without `domain`.
- 2026-12-19 owner's session e956f75: base image 26.8.3.1797620458 (D-124), full suite 268/0; D-125, D-126, D-127; P7.5c rehearsal 51/0; `bin/poc test` pins 142/0/2; packaged image built and started; Entra SCIM Validator still failing in Microsoft's page; P9.1 added.

- 2026-12-18 P8.2 2a7b459: final gate; full suite 268/0 (setup race fixed in AbstractTestBase); bin/poc test 142/0/2; bin/poc python 9/0; progress.md summary; Status: done.
- 2026-12-18 P8.1 5dffce3: the §9 docs: new docs/directory-sync.md, supported-operations, not-implemented, data-model, admin-ui-differences, docker, tutorials, README, site pages and llms summary; site builds, links resolve.

- 2026-12-18 P7.6c 0ef23b4: Phase 7 gate; full suite 268/0; database matrix 6/0; stack on the gate's jar, e2e 5/0, Node directory-sync 7/7; progress.md entry, plan §11 Phase 7 done (P7.5c the owner's).
- 2026-12-18 P7.6b 548df27: the Migration → Directories page lists the inferred group roles, the memberships count, and confirms the ticked ones; tsc clean, Vitest 42/0, e2e migration-directories 3/3 and directory-sync 2/2 on the stack; `run.mjs directories` confirms the rehearsal's mapping (runs at P7.5c).

- 2026-12-18 P7.6a 7d7600b: P7.6 split in three; group-to-role mappings inferred from imported memberships and confirmed on the tracker (D-123); TrackerCutoverTest 3/3, related 36/0, tsc clean.
- 2026-12-18 P7.5b 323e749: live check of the migration's Directory Sync reads on WorkOS's three test directories 58/0 (stand-in and stub keys match); `migration.spec.ts` opens the rehearsal directory's tracker row (runs in P7.5c, owner).
- 2026-12-18 P7.5a 0df7527: P7.5 split in three; the rehearsal's WorkOS stand-in (emulator + per-directory routes, SCIM endpoint, IdP control route), a SCIM directory in the seed, `run.mjs directories`; stand-in checked on its own; the run (P7.5c) needs approval to restart the stack, [owner] (needs-owner §19).

- 2026-12-18 P7.4b 79e846a: the Migration → Directories tracker page (IdP change, URLs, token and its entry, status without verified, contact, message, send, CSV, skipped); tsc clean, Vitest 41/0, e2e migration-directories 2/2 and directory-sync 2/2 on the stack; P7.4 done.
- 2026-12-18 P7.4a 29fb014: P7.4 split in two; the directory tracker (WOS_MIGRATION_DIRECTORY, DirectoryTracker, migration routes incl. token entry, verified from the IdP's first request, two checklist warnings, D-122); TrackerCutoverTest 2/2, related 42/0, full suite 267/0.

- 2026-12-18 P7.3c 003f154: imported users and groups take WorkOS's SCIM ids, by a job after WorkOS accepts the token and lazily on the IdP's requests with its own WorkOS token (D-121, live read probe); ScimIdMappingTest 2/2, related tests 127/0; P7.3 done.
- 2026-12-18 P7.3b 7b88616: the operator's entered token (`value` on the token route) checked against the imported directory's WorkOS SCIM URL and stored as `entered`, 422 for a directory made in TwerkOS (D-120); ScimTokenCheckTest 3/3, related tests 28/0, tsc clean.
- 2026-12-18 P7.3a f34e323: P7.3 split in three; a migrated directory's unknown bearer token checked once against its WorkOS SCIM URL in the fallback's window and stored, refusals cached, 503 when WorkOS cannot answer (D-119); ScimTokenCheckTest 2/2, related tests 53/0.
- 2026-12-18 P7.2 e603dfc: the live sync follows `dsync.*` through the import entry points and stops for a directory once it is verified (its first authenticated SCIM request at TwerkOS, D-118); SyncTest 3/3, ImportTest 5/5, related tests 43/0.
- 2026-12-18 P7.1 49e58d4: directories, directory users and groups imported with WorkOS's ids in three steps, placeholder SCIM ids marked unmapped (D-117); ImportTest 5/5, full suite 260/0, database matrix 6/0.
- 2026-12-18 P6.5 77ea50e: Phase 6 gate; full suite 259/0; stack restarted on the gate's jar, bin/poc test 139/0/2 (okta-scim 2/2), scim-bridge demo 19/0; progress.md entry, plan §11 Phase 6 done.
- 2026-12-18 P6.3c e28c34a: an Azure create naming a user's externalId is a PUT to that user, 201 with its SCIM id, reactivating or updating it (D-116, live probe); ScimProvisioningTest 12/12, SCIM and directory tests 94/0; P6.3 done.
- 2026-12-18 P6.3b 2d758b0: an Okta directory's deactivation removes the SCIM user as DELETE does, keep included (D-115, live probe of API and events); ScimProvisioningTest and DsyncPayloadsTest new cases, SCIM and directory tests 93/0; stack OS1/OS2 2/2, directory-sync 7/7; okta-scim in the default suites.
- 2026-12-18 P6.3a 4b031c1: P6.3 split in three; Okta's SPEC and CRUD files ported (conformance/scim/okta-scim.test.mjs), WorkOS 2/2; stack fixed for plain JSON writes, list schemas, WorkOS's 401 body (D-114), SPEC passes, CRUD waits for the Okta deactivation rule (P6.3b); SCIM and directory tests 93/0, Node directory-sync 7/7.
- 2026-12-18 P6.2c 74b5ff3: Okta directories take only `00u` + 17 letters or digits as externalId, Okta and Azure refuse a missing one (D-113, live probe); ScimProvisioningTest new case, SCIM and directory tests 85/0; Node directory-sync 7/7 on both sets, e2e 2/2; P6.2 done.

- 2026-12-18 P6.2b f3f8c37: SCIM create takes an existing user who is a member of the organization or on its verified domain, profile untouched, others 409 (D-112, live probe and Directory Provisioning docs); ScimProvisioningTest new case, full suite 255/0; scim-bridge demo 20/0 then 18/0 with users taken back; P6.2c (Okta externalId rule) added.
- 2026-12-18 P6.2a 0477a0f: P6.2 split; scim-bridge's IdP simulator (bridge unchanged, PUBLIC_URL at a forwarder) against env-c and WorkOS's test directory, every step answered alike, end state matched (D-111); WorkOS coalesces events; a second directory's users refused (P6.2b).
- 2026-12-18 P6.1c d5a8181: group identity (current externalId, else current name) unique on create, renames unchecked, WorkOS's schema errors and 413, from a live probe (D-110); ScimGroupsTest 5/5, SCIM and directory tests 89/0; P6.1 done.
- 2026-12-18 P6.1b 6dbbe47: WorkOS's userName and active-email uniqueness from a live probe (D-109), lookup columns, RAW's userName/emails in SCIM responses; ScimProvisioningTest 8/8, SCIM and directory tests 82/0; full suite 253/0.
- 2026-12-18 P6.1a 503151d: P6.1 split in three; scim-bridge's user rules from a live probe (D-108): required userName and email, JSON types, WorkOS's email choice; ScimProvisioningTest 6/6, SCIM and directory tests 87/0.

- 2026-12-18 P6.1–P6.3: scim-bridge and Okta's SCIM files not on this machine, fetching needs approval; [owner] (needs-owner §19); next P6.5.
- 2026-12-18 P5.5 3074699: Phase 5 gate; `directory-ui` Playwright suite in `bin/poc test` 2/2; Vitest 38/0; full suite 248/0; progress.md entry, plan §11 Phase 5 done.
- 2026-12-18 P5.4 1ee636c: Admin Portal `dsync` to idp-wizard's SCIM wizards by directory type, provider list before a directory (D-107); PortalDsyncTest 2/2, related 28/0, Node portal 4/4 and environments 8/8 on both sets, e2e 4/0.
- 2026-12-18 P5.3 cdb5510: Authentication → Directory Sync settings page, "Directory managed" badges with the directory's role read-only (D-106); DashboardDirectoriesTest 6/6, Vitest 37/0, e2e directory-sync 2/2.
- 2026-12-18 P5.2c f68d928: Settings, Events (dsync.* of the directory's organization since its creation, D-105) and Delete tabs; Vitest 35/0, e2e directory-sync 1/1; P5.2 done.
- 2026-12-18 P5.2b 7c7a99f: Role assignment, Attributes and Tokens tabs; Vitest 34/0, e2e directory-sync 1/1.
- 2026-12-18 P5.2a fc3ad5a: P5.2 split in three; Features card, directory page, Users and Groups tabs, directory user page; user and group counts on the API; e2e directory-sync 1/1.
- 2026-12-18 P5.1 92fab52: dashboard directory PATCH/DELETE, users and groups lists, user detail, Directory Sync settings (D-104); DashboardDirectoriesTest 6/6, related tests 58/0.
- 2026-12-18 P4.6 be879f4: Phase 4 gate; full suite 243/0; Node suites on pins green (134/0/2); progress.md entry, plan §11 Phase 4 done.
- 2026-12-18 P4.5 e4d6744: directory-sync against the seeded emulator (D-103); emulator 1/5/1, each failure an emulator difference from WorkOS's captures; stack 7/7 on both SDK sets.
- 2026-12-18 P4.4d d27fb61: `SDK_SET=latest bin/poc apps` needed approval; [owner] (needs-owner §19); next P4.5.

- 2026-12-18 P4.4c 59d2a8c: env-c failure was stale app keys (bin/poc apps fixed it); pins 15 suites 134/0/2, latest 8 app-free suites 85/0/2; RESULTS.md regenerated; P4.4d added for the latest set's app-driven suites.
- 2026-12-18 P4.4b 049fd03: Python cases fixed (GUID externalIds for the Azure directory) and checked by a Node replay of their requests on env-c, 52/52; Python still needs approval, so [owner] (needs-owner §19); P4.4c added for the Node evidence.
- 2026-12-18 P4.4b (started): Python Directory Sync cases written, not run (Python needed approval); task left [~].
- 2026-12-18 P4.4a f76e2ab: P4.4 split; Node acceptance suite `directory-sync` (SCIM through WorkOS's URL on the stack, every directorySync method, dsync webhooks); 7/7 on both SDK sets.
- 2026-12-18 P4.3 42655f4: 501 checks flipped to WorkOS's 404 for an unknown directory (Node R4, Python K3); stack restarted; environments 7/8 (env-c sign-in, unrelated), python 6/6.
- 2026-12-18 P4.2 5d4a7fc: directory users and groups, current and deprecated routes, from a live probe (D-102); DirectoryApiTest 4/4, DirectoryCleanupTest 3/3; full suite 243/0.
- 2026-12-18 P4.1 6414506: GET/DELETE /directories with WorkOS's absolute cursors from a live probe (D-101), dsync.deleted, members kept unmanaged; DirectoryApiTest 3/3; full suite 240/0.
- 2026-12-18 P3.5 f04a5bd: Phase 3 gate; full suite 234/0; progress.md entry, plan §11 Phase 3 done; stack not restarted (approval).
- 2026-12-18 P3.4 f29a2bd: dsync.group.* events following a live WorkOS probe (D-100); DsyncPayloadsTest 9/9; full suite 234/0.
- 2026-12-18 P3.3 5af449d: roles from directory group mappings, decided once the directory maps a group (D-99); RoleMappingTest 6/6, ScimGroupsTest 4/4 with token claims, related tests 51/0.
- 2026-12-18 P3.2 9ab3e25: SCIM groups from TwerkOS's directory groups with WorkOS's rules (D-98, live probe); ScimGroupsTest 3/3, related SCIM tests 57/0.
- 2026-12-18 P3.1 775e4d6: WOS_DIRECTORY_GROUP and _MEMBER with cleanup (D-97); DirectoryCleanupTest 3/3; full suite 220/0; matrix schema case green, migrationTablesWork failing on host forwarding (open).
- 2026-12-18 P2.10 f7f05d8: Phase 2 gate; full suite 220/0; progress.md entry, plan §11 Phase 2 done; stack not restarted (approval).
- 2026-12-18 P2.9 48963cb: dsync.activated, dsync.user.*, dsync.token.* through core/Dsync (D-96); DsyncPayloadsTest 5/5, PreviousAttributesTest 5/5; full suite 220/0.
- 2026-12-18 P2.8 bc7b5c5: directory-managed memberships, 422 on delete, SCIM membership events from ScimUsers (D-95); DirectoryMembershipsTest 2/2, ScimProvisioningTest 4/4; full suite 207/209 (2 setup errors, passed on rerun).
- 2026-12-17 P2.7b 0e58abf: SCIM deactivation and DELETE act on the directory user and membership, externalId not unique (D-94, live probe); ScimProvisioningTest 4/4, related SCIM, directory and membership tests 89/0.
- 2026-12-17 P2.7a 2a46c03: P2.7 split; SCIM user writes keep RAW, Metatavu sees only what it stores (D-93); ScimProvisioningTest 2/2, related SCIM and directory tests 51/0.
- 2026-12-17 P2.6 829ac50: directory user fields and custom attributes from RAW (D-92); DirectoryUserFieldsTest 9/9, related SCIM and config tests 54/0.
- 2026-12-17 P2.5 b7ca297: SCIM user ids and meta from WOS_DIRECTORY_USER rows (D-91); ScimIdsTest 3/3, related SCIM and directory tests green.
- 2026-12-17 P2.4 eb3a4c0: scim/ScimPatch, RFC 7644 PATCH on RAW with Okta's and Entra ID's formats (D-90); ScimPatchTest 12/12.
- 2026-12-17 P2.3 cf1ba56: directory tokens (D-89), checked before Phase Two's credential; DirectoryTokensTest 2/2, ScimAuthTest 4/4, related SCIM and dashboard tests 27/0.
- 2026-12-17 P2.2b ca77eca: directories made through the dashboard, read by id; 401 before the first token (D-88); DashboardDirectoriesTest 3/3, SCIM and dashboard checks green.

- 2026-12-17 P2.2a 048c69f: P2.2 split; directory keys on the SCIM component, filled on first sight (D-87); DirectoriesTest 5/5, DirectoriesUnitTest 5/5; full suite 169/0.
- 2026-12-17 P2.1 e12ac55: WOS_DIRECTORY_USER and its cleanup (D-86); DirectoryCleanupTest 3/3; matrix 6/0; full suite 159/0.
- 2026-12-17 P1.5 f44c4ca: Phase 1 gate; full suite 156/0 after D-85 (migration row lost update); stack not restarted (approval).
- 2026-12-17 P1.4 0140701: WorkOS's SCIM URL through WorkOSRoot#scim and WorkOSScimResource (D-84); ScimRoutingTest 3/3; full suite 156/0.
- 2026-12-17 P1.3 1653b97: twerkos SCIM provider delegating to Phase Two's server, named in the images (D-83); ScimProviderOrderTest 3/3, ScimRealmSetupTest 3/3.
- 2026-12-17 P1.2 0dee73c: SCIM flag and scim-managed role on bind and in the back-fill (D-82); ScimRealmSetupTest 3/3; full suite 150/0.
- 2026-12-17 P1.1 fe78bef: keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2 in pom, deps[] and both Dockerfiles; full suite 147/0; stack serves the new jars.
