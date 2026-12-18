import { useEffect, useState } from "react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Button, Card, Checkbox, ConfirmDialog, MaskedSecret, SecretOnceDialog, Table, TextField, useToast } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, formatDate, useCursor, useEnvApi, useWrite, type Schemas } from "../../api";
import { useOrgRoles } from "../organizations/queries";
import { useDirectory } from "./DirectoryPage";
import { TOKEN_SOURCE, count, dirKeys, effectiveMappings, overrideRows, overridesBody, type DirectoryGroup, type OverrideRow } from "./directory";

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
                  generate.mutate(undefined, { onSuccess: (r) => setSecret(r.value), onError: (e) => setError(e.message) });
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
