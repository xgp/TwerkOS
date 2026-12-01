import { useState } from "react";
import { Link } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { Button, Card, FormDialog, StatusBadge, TextField } from "../../../ui";
import { Can } from "../../permissions";
import { check, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";

type Portal = Schemas["AdminPortalSettings"];

const NOT_USED = "Not yet used by the setup pages on this server";

const notYetUsed = (
  <StatusBadge tone="warning">
    <span data-testid="not-yet-used">Not yet used</span>
  </StatusBadge>
);

function url(v: string | null | undefined) {
  return v ? <span className="font-mono text-xs">{v}</span> : <span className="text-muted">Not set</span>;
}

/** Admin Portal settings (dashboard spec §13): the logo redirect and success URLs, stored and shown. */
export function AdminPortalPage() {
  const { api, realm, envId } = useEnvApi();
  const [dialog, setDialog] = useState<null | "logo" | "success">(null);
  const key = ["admin-portal", realm];
  const s = useQuery({ queryKey: key, enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/admin-portal")) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key], success: "Saved" });
  const save = (body: Portal) => write.mutateAsync(async () => check(await api.PUT("/dashboard/admin-portal", { body })));
  const p = s.data;
  return (
    <>
      <PageHeader title="Admin Portal" description="Configure the guided experience IT contacts use to onboard their organizations." />
      {p && (
        <div className="space-y-4">
          {!p.urls_applied && (
            <p className="rounded-md border border-warning/40 bg-warning/10 p-3 text-sm text-warning" role="note">
              {NOT_USED}: the Admin Portal and the SSO wizard of this server do not return to a URL yet. The settings are stored, and are applied when
              they do.
            </p>
          )}
          <Card
            title="Logo redirect URL"
            badge={!p.urls_applied && notYetUsed}
            description="Where the logo in the Admin Portal links to."
            rows={[["URL", url(p.logo_redirect_url)]]}
            actions={
              <Can permission="manage_realm">
                <Button size="sm" onClick={() => setDialog("logo")} data-testid="edit-logo-url">
                  Edit
                </Button>
              </Can>
            }
          />
          <Card
            title="Success redirects"
            badge={!p.urls_applied && notYetUsed}
            description="Where IT contacts go after they finish a flow, unless the portal link names its own."
            rows={[
              ["Single Sign-On", url(p.success_url_sso)],
              ["Domain Verification", url(p.success_url_domain_verification)],
            ]}
            actions={
              <Can permission="manage_realm">
                <Button size="sm" onClick={() => setDialog("success")} data-testid="edit-success-urls">
                  Edit
                </Button>
              </Can>
            }
          />
          <Card
            title="Additional settings"
            rows={[
              ["Branding", <Link key="b" className="text-accent hover:underline" to={`/${envId}/branding`}>Logos, colours and the display name</Link>],
              ["Custom domain", <Link key="d" className="text-accent hover:underline" to={`/${envId}/domains`}>Domains</Link>],
              ["Support email", <Link key="s" className="text-accent hover:underline" to="/settings/team">{p.support_email ?? "Set in team settings"}</Link>],
            ]}
          />
        </div>
      )}
      {p && (
        <FormDialog
          open={dialog === "logo"}
          onOpenChange={(o) => !o && setDialog(null)}
          title="Logo redirect URL"
          description={NOT_USED + "."}
          initial={{ logo_redirect_url: p.logo_redirect_url ?? "" }}
          onSave={(v) => save({ logo_redirect_url: v.logo_redirect_url || null })}
        >
          {(d, set, errors) => <TextField label="URL" placeholder="https://example.com" value={d.logo_redirect_url} onChange={(e) => set({ logo_redirect_url: e.target.value })} error={errors.logo_redirect_url} autoFocus />}
        </FormDialog>
      )}
      {p && (
        <FormDialog
          open={dialog === "success"}
          onOpenChange={(o) => !o && setDialog(null)}
          title="Success redirects"
          description={NOT_USED + "."}
          initial={{ success_url_sso: p.success_url_sso ?? "", success_url_domain_verification: p.success_url_domain_verification ?? "" }}
          onSave={(v) => save({ success_url_sso: v.success_url_sso || null, success_url_domain_verification: v.success_url_domain_verification || null })}
        >
          {(d, set, errors) => (
            <>
              <TextField label="Single Sign-On" value={d.success_url_sso} onChange={(e) => set({ ...d, success_url_sso: e.target.value })} error={errors.success_url_sso} autoFocus />
              <TextField
                label="Domain Verification"
                value={d.success_url_domain_verification}
                onChange={(e) => set({ ...d, success_url_domain_verification: e.target.value })}
                error={errors.success_url_domain_verification}
              />
            </>
          )}
        </FormDialog>
      )}
    </>
  );
}

const DOMAIN_TEXT: Record<string, string> = {
  email: "Domain used in the sender address of Admin Portal invitations and of the hosted sign-in's emails (the SMTP from address).",
  admin_portal: "The self-serve onboarding experience for IT contacts.",
  authentication_api: "End users may see it briefly when they are redirected to an identity provider.",
  authkit: "The hosted sign-in pages.",
};

/** Domains (dashboard spec §14): read-only. */
export function DomainsPage() {
  const { api, realm } = useEnvApi();
  const d = useQuery({ queryKey: ["domains", realm], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/domains")) });
  return (
    <>
      <PageHeader title="Domains" description="The hostnames this environment answers on." />
      <p className="mb-4 rounded-md border border-line bg-subtle p-3 text-sm text-muted" role="note">
        Custom domains are an operator task on this server: point DNS at the TLS proxy and bind the environment to the hostname
        (<span className="font-mono text-xs">PUT /admin/realms/&lt;realm&gt;/workos/environment</span>). See the operator guide in the extension's README.
      </p>
      <div className="grid grid-cols-2 gap-4">
        {(d.data?.data ?? []).map((c) => (
          <Card
            key={c.id}
            title={c.name}
            badge={c.default && <StatusBadge>Default</StatusBadge>}
            description={DOMAIN_TEXT[c.id]}
            rows={[["Domain", c.value ? <span className="font-mono text-xs" data-testid={`domain-${c.id}`}>{c.value}</span> : <span className="text-muted">No SMTP server</span>]]}
          />
        ))}
      </div>
    </>
  );
}
