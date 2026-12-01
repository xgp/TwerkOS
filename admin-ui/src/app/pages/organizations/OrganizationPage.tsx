import { Link, Outlet, useOutletContext, useParams } from "react-router";
import { DetailHeader, RouteTabs, StatusBadge } from "../../../ui";
import { useOrganization, type OrganizationDetail } from "./queries";
import { useEnvApi } from "../../api";

/** The organization of the page, for its tabs. */
export function useOrg(): OrganizationDetail {
  return useOutletContext<OrganizationDetail>();
}

/** An organization (dashboard spec §4.2): header with the ID and domain chips, and tabs that follow the URL. */
export function OrganizationPage() {
  const { orgId = "" } = useParams();
  const org = useOrganization(orgId);
  const { envId } = useEnvApi();
  if (org.isPending) return <p className="text-sm text-muted">Loading…</p>;
  if (org.isError) return <p role="alert">{org.error.message}</p>;
  const o = org.data;
  const verified = o.domains.filter((d) => d.state === "verified");
  return (
    <div className="space-y-6">
      <DetailHeader
        crumbs={[{ label: "Organizations", to: `/${envId}/organizations` }, { label: o.name }]}
        title={o.name}
        id={o.id}
        chips={
          verified.length > 0 ? (
            <>
              <StatusBadge tone="success">{verified[0]!.domain}</StatusBadge>
              {o.domains.length > 1 && (
                <Link to="settings" className="text-xs text-muted hover:text-ink">
                  +{o.domains.length - 1} · View all domains
                </Link>
              )}
            </>
          ) : (
            <Link to="settings" className="text-xs text-muted hover:text-ink" data-testid="add-domain-link">
              + Add a domain
            </Link>
          )
        }
      />
      <RouteTabs
        tabs={[
          { label: "Features", to: "." },
          { label: "Users", to: "users" },
          { label: "Invites", to: "invites" },
          { label: "Roles", to: "roles" },
          { label: "Settings", to: "settings" },
        ]}
      />
      <Outlet context={o} />
    </div>
  );
}
