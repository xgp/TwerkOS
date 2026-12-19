import { useRef, useState, type ReactNode } from "react";
import { Link } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { Button, Card, Checkbox, ConfirmDialog, CopyChip, FormDialog, MasterDetail, SelectField, StatusBadge, Table, TextField, useToast, type Tone } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, formatDateTime, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";
import { DIRECTORY_STEPS, PHASES, appTone, confirmedRolesLabel, connectionTone, countBy, directoriesCsv, inferredRolesSummary, directoryTone, idpChangeLabel, phaseStates, stateLabel, stateTone, stepTotals, tokenStatusLabel, tokenTone } from "./migration";

type Status = Schemas["MigrationStatus"];
type MigDir = Schemas["MigrationDirectory"];
type Step = Schemas["MigrationStep"];
type App = Schemas["MigrationApp"];
type Conn = Schemas["MigrationConnection"];

const keys = {
  status: (realm: string) => ["migration", realm] as const,
  part: (realm: string, part: string) => ["migration", realm, part] as const,
};

/** The migration's status, refreshed every few seconds while the job runs. */
export function useMigration() {
  const { api, realm } = useEnvApi();
  return useQuery({
    queryKey: keys.status(realm),
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/migration")),
    // while a migration is open, its state moves on the server: importing, syncing, the tail
    refetchInterval: (q) => (["importing", "syncing", "cutover"].includes(q.state.data?.state ?? "") ? 3000 : ["draft", "paused", "failed"].includes(q.state.data?.state ?? "") ? 10_000 : false),
  });
}

function useWriteMigration(success?: string) {
  const { realm } = useEnvApi();
  return useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [["migration", realm]], success });
}

function Empty() {
  const { envId } = useEnvApi();
  return (
    <Card
      title="Connect a WorkOS environment"
      description="Enter a WorkOS API key to bring that environment's organizations, users, roles, connections and webhooks here, keeping every WorkOS ID."
      actions={
        <Link to={`/${envId}/migration/source`}>
          <Button variant="primary">Connect WorkOS</Button>
        </Link>
      }
    />
  );
}

function Figure({ label, value, hint }: { label: string; value: ReactNode; hint?: ReactNode }) {
  return (
    <div className="rounded-xl border border-line bg-surface px-4 py-3">
      <div className="text-xs text-muted">{label}</div>
      <div className="mt-1 text-2xl font-semibold tracking-tight">{value}</div>
      {hint && <div className="mt-0.5 text-xs text-muted">{hint}</div>}
    </div>
  );
}

// ------------------------------------------------------------------ Status

/** Status (migration plan Phase 7): the phase rail, headline figures, events per hour and blockers. */
export function MigrationStatusPage() {
  const { envId } = useEnvApi();
  const m = useMigration();
  const s = m.data;
  return (
    <>
      <PageHeader title="Migration" description="Move a WorkOS environment here: bulk import, live sync, then cutover by DNS." />
      {s && s.state === "none" && <Empty />}
      {s && s.state !== "none" && (
        <div className="space-y-5">
          <div className="flex items-center gap-2" data-testid="migration-state">
            <StatusBadge tone={stateTone(s.state)}>{stateLabel(s.state)}</StatusBadge>
            {s.error && <span className="text-sm text-danger">{s.error}</span>}
          </div>
          <ol className="grid grid-cols-6 gap-2" data-testid="phase-rail">
            {PHASES.map((p) => {
              const st = phaseStates(s)[p.id];
              return (
                <li key={p.id} className="rounded-lg border border-line bg-surface p-3">
                  <Link to={`/${envId}/${p.page}`} className="block">
                    <div className="text-xs text-muted">{p.label}</div>
                    <StatusBadge tone={st === "done" ? "success" : st === "active" ? "warning" : "neutral"}>{st === "done" ? "Done" : st === "active" ? "In progress" : "Not started"}</StatusBadge>
                  </Link>
                </li>
              );
            })}
          </ol>
          <div className="grid grid-cols-4 gap-3">
            <Figure label="Records mirrored" value={s.records_mirrored ?? 0} hint={s.records_failed ? `${s.records_failed} failed` : undefined} />
            <Figure label="Sync lag" value={s.sync_lag_seconds == null ? "—" : `${s.sync_lag_seconds} s`} />
            <Figure label="Events applied, 24 h" value={s.events_applied_24h ?? 0} hint={s.events_failed_24h ? `${s.events_failed_24h} failed` : undefined} />
            <Figure label="Ready for cutover" value={s.ready_for_cutover ? "Yes" : "No"} />
          </div>
          <Card title="Events per hour" description="WorkOS events applied in the last 48 hours.">
            <div className="flex h-24 items-end gap-0.5 px-5 pb-4" data-testid="events-per-hour">
              {(s.events_per_hour ?? []).map((h) => {
                const max = Math.max(1, ...(s.events_per_hour ?? []).map((x) => x.applied));
                return <div key={h.hour} title={`${formatDateTime(h.hour)}: ${h.applied}`} className="flex-1 rounded-sm bg-accent/60" style={{ height: `${(100 * h.applied) / max}%`, minHeight: h.applied ? 2 : 0 }} />;
              })}
            </div>
          </Card>
          <Card title="Blockers" description="What stands between this migration and cutover.">
            <ul className="divide-y divide-line border-t border-line" data-testid="blockers">
              {(s.blockers ?? []).length === 0 && <li className="px-5 py-3 text-sm text-muted">Nothing blocks cutover.</li>}
              {(s.blockers ?? []).map((b) => (
                <li key={b.id} className="flex items-center justify-between px-5 py-3 text-sm">
                  <span>
                    {b.label}
                    {b.detail && <span className="ml-2 text-muted">{b.detail}</span>}
                  </span>
                  {b.page && <Link className="text-accent" to={`/${envId}/migration/${b.page === "source" ? "source" : b.page}`}>Open</Link>}
                </li>
              ))}
            </ul>
          </Card>
        </div>
      )}
    </>
  );
}

// ------------------------------------------------------------------ WorkOS source

type SourceDraft = { key: string; client_id: string; accept_key: boolean; sso_host: string; new_source: boolean };

/** The WorkOS source: the key (shown as its last four characters once saved), hostnames, uploads. */
export function MigrationSourcePage() {
  const { api, realm } = useEnvApi();
  const toast = useToast();
  const src = useQuery({ queryKey: keys.part(realm, "source"), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/migration/source")) });
  const hosts = useQuery({ queryKey: keys.part(realm, "hostnames"), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/migration/hostnames")) });
  const write = useWriteMigration("Saved");
  const [editing, setEditing] = useState(false);
  const [hostDialog, setHostDialog] = useState(false);
  const [uploadResult, setUploadResult] = useState<ReactNode>(null);
  const csvInput = useRef<HTMLInputElement>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  const s = src.data;
  const uploadCsv = async (f: File) => {
    const r = check(
      await api.POST("/dashboard/migration/passwords", {
        body: (await f.text()) as unknown as string,
        bodySerializer: (b: unknown) => b as string,
        headers: { "Content-Type": "text/csv" },
      }),
    );
    setUploadResult(
      <span data-testid="password-result">
        {r.rows} rows: {r.applied} applied, {r.staged} staged until their users are imported, {r.unsupported_format} in a format the WorkOS fallback covers
        {r.errors.length > 0 && `, ${r.errors.length} with errors`}.
      </span>,
    );
    await src.refetch();
  };
  const uploadFile = async (f: File) => {
    let body: Record<string, unknown>;
    try {
      body = JSON.parse(await f.text());
    } catch {
      toast.show("The connection file is not JSON");
      return;
    }
    const r = check(await api.POST("/dashboard/migration/connections-file", { body }));
    setUploadResult(
      <span data-testid="connection-file-result">
        {r.entries} entries: {r.staged} staged, {r.applied} applied
        {r.errors.length > 0 && `, ${r.errors.length} with errors (${r.errors.map((e) => e.connection_id).join(", ")})`}.
      </span>,
    );
    await src.refetch();
  };
  return (
    <>
      <PageHeader title="WorkOS source" description="The WorkOS environment this one is copied from. Nothing is ever written to WorkOS." />
      <div className="space-y-4">
        <Card
          title="API key"
          description="Read-only use: lists, objects and the Events API. Stored encrypted, removed when the migration finishes."
          rows={[
            ["Key", s?.key_stored ? <span className="font-mono text-xs" data-testid="key-last4">sk_…{s.key_last4}</span> : <span className="text-muted">Not set</span>],
            ["Fingerprint", s?.key_fingerprint ? <span className="font-mono text-xs">{s.key_fingerprint}</span> : "—"],
            ["Client ID", s?.client_id ? <span className="font-mono text-xs">{s.client_id}</span> : <span className="text-muted">Not set (needed for the password fallback)</span>],
            ["Also accept this key here", s?.accept_key ? "Yes: apps keep their WorkOS key" : "No"],
            ["SSO host", s?.sso_host ?? <span className="text-muted">The primary hostname</span>],
            ["WorkOS API", <span className="font-mono text-xs">{s?.api_base_url}</span>],
          ]}
          actions={
            <Can permission="migration">
              <Button variant="primary" onClick={() => setEditing(true)}>{s?.key_stored ? "Change" : "Connect"}</Button>
            </Can>
          }
        />
        <Card
          title="Hostnames"
          description="The primary hostname and aliases this environment answers on: a WorkOS custom API domain or the host of the SSO URLs, so apps and IdPs keep theirs."
          rows={[
            ["Primary", hosts.data?.primary ?? "—"],
            ["Aliases", (hosts.data?.aliases ?? []).length ? (hosts.data?.aliases ?? []).join(", ") : <span className="text-muted">None</span>],
            ["Issuer host", hosts.data?.issuer_host ?? <span className="text-muted">The primary hostname</span>],
          ]}
          actions={
            <Can permission="migration">
              <Button onClick={() => setHostDialog(true)}>Edit</Button>
            </Can>
          }
        />
        <Card
          title="Uploads"
          description="The password hash export from WorkOS support (CSV) and the connection file with each SSO connection's IdP details. Read in memory; secrets are kept encrypted until applied."
          rows={[
            ["Passwords uploaded", s?.passwords_uploaded_at ? formatDateTime(s.passwords_uploaded_at) : <span className="text-muted">Never</span>],
            ["Hashes waiting for their users", s?.staged_passwords ?? 0],
            ["Connection entries waiting", s?.staged_connections ?? 0],
          ]}
          actions={
            <Can permission="migration">
              <Button onClick={() => csvInput.current?.click()} disabled={!s?.key_stored}>Upload password CSV</Button>
              <Button onClick={() => fileInput.current?.click()} disabled={!s?.key_stored}>Upload connection file</Button>
            </Can>
          }
        >
          {uploadResult && <p className="border-t border-line px-5 py-3 text-sm">{uploadResult}</p>}
        </Card>
        <input ref={csvInput} type="file" accept=".csv,text/csv" className="hidden" data-testid="password-csv" onChange={(e) => {
            const f = e.target.files?.[0];
            if (f) void write.mutateAsync(() => uploadCsv(f));
          }} />
        <input ref={fileInput} type="file" accept=".json,application/json" className="hidden" data-testid="connection-file" onChange={(e) => {
            const f = e.target.files?.[0];
            if (f) void write.mutateAsync(() => uploadFile(f));
          }} />
      </div>
      <FormDialog<SourceDraft>
        open={editing}
        onOpenChange={setEditing}
        title="WorkOS source"
        initial={{ key: "", client_id: s?.client_id ?? "", accept_key: !!s?.accept_key, sso_host: s?.sso_host ?? "", new_source: false }}
        alwaysSavable
        saveLabel="Test and save"
        onSave={async (d) =>
          write.mutateAsync(async () => {
            const body: Record<string, unknown> = { client_id: d.client_id, accept_key: d.accept_key, sso_host: d.sso_host, new_source: d.new_source };
            if (d.key) body.key = d.key;
            check(await api.PUT("/dashboard/migration/source", { body }));
            await src.refetch();
          })
        }
      >
        {(d, set, errors) => (
          <div className="space-y-3">
            <TextField label="WorkOS API key" type="password" autoComplete="off" value={d.key} placeholder={s?.key_stored ? `Saved: sk_…${s.key_last4}` : "sk_live_…"} onChange={(e) => set({ ...d, key: e.target.value })} error={errors.key} />
            <TextField label="WorkOS client ID" value={d.client_id} placeholder="client_…" onChange={(e) => set({ ...d, client_id: e.target.value })} hint="Used by the WorkOS password fallback." />
            <TextField label="SSO host" value={d.sso_host} placeholder="sso.example.com" onChange={(e) => set({ ...d, sso_host: e.target.value })} hint="The hostname IdP admins add to their applications; it must be one of this environment's hostnames." />
            <Checkbox label="Also accept this key as an API key of this environment" description="Apps keep their WORKOS_API_KEY." checked={d.accept_key} onChange={(v) => set({ ...d, accept_key: v })} />
            {s?.key_stored && <Checkbox label="This key is for a different WorkOS environment" description="The progress of the current source is discarded." checked={d.new_source} onChange={(v) => set({ ...d, new_source: v })} />}
          </div>
        )}
      </FormDialog>
      <FormDialog<{ aliases: string; issuer_host: string }>
        open={hostDialog}
        onOpenChange={setHostDialog}
        title="Hostnames"
        initial={{ aliases: (hosts.data?.aliases ?? []).join(", "), issuer_host: hosts.data?.issuer_host ?? "" }}
        onSave={async (d) =>
          write.mutateAsync(async () => {
            check(
              await api.PUT("/dashboard/migration/hostnames", {
                body: { aliases: d.aliases.split(",").map((x) => x.trim()).filter(Boolean), issuer_host: d.issuer_host || null },
              }),
            );
            await hosts.refetch();
          })
        }
      >
        {(d, set) => (
          <div className="space-y-3">
            <TextField label="Aliases" value={d.aliases} placeholder="api.example.com, sso.example.com" onChange={(e) => set({ ...d, aliases: e.target.value })} hint="Comma separated. No other environment may use them." />
            <TextField label="Issuer host" value={d.issuer_host} placeholder={hosts.data?.primary ?? ""} onChange={(e) => set({ ...d, issuer_host: e.target.value })} hint="The host named in tokens and in URLs handed out." />
          </div>
        )}
      </FormDialog>
    </>
  );
}

// ------------------------------------------------------------------ Data sync

const NOT_CARRIED = ["Sessions and refresh tokens (users sign in again)", "TOTP factors (users enrol again)", "OIDC client secrets of SSO connections", "SCIM bearer tokens, unless entered or checked against WorkOS","Audit Logs", "Events history (event IDs and cursors start again)"];

/** Data sync: per-step results, re-run, the failures CSV, the live sync card and recent events. */
export function MigrationDataPage() {
  const { api, realm } = useEnvApi();
  const m = useMigration();
  const events = useQuery({ queryKey: keys.part(realm, "events"), enabled: !!realm, refetchInterval: 5000, queryFn: async () => check(await api.GET("/dashboard/migration/events", { params: { query: { limit: 25 } } })) });
  const write = useWriteMigration();
  const [confirm, setConfirm] = useState<null | "all">(null);
  const s = m.data;
  const downloadFailures = async () => {
    const r = await api.GET("/dashboard/migration/items", { params: { query: { status: "failed", format: "csv" } }, parseAs: "text" });
    const blob = new Blob([String(r.data ?? "")], { type: "text/csv" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = "migration-failures.csv";
    a.click();
  };
  const run = (step?: string) => write.mutateAsync(async () => check(await api.POST("/dashboard/migration/import", { body: step ? { step } : {} })));
  const control = (path: "/dashboard/migration/pause" | "/dashboard/migration/resume" | "/dashboard/migration/events/skip") => write.mutateAsync(async () => check(await api.POST(path)));
  if (s && s.state === "none") return <><PageHeader title="Data sync" /><Empty /></>;
  return (
    <>
      <PageHeader
        title="Data sync"
        description="The bulk import, step by step, and the live sync from the WorkOS Events API."
        actions={
          <Can permission="migration">
            {s?.state === "draft" ? (
              <Button variant="primary" data-testid="start-import" onClick={() => run()}>Start import</Button>
            ) : (
              <Button onClick={() => setConfirm("all")}>Re-run all steps</Button>
            )}
          </Can>
        }
      />
      <div className="space-y-4">
        <Table<Step>
          rows={s?.steps ?? []}
          rowKey={(r) => r.step}
          columns={[
            { key: "step", header: "Step", render: (r) => <span className="font-mono text-xs">{r.step}</span> },
            { key: "state", header: "State", render: (r) => <StatusBadge tone={r.state === "done" ? "success" : r.state === "running" ? "warning" : "neutral"}>{r.state}</StatusBadge> },
            {
              key: "bar",
              header: "Results",
              render: (r) => {
                const t = stepTotals(r);
                return (
                  <div className="flex items-center gap-2" data-testid={`step-${r.step}`}>
                    <div className="flex h-2 w-40 overflow-hidden rounded bg-subtle">
                      <div className="bg-success" style={{ width: `${t.okPct}%` }} />
                      <div className="bg-warning" style={{ width: `${t.notePct}%` }} />
                      <div className="bg-danger" style={{ width: `${t.failedPct}%` }} />
                    </div>
                    <span className="text-xs text-muted">{r.ok} ok · {r.note} note · {r.failed} failed · {r.skipped} unchanged</span>
                  </div>
                );
              },
            },
          ]}
          rowActions={(r) => [{ label: "Re-run this step", onSelect: () => run(r.step), hidden: s?.state === "draft" }]}
          toolbar={(s?.records_failed ?? 0) > 0 ? <Button size="sm" onClick={downloadFailures}>Failures CSV</Button> : undefined}
        />
        <Card
          title="Live sync"
          description="Follows the WorkOS Events API until the tail after cutover ends."
          rows={[
            ["State", s ? <StatusBadge tone={stateTone(s.state)}>{stateLabel(s.state)}</StatusBadge> : "—"],
            ["Started from", s?.event_range_start ? formatDateTime(s.event_range_start) : "—"],
            ["Cursor", <span className="font-mono text-xs">{s?.event_cursor ?? "—"}</span>],
            ["Lag", s?.sync_lag_seconds == null ? "—" : `${s.sync_lag_seconds} s`],
            ["Stopped at", s?.failed_event ? <span className="font-mono text-xs text-danger">{s.failed_event}</span> : "—"],
            ["Failed in 24 h", s?.events_failed_24h ?? 0],
          ]}
          actions={
            <Can permission="migration">
              {(s?.state === "importing" || s?.state === "syncing") && <Button onClick={() => control("/dashboard/migration/pause")}>Pause</Button>}
              {(s?.state === "paused" || s?.state === "failed") && <Button onClick={() => control("/dashboard/migration/resume")}>Resume</Button>}
              {s?.failed_event && <Button onClick={() => control("/dashboard/migration/events/skip")}>Skip the event</Button>}
            </Can>
          }
        />
        <Card title="Recent events">
          <ul className="divide-y divide-line border-t border-line text-sm" data-testid="recent-events">
            {(events.data?.data ?? []).length === 0 && <li className="px-5 py-3 text-muted">No events applied yet.</li>}
            {(events.data?.data ?? []).map((e) => (
              <li key={e.id} className="flex items-center justify-between px-5 py-2">
                <span className="font-mono text-xs">{e.event}</span>
                <span className="flex items-center gap-3">
                  {e.message && <span className="text-xs text-danger">{e.message}</span>}
                  <StatusBadge tone={e.result === "applied" ? "success" : e.result === "failed" ? "danger" : "neutral"}>{e.result}</StatusBadge>
                  <span className="text-xs text-muted">{e.applied_at ? formatDateTime(e.applied_at) : ""}</span>
                </span>
              </li>
            ))}
          </ul>
        </Card>
        <Card title="Not carried over" description="WorkOS does not release these; they start again here.">
          <ul className="list-disc space-y-1 border-t border-line px-9 py-3 text-sm">
            {NOT_CARRIED.map((x) => (
              <li key={x}>{x}</li>
            ))}
          </ul>
        </Card>
      </div>
      <ConfirmDialog
        open={confirm === "all"}
        onOpenChange={(o) => !o && setConfirm(null)}
        title="Re-run every step?"
        consequence="Every step reads WorkOS again from the start. Objects that have not changed are skipped."
        confirmLabel="Re-run"
        destructive={false}
        onConfirm={async () => {
          await run();
          setConfirm(null);
        }}
      />
    </>
  );
}

// ------------------------------------------------------------------ Applications

const KINDS = [
  ["node_sdk", "Node SDK"],
  ["python_sdk", "Python SDK"],
  ["go_sdk", "Go SDK"],
  ["ruby_sdk", "Ruby SDK"],
  ["php_sdk", "PHP SDK"],
  ["java_sdk", "Java SDK"],
  ["dotnet_sdk", ".NET SDK"],
  ["custom_api", "Custom API calls"],
  ["custom_oidc", "Custom OIDC"],
  ["authkit_hosted", "AuthKit hosted UI"],
  ["workos_connect", "WorkOS Connect"],
  ["webhook_receiver", "Webhook receiver"],
  ["events_consumer", "Events API consumer"],
] as const;
const kindLabel = (k: string) => KINDS.find(([v]) => v === k)?.[1] ?? k;

/** Applications: every integration, what it must change, and when it was last seen here. */
export function MigrationAppsPage() {
  const { api, realm } = useEnvApi();
  const apps = useQuery({ queryKey: keys.part(realm, "apps"), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/migration/apps")) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.part(realm, "apps"), keys.status(realm)] });
  const [adding, setAdding] = useState(false);
  const rows = apps.data?.data ?? [];
  const counts = countBy(rows, (a) => a.status);
  const patch = (a: App, body: Record<string, unknown>) => write.mutateAsync(async () => check(await api.PATCH("/dashboard/migration/apps/{id}", { params: { path: { id: a.id } }, body })));
  return (
    <>
      <PageHeader
        title="Applications"
        description="Everything that calls WorkOS today, and the one or two things each must change."
        actions={
          <Can permission="migration">
            <Button variant="primary" onClick={() => setAdding(true)}>Add integration</Button>
          </Can>
        }
      />
      <div className="mb-4 grid grid-cols-3 gap-3">
        <Figure label="Ready" value={counts.ok ?? 0} />
        <Figure label="With notes" value={counts.note ?? 0} />
        <Figure label="Blocking" value={counts.blocking ?? 0} />
      </div>
      <MasterDetail<App>
        items={rows}
        idOf={(a) => a.id}
        param="app"
        renderRow={(a) => (
          <div className="flex items-center justify-between gap-2">
            <span>
              <span className="font-medium">{a.name}</span>
              <span className="ml-2 text-xs text-muted">{kindLabel(a.kind)}</span>
            </span>
            <StatusBadge tone={appTone(a.status)}>{a.status}</StatusBadge>
          </div>
        )}
        renderDetail={(a) => (
          <div className="space-y-3 p-5" data-testid="app-detail">
            <div className="text-[15px] font-semibold">{a.name}</div>
            <div className="text-sm text-muted">
              {a.client_id && <span className="mr-3 font-mono text-xs">{a.client_id}</span>}
              Last seen here: {a.last_seen_at ? formatDateTime(a.last_seen_at) : "Not yet"}
            </div>
            <Can permission="migration">
              <SelectField label="Kind" value={a.kind} options={KINDS.map(([value, label]) => ({ value, label }))} onChange={(e) => patch(a, { kind: e.target.value })} />
            </Can>
            <ul className="space-y-2">
              {a.checks.map((c) => (
                <li key={c.id} className="flex items-start justify-between gap-3 text-sm">
                  {c.manual ? (
                    <Checkbox label={c.label} checked={!!c.done} onChange={(v) => patch(a, { checks: { [c.id]: v } })} />
                  ) : (
                    <span>{c.label}</span>
                  )}
                  <StatusBadge tone={appTone(c.status)}>{c.status}</StatusBadge>
                </li>
              ))}
            </ul>
          </div>
        )}
        empty="No integrations yet."
      />
      <FormDialog<{ name: string; kind: string; client_id: string }>
        open={adding}
        onOpenChange={setAdding}
        title="Add an integration"
        initial={{ name: "", kind: "node_sdk", client_id: "" }}
        onSave={async (d) => write.mutateAsync(async () => check(await api.POST("/dashboard/migration/apps", { body: { name: d.name, kind: d.kind, client_id: d.client_id || undefined } })))}
      >
        {(d, set, errors) => (
          <div className="space-y-3">
            <TextField label="Name" value={d.name} onChange={(e) => set({ ...d, name: e.target.value })} error={errors.name} />
            <SelectField label="Kind" value={d.kind} options={KINDS.map(([value, label]) => ({ value, label }))} onChange={(e) => set({ ...d, kind: e.target.value })} />
            <TextField label="Client ID (optional)" value={d.client_id} onChange={(e) => set({ ...d, client_id: e.target.value })} />
          </div>
        )}
      </FormDialog>
    </>
  );
}

// ------------------------------------------------------------------ SSO connections

const STEPS: Array<{ id: string; label: string }> = [
  { id: "not_started", label: "Not started" },
  { id: "sent", label: "Sent" },
  { id: "url_added", label: "URL added" },
  { id: "verified", label: "Verified" },
];

function toCsv(rows: Conn[]) {
  const head = ["connection_id", "organization", "type", "current_url", "new_url", "status", "contact_email"];
  const q = (v: unknown) => {
    const s = v == null ? "" : String(v);
    return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
  };
  return [head.join(","), ...rows.map((r) => [r.id, r.organization_name, r.connection_type, r.current_url, r.new_url, r.status, r.contact_email].map(q).join(","))].join("\n");
}

/** SSO connections: the one change each IdP admin makes, the message for them, and verification. */
export function MigrationSsoPage() {
  const { api, realm } = useEnvApi();
  const toast = useToast();
  const conns = useQuery({ queryKey: keys.part(realm, "connections"), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/migration/connections")) });
  const rows = conns.data?.data ?? [];
  const counts = countBy(rows, (c) => c.status);
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.part(realm, "connections"), keys.status(realm)] });
  const [bulk, setBulk] = useState(false);
  const exportCsv = () => {
    const a = document.createElement("a");
    a.href = URL.createObjectURL(new Blob([toCsv(rows)], { type: "text/csv" }));
    a.download = "sso-connections.csv";
    a.click();
  };
  const sendable = rows.filter((r) => r.status === "not_started" && r.contact_email);
  return (
    <>
      <PageHeader
        title="SSO connections"
        description="Connections whose ACS URL is on a WorkOS host need one URL added by their IdP admin; nothing else changes."
        actions={
          <>
            <Button onClick={exportCsv}>Export CSV</Button>
            <Can permission="migration">
              <Button variant="primary" disabled={sendable.length === 0} onClick={() => setBulk(true)}>Send to {sendable.length}</Button>
            </Can>
          </>
        }
      />
      <div className="mb-4 grid grid-cols-6 gap-2">
        {["not_started", "sent", "url_added", "verified", "no_change", "blocked"].map((st) => (
          <Figure key={st} label={st.replace("_", " ")} value={counts[st] ?? 0} />
        ))}
      </div>
      <MasterDetail<Conn>
        items={rows}
        idOf={(c) => c.id}
        param="connection"
        renderRow={(c) => (
          <div className="flex items-center justify-between gap-2">
            <span>
              <span className="font-medium">{c.organization_name ?? c.name}</span>
              <span className="ml-2 text-xs text-muted">{c.connection_type} · {c.current_host ?? "no URL yet"}</span>
            </span>
            <StatusBadge tone={connectionTone(c.status)}>{c.status.replace("_", " ")}</StatusBadge>
          </div>
        )}
        renderDetail={(c) => <ConnectionDetail c={c} onWrite={(fn) => write.mutateAsync(fn)} onCopied={() => toast.show("Copied")} />}
        empty="No connections imported yet."
      />
      <ConfirmDialog
        open={bulk}
        onOpenChange={setBulk}
        title={`Send the message to ${sendable.length} IT contacts?`}
        consequence="Each organization's IT contact gets an email with the one URL to add."
        confirmLabel="Send"
        destructive={false}
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.POST("/dashboard/migration/connections/send", { body: { ids: sendable.map((s) => s.id) } })));
          setBulk(false);
        }}
      />
    </>
  );
}

function ConnectionDetail({ c, onWrite, onCopied }: { c: Conn; onWrite: (fn: () => Promise<unknown>) => Promise<unknown>; onCopied: () => void }) {
  const { api, realm } = useEnvApi();
  const one = useQuery({ queryKey: keys.part(realm, `connection-${c.id}`), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/migration/connections/{id}", { params: { path: { id: c.id } } })) });
  const set = (status: string) => onWrite(async () => check(await api.PATCH("/dashboard/migration/connections/{id}", { params: { path: { id: c.id } }, body: { status: status as "sent" } })));
  const computed = c.status === "no_change" || c.status === "blocked";
  return (
    <div className="space-y-4 p-5" data-testid="connection-detail">
      <div className="text-[15px] font-semibold">{c.name}</div>
      {computed ? (
        <p className="text-sm">
          {c.status === "no_change" ? "Its URL is already on a hostname of this environment: no change at the IdP." : c.needs_idp_details ? "Upload a connection file entry with its IdP details." : "The IdP encrypts assertions and no encryption key pair was given: the IdP needs the new certificate."}
        </p>
      ) : (
        <ol className="flex gap-2" data-testid="status-stepper">
          {STEPS.map((s) => (
            <li key={s.id}>
              <Can permission="migration">
                <Button size="sm" variant={c.status === s.id ? "primary" : "secondary"} onClick={() => set(s.id)}>{s.label}</Button>
              </Can>
            </li>
          ))}
        </ol>
      )}
      <dl className="grid grid-cols-[10rem_1fr] gap-y-2 text-sm">
        <dt className="text-muted">Add this URL</dt>
        <dd><CopyChip value={c.new_url} /></dd>
        {c.sp_entity_id && (
          <>
            <dt className="text-muted">SP entity ID (unchanged)</dt>
            <dd><CopyChip value={c.sp_entity_id} /></dd>
          </>
        )}
        <dt className="text-muted">Current URL</dt>
        <dd className="font-mono text-xs">{c.current_url ?? "—"}</dd>
        <dt className="text-muted">IT contact</dt>
        <dd>{c.contact_email ?? <span className="text-muted">None</span>}</dd>
        <dt className="text-muted">Verified</dt>
        <dd>{c.verified_at ? `${formatDateTime(c.verified_at)} (${c.verified_url ?? "by an operator"})` : "Not yet"}</dd>
      </dl>
      {one.data?.message && (
        <div className="space-y-2">
          <div className="text-sm font-medium">Message for the IT admin</div>
          <pre className="max-h-64 overflow-auto whitespace-pre-wrap rounded-md border border-line bg-well p-3 text-xs" data-testid="it-message">{one.data.message}</pre>
          <div className="flex gap-2">
            <Button
              size="sm"
              onClick={async () => {
                await navigator.clipboard?.writeText(one.data!.message!);
                onCopied();
              }}
            >
              Copy
            </Button>
            <Can permission="migration">
              <Button size="sm" variant="primary" disabled={!c.contact_email || computed} onClick={() => onWrite(async () => check(await api.POST("/dashboard/migration/connections/{id}/send", { params: { path: { id: c.id } } })))}>
                Send to {c.contact_email ?? "the IT contact"}
              </Button>
            </Can>
          </div>
        </div>
      )}
    </div>
  );
}

// ------------------------------------------------------------------ Directories

/**
 * Directories (Directory Sync plan §7.4, §7.5): per directory imported from WorkOS the change its IdP
 * admin makes, the token, the message for them, and verification by the IdP's first request here.
 */
export function MigrationDirectoriesPage() {
  const { api, realm } = useEnvApi();
  const toast = useToast();
  const d = useQuery({ queryKey: keys.part(realm, "directories"), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/migration/directories")) });
  const rows = d.data?.data ?? [];
  const skipped = d.data?.skipped ?? [];
  const counts = countBy(rows, (r) => r.status);
  const unknownTokens = rows.filter((r) => r.token_status === "unknown").length;
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.part(realm, "directories"), keys.status(realm)] });
  const exportCsv = () => {
    const a = document.createElement("a");
    a.href = URL.createObjectURL(new Blob([directoriesCsv(rows)], { type: "text/csv" }));
    a.download = "directories.csv";
    a.click();
  };
  return (
    <>
      <PageHeader
        title="Directories"
        description="Directories imported from WorkOS: their IdP sends SCIM here once its admin changes the base URL. Users, groups and their IDs are already here."
        actions={<Button onClick={exportCsv} disabled={rows.length === 0}>Export CSV</Button>}
      />
      <div className="mb-4 grid grid-cols-5 gap-2" data-testid="directory-counts">
        {DIRECTORY_STEPS.map((s) => (
          <Figure key={s.id} label={s.label} value={counts[s.id] ?? 0} />
        ))}
        <Figure label="Verified" value={counts.verified ?? 0} />
        <Figure label="Token unknown" value={unknownTokens} />
      </div>
      <MasterDetail<MigDir>
        items={rows}
        idOf={(x) => x.id}
        param="directory"
        renderRow={(x) => (
          <div className="flex items-center justify-between gap-2">
            <span>
              <span className="font-medium">{x.organization_name ?? x.name ?? x.id}</span>
              <span className="ml-2 text-xs text-muted">{x.type ?? "directory"} · {x.users_total ?? 0} users</span>
            </span>
            <StatusBadge tone={directoryTone(x.status)}>{x.status.replace("_", " ")}</StatusBadge>
          </div>
        )}
        renderDetail={(x) => <DirectoryDetail d={x} onWrite={(fn) => write.mutateAsync(fn)} onCopied={() => toast.show("Copied")} />}
        empty="No directories imported."
      />
      {skipped.length > 0 && (
        <div className="mt-4">
          <Card title="Not migrated" description="Not SCIM: these directories stay on WorkOS.">
            <ul className="divide-y divide-line border-t border-line text-sm" data-testid="skipped-directories">
              {skipped.map((x) => (
                <li key={x.id} className="px-5 py-2"><span className="font-mono text-xs">{x.id}</span> <span className="ml-2 text-xs text-muted">{x.message}</span></li>
              ))}
            </ul>
          </Card>
        </div>
      )}
    </>
  );
}

function DirectoryDetail({ d, onWrite, onCopied }: { d: MigDir; onWrite: (fn: () => Promise<unknown>) => Promise<unknown>; onCopied: () => void }) {
  const { api, realm } = useEnvApi();
  const one = useQuery({ queryKey: keys.part(realm, `directory-${d.id}`), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/migration/directories/{id}", { params: { path: { id: d.id } } })) });
  const [dialog, setDialog] = useState<null | "contact" | "token">(null);
  const path = { params: { path: { id: d.id } } };
  const refresh = async () => {
    await one.refetch();
  };
  const patch = (body: { status?: "not_started" | "sent" | "url_changed"; contact_email?: string | null; note?: string | null }) =>
    onWrite(async () => {
      check(await api.PATCH("/dashboard/migration/directories/{id}", { ...path, body }));
      await refresh();
    });
  const verified = d.status === "verified";
  return (
    <div className="space-y-4 p-5" data-testid="directory-detail">
      <div className="text-[15px] font-semibold">{d.organization_name ?? d.name ?? d.id}</div>
      {verified ? (
        <p className="text-sm" data-testid="directory-verified">
          <StatusBadge tone="success">verified</StatusBadge>
          <span className="ml-2">The IdP's first request arrived here{d.verified_at ? ` on ${formatDateTime(d.verified_at)}` : ""}. The live sync no longer follows WorkOS for this directory.</span>
        </p>
      ) : (
        <ol className="flex gap-2" data-testid="status-stepper">
          {DIRECTORY_STEPS.map((s) => (
            <li key={s.id}>
              <Can permission="migration">
                <Button size="sm" variant={d.status === s.id ? "primary" : "secondary"} onClick={() => patch({ status: s.id })}>{s.label}</Button>
              </Can>
            </li>
          ))}
          <li className="self-center text-xs text-muted">Verified when the IdP's first request arrives here.</li>
        </ol>
      )}
      <dl className="grid grid-cols-[10rem_1fr] gap-y-2 text-sm">
        <dt className="text-muted">IdP change</dt>
        <dd data-testid="idp-change">{idpChangeLabel(d.idp_change)}</dd>
        <dt className="text-muted">New SCIM URL</dt>
        <dd><CopyChip value={d.new_url} /></dd>
        <dt className="text-muted">WorkOS SCIM URL</dt>
        <dd className="font-mono text-xs">{d.workos_url}</dd>
        <dt className="text-muted">Token</dt>
        <dd data-testid="token-status">
          <StatusBadge tone={tokenTone(d.token_status)}>{d.token_status.replaceAll("_", " ")}</StatusBadge>
          <span className="ml-2">{tokenStatusLabel(d.token_status)}</span>
          {(d.token_sources ?? []).length > 0 && <span className="ml-2 text-xs text-muted">({(d.token_sources ?? []).join(", ")})</span>}
        </dd>
        <dt className="text-muted">Users mapped</dt>
        <dd>
          {d.users_mapped ?? 0} of {d.users_total ?? 0}
          <span className="ml-3 text-muted">Groups {d.groups_mapped ?? 0} of {d.groups_total ?? 0}</span>
          {d.mapping_running && <span className="ml-3 text-xs text-warning">Mapping SCIM IDs…</span>}
        </dd>
        <dt className="text-muted">IT contact</dt>
        <dd>{d.contact_email ?? <span className="text-muted">None</span>}</dd>
        {d.note && (
          <>
            <dt className="text-muted">Note</dt>
            <dd className="whitespace-pre-wrap">{d.note}</dd>
          </>
        )}
        <dt className="text-muted">Sent</dt>
        <dd>{d.sent_at ? formatDateTime(d.sent_at) : "Not yet"}</dd>
      </dl>
      <Can permission="migration">
        <div className="flex gap-2">
          <Button size="sm" onClick={() => setDialog("contact")}>Edit contact and note</Button>
          {d.token_status !== "known" && !verified && <Button size="sm" onClick={() => setDialog("token")}>Enter the IdP's token</Button>}
        </div>
      </Can>
      {(one.data?.inferred_roles?.mappings ?? []).length > 0 && (
        <InferredRoles key={(one.data!.inferred_roles!.mappings ?? []).map((m) => m.group_id).join(",")} d={d} inferred={one.data!.inferred_roles!} onWrite={onWrite} onConfirmed={refresh} />
      )}
      {one.data?.message && (
        <div className="space-y-2">
          <div className="text-sm font-medium">Message for the IT admin</div>
          <pre className="max-h-64 overflow-auto whitespace-pre-wrap rounded-md border border-line bg-well p-3 text-xs" data-testid="it-message">{one.data.message}</pre>
          <div className="flex gap-2">
            <Button
              size="sm"
              onClick={async () => {
                await navigator.clipboard?.writeText(one.data!.message!);
                onCopied();
              }}
            >
              Copy
            </Button>
            <Can permission="migration">
              <Button
                size="sm"
                variant="primary"
                disabled={!d.contact_email || verified}
                onClick={() =>
                  onWrite(async () => {
                    check(await api.POST("/dashboard/migration/directories/{id}/send", path));
                    await refresh();
                  })
                }
              >
                Send to {d.contact_email ?? "the IT contact"}
              </Button>
            </Can>
          </div>
        </div>
      )}
      <FormDialog<{ contact_email: string; note: string }>
        open={dialog === "contact"}
        onOpenChange={(o) => !o && setDialog(null)}
        title="IT contact"
        initial={{ contact_email: d.contact_email ?? "", note: d.note ?? "" }}
        onSave={async (v) => patch({ contact_email: v.contact_email.trim() || null, note: v.note.trim() || null })}
      >
        {(v, set, errors) => (
          <div className="space-y-3">
            <TextField label="Contact email" type="email" value={v.contact_email} onChange={(e) => set({ ...v, contact_email: e.target.value })} error={errors.contact_email} hint="The IdP admin who changes the SCIM URL." />
            <TextField label="Note" value={v.note} onChange={(e) => set({ ...v, note: e.target.value })} error={errors.note} />
          </div>
        )}
      </FormDialog>
      <FormDialog<{ value: string }>
        open={dialog === "token"}
        onOpenChange={(o) => !o && setDialog(null)}
        title="Enter the IdP's token"
        description="The bearer token the IdP sends to WorkOS today. It is checked against WorkOS before it is stored, then the IdP keeps it and the SCIM IDs are mapped. It is never shown again."
        initial={{ value: "" }}
        saveLabel="Check and save"
        onSave={async (v) =>
          onWrite(async () => {
            check(await api.POST("/dashboard/migration/directories/{id}/token", { ...path, body: { value: v.value } }));
            await refresh();
          })
        }
      >
        {(v, set, errors) => <TextField label="Bearer token" type="password" autoComplete="off" value={v.value} onChange={(e) => set({ ...v, value: e.target.value })} error={errors.value} />}
      </FormDialog>
    </div>
  );
}

/**
 * Group-to-role mappings inferred from the imported memberships (plan §7.1, D-123): WorkOS exports
 * none, so the operator confirms these or maps groups on the directory's Role assignment tab.
 */
function InferredRoles({
  d,
  inferred,
  onWrite,
  onConfirmed,
}: {
  d: MigDir;
  inferred: NonNullable<MigDir["inferred_roles"]>;
  onWrite: (fn: () => Promise<unknown>) => Promise<unknown>;
  onConfirmed: () => Promise<void>;
}) {
  const { api, envId } = useEnvApi();
  const toast = useToast();
  const canWrite = !!usePermissions().migration;
  const mappings = inferred.mappings ?? [];
  const [ticked, setTicked] = useState<Set<string>>(() => new Set(mappings.map((m) => m.group_id ?? "")));
  const toggle = (id: string, on: boolean) =>
    setTicked((t) => {
      const n = new Set(t);
      if (on) n.add(id);
      else n.delete(id);
      return n;
    });
  const confirm = () =>
    onWrite(async () => {
      const groups = mappings.map((m) => m.group_id ?? "").filter((id) => ticked.has(id));
      const r = check(await api.POST("/dashboard/migration/directories/{id}/role-mappings", { params: { path: { id: d.id } }, body: { group_ids: groups } }));
      toast.show(confirmedRolesLabel(groups.length, r.memberships_updated));
      await onConfirmed();
    });
  return (
    <div className="space-y-2" data-testid="inferred-roles">
      <div className="text-sm font-medium">Group roles inferred from WorkOS</div>
      <p className="text-xs text-muted">
        WorkOS does not export which group maps to which role. These come from the imported members' roles: every member of the group holds the role, and no larger group of that role explains it.
        Confirm them, or map groups on the directory's{" "}
        <Link to={`/${envId}/directories/${d.id}/roles`} className="underline">
          Role assignment
        </Link>{" "}
        tab.
      </p>
      <ul className="divide-y divide-line rounded-md border border-line text-sm">
        {mappings.map((m) => {
          const id = m.group_id ?? "";
          const name = m.name ?? id;
          return (
            <li key={id} className="flex items-center justify-between gap-2 px-3 py-2" data-testid="inferred-role">
              {canWrite ? <Checkbox label={name} checked={ticked.has(id)} onChange={(v) => toggle(id, v)} /> : <span className="font-medium">{name}</span>}
              <span className="text-xs text-muted">
                <span className="font-mono">{m.role_slug}</span> · {m.members === 1 ? "1 member" : `${m.members ?? 0} members`}
              </span>
            </li>
          );
        })}
      </ul>
      <p className="text-xs" data-testid="inferred-roles-summary">
        {inferredRolesSummary(inferred, canWrite ? ticked.size : mappings.length)}
      </p>
      {canWrite && (
        <Button size="sm" variant="primary" disabled={ticked.size === 0} onClick={confirm}>
          {ticked.size === mappings.length ? "Confirm these mappings" : `Confirm ${ticked.size} of ${mappings.length}`}
        </Button>
      )}
    </div>
  );
}

// ------------------------------------------------------------------ Cutover

/** Cutover: the checklist from live state, the DNS records, start, the tail and finish. */
export function MigrationCutoverPage() {
  const { api, realm } = useEnvApi();
  const c = useQuery({ queryKey: keys.part(realm, "cutover"), enabled: !!realm, refetchInterval: 5000, queryFn: async () => check(await api.GET("/dashboard/migration/cutover")) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.part(realm, "cutover"), keys.status(realm)], success: "Saved" });
  const [confirm, setConfirm] = useState<null | "start" | "finish" | "resend">(null);
  const v = c.data;
  if (!v) return <PageHeader title="Cutover" />;
  const put = (body: Record<string, unknown>) => write.mutateAsync(async () => check(await api.PUT("/dashboard/migration/cutover", { body })));
  const tone: Record<string, Tone> = { ok: "success", warning: "warning", blocking: "danger" };
  return (
    <>
      <PageHeader
        title="Cutover"
        description="Move DNS to this server once nothing blocks it. The sync keeps following WorkOS for a short tail."
        actions={
          <Can permission="migration">
            {v.state === "syncing" && <Button variant="primary" data-testid="start-cutover" disabled={!v.ready} onClick={() => setConfirm("start")}>Start cutover</Button>}
            {v.state === "cutover" && <Button onClick={() => setConfirm("resend")}>Re-send pending invitations</Button>}
            {v.state === "cutover" && <Button variant="primary" data-testid="finish" disabled={!v.can_finish} onClick={() => setConfirm("finish")}>Finish migration</Button>}
          </Can>
        }
      />
      <div className="space-y-4">
        <Card title="Checklist">
          <ul className="divide-y divide-line border-t border-line text-sm" data-testid="checklist">
            {v.items.map((i) => (
              <li key={i.id} className="flex items-center justify-between px-5 py-2.5">
                <span>
                  {i.label}
                  {i.detail && <span className="ml-2 text-muted">{i.detail}</span>}
                </span>
                <StatusBadge tone={tone[i.status] ?? "neutral"}>{i.status}</StatusBadge>
              </li>
            ))}
          </ul>
          <Can permission="migration">
            <div className="space-y-2 border-t border-line px-5 py-3">
              <Checkbox label="Configuration is frozen on WorkOS" description="WorkOS emits no events for connection, redirect URI or branding changes." checked={!!v.freeze_acknowledged} onChange={(x) => put({ freeze_acknowledged: x })} />
              <Checkbox label="The DNS records below are ready to change" checked={!!v.dns_ready} onChange={(x) => put({ dns_ready: x })} />
            </div>
          </Can>
        </Card>
        <Card
          title="Window"
          rows={[
            ["Tail", `${Math.round((v.tail_seconds ?? 0) / 60)} minutes of sync after the start`],
            ["WorkOS password fallback", `${v.fallback_days} days after the start`],
            ["Started", v.cutover_at ? formatDateTime(v.cutover_at) : "—"],
            ["Tail ends", v.tail_until ? formatDateTime(v.tail_until) : "—"],
            ["Fallback ends", v.fallback_until ? formatDateTime(v.fallback_until) : "—"],
          ]}
          actions={
            <Can permission="migration">
              <TailEditor tail={v.tail_seconds ?? 86400} fallback={v.fallback_days ?? 14} onSave={put} />
            </Can>
          }
        />
        <Card title="DNS records" description="This server does not change DNS: move these records at the start.">
          <table className="w-full border-t border-line text-sm">
            <thead>
              <tr className="text-left text-xs text-muted">
                <th className="px-5 py-2">Host</th>
                <th className="px-5 py-2">Now</th>
                <th className="px-5 py-2">At cutover</th>
              </tr>
            </thead>
            <tbody>
              {(v.dns_records ?? []).map((d) => (
                <tr key={d.host} className="border-t border-line">
                  <td className="px-5 py-2 font-mono text-xs">{d.host}</td>
                  <td className="px-5 py-2">{d.now}</td>
                  <td className="px-5 py-2">{d.at_cutover}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
        <p className="text-sm text-muted">{v.rollback}</p>
      </div>
      <ConfirmDialog
        open={confirm === "start"}
        onOpenChange={(o) => !o && setConfirm(null)}
        title="Start cutover?"
        consequence="Imported webhook endpoints are enabled, the tail and the password fallback's end are set. Move DNS now."
        confirmLabel="Start cutover"
        phrase="START CUTOVER"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.POST("/dashboard/migration/cutover/start")));
          setConfirm(null);
        }}
      />
      <ConfirmDialog
        open={confirm === "finish"}
        onOpenChange={(o) => !o && setConfirm(null)}
        title="Finish the migration?"
        consequence="The sync has stopped. The WorkOS key is removed once the password fallback ends; staged secrets are removed now."
        confirmLabel="Finish"
        phrase="FINISH MIGRATION"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.POST("/dashboard/migration/finish")));
          setConfirm(null);
        }}
      />
      <ConfirmDialog
        open={confirm === "resend"}
        onOpenChange={(o) => !o && setConfirm(null)}
        title="Re-send pending invitations?"
        consequence="Each pending invitation is emailed again from this server, with a new link."
        confirmLabel="Re-send"
        destructive={false}
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.POST("/dashboard/migration/cutover/resend-invitations")));
          setConfirm(null);
        }}
      />
    </>
  );
}

function TailEditor({ tail, fallback, onSave }: { tail: number; fallback: number; onSave: (b: Record<string, unknown>) => Promise<unknown> }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button onClick={() => setOpen(true)}>Edit</Button>
      <FormDialog<{ tail: string; fallback: string }>
        open={open}
        onOpenChange={setOpen}
        title="Cutover window"
        initial={{ tail: String(Math.round(tail / 60)), fallback: String(fallback) }}
        onSave={async (d) => onSave({ tail_seconds: Number(d.tail) * 60, fallback_days: Number(d.fallback) })}
      >
        {(d, set) => (
          <div className="space-y-3">
            <TextField label="Tail (minutes)" type="number" min={1} value={d.tail} onChange={(e) => set({ ...d, tail: e.target.value })} />
            <TextField label="WorkOS password fallback (days)" type="number" min={0} value={d.fallback} onChange={(e) => set({ ...d, fallback: e.target.value })} />
          </div>
        )}
      </FormDialog>
    </>
  );
}

export type { Status };
