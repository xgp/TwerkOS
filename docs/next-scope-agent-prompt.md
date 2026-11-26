# Prompt for the implementing agent: next scope

> **Carried out on 26 November 2026.** Kept as the brief the work was done to. The result is in
> [progress.md](progress.md#next-scope); the criteria it asked for are
> [next-scope-criteria.md](next-scope-criteria.md).

You are extending a working proof of concept in `twerkos/`. You
have no prior context. Everything you need is in that directory.

**Work through the whole scope, from groundwork to the final milestone, without stopping to check
in with me.** I do not want to supervise this. Write the acceptance criteria yourself, build until
they are met, record the evidence, and give me a finished result. The result must say plainly what
passed and what did not.

## What exists and what you are adding

The proof of concept lets an app built on WorkOS AuthKit run against Keycloak with Phase Two
extensions, changing only the app's configuration. It covers hosted and headless sign-in, five
identity providers, session-scoped organizations and isolated environments. Management is
read-only today.

You are adding Tier 1 and Tier 2 of [next-scope-analysis.md](next-scope-analysis.md):

- **Groundwork**
  - database-backed keyset pagination
  - a purge job for expired and used rows
  - a Keycloak event listener for cleanup and reconciliation
  - real WorkOS captures of every new operation
  - `Idempotency-Key` handling
- **Management writes**
  - organizations, with `metadata`, `external_id` and timestamps
  - organization domains, with verification and WorkOS's uniqueness rule
  - user update and delete, including email change
  - memberships: create, update roles, delete
  - connection delete
- **Roles and permissions**
  - environment roles as realm roles, with permissions in role attributes, mirrored into every
    organization
  - organization-specific roles
  - several roles per membership
  - the RBAC read and write operations the SDKs expose
- **Invitations**
  - an own table, with a mirrored Phase Two row while pending
  - `invitation_token` on authorize and on the grants
  - adoption of invitations created in Phase Two
- **Membership status:** `inactive` and `pending`; deactivate and reactivate
- **Admin Portal:** the `sso` and `domain_verification` intents, through the extension's own
  single-use link
- **Events and webhooks**
  - a durable event log and the `/events` API
  - per-environment webhook endpoints
  - an outbox worker that signs with `WorkOS-Signature`
- **Tier 1 extras**
  - the standalone SSO API
  - passkeys in hosted sign-in
  - Microsoft, GitHub and Apple sign-in
  - hosted email OTP (Magic Auth)
- **SDKs:** the latest `@workos-inc/node` and `@workos-inc/authkit-nextjs`, plus `workos-python`.
  Keep node 12.3.0 and authkit-nextjs 4.6.3 as a regression pin set, and keep every existing suite
  passing against it.

## Read these first, in this order

1. [next-scope-decisions.md](next-scope-decisions.md): my decisions, NS-01 to NS-20. They are binding.
2. [next-scope-analysis.md](next-scope-analysis.md): why each decision exists.
3. [../README.md](../README.md), [progress.md](progress.md), [decisions.md](decisions.md) and
   [data-model.md](data-model.md): what is built and why. Read
   [supported-operations.md](supported-operations.md) for the current claim and its stated limits.
4. `research-output/appendix/c-phasetwo.md`: verified facts about keycloak-orgs, idp-wizard,
   admin-portal, keycloak-events, SCIM and magic-link, with file and line references. Read it
   before touching any Phase Two behaviour.
5. `research-output/appendix/b-workos-auth-docs.md`, `e-workos-enterprise-docs.md` and
   `a-sdk-contracts.md`: what WorkOS and the SDKs expect.

When documents disagree, the order of authority is:

1. this prompt
2. `next-scope-decisions.md`
3. the earlier decision record and `decisions.md`
4. everything else

## How to work

1. **Ground truth first.**
   - Install the latest SDK versions and `workos-python`, and record the exact versions.
   - Extend `conformance/capture-real.mjs`, or write a sibling script, so it covers every new
     operation, error case, event type and webhook payload and signature. Run it against my
     WorkOS Demo environment. The key is in the untracked `.env` and `local/workos-real.env`.
   - Strip secrets from the fixtures.
2. **Write the criteria.** Add a criteria document under `docs/`: positive criteria and negative
   cases for each feature, built from the captures and the docs. Commit it, then build to it. Do
   not wait for me.
3. **Milestones,** in this order. Each is a point for recording results, not a place to stop:
   1. groundwork
   2. Tier 1 writes and the roles model
   3. invitations, membership status and Admin Portal
   4. events and webhooks
   5. Tier 1 extras and social providers
   6. the full SDK matrix (latest Node and Next, Python, and the regression pins)
4. **Decide and continue.** When something is open, pick the sensible option, record it in
   `decisions.md` as D-29 onward with the reason, and carry on.
5. **Keep a leaks list.** NS-03 says new state lives here first. Every place where Phase Two's own
   surfaces (token mappers, portal, SCIM, idp-wizard) ignore that state goes into
   `supported-operations.md` under stated limits. Only change Phase Two code under NS-20.

| Situation | Do this |
|---|---|
| Real WorkOS behaviour differs from a criterion | The real behaviour is right. Correct the criterion, record the before and after with the evidence, and build to the corrected version |
| A criterion can only be met by weakening a security check or changing an SDK | Do neither. Mark it not met, record why, and continue |
| keycloak-orgs or keycloak-events must change | First confirm it cannot be done here. Then, in `../keycloak-orgs` or `../keycloak-events`: fetch, branch from current `main`, leave other branches and untracked files alone, and do not push. Make the stack build from that branch. Record what changed and why |
| An OAuth app for Microsoft, GitHub or Apple is needed | Create it yourself in my signed-in Chrome, as was done for Okta, Entra and Google (see `needs-owner.md`). Keep secrets in untracked `local/` files and add them in `local/vendor-idps.sh`. Apple needs a paid developer account; if there is none, record that and verify routing only. Real sign-ins that need my credentials are recorded with `conformance/enterprise-owner-browser.mjs`. Add them to `needs-owner.md` and finish everything else |
| Anything else that truly needs me | Add it to `needs-owner.md` with what is needed and what it unblocks, then continue |
| A test fails | Find the cause and fix it. Do not loosen, skip or special-case |
| An existing suite breaks | Treat it as a regression and fix it. The earlier claim must stay true on the regression pins |

**Keep the records current as you go:**

- `progress.md`: add a "Next scope" section with milestone state and a criterion table (met, not
  met, not attempted), with an evidence path for each.
- `supported-operations.md`: add each operation as it is met, and keep the stated limits current.
- `data-model.md`: document every new table and attribute convention.
- `decisions.md` and `needs-owner.md`.
- `conformance/evidence/`: put new suites' evidence here. The report generator must include them.

## Rules that hold throughout

1. **Build here first.** Change Phase Two extensions only under NS-20. Never fork or patch a WorkOS
   SDK.
2. **Do not weaken security.**
   - Issuer and signature validation stay on, PKCE is enforced, and redirect and return URIs are
     checked.
   - Environments stay isolated: keys, tokens, codes, invitations, portal links, events and
     webhooks.
   - A session's organization never comes from Phase Two's user-wide active-organization attribute.
   - Invitation tokens, portal-link tokens, idempotency keys and webhook secrets are stored hashed
     or encrypted wherever the protocol allows.
3. **Unsupported operations answer 501 `unsupported_operation`.** That includes Directory Sync,
   Audit Logs, Widgets, other portal intents and everything else out of scope. Nothing may fail
   partially or silently.
4. **Report honestly.** "Met" means a recorded run through the unchanged SDK packages.
5. **Secrets stay out of the repository.**
6. **Git (NS-18).**
   - Create branch `next-scope` from `main` and commit in small steps.
   - The author and committer are `xgp` / `244253+xgp@users.noreply.github.com`.
   - No AI attribution of any kind in commits.
   - Do not push or open PRs.
   - The first commit includes `docs/next-scope-*.md`.
7. **Leave my other work alone.** Outside this repository, change only the branches allowed by
   NS-20, and my disposable WorkOS, Okta, Entra, Google, Microsoft, GitHub and Apple developer
   accounts as the work needs.

## When you are finished

You are finished when every criterion and negative case for all six milestones has been attempted
and its result recorded. The only open items should be the ones in `needs-owner.md`.

Then give me one final report:

1. The criterion-by-criterion results, with where the evidence is.
2. The SDK versions certified, and the regression run's result on the old pins.
3. The leaks list, and any Phase Two branches made and why.
4. What changed from the decisions or the analysis, and why.
5. What is not met, the reason for each, and what it would take.
6. Anything waiting on me.
7. How to start the stack and re-run the checks myself.
