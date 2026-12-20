# Organizations

In a B2B app your customers are organizations, and their people are members with roles. TwerkOS
keeps WorkOS's organizations, memberships, invitations and organization domains, with their IDs
and fields, on Keycloak users and Phase Two's organizations. Your app uses the WorkOS SDK as it
does today (`organizations.*`, `userManagement.*Membership*`, `sendInvitation`), and the access token
carries the session's organization and role. The operations are listed in
[supported-operations.md](supported-operations.md#organizations-and-domains); what is not covered is
in [not-implemented.md](not-implemented.md).

[![Organizations: an organization's members in the admin UI](images/organizations-video.png)](https://youtu.be/SAeA5oU0xcs)

*A narrated tour: an invitation sent and accepted, a role change reaching the access token, a user of two organizations switching, automatic membership by domain, and a membership deactivated, under three minutes. [Watch on YouTube](https://youtu.be/SAeA5oU0xcs).*

![An organization's Users tab in the admin UI: members with their role, membership state and sign-ins](images/organizations-members.png)

## Organizations

**Organizations** in the admin UI lists them with their domains, SSO connection and number of
users. **Create organization** takes a name, an optional email domain and an optional external ID
(your own ID for the customer). An organization's page has five tabs:

- **Features**: the IT contact's setup link, [single sign-on](sso.md), [Directory Sync](directory-sync.md),
  the domain policy and the organization policy (below), and just-in-time provisioning.
- **Users**: the members, filtered by membership state.
- **Invites**: the pending invitations.
- **Roles**: the organization's own roles, besides the environment's ([roles-and-permissions.md](roles-and-permissions.md)).
- **Settings**: name, external ID, domains, custom metadata, and deleting the organization.

From your app, `createOrganization` takes `name`, `domain_data`, `external_id` and `metadata`.

## Members

A membership gives a user a place in one organization, with one or more roles (the environment's
default role, Member, unless you give others; [roles-and-permissions.md](roles-and-permissions.md)). A user can be a member of several organizations.

On the **Users** tab each member's menu has **Edit membership role**, **Deactivate membership**
(the user keeps the account and the membership, cannot sign in to that organization, and loses
their sessions there), **Reactivate membership** and **Remove from organization**. A role change
reaches the app at the next token refresh. **Add user** adds an existing user directly.

The API has the same: `createOrganizationMembership`, `updateOrganizationMembership`,
`deactivateOrganizationMembership`, `reactivateOrganizationMembership` and
`deleteOrganizationMembership`, and `listOrganizationMemberships` with `statuses` of `active`,
`inactive` and `pending`.

## Invitations

**Invite user** on the **Invites** tab sends an invitation by email, with the organization's name
and a role. The email is the environment's, sent through its SMTP settings. Its link goes to
TwerkOS, which sends the browser on to your app's sign-in (the application's initiate login URI)
carrying the invitation: the hosted page opens the sign-up form with the address filled in, or the
sign-in for an existing user, and the user lands in your app as a member with the invited role.

![Inviting a user from an organization's Invites tab, with a role](images/organizations-invite.png)

Invitations expire after 7 days by default (**Authentication → Features → Invitations** changes it,
from 1 to 30 days). They can be resent and revoked from the tab. From your app: `sendInvitation`
(with `expires_in_days` and `inviter_user_id`), `listInvitations`, `resendInvitation`,
`revokeInvitation`, and `acceptInvitation` or `invitation_token` on an `authenticate` call for your
own UI.

## Choosing and switching organizations

A user who belongs to several organizations chooses one on the hosted page after signing in, and
the access token carries it as `org_id`, with that membership's `role`, `roles` and `permissions`.
In the app, `authenticateWithRefreshToken` with an `organizationId` (the SDKs' `switchToOrganization`)
moves the session to another of the user's organizations.

## Domains

An organization's email domains route sign-in to its SSO connection, decide who it may take in
automatically, and are checked by Directory Sync. A domain is **verified** or **pending**:

- A domain added in the admin UI (**Create organization**, or **Settings → Add domain**) is verified
  at once, so add only domains you know the customer owns.
- A domain added with the API (`createOrganizationDomain`) is pending until the customer proves
  ownership with a DNS TXT record at `_org-domain-ownership.<domain>`, checked by
  `verifyOrganizationDomain`, or through the Admin Portal's domain verification (`adminPortal.generateLink`
  with intent `domain_verification`).

A domain belongs to one organization in an environment unless the environment's
`domain-uniqueness` setting is `off` ([extension's README](../extension/README.md)).

## Domain and organization policies

The **Features** tab has two policies:

- **Domain policy**, for users whose email is on one of the organization's included domains:
  automatic membership, which makes a user with a **verified** email on those domains a member at
  sign-in (off by default, D-57); which sign-in methods they may use; and whether they must enrol
  in MFA.
- **Organization policy**, for the members: whether members on its verified domains, and guests,
  must sign in with the organization's SSO connection, and whether members must enrol in MFA.

![The domain policy: included domains, MFA, automatic membership and allowed methods](images/organizations-domain-policy.png)

## Events

Changes send WorkOS's events, to the Events API and your webhook endpoints:
`organization.created|updated|deleted`, `organization_domain.*`,
`organization_membership.created|updated|deleted` and `invitation.created|accepted|revoked|resent`.
The admin UI's **Events** page shows them.

## Migrating organizations from WorkOS

A migration imports organizations, domains, memberships and pending invitations with their WorkOS
IDs; invitations keep their links and no email is sent ([migrating-from-workos.md](migrating-from-workos.md)).

## What differs from WorkOS

- Automatic membership stays off until you turn it on; WorkOS turns it on when the first domain is
  verified (D-57).
- An invitation is accepted by the invited address only; WorkOS's matching across a corporate
  domain is not reproduced (D-39).
- `deleteOrganization` answers 202 and is done when it returns (D-37).
- The admin UI's other differences are in [admin-ui-differences.md](admin-ui-differences.md).
- Under the hood an organization is a Phase Two organization in the environment's realm, and a
  membership is its member with organization roles; they can be seen in Keycloak's admin console
  and Phase Two's admin portal too.
