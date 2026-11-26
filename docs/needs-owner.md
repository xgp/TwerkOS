# Needs the owner

Only things the agent could not do itself. Each item says what is needed and what it unblocks.
Everything else is built and recorded in `progress.md`.

**Open now:** §8, a real Apple sign-in (skipped for now by the owner). Optional: §5, removing what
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

`node conformance/capture-real.mjs` captures user creation, password sign-in, refresh and the replay
window, organization selection, email verification, TOTP, Magic Auth and `sso_required` into
`captures/workos-real/authenticated/`. It uses a random password and deletes what it creates.

The findings and fixes are D-26 and D-27.

## Decided: refresh replay window (2026-11-15)

The owner chose to keep the 30 s window (D-27). Real WorkOS is more lenient; this stack stays stricter.

---

# Next scope

## 5. Left in the WorkOS Demo environment by the captures

WorkOS has no API to delete an environment role. The next-scope capture
(`conformance/sdk-latest/capture-real-next.mjs`) therefore left behind:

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

## 8. Apple sign-in: open (owner chose to skip it for now, 2026-11-26)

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
