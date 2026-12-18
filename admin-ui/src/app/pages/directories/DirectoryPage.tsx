import { useState } from "react";
import { Link, Outlet, useNavigate, useOutletContext, useParams, useSearchParams } from "react-router";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Card, CopyChip, DetailHeader, JsonViewer, RouteTabs, StatusBadge, Table } from "../../../ui";
import { check, formatDate, formatDateTime, useCursor, useEnvApi } from "../../api";
import { useOrganization } from "../organizations/queries";
import { TYPE_LABEL, count, directoryState, directoryUserName, dirKeys, type Directory, type DirectoryGroup, type DirectoryUser } from "./directory";

/** The directory of the page, for its tabs. */
export function useDirectory(): Directory {
  return useOutletContext<Directory>();
}

function useDirectoryQuery(id: string) {
  const { api, realm } = useEnvApi();
  return useQuery({
    queryKey: dirKeys.one(realm, id),
    enabled: !!realm && !!id,
    queryFn: async () => check(await api.GET("/dashboard/directories/{id}", { params: { path: { id } } })),
  });
}

/**
 * A directory (plan §8.1): header with name, type, state, organization, endpoint URL and creation
 * date; tabs that follow the URL.
 */
export function DirectoryPage() {
  const { directoryId = "" } = useParams();
  const dir = useDirectoryQuery(directoryId);
  const org = useOrganization(dir.data?.organization_id ?? "");
  const { envId } = useEnvApi();
  if (dir.isPending) return <p className="text-sm text-muted">Loading…</p>;
  if (dir.isError) return <p role="alert">{dir.error.message}</p>;
  const d = dir.data;
  const state = directoryState(d);
  const orgName = org.data?.name ?? "Organization";
  return (
    <div className="space-y-6">
      <DetailHeader
        crumbs={[
          { label: "Organizations", to: `/${envId}/organizations` },
          { label: orgName, to: `/${envId}/organizations/${d.organization_id}` },
          { label: "Directory" },
        ]}
        title={d.name}
        id={d.id}
        chips={
          <>
            <StatusBadge tone={state.tone}>{state.label}</StatusBadge>
            <span className="text-xs text-muted" data-testid="directory-type">
              {TYPE_LABEL[d.type] ?? d.type}
            </span>
          </>
        }
      />
      <Card
        title="Directory details"
        rows={[
          ["Organization", <Link key="o" to={`/${envId}/organizations/${d.organization_id}`} className="hover:underline">{orgName}</Link>],
          ["Endpoint", <CopyChip key="e" value={d.scim_url} label="Endpoint" />],
          ["Phase Two endpoint", <CopyChip key="p" value={d.phasetwo_scim_url} label="Endpoint" />],
          ["Last request", <span key="l" className="text-muted">{formatDateTime(d.last_request_at)}</span>],
          ["Created", <span key="c" className="text-muted">{formatDate(d.created_at)}</span>],
        ]}
      />
      <RouteTabs
        tabs={[
          { label: `Users · ${d.user_count}`, to: "." },
          { label: `Groups · ${d.group_count}`, to: "groups" },
          { label: "Role assignment", to: "roles" },
          { label: "Attributes", to: "attributes" },
          { label: "Tokens", to: "tokens" },
          { label: "Settings", to: "settings" },
          { label: "Events", to: "events" },
          { label: "Delete", to: "delete" },
        ]}
      />
      <Outlet context={d} />
    </div>
  );
}

const STATES = [
  { value: "active", label: "Active" },
  { value: "inactive", label: "Inactive" },
] as const;

/** Users tab: search, state and group filters; a row opens the directory user. */
export function DirectoryUsersTab() {
  const d = useDirectory();
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const group = params.get("group") ?? undefined;
  const [search, setSearch] = useState("");
  const [states, setStates] = useState<string[]>([]);
  const cursor = useCursor();
  const state = states.length === 1 ? (states[0] as "active" | "inactive") : undefined;
  const list = useQuery({
    queryKey: [...dirKeys.one(realm, d.id), "users", search, state, group, cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () =>
      check(
        await api.GET("/dashboard/directories/{id}/users", {
          params: { path: { id: d.id }, query: { search: search || undefined, state, group, ...cursor.cursor } },
        }),
      ),
  });
  return (
    <div className="space-y-3">
      {group && (
        <p className="text-sm text-muted" data-testid="group-filter">
          Members of one group ·{" "}
          <button type="button" className="text-ink hover:underline" onClick={() => { setParams({}); cursor.reset(); }}>
            Show all users
          </button>
        </p>
      )}
      <Table<DirectoryUser>
        rows={list.data?.data ?? []}
        loading={list.isPending}
        rowKey={(u) => u.id}
        search={{ value: search, onChange: (v) => { setSearch(v); cursor.reset(); }, placeholder: "Search by name or email" }}
        filters={[{ key: "state", label: "State", options: [...STATES], selected: states, onChange: (s) => { setStates(s); cursor.reset(); } }]}
        page={cursor.page(list.data?.list_metadata)}
        onRowClick={(u) => navigate(`/${envId}/directories/${d.id}/users/${u.id}`)}
        empty="Users appear here when the identity provider provisions them"
        columns={[
          {
            key: "user",
            header: "User",
            render: (u) => (
              <span className="min-w-0">
                <span className="block truncate font-medium">{directoryUserName(u)}</span>
                {u.email && directoryUserName(u) !== u.email && <span className="block truncate text-xs text-muted">{u.email}</span>}
              </span>
            ),
          },
          { key: "state", header: "State", render: (u) => <StatusBadge tone={u.state === "active" ? "success" : "neutral"}>{u.state === "active" ? "Active" : "Inactive"}</StatusBadge> },
          { key: "idp", header: "IdP ID", render: (u) => <span className="font-mono text-xs text-muted">{u.idp_id ?? "—"}</span> },
          { key: "updated", header: "Updated", render: (u) => <span className="text-muted">{formatDate(u.updated_at)}</span> },
        ]}
      />
    </div>
  );
}

/** Groups tab: name, IdP id, members (a link to the Users tab filtered to the group), mapped role. */
export function DirectoryGroupsTab() {
  const d = useDirectory();
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const cursor = useCursor();
  const list = useQuery({
    queryKey: [...dirKeys.one(realm, d.id), "groups", cursor.cursor],
    enabled: !!realm,
    placeholderData: keepPreviousData,
    queryFn: async () => check(await api.GET("/dashboard/directories/{id}/groups", { params: { path: { id: d.id }, query: { ...cursor.cursor } } })),
  });
  return <GroupTable rows={list.data?.data ?? []} loading={list.isPending} page={cursor.page(list.data?.list_metadata)} onMembers={(g) => navigate(`/${envId}/directories/${d.id}?group=${g.id}`)} />;
}

function GroupTable({
  rows,
  loading,
  page,
  onMembers,
}: {
  rows: DirectoryGroup[];
  loading?: boolean;
  page?: Parameters<typeof Table<DirectoryGroup>>[0]["page"];
  onMembers?: (g: DirectoryGroup) => void;
}) {
  return (
    <Table<DirectoryGroup>
      rows={rows}
      loading={loading}
      rowKey={(g) => g.id}
      page={page}
      empty="Groups appear here when the identity provider pushes them"
      columns={[
        { key: "name", header: "Group", render: (g) => <span className="font-medium">{g.name ?? <span className="text-muted">Unnamed</span>}</span> },
        { key: "idp", header: "IdP ID", render: (g) => <span className="font-mono text-xs text-muted">{g.idp_id ?? "—"}</span> },
        {
          key: "members",
          header: "Members",
          render: (g) =>
            onMembers ? (
              <button type="button" className="hover:underline" data-testid="group-members" onClick={() => onMembers(g)}>
                {count(g.members, "member")}
              </button>
            ) : (
              count(g.members, "member")
            ),
        },
        { key: "role", header: "Role", render: (g) => (g.role_slug ? <span className="font-mono text-xs">{g.role_slug}</span> : <span className="text-muted">None</span>) },
        { key: "created", header: "Created", render: (g) => <span className="text-muted">{formatDate(g.created_at)}</span> },
      ]}
    />
  );
}

/** A directory user: the WorkOS fields, its environment user, groups, custom attributes and SCIM record. */
export function DirectoryUserPage() {
  const { directoryId = "", directoryUserId = "" } = useParams();
  const { api, realm, envId } = useEnvApi();
  const dir = useDirectoryQuery(directoryId);
  const user = useQuery({
    queryKey: [...dirKeys.one(realm, directoryId), "users", directoryUserId],
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/directories/{id}/users/{userId}", { params: { path: { id: directoryId, userId: directoryUserId } } })),
  });
  if (user.isPending) return <p className="text-sm text-muted">Loading…</p>;
  if (user.isError) return <p role="alert">{user.error.message}</p>;
  const u = user.data;
  const dirName = dir.data?.name ?? "Directory";
  return (
    <div className="space-y-6">
      <DetailHeader
        crumbs={[
          { label: "Organizations", to: `/${envId}/organizations` },
          { label: dirName, to: `/${envId}/directories/${directoryId}` },
          { label: "Directory user" },
        ]}
        title={directoryUserName(u)}
        id={u.id}
        chips={<StatusBadge tone={u.state === "active" ? "success" : "neutral"}>{u.state === "active" ? "Active" : "Inactive"}</StatusBadge>}
      />
      <Card
        title="Profile"
        rows={[
          ["Email", u.email ?? <span className="text-muted">—</span>],
          ["First name", u.first_name ?? <span className="text-muted">—</span>],
          ["Last name", u.last_name ?? <span className="text-muted">—</span>],
          ["IdP ID", <span key="i" className="font-mono text-xs">{u.idp_id ?? "—"}</span>],
          ["SCIM ID", u.scim_id ? <CopyChip key="s" value={u.scim_id} label="SCIM ID" /> : <span className="text-muted">—</span>],
          [
            "User",
            u.user_id ? (
              <Link key="u" to={`/${envId}/users/${u.user_id}`} className="hover:underline" data-testid="environment-user">
                {u.user_id}
              </Link>
            ) : (
              <span className="text-muted">—</span>
            ),
          ],
          ["Created", <span key="c" className="text-muted">{formatDateTime(u.created_at)}</span>],
          ["Updated", <span key="up" className="text-muted">{formatDateTime(u.updated_at)}</span>],
        ]}
      />
      <section className="space-y-2">
        <h2 className="text-[15px] font-semibold">Groups</h2>
        <GroupTable rows={u.groups} />
      </section>
      <Card title="Custom attributes" description="The attributes this directory's mappings take from the SCIM record.">
        <JsonViewer value={u.custom_attributes} />
      </Card>
      <Card title="SCIM record" description="The user as the identity provider last sent it.">
        <JsonViewer value={u.raw} />
      </Card>
    </div>
  );
}
