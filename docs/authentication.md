# Sign-in methods

Your users sign in on AuthKit's hosted page, served by Keycloak: with a password, a code sent by
email (Magic Auth), a passkey, a social provider such as Google, or their organization's identity
provider ([sso.md](sso.md)). Each environment chooses its methods in the admin UI's
**Authentication** section. Your app does not change with the method: it calls AuthKit's
`getAuthorizationUrl` and `authenticateWithCode` as it does with WorkOS, and the response's
`authenticationMethod` says which method was used. The operations are listed in
[supported-operations.md](supported-operations.md#sign-in); what is not covered is in
[not-implemented.md](not-implemented.md).

[![Sign-in methods: the Methods page in the admin UI](images/authentication-video.png)](https://youtu.be/Y0e48zBADeI)

*A narrated tour: the password policy, Magic Auth with the emailed code, a passkey, a social provider, MFA with an authenticator app, and a session revoked, three and a quarter minutes. [Watch on YouTube](https://youtu.be/Y0e48zBADeI).*

![The Methods page in the admin UI: single sign-on, email and password with its policy, passkeys and Magic Auth](images/authentication-methods.png)

## Choose the methods

**Authentication → Methods** lists the methods, each with **Manage** to turn it on or off:

- **Email + Password**, with the password policy: the **Strong** preset (at least 10 characters, a
  zxcvbn strength score of 3, no password known from a breach) or **Custom** (length, character
  rules, strength score, breach check, password history). The policy applies at sign-up, at a
  password reset and to a password an admin sets. A new environment starts with a minimum length of
  10 and no other rule (D-132).
- **Passkeys**, and whether to prompt existing users to add one after they sign in.
- **Magic Auth**: a six-digit code sent by email, valid for 10 minutes.
- **Single Sign-On** is always on; connections are made per organization ([sso.md](sso.md)).

**Authentication → Providers** holds the social providers, and **Authentication → Features** the
rest: multi-factor authentication, sign-up, invitation expiry, the JWT template, localization and
user impersonation.

## What your users see

The hosted page asks for the email first. A user whose email belongs to an organization that
requires SSO goes on to their identity provider; anyone else sees the password step, with
**Try Another Way** for the other methods the environment allows. A user who has a passkey is
offered it first.

![The hosted page's Try Another Way: password, passkey and a one-time code by email](images/authentication-another-way.png)

`screen_hint=sign-up` opens the sign-up form (email, password, name) when sign-up is on. A password
the policy refuses is refused on the form with the reason, such as a password found in a breach.
`login_hint` fills the email.

## Passwords

A password sign-in, on the hosted page or with `authenticateWithPassword` in your own UI, is checked
by Keycloak's brute-force protection: five failures lock the account for a minute, growing to 15
minutes. **Forgot password?** on the hosted page, or `createPasswordReset` from your app, sends a
reset link; a reset ends the user's sessions.

The breach check asks haveibeenpwned with the first five characters of the password's SHA-1 hash
only. When the service cannot be reached, the password is accepted.

## Magic Auth

On the hosted page a user picks **Email OTP**, receives the code by email and enters it. Your own UI
uses `createMagicAuth` and `authenticateWithMagicAuth`; a Magic Auth for an unknown email creates an
unverified user, as on WorkOS. The email is branded with the environment's logo and colours
and sent through the environment's SMTP settings.

## Passkeys

With **Prompt existing users to add a passkey** on, a user who signs in another way is asked once to
add a passkey on that device (**Add passkey**, **Not now**, **Don't ask again**). After that, the
hosted page offers the passkey after the email, and the sign-in needs no password or code. The
method is `Passkey`, and a passkey sign-in counts as multi-factor.

Passkeys are registered and used on the hosted page only; WorkOS has no public API for them either.

## Social sign-in

Each provider (Google, Microsoft, GitHub, Apple, GitLab, LinkedIn, Intuit, Salesforce, Slack, Vercel
and Xero) is enabled with your own OAuth app's client ID and secret; there are no shared demo
credentials. The page shows the redirect URI to register with the provider. Once a provider is
enabled, its button appears on the hosted page, and your app can send users straight to it with
`provider=GoogleOAuth`, `MicrosoftOAuth`, `GitHubOAuth` or `AppleOAuth`.

## Multi-factor authentication

**Authentication → Features → Multi-factor auth** is **Off**, **Optional** or **Required**. With
it required, a user who signs in with a password and has no authenticator app is asked to set one up
(a TOTP app such as Google Authenticator) before they reach your app, and every later password
sign-in asks for a code. A passkey sign-in needs no code. An organization's domain policy can require
MFA for that organization's users only.

Your own UI enrols and checks factors with `multiFactorAuth.createUserAuthFactor`,
`challengeFactor` and `authenticateWithTotp`. TOTP is the only factor type.

## Sessions

Every sign-in makes a session. A user's **Sessions** tab in the admin UI lists them with the device,
IP address and method, and **Revoke session** ends one: the app's next refresh fails, so the user
signs in again. Your app gets the same with `listSessions` and `revokeSession`, and the device and
IP address come from the `userAgent` and `ipAddress` it passes to `authenticateWithCode`.

![A user's Sessions tab: the device, IP address and method of each session](images/authentication-sessions.png)

Access tokens last five minutes and sessions 30 days by default; both are settings of the
environment (`access-token-seconds` and `session-max-seconds`, in the
[extension's README](../extension/README.md)).

## What differs from WorkOS

- The hosted page is Keycloak's, with the environment's branding; the steps follow AuthKit's (email
  first, then a method) but the screens are not WorkOS's.
- With MFA off, a user who has an authenticator app is still asked for a code (D-27).
- SMS factors, the older Passwordless API and the failure events (`authentication.*_failed`) are
  not implemented ([not-implemented.md](not-implemented.md)).
- A refresh token's replay grace is 30 seconds (D-27).
- The admin UI's other differences are in [admin-ui-differences.md](admin-ui-differences.md).
- Under the hood the methods are steps of the realm's browser flow, which TwerkOS builds, and the
  credentials are Keycloak's. Change them in the admin UI rather than in Keycloak's admin console,
  whose changes the admin UI does not show.
