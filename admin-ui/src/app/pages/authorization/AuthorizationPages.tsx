import { useState } from "react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Button, Card, Checkbox, ConfirmDialog, FormDialog, StatusBadge, Table, TextField } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, useCursor, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";
import { PriorityDialog } from "./PriorityDialog";
import { RoleFields, type RoleDraft } from "./RoleForm";

type Role = Schemas["Role"];
type Permission = Schemas["Permission"];

export const authKeys = {
  roles: (realm: string) => ["roles", realm] as const,
  permissions: (realm: string) => ["permissions", realm] as const,
  settings: (realm: string) => ["role-settings", realm] as const,
};

/** Every permission of the environment, for the role dialogs' multi-select. */
export function useAllPermissions() {
  const { api, realm } = useEnvApi();
  return useQuery({
    queryKey: [...authKeys.permissions(realm), "all"],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/permissions", { params: { query: { limit: 100 } } })).data,
  });
}

const EMPTY: RoleDraft = { name: "", slug: "", description: "", permissions: [], more: false };

/** Roles (dashboard spec §7.1): the environment roles by priority, the default, create, edit, delete. */
export function RolesPage() {
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const [search, setSearch] = useState("");
  const [dialog, setDialog] = useState<null | "create" | "priority">(null);
  const [editing, setEditing] = useState<Role | null>(null);
  const [deleting, setDeleting] = useState<Role | null>(null);
  const roles = useQuery({
    queryKey: authKeys.roles(realm),
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/roles")),
  });
  const permissions = useAllPermissions();
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [authKeys.roles(realm)], success: "Saved" });
  const rows = (roles.data?.data ?? []).filter(
    (r) => !search || r.name.toLowerCase().includes(search.toLowerCase()) || r.slug.includes(search.toLowerCase()),
  );
  const defaultRole = roles.data?.data.find((r) => r.default);
  return (
    <>
      <PageHeader
        title="Roles"
        description="Define and manage roles that can be assigned to users within your applications."
        actions={
          <Can permission="manage_realm">
            <Button onClick={() => setDialog("priority")} data-testid="edit-priority">
              Edit priority
            </Button>
            <Button variant="primary" onClick={() => setDialog("create")} data-testid="create-role">
              Create role
            </Button>
          </Can>
        }
      />
      <Table<Role>
        rows={rows}
        loading={roles.isPending}
        rowKey={(r) => r.slug}
        search={{ value: search, onChange: setSearch, placeholder: "Search roles" }}
        rowActions={(r) => [
          { label: "Edit role", hidden: !perms.manage_realm, onSelect: () => setEditing(r) },
          {
            label: "Set as default",
            hidden: !perms.manage_realm || r.default,
            onSelect: () => void write.mutateAsync(async () => check(await api.PUT("/dashboard/roles/{slug}/default", { params: { path: { slug: r.slug } } }))),
          },
          { label: "Delete role", danger: true, hidden: !perms.manage_realm || r.default, onSelect: () => setDeleting(r) },
        ]}
        empty="No roles."
        columns={[
          {
            key: "name",
            header: "Name",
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
          { key: "permissions", header: "Permissions", render: (r) => r.permissions.length },
          { key: "priority", header: "Priority", render: (r) => <span className="text-muted">{r.priority + 1}</span> },
        ]}
      />
      <FormDialog<RoleDraft>
        open={dialog === "create"}
        onOpenChange={(o) => setDialog(o ? "create" : null)}
        title="Create role"
        initial={EMPTY}
        saveLabel="Create role"
        wide
        onSave={async (v) => {
          await write.mutateAsync(async () =>
            check(await api.POST("/dashboard/roles", { body: { name: v.name, slug: v.slug, description: v.description || undefined, permissions: v.permissions } })),
          );
          if (v.more) setTimeout(() => setDialog("create"), 0);
        }}
      >
        {(d, set, errors) => <RoleFields draft={d} set={set} errors={errors} permissions={permissions.data ?? []} editing={false} showMore />}
      </FormDialog>
      <FormDialog<RoleDraft>
        open={!!editing}
        onOpenChange={(o) => !o && setEditing(null)}
        title="Edit role"
        initial={editing ? { name: editing.name, slug: editing.slug, description: editing.description ?? "", permissions: editing.permissions } : EMPTY}
        wide
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(
              await api.PUT("/dashboard/roles/{slug}", {
                params: { path: { slug: editing!.slug } },
                body: { name: v.name, description: v.description || null, permissions: v.permissions },
              }),
            ),
          )
        }
      >
        {(d, set, errors) => <RoleFields draft={d} set={set} errors={errors} permissions={permissions.data ?? []} editing />}
      </FormDialog>
      <PriorityDialog
        open={dialog === "priority"}
        onOpenChange={(o) => setDialog(o ? "priority" : null)}
        roles={roles.data?.data ?? []}
        onSave={(slugs) => write.mutateAsync(async () => check(await api.PUT("/dashboard/roles-priority", { body: { slugs } })))}
      />
      <ConfirmDialog
        open={!!deleting}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={`Delete ${deleting?.name}`}
        consequence={`Members holding ${deleting?.name} keep their other roles; those who hold only this one move to the default role, ${defaultRole?.name ?? "the default role"}. This cannot be undone.`}
        confirmLabel="Delete role"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.DELETE("/dashboard/roles/{slug}", { params: { path: { slug: deleting!.slug } } })));
        }}
      />
    </>
  );
}

/** Permissions (dashboard spec §7.2). */
export function PermissionsPage() {
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<Permission | null>(null);
  const [deleting, setDeleting] = useState<Permission | null>(null);
  const cursor = useCursor();
  const key = authKeys.permissions(realm);
  const list = useQuery({
    queryKey: [...key, cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () => check(await api.GET("/dashboard/permissions", { params: { query: { ...cursor.cursor } } })),
  });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key, authKeys.roles(realm)], success: "Saved" });
  return (
    <>
      <PageHeader
        title="Permissions"
        description="Define and manage permissions that can gate features within your applications."
        actions={
          <Can permission="manage_realm">
            <Button variant="primary" onClick={() => setCreating(true)} data-testid="create-permission">
              Create permission
            </Button>
          </Can>
        }
      />
      <Table<Permission>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(p) => p.slug}
        page={cursor.page(list.data?.list_metadata)}
        rowActions={(p) => [
          { label: "Edit permission", hidden: !perms.manage_realm, onSelect: () => setEditing(p) },
          { label: "Delete permission", danger: true, hidden: !perms.manage_realm, onSelect: () => setDeleting(p) },
        ]}
        empty="No permissions yet."
        columns={[
          {
            key: "name",
            header: "Name",
            render: (p) => (
              <span>
                <span className="font-medium">{p.name}</span>
                {p.description && <span className="block text-xs text-muted">{p.description}</span>}
              </span>
            ),
          },
          { key: "slug", header: "Slug", render: (p) => <span className="rounded-md border border-line bg-well px-1.5 py-0.5 font-mono text-xs">{p.slug}</span> },
        ]}
      />
      <FormDialog
        open={creating}
        onOpenChange={setCreating}
        title="Create permission"
        initial={{ name: "", slug: "", description: "", more: false }}
        saveLabel="Create permission"
        onSave={async (v) => {
          await write.mutateAsync(async () => check(await api.POST("/dashboard/permissions", { body: { name: v.name, slug: v.slug, description: v.description || undefined } })));
          if (v.more) setTimeout(() => setCreating(true), 0);
        }}
      >
        {(d, set, errors) => (
          <>
            <TextField label="Name" value={d.name} onChange={(e) => set({ ...d, name: e.target.value })} error={errors.name} autoFocus />
            <TextField
              label="Slug"
              placeholder="billing:manage"
              value={d.slug}
              onChange={(e) => set({ ...d, slug: e.target.value })}
              error={errors.slug}
              hint="Letters, numbers and - . : _ *; cannot be changed later."
            />
            <TextField label="Description" value={d.description} onChange={(e) => set({ ...d, description: e.target.value })} />
            <Checkbox label="Create more" checked={d.more} onChange={(v) => set({ ...d, more: v })} />
          </>
        )}
      </FormDialog>
      <FormDialog
        open={!!editing}
        onOpenChange={(o) => !o && setEditing(null)}
        title="Edit permission"
        initial={{ name: editing?.name ?? "", description: editing?.description ?? "" }}
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(await api.PUT("/dashboard/permissions/{slug}", { params: { path: { slug: editing!.slug } }, body: { name: v.name, description: v.description || null } })),
          )
        }
      >
        {(d, set, errors) => (
          <>
            <TextField label="Name" value={d.name} onChange={(e) => set({ ...d, name: e.target.value })} error={errors.name} />
            <TextField label="Slug" value={editing?.slug ?? ""} disabled hint="The slug cannot be changed." />
            <TextField label="Description" value={d.description} onChange={(e) => set({ ...d, description: e.target.value })} />
          </>
        )}
      </FormDialog>
      <ConfirmDialog
        open={!!deleting}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={`Delete ${deleting?.slug}`}
        consequence="The permission is removed from every role that has it."
        confirmLabel="Delete permission"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.DELETE("/dashboard/permissions/{slug}", { params: { path: { slug: deleting!.slug } } })));
        }}
      />
    </>
  );
}

/** Configuration (dashboard spec §7.3): multiple roles. */
export function AuthorizationConfigurationPage() {
  const { api, realm } = useEnvApi();
  const [open, setOpen] = useState(false);
  const settings = useQuery({
    queryKey: authKeys.settings(realm),
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/settings/roles")),
  });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [authKeys.settings(realm), authKeys.roles(realm)], success: "Saved" });
  const on = settings.data?.multiple_roles ?? false;
  return (
    <>
      <PageHeader title="Configuration" description="How roles apply to organization members." />
      <Card
        title="Multiple roles"
        badge={<StatusBadge tone={on ? "success" : "neutral"}>{on ? "Enabled" : "Disabled"}</StatusBadge>}
        description="Allow users to have multiple roles within an organization. When on, a member's permissions are the union of their roles, and priority decides only which role is reported first."
        actions={
          <Can permission="manage_realm">
            <Button size="sm" onClick={() => setOpen(true)} data-testid="edit-multiple-roles">
              Edit
            </Button>
          </Can>
        }
      />
      <FormDialog
        open={open}
        onOpenChange={setOpen}
        title="Multiple roles"
        description="Changing this updates every membership that holds several roles and emits an organization_membership.updated event for each. Turning it off keeps each membership's highest-priority role."
        initial={{ multiple_roles: on }}
        onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/roles", { body: v })))}
      >
        {(d, set) => (
          <Checkbox testId="multiple-roles" label="Allow users to have multiple roles within an organization." checked={d.multiple_roles} onChange={(x) => set({ multiple_roles: x })} />
        )}
      </FormDialog>
    </>
  );
}
