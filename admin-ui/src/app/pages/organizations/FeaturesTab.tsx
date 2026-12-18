import { useState } from "react";
import { Button, Card, Checkbox, FieldGroup, FormDialog, StatusBadge } from "../../../ui";
import { useNavigate } from "react-router";
import { Can, usePermissions } from "../../permissions";
import { ConfigureManuallyDialog } from "../sso/ConfigureManuallyDialog";
import { METHOD_LABEL, check, methodList, useEnvApi, useWrite } from "../../api";
import { useOrg } from "./OrganizationPage";
import { intentList, orgKeys } from "./queries";
import { ItContactDialog } from "./ItContactDialog";
import { DirectorySyncCard } from "../directories/DirectorySyncCard";

const required = (on: boolean) => (on ? <StatusBadge tone="warning">Required</StatusBadge> : <span className="text-muted">Not required</span>);

/** Features tab (dashboard spec §4.3): IT contact, SSO, Directory Sync, domain policy, organization policy, JIT. */
export function FeaturesTab() {
  const org = useOrg();
  const { api, realm, envId } = useEnvApi();
  const [dialog, setDialog] = useState<null | "domain" | "org" | "jit" | "contact" | "configure">(null);
  const perms = usePermissions();
  const navigate = useNavigate();
  const key = orgKeys.one(realm, org.id);
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [key, orgKeys.all(realm)], success: "Saved" });
  const save = (fn: () => Promise<unknown>) => write.mutateAsync(fn);
  const params = { params: { path: { id: org.id } } };
  const conn = org.connections[0];
  const hasDomain = org.domains.length > 0;
  const dp = org.domain_policy;
  const op = org.organization_policy;
  const hasLink = org.setup_link.state === "active";

  return (
    <div className="space-y-4">
      <Card
        title={hasLink ? "IT contact" : "Invite an IT contact to set up this organization"}
        description={
          hasLink
            ? `Notify this organization's IT contact to set up ${intentList(org.setup_link.intents)}.`
            : "Inviting an IT contact allows them to configure organization features in the Admin Portal."
        }
        actions={
          <Can permission="manage_users">
            <Button size="sm" onClick={() => setDialog("contact")} data-testid="invite-contact">
              {hasLink ? "Manage" : "Invite contact"}
            </Button>
          </Can>
        }
      />

      <Card
        title="Single Sign-On"
        badge={conn && <StatusBadge tone={conn.state === "active" ? "success" : "neutral"}>{conn.state === "active" ? "Active" : "Inactive"}</StatusBadge>}
        description={
          conn
            ? `Connection was set up with ${conn.name} (${conn.connection_type}).`
            : "Invite an IT contact to set up in the Admin Portal, or configure this connection manually."
        }
        actions={
          <>
            {conn && perms.view_identity_providers && (
              <Button size="sm" onClick={() => navigate(`/${envId}/sso/connections/${conn.id}`)} data-testid="view-connection">
                View connection
              </Button>
            )}
            <Can permission="manage_identity_providers">
              <Button size="sm" onClick={() => setDialog("configure")} data-testid="configure-manually">
                {conn ? "Add connection" : "Configure manually"}
              </Button>
            </Can>
          </>
        }
      />

      {perms.view_identity_providers && <DirectorySyncCard org={org} />}

      {hasDomain && (
        <Card
          title="Domain policy"
          description="Applies to all users with an included email domain each time they sign in to any organization."
          actions={
            <Can permission="manage_users">
              <Button size="sm" onClick={() => setDialog("domain")} data-testid="edit-domain-policy">
                Edit policy
              </Button>
            </Can>
          }
          rows={[
            ["Included domains", dp.included_domains.length ? dp.included_domains.join(", ") : <span className="text-muted">None</span>],
            ["Allowed authentication methods", methodList(dp.allowed_methods)],
            ["Multi-Factor Authentication", required(dp.mfa_required)],
            ["Automatic membership", dp.auto_membership ? <StatusBadge tone="success">Enabled</StatusBadge> : <span className="text-muted">Disabled</span>],
          ]}
        />
      )}

      <Card
        title="Organization policy"
        description="Applies to all members authenticating to this organization."
        actions={
          <Can permission="manage_users">
            <Button size="sm" onClick={() => setDialog("org")} data-testid="edit-organization-policy">
              Edit policy
            </Button>
          </Can>
        }
        rows={[
          ["SSO for domain members", required(op.domain_sso_required)],
          ["SSO for guest members", required(op.guest_sso_required)],
          ["Multi-Factor Authentication", required(op.mfa_required)],
        ]}
      />

      <Card
        title="User provisioning"
        description={
          hasDomain
            ? "Automatically provision these users and add them as members the next time they sign in."
            : "All users must be invited to this organization to become members."
        }
        actions={
          <Can permission="manage_users">
            <Button size="sm" onClick={() => setDialog("jit")} data-testid="configure-jit">
              Configure
            </Button>
          </Can>
        }
        rows={[["JIT-provision SSO users", org.jit.sso_jit ? <StatusBadge tone="success">Enabled</StatusBadge> : <span className="text-muted">Disabled</span>]]}
      />

      <FormDialog
        open={dialog === "domain"}
        onOpenChange={(o) => setDialog(o ? "domain" : null)}
        title="Edit domain policy"
        description="Configure how users with these email domains authenticate, each time they sign in to any organization."
        initial={dp}
        wide
        onSave={(v) => save(async () => check(await api.PUT("/dashboard/organizations/{id}/domain-policy", { ...params, body: v })))}
      >
        {(d, set, errors) => (
          <>
            <FieldGroup title={`Included domains · ${d.included_domains.length} domain${d.included_domains.length === 1 ? "" : "s"} included`}>
              {org.domains
                .filter((x) => x.state === "verified")
                .map((x) => (
                  <Checkbox
                    key={x.id}
                    label={x.domain}
                    checked={d.included_domains.includes(x.domain)}
                    onChange={(on) =>
                      set({ ...d, included_domains: on ? [...d.included_domains, x.domain] : d.included_domains.filter((y) => y !== x.domain) })
                    }
                  />
                ))}
              {errors.included_domains && <p className="text-xs text-danger">{errors.included_domains}</p>}
              <p className="text-xs text-muted">Only one organization in this environment can include a given domain.</p>
            </FieldGroup>
            <FieldGroup title="Multi-Factor Authentication">
              <Checkbox
                label="Require non-SSO users to enroll in Multi-Factor Authentication."
                checked={d.mfa_required}
                onChange={(v) => set({ ...d, mfa_required: v })}
              />
            </FieldGroup>
            <FieldGroup title="Automatic membership">
              <Checkbox
                testId="auto-membership"
                label="Automatically add users with any included email domains as members when they sign in."
                description="Only users whose email address is verified are added."
                checked={d.auto_membership}
                onChange={(v) => set({ ...d, auto_membership: v })}
              />
            </FieldGroup>
            <FieldGroup title="Allowed authentication methods">
              {org.environment_methods.map((m) => {
                const noSso = m === "sso" && !org.connections.some((c) => c.state === "active");
                return (
                  <Checkbox
                    key={m}
                    testId={`method-${m}`}
                    label={METHOD_LABEL[m] ?? m}
                    disabled={noSso}
                    title={noSso ? "This organization has no active Single Sign-On connection" : undefined}
                    checked={d.allowed_methods.includes(m)}
                    onChange={(on) => set({ ...d, allowed_methods: on ? [...d.allowed_methods, m] : d.allowed_methods.filter((y) => y !== m) })}
                  />
                );
              })}
              {errors.allowed_methods && <p className="text-xs text-danger">{errors.allowed_methods}</p>}
              <p className="text-xs text-muted">
                On this server, a method that is not allowed may still be shown on the sign-in page; using it is refused.
              </p>
            </FieldGroup>
          </>
        )}
      </FormDialog>

      <FormDialog
        open={dialog === "org"}
        onOpenChange={(o) => setDialog(o ? "org" : null)}
        title="Edit organization policy"
        description="Configure how members authenticate to this organization."
        initial={op}
        onSave={(v) => save(async () => check(await api.PUT("/dashboard/organizations/{id}/organization-policy", { ...params, body: v })))}
      >
        {(d, set) => (
          <>
            <FieldGroup title="Single Sign-On">
              <Checkbox
                testId="domain-sso"
                label="Require members with verified email domains to sign in with this organization's Single Sign-On connection."
                checked={d.domain_sso_required}
                onChange={(v) => set({ ...d, domain_sso_required: v })}
              />
              <Checkbox
                testId="guest-sso"
                label="Require guest members to sign in with this organization's Single Sign-On connection."
                checked={d.guest_sso_required}
                onChange={(v) => set({ ...d, guest_sso_required: v })}
              />
            </FieldGroup>
            <FieldGroup title="Multi-Factor Authentication">
              <Checkbox
                label="Require non-SSO members to be enrolled in Multi-Factor Authentication to sign in to this organization."
                checked={d.mfa_required}
                onChange={(v) => set({ ...d, mfa_required: v })}
              />
            </FieldGroup>
          </>
        )}
      </FormDialog>

      <FormDialog
        open={dialog === "jit"}
        onOpenChange={(o) => setDialog(o ? "jit" : null)}
        title="Just-in-time provisioning"
        initial={org.jit}
        onSave={(v) => save(async () => check(await api.PUT("/dashboard/organizations/{id}/jit", { ...params, body: v })))}
      >
        {(d, set) => (
          <Checkbox
            testId="sso-jit"
            label="JIT-provision users with this organization's Single Sign-On connection"
            description="Users whose email is on a verified domain of the organization become members at their first SSO sign-in. Guests are never provisioned."
            checked={d.sso_jit}
            onChange={(v) => set({ sso_jit: v })}
          />
        )}
      </FormDialog>

      {dialog === "configure" && <ConfigureManuallyDialog orgId={org.id} orgName={org.name} onClose={() => setDialog(null)} />}
      <ItContactDialog open={dialog === "contact"} onOpenChange={(o) => setDialog(o ? "contact" : null)} org={org} />
    </div>
  );
}
