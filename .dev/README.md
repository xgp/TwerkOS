# For contributors

How TwerkOS was designed and built, and how to work on it. Users need none of this: their
documentation is in [`docs/`](../docs/) and the [README](../README.md).

## Working on it

| Read | For |
|---|---|
| [user-guide.md](user-guide.md) | The development stack (`bin/poc`): URLs, accounts, walkthroughs, the API through the SDKs, tests and troubleshooting |
| [../extension/CLAUDE.md](../extension/CLAUDE.md), [../extension/README.md](../extension/README.md) | The extension's architecture, constraints, settings and tests |
| [../tools/media/README.md](../tools/media/README.md) | Re-recording the docs' screenshots and the demo video |

## Why it is the way it is

| Read | For |
|---|---|
| [decisions.md](decisions.md) | Every design decision (D-01 onward), with the evidence |
| [progress.md](progress.md) | Each checkpoint's state and the acceptance results |
| [migration-from-workos.md](migration-from-workos.md), [migration-implementation-plan.md](migration-implementation-plan.md), [migration-agent-prompt.md](migration-agent-prompt.md) | Moving an existing WorkOS environment into TwerkOS: the analysis, the implementation plan (being built on branch `migration`; progress.md, D-69 onward) and the brief for the implementing agent |
| [directory-sync-plan.md](directory-sync-plan.md), [directory-sync-tasks.md](directory-sync-tasks.md), [directory-sync-agent-prompt.md](directory-sync-agent-prompt.md) | Directory Sync on keycloak-orgs' SCIM server (keycloak-scim-server), including migrating directories from WorkOS: the plan (Phase 0 done), the task list and the brief for the implementing loop `bin/dsync-loop` (branch `directory-sync`) |
| [needs-owner.md](needs-owner.md) | Questions for the project owner, open and decided |
| [admin-ui/](admin-ui/README.md) | The admin UI's implementation specification, build plan, step 0 validation and the Auth.it review |

## History

The plans and briefs the work was done to, kept as written.

| Read | For |
|---|---|
| [implementation-plan.md](implementation-plan.md), [coding-agent-prompt.md](coding-agent-prompt.md) | The proof of concept: plan and brief |
| [next-scope-analysis.md](next-scope-analysis.md), [next-scope-decisions.md](next-scope-decisions.md), [next-scope-criteria.md](next-scope-criteria.md), [next-scope-agent-prompt.md](next-scope-agent-prompt.md) | The next scope: analysis, decisions, acceptance criteria and brief |

## Other material

- `captures/`: the WorkOS emulator's response formats (`emulator-responses.json`), the output of
  the TLS-at-Keycloak experiment (D-20), and `migration/`: trimmed, redacted captures of a live WorkOS
  development environment made by `../stack/scripts/workos-live/` (D-70, D-71).
- `emulator/`: `@workos/emulate` and `@workos/openapi-spec`, installed for reading
  (`npm install` there).
