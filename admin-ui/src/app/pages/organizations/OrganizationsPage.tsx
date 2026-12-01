import { useState } from "react";
import { useNavigate } from "react-router";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Button, FormDialog, StatusBadge, Table, TextField } from "../../../ui";
import { Can } from "../../permissions";
import { check, formatDate, useCursor, useEnvApi } from "../../api";
import { PageHeader } from "../PageHeader";
import { orgKeys, type Organization } from "./queries";

/** Organizations (dashboard spec §4.1): search, the list, and Create organization. */
export function OrganizationsPage() {
  const { api, realm } = useEnvApi();
  const navigate = useNavigate();
  const [search, setSearch] = useState("");
  const [creating, setCreating] = useState(false);
  const cursor = useCursor();
  const list = useQuery({
    queryKey: [...orgKeys.all(realm), "list", search, cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () =>
      check(await api.GET("/dashboard/organizations", { params: { query: { search: search || undefined, ...cursor.cursor } } })),
  });
  return (
    <>
      <PageHeader
        title="Organizations"
        description="The organizations of this environment, their domains, members and policies."
        actions={
          <Can permission="manage_users">
            <Button variant="primary" onClick={() => setCreating(true)} data-testid="create-organization">
              Create organization
            </Button>
          </Can>
        }
      />
      <Table<Organization>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(o) => o.id}
        search={{ value: search, onChange: (v) => { setSearch(v); cursor.reset(); }, placeholder: "Search by name or domain" }}
        page={cursor.page(list.data?.list_metadata)}
        onRowClick={(o) => navigate(o.id)}
        empty="No organizations yet."
        columns={[
          { key: "name", header: "Name", render: (o) => <span className="font-medium">{o.name}</span> },
          {
            key: "domains",
            header: "Domains",
            render: (o) =>
              o.domains.length === 0 ? (
                <span className="text-muted">—</span>
              ) : (
                <span className="text-muted">
                  {o.domains[0]!.domain}
                  {o.domains.length > 1 && ` +${o.domains.length - 1}`}
                </span>
              ),
          },
          {
            key: "sso",
            header: "Single Sign-On",
            render: (o) =>
              o.connections.length === 0 ? (
                <span className="text-muted">—</span>
              ) : (
                <StatusBadge tone={o.connections[0]!.state === "active" ? "success" : "neutral"}>{o.connections[0]!.name}</StatusBadge>
              ),
          },
          { key: "users", header: "Users", render: (o) => o.user_count },
          { key: "created", header: "Created", render: (o) => <span className="text-muted">{formatDate(o.created_at)}</span> },
        ]}
      />
      <FormDialog
        open={creating}
        onOpenChange={setCreating}
        title="Create organization"
        initial={{ name: "", domain: "", external_id: "" }}
        saveLabel="Create organization"
        onSave={async (v) => {
          const created = check(
            await api.POST("/dashboard/organizations", {
              body: { name: v.name, domain: v.domain || undefined, external_id: v.external_id || undefined },
            }),
          );
          void list.refetch();
          navigate(created.id);
        }}
      >
        {(d, set, errors) => (
          <>
            <TextField label="Name" value={d.name} onChange={(e) => set({ ...d, name: e.target.value })} error={errors.name} autoFocus />
            <TextField
              label="Domain"
              placeholder="Optional"
              value={d.domain}
              onChange={(e) => set({ ...d, domain: e.target.value })}
              error={errors.domain}
              hint="Only add domains you trust are owned by this organization. Users who sign in with SSO using these domains will automatically be considered verified."
            />
            <TextField
              label="External ID"
              placeholder="Optional"
              value={d.external_id}
              onChange={(e) => set({ ...d, external_id: e.target.value })}
              error={errors.external_id}
              hint="Optional identifier that can be used to link this organization to your system."
            />
          </>
        )}
      </FormDialog>
    </>
  );
}
