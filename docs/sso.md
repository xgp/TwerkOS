# Single Sign-On

An organization's employees sign in to your app through their own identity provider (Okta, Entra ID,
Google Workspace, AD FS or any SAML 2.0 or OpenID Connect provider), on Keycloak. Your app uses the
WorkOS SDK as it does today: AuthKit's `getAuthorizationUrl` and `authenticateWithCode`, or the
standalone SSO API (`sso.getAuthorizationUrl`, `sso.getProfileAndToken`). The operations are listed
in [supported-operations.md](supported-operations.md#sign-in); what is not covered is in
[not-implemented.md](not-implemented.md).

[![Single Sign-On: an organization's SAML connection in the admin UI](images/sso-video.png)](https://youtu.be/rpNpQNXBV4g)

*A narrated tour: a connection set up through the IT admin's setup link, a first sign-in by email domain with just-in-time provisioning, the organization policy, the events, and connections migrated from WorkOS, three and a half minutes. [Watch on YouTube](https://youtu.be/rpNpQNXBV4g).*

![An organization's connection in the admin UI: the service provider's details, the identity provider's settings and the attribute mapping](images/sso-connection.png)

A connection is a Keycloak identity provider that belongs to one organization. TwerkOS gives it
WorkOS's `conn_…` ID, its connection type (`GenericSAML`, `OktaSAML`, `GenericOIDC` and the others)
and its state, and answers WorkOS's connection routes for it.

## Set up a connection

Make a connection in one of two ways. Both open Phase Two's idp-wizard, which walks through one
identity provider's own screens (dozens of providers, SAML and OIDC) and creates the connection when
it is done.

- **By the organization's IT admin.** On the organization's Features tab, **Invite contact** with
  Single Sign-On makes a setup link to the Admin Portal; send it, or have TwerkOS email it. From your
  app, `adminPortal.generateLink` with intent `sso` gives the same wizard as a link that works once,
  for five minutes.
- **By you.** On the Features tab, the Single Sign-On card's **Configure manually** asks for the
  identity provider and protocol, then opens the wizard at that provider in a new tab.

The wizard's first step shows the values the identity provider needs: for SAML the ACS URL and the
SP entity ID (or the SP metadata URL), for OIDC the redirect URI. The IT admin then gives the
identity provider's metadata URL, metadata file or SSO URL and certificate, checks the attribute
mapping, and creates the connection.

![The setup wizard's first step for a SAML connection: the ACS URL, entity ID and metadata URL to enter in the identity provider](images/sso-wizard.png)

Back in the admin UI the card shows the connection as **Active** once its identity provider is
configured (SAML: SSO URL and certificate; OIDC: issuer and client ID). **View connection** opens
its page:

- **Service Provider Details:** the SP entity ID, ACS URL and SP metadata URL, each with a copy
  button.
- **Identity provider configuration:** the metadata URL, the IdP's entity ID and SSO URL, and when
  its X.509 certificate expires. **Edit configuration** changes them.
- **Attribute mapping:** which IdP field fills the profile's `idpId`, `email`, `firstName` and
  `lastName`.

`sso.listConnections`, `getConnection` and `deleteConnection` answer for every connection, whoever
made it. There is no API to create or change a connection, as on WorkOS.

## Signing in

With AuthKit, nothing in your app changes. On the hosted sign-in page a user enters their email, and
an email on a **verified domain** of an organization with an active connection goes straight to that
organization's identity provider. Your app can also send the user there itself with
`connectionId` or `organizationId` in `getAuthorizationUrl`.

![The example app after an SSO sign-in: Single sign-on, the organization Acme and the member role](images/sso-signed-in.png)

After the identity provider, the user comes back to your app's callback, and `authenticateWithCode`
returns:

- the user, whose email is verified when it is on a verified domain of the connection's
  organization;
- `organizationId`, the connection's organization;
- `authenticationMethod: "SSO"`, and an access token whose `org_id`, `role`, `roles` and
  `permissions` are those of the membership.

**Just-in-time provisioning.** A user's first sign-in through a connection makes them a member of
its organization with the default role, if their email is on a verified domain of the organization.
Anyone else (a guest, or an email on another domain) is refused with
`profile_not_allowed_outside_organization`. The **User provisioning** card on the Features tab turns
this off; then a first sign-in is refused with `organization_membership_required` unless the user is
already a member. A deactivated member is refused with `organization_membership_inactive`.

**Standalone SSO API.** `sso.getAuthorizationUrl` with a `connection`, `organization` or `provider`,
then `sso.getProfileAndToken` with the code, returns the profile the identity provider sent, as
WorkOS's does. It makes no membership.

## Sign-in started at the identity provider

A user can also start at their identity provider, by clicking your app's tile in Okta, Entra ID or
the like. The identity provider then posts a SAML response nobody asked for to the connection's ACS
URL, and TwerkOS routes it as WorkOS does:

- **Which application.** The environment's default application, or the one named by `client_id` in
  the RelayState the identity provider sends (set as URL parameters, for example
  `client_id=client_123&redirect_uri=https://app.example.com/callback`; other parameters are
  ignored).
- **If the application has a sign-in endpoint** (its initiate login URI), the browser goes there with
  `?connection_id=conn_…`, and your app starts an ordinary sign-in with that connection
  (`sso.getAuthorizationUrl` with `connection`). The identity provider signs the user in again
  without asking, since they are already signed in there.
- **Otherwise** the browser lands on the application's **default redirect URI** (or the RelayState's
  `redirect_uri`, if it is registered) with a `code` and **no `state`**. Your callback redeems it with
  `sso.getProfileAndToken` (`POST /sso/token`, with the API key) as for any standalone SSO sign-in.
  The code is valid for 10 minutes, once.

The response is checked as any other (signature, destination, audience, validity), and the same
assertion is accepted only once. Your callback must accept a code without a `state` for this to
work. To refuse IdP-initiated sign-in for a connection, set its identity provider's config key
`workos.idp_initiated_sso` to `false` in Keycloak's admin console; there is no switch in the admin
UI yet. OIDC connections are always started by your app.

## Requiring SSO

The organization's policies (Features tab) decide who must use the connection:

- **Organization policy:** *SSO for domain members* requires single sign-on of every member whose
  email is on a verified domain; *SSO for guest members* requires it of the others. A member who must
  use SSO and signs in with a password, a code or a passkey is sent to the identity provider instead,
  and `switchToOrganization` from such a session answers `sso_required` with an
  `authkit_redirect_url`.
- **Domain policy:** the sign-in methods allowed to users of the organization's domains, in any
  organization, with Single Sign-On among them.

## Events

A sign-in through a connection sends `authentication.sso_succeeded`, and a first one
`user.created` and `organization_membership.created`. Deleting a connection sends
`connection.deleted`. Your app gets them from `events.listEvents` or a webhook endpoint; see
[supported-operations.md](supported-operations.md#events-and-webhooks).

## Migrating connections from WorkOS

A migration imports each SSO connection with its WorkOS ID, on the same organization, from the
connection file that gives each one's IdP details, which WorkOS's API does not return
([migration-connection-file.md](migration-connection-file.md)). TwerkOS answers on WorkOS's own SSO
URLs, `/sso/saml/acs/{key}`, `/sso/saml/metadata/{key}` and `/sso/oidc/callback/{key}`:

- on a domain of yours that moves to TwerkOS with DNS, the identity provider changes nothing;
- otherwise its admin adds the same path on the environment's SSO host, next to the URL it has, and
  the migration's **SSO connections** page tracks each connection until a sign-in arrives on the new
  URL.

A connection that signs its requests with its own key pair keeps it, so an identity provider that
checks signed requests keeps the certificate it has. The steps are in
[migrating-from-workos.md](migrating-from-workos.md).

## What differs from WorkOS

- The setup screens are idp-wizard's, not WorkOS's Admin Portal, and its provider list is
  idp-wizard's. The connection type follows the provider and protocol chosen there.
- A sign-in started at the identity provider gives a standalone SSO API code, for
  `sso.getProfileAndToken`; an app that uses AuthKit's `authenticateWithCode` cannot redeem it.
- SSO logout at the identity provider (`/sso/logout`) and the SSO failure events
  (`authentication.sso_failed`) are not implemented
  ([not-implemented.md](not-implemented.md)).
- A connection's Sessions tab and editing its attribute mapping in the admin UI are not built yet;
  the other differences of the admin UI are in [admin-ui-differences.md](admin-ui-differences.md).
- Under the hood a connection is a Keycloak identity provider of the environment's realm, linked to
  the organization by Phase Two's keycloak-orgs. It can be managed in Keycloak's admin console too.
