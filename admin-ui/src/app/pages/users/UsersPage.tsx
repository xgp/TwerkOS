import { useState } from "react";
import { Outlet, useNavigate } from "react-router";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Eye, EyeOff } from "lucide-react";
import { Button, ConfirmDialog, FormDialog, RouteTabs, SelectField, StatusBadge, Table, TextField, initials } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, displayName, formatDate, useCursor, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";

type User = Schemas["User"];
type Invitation = Schemas["Invitation"];

/** Users (dashboard spec §5.1): the Users and Invitations tabs. */
export function UsersPage() {
  return (
    <>
      <PageHeader title="Users" description="Manage users and invitations authenticated or invited through the hosted sign-in." />
      <div className="space-y-4">
        <RouteTabs tabs={[{ label: "Users", to: "." }, { label: "Invitations", to: "invitations" }]} />
        <Outlet />
      </div>
    </>
  );
}

/** 20 random characters from a mixed alphabet, made in the browser and shown once. */
export function generatePassword(): string {
  const chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_";
  const out = new Uint32Array(20);
  crypto.getRandomValues(out);
  return Array.from(out, (n) => chars[n % chars.length]).join("");
}

export function UsersTab() {
  const { api, realm } = useEnvApi();
  const navigate = useNavigate();
  const [search, setSearch] = useState("");
  const [statuses, setStatuses] = useState<string[]>([]);
  const [creating, setCreating] = useState(false);
  const [show, setShow] = useState(false);
  const cursor = useCursor();
  const list = useQuery({
    queryKey: ["users", realm, "list", search, statuses, cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () =>
      check(
        await api.GET("/dashboard/users", {
          params: { query: { search: search || undefined, statuses: statuses.length ? (statuses as Array<"active" | "inactive">) : undefined, ...cursor.cursor } },
        }),
      ),
  });
  return (
    <>
      <Table<User>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(u) => u.id}
        search={{ value: search, onChange: (v) => { setSearch(v); cursor.reset(); }, placeholder: "Search by name or email" }}
        filters={[
          {
            key: "status",
            label: "Status",
            options: [
              { value: "active", label: "Active" },
              { value: "inactive", label: "Inactive" },
            ],
            selected: statuses,
            onChange: (s) => { setStatuses(s); cursor.reset(); },
          },
        ]}
        toolbar={
          <Can permission="manage_users">
            <Button variant="primary" onClick={() => setCreating(true)} data-testid="create-user">
              Create user
            </Button>
          </Can>
        }
        page={cursor.page(list.data?.list_metadata)}
        onRowClick={(u) => navigate(u.id)}
        empty="No users yet."
        columns={[
          {
            key: "user",
            header: "User",
            render: (u) => (
              <span className="flex items-center gap-2.5">
                <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full border border-line bg-subtle text-[11px] font-semibold">{initials(displayName(u))}</span>
                <span className="min-w-0">
                  <span className="block truncate font-medium">{u.email}</span>
                  {displayName(u) !== u.email && <span className="block truncate text-xs text-muted">{displayName(u)}</span>}
                </span>
              </span>
            ),
          },
          {
            key: "orgs",
            header: "Organizations",
            render: (u) =>
              u.organizations?.length ? (
                <span className="text-muted">
                  {u.organizations[0]!.name}
                  {u.organizations.length > 1 && ` +${u.organizations.length - 1}`}
                </span>
              ) : (
                <span className="text-muted">—</span>
              ),
          },
          { key: "status", header: "Status", render: (u) => <StatusBadge tone={u.status === "active" ? "success" : "neutral"}>{u.status === "active" ? "Active" : "Inactive"}</StatusBadge> },
          { key: "count", header: "Sign-ins", render: (u) => u.sign_in_count },
          { key: "last", header: "Last sign-in", render: (u) => <span className="text-muted">{formatDate(u.last_sign_in_at)}</span> },
          { key: "created", header: "Created", render: (u) => <span className="text-muted">{formatDate(u.created_at)}</span> },
        ]}
      />
      <FormDialog
        open={creating}
        onOpenChange={(o) => { setCreating(o); setShow(false); }}
        title="Create user"
        initial={{ first_name: "", last_name: "", email: "", password: "", external_id: "" }}
        saveLabel="Create user"
        onSave={async (v) => {
          const u = check(
            await api.POST("/dashboard/users", {
              body: {
                email: v.email,
                first_name: v.first_name || undefined,
                last_name: v.last_name || undefined,
                password: v.password || undefined,
                external_id: v.external_id || undefined,
              },
            }),
          );
          void list.refetch();
          navigate(u.id);
        }}
      >
        {(d, set, errors) => (
          <>
            <div className="grid grid-cols-2 gap-3">
              <TextField label="First name" value={d.first_name} onChange={(e) => set({ ...d, first_name: e.target.value })} />
              <TextField label="Last name" value={d.last_name} onChange={(e) => set({ ...d, last_name: e.target.value })} />
            </div>
            <TextField label="Email address" type="email" value={d.email} onChange={(e) => set({ ...d, email: e.target.value })} error={errors.email} />
            <div className="flex items-end gap-2">
              <div className="relative flex-1">
                <TextField
                  label="Password"
                  type={show ? "text" : "password"}
                  placeholder="At least 10 characters"
                  value={d.password}
                  onChange={(e) => set({ ...d, password: e.target.value })}
                  error={errors.password}
                  hint="Optional. Checked against this environment's password policy."
                />
                <button type="button" aria-label={show ? "Hide password" : "Show password"} onClick={() => setShow(!show)} className="absolute right-2 top-[1.85rem] text-muted hover:text-ink">
                  {show ? <EyeOff size={15} /> : <Eye size={15} />}
                </button>
              </div>
              <Button className="mb-5" onClick={() => { set({ ...d, password: generatePassword() }); setShow(true); }}>
                Generate
              </Button>
            </div>
            <TextField label="External ID" placeholder="Optional" value={d.external_id} onChange={(e) => set({ ...d, external_id: e.target.value })} error={errors.external_id} />
          </>
        )}
      </FormDialog>
    </>
  );
}

const TONE = { pending: "warning", accepted: "success", expired: "neutral", revoked: "neutral" } as const;
const LABEL = { pending: "Pending", accepted: "Accepted", expired: "Expired", revoked: "Revoked" } as const;

/** Invitations tab (dashboard spec §5.1): every invitation of the environment; Invite user with an optional organization. */
export function InvitationsTab() {
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const [search, setSearch] = useState("");
  const [orgFilter, setOrgFilter] = useState("");
  const [inviting, setInviting] = useState(false);
  const [revoking, setRevoking] = useState<Invitation | null>(null);
  const cursor = useCursor();
  const key = ["invitations", realm];
  const orgs = useQuery({
    queryKey: ["organizations", realm, "choices"],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/organizations", { params: { query: { limit: 100 } } })),
  });
  const list = useQuery({
    queryKey: [...key, search, orgFilter, cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () =>
      check(await api.GET("/dashboard/invitations", { params: { query: { search: search || undefined, organization_id: orgFilter || undefined, ...cursor.cursor } } })),
  });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key] });
  const orgOptions = (orgs.data?.data ?? []).map((o) => ({ value: o.id, label: o.name }));
  return (
    <>
      <Table<Invitation>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(i) => i.id}
        search={{ value: search, onChange: (v) => { setSearch(v); cursor.reset(); }, placeholder: "Search by email" }}
        filters={[
          {
            key: "organization",
            label: "Organization",
            options: orgOptions,
            selected: orgFilter ? [orgFilter] : [],
            onChange: (s) => { setOrgFilter(s[s.length - 1] ?? ""); cursor.reset(); },
          },
        ]}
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
            onSelect: () => void write.mutateAsync(async () => check(await api.POST("/dashboard/invitations/{id}/resend", { params: { path: { id: i.id } } }))).catch(() => {}),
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
          { key: "org", header: "Organization", render: (i) => <span className="text-muted">{i.organization_name ?? "—"}</span> },
          { key: "state", header: "Status", render: (i) => <StatusBadge tone={TONE[i.state]}>{LABEL[i.state]}</StatusBadge> },
          { key: "created", header: "Created", render: (i) => <span className="text-muted">{formatDate(i.created_at)}</span> },
        ]}
      />
      <FormDialog
        open={inviting}
        onOpenChange={setInviting}
        title="Invite user"
        description="An invitation will be sent to this email address with a link to complete their account."
        initial={{ email: "", organization_id: "" }}
        saveLabel="Send invite"
        onSave={(v) =>
          write.mutateAsync(async () => check(await api.POST("/dashboard/invitations", { body: { email: v.email, organization_id: v.organization_id || undefined } })))
        }
      >
        {(d, set, errors) => (
          <>
            <TextField label="Email address" type="email" value={d.email} onChange={(e) => set({ ...d, email: e.target.value })} error={errors.email} autoFocus />
            <SelectField
              label="Organization"
              value={d.organization_id}
              onChange={(e) => set({ ...d, organization_id: e.target.value })}
              options={[{ value: "", label: "None" }, ...orgOptions]}
              hint="Optional."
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
