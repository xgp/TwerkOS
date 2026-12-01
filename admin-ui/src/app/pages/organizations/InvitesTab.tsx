import { useState } from "react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Button, ConfirmDialog, FormDialog, SelectField, StatusBadge, Table, TextField, initials } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, formatDate, useCursor, useEnvApi, useWrite } from "../../api";
import { useOrg } from "./OrganizationPage";
import { orgKeys, useOrgRoles, type Invitation } from "./queries";

const TONE = { pending: "warning", accepted: "success", expired: "neutral", revoked: "neutral" } as const;
const LABEL = { pending: "Pending", accepted: "Accepted", expired: "Expired", revoked: "Revoked" } as const;

/** Invites tab (dashboard spec §4.8): the organization's invitations, Invite user, Resend and Revoke. */
export function InvitesTab() {
  const org = useOrg();
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const roles = useOrgRoles(org.id);
  const [search, setSearch] = useState("");
  const [inviting, setInviting] = useState(false);
  const [revoking, setRevoking] = useState<Invitation | null>(null);
  const cursor = useCursor();
  const key = [...orgKeys.one(realm, org.id), "invitations"];
  const list = useQuery({
    queryKey: [...key, search, cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () =>
      check(await api.GET("/dashboard/organizations/{id}/invitations", { params: { path: { id: org.id }, query: { search: search || undefined, ...cursor.cursor } } })),
  });
  const membersKey = [...orgKeys.one(realm, org.id), "members"];
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key, membersKey] });
  const def = roles.data?.data.find((r) => r.default)?.slug ?? "member";
  return (
    <>
      <Table<Invitation>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(i) => i.id}
        search={{ value: search, onChange: (v) => { setSearch(v); cursor.reset(); }, placeholder: "Search by email" }}
        toolbar={
          <Can permission="manage_users">
            <Button variant="primary" onClick={() => setInviting(true)} data-testid="invite-user">
              Invite user
            </Button>
          </Can>
        }
        page={cursor.page(list.data?.list_metadata)}
        rowActions={(i) => [
          {
            label: "Resend invitation",
            hidden: !perms.manage_users || i.state !== "pending",
            onSelect: () =>
              void write
                .mutateAsync(async () => check(await api.POST("/dashboard/invitations/{id}/resend", { params: { path: { id: i.id } } })))
                .catch(() => {}),
          },
          { label: "Revoke invitation", danger: true, hidden: !perms.manage_users || i.state !== "pending", onSelect: () => setRevoking(i) },
        ]}
        empty="No invitations yet."
        columns={[
          {
            key: "email",
            header: "Email",
            render: (i) => (
              <span className="flex items-center gap-2.5">
                <span className="flex h-7 w-7 items-center justify-center rounded-full border border-line bg-subtle text-[11px] font-semibold">{initials(i.email)}</span>
                <span className="font-medium">{i.email}</span>
              </span>
            ),
          },
          { key: "state", header: "Status", render: (i) => <StatusBadge tone={TONE[i.state]}>{LABEL[i.state]}</StatusBadge> },
          { key: "created", header: "Created", render: (i) => <span className="text-muted">{formatDate(i.created_at)}</span> },
        ]}
      />
      <FormDialog
        open={inviting}
        onOpenChange={setInviting}
        title="Invite user"
        description="An invitation will be sent to this email address with a link to complete their account and/or join the organization."
        initial={{ email: "", role_slug: def }}
        saveLabel="Send invite"
        onSave={async (v) => {
          await write.mutateAsync(async () =>
            check(await api.POST("/dashboard/organizations/{id}/invitations", { params: { path: { id: org.id } }, body: { email: v.email, role_slug: v.role_slug } })),
          );
        }}
      >
        {(d, set, errors) => (
          <>
            <TextField label="Email address" type="email" value={d.email} onChange={(e) => set({ ...d, email: e.target.value })} error={errors.email} autoFocus />
            <TextField label="Organization" value={org.name} readOnly disabled />
            <SelectField
              label="Role"
              value={d.role_slug}
              onChange={(e) => set({ ...d, role_slug: e.target.value })}
              options={(roles.data?.data ?? []).map((r) => ({ value: r.slug, label: r.default ? `${r.name} (default)` : r.name }))}
              error={errors.role_slug}
            />
          </>
        )}
      </FormDialog>
      <ConfirmDialog
        open={!!revoking}
        onOpenChange={(o) => !o && setRevoking(null)}
        title="Revoke invitation"
        consequence={`The invitation of ${revoking?.email} can no longer be accepted.`}
        confirmLabel="Revoke"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.POST("/dashboard/invitations/{id}/revoke", { params: { path: { id: revoking!.id } } })));
        }}
      />
    </>
  );
}
