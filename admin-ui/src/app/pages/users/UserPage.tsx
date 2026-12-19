import { useState } from "react";
import { Link, Outlet, useNavigate, useOutletContext, useParams } from "react-router";
import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { Button, Card, ConfirmDialog, CopyChip, DetailHeader, FormDialog, JsonViewer, MasterDetail, RouteTabs, SelectField, StatusBadge, Table, TextField, type RowAction } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { METHOD_LABEL, check, displayName, formatDate, formatDateTime, useEnvApi, useWrite, type Schemas } from "../../api";
import { useOrgRoles } from "../organizations/queries";
import { RoleDialog } from "../organizations/RoleDialog";
import { ManagedBadge } from "../directories/ManagedBadge";
import { roleEditable } from "../directories/directory";

type UserDetail = Schemas["UserDetail"];
type Membership = Schemas["Membership"];

const userKey = (realm: string, id: string) => ["users", realm, id] as const;

function useUserData(id: string) {
  const { api, realm } = useEnvApi();
  return useQuery({
    queryKey: userKey(realm, id),
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/users/{id}", { params: { path: { id } } })),
  });
}

function useUser(): UserDetail {
  return useOutletContext<UserDetail>();
}

/** A user (dashboard spec §5.2): header and the Details, Sessions and Events tabs. */
export function UserPage() {
  const { userId = "" } = useParams();
  const user = useUserData(userId);
  const { envId } = useEnvApi();
  if (user.isPending) return <p className="text-sm text-muted">Loading…</p>;
  if (user.isError) return <p role="alert">{user.error.message}</p>;
  const u = user.data;
  return (
    <div className="space-y-6">
      <DetailHeader
        crumbs={[{ label: "Users", to: `/${envId}/users` }, { label: displayName(u) }]}
        title={displayName(u)}
        id={u.id}
        chips={<CopyChip value={u.email} label="Email" />}
      />
      <RouteTabs tabs={[{ label: "Details", to: "." }, { label: "Sessions", to: "sessions" }, { label: "Events", to: "events" }]} />
      <Outlet context={u} />
    </div>
  );
}

const LOCALES = [
  ["", "Not set"],
  ["en", "English"],
  ["de", "German"],
  ["es", "Spanish"],
  ["fr", "French"],
  ["it", "Italian"],
  ["ja", "Japanese"],
  ["nl", "Dutch"],
  ["pt-BR", "Portuguese (Brazil)"],
  ["zh-CN", "Chinese (Simplified)"],
] as const;

export function UserDetailsTab() {
  const u = useUser();
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const perms = usePermissions();
  const [dialog, setDialog] = useState<null | "details" | "metadata" | "delete" | "compromised" | "impersonate">(null);
  const [deleting, setDeleting] = useState<Schemas["AuthenticationMethod"] | null>(null);
  const [editing, setEditing] = useState<Membership | null>(null);
  const [confirm, setConfirm] = useState<{ kind: "deactivate" | "remove"; m: Membership } | null>(null);
  const key = userKey(realm, u.id);
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key, ["users", realm, "list"]], success: "Saved" });
  const params = { params: { path: { id: u.id } } };
  const memberships = useQuery({
    queryKey: [...key, "memberships"],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/users/{id}/memberships", { ...params, params: { path: { id: u.id }, query: { limit: 100 } } })),
  });
  const mWrite = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [[...key, "memberships"], key] });
  const mp = (m: Membership) => ({ params: { path: { id: m.organization_id, membershipId: m.id } } });
  const meta = Object.entries(u.metadata ?? {});

  const membershipActions = (m: Membership): Array<RowAction<Membership>> => [
    { label: "Edit membership role", hidden: !perms.manage_users || !roleEditable(m), onSelect: () => setEditing(m) },
    { label: "Go to organization", onSelect: () => navigate(`/${envId}/organizations/${m.organization_id}`) },
    m.status === "inactive"
      ? {
          label: "Reactivate membership",
          hidden: !perms.manage_users,
          onSelect: () => void mWrite.mutateAsync(async () => check(await api.POST("/dashboard/organizations/{id}/members/{membershipId}/reactivate", mp(m)))),
        }
      : { label: "Deactivate membership", hidden: !perms.manage_users || m.status === "pending", onSelect: () => setConfirm({ kind: "deactivate", m }) },
    { label: "Remove membership", danger: true, hidden: !perms.manage_users, onSelect: () => setConfirm({ kind: "remove", m }) },
  ];

  return (
    <div className="space-y-4">
      <Card
        title="User details"
        actions={
          <Can permission="manage_users">
            <Button size="sm" onClick={() => setDialog("details")} data-testid="edit-user">
              Edit details
            </Button>
          </Can>
        }
        rows={[
          ["Full name", [u.first_name, u.last_name].filter(Boolean).join(" ") || <span className="text-muted">—</span>],
          [
            "Email address",
            <span key="e" className="flex items-center gap-2">
              {u.email}
              <StatusBadge tone={u.email_verified ? "success" : "neutral"}>{u.email_verified ? "Verified" : "Not verified"}</StatusBadge>
            </span>,
          ],
          ["Status", <StatusBadge key="s" tone={u.status === "active" ? "success" : "neutral"}>{u.status === "active" ? "Active" : "Inactive"}</StatusBadge>],
          ["Sign-ins", <span key="c" data-testid="sign-in-count">{u.sign_in_count}</span>],
          ["Last sign-in", formatDateTime(u.last_sign_in_at)],
          ["Created", formatDate(u.created_at)],
          ["External ID", u.external_id ?? <span className="text-muted">—</span>],
          ["Preferred language", LOCALES.find(([v]) => v === (u.locale ?? ""))?.[1] ?? u.locale ?? "Not set"],
          ["OAuth profile picture", u.profile_picture_url ? <a href={u.profile_picture_url} className="text-accent hover:underline">View</a> : <span className="text-muted">—</span>],
        ]}
      />

      <Card
        title="Custom metadata"
        actions={
          <Can permission="manage_users">
            <Button size="sm" onClick={() => setDialog("metadata")}>Edit metadata</Button>
          </Can>
        }
        rows={meta.length ? meta.map(([k, v]) => [<span key={k} className="font-mono">{k}</span>, v]) : undefined}
      />

      <Card title="Authentication methods">
        {u.authentication_method_rows.length === 0 ? (
          <p className="text-sm text-muted">No authentication methods have been set up for this user.</p>
        ) : (
          <ul className="divide-y divide-line" data-testid="methods">
            {u.authentication_method_rows.map((m) => (
              <li key={m.id} className="flex items-center justify-between py-2 text-sm">
                <span className="flex items-center gap-2">
                  <span className="font-medium">{METHOD_LABEL[m.type] ?? m.type}</span>
                  {m.label && m.type !== "email-password" && <span className="text-muted">{m.label}</span>}
                  {m.compromised_at && <StatusBadge tone="danger">Marked compromised</StatusBadge>}
                </span>
                <Can permission="manage_users">
                  <span className="flex gap-2">
                    {m.type === "email-password" && (
                      <>
                        <Button size="sm" onClick={() => void write.mutateAsync(async () => check(await api.POST("/dashboard/users/{id}/password-reset", params)))}>
                          Send password reset email
                        </Button>
                        <Button size="sm" onClick={() => setDialog("compromised")}>
                          Mark password as compromised
                        </Button>
                      </>
                    )}
                    {m.deletable && (
                      <Button size="sm" variant="danger" onClick={() => setDeleting(m)}>
                        Delete
                      </Button>
                    )}
                  </span>
                </Can>
              </li>
            ))}
          </ul>
        )}
      </Card>

      <section className="space-y-2">
        <h2 className="text-[15px] font-semibold">Organization memberships</h2>
        <Table<Membership>
          rows={memberships.data?.data ?? []}
          loading={memberships.isPending}
          rowKey={(m) => m.id}
          rowActions={membershipActions}
          empty="This user is not a member of any organization."
          columns={[
            {
              key: "org",
              header: "Organization",
              render: (m) => (
                <span className="flex items-center gap-2">
                  <Link to={`/${envId}/organizations/${m.organization_id}`} className="font-medium hover:underline">
                    {m.organization_name}
                  </Link>
                  {m.status === "pending" && <StatusBadge tone="warning">Pending invitation</StatusBadge>}
                  {m.status === "inactive" && <StatusBadge>Inactive</StatusBadge>}
                  <ManagedBadge m={m} />
                </span>
              ),
            },
            { key: "role", header: "Role", render: (m) => m.roles.map((r) => r.slug).join(", ") },
            { key: "joined", header: "Joined", render: (m) => <span className="text-muted">{m.status === "pending" ? "—" : formatDate(m.created_at)}</span> },
          ]}
        />
      </section>

      <Can permission="manage_users">
        <section className="rounded-xl border border-danger/40 bg-surface">
          <div className="flex items-start justify-between gap-4 border-b border-line px-5 py-4">
            <div className="space-y-1">
              <h2 className="text-[15px] font-semibold">User impersonation</h2>
              <p className="text-sm text-muted">Temporarily sign in to the application as this user. A reason is required and logged; the session lasts 60 minutes.</p>
            </div>
            <Button size="sm" onClick={() => setDialog("impersonate")} data-testid="impersonate-user">
              Impersonate user
            </Button>
          </div>
          <div className="flex items-start justify-between gap-4 px-5 py-4">
            <div className="space-y-1">
              <h2 className="text-[15px] font-semibold">Danger zone</h2>
              <p className="text-sm text-muted">Delete this user and remove them from their organizations.</p>
            </div>
            <Button variant="danger" size="sm" onClick={() => setDialog("delete")} data-testid="delete-user">
              Delete user
            </Button>
          </div>
        </section>
      </Can>

      <ImpersonateDialog open={dialog === "impersonate"} onClose={() => setDialog(null)} userId={u.id} memberships={memberships.data?.data ?? []} />

      <FormDialog
        open={dialog === "details"}
        onOpenChange={(o) => setDialog(o ? "details" : null)}
        title="Edit details"
        initial={{ email: u.email, first_name: u.first_name ?? "", last_name: u.last_name ?? "", external_id: u.external_id ?? "", locale: u.locale ?? "" }}
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(
              await api.PUT("/dashboard/users/{id}", {
                ...params,
                body: { email: v.email, first_name: v.first_name || null, last_name: v.last_name || null, external_id: v.external_id || null, locale: v.locale || null },
              }),
            ),
          )
        }
      >
        {(d, set, errors) => (
          <>
            <TextField label="Email" value={d.email} onChange={(e) => set({ ...d, email: e.target.value })} error={errors.email} />
            <div className="grid grid-cols-2 gap-3">
              <TextField label="First name" value={d.first_name} onChange={(e) => set({ ...d, first_name: e.target.value })} />
              <TextField label="Last name" value={d.last_name} onChange={(e) => set({ ...d, last_name: e.target.value })} />
            </div>
            <TextField label="External ID" value={d.external_id} onChange={(e) => set({ ...d, external_id: e.target.value })} error={errors.external_id} />
            <SelectField label="Preferred language" value={d.locale} onChange={(e) => set({ ...d, locale: e.target.value })} options={LOCALES.map(([value, label]) => ({ value, label }))} />
          </>
        )}
      </FormDialog>

      <FormDialog
        open={dialog === "metadata"}
        onOpenChange={(o) => setDialog(o ? "metadata" : null)}
        title="Edit metadata"
        initial={{ pairs: meta.length ? meta.map(([k, v]) => ({ k, v: String(v) })) : [{ k: "", v: "" }] }}
        wide
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(await api.PUT("/dashboard/users/{id}/metadata", { ...params, body: { metadata: Object.fromEntries(v.pairs.filter((p) => p.k.trim()).map((p) => [p.k.trim(), p.v])) } })),
          )
        }
      >
        {(d, set, errors) => (
          <>
            {d.pairs.map((p, i) => (
              <div key={i} className="grid grid-cols-[1fr_1.5fr] gap-2">
                <TextField label={i === 0 ? "Key" : ""} value={p.k} onChange={(e) => set({ pairs: d.pairs.map((x, j) => (j === i ? { ...x, k: e.target.value } : x)) })} error={errors[`metadata.${p.k}`]} />
                <TextField label={i === 0 ? "Value" : ""} value={p.v} onChange={(e) => set({ pairs: d.pairs.map((x, j) => (j === i ? { ...x, v: e.target.value } : x)) })} />
              </div>
            ))}
            {d.pairs.length < 10 && (
              <button type="button" className="text-sm text-accent hover:underline" onClick={() => set({ pairs: [...d.pairs, { k: "", v: "" }] })}>
                + Add metadata
              </button>
            )}
          </>
        )}
      </FormDialog>

      <ConfirmDialog
        open={dialog === "compromised"}
        onOpenChange={(o) => setDialog(o ? "compromised" : null)}
        title="Mark password as compromised"
        consequence={`${u.email} will have to choose a new password at their next sign-in.`}
        confirmLabel="Mark as compromised"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.POST("/dashboard/users/{id}/password-compromised", params)));
        }}
      />
      <ConfirmDialog
        open={!!deleting}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={`Delete ${deleting ? (METHOD_LABEL[deleting.type] ?? deleting.type) : ""}`}
        consequence="The user can no longer sign in with it."
        confirmLabel="Delete"
        onConfirm={async () => {
          await write.mutateAsync(async () =>
            check(await api.DELETE("/dashboard/users/{id}/authentication-methods/{methodId}", { params: { path: { id: u.id, methodId: deleting!.id } } })),
          );
        }}
      />
      {editing && (
        <MembershipRoleDialog
          membership={editing}
          name={`${displayName(u)} (${u.email})`}
          onClose={() => setEditing(null)}
          onSave={async (slugs) => {
            await mWrite.mutateAsync(async () => check(await api.PUT("/dashboard/organizations/{id}/members/{membershipId}", { ...mp(editing), body: { role_slugs: slugs } })));
          }}
        />
      )}
      <ConfirmDialog
        open={!!confirm}
        onOpenChange={(o) => !o && setConfirm(null)}
        destructive={confirm?.kind === "remove"}
        title={confirm?.kind === "deactivate" ? "Deactivate membership" : "Remove membership"}
        consequence={
          confirm?.kind === "deactivate"
            ? `Are you sure you want to deactivate ${u.email} from ${confirm.m.organization_name}? The membership can be reactivated at any time.`
            : `${u.email} will no longer be a member of ${confirm?.m.organization_name}.`
        }
        confirmLabel={confirm?.kind === "deactivate" ? "Deactivate" : "Remove"}
        onConfirm={async () => {
          const c = confirm!;
          await mWrite.mutateAsync(async () =>
            c.kind === "deactivate"
              ? check(await api.POST("/dashboard/organizations/{id}/members/{membershipId}/deactivate", mp(c.m)))
              : check(await api.DELETE("/dashboard/organizations/{id}/members/{membershipId}", mp(c.m))),
          );
        }}
      />
      <ConfirmDialog
        open={dialog === "delete"}
        onOpenChange={(o) => setDialog(o ? "delete" : null)}
        title="Delete user"
        consequence={`Deleting user ${u.email} will permanently remove them from any organizations that they belong to.`}
        confirmLabel="Delete user"
        phrase="DELETE USER"
        onConfirm={async () => {
          check(await api.DELETE("/dashboard/users/{id}", { ...params, body: { confirm: "DELETE USER" } }));
          navigate(`/${envId}/users`);
        }}
      />
    </div>
  );
}

function MembershipRoleDialog({ membership, name, onClose, onSave }: { membership: Membership; name: string; onClose: () => void; onSave: (slugs: string[]) => Promise<void> }) {
  const roles = useOrgRoles(membership.organization_id);
  if (!roles.data) return null;
  return (
    <RoleDialog
      open
      onOpenChange={(o) => !o && onClose()}
      roles={roles.data.data}
      multiple={roles.data.multiple_roles}
      current={membership.roles.map((r) => r.slug)}
      description={`Assign a role to define access for ${name}. You can customize role definitions in the Authorization page.`}
      onSave={onSave}
    />
  );
}

export function UserSessionsTab() {
  const u = useUser();
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const [revoking, setRevoking] = useState<Schemas["Session"] | null>(null);
  const key = [...userKey(realm, u.id), "sessions"];
  const sessions = useQuery({
    queryKey: key,
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/users/{id}/sessions", { params: { path: { id: u.id }, query: { limit: 100 } } })),
  });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key], success: "Session revoked" });
  return (
    <>
      <Table<Schemas["Session"]>
        rows={sessions.data?.data ?? []}
        loading={sessions.isPending}
        rowKey={(s) => s.id}
        empty="This user hasn't signed in"
        rowActions={(s) => [{ label: "Revoke session", danger: true, hidden: !perms.manage_users, onSelect: () => setRevoking(s) }]}
        columns={[
          { key: "device", header: "Device", render: (s) => <span className="block max-w-72 truncate" title={s.user_agent ?? ""}>{s.user_agent ?? "Unknown"}</span> },
          { key: "ip", header: "IP address", render: (s) => <span className="font-mono text-xs">{s.ip_address ?? "—"}</span> },
          { key: "method", header: "Method", render: (s) => (s.impersonator ? <span title={`By ${s.impersonator.email ?? "a team member"}: ${s.impersonator.reason ?? ""}`}><StatusBadge tone="warning">Impersonated</StatusBadge></span> : s.auth_method ?? "—") },
          { key: "created", header: "Created", render: (s) => <span className="text-muted">{formatDateTime(s.created_at)}</span> },
          { key: "expires", header: "Expires", render: (s) => <span className="text-muted">{formatDateTime(s.expires_at)}</span> },
        ]}
      />
      <ConfirmDialog
        open={!!revoking}
        onOpenChange={(o) => !o && setRevoking(null)}
        title="Revoke session"
        consequence="The session ends now; the application's next refresh fails and the user signs in again."
        confirmLabel="Revoke"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.POST("/dashboard/users/{id}/sessions/{sessionId}/revoke", { params: { path: { id: u.id, sessionId: revoking!.id } } })));
        }}
      />
    </>
  );
}

export function UserEventsTab() {
  const u = useUser();
  const { api, realm, envId } = useEnvApi();
  const events = useInfiniteQuery({
    queryKey: [...userKey(realm, u.id), "events"],
    enabled: !!realm,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (p: Schemas["EventList"]) => p.list_metadata.after ?? undefined,
    queryFn: async ({ pageParam }): Promise<Schemas["EventList"]> => check(await api.GET("/dashboard/users/{id}/events", { params: { path: { id: u.id }, query: { limit: 50, before: pageParam } } })),
  });
  const items = (events.data?.pages ?? []).flatMap((p) => p.data);
  return (
    <div className="space-y-3">
      <MasterDetail
        items={items}
        idOf={(e) => e.id}
        param="eventId"
        empty="No events for this user."
        renderRow={(e) => (
          <span className="flex justify-between gap-3">
            <span className="font-mono text-xs">{e.event}</span>
            <span className="text-xs text-muted">{formatDateTime(e.created_at)}</span>
          </span>
        )}
        renderDetail={(e) => (
          <div className="space-y-3">
            <h3 className="font-mono text-sm font-semibold">{e.event}</h3>
            <dl className="grid grid-cols-[8rem_1fr] gap-y-1 text-sm">
              <dt className="text-muted">Event ID</dt>
              <dd className="font-mono text-xs">{e.id}</dd>
              <dt className="text-muted">User</dt>
              <dd>{u.email}</dd>
              {typeof (e.data as Record<string, unknown>).organization_id === "string" && (
                <>
                  <dt className="text-muted">Organization</dt>
                  <dd>
                    <Link className="text-accent hover:underline" to={`/${envId}/organizations/${(e.data as Record<string, string>).organization_id}`}>
                      {(e.data as Record<string, string>).organization_id}
                    </Link>
                  </dd>
                </>
              )}
            </dl>
            <JsonViewer value={e.data} />
          </div>
        )}
      />
      {events.hasNextPage && (
        <Button size="sm" onClick={() => void events.fetchNextPage()}>
          Load more
        </Button>
      )}
    </div>
  );
}

/** Impersonate user (P2): a reason, the organization when the user has several, then a new tab. */
function ImpersonateDialog({ open, onClose, userId, memberships }: { open: boolean; onClose: () => void; userId: string; memberships: Array<{ organization_id: string; organization_name?: string | null; status: string }> }) {
  const { api } = useEnvApi();
  const active = memberships.filter((m) => m.status === "active");
  return (
    <FormDialog
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title="Impersonate user"
      description="You will be signed in to the application as this user in a new tab, for up to 60 minutes. The reason is logged with the session."
      initial={{ reason: "", organization_id: active[0]?.organization_id ?? "" }}
      saveLabel="Impersonate"
      onSave={async (v) => {
        const tab = window.open("about:blank", "_blank");
        try {
          const r = check(await api.POST("/dashboard/users/{id}/impersonate", { params: { path: { id: userId } }, body: { reason: v.reason, organization_id: v.organization_id || undefined } }));
          if (tab) {
            tab.opener = null;
            tab.location.href = r.url;
          }
          onClose();
        } catch (e) {
          tab?.close();
          throw e;
        }
      }}
    >
      {(d, set, errors) => (
        <>
          <TextField label="Reason" value={d.reason} onChange={(e) => set({ ...d, reason: e.target.value })} error={errors.reason} autoFocus data-testid="impersonation-reason" />
          {active.length > 1 && (
            <SelectField
              label="Organization"
              value={d.organization_id}
              onChange={(e) => set({ ...d, organization_id: e.target.value })}
              options={active.map((m) => ({ value: m.organization_id, label: m.organization_name ?? m.organization_id }))}
              error={errors.organization_id}
            />
          )}
        </>
      )}
    </FormDialog>
  );
}
