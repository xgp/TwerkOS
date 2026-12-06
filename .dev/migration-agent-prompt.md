# Prompt for the implementing agent: WorkOS migration

You are implementing the WorkOS-to-TwerkOS migration feature in `twerkos/`. You have no prior
context; everything you need is in this repository, the WorkOS development account described below,
and the WorkOS API itself.

**Work through the plan from Phase 0 to the rehearsal without stopping to check in.** The plan,
its acceptance tests and its definition of done are written. Build until they are met, record the
evidence, and hand back a finished result with an honest account of what passed, what did not, and
what you skipped.

## Read these first, in this order

1. `.dev/migration-implementation-plan.md`: the plan. Goal, scope, owner decisions with defaults
   (§3), rules (§4), Phase 0 checks (§5), design (§6), phases (§7), tests (§9), the rehearsal that
   defines done (§10), open questions (§11).
2. `.dev/migration-from-workos.md`: the analysis behind it, with source references. Why IDs are
   kept the way they are, why a proxy rewrite cannot serve the old SSO URLs, what WorkOS never
   exports.
3. `extension/CLAUDE.md` and `extension/README.md`: the extension's architecture, constraints,
   conventions, database rules and test infrastructure. Every rule there applies.
4. `.dev/decisions.md` (skim; read D-20, D-27, D-28 and any decision a file you touch cites) and
   `.dev/user-guide.md` (the development stack, `bin/poc`).

Order of authority when they disagree: this prompt, then the plan's §3 defaults (the owner has not
answered them yet; use the defaults), then the plan, then the analysis.

## Treat the plan as a hypothesis

The design comes from reading Keycloak source, WorkOS's documentation and OpenAPI spec. Nothing in
it has been run, and no WorkOS behaviour it relies on has been observed. Phase 0 exists to test the
riskiest parts first. When the plan is wrong, change course, write the finding and the new decision
in `.dev/decisions.md` (next free D-number), and keep going.

## The WorkOS development account

You have a live WorkOS account to test against:

- **API:** `WORKOS_API_KEY` in `.env` at the repository root (git-ignored). Read it from there in
  scripts and tests; never print it, log it, commit it, or copy it into another tracked file.
- **Dashboard:** the owner's Chrome is signed in to the WorkOS dashboard. You can use it through
  the Claude in Chrome tools (load them with ToolSearch, open your own tab) for anything the API
  cannot do: reading connection configuration, custom domains, issuer mode, redirect URIs, setting
  up test SSO connections, password hash export requests.
- **It is a disposable development account.** You may create, change and delete anything in it:
  organizations, users, memberships, roles, connections, webhook endpoints, API keys, settings.
  Seed it with whatever the rehearsal needs.

**Verify WorkOS behaviour live, and build a stub for speed.** Whenever the plan or your code
depends on how WorkOS actually behaves (pagination and cursors, the Events API's `after` and
`range_start` semantics and ordering, which events a write emits and what their payloads contain,
error codes from `POST /user_management/authenticate` for MFA, email verification and organization
selection, connection fields, IT contacts, rate limits and `Retry-After`), test it against the live
account first. Record what you observed, with the request and a trimmed response (no secrets, no
environment IDs), under `.dev/captures/`. Then encode the observed behaviour in the stub
(`support/WorkOSStub`, plan §9) so the container tests run fast and offline. Where the live account
and the stub disagree, the live account wins; fix the stub. Note which behaviours were observed
live and which are still assumed.

The emulator in `.dev/emulator` (`@workos/emulate`) is a third source. Use it if Phase 0.6 shows it
is faithful, but it never overrides what the live account does.

Tests in the default Maven build must not need the network or the key. Put live checks in a
separate profile or script (for example `mvn verify -Plive-workos`, or scripts under
`stack/scripts/`) that reads `.env` and skips cleanly when the key is absent.

## How to work

- **Order:** Phase 0 first, and record each answer in `.dev/progress.md` under a new "Migration"
  section before building what depends on it. Then Phases 1 to 3 in order; 4, 5 and 6 in any order;
  7; 8; the rehearsal (§10). Record each phase's results in `progress.md` as you finish it.
- **Decide and continue.** When something is ambiguous, pick the sensible option, record it in
  `decisions.md` with the reason, and carry on. Questions only the owner can answer go in
  `.dev/needs-owner.md`, with the default you used meanwhile.
- **Keep docs true in the same change:** `extension/CLAUDE.md` (new packages, Keycloak internals
  used, tests), `extension/README.md` (operator API, configuration keys), `docs/` (the connection
  file format with its JSON Schema, the user-facing migration guide), `openapi/dashboard.yaml`.
- **Third-party code:** keycloak-bcrypt (https://github.com/leroyguillaume/keycloak-bcrypt) is
  approved for Phase 0.1. Download the pinned release jar and verify it with `gh attestation verify`
  before use. Add nothing else to the image without recording a decision.

## Rules

- Never weaken a security check, an isolation check or a test to make something pass. A failing
  test is fixed in the code, or recorded as failing.
- Secrets: the WorkOS key, password hashes, SP private keys and OIDC client secrets are never
  logged, never returned by an API, and never written to tracked files (plan §4).
- No owner names, home paths, tenant IDs or WorkOS environment IDs in tracked files. No WorkOS
  logos or assets. Do not use the word "shape" for formats or structure in prose, comments, test
  names or commit messages.
- Docker is shared with the owner's other containers (`qm-*`, `keycloak-*`, `kc-archive-*`,
  `run-modes-*`). Never stop, remove or prune them. Ask before restarting Docker Desktop.
- Do not run `mvn clean` or `mvn package` while the stack is serving tests (the stack mounts the
  built jar). Run `mvn spotless:apply` before each commit.
- Commit in small, working steps on a branch (`migration`), as `xgp`
  (`git -c user.name=xgp -c user.email=244253+xgp@users.noreply.github.com commit …`), with no AI
  attribution or co-author lines. Do not push or open a pull request unless asked.

## What to hand back

A short report: which phases are done, the rehearsal's result step by step, what was verified
against the live WorkOS account versus only the stub, every place the plan was changed (with
D-numbers), what is left, and the open questions in `needs-owner.md`.
