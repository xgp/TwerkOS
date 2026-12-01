import { useState } from "react";
import { useNavigate, useParams, useSearchParams } from "react-router";
import { DropdownMenu } from "radix-ui";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronDown } from "lucide-react";
import { Button, Card, Checkbox, ConfirmDialog, CopyChip, DetailHeader, FieldGroup, FormDialog, SelectField, StatusBadge, Table, TextField, useToast } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, formatDate, formatDateTime, useEnvApi, useWrite, type Schemas } from "../../api";
import { orgKeys } from "../organizations/queries";

type Connection = Schemas["ConnectionDetail"];

const ALGORITHMS = ["RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512", "EdDSA", "HS256", "HS384", "HS512"];
const AUTH_METHODS = [
  { value: "client_secret_basic", label: "Client secret basic" },
  { value: "client_secret_post", label: "Client secret POST" },
  { value: "private_key_jwt", label: "Private key JWT" },
];

const key = (realm: string, id: string) => ["connection", realm, id] as const;

function Copyable({ value }: { value?: string | null }) {
  return value ? <CopyChip value={value} label="URL" /> : <span className="text-muted">—</span>;
}

function EditConfiguration({ c, open, onOpenChange }: { c: Connection; open: boolean; onOpenChange: (o: boolean) => void }) {
  const { api, realm } = useEnvApi();
  const qc = useQueryClient();
  const write = useWrite(async (fn: () => Promise<Connection>) => fn(), { invalidate: [key(realm, c.id)], success: "Configuration saved" });
  const idp = c.identity_provider;
  const save = (body: Record<string, unknown>) =>
    write.mutateAsync(async () => check(await api.PUT("/dashboard/connections/{id}/configuration", { params: { path: { id: c.id } }, body }))).then(() => qc.invalidateQueries({ queryKey: orgKeys.all(realm) }));
  if (c.protocol === "saml")
    return (
      <FormDialog
        open={open}
        onOpenChange={onOpenChange}
        wide
        title="Edit configuration"
        description="Enter the identity provider's details, or the URL of its SAML metadata."
        initial={{ mode: idp.metadata_url ? "dynamic" : "manual", saml_idp_metadata_url: idp.metadata_url ?? "", saml_entity_id: idp.entity_id ?? "", saml_idp_url: idp.sso_url ?? "", certificate: "" }}
        onSave={(v) => save(v)}
      >
        {(d, set, errors) => (
          <>
            <FieldGroup title="Configuration type">
              <label className="flex items-center gap-2 text-sm">
                <input type="radio" className="accent-accent" checked={d.mode === "dynamic"} onChange={() => set({ ...d, mode: "dynamic" })} /> Dynamic configuration (metadata URL)
              </label>
              <label className="flex items-center gap-2 text-sm">
                <input type="radio" className="accent-accent" checked={d.mode === "manual"} onChange={() => set({ ...d, mode: "manual" })} data-testid="saml-manual" /> Manual configuration
              </label>
            </FieldGroup>
            {d.mode === "dynamic" ? (
              <TextField label="Metadata URL" value={d.saml_idp_metadata_url} onChange={(e) => set({ ...d, saml_idp_metadata_url: e.target.value })} error={errors.saml_idp_metadata_url} />
            ) : (
              <>
                <TextField label="IdP URI (Entity ID)" value={d.saml_entity_id} onChange={(e) => set({ ...d, saml_entity_id: e.target.value })} error={errors.saml_entity_id} />
                <TextField label="IdP SSO URL" value={d.saml_idp_url} onChange={(e) => set({ ...d, saml_idp_url: e.target.value })} error={errors.saml_idp_url} />
                <div className="space-y-1">
                  <label className="block text-sm font-medium">X.509 certificate</label>
                  <input
                    type="file"
                    accept=".pem,.key,.crt,.cer,.cert"
                    data-testid="certificate-file"
                    onChange={async (e) => {
                      const f = e.target.files?.[0];
                      if (f) set({ ...d, certificate: await f.text() });
                    }}
                    className="block text-sm"
                  />
                  {d.certificate && <p className="text-xs text-success">Certificate loaded</p>}
                  {!d.certificate && idp.certificates?.length ? <p className="text-xs text-muted">Leave empty to keep the current certificate.</p> : null}
                  {errors.certificate && <p className="text-xs text-danger">{errors.certificate}</p>}
                </div>
              </>
            )}
          </>
        )}
      </FormDialog>
    );
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      wide
      title="Edit configuration"
      description="The identity provider's OpenID Connect details. The discovery document is read when you save."
      initial={{
        discovery_endpoint: idp.discovery_endpoint ?? "",
        client_id: idp.client_id ?? "",
        client_secret: idp.client_secret ?? "",
        auth_method: idp.auth_method ?? "client_secret_basic",
        signing_algorithm: idp.signing_algorithm ?? "RS256",
        use_userinfo: idp.use_userinfo ?? true,
        require_pkce: idp.require_pkce ?? false,
      }}
      onSave={(v) => save(v)}
    >
      {(d, set, errors) => (
        <>
          <TextField label="Discovery endpoint" placeholder="https://idp.example.com/.well-known/openid-configuration" value={d.discovery_endpoint} onChange={(e) => set({ ...d, discovery_endpoint: e.target.value })} error={errors.discovery_endpoint} />
          <TextField label="Client ID" value={d.client_id} onChange={(e) => set({ ...d, client_id: e.target.value })} error={errors.client_id} />
          <TextField label="Client secret" type="password" value={d.client_secret} onChange={(e) => set({ ...d, client_secret: e.target.value })} error={errors.client_secret} />
          <FieldGroup title="Advanced settings">
            <SelectField label="Authentication method" value={d.auth_method} onChange={(e) => set({ ...d, auth_method: e.target.value })} options={AUTH_METHODS} error={errors.auth_method} />
            <SelectField
              label="ID token signing algorithm"
              hint="Private key JWT requires an asymmetric signing algorithm."
              value={d.signing_algorithm}
              onChange={(e) => set({ ...d, signing_algorithm: e.target.value })}
              options={ALGORITHMS.map((a) => ({ value: a, label: a }))}
              error={errors.signing_algorithm}
            />
            <Checkbox label="Use userinfo endpoint" checked={d.use_userinfo} onChange={(on) => set({ ...d, use_userinfo: on })} />
            <Checkbox label="Require PKCE" checked={d.require_pkce} onChange={(on) => set({ ...d, require_pkce: on })} />
          </FieldGroup>
        </>
      )}
    </FormDialog>
  );
}

/** The SSO connection page (dashboard spec §4.11, implementation spec 5.7). */
export function ConnectionPage() {
  const { connectionId = "" } = useParams();
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const toast = useToast();
  const perms = usePermissions();
  const qc = useQueryClient();
  const [dialog, setDialog] = useState<null | "rename" | "config" | "delete" | "disable" | "mapping">(null);
  const [params, setParams] = useSearchParams();
  const tab = params.get("tab") === "sessions" ? "sessions" : "connection";
  const conn = useQuery({ queryKey: key(realm, connectionId), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/connections/{id}", { params: { path: { id: connectionId } } })) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key(realm, connectionId), orgKeys.all(realm)] });
  if (conn.isPending) return <p className="text-sm text-muted">Loading…</p>;
  if (conn.isError) return <p role="alert">{conn.error.message}</p>;
  const c = conn.data;
  const active = c.state === "active";
  const orgName = c.organization_name ?? "Organization";
  const sp = c.service_provider;
  const idp = c.identity_provider;
  const update = (body: { name?: string; enabled?: boolean }, done: string) =>
    write.mutateAsync(async () => check(await api.PUT("/dashboard/connections/{id}", { params: { path: { id: c.id } }, body }))).then(() => toast.show(done));
  return (
    <div className="space-y-6">
      <DetailHeader
        crumbs={[
          { label: "Organizations", to: `/${envId}/organizations` },
          { label: orgName, to: c.organization_id ? `/${envId}/organizations/${c.organization_id}` : undefined },
          { label: "SSO connection" },
        ]}
        title={c.name}
        id={c.id}
        chips={
          <>
            <StatusBadge tone={active ? "success" : "neutral"}>{active ? "Active" : "Inactive"}</StatusBadge>
            <span className="text-xs text-muted">
              {c.protocol === "saml" ? "SAML" : "OpenID Connect"} · {c.connection_type}
            </span>
          </>
        }
        actions={
          perms.manage_identity_providers && (
            <DropdownMenu.Root>
              <DropdownMenu.Trigger asChild>
                <Button data-testid="connection-actions">
                  Actions <ChevronDown size={14} />
                </Button>
              </DropdownMenu.Trigger>
              <DropdownMenu.Portal>
                <DropdownMenu.Content align="end" className="z-50 min-w-44 rounded-lg border border-line bg-surface p-1 text-sm shadow-xl">
                  <DropdownMenu.Item className="cursor-pointer rounded px-2 py-1.5 outline-none hover:bg-subtle" onSelect={() => setDialog("rename")}>
                    Rename connection
                  </DropdownMenu.Item>
                  <DropdownMenu.Item className="cursor-pointer rounded px-2 py-1.5 outline-none hover:bg-subtle" onSelect={() => (c.enabled ? setDialog("disable") : void update({ enabled: true }, "Connection enabled"))}>
                    {c.enabled ? "Disable connection" : "Enable connection"}
                  </DropdownMenu.Item>
                  <DropdownMenu.Item className="cursor-pointer rounded px-2 py-1.5 text-danger outline-none hover:bg-subtle" onSelect={() => setDialog("delete")}>
                    Delete connection
                  </DropdownMenu.Item>
                </DropdownMenu.Content>
              </DropdownMenu.Portal>
            </DropdownMenu.Root>
          )
        }
      />
      <nav className="flex gap-5 border-b border-line" aria-label="Connection">
        {(["connection", "sessions"] as const).map((t) => (
          <button
            key={t}
            type="button"
            data-testid={`tab-${t}`}
            onClick={() => setParams(t === "sessions" ? { tab: "sessions" } : {})}
            className={`border-b-2 px-1 pb-2 text-sm ${tab === t ? "border-ink font-medium text-ink" : "border-transparent text-muted hover:text-ink"}`}
          >
            {t === "connection" ? "Connection" : "Sessions"}
          </button>
        ))}
      </nav>
      {tab === "sessions" ? (
        <ConnectionSessions id={c.id} />
      ) : (
      <>
      <Card
        title="Service Provider Details"
        description={
          <span className="text-warning">
            {c.protocol === "saml" ? "The ACS URL" : "The Redirect URI"} must be added to the {orgName} identity provider's settings to complete this connection.
          </span>
        }
        rows={
          c.protocol === "saml"
            ? [
                ["SP Entity ID", <Copyable key="e" value={sp.entity_id} />],
                ["ACS URL", <Copyable key="a" value={sp.acs_url} />],
                ["SP Metadata URL", <Copyable key="m" value={sp.metadata_url} />],
              ]
            : [["Redirect URI", <Copyable key="r" value={sp.redirect_uri} />]]
        }
      />
      <Card
        title="Identity provider configuration"
        description={
          c.configuration_complete ? (
            "Manage the IdP configuration or set up using the Admin Portal."
          ) : (
            <span className="text-warning" data-testid="config-incomplete">
              This connection requires {c.protocol === "saml" ? "an SSO URL and a certificate" : "a discovery endpoint and a client ID"}. Manage the IdP configuration or set up
              using the Admin Portal.
            </span>
          )
        }
        actions={
          <Can permission="manage_identity_providers">
            <Button size="sm" onClick={() => setDialog("config")} data-testid="edit-configuration">
              Edit configuration
            </Button>
          </Can>
        }
        rows={
          c.protocol === "saml"
            ? [
                ["Metadata URL", idp.metadata_url ?? <span className="text-muted">—</span>],
                ["IdP URI (Entity ID)", idp.entity_id ?? <span className="text-muted">—</span>],
                ["IdP SSO URL", idp.sso_url ?? <span className="text-muted">—</span>],
                [
                  "X.509 certificate",
                  idp.certificates?.length ? (
                    <span key="c" className="space-y-1">
                      {idp.certificates.map((x, i) => (
                        <span key={i} className="flex items-center gap-2">
                          {x.error ? <span className="text-danger">{x.error}</span> : <span>Expires {formatDate(x.expires_at)}</span>}
                          {x.expired && <StatusBadge tone="danger">Expired</StatusBadge>}
                          {!x.expired && x.expiring_soon && <StatusBadge tone="warning">Expires within 90 days</StatusBadge>}
                        </span>
                      ))}
                    </span>
                  ) : (
                    <span className="text-muted">None</span>
                  ),
                ],
              ]
            : [
                ["Discovery endpoint", idp.discovery_endpoint ?? <span className="text-muted">—</span>],
                ["Client ID", idp.client_id ?? <span className="text-muted">—</span>],
                ["Client secret", idp.client_secret ? <span className="font-mono">{idp.client_secret}</span> : <span className="text-muted">—</span>],
                ["Authentication method", AUTH_METHODS.find((m) => m.value === idp.auth_method)?.label ?? idp.auth_method],
                ["ID token signing algorithm", idp.signing_algorithm],
                ["Use userinfo endpoint", idp.use_userinfo ? "Yes" : "No"],
                ["Require PKCE", idp.require_pkce ? "Yes" : "No"],
              ]
        }
      />
      <Card
        title="Attribute mapping"
        description="Configure how attributes are mapped between the identity provider (IdP) and Single Sign-On profiles."
        actions={
          <Can permission="manage_identity_providers">
            <Button size="sm" onClick={() => setDialog("mapping")} data-testid="edit-attribute-mapping">
              Edit attribute mapping
            </Button>
          </Can>
        }
      >
        <table className="w-full text-sm" data-testid="attribute-mapping">
          <thead className="text-left text-muted">
            <tr>
              <th className="py-1 font-medium">Attribute name</th>
              <th className="py-1 font-medium">IdP field name</th>
            </tr>
          </thead>
          <tbody>
            {c.attribute_mapping.map((a) => (
              <tr key={a.attribute}>
                <td className="py-1 font-mono text-xs">{a.attribute}</td>
                <td className="py-1 font-mono text-xs">{a.idp_field}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </Card>
      </>
      )}
      <EditConfiguration c={c} open={dialog === "config"} onOpenChange={(o) => !o && setDialog(null)} />
      <FormDialog
        open={dialog === "mapping"}
        onOpenChange={(o) => !o && setDialog(null)}
        title="Edit attribute mapping"
        description={c.protocol === "saml" ? "The SAML attribute each profile field comes from. idpId may be NameID or an attribute." : "The claim each profile field comes from. An OpenID Connect subject is always sub."}
        initial={Object.fromEntries(c.attribute_mapping.map((a) => [a.attribute, a.idp_field])) as Record<string, string>}
        onSave={async (v) => {
          const body = Object.fromEntries(Object.entries(v).filter(([k]) => c.protocol === "saml" || k !== "idpId"));
          await write.mutateAsync(async () => check(await api.PUT("/dashboard/connections/{id}/attribute-mapping", { params: { path: { id: c.id } }, body })));
          toast.show("Attribute mapping saved");
        }}
      >
        {(d, set, errors) => (
          <>
            {c.attribute_mapping.map((a) => (
              <TextField
                key={a.attribute}
                label={a.attribute}
                value={d[a.attribute] ?? ""}
                disabled={c.protocol !== "saml" && a.attribute === "idpId"}
                onChange={(e) => set({ ...d, [a.attribute]: e.target.value })}
                error={errors[a.attribute]}
                data-testid={`mapping-${a.attribute}`}
              />
            ))}
          </>
        )}
      </FormDialog>
      <FormDialog
        open={dialog === "rename"}
        onOpenChange={(o) => !o && setDialog(null)}
        title="Rename connection"
        initial={{ name: c.name }}
        onSave={(v) => update({ name: v.name }, "Connection renamed")}
      >
        {(d, set, errors) => <TextField label="Name" value={d.name} onChange={(e) => set({ name: e.target.value })} error={errors.name} autoFocus />}
      </FormDialog>
      <ConfirmDialog
        open={dialog === "disable"}
        onOpenChange={(o) => !o && setDialog(null)}
        title="Disable connection"
        consequence={`Members of ${orgName} can no longer sign in through this connection until it is enabled again.`}
        confirmLabel="Disable connection"
        onConfirm={() => update({ enabled: false }, "Connection disabled")}
      />
      <ConfirmDialog
        open={dialog === "delete"}
        onOpenChange={(o) => !o && setDialog(null)}
        title="Delete connection"
        consequence="The identity provider and its users' links to it are removed. This cannot be undone."
        confirmLabel="Delete connection"
        phrase="DELETE CONNECTION"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.DELETE("/dashboard/connections/{id}", { params: { path: { id: c.id } }, body: { confirm: "DELETE CONNECTION" } })));
          await qc.invalidateQueries({ queryKey: orgKeys.all(realm) });
          navigate(c.organization_id ? `/${envId}/organizations/${c.organization_id}` : `/${envId}/organizations`);
        }}
      />
    </div>
  );
}

/** The Sessions tab (P2): sign-ins through the connection, and failed ones with the error explained. */
function ConnectionSessions({ id }: { id: string }) {
  const { api, realm } = useEnvApi();
  const list = useQuery({ queryKey: ["connection-sessions", realm, id], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/connections/{id}/sessions", { params: { path: { id } } })) });
  return (
    <Table
      rows={list.data?.data ?? []}
      loading={list.isPending}
      rowKey={(r) => r.id}
      empty="Sessions appear here when sign-in attempts are initiated"
      columns={[
        { key: "status", header: "Status", render: (r) => <StatusBadge tone={r.status === "succeeded" ? "success" : "danger"}>{r.status === "succeeded" ? "Succeeded" : "Failed"}</StatusBadge> },
        { key: "email", header: "Email", render: (r) => r.email ?? "—" },
        { key: "origin", header: "Origin", render: (r) => <span className="font-mono text-xs">{r.origin ?? "—"}</span> },
        { key: "date", header: "Date", render: (r) => <span className="text-muted">{formatDateTime(r.created_at)}</span> },
        { key: "why", header: "Error", render: (r) => (r.explanation ? <span className="text-xs text-muted" title={r.error ?? ""}>{r.explanation}</span> : null) },
      ]}
    />
  );
}
