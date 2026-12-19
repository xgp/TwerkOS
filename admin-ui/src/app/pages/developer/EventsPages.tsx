import { useState, type ReactNode } from "react";
import { Link, useParams } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { Button, JsonViewer, ListToolbar, MasterDetail, useToast } from "../../../ui";
import { check, formatDateTime, useCursor, useEnvApi, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";

type Event = Schemas["Event"];

/** Days back from now as an ISO time, for the date range filter. */
function since(days: string): string | undefined {
  if (!days) return undefined;
  return new Date(Date.now() - Number(days) * 86_400_000).toISOString();
}

const RANGES = [
  { value: "", label: "All (30 days kept)" },
  { value: "1", label: "Last 24 hours" },
  { value: "7", label: "Last 7 days" },
  { value: "30", label: "Last 30 days" },
];

/** An event's metadata and its JSON, for the list's pane and the event page. */
export function EventDetail({ e }: { e: Event }) {
  const { envId } = useEnvApi();
  return (
    <div className="space-y-3" data-testid="event-detail">
      <div className="flex items-center justify-between gap-2">
        <h3 className="font-mono text-sm font-semibold">{e.event}</h3>
        <Link to={`/${envId}/events/${e.id}`} className="text-xs text-accent hover:underline">
          View details
        </Link>
      </div>
      <dl className="grid grid-cols-[8rem_1fr] gap-y-1 text-sm">
        <dt className="text-muted">Event ID</dt>
        <dd className="font-mono text-xs">{e.id}</dd>
        <dt className="text-muted">Date and time</dt>
        <dd>{formatDateTime(e.created_at)}</dd>
        {e.organization_id && (
          <>
            <dt className="text-muted">Organization</dt>
            <dd>
              <Link className="text-accent hover:underline" to={`/${envId}/organizations/${e.organization_id}`}>
                {e.organization_id}
              </Link>
            </dd>
          </>
        )}
        {e.user_id && (
          <>
            <dt className="text-muted">User</dt>
            <dd>
              <Link className="text-accent hover:underline" to={`/${envId}/users/${e.user_id}`}>
                {e.user_id}
              </Link>
            </dd>
          </>
        )}
      </dl>
      <h4 className="text-[13px] font-semibold text-muted">Details</h4>
      <JsonViewer value={{ object: e.object, id: e.id, event: e.event, data: e.data, created_at: e.created_at, context: e.context }} />
    </div>
  );
}

/** The later of two ISO times (either may be missing). */
export function laterOf(a: string | undefined, b: string | undefined): string | undefined {
  if (!a) return b;
  if (!b) return a;
  return Date.parse(a) >= Date.parse(b) ? a : b;
}

/**
 * What a list of events is limited to, beyond the filters the reader picks: the event names that
 * start with `prefix`, one organization (its `org_…` ID), and events from `since` on.
 */
export type EventScope = { prefix?: string; organization_id?: string; since?: string };

/** Events (dashboard spec §12.1): search, event types, date range, export, master–detail. */
export function EventsPage() {
  return (
    <EventsBrowser
      header={(exportAs) => (
        <PageHeader
          title="Events"
          description="Keep your app in sync with everything that happens in this environment. Events are kept for 30 days."
          actions={
            <>
              <Button onClick={() => void exportAs("csv")} data-testid="export-csv">
                Export CSV
              </Button>
              <Button onClick={() => void exportAs("jsonl")}>Export JSON lines</Button>
            </>
          }
        />
      )}
    />
  );
}

/**
 * The event list with its filters, export and master–detail, for the Events page and for a page
 * that shows part of the log (a directory's Events tab, through `scope`). `header` gets the export.
 */
export function EventsBrowser({ scope = {}, header }: { scope?: EventScope; header: (exportAs: (format: "csv" | "jsonl") => Promise<void>) => ReactNode }) {
  const { api, realm } = useEnvApi();
  const toast = useToast();
  const [q, setQ] = useState("");
  const [types, setTypes] = useState<string[]>([]);
  const [range, setRange] = useState("");
  const { cursor, reset, page } = useCursor();
  const allTypes = useQuery({ queryKey: ["event-types", realm], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/events/types")) });
  const options = (allTypes.data?.data ?? []).filter((t) => !scope.prefix || t.startsWith(scope.prefix));
  // with a prefix and no type chosen, every name with the prefix
  const names = types.length ? types : scope.prefix ? options : undefined;
  const filter = { events: names, range_start: laterOf(since(range), scope.since), organization_id: scope.organization_id, q: q || undefined };
  const events = useQuery({
    queryKey: ["events", realm, scope, types, range, q, cursor],
    enabled: !!realm && (!scope.prefix || !!allTypes.data),
    queryFn: async () => check(await api.GET("/dashboard/events", { params: { query: { ...filter, limit: 25, ...cursor } } })),
  });
  const exportAs = async (format: "csv" | "jsonl") => {
    const r = await api.GET("/dashboard/events/export", { params: { query: { ...filter, format } }, parseAs: "blob" });
    if (!r.response.ok) return toast.show(`Export failed: ${r.response.status}`, "danger");
    const url = URL.createObjectURL(r.data as Blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `events-${realm}.${format}`;
    a.click();
    URL.revokeObjectURL(url);
  };
  const items = events.data?.data ?? [];
  const p = page(events.data?.list_metadata);
  return (
    <>
      {header(exportAs)}
      <div className="space-y-3">
        <ListToolbar
          search={{ value: q, onChange: (v) => (setQ(v), reset()), placeholder: "Search by event ID or name" }}
          filters={[
            {
              key: "event",
              label: "Event type",
              options: options.map((t) => ({ value: t, label: t })),
              selected: types,
              onChange: (v) => (setTypes(v), reset()),
            },
            {
              key: "range",
              label: RANGES.find((r) => r.value === range)?.label ?? "Date range",
              options: RANGES.filter((r) => r.value).map((r) => ({ value: r.value, label: r.label })),
              selected: range ? [range] : [],
              onChange: (v) => (setRange(v.filter((x) => x !== range)[0] ?? ""), reset()),
            },
          ]}
        />
        <MasterDetail
          items={items}
          idOf={(e) => e.id}
          param="eventId"
          empty={events.isPending ? "Loading…" : "No events match."}
          renderRow={(e) => (
            <span className="flex justify-between gap-3" data-testid="event-row">
              <span className="font-mono text-xs">{e.event}</span>
              <span className="text-xs text-muted">{formatDateTime(e.created_at)}</span>
            </span>
          )}
          renderDetail={(e) => <EventDetail e={e} />}
        />
        <div className="flex justify-end gap-2">
          <Button size="sm" disabled={!p.hasPrevious} onClick={p.onPrevious}>
            Previous
          </Button>
          <Button size="sm" disabled={!p.hasNext} onClick={p.onNext}>
            Next
          </Button>
        </div>
      </div>
    </>
  );
}

/** One event (`/events/{event_id}`). */
export function EventPage() {
  const { eventId = "" } = useParams();
  const { api, realm, envId } = useEnvApi();
  const ev = useQuery({ queryKey: ["event", realm, eventId], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/events/{id}", { params: { path: { id: eventId } } })) });
  return (
    <div className="space-y-4">
      <nav aria-label="Breadcrumb" className="text-sm text-muted">
        <Link to={`/${envId}/events`} className="hover:text-ink">
          Events
        </Link>
        <span className="mx-1.5">/</span>
        <span className="text-ink">{eventId}</span>
      </nav>
      {ev.isError && <p role="alert">{ev.error.message}</p>}
      {ev.data && <EventDetail e={ev.data} />}
    </div>
  );
}

