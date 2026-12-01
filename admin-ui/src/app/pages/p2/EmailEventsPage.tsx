import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { StatusBadge, Table } from "../../../ui";
import { check, formatDateTime, useCursor, useEnvApi } from "../../api";
import { PageHeader } from "../PageHeader";

const STATUS: Record<string, { label: string; tone: "success" | "danger" | "neutral" }> = {
  submitted: { label: "Submitted", tone: "success" },
  failed: { label: "Failed", tone: "danger" },
  not_sent: { label: "Not sent", tone: "neutral" },
};

/** Emails → Events (P2, dashboard spec §11): the emails of the last 30 days. */
export function EmailEventsPage() {
  const { api, realm } = useEnvApi();
  const [q, setQ] = useState("");
  const [status, setStatus] = useState<string[]>([]);
  const { cursor, reset, page } = useCursor();
  const list = useQuery({
    queryKey: ["email-events", realm, q, status, cursor],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/emails/events", { params: { query: { q: q || undefined, status: status.length ? (status as never) : undefined, ...cursor } } })),
  });
  return (
    <>
      <PageHeader
        title="Events"
        description="The emails of the last 30 days. SMTP reports no delivery, so Submitted means the server took the email; Not sent means its type is switched off."
      />
      <Table
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(e) => e.id}
        search={{ value: q, onChange: (v) => (setQ(v), reset()), placeholder: "Search by recipient or template" }}
        filters={[{ key: "status", label: "Status", options: Object.entries(STATUS).map(([value, s]) => ({ value, label: s.label })), selected: status, onChange: (v) => (setStatus(v), reset()) }]}
        page={page(list.data?.list_metadata)}
        empty="No email events found in the last 30 days"
        columns={[
          { key: "to", header: "Recipient", render: (e) => e.recipient ?? "—" },
          { key: "type", header: "Email", render: (e) => <span className="font-mono text-xs">{e.type}</span> },
          { key: "status", header: "Status", render: (e) => <span title={e.error ?? undefined}><StatusBadge tone={STATUS[e.status]?.tone ?? "neutral"}>{STATUS[e.status]?.label ?? e.status}</StatusBadge></span> },
          { key: "at", header: "Date", render: (e) => <span className="text-muted">{formatDateTime(e.created_at)}</span> },
        ]}
      />
    </>
  );
}
