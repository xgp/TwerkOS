# Roles and permissions

Who can do what in your app: permissions are the slugs your code checks, roles are sets of
permissions, and every organization membership has one or more roles. TwerkOS keeps WorkOS's role
model (environment roles, organization roles, priority and the default role), and the access token
carries the member's `role`, `roles` and `permissions` for the session's organization. Your app uses
the WorkOS SDK as it does today. The operations are listed in
[supported-operations.md](supported-operations.md#roles-and-permissions).

[![Roles and permissions: the Roles page in the admin UI](images/roles-and-permissions-video.png)](https://youtu.be/k8I9XWm9atw)

*A narrated tour: a permission given to the Admin role and reaching the app's token, an organization's own role, role priority and the multiple roles setting, two and a half minutes. [Watch on YouTube](https://youtu.be/k8I9XWm9atw).*

![The Roles page in the admin UI: Admin and Member with their permissions and priority](images/roles-and-permissions-roles.png)

## Permissions

**Authorization → Permissions** lists the environment's permissions. A permission has a name, a
slug (such as `billing:manage`, letters, numbers and `-_.:`, fixed once made) and a description.
Your code checks the slug; the role it comes from does not matter to it.

From your app or a setup script: `createPermission`, `listPermissions`, `updatePermission`,
`deletePermission`.

## Environment roles

**Authorization → Roles** lists the environment's roles, which apply in every organization. A new
environment has **Member**, the default role, which every new membership gets unless it is given
others. **Create role** and **Edit role** take a name, a slug and the role's permissions; the menu
also has **Set as default** and **Delete role**. Deleting a role moves members who held only that
role to the default role (D-59); the default role cannot be deleted.

![Editing a role: its name, slug, description and permissions](images/roles-and-permissions-edit-role.png)

A permission added to a role reaches every member with that role at their next token: a session
refresh, or the next sign-in.

## Organization roles

A customer that needs a role of its own gets an organization role: the organization's **Roles** tab,
**Create custom role**. Its slug starts with `org-`, and only that organization has it. The tab
lists the environment's roles too, which are edited on the Authorization page.

![An organization's Roles tab: environment roles and its own Finance role](images/roles-and-permissions-organization-roles.png)

From the API: `createOrganizationRole`, `setOrganizationRolePermissions` and the others under
`/authorization/organizations/{id}/roles`. Deleting an organization role that members hold is
refused by the API (409, as WorkOS does) and moves the holders to the default role in the admin UI.

## Assigning roles

An organization's **Users** tab sets a member's roles (**Edit membership role**); so do
`createOrganizationMembership` and `updateOrganizationMembership` with `role_slug` or `role_slugs`,
an invitation's role ([organizations.md](organizations.md#invitations)), and Directory Sync's group
mappings ([directory-sync.md](directory-sync.md)).

A member can hold several roles while **Authorization → Configuration → Multiple roles** is on (the
default). Turning it off keeps each membership's highest-priority role.

## Priority and the access token

**Edit priority** orders the roles, highest first. The access token's `role`, and the membership's
`role` in the API, is the member's highest role by that order; `roles` lists all of them, and
`permissions` is every permission they grant together. An organization follows the environment's
order until its own is saved from its Roles tab (**Edit priority**), which places its custom roles
among the environment's; until then its custom roles rank just above the default role.

The claims, for a member of Acme with Member and Acme's Finance role:

```json
{
  "org_id": "org_01…",
  "role": "org-finance",
  "roles": ["org-finance", "member"],
  "permissions": ["billing:manage", "projects:read"]
}
```

Your check is on the access token, which the SDKs decode:

```js
const { permissions } = decodeJwt(session.accessToken);
if (!permissions.includes('billing:manage')) return forbidden();
```

## Events

Changes send `permission.created|updated|deleted`, `role.created|updated|deleted` and
`organization_role.created|updated|deleted`, and a role change on a membership sends
`organization_membership.updated`, to the Events API and your webhook endpoints.

## Migrating roles from WorkOS

A migration imports permissions, environment roles and organization roles with their IDs and
slugs, and memberships with their roles ([migrating-from-workos.md](migrating-from-workos.md)).

## What differs from WorkOS

- The WorkOS API cannot delete an environment role (WorkOS has no such route); the admin UI can
  (D-59).
- The admin UI's other differences are in [admin-ui-differences.md](admin-ui-differences.md).
- Under the hood an environment role is a realm role of the environment's realm, mirrored into every
  Phase Two organization, and an organization role is that organization's own role; permissions are
  stored by TwerkOS.
