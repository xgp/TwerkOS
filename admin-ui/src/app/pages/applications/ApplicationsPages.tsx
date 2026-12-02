import { useState } from "react";
import { Outlet, useNavigate, useOutletContext, useParams } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { Pencil, Trash2 } from "lucide-react";
import { Button, Card, ConfirmDialog, CopyChip, DetailHeader, FormDialog, RouteTabs, StatusBadge, Table, TextField } from "../../../ui";
import { Can } from "../../permissions";
import { check, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";
import { ApiKeysTable } from "./ApiKeysPage";

type App = Schemas["Application"];
type Uri = Schemas["UriEntry"];

/**
 * The .env lines the WorkOS SDKs read: client ID, where the API key comes from (shown once), and the
 * API host as WORKOS_API_HOSTNAME (no port), WORKOS_API_PORT and WORKOS_API_HTTPS when they differ
 * from the defaults (443, https).
 */
export function envLines(clientId: string, apiBase: string): string {
  const u = new URL(apiBase);
  const lines = [
    `WORKOS_CLIENT_ID=${clientId}`,
    "WORKOS_API_KEY=sk_test_…  # create one on the API Keys page; it is shown once",
    `WORKOS_API_HOSTNAME=${u.hostname}`,
  ];
  if (u.port) lines.push(`WORKOS_API_PORT=${u.port}`);
  if (u.protocol === "http:") lines.push("WORKOS_API_HTTPS=false");
  return lines.join("\n");
}

/** The .env block of an application, with a copy button. */
export function EnvBlock({ clientId, apiBase }: { clientId: string; apiBase: string }) {
  const text = envLines(clientId, apiBase);
  return (
    <div className="relative rounded-md border border-line bg-well p-3 font-mono text-xs leading-6" data-testid="env-block">
      <pre className="whitespace-pre-wrap break-all pr-16">{text}</pre>
      <span className="absolute right-2 top-2">
        <CopyChip value={text} label=".env" text="Copy" />
      </span>
    </div>
  );
}

export function ApplicationsPage() {
  const { api, realm } = useEnvApi();
  const navigate = useNavigate();
  const [search, setSearch] = useState("");
  const [creating, setCreating] = useState(false);
  const apps = useQuery({
    queryKey: ["applications", realm, search],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/applications", { params: { query: { search: search || undefined } } })),
  });
  return (
    <>
      <PageHeader
        title="Applications"
        description="Manage multiple products that share the same set of users and organizations."
        actions={
          <Can permission="manage_clients">
            <Button variant="primary" onClick={() => setCreating(true)} data-testid="create-application">
              Create application
            </Button>
          </Can>
        }
      />
      <Table<App>
        rows={apps.data?.data ?? []}
        loading={apps.isPending}
        rowKey={(a) => a.client_id}
        search={{ value: search, onChange: setSearch, placeholder: "Search applications" }}
        onRowClick={(a) => navigate(a.client_id)}
        columns={[
          {
            key: "name",
            header: "Name",
            render: (a) => (
              <span className="flex items-center gap-2 font-medium">
                {a.name}
                {a.default && <StatusBadge>Default</StatusBadge>}
              </span>
            ),
          },
          { key: "id", header: "Client ID", render: (a) => <CopyChip value={a.client_id} label="Client ID" /> },
          { key: "redirect", header: "Default redirect URI", render: (a) => <span className="text-muted">{a.redirect_uris.find((u) => u.default)?.uri ?? "—"}</span> },
        ]}
      />
      <FormDialog
        open={creating}
        onOpenChange={setCreating}
        title="Create application"
        initial={{ name: "" }}
        saveLabel="Create application"
        onSave={async (v) => {
          const a = check(await api.POST("/dashboard/applications", { body: v }));
          navigate(a.client_id);
        }}
      >
        {(d, set, errors) => <TextField label="Name" value={d.name} onChange={(e) => set({ name: e.target.value })} error={errors.name} autoFocus />}
      </FormDialog>
    </>
  );
}

function useApp(): App {
  return useOutletContext<App>();
}

export function ApplicationPage() {
  const { clientId = "" } = useParams();
  const { api, realm, envId } = useEnvApi();
  const app = useQuery({
    queryKey: ["applications", realm, "one", clientId],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/applications/{clientId}", { params: { path: { clientId } } })),
  });
  if (app.isPending) return <p className="text-sm text-muted">Loading…</p>;
  if (app.isError) return <p role="alert">{app.error.message}</p>;
  const a = app.data;
  return (
    <div className="space-y-6">
      <DetailHeader
        crumbs={[{ label: "Applications", to: `/${envId}/applications` }, { label: a.name }]}
        title={a.name}
        id={a.client_id}
        chips={a.default ? <StatusBadge>Default</StatusBadge> : undefined}
      />
      <RouteTabs
        tabs={[
          { label: "Details", to: "." },
          { label: "Redirects", to: "redirects" },
          { label: "Sessions", to: "sessions" },
          { label: "API keys", to: "api-keys" },
        ]}
      />
      <Outlet context={a} />
    </div>
  );
}

function useAppWrite(_app: App) {
  const { realm } = useEnvApi();
  return useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [["applications", realm]], success: "Saved" });
}

export function AppDetailsTab() {
  const a = useApp();
  const { api, envId } = useEnvApi();
  const navigate = useNavigate();
  const overview = useQuery({ queryKey: ["overview", envId], queryFn: async () => check(await api.GET("/dashboard/overview")) });
  const [dialog, setDialog] = useState<null | "rename" | "delete">(null);
  const write = useAppWrite(a);
  const p = { params: { path: { clientId: a.client_id } } };
  return (
    <div className="space-y-4">
      <Card
        title="Application"
        rows={[
          ["Name", <span key="n" className="flex items-center gap-2">{a.name}{a.default && <StatusBadge>Default</StatusBadge>}</span>],
          ["Created", a.created_at ? new Date(a.created_at).toLocaleDateString() : "—"],
        ]}
        actions={
          <Can permission="manage_clients">
            <Button size="sm" onClick={() => setDialog("rename")}>Edit name</Button>
          </Can>
        }
      />
      <Card title="Environment variables" description="Add these to your application's .env file.">
        <EnvBlock clientId={a.client_id} apiBase={overview.data?.api_base_url ?? "https://localhost"} />
      </Card>
      <Can permission="manage_clients">
        <section className="rounded-xl border border-danger/40 bg-surface">
          <div className="flex items-start justify-between gap-4 px-5 py-4">
            <div className="space-y-1">
              <h2 className="text-[15px] font-semibold">Danger zone</h2>
              <p className="text-sm text-muted">
                {a.default
                  ? "The default application cannot be deleted. Instead, we recommend updating and renaming this application to meet your needs."
                  : "Delete this application. Sign-ins and API keys for it stop working."}
              </p>
            </div>
            <Button variant="danger" size="sm" disabled={a.default} onClick={() => setDialog("delete")}>
              Delete application
            </Button>
          </div>
        </section>
      </Can>
      <FormDialog open={dialog === "rename"} onOpenChange={(o) => setDialog(o ? "rename" : null)} title="Edit name" initial={{ name: a.name }} onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/applications/{clientId}", { ...p, body: v })))}>
        {(d, set, errors) => <TextField label="Name" value={d.name} onChange={(e) => set({ name: e.target.value })} error={errors.name} />}
      </FormDialog>
      <ConfirmDialog
        open={dialog === "delete"}
        onOpenChange={(o) => setDialog(o ? "delete" : null)}
        title="Delete application"
        consequence={`${a.name} and its sign-in settings will be deleted. This cannot be undone.`}
        confirmLabel="Delete application"
        phrase="DELETE APPLICATION"
        onConfirm={async () => {
          check(await api.DELETE("/dashboard/applications/{clientId}", { ...p, body: { confirm: "DELETE APPLICATION" } }));
          await write.mutateAsync(async () => undefined);
          navigate(`/${envId}/applications`);
        }}
      />
    </div>
  );
}

/** A list of URIs with a default, as the Redirect URIs and Sign-out URIs dialogs edit them. */
function UriListEditor({ value, onChange, errors, field, wildcards }: { value: Uri[]; onChange: (v: Uri[]) => void; errors: Record<string, string>; field: string; wildcards: boolean }) {
  const [draft, setDraft] = useState("");
  return (
    <div className="space-y-2">
      <div className="flex gap-2">
        <input
          aria-label="URI"
          value={draft}
          placeholder="https://app.example.com/callback"
          onChange={(e) => setDraft(e.target.value)}
          className="h-8 flex-1 rounded-md border border-line bg-well px-2.5 text-sm outline-none focus:border-accent"
        />
        <Button
          onClick={() => {
            if (!draft.trim()) return;
            onChange([...value, { uri: draft.trim(), default: value.length === 0 }]);
            setDraft("");
          }}
        >
          Add
        </Button>
      </div>
      <ul className="divide-y divide-line rounded-md border border-line" data-testid={`${field}-list`}>
        {value.map((u, i) => (
          <li key={i} className="flex items-center justify-between gap-2 px-2.5 py-1.5 text-sm">
            <span className="min-w-0">
              <span className="block truncate font-mono text-xs">{u.uri}</span>
              {errors[`${field}.${i}`] && <span className="text-xs text-danger">{errors[`${field}.${i}`]}</span>}
            </span>
            <span className="flex shrink-0 items-center gap-1.5">
              {u.default ? (
                <StatusBadge>Default</StatusBadge>
              ) : (
                <Button size="sm" variant="ghost" disabled={u.uri.includes("*")} title={u.uri.includes("*") ? "A wildcard URI cannot be the default" : undefined} onClick={() => onChange(value.map((x, j) => ({ ...x, default: j === i })))}>
                  Set as default
                </Button>
              )}
              <button
                type="button"
                aria-label={`Delete ${u.uri}`}
                disabled={u.default && value.length === 1}
                onClick={() => {
                  const next = value.filter((_, j) => j !== i);
                  if (u.default && next.length) next[next.findIndex((x) => !x.uri.includes("*")) >= 0 ? next.findIndex((x) => !x.uri.includes("*")) : 0]!.default = true;
                  onChange(next);
                }}
                className="rounded p-1 text-muted hover:text-danger disabled:opacity-40"
              >
                <Trash2 size={14} />
              </button>
            </span>
          </li>
        ))}
        {value.length === 0 && <li className="px-2.5 py-2 text-xs text-muted">None yet.</li>}
      </ul>
      {errors[field] && <p className="text-xs text-danger">{errors[field]}</p>}
      <p className="text-xs text-muted">
        {wildcards ? "Wildcards * can be used for subdomains except in the default URI." : "Wildcards are disabled for production environments on this server."}
      </p>
    </div>
  );
}

type Redirects = Schemas["ApplicationRedirects"];

export function AppRedirectsTab() {
  const a = useApp();
  const { api } = useEnvApi();
  const write = useAppWrite(a);
  const [editing, setEditing] = useState<null | "redirect" | "logout" | "initiate" | "signup" | "invitation" | "reset">(null);
  const current: Redirects = {
    redirect_uris: a.redirect_uris,
    logout_uris: a.logout_uris,
    initiate_login_uri: a.initiate_login_uri ?? null,
    signup_url: a.signup_url ?? null,
    invitation_url: a.invitation_url ?? null,
    password_reset_url: a.password_reset_url ?? null,
  };
  const save = (v: Redirects) => write.mutateAsync(async () => check(await api.PUT("/dashboard/applications/{clientId}/redirects", { params: { path: { clientId: a.client_id } }, body: v })));
  const more = (l: Uri[]) => (l.length ? `${(l.find((u) => u.default) ?? l[0])!.uri}${l.length > 1 ? ` +${l.length - 1} more` : ""}` : "—");
  const rows: Array<[string, string, string, NonNullable<typeof editing>]> = [
    ["Redirect URIs", "Where users are directed after completing authentication. At least one redirect URI must be set as the default.", more(a.redirect_uris), "redirect"],
    ["Initiate login URI", "A custom initiate login URI that redirects users to your own sign-in page.", a.initiate_login_uri ?? "—", "initiate"],
    ["Sign-out URIs", "Where users are directed after signing out of your application. The default is used when no sign-out URI is given.", more(a.logout_uris), "logout"],
    ["Sign-up URL", "Where new users are directed to sign up. This server hosts a sign-up page by default.", a.signup_url ?? "Hosted sign-up page", "signup"],
    ["User invitation URL", "Where invited users accept an invitation. If an Initiate login URI is set, invitation links go there first.", a.invitation_url ?? "Hosted invitation page", "invitation"],
    ["Password reset URL", "Where users reset their password.", a.password_reset_url ?? "Hosted password reset", "reset"],
  ];
  const single: Record<string, keyof Redirects> = { initiate: "initiate_login_uri", signup: "signup_url", invitation: "invitation_url", reset: "password_reset_url" };
  return (
    <>
      <div className="overflow-hidden rounded-xl border border-line bg-well">
        <table className="w-full text-sm">
          <thead className="border-b border-line bg-surface text-left">
            <tr>
              <th className="px-4 py-2.5 font-semibold">Type</th>
              <th className="px-4 py-2.5 font-semibold">Value</th>
              <th className="w-12" />
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            {rows.map(([label, help, value, key]) => (
              <tr key={key} data-testid={`redirect-row-${key}`}>
                <td className="px-4 py-2.5 font-medium" title={help}>
                  {label}
                </td>
                <td className="px-4 py-2.5 font-mono text-xs text-muted">{value}</td>
                <td className="px-3 text-right">
                  <Can permission="manage_clients">
                    <button type="button" aria-label={`Edit ${label}`} onClick={() => setEditing(key)} className="rounded p-1 text-muted hover:text-ink">
                      <Pencil size={14} />
                    </button>
                  </Can>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {(editing === "redirect" || editing === "logout") && (
        <FormDialog
          open
          wide
          onOpenChange={(o) => !o && setEditing(null)}
          title={editing === "redirect" ? "Redirect URIs" : "Sign-out URIs"}
          initial={current}
          onSave={save}
        >
          {(d, set, errors) =>
            editing === "redirect" ? (
              <UriListEditor field="redirect_uris" value={d.redirect_uris} onChange={(v) => set({ ...d, redirect_uris: v })} errors={errors} wildcards={a.rules.wildcards} />
            ) : (
              <UriListEditor field="logout_uris" value={d.logout_uris ?? []} onChange={(v) => set({ ...d, logout_uris: v })} errors={errors} wildcards={a.rules.wildcards} />
            )
          }
        </FormDialog>
      )}
      {editing && single[editing] && (
        <FormDialog open onOpenChange={(o) => !o && setEditing(null)} title={rows.find((r) => r[3] === editing)![0]} initial={current} onSave={save}>
          {(d, set, errors) => {
            const k = single[editing]!;
            const hostedChoice = editing !== "initiate";
            const custom = d[k] !== null && d[k] !== undefined;
            return (
              <>
                {hostedChoice && (
                  <div className="space-y-1.5 text-sm">
                    <label className="flex items-center gap-2">
                      <input type="radio" checked={!custom} onChange={() => set({ ...d, [k]: null })} className="accent-accent" /> Use the hosted page (recommended)
                    </label>
                    <label className="flex items-center gap-2">
                      <input type="radio" checked={custom} onChange={() => set({ ...d, [k]: "" })} className="accent-accent" /> Use a custom URL
                    </label>
                  </div>
                )}
                <TextField label="URL" value={(d[k] as string | null) ?? ""} disabled={hostedChoice && !custom} onChange={(e) => set({ ...d, [k]: e.target.value || (hostedChoice ? "" : null) })} error={errors[k]} />
              </>
            );
          }}
        </FormDialog>
      )}
    </>
  );
}

const UNITS = [
  { v: 60, label: "Minutes" },
  { v: 3600, label: "Hours" },
  { v: 86400, label: "Days" },
];

function split(seconds: number | null | undefined): { n: string; unit: number } {
  if (!seconds) return { n: "", unit: 60 };
  const u = [...UNITS].reverse().find((x) => seconds % x.v === 0) ?? UNITS[0]!;
  return { n: String(seconds / u.v), unit: u.v };
}

function Duration({ label, value, onChange, error, placeholder }: { label: string; value: { n: string; unit: number }; onChange: (v: { n: string; unit: number }) => void; error?: string; placeholder?: string }) {
  return (
    <div className="space-y-1">
      <span className="block text-sm font-medium">{label}</span>
      <div className="flex gap-2">
        <input aria-label={label} type="number" min={1} placeholder={placeholder} value={value.n} onChange={(e) => onChange({ ...value, n: e.target.value })} className="h-8 w-28 rounded-md border border-line bg-well px-2.5 text-sm outline-none focus:border-accent" />
        <select aria-label={`${label} unit`} value={value.unit} onChange={(e) => onChange({ ...value, unit: Number(e.target.value) })} className="h-8 rounded-md border border-line bg-well px-2 text-sm">
          {UNITS.map((u) => (
            <option key={u.v} value={u.v}>
              {u.label}
            </option>
          ))}
        </select>
      </div>
      {error && <p className="text-xs text-danger">{error}</p>}
    </div>
  );
}

export function AppSessionsTab() {
  const a = useApp();
  const { api } = useEnvApi();
  const write = useAppWrite(a);
  const [dialog, setDialog] = useState<null | "life" | "cors">(null);
  const s = a.sessions;
  const show = (sec: number | null | undefined, env?: number) => {
    const v = sec ?? env;
    if (!v) return "Not set";
    const x = split(v);
    return `${x.n} ${UNITS.find((u) => u.v === x.unit)!.label.toLowerCase()}${sec ? "" : " (environment)"}`;
  };
  const toSec = (d: { n: string; unit: number }) => (d.n ? Number(d.n) * d.unit : null);
  return (
    <div className="space-y-4">
      <Card
        title="Session lifetime"
        description="Configure maximum session length, inactivity timeout, and access token validation time."
        rows={[
          ["Maximum session length", show(s.max_session_seconds, s.environment_max_session_seconds)],
          ["Access token duration", show(s.access_token_seconds, s.environment_access_token_seconds)],
          ["Inactivity timeout", show(s.idle_timeout_seconds)],
        ]}
        actions={
          <Can permission="manage_clients">
            <Button size="sm" onClick={() => setDialog("life")} data-testid="edit-sessions">
              Edit
            </Button>
          </Can>
        }
      />
      <Card
        title="Cross-Origin Resource Sharing (CORS)"
        description="Web origins allowed to call this server's API from the browser. Unlisted origins are rejected."
        rows={a.cors_origins.length ? a.cors_origins.map((o) => ["Allowed origin", <span key={o} className="font-mono text-xs">{o}</span>]) : [["Allowed origins", "None"]]}
        actions={
          <Can permission="manage_clients">
            <Button size="sm" onClick={() => setDialog("cors")}>
              Edit
            </Button>
          </Can>
        }
      />
      <FormDialog
        open={dialog === "life"}
        onOpenChange={(o) => setDialog(o ? "life" : null)}
        title="Session lifetime"
        description="Each value must be greater than 0; the access token cannot outlive the session, and the inactivity timeout must be shorter than it."
        initial={{ max: split(s.max_session_seconds), token: split(s.access_token_seconds), idle: split(s.idle_timeout_seconds) }}
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(
              await api.PUT("/dashboard/applications/{clientId}/sessions", {
                params: { path: { clientId: a.client_id } },
                body: { max_session_seconds: toSec(v.max), access_token_seconds: toSec(v.token), idle_timeout_seconds: toSec(v.idle), cors_origins: a.cors_origins },
              }),
            ),
          )
        }
      >
        {(d, set, errors) => (
          <>
            <Duration label="Maximum session length" value={d.max} onChange={(x) => set({ ...d, max: x })} error={errors.max_session_seconds} placeholder="Environment" />
            <Duration label="Access token duration" value={d.token} onChange={(x) => set({ ...d, token: x })} error={errors.access_token_seconds} placeholder="Environment" />
            <Duration label="Inactivity timeout (optional)" value={d.idle} onChange={(x) => set({ ...d, idle: x })} error={errors.idle_timeout_seconds} placeholder="None" />
          </>
        )}
      </FormDialog>
      <FormDialog
        open={dialog === "cors"}
        onOpenChange={(o) => setDialog(o ? "cors" : null)}
        title="Allowed web origins"
        initial={{ origins: a.cors_origins.join("\n") }}
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(
              await api.PUT("/dashboard/applications/{clientId}/sessions", {
                params: { path: { clientId: a.client_id } },
                body: { max_session_seconds: s.max_session_seconds ?? null, access_token_seconds: s.access_token_seconds ?? null, idle_timeout_seconds: s.idle_timeout_seconds ?? null, cors_origins: v.origins.split(/\s+/).filter(Boolean) },
              }),
            ),
          )
        }
      >
        {(d, set, errors) => (
          <label className="block space-y-1 text-sm">
            <span className="font-medium">One origin per line</span>
            <textarea rows={4} value={d.origins} onChange={(e) => set({ origins: e.target.value })} className="w-full rounded-md border border-line bg-well p-2 font-mono text-xs outline-none focus:border-accent" />
            {Object.entries(errors).filter(([k]) => k.startsWith("cors_origins")).map(([k, m]) => (
              <span key={k} className="block text-xs text-danger">{m}</span>
            ))}
          </label>
        )}
      </FormDialog>
    </div>
  );
}

export function AppApiKeysTab() {
  const a = useApp();
  return <ApiKeysTable clientId={a.client_id} />;
}
