import { useMemo, useState } from "react";
import { Navigate, NavLink, Outlet, useSearchParams } from "react-router";
import { useInfiniteQuery, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Card, ConfirmDialog, FormDialog, JsonViewer, ListToolbar, MasterDetail, SelectField, StatusBadge, Table, TextField, cx, initials, useToast } from "../../../ui";
import { apiFor } from "../../../api/client";
import { useApp } from "../../context";
import { check, formatDateTime, type Schemas } from "../../api";
import { useEnvironments, useTeam } from "../../queries";
import { PageHeader } from "../PageHeader";
import { SOURCE_LABEL, activityAction } from "./activity";

type Member = Schemas["TeamMember"];
type Entry = Schemas["Activity"];

const ROLE_OPTIONS = [
  { value: "dashboard-admin", label: "Admin", text: "Can invite, configure environments, and manage resources" },
  { value: "dashboard-developer", label: "Developer", text: "Can configure environments and manage resources" },
  { value: "dashboard-sandbox-developer", label: "Sandbox Developer", text: "Can manage staging environments, read-only in production" },
  { value: "dashboard-support", label: "Support", text: "Can only manage users and organizations" },
  { value: "dashboard-support-viewer", label: "Support Viewer", text: "Read-only access to users and organizations" },
];

/** The master realm's API: team routes. */
function useMasterApi() {
  const { oidc, env } = useApp();
  return useMemo(() => apiFor(oidc, env.realm), [oidc, env.realm]);
}

const keys = { members: ["team-members"], settings: ["team-settings"], team: ["team"] };

/** Team settings (dashboard spec §15): Settings, Members and the Activity Log. */
export function TeamLayout() {
  const tab = (to: string, label: string, end = false) => (
    <NavLink
      to={to}
      end={end}
      className={({ isActive }) => cx("border-b-2 px-1 pb-2 text-sm", isActive ? "border-ink font-medium text-ink" : "border-transparent text-muted hover:text-ink")}
    >
      {label}
    </NavLink>
  );
  return (
    <>
      <PageHeader title="Team settings" description="Your team's members, their roles, and an audit trail of everything your team does." />
      <nav className="mb-6 flex gap-5 border-b border-line" aria-label="Team settings">
        {tab("/settings/team", "Settings", true)}
        {tab("/settings/team/members", "Members")}
        {tab("/settings/team/activity", "Activity Log")}
      </nav>
      <Outlet />
    </>
  );
}

export function TeamSettingsTab() {
  const api = useMasterApi();
  const qc = useQueryClient();
  const toast = useToast();
  const team = useTeam();
  const [dialog, setDialog] = useState<null | "name" | "support">(null);
  const s = useQuery({ queryKey: keys.settings, queryFn: async () => check(await api.GET("/team/settings")) });
  const save = async (body: { name?: string; support_email?: string | null }) => {
    check(await api.PUT("/team/settings", { body }));
    await Promise.all([qc.invalidateQueries({ queryKey: keys.settings }), qc.invalidateQueries({ queryKey: keys.team })]);
    toast.show("Saved");
  };
  const manage = !!team.data?.can_manage;
  return (
    <div className="space-y-4">
      <Card
        title="Team name"
        rows={[["Name", <span key="n" data-testid="team-name">{s.data?.name}</span>]]}
        actions={manage && <Button size="sm" onClick={() => setDialog("name")} data-testid="edit-team-name">Edit</Button>}
      />
      <Card
        title="Admin Portal support email"
        description="The reply-to address of Admin Portal invitations, on every environment you can configure."
        rows={[["Email", s.data?.support_email ?? <span key="e" className="text-muted">Not set</span>]]}
        actions={manage && <Button size="sm" onClick={() => setDialog("support")}>Edit</Button>}
      />
      <Card
        title="Authentication"
        description="How team members sign in to this dashboard (SSO, required MFA) is configured in Keycloak's admin console for the master realm."
      />
      {s.data && (
        <FormDialog open={dialog === "name"} onOpenChange={(o) => !o && setDialog(null)} title="Team name" initial={{ name: s.data.name }} onSave={(v) => save({ name: v.name })}>
          {(d, set, errors) => <TextField label="Name" value={d.name} onChange={(e) => set({ name: e.target.value })} error={errors.name} autoFocus />}
        </FormDialog>
      )}
      {s.data && (
        <FormDialog
          open={dialog === "support"}
          onOpenChange={(o) => !o && setDialog(null)}
          title="Admin Portal support email"
          initial={{ email: s.data.support_email ?? "" }}
          onSave={(v) => save({ support_email: v.email || null })}
        >
          {(d, set, errors) => <TextField label="Email" value={d.email} onChange={(e) => set({ email: e.target.value })} error={errors.support_email} autoFocus />}
        </FormDialog>
      )}
    </div>
  );
}

function statusBadge(m: Member) {
  if (m.status === "invited") return <StatusBadge tone="warning">Invited</StatusBadge>;
  if (m.status === "expired") return <StatusBadge tone="danger">Expired</StatusBadge>;
  return <StatusBadge tone="success">Active</StatusBadge>;
}

export function TeamMembersTab() {
  const api = useMasterApi();
  const qc = useQueryClient();
  const toast = useToast();
  const team = useTeam();
  const [params, setParams] = useSearchParams();
  const [roleFilter, setRoleFilter] = useState<string[]>([]);
  const [statusFilter, setStatusFilter] = useState<string[]>([]);
  const [changing, setChanging] = useState<Member | null>(null);
  const [revoking, setRevoking] = useState<Member | null>(null);
  const [resetting, setResetting] = useState<Member | null>(null);
  const members = useQuery({ queryKey: keys.members, queryFn: async () => check(await api.GET("/team/members")) });
  const manage = !!team.data?.can_manage;
  const inviting = params.get("invite") === "1" && manage;
  const refresh = () => Promise.all([qc.invalidateQueries({ queryKey: keys.members }), qc.invalidateQueries({ queryKey: keys.team })]);
  if (members.isError) return <p className="text-sm text-muted">{members.error.message.includes("403") || /forbidden|not allowed/i.test(members.error.message) ? "Your role cannot see the team's members." : members.error.message}</p>;
  const rows = (members.data?.data ?? []).filter((m) => (!roleFilter.length || roleFilter.includes(m.role ?? "")) && (!statusFilter.length || statusFilter.includes(m.status)));
  return (
    <>
      <Table<Member>
        rows={rows}
        loading={members.isPending}
        rowKey={(m) => m.id}
        filters={[
          { key: "role", label: "Role", options: ROLE_OPTIONS.map((r) => ({ value: r.value, label: r.label })), selected: roleFilter, onChange: setRoleFilter },
          { key: "status", label: "Status", options: [{ value: "active", label: "Active" }, { value: "invited", label: "Invited" }, { value: "expired", label: "Expired" }], selected: statusFilter, onChange: setStatusFilter },
        ]}
        toolbar={
          manage && (
            <Button variant="primary" onClick={() => setParams({ invite: "1" })} data-testid="invite-members">
              Invite team members
            </Button>
          )
        }
        rowActions={(m) => [
          { label: "Change role", hidden: !manage, onSelect: () => setChanging(m) },
          { label: "Reset MFA", hidden: !manage || !m.mfa, onSelect: () => setResetting(m) },
          {
            label: "Resend invitation",
            hidden: !manage || m.status === "active",
            onSelect: async () => {
              try {
                check(await api.POST("/team/members/{id}/resend", { params: { path: { id: m.id } } }));
                toast.show(`Invitation sent to ${m.email}`);
                await refresh();
              } catch (e) {
                toast.show((e as Error).message, "danger");
              }
            },
          },
          { label: "Revoke access", danger: true, hidden: !manage, onSelect: () => setRevoking(m) },
        ]}
        empty="No team members."
        columns={[
          {
            key: "name",
            header: "Name",
            render: (m) => (
              <span className="flex items-center gap-2" data-testid="member-row">
                <span className="flex h-7 w-7 items-center justify-center rounded-full border border-line bg-subtle text-[11px] font-semibold">{initials(m.name ?? m.email ?? "?")}</span>
                <span>
                  <span className="block font-medium">{m.name ?? m.email}</span>
                  {m.name && <span className="block text-xs text-muted">{m.email}</span>}
                </span>
              </span>
            ),
          },
          { key: "mfa", header: "MFA", render: (m) => (m.mfa ? <StatusBadge tone="success">Enabled</StatusBadge> : <span className="text-muted">Off</span>) },
          { key: "role", header: "Role", render: (m) => m.role_label ?? "—" },
          { key: "status", header: "Status", render: statusBadge },
          { key: "active", header: "Last active", render: (m) => <span className="text-muted">{m.last_active_at ? formatDateTime(m.last_active_at) : "—"}</span> },
        ]}
      />
      <FormDialog
        open={inviting}
        onOpenChange={(o) => !o && setParams({})}
        wide
        title="Invite team members"
        description="Invite up to 6 team members at a time. Each gets an email to set a password; the link is valid for 7 days."
        initial={{ emails: "", role: "dashboard-developer" }}
        saveLabel="Send invitations"
        onSave={async (v) => {
          const r = check(await api.POST("/team/members", { body: { emails: v.emails, role: v.role } }));
          await refresh();
          toast.show(`${r.data.length} ${r.data.length === 1 ? "invitation" : "invitations"} sent`);
        }}
      >
        {(d, set, errors) => (
          <>
            <label className="block space-y-1 text-sm">
              <span className="font-medium">Email addresses</span>
              <textarea
                data-testid="invite-emails"
                className={cx("h-24 w-full rounded-md border bg-well p-2 text-sm outline-none focus:border-accent", errors.emails ? "border-danger" : "border-line")}
                placeholder="Separate addresses with commas, spaces or new lines"
                value={d.emails}
                onChange={(e) => set({ ...d, emails: e.target.value })}
              />
              {errors.emails && <span className="text-xs text-danger">{errors.emails}</span>}
            </label>
            <fieldset className="space-y-1.5">
              <legend className="mb-1 text-sm font-medium">Role</legend>
              {ROLE_OPTIONS.map((r) => (
                <label key={r.value} className="flex cursor-pointer items-start gap-2 text-sm">
                  <input type="radio" className="mt-1 accent-accent" checked={d.role === r.value} onChange={() => set({ ...d, role: r.value })} />
                  <span>
                    <span className="font-medium">{r.label}</span>
                    <span className="block text-[13px] text-muted">{r.text}</span>
                  </span>
                </label>
              ))}
            </fieldset>
          </>
        )}
      </FormDialog>
      {changing && (
        <FormDialog
          open
          onOpenChange={(o) => !o && setChanging(null)}
          title="Change role"
          description={changing.email ?? undefined}
          initial={{ role: changing.role ?? "dashboard-developer" }}
          onSave={async (v) => {
            check(await api.PUT("/team/members/{id}/role", { params: { path: { id: changing.id } }, body: { role: v.role } }));
            await refresh();
            toast.show("Role changed");
          }}
        >
          {(d, set, errors) => <SelectField label="Role" value={d.role} onChange={(e) => set({ role: e.target.value })} options={ROLE_OPTIONS} error={errors.role} />}
        </FormDialog>
      )}
      <ConfirmDialog
        open={!!resetting}
        onOpenChange={(o) => !o && setResetting(null)}
        title="Reset MFA"
        consequence={`${resetting?.email} sets up an authenticator app again at their next sign-in, where MFA is required.`}
        confirmLabel="Reset MFA"
        onConfirm={async () => {
          check(await api.POST("/team/members/{id}/reset-mfa", { params: { path: { id: resetting!.id } } }));
          await refresh();
        }}
      />
      <ConfirmDialog
        open={!!revoking}
        onOpenChange={(o) => !o && setRevoking(null)}
        title="Revoke access"
        consequence={`${revoking?.email} loses access to every environment and is signed out. The team needs at least one Admin.`}
        confirmLabel="Revoke access"
        phrase={revoking?.email ?? undefined}
        onConfirm={async () => {
          check(await api.DELETE("/team/members/{id}", { params: { path: { id: revoking!.id } }, body: { confirm: revoking!.email ?? "" } }));
          await refresh();
          toast.show("Access revoked");
        }}
      />
    </>
  );
}

const RANGES = [
  { value: "1", label: "Last 24 hours" },
  { value: "7", label: "Last 7 days" },
  { value: "30", label: "Last 30 days" },
  { value: "90", label: "Last 90 days" },
];

export function TeamActivityTab() {
  const api = useMasterApi();
  const envs = useEnvironments();
  const [realm, setRealm] = useState<string[]>([]);
  const [range, setRange] = useState("90");
  const [actions, setActions] = useState<string[]>([]);
  const [sources, setSources] = useState<string[]>([]);
  const start = new Date(Date.now() - Number(range) * 86_400_000).toISOString();
  const log = useInfiniteQuery({
    queryKey: ["activity", realm, range],
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (p: Schemas["ActivityList"]) => p.list_metadata.after ?? undefined,
    queryFn: async ({ pageParam }) => check(await api.GET("/team/activity", { params: { query: { realm: realm[0], range_start: start, after: pageParam, limit: 50 } } })),
  });
  const all = (log.data?.pages ?? []).flatMap((p) => p.data).map((e) => ({ ...e, action: activityAction(e.operation, e.resource_path, e.resource_type) }));
  const items = all.filter((e) => (!actions.length || actions.includes(e.action)) && (!sources.length || sources.includes(e.source)));
  const exportJson = () => {
    const url = URL.createObjectURL(new Blob([JSON.stringify(items, null, 2)], { type: "application/json" }));
    const a = document.createElement("a");
    a.href = url;
    a.download = "activity-log.json";
    a.click();
    URL.revokeObjectURL(url);
  };
  if (log.isError) return <p className="text-sm text-muted">{log.error.message}</p>;
  return (
    <div className="space-y-3">
      <p className="text-[13px] text-muted">Review an audit trail of everything your team does: Keycloak admin events of this server, kept 90 days.</p>
      <ListToolbar
        filters={[
          { key: "event", label: "Event type", options: [...new Set(all.map((e) => e.action))].sort().map((a) => ({ value: a, label: a })), selected: actions, onChange: setActions },
          { key: "source", label: "Source", options: Object.entries(SOURCE_LABEL).map(([value, label]) => ({ value, label })), selected: sources, onChange: setSources },
          {
            key: "environment",
            label: "Environment",
            options: [{ value: "master", label: "Team (master)" }, ...(envs.data ?? []).map((e) => ({ value: e.realm, label: e.name }))],
            selected: realm,
            onChange: (v) => setRealm(v.filter((x) => !realm.includes(x)).slice(0, 1)),
          },
          { key: "range", label: RANGES.find((r) => r.value === range)!.label, options: RANGES, selected: [range], onChange: (v) => setRange(v.filter((x) => x !== range)[0] ?? range) },
        ]}
        toolbar={<Button onClick={exportJson} data-testid="export-activity">Export</Button>}
      />
      <MasterDetail<Entry & { action: string }>
        items={items}
        idOf={(e) => e.id ?? `${e.created_at}-${e.resource_path}`}
        param="activityId"
        empty={log.isPending ? "Loading…" : "No activity in this period."}
        renderRow={(e) => (
          <span className="flex justify-between gap-3" data-testid="activity-row">
            <span className="min-w-0">
              <span className="block truncate font-mono text-xs">{e.action}</span>
              <span className="block truncate text-xs text-muted">{e.environment_name ?? (e.realm === "master" ? "Team" : e.realm)}</span>
            </span>
            <span className="shrink-0 text-xs text-muted">{formatDateTime(e.created_at)}</span>
          </span>
        )}
        renderDetail={(e) => (
          <div className="space-y-3" data-testid="activity-detail">
            <h3 className="font-mono text-sm font-semibold">{e.action}</h3>
            <dl className="grid grid-cols-[8rem_1fr] gap-y-1 text-sm">
              <dt className="text-muted">Actor</dt>
              <dd>{e.actor.email ?? e.actor.name ?? e.actor.id ?? "—"}</dd>
              <dt className="text-muted">Source</dt>
              <dd>{SOURCE_LABEL[e.source] ?? e.source}</dd>
              <dt className="text-muted">Target</dt>
              <dd className="break-all font-mono text-xs">{e.resource_path}</dd>
              <dt className="text-muted">Environment</dt>
              <dd>{e.environment_name ?? (e.realm === "master" ? "Team (master realm)" : e.realm)}</dd>
              <dt className="text-muted">Date and time</dt>
              <dd>{formatDateTime(e.created_at)}</dd>
              {e.error && (
                <>
                  <dt className="text-muted">Error</dt>
                  <dd className="text-danger">{e.error}</dd>
                </>
              )}
            </dl>
            <JsonViewer value={{ operation: e.operation, resource_type: e.resource_type, resource_path: e.resource_path, actor: e.actor, representation: e.representation ?? null }} />
          </div>
        )}
      />
      {log.hasNextPage && (
        <Button size="sm" onClick={() => void log.fetchNextPage()}>
          Load more
        </Button>
      )}
    </div>
  );
}

/** `/settings/team?invite=1` from the team menu opens the invite dialog on the Members tab. */
export function TeamIndexRedirect() {
  const [params] = useSearchParams();
  return params.get("invite") === "1" ? <Navigate to="/settings/team/members?invite=1" replace /> : <TeamSettingsTab />;
}

/** Account (dashboard spec §15): your profile; name, password and MFA are Keycloak's account console. */
export function AccountPage() {
  const { member, env } = useApp();
  const role = useTeam();
  const account = `${env.authServerUrl.replace(/\/+$/, "")}/realms/${env.realm}/account/`;
  return (
    <>
      <PageHeader title="Account" description="Your profile on this team." />
      <div className="space-y-4">
        <Card
          title="Profile"
          rows={[
            ["Name", member.name],
            ["Email", member.email],
            ["Role", ROLE_OPTIONS.find((r) => r.value === role.data?.role)?.label ?? "—"],
          ]}
          actions={
            <a className="inline-flex h-7 items-center rounded-md border border-line bg-well px-2.5 text-xs font-medium hover:bg-subtle" href={`${account}#/personal-info`} target="_blank" rel="noreferrer" data-testid="edit-profile">
              Edit profile
            </a>
          }
        />
        <Card
          title="Multi-Factor Authentication"
          description="Your password and authenticator apps are managed in Keycloak's account console for this server."
          actions={
            <a className="inline-flex h-7 items-center rounded-md border border-line bg-well px-2.5 text-xs font-medium hover:bg-subtle" href={`${account}#/account-security/signing-in`} target="_blank" rel="noreferrer">
              Manage sign-in
            </a>
          }
        />
      </div>
    </>
  );
}
