import { useMemo, useState } from "react";
import {
  Button,
  Card,
  ConfirmDialog,
  DetailHeader,
  FormDialog,
  FormError,
  JsonViewer,
  MasterDetail,
  MaskedSecret,
  RouteTabs,
  SecretOnceDialog,
  StatusBadge,
  Table,
  TextField,
  useToast,
  type Sort,
} from "../../ui";
import { PageHeader } from "./PageHeader";

type Row = { id: string; name: string; domain: string; status: "active" | "inactive"; created: string };
const ROWS: Row[] = Array.from({ length: 23 }, (_, i) => ({
  id: `org_01DEMO${String(i).padStart(20, "0")}`,
  name: ["Acme", "Globex", "Initech", "Umbrella", "Hooli", "Stark"][i % 6]! + (i >= 6 ? ` ${Math.floor(i / 6) + 1}` : ""),
  domain: `example-${i}.test`,
  status: i % 4 === 0 ? "inactive" : "active",
  created: new Date(Date.UTC(2026, 10, 1 + i)).toISOString(),
}));

/** Every shared component with sample data, for review; not linked from the navigation. */
export function Gallery() {
  const toast = useToast();
  const [search, setSearch] = useState("");
  const [statuses, setStatuses] = useState<string[]>([]);
  const [sort, setSort] = useState<Sort>({ key: "created", direction: "desc" });
  const [page, setPage] = useState(0);
  const [dialog, setDialog] = useState(false);
  const [confirm, setConfirm] = useState(false);
  const [secret, setSecret] = useState(false);
  const filtered = useMemo(() => {
    const r = ROWS.filter((x) => x.name.toLowerCase().includes(search.toLowerCase()) && (statuses.length === 0 || statuses.includes(x.status)));
    r.sort((a, b) => (sort.direction === "desc" ? b.created.localeCompare(a.created) : a.created.localeCompare(b.created)));
    return r;
  }, [search, statuses, sort]);
  const pageRows = filtered.slice(page * 10, page * 10 + 10);
  return (
    <div className="space-y-8">
      <PageHeader title="Components" description="The admin UI's shared components with sample data (not linked from the navigation)." />

      <DetailHeader
        crumbs={[{ label: "Organizations", to: ".." }, { label: "Organization details" }]}
        title="Acme Corporation"
        id="org_01DEMO00000000000000000000"
        chips={<StatusBadge tone="success">Active</StatusBadge>}
        actions={<Button>Edit</Button>}
      />
      <RouteTabs tabs={[{ label: "Features", to: "." }, { label: "Users", to: "users" }, { label: "Settings", to: "settings" }]} />

      <Table
        columns={[
          { key: "name", header: "Name", render: (r) => <span className="font-medium">{r.name}</span> },
          { key: "domain", header: "Domain", render: (r) => <span className="text-muted">{r.domain}</span> },
          { key: "status", header: "Status", render: (r) => <StatusBadge tone={r.status === "active" ? "success" : "neutral"}>{r.status === "active" ? "Active" : "Inactive"}</StatusBadge> },
          { key: "created", header: "Created", sortable: true, render: (r) => new Date(r.created).toLocaleDateString() },
        ]}
        rows={pageRows}
        rowKey={(r) => r.id}
        search={{ value: search, onChange: (v) => { setSearch(v); setPage(0); }, placeholder: "Search organizations" }}
        filters={[{ key: "status", label: "Status", options: [{ value: "active", label: "Active" }, { value: "inactive", label: "Inactive" }], selected: statuses, onChange: (s) => { setStatuses(s); setPage(0); } }]}
        sort={sort}
        onSortChange={setSort}
        page={{ hasPrevious: page > 0, hasNext: (page + 1) * 10 < filtered.length, onPrevious: () => setPage(page - 1), onNext: () => setPage(page + 1) }}
        rowActions={() => [{ label: "View", onSelect: () => toast.show("View") }, { label: "Delete", danger: true, onSelect: () => setConfirm(true) }]}
        empty="No organizations match."
      />

      <div className="grid grid-cols-2 gap-4">
        <Card
          title="Domain policy"
          badge={<StatusBadge tone="success">Enabled</StatusBadge>}
          description="Users with an email in these domains follow this policy."
          rows={[["Domains", "acme.test, acme.example"], ["Methods", "SSO only"], ["MFA", "Required"]]}
          actions={<Button size="sm" onClick={() => setDialog(true)}>Edit policy</Button>}
        />
        <Card
          title="API key"
          badge={<StatusBadge tone="warning">Redirect URI is missing</StatusBadge>}
          rows={[["Key", <MaskedSecret key="k" prefix="sk_test_" last4="8Kq2" />], ["Created", "1 Dec 2026"]]}
          actions={<Button size="sm" onClick={() => setSecret(true)}>Create key</Button>}
        />
      </div>

      <MasterDetail
        items={ROWS.slice(0, 6)}
        idOf={(r) => r.id}
        param="eventId"
        renderRow={(r) => (
          <span className="flex justify-between">
            <span className="font-mono text-xs">organization.created</span>
            <span className="text-xs text-muted">{r.name}</span>
          </span>
        )}
        renderDetail={(r) => <JsonViewer value={{ event: "organization.created", data: { id: r.id, name: r.name, domains: [r.domain] } }} />}
      />

      <div className="flex gap-2">
        <Button variant="primary" onClick={() => toast.show("Saved")}>Primary</Button>
        <Button>Secondary</Button>
        <Button variant="ghost">Ghost</Button>
        <Button variant="danger" onClick={() => setConfirm(true)}>Delete organization</Button>
        <StatusBadge tone="danger">Failed</StatusBadge>
      </div>

      <FormDialog
        open={dialog}
        onOpenChange={setDialog}
        title="Edit domain policy"
        description="Changes apply at the next sign-in."
        initial={{ domain: "acme.test" }}
        onSave={async (v) => {
          if (!/^[a-z0-9.-]+\.[a-z]{2,}$/.test(v.domain)) throw new FormError("Invalid", { domain: "Invalid domain" });
          toast.show("Saved");
        }}
      >
        {(d, set, errors) => <TextField label="Domain" value={d.domain} error={errors.domain} onChange={(e) => set({ ...d, domain: e.target.value })} />}
      </FormDialog>
      <ConfirmDialog
        open={confirm}
        onOpenChange={setConfirm}
        title="Delete organization"
        consequence="The organization, its domains and its memberships are deleted. Its users are kept."
        confirmLabel="Delete organization"
        phrase="DELETE ORGANIZATION"
        onConfirm={() => toast.show("Deleted")}
      />
      <SecretOnceDialog open={secret} onOpenChange={setSecret} title="Your API key" secret="sk_test_EXAMPLE_NOT_A_REAL_KEY_0000000000008Kq2" />
    </div>
  );
}
