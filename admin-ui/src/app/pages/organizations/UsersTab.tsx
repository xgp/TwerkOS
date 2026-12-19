import { useState } from "react";
import { useNavigate } from "react-router";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Button, ConfirmDialog, StatusBadge, Table, initials, type RowAction } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { METHOD_LABEL, check, displayName, formatDate, useCursor, useEnvApi, useWrite } from "../../api";
import { useOrg } from "./OrganizationPage";
import { orgKeys, useOrgRoles, type Membership } from "./queries";
import { AddUsersDialog } from "./AddUsersDialog";
import { RoleDialog } from "./RoleDialog";
import { ManagedBadge } from "../directories/ManagedBadge";
import { roleEditable } from "../directories/directory";

const STATUS_TONE = { active: "success", inactive: "neutral", pending: "warning" } as const;
const STATUS_LABEL = { active: "Active", inactive: "Inactive", pending: "Pending" } as const;

/**
 * Users tab (dashboard spec §4.7). Invited addresses with no account yet are Pending rows built from
 * their invitation (D-31); their menu offers Resend and Revoke.
 */
export function UsersTab() {
  const org = useOrg();
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const perms = usePermissions();
  const roles = useOrgRoles(org.id);
  const [search, setSearch] = useState("");
  const [statuses, setStatuses] = useState<string[]>([]);
  const [adding, setAdding] = useState(false);
  const [editing, setEditing] = useState<Membership | null>(null);
  const [confirm, setConfirm] = useState<{ kind: "deactivate" | "remove" | "revoke"; m: Membership } | null>(null);
  const cursor = useCursor();
  const key = [...orgKeys.one(realm, org.id), "members"];
  const list = useQuery({
    queryKey: [...key, search, statuses, cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () =>
      check(
        await api.GET("/dashboard/organizations/{id}/members", {
          params: {
            path: { id: org.id },
            query: { search: search || undefined, statuses: statuses.length ? (statuses as Array<"active" | "inactive" | "pending">) : undefined, ...cursor.cursor },
          },
        }),
      ),
  });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key, orgKeys.one(realm, org.id), orgKeys.all(realm)] });
  const roleName = (slug: string) => roles.data?.data.find((r) => r.slug === slug)?.name ?? slug;
  const p = (mid: string) => ({ params: { path: { id: org.id, membershipId: mid } } });

  const actions = (m: Membership): Array<RowAction<Membership>> => {
    const canWrite = !!perms.manage_users;
    if (m.status === "pending")
      return [
        { label: "View user details", onSelect: () => navigate(`/${envId}/users/${m.user!.id}`), hidden: !m.user },
        {
          label: "Resend invitation",
          hidden: !canWrite || !m.invitation_id,
          onSelect: () => void write.mutateAsync(async () => check(await api.POST("/dashboard/invitations/{id}/resend", { params: { path: { id: m.invitation_id! } } }))),
        },
        { label: m.user ? "Remove from organization" : "Revoke invitation", danger: true, hidden: !canWrite, onSelect: () => setConfirm({ kind: m.user ? "remove" : "revoke", m }) },
      ];
    return [
      { label: "View user details", onSelect: () => navigate(`/${envId}/users/${m.user!.id}`) },
      { label: "Edit membership role", hidden: !canWrite || !roleEditable(m), onSelect: () => setEditing(m) },
      m.status === "active"
        ? { label: "Deactivate membership", hidden: !canWrite, onSelect: () => setConfirm({ kind: "deactivate", m }) }
        : {
            label: "Reactivate membership",
            hidden: !canWrite,
            onSelect: () => void write.mutateAsync(async () => check(await api.POST("/dashboard/organizations/{id}/members/{membershipId}/reactivate", p(m.id)))),
          },
      { label: "Remove from organization", danger: true, hidden: !canWrite, onSelect: () => setConfirm({ kind: "remove", m }) },
    ];
  };

  return (
    <>
      <Table<Membership>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(m) => m.id}
        search={{ value: search, onChange: (v) => { setSearch(v); cursor.reset(); }, placeholder: "Search by name or email" }}
        filters={[
          {
            key: "membership",
            label: "Membership",
            options: [
              { value: "active", label: "Active" },
              { value: "inactive", label: "Inactive" },
              { value: "pending", label: "Pending" },
            ],
            selected: statuses,
            onChange: (s) => { setStatuses(s); cursor.reset(); },
          },
        ]}
        toolbar={
          <Can permission="manage_users">
            <Button variant="primary" onClick={() => setAdding(true)} data-testid="add-user">
              Add user
            </Button>
          </Can>
        }
        page={cursor.page(list.data?.list_metadata)}
        rowActions={actions}
        empty="This organization has no users"
        columns={[
          {
            key: "user",
            header: "User",
            render: (m) => (
              <span className="flex items-center gap-2.5">
                <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full border border-line bg-subtle text-[11px] font-semibold">
                  {initials(m.user ? displayName(m.user) : m.email)}
                </span>
                <span className="min-w-0">
                  <span className="block truncate font-medium">{m.email}</span>
                  {m.user && displayName(m.user) !== m.email && <span className="block truncate text-xs text-muted">{displayName(m.user)}</span>}
                </span>
              </span>
            ),
          },
          {
            key: "auth",
            header: "Authentication",
            render: (m) =>
              m.user && m.user.authentication_methods.length ? (
                <span className="text-muted">{m.user.authentication_methods.map((x) => METHOD_LABEL[x] ?? x).join(", ")}</span>
              ) : (
                <span className="text-muted">None</span>
              ),
          },
          { key: "role", header: "Role", render: (m) => m.roles.map((r) => roleName(r.slug)).join(", ") },
          {
            key: "membership",
            header: "Membership",
            render: (m) => (
              <span className="flex flex-wrap items-center gap-1.5">
                <StatusBadge tone={STATUS_TONE[m.status]}>{STATUS_LABEL[m.status]}</StatusBadge>
                <ManagedBadge m={m} />
              </span>
            ),
          },
          { key: "signins", header: "Sign-ins", render: (m) => m.user?.sign_in_count ?? 0 },
          { key: "last", header: "Last sign-in", render: (m) => <span className="text-muted">{formatDate(m.user?.last_sign_in_at)}</span> },
          { key: "created", header: "Created", render: (m) => <span className="text-muted">{formatDate(m.created_at)}</span> },
        ]}
      />
      <AddUsersDialog open={adding} onOpenChange={setAdding} org={org} onAdded={() => void write.mutateAsync(async () => undefined)} />
      {editing && roles.data && (
        <RoleDialog
          open
          onOpenChange={(o) => !o && setEditing(null)}
          roles={roles.data.data}
          multiple={roles.data.multiple_roles}
          current={editing.roles.map((r) => r.slug)}
          onSave={async (slugs) => {
            await write.mutateAsync(async () =>
              check(await api.PUT("/dashboard/organizations/{id}/members/{membershipId}", { ...p(editing.id), body: { role_slugs: slugs } })),
            );
          }}
        />
      )}
      <ConfirmDialog
        open={!!confirm}
        onOpenChange={(o) => !o && setConfirm(null)}
        destructive={confirm?.kind !== "deactivate"}
        title={
          confirm?.kind === "deactivate" ? "Deactivate membership" : confirm?.kind === "revoke" ? "Revoke invitation" : "Remove from organization"
        }
        consequence={
          confirm?.kind === "deactivate"
            ? `${confirm.m.email} keeps the membership but cannot sign in to ${org.name} until it is reactivated. Their sessions in this organization end.`
            : confirm?.kind === "revoke"
              ? `The invitation of ${confirm.m.email} can no longer be accepted.`
              : `${confirm?.m.email} will no longer be a member of ${org.name}.`
        }
        confirmLabel={confirm?.kind === "deactivate" ? "Deactivate" : confirm?.kind === "revoke" ? "Revoke" : "Remove"}
        onConfirm={async () => {
          const c = confirm!;
          await write.mutateAsync(async () => {
            if (c.kind === "deactivate") return check(await api.POST("/dashboard/organizations/{id}/members/{membershipId}/deactivate", p(c.m.id)));
            return check(await api.DELETE("/dashboard/organizations/{id}/members/{membershipId}", p(c.m.id)));
          });
        }}
      />
    </>
  );
}
