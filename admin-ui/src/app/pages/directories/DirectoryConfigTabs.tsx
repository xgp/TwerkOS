import { useEffect, useState } from "react";
import { useNavigate } from "react-router";
import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Card, Checkbox, ConfirmDialog, FormDialog, MaskedSecret, SecretOnceDialog, SelectField, StatusBadge, Table, TextField, useToast } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, formatDate, useCursor, useEnvApi, useWrite, type Schemas } from "../../api";
import { useOrgRoles } from "../organizations/queries";
import { EventsBrowser } from "../developer/EventsPages";
import { useDirectory } from "./DirectoryPage";
import { TOKEN_SOURCE, TYPE_LABEL, count, dirKeys, effectiveMappings, overrideRows, overridesBody, type Directory, type DirectoryGroup, type OverrideRow } from "./directory";

type Token = Schemas["DirectoryToken"];

/** WorkOS allows a directory two bearer tokens at a time. */
const MAX_TOKENS = 2;

/**
 * Role assignment tab (plan §8.1, D-99): each group's role, chosen from the environment's roles and
 * the organization's own. Once any group is mapped, the directory decides the roles of the members
 * it manages.
 */
export function DirectoryRolesTab() {
  const d = useDirectory();
  const { api, realm } = useEnvApi();
  const toast = useToast();
  const perms = usePermissions();
  const cursor = useCursor();
  const roles = useOrgRoles(d.organization_id);
  const [error, setError] = useState<string | null>(null);
  const list = useQuery({
    queryKey: [...dirKeys.one(realm, d.id), "groups", cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () => check(await api.GET("/dashboard/directories/{id}/groups", { params: { path: { id: d.id }, query: { ...cursor.cursor } } })),
  });
  const map = useWrite(
    async ({ group, role }: { group: DirectoryGroup; role: string | null }) =>
      check(await api.PUT("/dashboard/directories/{id}/groups/{groupId}/role", { params: { path: { id: d.id, groupId: group.id } }, body: { role_slug: role } })),
    { invalidate: [dirKeys.one(realm, d.id)] },
  );
  const choices = roles.data?.data ?? [];
  const defaultRole = choices.find((r) => r.default);
  const roleName = (slug: string) => choices.find((r) => r.slug === slug)?.name ?? slug;
  return (
    <div className="space-y-3">
      <Card
        compact
        title="How roles are assigned"
        description={
          <>
            Once a group is mapped to a role, this directory decides the role of every member it manages: the highest-priority role of the
            member&apos;s mapped groups{roles.data?.multiple_roles ? " (all of them, since members may hold several roles)" : ""}, else the default
            role. Changes apply at once to the members already provisioned.
          </>
        }
        rows={[["Default role", <span key="d" data-testid="default-role">{defaultRole ? defaultRole.name : "—"}</span>]]}
      />
      {error && (
        <p role="alert" className="text-sm text-danger">
          {error}
        </p>
      )}
      <Table<DirectoryGroup>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(g) => g.id}
        page={cursor.page(list.data?.list_metadata)}
        empty="Groups appear here when the identity provider pushes them"
        columns={[
          { key: "name", header: "Group", render: (g) => <span className="font-medium">{g.name ?? <span className="text-muted">Unnamed</span>}</span> },
          { key: "members", header: "Members", render: (g) => <span className="text-muted">{count(g.members, "member")}</span> },
          {
            key: "role",
            header: "Role",
            render: (g) =>
              perms.manage_identity_providers ? (
                <select
                  aria-label={`Role of ${g.name ?? g.id}`}
                  data-testid="group-role-select"
                  className="h-8 rounded-md border border-line bg-well px-2 text-sm outline-none focus:border-accent"
                  value={g.role_slug ?? ""}
                  disabled={map.isPending || !roles.data}
                  onChange={(e) => {
                    setError(null);
                    map.mutate(
                      { group: g, role: e.target.value || null },
                      {
                        onSuccess: (r) => toast.show(`${r.name ?? "Group"}: ${r.role_slug ? roleName(r.role_slug) : "no role"} · ${count(r.memberships_updated, "membership")} updated`),
                        onError: (err) => setError(err.message),
                      },
                    );
                  }}
                >
                  <option value="">No role</option>
                  {choices.map((r) => (
                    <option key={r.slug} value={r.slug}>
                      {r.name}
                    </option>
                  ))}
                </select>
              ) : g.role_slug ? (
                <span>{roleName(g.role_slug)}</span>
              ) : (
                <span className="text-muted">No role</span>
              ),
          },
        ]}
      />
    </div>
  );
}

/**
 * Attributes tab (plan §8.1, D-92): this directory's custom attribute overrides over the
 * environment's mappings, and the mappings that result.
 */
export function DirectoryAttributesTab() {
  const d = useDirectory();
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const settings = useQuery({
    queryKey: ["directory-sync-settings", realm],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/directory-sync/settings")),
  });
  const [rows, setRows] = useState<OverrideRow[]>(() => overrideRows(d.custom_attributes));
  const [error, setError] = useState<string | null>(null);
  const stored = JSON.stringify(d.custom_attributes);
  useEffect(() => setRows(overrideRows(JSON.parse(stored))), [stored]);
  const save = useWrite(
    async (body: OverrideRow[]) => check(await api.PATCH("/dashboard/directories/{id}", { params: { path: { id: d.id } }, body: { custom_attributes: overridesBody(body) } })),
    { invalidate: [dirKeys.one(realm, d.id)], success: "Attribute mappings saved" },
  );
  const predefined = settings.data?.predefined_custom_attributes ?? {};
  const effective = effectiveMappings(settings.data?.custom_attributes ?? [], d.custom_attributes, predefined);
  const dirty = JSON.stringify(overridesBody(rows)) !== JSON.stringify(overridesBody(overrideRows(d.custom_attributes)));
  const canEdit = !!perms.manage_identity_providers;
  const set = (i: number, r: Partial<OverrideRow>) => setRows(rows.map((x, j) => (j === i ? { ...x, ...r } : x)));
  return (
    <div className="space-y-4">
      <Card
        title="Custom attributes of this directory"
        description="The custom_attributes each directory user carries: the environment's mappings with this directory's overrides. Users already provisioned follow on the identity provider's next update of them."
      >
        <div className="px-5 pb-4">
          <Table<(typeof effective)[number]>
            rows={effective}
            loading={settings.isPending}
            rowKey={(m) => m.name}
            empty="No custom attributes are mapped"
            columns={[
              { key: "name", header: "Attribute", render: (m) => <span className="font-mono text-xs">{m.name}</span> },
              { key: "path", header: "SCIM path", render: (m) => <span className="font-mono text-xs text-muted">{m.path}</span> },
              { key: "source", header: "From", render: (m) => <span className="text-muted" data-testid="mapping-source">{m.source === "directory" ? "This directory" : "Environment"}</span> },
            ]}
          />
        </div>
      </Card>
      <Card
        title="Overrides"
        description={`An override maps a name to another SCIM path in this directory, adds a name, or removes an environment mapping here. A predefined name (${Object.keys(predefined).join(", ") || "none"}) may leave the path blank for its default.`}
        actions={
          <Can permission="manage_identity_providers">
            <Button size="sm" onClick={() => setRows([...rows, { name: "", path: "", remove: false }])} data-testid="add-override">
              Add override
            </Button>
          </Can>
        }
      >
        <div className="space-y-3 px-5 pb-4">
          {rows.length === 0 && <p className="text-sm text-muted">This directory uses the environment&apos;s mappings as they are.</p>}
          {rows.map((r, i) => (
            <div key={i} className="flex items-end gap-3" data-testid="override-row">
              <TextField label="Name" value={r.name} disabled={!canEdit} onChange={(e) => set(i, { name: e.target.value })} className="w-48" data-testid="override-name" />
              <TextField
                label="SCIM path"
                value={r.remove ? "" : r.path}
                disabled={!canEdit || r.remove}
                placeholder={r.remove ? "Not mapped here" : (predefined[r.name.trim()] ?? "")}
                onChange={(e) => set(i, { path: e.target.value })}
                className="min-w-0 flex-1"
                data-testid="override-path"
              />
              <div className="pb-1.5">
                <Checkbox label="Remove here" checked={r.remove} disabled={!canEdit} onChange={(remove) => set(i, { remove })} testId="override-remove" />
              </div>
              {canEdit && (
                <Button size="sm" variant="ghost" aria-label="Delete override" onClick={() => setRows(rows.filter((_, j) => j !== i))}>
                  Delete
                </Button>
              )}
            </div>
          ))}
          {error && (
            <p role="alert" className="text-sm text-danger">
              {error}
            </p>
          )}
          {canEdit && (
            <div className="flex justify-end gap-2">
              <Button disabled={!dirty || save.isPending} onClick={() => { setError(null); setRows(overrideRows(d.custom_attributes)); }}>
                Discard
              </Button>
              <Button
                variant="primary"
                disabled={!dirty || save.isPending}
                data-testid="save-overrides"
                onClick={() => {
                  setError(null);
                  save.mutate(rows, { onError: (e) => setError(e.message) });
                }}
              >
                Save
              </Button>
            </div>
          )}
        </div>
      </Card>
    </div>
  );
}

/** Phase Two's switches of a directory, as the Settings tab names them (plan §5.5). */
export const SWITCHES = [
  { key: "enabled", label: "Enabled", description: "A disabled directory refuses the identity provider's requests and shows as Inactive." },
  { key: "email_as_username", label: "Email as username", description: "Provisioned users are keyed by their email, as WorkOS keys them." },
  { key: "link_idp", label: "Link to the organization's identity provider", description: "Provisioned users sign in through the organization's SSO connection." },
  { key: "adopt_federated_users", label: "Adopt users who signed in by SSO", description: "A user who signed in by SSO before being provisioned is taken over instead of refused." },
  { key: "manage_all_users", label: "Manage all members", description: "The directory manages every member of the organization, not only those it provisioned." },
] as const;

type Switches = Record<(typeof SWITCHES)[number]["key"], boolean>;

/** Settings tab (plan §8.1, D-104): name and type, Phase Two's five switches. */
export function DirectorySettingsTab() {
  const d = useDirectory();
  const { api, realm } = useEnvApi();
  const [dialog, setDialog] = useState<null | "details" | "switches">(null);
  const save = useWrite(
    async (body: Partial<Switches> & { name?: string; type?: Directory["type"] }) => check(await api.PATCH("/dashboard/directories/{id}", { params: { path: { id: d.id } }, body })),
    { invalidate: [dirKeys.one(realm, d.id), dirKeys.ofOrg(realm, d.organization_id)], success: "Saved" },
  );
  const switches = Object.fromEntries(SWITCHES.map((s) => [s.key, d[s.key]])) as Switches;
  return (
    <div className="space-y-4">
      <Card
        title="Directory"
        actions={
          <Can permission="manage_identity_providers">
            <Button size="sm" onClick={() => setDialog("details")} data-testid="edit-directory">
              Edit
            </Button>
          </Can>
        }
        rows={[
          ["Name", <span key="n" data-testid="setting-name">{d.name}</span>],
          ["Type", <span key="t" data-testid="setting-type">{TYPE_LABEL[d.type] ?? d.type}</span>],
        ]}
      />
      <Card
        title="Provisioning"
        description="How the SCIM server treats the users this directory provisions."
        actions={
          <Can permission="manage_identity_providers">
            <Button size="sm" onClick={() => setDialog("switches")} data-testid="edit-switches">
              Edit
            </Button>
          </Can>
        }
        rows={SWITCHES.map((s) => [
          s.label,
          <span key={s.key} data-testid={`switch-${s.key}`}>
            <StatusBadge tone={d[s.key] ? "success" : "neutral"}>{d[s.key] ? "On" : "Off"}</StatusBadge>
          </span>,
        ])}
      />
      <FormDialog
        open={dialog === "details"}
        onOpenChange={(o) => setDialog(o ? "details" : null)}
        title="Edit directory"
        initial={{ name: d.name, type: d.type }}
        onSave={(v) => save.mutateAsync({ name: v.name, type: v.type })}
      >
        {(v, set, errors) => (
          <>
            <TextField label="Name" value={v.name} onChange={(e) => set({ ...v, name: e.target.value })} error={errors.name} data-testid="directory-name" />
            <SelectField
              label="Type"
              value={v.type}
              error={errors.type}
              options={Object.entries(TYPE_LABEL).map(([value, label]) => ({ value, label }))}
              onChange={(e) => set({ ...v, type: e.target.value as Directory["type"] })}
              data-testid="directory-type-select"
            />
          </>
        )}
      </FormDialog>
      <FormDialog<Switches>
        open={dialog === "switches"}
        onOpenChange={(o) => setDialog(o ? "switches" : null)}
        title="Provisioning"
        initial={switches}
        onSave={(v) => save.mutateAsync(v)}
      >
        {(v, set) => (
          <div className="space-y-3">
            {SWITCHES.map((s) => (
              <Checkbox key={s.key} testId={`toggle-${s.key}`} label={s.label} description={s.description} checked={v[s.key]} onChange={(on) => set({ ...v, [s.key]: on })} />
            ))}
          </div>
        )}
      </FormDialog>
    </div>
  );
}

/**
 * Events tab (plan §8.1, D-105): the Events page limited to `dsync.*`, the directory's organization
 * and the time since the directory was made. An organization has one directory at a time, so these
 * are this directory's events.
 */
export function DirectoryEventsTab() {
  const d = useDirectory();
  return (
    <EventsBrowser
      scope={{ prefix: "dsync.", organization_id: d.organization_id, since: d.created_at }}
      header={(exportAs) => (
        <div className="flex items-center justify-between gap-3">
          <p className="text-sm text-muted">The Directory Sync events of this directory. Events are kept for 30 days.</p>
          <span className="flex gap-2">
            <Button size="sm" onClick={() => void exportAs("csv")} data-testid="export-csv">
              Export CSV
            </Button>
            <Button size="sm" onClick={() => void exportAs("jsonl")}>
              Export JSON lines
            </Button>
          </span>
        </div>
      )}
    />
  );
}

/** Delete (plan §8.1, §5.5): typed `DELETE DIRECTORY`, then back to the organization. */
export function DirectoryDeleteTab() {
  const d = useDirectory();
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const perms = usePermissions();
  const [open, setOpen] = useState(false);
  if (!perms.manage_identity_providers) return <p className="text-sm text-muted">Deleting a directory needs the Manage identity providers permission.</p>;
  return (
    <>
      <section className="rounded-xl border border-danger/40 bg-surface">
        <div className="flex items-start justify-between gap-4 px-5 py-4">
          <div className="space-y-1">
            <h2 className="text-[15px] font-semibold">Delete directory</h2>
            <p className="text-sm text-muted">
              The identity provider can no longer reach this directory, and its directory users and groups are deleted. The organization&apos;s members and
              their users stay, no longer managed by a directory.
            </p>
          </div>
          <Button variant="danger" size="sm" onClick={() => setOpen(true)} data-testid="delete-directory">
            Delete directory
          </Button>
        </div>
      </section>
      <ConfirmDialog
        open={open}
        onOpenChange={setOpen}
        title="Delete directory"
        consequence={`The ${d.name} directory, its tokens, directory users and groups will be deleted. This action is immediate and cannot be undone.`}
        confirmLabel="Delete directory"
        phrase={DELETE_DIRECTORY}
        onConfirm={async () => {
          check(await api.DELETE("/dashboard/directories/{id}", { params: { path: { id: d.id } }, body: { confirm: DELETE_DIRECTORY } }));
          queryClient.removeQueries({ queryKey: dirKeys.one(realm, d.id) });
          await queryClient.invalidateQueries({ queryKey: dirKeys.ofOrg(realm, d.organization_id) });
          setOpen(false);
          navigate(`/${envId}/organizations/${d.organization_id}`);
        }}
      />
    </>
  );
}

const DELETE_DIRECTORY = "DELETE DIRECTORY";

/** Tokens tab (plan §8.1, D-89): at most two bearer tokens, each shown once; source and suffix. */
export function DirectoryTokensTab() {
  const d = useDirectory();
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const [secret, setSecret] = useState<string | null>(null);
  const [revoking, setRevoking] = useState<Token | null>(null);
  const [error, setError] = useState<string | null>(null);
  const tokens = useQuery({
    queryKey: [...dirKeys.one(realm, d.id), "tokens"],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/directories/{id}/tokens", { params: { path: { id: d.id } } })),
  });
  // the directory too: the first token makes an unlinked directory validating
  const invalidate = [dirKeys.one(realm, d.id), dirKeys.ofOrg(realm, d.organization_id)];
  const generate = useWrite(async () => check(await api.POST("/dashboard/directories/{id}/tokens", { params: { path: { id: d.id } } })), { invalidate });
  const revoke = useWrite(async (t: Token) => check(await api.DELETE("/dashboard/directories/{id}/tokens/{tokenId}", { params: { path: { id: d.id, tokenId: t.id } } })), {
    invalidate,
    success: "Token revoked",
  });
  const rows = tokens.data?.data ?? [];
  const full = rows.length >= MAX_TOKENS;
  return (
    <div className="space-y-3">
      <p className="text-sm text-muted">
        The identity provider sends a bearer token with every SCIM request. A directory holds at most {MAX_TOKENS}, so a token can be rotated: generate
        the new one, give it to the identity provider, then revoke the old one.
      </p>
      {error && (
        <p role="alert" className="text-sm text-danger">
          {error}
        </p>
      )}
      <Table<Token>
        rows={rows}
        loading={tokens.isPending}
        rowKey={(t) => t.id}
        toolbar={
          <Can permission="manage_identity_providers">
            <span className="flex items-center gap-3">
              {full && <span className="text-xs text-muted" data-testid="token-limit">Revoke a token to generate another</span>}
              <Button
                variant="primary"
                disabled={full || generate.isPending}
                data-testid="generate-token"
                onClick={() => {
                  setError(null);
                  generate.mutate(undefined, { onSuccess: (r) => setSecret(r.value ?? null), onError: (e) => setError(e.message) });
                }}
              >
                Generate token
              </Button>
            </span>
          </Can>
        }
        rowActions={(t) => [{ label: "Revoke", danger: true, hidden: !perms.manage_identity_providers, onSelect: () => setRevoking(t) }]}
        empty="No bearer token yet: the identity provider cannot connect until one is generated"
        columns={[
          { key: "token", header: "Token", render: (t) => <MaskedSecret prefix="se_" last4={t.token_suffix} /> },
          { key: "source", header: "Source", render: (t) => <span className="text-muted">{TOKEN_SOURCE[t.source] ?? t.source}</span> },
          { key: "created", header: "Created", render: (t) => <span className="text-muted">{formatDate(t.created_at)}</span> },
        ]}
      />
      <SecretOnceDialog open={!!secret} onOpenChange={(o) => !o && setSecret(null)} title="Bearer token" secret={secret ?? ""} />
      <ConfirmDialog
        open={!!revoking}
        onOpenChange={(o) => !o && setRevoking(null)}
        title="Revoke token"
        consequence={`The identity provider holding the token ending in ${revoking?.token_suffix ?? ""} is refused from its next request on.`}
        confirmLabel="Revoke"
        onConfirm={async () => {
          await revoke.mutateAsync(revoking!);
          setRevoking(null);
        }}
      />
    </div>
  );
}
