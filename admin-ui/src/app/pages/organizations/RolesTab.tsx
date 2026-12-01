import { Link } from "react-router";
import { StatusBadge, Table } from "../../../ui";
import { useOrg } from "./OrganizationPage";
import { useOrgRoles } from "./queries";
import { useEnvApi, type Schemas } from "../../api";

/** Roles tab (dashboard spec §4.12): the roles members can hold. Custom roles and priority come in step 5. */
export function RolesTab() {
  const org = useOrg();
  const roles = useOrgRoles(org.id);
  const { envId } = useEnvApi();
  return (
    <Table<Schemas["RoleChoice"]>
      rows={roles.data?.data ?? []}
      loading={roles.isPending}
      rowKey={(r) => r.slug}
      empty="No roles."
      columns={[
        {
          key: "name",
          header: "Role",
          render: (r) => (
            <span>
              <span className="font-medium">{r.name}</span>
              {r.default && <span className="ml-2"><StatusBadge>Default</StatusBadge></span>}
              {r.description && <span className="block text-xs text-muted">{r.description}</span>}
            </span>
          ),
        },
        { key: "slug", header: "Slug", render: (r) => <span className="rounded-md border border-line bg-well px-1.5 py-0.5 font-mono text-xs">{r.slug}</span> },
        { key: "type", header: "Type", render: (r) => <span className="text-muted">{r.type === "EnvironmentRole" ? "Environment role" : "Custom role"}</span> },
        { key: "permissions", header: "Permissions", render: (r) => r.permissions?.length ?? 0 },
        {
          key: "edit",
          header: "",
          render: (r) => (r.type === "EnvironmentRole" ? <Link to={`/${envId}/authorization`} className="text-xs text-muted hover:text-ink">Edit in Roles</Link> : null),
        },
      ]}
    />
  );
}
