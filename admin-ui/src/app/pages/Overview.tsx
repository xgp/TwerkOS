import { useQuery } from "@tanstack/react-query";
import { useCurrentEnvironment } from "../environment";
import { check, useEnvApi } from "../api";
import { EnvBlock } from "./applications/ApplicationsPages";
import { usePermissions } from "../permissions";
import { Card, CopyChip, StatusBadge } from "../../ui";
import { PageHeader } from "./PageHeader";

/** Overview (dashboard spec §3): the environment, the .env block of the default application, counts. */
export function Overview() {
  const env = useCurrentEnvironment();
  const perms = usePermissions();
  const { api, realm } = useEnvApi();
  const overview = useQuery({ queryKey: ["overview", realm], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/overview")) });
  if (!env) return null;
  const o = overview.data;
  return (
    <>
      <PageHeader title="Overview" description="This environment at a glance." />
      <div className="space-y-4">
        <Card
          title={<span data-testid="environment-title">{env.name}</span>}
          badge={<StatusBadge tone={env.type === "production" ? "warning" : "neutral"}>{env.type === "production" ? "Production" : "Staging"}</StatusBadge>}
          rows={[
            ["Environment ID", <CopyChip key="id" value={env.id} label="Environment ID" />],
            ["Hostname", <span key="h" className="font-mono">{env.hostname}</span>],
            ["Realm", <span key="r" className="font-mono">{env.realm}</span>],
          ]}
        />
        {o && (
          <Card title="Copy environment variables" description="Point an application using the WorkOS SDKs at this environment.">
            {o.default_client_id ? <EnvBlock clientId={o.default_client_id} apiBase={o.api_base_url} /> : <p className="text-sm text-muted">Create an application first.</p>}
          </Card>
        )}
        {o && (
          <div className="grid grid-cols-2 gap-4">
            <Card title={<span data-testid="count-users">{o.counts.users}</span>} description="Users" />
            <Card title={<span data-testid="count-organizations">{o.counts.organizations}</span>} description="Organizations" />
          </div>
        )}
        <Card
          title={
            <>
              Your access
              <span data-testid="permissions" className="sr-only">
                {Object.entries(perms).filter(([, v]) => v).map(([k]) => k).join(", ")}
              </span>
            </>
          }
          description="What your team role allows in this environment. The server checks every change."
          rows={Object.entries(perms).map(([k, v]) => [k.replace(/_/g, " "), v ? <StatusBadge key={k} tone="success">Allowed</StatusBadge> : <StatusBadge key={k}>No</StatusBadge>])}
        />
      </div>
    </>
  );
}
