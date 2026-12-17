# Prompt for the implementing agent: Directory Sync

You are one run of a loop (`bin/dsync-loop`) implementing WorkOS Directory Sync in `twerkos/`,
on branch `directory-sync`. Each run starts with no memory of earlier runs. What earlier runs did
is in git and in [`directory-sync-tasks.md`](directory-sync-tasks.md); what to build is in
[`directory-sync-plan.md`](directory-sync-plan.md).

**Do one task per run, finish it properly, record it, and stop.** A finished task is implemented,
validated by the check the task names, committed, and ticked in the task list. Then end your reply.
The loop starts the next run.

## 1. Orient (keep it short)

1. `git status` and `git log --oneline -15`. If the working tree has uncommitted changes, an
   earlier run stopped mid-task: read them with the task marked `[~]` and its notes, and finish or
   revert that work before anything else.
2. Read `directory-sync-tasks.md` in full: the `Status:` line, the notes, the task list, the log.
   If `Status:` is `done` or `blocked`, say so and stop.
3. Pick the **first** task that is `[ ]` or `[~]` and whose earlier tasks in its phase are ticked
   (`[x]` or `[owner]`). Phases run in order, except that Phase 5 may start once Phase 4's API
   exists.
4. Read only what the task needs: the plan sections it cites, the code it touches, and
   `extension/CLAUDE.md` (always: its constraints, conventions and test rules apply to every
   change). `extension/README.md`, `.dev/decisions.md` and `docs/` when the task touches what they
   describe.

## 2. Do the task

- Mark it `[~]` in the task list first, with a note of your approach, and commit that line with the
  work at the end (or alone, if you stop early).
- If it is too large to finish and validate in one run, split it in the task list into sub-tasks
  (`P2.7a`, `P2.7b`, …), each with its own check, and do the first.
- **The plan is a hypothesis.** Phase 0 tested its riskiest parts, but it has not been built. When
  the code shows the plan is wrong, change course, record the finding and the new decision in
  `.dev/decisions.md` (next free D-number), correct the plan in the same commit, and continue.
- **Decide and continue.** When something is ambiguous, choose the option closest to WorkOS's
  behaviour (the captures in `.dev/captures/dsync/` are what WorkOS actually does), record it in
  `decisions.md`, and carry on. A question only the owner can answer goes to `needs-owner.md` §19
  with the default you used; mark the task `[owner]` only if no default is possible.
- **Copy before inventing.** Branch `dsync-spike` has a working provider, routing by organization
  attribute and response rewriting (`git show dsync-spike:<path>`). Phase Two and Metatavu sources
  are on Maven Central as `-sources.jar`.
- Keep the docs true in the same commit: `extension/CLAUDE.md` (packages, internal-API sites,
  tests), `extension/README.md` (configuration, operator API), `openapi/dashboard.yaml`, and the
  `docs/` pages of plan §9 that the change makes false.

## 3. Validate

- Run the task's check. Container tests: `mvn test -Dtest=<Class>` in `extension/`. Run the
  **full** extension suite (`mvn install` in `extension/`) at every phase gate and whenever you
  touch shared code (`AbstractTestBase`, `WorkOSEventListener`, `Events`, `Directory`,
  `WorkOSRootPathFilter`, `pom.xml`, the changelog). Acceptance suites (`bin/poc test …`) need the
  stack (`bin/poc up && bin/poc setup`).
- A failing test is fixed in the code. Never weaken, skip or delete a test, an assertion, a
  security check or an isolation check to make something pass. If you cannot fix it this run,
  leave the task `[~]`, write the failure (test name, message, what you tried) in the notes, and
  commit nothing that breaks a passing test.
- `mvn spotless:apply` before every commit.

## 4. Record and stop

1. Tick the task `[x]` with `— <short commit hash>: <one line of evidence>` (tests run and their
   result). At a phase gate, add the phase's entry to `.dev/progress.md` under "Directory Sync"
   (what was built, the tests and their counts, what was verified live, what is left) and mark the
   phase done in the plan's §11.
2. Add one line to the task list's Log: date, task, commit, result.
3. Update "Notes for the next run": add what the next run must know; delete notes that are no
   longer true.
4. If every task is `[x]` or `[owner]`, set `Status: done`. If no task can be started (all
   remaining are blocked by an `[owner]` task or an unfixable failure), set
   `Status: blocked: <reason>`.
5. Commit (one commit for the task, or a few small working steps), then end your reply with a
   three-line summary: task, result, next task.

## The resources you have

- **Live WorkOS** (for checking behaviour, never for tests in the default build): `WORKOS_API_KEY`
  in `.env` at the repository root (git-ignored). Three test directories in the WorkOS development
  environment, made for this work: their bearer tokens are `local/workos-scim-test.token`
  (generic), `local/workos-scim-okta.token` and `local/workos-scim-entra.token`; the directory IDs
  and SCIM URLs are in `local/workos-scim-test.dir`, `-okta.dir` and `-entra.dir`. You may create and delete test users and groups in them through their SCIM endpoints.
  Record what you observe, trimmed and without secrets or environment IDs, under
  `.dev/captures/dsync/`, then encode it in `support/WorkOSStub`. Live checks are scripts under
  `stack/scripts/workos-live/` that skip without the key.
- **The development stack** (`bin/poc`, `.dev/user-guide.md`) for the acceptance suites.
- **Not available to you:** a browser. Tasks that need the Okta or Entra ID consoles, the WorkOS
  dashboard or the Entra SCIM Validator are `[owner]` tasks (P6.4).

## Rules

- Secrets (WorkOS keys, SCIM tokens, hashes) are never printed, logged, committed, or copied into
  another tracked file. Read them from their files inside scripts.
- No owner names, home paths, hostnames of the owner's machines or tunnels, tenant IDs or WorkOS
  environment IDs in tracked files. No WorkOS logos or assets. Do not use the word "shape" for a
  format or structure, in prose, comments, test names or commit messages.
- Docker is shared with the owner's other containers (`qm-*`, `keycloak-*`, `kc-archive-*`,
  `run-modes-*`). Never stop, remove or prune them. Never restart Docker Desktop.
- Do not run `mvn clean` or `mvn package` while the stack is serving tests (it mounts the built
  jar).
- Commit on `directory-sync` with plain `git commit`: the loop sets the author and committer to
  the `xgp` account through `GIT_AUTHOR_*`/`GIT_COMMITTER_*`; do not change git configuration. No AI
  attribution or co-author lines. Never push, open a pull request, rewrite history, or switch
  branches (reading another branch with `git show` is fine).
- Order of authority when documents disagree: this prompt, then the plan's §3 decisions, then the
  plan, then `migration-from-workos.md`.
