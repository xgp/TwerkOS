# Migrating from WorkOS

TwerkOS can take over one WorkOS environment: its organizations, users, memberships, roles,
domains, invitations, SSO connections and webhook endpoints, **with every WorkOS ID kept**, so the
`org_…`, `user_…`, `om_…` and `conn_…` IDs your database stores stay valid. It then follows the
WorkOS Events API until you move DNS, so changes made on WorkOS keep arriving. Nothing is ever
written to WorkOS.

You do it from the admin UI's **Migration** section (team members who can manage both users and the
environment), or with the same calls under `/admin/realms/{realm}/workos/migration`
([extension/README.md](../extension/README.md)).

[![The Migration section's status page after an import](images/admin-migration.png)](https://youtu.be/PWrVoE1HgZk)

*A narrated tour of the Migration section, four and a half minutes. [Watch on YouTube](https://youtu.be/PWrVoE1HgZk).*

## Try it first

You can see what a migration would do before you commit to anything, without changing WorkOS:

1. Create a spare environment for the trial: on your laptop, [the quickstart's prompt](quickstart.md#copy-this-prompt)
   sets one up in a few minutes.
2. On *WorkOS source*, enter the API key and **leave the client ID empty**. TwerkOS then only reads
   from WorkOS: lists, objects and the Events API. The client ID turns on the password fallback, whose
   check (`POST /user_management/authenticate`) is the one call that is not a read; it changes
   nothing on WorkOS either.
3. On *Data sync*, run the import. Imports and the sync send no email, invitation or webhook, and
   imported webhook endpoints stay disabled until cutover, so your customers and receivers see nothing.
4. Look at what came across and what could not (*Data sync*), what each application and SSO
   connection would have to change (*Applications*, *SSO connections*), and what stands between you
   and cutover (*Cutover*). Changes you make on WorkOS meanwhile arrive through the live sync.
5. Do not start cutover. To end the trial, delete the environment's realm in Keycloak's admin console;
   its migration data, the stored key with it, is deleted.

## Before you start

- **A WorkOS API key** of the environment (`sk_live_…`). It is stored encrypted, shown only by its
  last four characters, and deleted when the migration finishes.
- **The WorkOS client ID**, for the password fallback (below).
- **Your applications' client IDs and redirect URIs**, from the WorkOS dashboard. Create each
  application in TwerkOS with its existing client ID. The WorkOS API does not list applications.
- **The password hash export** from WorkOS support (a CSV of `email,password_hash,first_name,last_name`).
  Ask for it close to cutover. It is optional: without it, users still sign in with their WorkOS
  password through the fallback.
- **The connection file** with each SSO connection's IdP details
  ([migration-connection-file.md](migration-connection-file.md)).
- **Hostnames.** If WorkOS serves your API or your SSO URLs on a hostname you own (a WorkOS custom
  domain), add it to the environment as an alias. TwerkOS then answers on it once DNS moves.

## What moves, and what does not

| | |
|---|---|
| Organizations, with external IDs, metadata and domains (verified domains stay verified) | Imported, IDs kept |
| Users, with names, email verification, external IDs, metadata, locale, timestamps | Imported, IDs kept |
| Memberships, with their roles and status (active, inactive, pending) | Imported, IDs kept. A pending membership is carried by its invitation |
| Environment roles, organization roles, permissions | Imported, IDs kept |
| Pending invitations | Imported with their IDs and links; no email is sent ([organizations.md](organizations.md)) |
| SSO connections | Imported as organization identity providers with their `conn_` IDs, from the connection file |
| Webhook endpoints | Imported with their IDs and signing secrets, **disabled** until cutover ([events-and-webhooks.md](events-and-webhooks.md)) |
| IT contacts | Kept with the organization, for the SSO connection messages |
| Linked OAuth identities | Linked when the environment has the same social provider |
| Password hashes | bcrypt (`$2a$`, `$2b$`, `$2y$`), argon2id and PBKDF2 (SHA-256, SHA-512) are stored as they are and rehashed to TwerkOS's algorithm at the first sign-in. Other formats rely on the fallback |
| Sessions and refresh tokens, TOTP factors, OIDC client secrets, SCIM tokens, Audit Logs, events history | **Not carried over**: WorkOS does not release them. Users sign in again and enrol again in MFA |
| Directory Sync: SCIM directories, their directory users and groups | Imported with their `directory_`, `directory_user_` and `directory_group_` IDs, each directory user linked to the user with its email (or a new user) with a directory-managed membership. The IdP keeps its WorkOS token: until the password fallback ends, the first request with a token TwerkOS does not know is checked once against the directory's SCIM endpoint on WorkOS (a read that changes nothing there), and a token WorkOS accepts is stored as a hash and used from then on. A token WorkOS refuses gets 401; if WorkOS cannot be reached the IdP gets 503 and retries. You can also enter the token the IdP holds yourself, through the admin UI's API (`POST /dashboard/directories/{id}/tokens` with `value`): it is checked the same way, at any time, and stored only if WorkOS accepts it. Once WorkOS accepts the token, TwerkOS reads the directory's users and groups from WorkOS's SCIM endpoint with it and gives them WorkOS's SCIM IDs, so the IdP's `PUT`, `PATCH` and `DELETE` requests find them without a new sync |
| Directory Sync: other directory types (Google Workspace, HRIS, file) | Not carried over; they stay on WorkOS |

Imports and the sync write no TwerkOS events and send no email or webhook. WorkOS already
announced those changes, and your receivers would otherwise get each one twice.

## The steps

1. **Connect.** On *WorkOS source*, enter the key and the client ID. TwerkOS checks the key against
   WorkOS and records its fingerprint; a key of another WorkOS environment is refused unless you
   confirm a new source. Tick *Also accept this key* to let your apps keep their `WORKOS_API_KEY`.
   Set the *SSO host*: the hostname your customers' IdP admins will add.
2. **Upload** the password CSV and the connection file, in either order, before or after the import.
3. **Import.** On *Data sync*, start the import. Each step reads WorkOS page by page and saves its
   cursor, so a failure resumes where it stopped. A re-run skips what has not changed. Objects that
   could not be carried over are listed (with a CSV download). An object whose email or external ID
   belongs to a different TwerkOS object fails as a *conflict* and nothing is overwritten.
4. **Live sync.** When the import is done, TwerkOS follows the WorkOS Events API, starting one minute
   before the import began, so nothing changed during the import is lost. Changes usually arrive
   within seconds. The lag, the cursor and failures are on *Data sync*. An imported SCIM directory
   follows WorkOS (its users, groups and members, and its deletion) only until its IdP sends a first
   authenticated request to TwerkOS; from then on TwerkOS is the directory's source, and WorkOS's
   events for it, a deletion of the WorkOS directory included, are recorded as ignored.
5. **Applications.** Each application, webhook receiver and Events API consumer gets a checklist:
   the API host, the key, the issuer, redirect URIs. Add integrations the list cannot know about.
   An app on WorkOS Connect (`/oauth2/*` on the AuthKit domain) blocks cutover: TwerkOS does not
   serve it yet.
6. **SSO connections.** A connection whose ACS URL is already on a hostname of this environment
   needs nothing (*no change*). Any other connection needs one URL added by its IdP admin, next to
   the one it has: `https://<SSO host>/sso/saml/acs/<key>` (or `/sso/oidc/callback/<key>` for OIDC).
   The SP entity ID and certificate stay the same. Copy or send the prepared message to the
   organization's IT contact, and track each connection. A sign-in that arrives on the new URL marks
   it verified. How connections work once they are here: [sso.md](sso.md).
7. **Directories.** Each imported SCIM directory shows its SCIM URL on WorkOS and here (the same
   `/scim/v2.0/<key>` path on this environment), and what its IdP admin changes:
   - nothing, when WorkOS's URL is on your custom API domain and that domain moves here with DNS;
   - the SCIM base URL only (Entra ID's *Tenant URL*), when TwerkOS knows the IdP's token or will
     check it against WorkOS on the IdP's first request. Users and groups are not provisioned again;
   - the base URL, a new token (generate it on the directory's *Tokens* tab and send it through your
     usual secure channel, never in the message) and a full sync, when the token cannot be learned
     any more.

   The page also shows whether the token is stored and how, how many users and groups have
   WorkOS's SCIM IDs, and lets you enter the IdP's token (`POST
   /dashboard/migration/directories/{id}/token` with `value`, checked against WorkOS first). Copy or
   send the prepared message to the organization's IT contact. WorkOS does not export which
   directory group maps to which role, so the page proposes mappings from the imported members'
   roles (a group maps to a role when every member holds it and no larger group of that role
   explains it), with the number of memberships that confirming them would change; untick any you
   do not want and confirm the rest (`POST /dashboard/migration/directories/{id}/role-mappings` with `group_ids`) or map groups on
   the directory's *Role assignment* tab. The IdP's first authenticated
   request here marks the directory verified; do not delete the WorkOS directory before that.
   Directories that are not SCIM are listed as staying on WorkOS.
8. **Cutover.** When the checklist is clear (directories not verified, or whose token TwerkOS
   does not have, are warnings, as SSO connections not verified are), acknowledge the configuration freeze on WorkOS (it
   sends no events for connection, redirect URI or branding changes), confirm the DNS records are
   ready, and start. Imported webhook endpoints are enabled. Then move DNS. The sync keeps following
   WorkOS for the tail (24 hours by default) for writes that reached WorkOS before DNS settled, then
   stops. Re-send pending invitations from here if you want new links sent.
9. **Finish** after the tail. Staged secrets are deleted, and the WorkOS key is deleted once the
   password fallback ends.

**Rolling back** before the tail ends is moving DNS back to WorkOS. Writes made on TwerkOS in the
meantime are not copied to WorkOS.

## Passwords

Hashes from the export are stored with each user. They also stay valid after the export: if a user
changed their password on WorkOS later, or has no hash, their first sign-in on TwerkOS checks the
password with WorkOS (`POST /user_management/authenticate`). If WorkOS accepts it, TwerkOS stores it
and never asks WorkOS again. A password the stored hash accepts is never sent to WorkOS. This
fallback runs from the import until 14 days after cutover (configurable). It stops for a user as soon
as TwerkOS sets that user's password.

## Your applications

| What the app uses | Change |
|---|---|
| API base | None if your custom API domain moves to TwerkOS; otherwise the SDK's API hostname setting |
| `WORKOS_API_KEY` | None with *Also accept this key*; otherwise a key of the environment |
| `WORKOS_CLIENT_ID` | None (kept) |
| Issuer check (`WORKOS_ISSUER`) | None for WorkOS's default issuer mode. For WorkOS's legacy mode (`iss` = `https://api.workos.com`), set the environment's `issuer-mode` to `legacy` |
| Stored IDs | None (kept) |
| Webhook receivers | None: same URL, same secret. Some event types WorkOS sends are not sent by TwerkOS |
| Events API consumers | Reset the stored cursor; event IDs start again |
| Sessions | Users sign in again |
