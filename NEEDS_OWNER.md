# Needs the owner

Only things this session could not do itself. Each item says what is needed and what it unblocks.
Everything else is built and recorded in `PROGRESS.md`.

## 1. Okta SAML app (unblocks P1/P3 for Okta)

Creating the app in your Okta org was refused by this session's permission policy at the final
"Finish" step, so nothing was saved there. In **<okta-org>** (the `+devokta` org; I did not
touch the other orgs signed in to that browser):

1. Applications → Create App Integration → SAML 2.0. Name: `TwerkOS PoC env-c`.
2. Single sign-on URL: `http://env-c.localhost:8090/realms/env-c/broker/okta-saml/endpoint`
   (tick "Use this for Recipient URL and Destination URL").
3. Audience URI (SP Entity ID): `http://env-c.localhost:8090/realms/env-c`
4. Name ID format: `EmailAddress`. Application username: `Email`.
5. Attribute statement: `email` → `user.email`.
6. Finish; assign yourself (or a test user) to the app.
7. Copy the **Metadata URL** from the Sign On tab and run:
   ```
   node stack/setup/add-saml-idp.mjs env-c okta-saml '<metadata URL>' Okta <your email domain> OktaSAML
   ```
   `<your email domain>` is the domain of the account you will sign in with (the connection's
   organization only accepts verified domains, by design: DECISIONS.md D-14).
8. Run `bin/poc test enterprise-idps`. A Chrome window opens; sign in at Okta there.

## 2. Microsoft Entra ID enterprise app (unblocks P1/P3 for Entra)

Not attempted after the Okta refusal, for the same reason. In your Entra tenant:

1. Enterprise applications → New application → Create your own → "Integrate any other application (non-gallery)". Name `TwerkOS PoC env-c`.
2. Single sign-on → SAML. Identifier (Entity ID): `http://env-c.localhost:8090/realms/env-c`.
   Reply URL (ACS): `http://env-c.localhost:8090/realms/env-c/broker/entra-saml/endpoint`.
3. Attributes & Claims: Unique User Identifier = `user.mail`, format Email address; add claim `email` = `user.mail`.
4. Assign a user. Copy **App Federation Metadata Url** and run:
   ```
   node stack/setup/add-saml-idp.mjs env-c entra-saml '<metadata URL>' Entra <user's email domain> AzureSAML
   ```
5. `bin/poc test enterprise-idps` and sign in at Microsoft in the window that opens.

Why `env-c` is plain HTTP: your own Chrome holds the Okta/Entra sessions but does not trust the
stack's local TLS CA, and I did not add that CA to your system trust store (a security-settings
change). `*.localhost` is a secure context in Chrome, so cookies and the SAML POST work over HTTP.

## 3. Google OAuth client (unblocks full P2)

P2's routing is met (authorize with `provider=GoogleOAuth` reaches `accounts.google.com`; the hosted
page offers Google) against a placeholder client. A real Google sign-in needs:

| Item | Value |
|---|---|
| Type | OAuth 2.0 Client ID, Web application |
| Authorized redirect URI | `https://env-a.localhost:8443/realms/env-a/broker/google/endpoint` |
| Scopes | `openid`, `email`, `profile` |
| Consent screen | Testing, with your test Google accounts added as test users |

Then: `GOOGLE_CLIENT_ID=… GOOGLE_CLIENT_SECRET=… bin/poc setup` (kept out of the repository; it only
goes into Keycloak), restart apps with `bin/poc apps`, and sign in with Google from
`http://localhost:3000/login` in a browser that trusts or bypasses the local CA (`HEADED=1` runs of
the suite use a throwaway Chrome profile).

## 4. A WorkOS API key and a localhost redirect URI (unblocks real ground truth)

Creating an API key in your WorkOS dashboard was refused by this session's permission policy, so the
step-0 captures are the unauthenticated ones in `captures/workos-real/`. Everything else is built to
the emulator's documented production behaviour. To capture the rest:

1. In the WorkOS dashboard (environment `environment_01XXXXXXXXXXXXXXXXXXXXXXXX`): create an API key,
   add redirect URI `http://localhost:3999/callback`, enable email + password in AuthKit.
2. Put `WORKOS_API_KEY=…` in `local/workos-real.env` (untracked).
3. Run `TARGET=real` capture: `node conformance/capture-real.mjs` (records the step-up statuses and
   bodies, a decoded access token and refresh replay behaviour, with secrets stripped, into
   `captures/workos-real/authenticated/`). Any difference from this implementation is a finding to fix.
