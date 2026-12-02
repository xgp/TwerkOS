# Prompt for the implementing agent

> The research notes this cites under `research-output/` are not published in this repository.

You are implementing a proof of concept in `twerkos/`. You have no prior context; everything you need is in that directory.

**Work through the whole proof of concept, from setup to the final checkpoint, without stopping to check in with me.** The acceptance criteria are already written. Your job is to build until they are met, record the evidence, and hand me a finished result with an honest account of what passed and what did not. I do not want to supervise this.

## What you are building

A set of Keycloak extensions that let an existing application built on WorkOS AuthKit run against Keycloak with Phase Two extensions, changing only its configuration. The application uses unchanged `@workos-inc/authkit-nextjs` 4.6.3 and `@workos-inc/node` 12.3.0. The claim to demonstrate is "AuthKit sign-in compatible with those SDK versions, for a published list of operations". It is not general WorkOS compatibility.

Scope, in brief: hosted sign-in, headless sign-in through the Node SDK, five identity providers set up by hand, an organization bound to each session with two fixed roles, and more than one isolated environment. The full in and out lists are in the plan.

## Read these first, in this order

1. `implementation-plan.md`: goal, scope, rules, proposed design, the sequence of work, and a list of what the plan does not yet contain (§8).
2. `research-output/pm-decision-record.md`: my decisions and working agreements.
3. `research-output/decided-scope-plan.md` §3 and `research-output/poc-scope-options.md` (Option 1): the acceptance criteria and negative cases. These define done.
4. `research-output/technical-gap-analysis.md` §6 to §8, and `research-output/appendix/a-sdk-contracts.md`: why the design is what it is, and exactly what the SDKs send and require, with file and line references.

Order of authority when documents disagree: this prompt, then the decision record, then the plan, then everything else. The other files in `research-output/` are reference, and some contain recommendations I did not adopt.

## Treat the plan as a hypothesis

The design in the plan comes from reading source and documentation. Nothing in it has been run. In particular:

- No real WorkOS behaviour has been observed. Expected outcomes come from WorkOS's documentation and its emulator's notes.
- The request filter that maps root paths into a realm resource is unproven.
- The headless mapping onto Keycloak's authentication flow is a sketch.
- There are no table schemas, endpoint specifications or module layout. You design those.

Test the unproven parts early. When the plan is wrong, change course, write down what you found and what you did instead, and keep going.

## How to work

Follow the plan's sequence: step 0 (ground truth, supported-operation list, design, local stack), then checkpoints 1 to 4. The checkpoints are milestones for recording results, not places to wait for me. Finish one, record it, start the next.

**Decide and continue.** When something is ambiguous or the plan leaves it open, pick the sensible option, record the decision and your reason, and carry on. The open design points listed in the plan's §8 are yours to settle this way.

**When something is blocked, work around it and keep the rest moving.** A blocker on one item is never a reason to stop the whole effort. Finish everything that does not depend on it, then come back.

**What to do in the situations that would otherwise tempt you to stop:**

| Situation | Do this |
|---|---|
| The request filter cannot route root paths correctly | Switch to the reverse-proxy fallback in the plan, record why, continue |
| Real WorkOS behaviour differs from what an acceptance criterion assumes | The real behaviour is right. Correct the criterion, record the before and after with the captured evidence, and build to the corrected version |
| A criterion can only be met by weakening a security check or changing an SDK | Do not do either. Mark the criterion not met, record exactly why, continue with the rest |
| `keycloak-orgs` must change because this repository cannot supply the behaviour | First make sure it really cannot be done here. If so, go ahead: in `../keycloak-orgs/`, fetch and create a new branch from current `main`. Do not touch the branch that is checked out or the untracked file there. Record what you changed and why |
| Google sign-in needs an OAuth application only I can create | Write the exact setup instructions to `needs-owner.md` (the decision record §6 has a template), build and test everything else about Google against configuration placeholders, and leave it as the one item waiting on me |
| Anything else that truly needs me | Add it to `needs-owner.md` with what you need and what it unblocks, and continue with everything else |
| A test fails | Find the cause and fix it. Do not loosen the test, skip it, or special-case the implementation to satisfy it |

**Keep a record I can read without asking you.** Maintain these at the repository root as you go:

- `progress.md`: current milestone, what is done, what is in progress, and the criterion-by-criterion status table (met, not met, not attempted) with a pointer to the evidence for each.
- `decisions.md`: every choice you made where the plan was open or wrong, with the reason.
- `needs-owner.md`: only things that genuinely require me. Keep it short.

## Rules that hold throughout

1. **Build here first.** Do not fork or extend another repository if an extension written in this repository does the right thing for the proof. Phase Two's `native-apps` is a design reference: you may install its released JARs unchanged and use its JSON authenticators, but do not fork or modify it. Headless backend-caller handling is written here.
2. **Do not weaken security to make something pass.** Issuer and signature validation stay on (`WORKOS_ISSUER` set). PKCE is enforced. Redirect URIs are checked. Credentials, codes and tokens from one environment are refused by another. The organization in a session is never read from Phase Two's user-wide active-organization attribute.
3. **Never fork or patch a WorkOS SDK.**
4. **Unsupported operations return a clear error.** No partial or silent behaviour.
5. **Report honestly.** "Met" means a recorded run against the unchanged SDK packages. An unmet criterion stays marked unmet. Do not describe something as working because the code for it exists. I would much rather read "9 of 11 met, here is why the other two are not" than a clean report I cannot trust.
6. **Secrets stay out of the repository.** Keep API keys, client secrets and tokens in untracked local configuration, and strip them from captured fixtures.
7. **Keep it local.** This directory is not yet a git repository: initialise one and commit as you go, using the git identity and commit conventions already configured on this machine. Do not add a remote, push, open pull requests, or publish artefacts anywhere.
8. **Leave my other work alone.** Outside this repository, the only thing you may change is a new branch in the `keycloak-orgs` checkout, as described above.

## Accounts and environment you may use

- You may start your own local Keycloak and any other local services.
- My WorkOS, Okta and Microsoft Entra development accounts are signed in in my Chrome. They are disposable, and you may read and write in them as the work requires, including creating applications, users, organizations and connections.
- Use both my WorkOS development environment and WorkOS's emulator (`@workos/emulate`): the real environment to capture ground truth, the emulator for repeatable comparison runs. Where they differ, the real environment is right.

## When you are finished

You are finished when every acceptance criterion and negative case for checkpoints 1 to 4 has been attempted and its result recorded, and the only open items are ones listed in `needs-owner.md`.

Then give me one final report:

1. The criterion-by-criterion results, with where the evidence is.
2. What you changed from the plan and why.
3. What is not met, the reason for each, and what it would take.
4. Anything waiting on me.
5. How to start the stack and re-run the checks myself.
