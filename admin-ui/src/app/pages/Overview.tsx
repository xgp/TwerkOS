import { useCurrentEnvironment } from "../environment";
import { usePermissions } from "../permissions";
import { Card, CopyChip, StatusBadge } from "../../ui";
import { PageHeader } from "./PageHeader";

/** Overview (dashboard spec §3); the .env block and onboarding come in step 7. */
export function Overview() {
  const env = useCurrentEnvironment();
  const perms = usePermissions();
  if (!env) return null;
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
        <Card
          title="Your access"
          description="What your team role allows in this environment. The server checks every change."
          rows={Object.entries(perms).map(([k, v]) => [k.replace(/_/g, " "), v ? <StatusBadge key={k} tone="success">Allowed</StatusBadge> : <StatusBadge key={k}>No</StatusBadge>])}
        >
          <span data-testid="permissions" className="sr-only">
            {Object.entries(perms).filter(([, v]) => v).map(([k]) => k).join(", ")}
          </span>
        </Card>
      </div>
    </>
  );
}
