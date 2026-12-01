import { useMemo, useState } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { DropdownMenu } from "radix-ui";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronDown, ChevronRight } from "lucide-react";
import { Button, Card, Checkbox, ConfirmDialog, DetailHeader, FormDialog, JsonViewer, ListToolbar, MasterDetail, SelectField, StatusBadge, Table, TextField, useToast } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, formatDate, formatDateTime, useCursor, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";
import { DELIVERY_STATES, countEvents, httpStatus, stateLabel, stateTone, toggleEvents } from "./webhooks";

type Endpoint = Schemas["WebhookEndpoint"];
type Delivery = Schemas["WebhookDelivery"];

const keys = {
  all: (realm: string) => ["webhooks", realm] as const,
  one: (realm: string, id: string) => ["webhooks", realm, id] as const,
  deliveries: (realm: string, id: string) => ["webhooks", realm, id, "deliveries"] as const,
};

/** Groups whose events come often (WorkOS marks them "High traffic"). */
const HIGH_TRAFFIC = new Set(["authentication", "session", "user"]);

function stateBadge(d: Delivery) {
  return <StatusBadge tone={stateTone(d.state)}>{stateLabel(d.state)}</StatusBadge>;
}

function useEventTypes() {
  const { api, realm } = useEnvApi();
  return useQuery({ queryKey: ["webhook-event-types", realm], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/webhooks/event-types")) });
}

/** The events tree of the endpoint dialog: grouped by object, a group checkbox, search flattens it. */
function EventTree({ selected, onChange, error }: { selected: string[]; onChange: (v: string[]) => void; error?: string }) {
  const types = useEventTypes();
  const [q, setQ] = useState("");
  const [open, setOpen] = useState<string[]>([]);
  const groups = types.data?.groups ?? {};
  const all = Object.values(groups).flat();
  const toggle = (names: string[], on: boolean) => onChange(toggleEvents(selected, names, on));
  return (
    <div className="space-y-2">
      <div className="flex items-center justify-between">
        <span className="text-sm font-medium">Events</span>
        <span className="text-xs text-muted">{selected.length} selected</span>
      </div>
      <TextField label="Find events by name" value={q} onChange={(e) => setQ(e.target.value)} placeholder="user.created" />
      <div className="max-h-72 space-y-1 overflow-auto rounded-md border border-line p-2" data-testid="event-tree">
        {q
          ? all
              .filter((n) => n.includes(q.trim()))
              .map((n) => <Checkbox key={n} label={<span className="font-mono text-xs">{n}</span>} checked={selected.includes(n)} onChange={(on) => toggle([n], on)} />)
          : Object.entries(groups).map(([g, names]) => {
              const on = names.every((n) => selected.includes(n));
              const expanded = open.includes(g);
              return (
                <div key={g}>
                  <div className="flex items-center gap-1">
                    <button type="button" aria-label={expanded ? `Collapse ${g}` : `Expand ${g}`} onClick={() => setOpen(expanded ? open.filter((x) => x !== g) : [...open, g])} className="text-muted">
                      {expanded ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
                    </button>
                    <Checkbox
                      testId={`group-${g}`}
                      label={
                        <span className="flex items-center gap-2">
                          <span className="font-mono text-xs">{g}</span>
                          {HIGH_TRAFFIC.has(g) && <StatusBadge tone="warning">High traffic</StatusBadge>}
                        </span>
                      }
                      checked={on}
                      onChange={(v) => toggle(names, v)}
                    />
                  </div>
                  {expanded && (
                    <div className="ml-9 space-y-1 py-1">
                      {names.map((n) => (
                        <Checkbox key={n} label={<span className="font-mono text-xs">{n}</span>} checked={selected.includes(n)} onChange={(v) => toggle([n], v)} />
                      ))}
                    </div>
                  )}
                </div>
              );
            })}
      </div>
      {error && <p className="text-xs text-danger">{error}</p>}
    </div>
  );
}

function EndpointDialog({ open, onOpenChange, endpoint, onSaved }: { open: boolean; onOpenChange: (o: boolean) => void; endpoint?: Endpoint; onSaved: (e: Endpoint) => void }) {
  const { api, realm } = useEnvApi();
  const write = useWrite(async (fn: () => Promise<Endpoint>) => fn(), { invalidate: [keys.all(realm)], success: endpoint ? "Endpoint updated" : "Endpoint created" });
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      wide
      title={endpoint ? "Update endpoint" : "Create endpoint"}
      description="Events are sent as signed POST requests (WorkOS-Signature header) to this URL."
      initial={{ endpoint_url: endpoint?.endpoint_url ?? "", events: endpoint?.events ?? [] }}
      saveLabel={endpoint ? "Save changes" : "Create endpoint"}
      onSave={async (v) => {
        const r = await write.mutateAsync(async () =>
          endpoint
            ? check(await api.PUT("/dashboard/webhooks/{id}", { params: { path: { id: endpoint.id } }, body: v }))
            : check(await api.POST("/dashboard/webhooks", { body: v })),
        );
        onSaved(r);
      }}
    >
      {(d, set, errors) => (
        <>
          <TextField
            label="Endpoint URL"
            placeholder="https://example.com/webhooks/workos"
            hint="HTTPS. Plain HTTP only where the environment allows it for local development."
            value={d.endpoint_url}
            onChange={(e) => set({ ...d, endpoint_url: e.target.value })}
            error={errors.endpoint_url ?? errors.url}
            autoFocus
          />
          <EventTree selected={d.events} onChange={(events) => set({ ...d, events })} error={errors.events} />
        </>
      )}
    </FormDialog>
  );
}

/** Webhooks (dashboard spec §12.2): the endpoints table and Create endpoint. */
export function WebhooksPage() {
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const [creating, setCreating] = useState(false);
  const { cursor, page } = useCursor();
  const list = useQuery({ queryKey: [...keys.all(realm), cursor], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/webhooks", { params: { query: { ...cursor } } })) });
  return (
    <>
      <PageHeader
        title="Webhooks"
        description="Get notified the moment something changes in this environment."
        actions={
          <Can permission="manage_realm">
            <Button variant="primary" onClick={() => setCreating(true)} data-testid="create-endpoint">
              Create endpoint
            </Button>
          </Can>
        }
      />
      <Table<Endpoint>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(e) => e.id}
        onRowClick={(e) => navigate(`/${envId}/webhooks/${e.id}`)}
        page={page(list.data?.list_metadata)}
        empty="No endpoints yet."
        columns={[
          { key: "url", header: "Endpoint", render: (e) => <span className="font-mono text-xs">{e.endpoint_url}</span> },
          { key: "status", header: "Status", render: (e) => <StatusBadge tone={e.status === "enabled" ? "success" : "neutral"}>{e.status === "enabled" ? "Enabled" : "Disabled"}</StatusBadge> },
          { key: "events", header: "Listening for", render: (e) => countEvents(e.events.length) },
          { key: "created", header: "Created", render: (e) => <span className="text-muted">{formatDate(e.created_at)}</span> },
        ]}
      />
      <EndpointDialog open={creating} onOpenChange={setCreating} onSaved={(e) => navigate(`/${envId}/webhooks/${e.id}`)} />
    </>
  );
}

function SendTestDialog({ open, onOpenChange, endpoint }: { open: boolean; onOpenChange: (o: boolean) => void; endpoint: Endpoint }) {
  const { api, realm } = useEnvApi();
  const types = useEventTypes();
  const [event, setEvent] = useState(endpoint.events[0] ?? "user.created");
  const sample = useQuery({
    queryKey: ["webhook-sample", realm, event],
    enabled: open && !!realm && !!event,
    queryFn: async () => check(await api.GET("/dashboard/webhooks/samples/{event}", { params: { path: { event } } })),
  });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.deliveries(realm, endpoint.id)], success: "Test event sent" });
  const all = Object.values(types.data?.groups ?? {}).flat();
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      wide
      alwaysSavable
      title="Send test event"
      description="A sample payload with fresh IDs, marked as a test delivery."
      initial={{}}
      saveLabel="Send"
      onSave={() => write.mutateAsync(async () => check(await api.POST("/dashboard/webhooks/{id}/test", { params: { path: { id: endpoint.id } }, body: { event } })))}
    >
      {() => (
        <>
          <SelectField label="Event type" value={event} onChange={(e) => setEvent(e.target.value)} options={all.map((n) => ({ value: n, label: n }))} data-testid="test-event-type" />
          <div className="space-y-1">
            <span className="text-sm font-medium">Request payload</span>
            {sample.data ? <JsonViewer value={sample.data} /> : <p className="text-sm text-muted">Loading…</p>}
          </div>
        </>
      )}
    </FormDialog>
  );
}

function DeliveryDetail({ d, endpoint }: { d: Delivery; endpoint: Endpoint }) {
  const { api, realm, envId } = useEnvApi();
  const toast = useToast();
  const perms = usePermissions();
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.deliveries(realm, endpoint.id)], success: "Event resent" });
  return (
    <div className="space-y-3" data-testid="delivery-detail">
      <div className="flex items-start justify-between gap-2">
        <div>
          <h3 className="font-mono text-sm font-semibold">{d.event}</h3>
          <p className="text-xs text-muted">
            Delivery Attempt {d.attempt} {d.test && <StatusBadge>Test</StatusBadge>}
          </p>
        </div>
        <div className="flex gap-2">
          {perms.manage_realm && endpoint.status === "enabled" && (
            <Button size="sm" data-testid="resend" onClick={() => void write.mutateAsync(async () => check(await api.POST("/dashboard/webhooks/{id}/deliveries/{deliveryId}/resend", { params: { path: { id: endpoint.id, deliveryId: d.id } } }))).catch((e: Error) => toast.show(e.message, "danger"))}>
              Resend Event
            </Button>
          )}
          <DropdownMenu.Root>
            <DropdownMenu.Trigger asChild>
              <Button size="sm" variant="ghost" aria-label="More">
                …
              </Button>
            </DropdownMenu.Trigger>
            <DropdownMenu.Portal>
              <DropdownMenu.Content align="end" className="z-50 min-w-40 rounded-lg border border-line bg-surface p-1 text-sm shadow-xl">
                <DropdownMenu.Item className="cursor-pointer rounded px-2 py-1.5 outline-none hover:bg-subtle" onSelect={() => void navigator.clipboard.writeText(d.event_id ?? "").then(() => toast.show("Event ID copied"))}>
                  Copy Event ID
                </DropdownMenu.Item>
                {!d.test && d.event_id && (
                  <DropdownMenu.Item asChild className="block cursor-pointer rounded px-2 py-1.5 outline-none hover:bg-subtle">
                    <Link to={`/${envId}/events/${d.event_id}`}>View Event</Link>
                  </DropdownMenu.Item>
                )}
              </DropdownMenu.Content>
            </DropdownMenu.Portal>
          </DropdownMenu.Root>
        </div>
      </div>
      <div className="flex flex-wrap items-center gap-2 text-sm">
        {stateBadge(d)}
        {d.response_status != null && (
          <StatusBadge tone={d.response_status < 300 ? "success" : "danger"}>
            {httpStatus(d.response_status)}
          </StatusBadge>
        )}
        <span className="text-xs text-muted">{formatDateTime(d.delivered_at ?? d.created_at)}</span>
        {d.next_attempt_at && <span className="text-xs text-muted">Next attempt {formatDateTime(d.next_attempt_at)}</span>}
      </div>
      {d.error && <p className="rounded-md border border-danger/30 bg-danger/5 p-2 font-mono text-xs text-danger">{d.error}</p>}
      <h4 className="text-[13px] font-semibold text-muted">Response body</h4>
      <pre className="max-h-40 overflow-auto rounded-md border border-line bg-subtle p-3 font-mono text-xs" data-testid="response-body">
        {d.response_body || "(empty)"}
      </pre>
      <h4 className="text-[13px] font-semibold text-muted">Request body</h4>
      {d.request_body ? <JsonViewer value={d.request_body} /> : <p className="text-sm text-muted">The event is no longer kept.</p>}
    </div>
  );
}

/** An endpoint (`/webhooks/{we_id}`): details, Send Test Event, actions and its deliveries. */
export function WebhookPage() {
  const { webhookId = "" } = useParams();
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const toast = useToast();
  const perms = usePermissions();
  const qc = useQueryClient();
  const [dialog, setDialog] = useState<null | "update" | "test" | "delete" | "disable">(null);
  const [secret, setSecret] = useState<string | null>(null);
  const [q, setQ] = useState("");
  const [states, setStates] = useState<string[]>([]);
  const [events, setEvents] = useState<string[]>([]);
  const [mode, setMode] = useState<"live" | "test">("live");
  const { cursor, reset, page } = useCursor();
  const ep = useQuery({ queryKey: keys.one(realm, webhookId), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/webhooks/{id}", { params: { path: { id: webhookId } } })) });
  const deliveries = useQuery({
    queryKey: [...keys.deliveries(realm, webhookId), q, states, events, mode, cursor],
    enabled: !!realm,
    refetchInterval: 3000,
    queryFn: async () =>
      check(
        await api.GET("/dashboard/webhooks/{id}/deliveries", {
          params: { path: { id: webhookId }, query: { q: q || undefined, state: states.length ? (states as never) : undefined, event: events.length ? events : undefined, mode, ...cursor } },
        }),
      ),
  });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.all(realm)] });
  const e = ep.data;
  const eventOptions = useMemo(() => (e?.events ?? []).map((n) => ({ value: n, label: n })), [e]);
  if (ep.isPending) return <p className="text-sm text-muted">Loading…</p>;
  if (ep.isError || !e) return <p role="alert">{ep.error?.message}</p>;
  const enabled = e.status === "enabled";
  const setStatus = (status: "enabled" | "disabled") =>
    write.mutateAsync(async () => check(await api.PUT("/dashboard/webhooks/{id}", { params: { path: { id: e.id } }, body: { status } }))).then(() => toast.show(status === "enabled" ? "Endpoint enabled" : "Endpoint disabled"));
  return (
    <div className="space-y-6">
      <DetailHeader
        crumbs={[{ label: "Webhooks", to: `/${envId}/webhooks` }, { label: "Endpoint" }]}
        title={e.endpoint_url}
        id={e.id}
        actions={
          perms.manage_realm && (
            <>
              <Button onClick={() => setDialog("test")} disabled={!enabled} data-testid="send-test-event">
                Send Test Event
              </Button>
              <DropdownMenu.Root>
                <DropdownMenu.Trigger asChild>
                  <Button data-testid="endpoint-actions">
                    Actions <ChevronDown size={14} />
                  </Button>
                </DropdownMenu.Trigger>
                <DropdownMenu.Portal>
                  <DropdownMenu.Content align="end" className="z-50 min-w-44 rounded-lg border border-line bg-surface p-1 text-sm shadow-xl">
                    <DropdownMenu.Item className="cursor-pointer rounded px-2 py-1.5 outline-none hover:bg-subtle" onSelect={() => setDialog("update")}>
                      Update endpoint
                    </DropdownMenu.Item>
                    <DropdownMenu.Item className="cursor-pointer rounded px-2 py-1.5 outline-none hover:bg-subtle" onSelect={() => (enabled ? setDialog("disable") : void setStatus("enabled"))}>
                      {enabled ? "Disable endpoint" : "Enable endpoint"}
                    </DropdownMenu.Item>
                    <DropdownMenu.Item className="cursor-pointer rounded px-2 py-1.5 text-danger outline-none hover:bg-subtle" onSelect={() => setDialog("delete")}>
                      Delete endpoint
                    </DropdownMenu.Item>
                  </DropdownMenu.Content>
                </DropdownMenu.Portal>
              </DropdownMenu.Root>
            </>
          )
        }
      />
      <Card
        title="Endpoint details"
        rows={[
          ["Status", <StatusBadge key="s" tone={enabled ? "success" : "neutral"}>{enabled ? "Enabled" : "Disabled"}</StatusBadge>],
          ["Listening for", countEvents(e.events.length)],
          [
            "Signing secret",
            <span key="secret" className="flex items-center gap-2">
              <code className="rounded-md border border-line bg-well px-2 py-0.5 font-mono text-xs" data-testid="signing-secret">
                {secret ?? `••••••••${e.secret_last4}`}
              </code>
              {perms.manage_realm && !secret && (
                <Button
                  size="sm"
                  variant="ghost"
                  data-testid="reveal-secret"
                  onClick={async () => setSecret(check(await api.POST("/dashboard/webhooks/{id}/secret/reveal", { params: { path: { id: e.id } } })).secret)}
                >
                  Reveal
                </Button>
              )}
              {secret && (
                <Button size="sm" variant="ghost" onClick={() => void navigator.clipboard.writeText(secret).then(() => toast.show("Secret copied"))}>
                  Copy
                </Button>
              )}
            </span>,
          ],
        ]}
      />
      <section className="space-y-3">
        <h2 className="text-[15px] font-semibold">Deliveries</h2>
        <ListToolbar
          search={{ value: q, onChange: (v) => (setQ(v), reset()), placeholder: "Search by webhook or event ID" }}
          filters={[
            { key: "event", label: "Event", options: eventOptions, selected: events, onChange: (v) => (setEvents(v), reset()) },
            { key: "status", label: "Status", options: DELIVERY_STATES, selected: states, onChange: (v) => (setStates(v), reset()) },
          ]}
          toolbar={
            <div className="inline-flex rounded-md border border-line bg-well p-0.5 text-xs" role="group" aria-label="Live or test">
              {(["live", "test"] as const).map((m) => (
                <button
                  key={m}
                  type="button"
                  data-testid={`mode-${m}`}
                  onClick={() => (setMode(m), reset())}
                  className={`rounded px-2.5 py-1 ${mode === m ? "bg-subtle font-medium" : "text-muted"}`}
                >
                  {m === "live" ? "Live" : "Test"}
                </button>
              ))}
            </div>
          }
        />
        <MasterDetail
          items={deliveries.data?.data ?? []}
          idOf={(d) => d.id}
          param="deliveryId"
          empty="There are no webhook events in the past 30 days."
          renderRow={(d) => (
            <span className="flex items-center justify-between gap-3" data-testid="delivery-row">
              <span className="font-mono text-xs">{d.event}</span>
              <span className="flex items-center gap-2">
                {stateBadge(d)}
                <span className="text-xs text-muted">{formatDateTime(d.created_at)}</span>
              </span>
            </span>
          )}
          renderDetail={(d) => <DeliveryDetail d={d} endpoint={e} />}
        />
        {(() => {
          const p = page(deliveries.data?.list_metadata);
          return (
            <div className="flex justify-end gap-2">
              <Button size="sm" disabled={!p.hasPrevious} onClick={p.onPrevious}>
                Previous
              </Button>
              <Button size="sm" disabled={!p.hasNext} onClick={p.onNext}>
                Next
              </Button>
            </div>
          );
        })()}
      </section>
      <EndpointDialog open={dialog === "update"} onOpenChange={(o) => !o && setDialog(null)} endpoint={e} onSaved={() => void qc.invalidateQueries({ queryKey: keys.one(realm, e.id) })} />
      {dialog === "test" && <SendTestDialog open onOpenChange={(o) => !o && setDialog(null)} endpoint={e} />}
      <ConfirmDialog
        open={dialog === "disable"}
        onOpenChange={(o) => !o && setDialog(null)}
        title="Disable endpoint"
        consequence="Events that happen while the endpoint is disabled are not delivered to it, and are not sent later."
        confirmLabel="Disable endpoint"
        onConfirm={() => setStatus("disabled")}
      />
      <ConfirmDialog
        open={dialog === "delete"}
        onOpenChange={(o) => !o && setDialog(null)}
        title="Delete endpoint"
        consequence="The endpoint and its deliveries are deleted. This cannot be undone."
        confirmLabel="Delete endpoint"
        phrase="DELETE ENDPOINT"
        onConfirm={async () => {
          await write.mutateAsync(async () => check(await api.DELETE("/dashboard/webhooks/{id}", { params: { path: { id: e.id } }, body: { confirm: "DELETE ENDPOINT" } })));
          navigate(`/${envId}/webhooks`);
        }}
      />
    </div>
  );
}
