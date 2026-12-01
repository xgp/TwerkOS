import { useState } from "react";
import { Link } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { Card, SelectField, Table, TextField } from "../../../ui";
import { check, formatDateTime, useEnvApi, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";

type Point = Schemas["Analytics"]["series"][number];

/** A bar per period: new users at the bottom, returning above (no chart library). */
function Bars({ series }: { series: Point[] }) {
  const max = Math.max(1, ...series.map((p) => p.active));
  return (
    <div className="flex h-48 items-end gap-1.5" data-testid="active-users-chart" role="img" aria-label="Active users per period">
      {series.map((p) => (
        <div key={p.start} className="flex flex-1 flex-col items-center gap-1" title={`${p.start}: ${p.active} active (${p.new} new, ${p.returning} returning)`}>
          <div className="flex w-full flex-col justify-end" style={{ height: "10rem" }}>
            <div className="w-full rounded-t bg-accent/50" style={{ height: `${(p.returning / max) * 100}%` }} />
            <div className="w-full bg-accent" style={{ height: `${(p.new / max) * 100}%` }} />
          </div>
          <span className="text-[10px] text-muted">{p.start.slice(5)}</span>
        </div>
      ))}
    </div>
  );
}

/** Authentication → Analytics (P2, dashboard spec §6.1). */
export function AnalyticsPage() {
  const { api, realm, envId } = useEnvApi();
  const [range, setRange] = useState("7");
  const [granularity, setGranularity] = useState("daily");
  const [q, setQ] = useState("");
  const a = useQuery({
    queryKey: ["analytics", realm, range, granularity, q],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/analytics", { params: { query: { range: Number(range) as 7, granularity: granularity as "daily", q: q || undefined } } })),
  });
  const t = a.data?.totals;
  return (
    <>
      <PageHeader title="Analytics" description="Sign-ins to your applications, counted from their sessions (UTC)." />
      <div className="mb-4 flex gap-3">
        <SelectField label="Range" value={range} onChange={(e) => setRange(e.target.value)} options={[{ value: "7", label: "Last 7 days" }, { value: "30", label: "Last 30 days" }, { value: "90", label: "Last 90 days" }]} />
        <SelectField label="Granularity" value={granularity} onChange={(e) => setGranularity(e.target.value)} options={[{ value: "daily", label: "Daily" }, { value: "weekly", label: "Weekly" }]} />
      </div>
      <div className="space-y-4">
        <Card
          title="Active users"
          description={t ? `${t.active} active: ${t.new} new, ${t.returning} returning · ${t.sign_ins} sign-ins` : "…"}
        >
          {a.data && <Bars series={a.data.series} />}
          <p className="mt-2 flex gap-4 text-xs text-muted">
            <span><span className="mr-1 inline-block h-2 w-2 rounded-sm bg-accent" />New</span>
            <span><span className="mr-1 inline-block h-2 w-2 rounded-sm bg-accent/50" />Returning</span>
          </p>
        </Card>
        <Card title="Active organizations">
          <div className="space-y-3">
            <TextField label="Search organizations" value={q} onChange={(e) => setQ(e.target.value)} />
            <Table
              rows={a.data?.organizations ?? []}
              rowKey={(o) => o.id ?? ""}
              empty="No organization signed in during this period."
              columns={[
                { key: "name", header: "Organization", render: (o) => <Link className="text-accent hover:underline" to={`/${envId}/organizations/${o.id}`}>{o.name}</Link> },
                { key: "users", header: "Active users", render: (o) => o.active_users },
                { key: "sign_ins", header: "Sign-ins", render: (o) => o.sign_ins },
                { key: "last", header: "Last sign-in", render: (o) => <span className="text-muted">{formatDateTime(o.last_sign_in_at)}</span> },
              ]}
            />
          </div>
        </Card>
      </div>
    </>
  );
}
