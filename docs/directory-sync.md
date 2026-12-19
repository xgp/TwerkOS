# Directory Sync

An organization's identity provider (Okta, Entra ID or any SCIM 2.0 client) provisions its users and
groups into TwerkOS over SCIM, on the same URL format WorkOS gives it. Your application reads them
through the WorkOS API's `directorySync` methods and `dsync.*` events, unchanged. The operations are
listed in [supported-operations.md](supported-operations.md#directory-sync); what is not covered is in
[not-implemented.md](not-implemented.md).

[![Directory Sync: an organization's members provisioned by its directory, active, pending and inactive](images/directory-sync-video.png)](https://youtu.be/KTgUUGqxK2Y)

*A narrated tour: setup in the admin UI, the IT admin's wizard, Okta's changes arriving, and a
directory migrated from WorkOS, three and a half minutes. [Watch on YouTube](https://youtu.be/KTgUUGqxK2Y).*

Under the hood the SCIM endpoint is the organization's endpoint in Phase Two's keycloak-orgs
(keycloak-scim-server 1.10.0.2), with TwerkOS's provider in front of it. TwerkOS keeps WorkOS's
directory users, groups, IDs, tokens and events; the Keycloak user and the organization membership
follow from them.

## Set up a directory

An organization has one directory. Make it in one of two ways:

- **In the admin UI.** Open the organization; its Features card has Directory Sync with **Set up**.
  Give the directory a name and type (Okta, Entra ID or generic SCIM). The directory starts
  `unlinked`, with no token, and answers 401 until it has one. On its page, open **Tokens** and
  generate a token. The value (`se_…`) is shown once; TwerkOS keeps only a hash. A directory has at
  most two tokens, so you can rotate one without a gap. Through the admin UI's API this is
  `POST /dashboard/organizations/{id}/directory` and `POST /dashboard/directories/{id}/tokens`.
- **Through the Admin Portal.** `adminPortal.generateLink` with intent `dsync` gives the
  organization's IT admin a link to Phase Two's idp-wizard: the SCIM wizard for the directory's type,
  or, before a directory exists, the wizard's provider list (Okta and Entra ID offer SCIM there; the
  same list sets up single sign-on, [sso.md](sso.md)). The
  wizard sets up the organization's SCIM endpoint with its own shared secret, which TwerkOS accepts
  beside its own tokens. The wizard's first step reads whether SCIM is enabled; keycloak-orgs answers
  that to a realm manager only, so on the environment's hostname TwerkOS answers it for the
  organization's admin. A directory made this way is `generic scim v2.0` until Okta's first request
  names it, or until you change the type on the directory's **Settings** tab.

The directory's page shows its **Endpoint**: `https://<environment hostname>/scim/v2.0/<key>`, the
same format as WorkOS's SCIM URLs. The IdP uses that URL as its SCIM base URL (Okta's *SCIM connector
base URL*, Entra ID's *Tenant URL*) and the token as its bearer token. The **Phase Two endpoint**
(`/realms/<realm>/scim/v2/organizations/<organization ID>/`) reaches the same server; use the WorkOS
URL, because Phase Two's group model drops a group's `externalId`.

The directory turns `validating` once it has a token and `linked` on the IdP's first successful
write (`dsync.activated`).

## Okta

Use a SCIM 2.0 app with bearer-token authentication (Okta's *SCIM 2.0 Test App (OAuth Bearer Token)*
or your own app integration):

1. Set the SCIM connector base URL to the directory's endpoint, the unique identifier field to
   `userName`, and the authentication to an HTTP header with the directory's token.
2. Turn on *Create Users*, *Update User Attributes* and *Deactivate Users*.
3. Assign people and push groups.

Okta sends its own user ID (`00u…`) as `externalId`, which an Okta directory requires: it refuses any
other value, and a user without one, with WorkOS's 400 `invalidValue`. When Okta deactivates or
unassigns a user, the directory user is removed (`dsync.user.deleted`), as on WorkOS, and assigning
them again makes a new directory user.

## Entra ID

Use a non-gallery enterprise application with provisioning set to *Automatic*:

1. Set the *Tenant URL* to the directory's endpoint and the *Secret Token* to the directory's token.
2. In the user attribute mappings, map **`externalId` from `objectId`**. Entra ID's default maps it
   from `mailNickname`; an Entra ID directory requires a GUID, so with the default every user is
   refused with WorkOS's 400 `invalidValue`, as on WorkOS.
3. Set the scope (assigned users and groups is usual) and start provisioning, or provision on demand.

Entra ID turns a user off with `active: false`; with the default setting the directory user is
removed (see [inactive users](#inactive-users)). A create that names an existing user's `externalId`
updates that user, as WorkOS does for Entra ID.

## Generic SCIM

Any SCIM 2.0 client that sends a bearer token works with a generic directory. The rules are
WorkOS's: `userName` is required and unique in the directory in any case; a user needs a usable email
(a primary, work or home `emails` entry, or an email as `userName`); an active user's email is unique;
a group's `externalId`, else its name, is unique when the group is created. Error bodies and status
codes follow what WorkOS's SCIM server answers.

## Users who already exist

Directory users are always environment users: each has a Keycloak user and a `directory_managed`
membership in the organization, as on WorkOS with Directory Provisioning on. They cannot sign in
until they have a password, a social login or the organization's SSO connection.

A new user whose email is on one of the organization's verified domains becomes an active member.
Anyone else becomes a **pending** member and is sent an invitation email ([organizations.md](organizations.md#invitations)), as WorkOS does: the
membership is `pending` (`organization_membership.created`, then `invitation.created`) and becomes
active when the user accepts the invitation. The directory user is active from the start either way.
While the membership is pending the user is not a member for sign-in, and the membership API cannot
reactivate it. When the IdP deactivates or deletes a pending user, the membership is deleted and the
invitation revoked; when it reactivates or creates them again, they get a new pending membership and
invitation.

When the IdP deactivates or deletes an active member, the membership becomes inactive, the user's
sessions in the organization end and the membership's role goes back to the default role. When the
IdP reactivates them, the membership is active again with the role it had, then the directory's
group mappings apply. Deleting a directory leaves its members as they are, no longer
directory-managed, and emits no `organization_membership` events. If the organization verifies the user's domain later, the IdP's next write for that user
makes the membership active. Members provisioned before TwerkOS added this stay active.

A SCIM create for an address that already has a user links to that user when they are already a
member of the organization (a directory set up again finds its members) or their email is on one of
the organization's verified domains. Their name and email stay theirs. Anyone else is refused with
409, so an IdP cannot claim an unrelated user of the environment by email.

## Roles from groups

Until the directory maps a group, its members' roles are set as any membership's (the default role,
the API, the admin UI). On the directory's **Role assignment** tab, map groups to roles. From the
first mapping on, the directory decides its members' roles: the highest-priority role among their
groups' roles (all of them when the environment allows multiple roles), or the default role when
none of their groups is mapped. Roles are recomputed when the IdP changes a user or a mapped group's
members, and when a mapping changes; each change emits `organization_membership.updated`. While the
directory maps groups, the admin UI does not offer to edit those memberships' roles.

A directory user's `role` and `roles` in the WorkOS API are the directory's: its groups' mapped
roles, or the default role when none applies, also before the first mapping, as on WorkOS. A mapping
change alone moves them at once and emits `dsync.user.updated` with the earlier role in
`previous_attributes`. Clearing the directory's last mapping puts its members back on the default
role.

Removing a directory-managed membership is refused with 422
`organization_membership_directory_managed`, as on WorkOS: the IdP owns it.

## Custom attributes

A directory user's `custom_attributes` come from mappings of a name to a SCIM path. Set them for the
environment on **Authentication → Directory Sync** and override them per directory on its
**Attributes** tab. WorkOS's predefined names (`department_name`, `job_title`, `manager_id`,
`employee_number` and the others) need no path. Values are computed when the IdP writes the user, so a
changed mapping reaches a user on the IdP's next write of them.

## Inactive users

**Authentication → Directory Sync** also sets what an IdP's deactivation (`active: false`) does:

- **Delete** (the default, as WorkOS for environments made since October 2023): the directory user
  is removed (`dsync.user.deleted`); a later reactivation makes a new `directory_user_…` ID.
- **Keep**: the directory user stays with `state: inactive` (`dsync.user.updated`).

Either way the membership becomes `inactive`, the user's sessions in the organization end, and the
Keycloak user stays enabled. An Okta directory removes the user whatever the setting, as WorkOS does.

## Events

The IdP's writes emit WorkOS's events, one per real change: `dsync.activated`,
`dsync.user.created/updated/deleted`, `dsync.group.created/updated/deleted` and
`dsync.group.user_added/user_removed`; deleting a directory emits `dsync.deleted`. Token changes emit
`dsync.token.created/revoked` on the Events API only, not on webhooks, as on WorkOS. A user
write that changes the membership also emits `organization_membership.created` or `.updated`. The
directory's **Events** tab lists its organization's `dsync.*` events since the directory was made.

## Deleting a directory

`directorySync.deleteDirectory`, or the directory's **Delete** tab. The directory, its directory users
and groups and its tokens go, with `dsync.deleted`; the members stay in the organization with their
status and roles, no longer directory-managed.

## Migrating a directory from WorkOS

A migration imports each SCIM directory with its `directory_`, `directory_user_` and
`directory_group_` IDs and keeps it current from WorkOS's events until the IdP writes to TwerkOS.
The IdP admin then changes only the SCIM base URL, as long as TwerkOS learns the IdP's existing WorkOS
token: it checks a token it does not know against WorkOS the first time the IdP sends it, or you
enter the token yourself. Migration → Directories tracks each directory. The steps are in
[migrating-from-workos.md](migrating-from-workos.md).

## What differs from WorkOS

- One directory per organization, SCIM only: no Google Workspace, HRIS or file directories, no
  `POST /directories/{id}/sync`, and no OAuth client-credentials authentication for SCIM.
- Directory users are always environment users (above), even for applications that use Directory
  Sync without AuthKit.
- The IT admin's setup screens are idp-wizard's, not WorkOS's Admin Portal.
- Pending members and deprovisioning follow WorkOS's Directory Provisioning documentation, not
  observed behaviour (WorkOS support enables that feature). Where the documentation is silent (a
  domain verified later, the invitation's role and expiry, event order), TwerkOS's choices are
  above.
- WorkOS copies directory-provided names to a user's profile only when the organization has domain
  capture on for the user's email domain. TwerkOS lets the organization whose directory created the
  user write the profile.
- Group-to-role mapping and its recomputation follow WorkOS's documented rules and what its dashboard
  does to directory users; where neither says (when a directory starts deciding a membership's
  roles, what a priority change does), the choices are TwerkOS's.
- The admin UI's directory pages differ from WorkOS's dashboard as listed in
  [admin-ui-differences.md](admin-ui-differences.md).
