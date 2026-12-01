import { useState } from "react";
import { Link } from "react-router";
import { Button, ConfirmDialog, FormDialog, StatusBadge, Table } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, useEnvApi, useWrite, type Schemas } from "../../api";
import { useOrg } from "./OrganizationPage";
import { orgKeys, useOrgRoles } from "./queries";
import { PriorityDialog } from "../authorization/PriorityDialog";
import { RoleFields, type RoleDraft } from "../authorization/RoleForm";
import { useAllPermissions } from "../authorization/AuthorizationPages";

type Role = Schemas["RoleChoice"];

/**
 * Roles tab (dashboard spec §4.12): the roles members can hold, by the priority that applies here;
 * custom roles (slug prefixed org-) and the organization's own priority list.
 */
export function RolesTab() {
  const org = useOrg();
  const { api, realm, envId } = useEnvApi();
  const perms = usePermissions();
  const roles = useOrgRoles(org.id);
  const permissions = useAllPermissions();
  const [types, setTypes] = useState<string[]>([]);
  const [dialog, setDialog] = useState<null | "create" | "priority">(null);
  const [editing, setEditing] = useState<Role | null>(null);
  const [deleting, setDeleting] = useState<Role | null>(null);
  const key = [...orgKeys.one(realm, org.id), "roles"];
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key, [...orgKeys.one(realm, org.id), "members"]], success: "Saved" });
  const p = (slug: string) => ({ params: { path: { id: org.id, slug } } });
  const rows = (roles.data?.data ?? []).filter((r) => types.length === 0 || types.includes(r.type));
  return (
    <>
      <Table<Role>
        rows={rows}
        loading={roles.isPending}
        rowKey={(r) => r.slug}
        filters={[
          {
            key: "type",
            label: "Role type",
            options: [
              { value: "OrganizationRole", label: "Custom roles" },
              { value: "EnvironmentRole", label: "Environment roles" },
            ],
            selected: types,
            onChange: setTypes,
          },
        ]}
        toolbar={
          <Can permission="manage_realm">
            <Button onClick={() => setDialog("priority")} data-testid="org-edit-priority">
              Edit priority
            </Button>
            <Button variant="primary" onClick={() => setDialog("create")} data-testid="create-custom-role">
              Create custom role
            </Button>
          </Can>
        }
        rowActions={(r) =>
          r.type === "EnvironmentRole"
            ? []
            : [
                { label: "Edit role", hidden: !perms.manage_realm, onSelect: () => setEditing(r) },
                { label: "Delete role", danger: true, hidden: !perms.manage_realm, onSelect: () => setDeleting(r) },
              ]
        }
        empty="No roles."
        columns={[
          {
            key: "name",
            header: "Role",
            render: (r) => (
              <span>
                <span className="font-medium">{r.name}</span>
                {r.default && (
                  <span className="ml-2">
                    <StatusBadge>Default</StatusBadge>
                  </span>
                )}
                {r.description && <span className="block text-xs text-muted">{r.description}</span>}
              </span>
            ),
          },
          { key: "slug", header: "Slug", render: (r) => <span className="rounded-md border border-line bg-well px-1.5 py-0.5 font-mono text-xs">{r.slug}</span> },
          { key: "type", header: "Type", render: (r) => <span className="text-muted">{r.type === "EnvironmentRole" ? "Environment role" : "Custom role"}</span> },
          { key: "permissions", header: "Permissions", render: (r) => r.permissions?.length ?? 0 },
          {
            key: "edit",
            header: "",
            render: (r) =>
              r.type === "EnvironmentRole" ? (
                <Link to={`/${envId}/authorization`} className="text-xs text-muted hover:text-ink">
                  Edit in Roles
                </Link>
              ) : null,
          },
        ]}
      />
      {roles.data?.own_priority === false && (
        <p className="mt-2 text-xs text-muted">This organization follows the environment's role priority until you edit its own.</p>
      )}
      <FormDialog<RoleDraft>
        open={dialog === "create"}
        onOpenChange={(o) => setDialog(o ? "create" : null)}
        title="Create custom role"
        initial={{ name: "", slug: "org-", description: "", permissions: [], more: false }}
        saveLabel="Create role"
        wide
        onSave={async (v) => {
          await write.mutateAsync(async () =>
            check(
              await api.POST("/dashboard/organizations/{id}/roles", {
                params: { path: { id: org.id } },
                body: { name: v.name, slug: v.slug, description: v.description || undefined, permissions: v.permissions },
              }),
            ),
          );
          if (v.more) setTimeout(() => setDialog("create"), 0);
        }}
      >
        {(d, set, errors) => <RoleFields draft={d} set={set} errors={errors} permissions={permissions.data ?? []} editing={false} prefix="org-" showMore />}
      </FormDialog>
      <FormDialog<RoleDraft>
        open={!!editing}
        onOpenChange={(o) => !o && setEditing(null)}
        title="Edit role"
        initial={editing ? { name: editing.name, slug: editing.slug, description: editing.description ?? "", permissions: editing.permissions ?? [] } : { name: "", slug: "", description: "", permissions: [] }}
        wide
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(await api.PUT("/dashboard/organizations/{id}/roles/{slug}", { ...p(editing!.slug), body: { name: v.name, description: v.description || null, permissions: v.permissions } })),
          )
        }
      >
        {(d, set, errors) => <RoleFields draft={d} set={set} errors={errors} permissions={permissions.data ?? []} editing />}
      </FormDialog>
      <PriorityDialog
        open={dialog === "priority"}
        onOpenChange={(o) => setDialog(o ? "priority" : null)}
        roles={roles.data?.data ?? []}
        onSave={(slugs) => write.mutateAsync(async () => check(await api.PUT("/dashboard/organizations/{id}/roles-priority", { params: { path: { id: org.id } }, body: { slugs } })))}
      />
      <ConfirmDialog
        open={!!deleting}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={`Delete ${deleting?.name}`}
        consequence={`Members holding ${deleting?.name} move to the default role if they hold no other. This cannot be undone.`}
        confirmLabel="Delete role"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.DELETE("/dashboard/organizations/{id}/roles/{slug}", p(deleting!.slug))));
        }}
      />
    </>
  );
}
