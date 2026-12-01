import { useState } from "react";
import { useNavigate } from "react-router";
import { Trash2 } from "lucide-react";
import { Button, Card, ConfirmDialog, FormDialog, StatusBadge, TextField } from "../../../ui";
import { Can } from "../../permissions";
import { check, useEnvApi, useWrite } from "../../api";
import { useOrg } from "./OrganizationPage";
import { orgKeys } from "./queries";

/** Settings tab (dashboard spec §4.13): details, domains, metadata and the danger zone. */
export function SettingsTab() {
  const org = useOrg();
  const { api, realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const [dialog, setDialog] = useState<null | "details" | "domains" | "metadata" | "delete">(null);
  const [deletingDomain, setDeletingDomain] = useState<{ id: string; domain: string } | null>(null);
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [orgKeys.one(realm, org.id), orgKeys.all(realm)], success: "Saved" });
  const params = { params: { path: { id: org.id } } };
  const metaRows = Object.entries(org.metadata);
  return (
    <div className="space-y-4">
      <Card
        title="Organization details"
        actions={
          <Can permission="manage_users">
            <Button size="sm" onClick={() => setDialog("details")} data-testid="edit-details">
              Edit details
            </Button>
          </Can>
        }
        rows={[
          ["Name", org.name],
          ["External ID", org.external_id ?? <span className="text-muted">—</span>],
        ]}
      />

      <Card
        title="Domains"
        description="Users with verified domains can sign in through this organization's Single Sign-On connection without needing to verify their email. By default, they are managed by the organization's domain policy."
        actions={
          <Can permission="manage_users">
            <Button size="sm" onClick={() => setDialog("domains")} data-testid="add-domain">
              Add domain
            </Button>
          </Can>
        }
      >
        {org.domains.length === 0 ? (
          <p className="text-sm text-muted">No domains.</p>
        ) : (
          <table className="w-full text-sm">
            <thead className="text-left text-muted">
              <tr>
                <th className="pb-2 font-medium">Domain</th>
                <th className="pb-2 font-medium">Status</th>
                <th className="w-10" />
              </tr>
            </thead>
            <tbody className="divide-y divide-line">
              {org.domains.map((d) => (
                <tr key={d.id} data-testid="domain-row">
                  <td className="py-2">{d.domain}</td>
                  <td className="py-2">
                    <StatusBadge tone={d.state === "verified" ? "success" : d.state === "failed" ? "danger" : "warning"}>
                      {d.state === "verified" ? "Verified" : d.state === "failed" ? "Failed" : "Pending"}
                    </StatusBadge>
                  </td>
                  <td className="py-2 text-right">
                    <Can permission="manage_users">
                      <button
                        type="button"
                        aria-label={`Delete ${d.domain}`}
                        data-testid="delete-domain"
                        onClick={() => setDeletingDomain(d)}
                        className="rounded-md p-1 text-muted hover:bg-subtle hover:text-danger"
                      >
                        <Trash2 size={15} strokeWidth={1.6} />
                      </button>
                    </Can>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>

      <Card
        title="Custom metadata"
        description="Store additional information about this organization as key-value pairs (up to 10, ASCII only)."
        actions={
          <Can permission="manage_users">
            <Button size="sm" onClick={() => setDialog("metadata")} data-testid="edit-metadata">
              Edit metadata
            </Button>
          </Can>
        }
        rows={metaRows.length ? metaRows.map(([k, v]) => [<span key={k} className="font-mono">{k}</span>, v]) : undefined}
      />

      <Can permission="manage_users">
        <section className="rounded-xl border border-danger/40 bg-surface">
          <div className="flex items-start justify-between gap-4 px-5 py-4">
            <div className="space-y-1">
              <h2 className="text-[15px] font-semibold">Danger zone</h2>
              <p className="text-sm text-muted">Delete this organization and its memberships and connections.</p>
            </div>
            <Button variant="danger" size="sm" onClick={() => setDialog("delete")} data-testid="delete-organization">
              Delete organization
            </Button>
          </div>
        </section>
      </Can>

      <FormDialog
        open={dialog === "details"}
        onOpenChange={(o) => setDialog(o ? "details" : null)}
        title="Edit details"
        initial={{ name: org.name, external_id: org.external_id ?? "" }}
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(await api.PUT("/dashboard/organizations/{id}", { ...params, body: { name: v.name, external_id: v.external_id || null } })),
          )
        }
      >
        {(d, set, errors) => (
          <>
            <TextField label="Name" value={d.name} onChange={(e) => set({ ...d, name: e.target.value })} error={errors.name} />
            <TextField label="External ID" value={d.external_id} onChange={(e) => set({ ...d, external_id: e.target.value })} error={errors.external_id} />
          </>
        )}
      </FormDialog>

      <FormDialog
        open={dialog === "domains"}
        onOpenChange={(o) => setDialog(o ? "domains" : null)}
        title="Add domain"
        description="Domains added here are verified immediately. Only add domains you trust are owned by this organization."
        initial={{ domains: [""] }}
        saveLabel="Add domain"
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(await api.POST("/dashboard/organizations/{id}/domains", { ...params, body: { domains: v.domains.filter((x) => x.trim()) } })),
          )
        }
      >
        {(d, set, errors) => (
          <>
            {d.domains.map((x, i) => (
              <TextField
                key={i}
                label={i === 0 ? "Domain" : `Domain ${i + 1}`}
                placeholder="example.com"
                value={x}
                onChange={(e) => set({ domains: d.domains.map((y, j) => (j === i ? e.target.value : y)) })}
                error={errors[`domains.${i}`]}
              />
            ))}
            <button type="button" className="text-sm text-accent hover:underline" onClick={() => set({ domains: [...d.domains, ""] })}>
              + Add another domain
            </button>
          </>
        )}
      </FormDialog>

      <FormDialog
        open={dialog === "metadata"}
        onOpenChange={(o) => setDialog(o ? "metadata" : null)}
        title="Edit metadata"
        initial={{ pairs: metaRows.length ? metaRows.map(([k, v]) => ({ k, v })) : [{ k: "", v: "" }] }}
        wide
        onSave={(v) =>
          write.mutateAsync(async () =>
            check(
              await api.PUT("/dashboard/organizations/{id}/metadata", {
                ...params,
                body: { metadata: Object.fromEntries(v.pairs.filter((p) => p.k.trim()).map((p) => [p.k.trim(), p.v])) },
              }),
            ),
          )
        }
      >
        {(d, set, errors) => (
          <>
            {d.pairs.map((p, i) => (
              <div key={i} className="grid grid-cols-[1fr_1.5fr_auto] items-end gap-2">
                <TextField label={i === 0 ? "Key" : ""} value={p.k} onChange={(e) => set({ pairs: d.pairs.map((x, j) => (j === i ? { ...x, k: e.target.value } : x)) })} error={errors[`metadata.${p.k}`]} />
                <TextField label={i === 0 ? "Value" : ""} value={p.v} onChange={(e) => set({ pairs: d.pairs.map((x, j) => (j === i ? { ...x, v: e.target.value } : x)) })} />
                <button type="button" aria-label="Remove pair" className="mb-1.5 rounded-md p-1 text-muted hover:text-danger" onClick={() => set({ pairs: d.pairs.filter((_, j) => j !== i) })}>
                  <Trash2 size={15} strokeWidth={1.6} />
                </button>
              </div>
            ))}
            {errors.metadata && <p className="text-xs text-danger">{errors.metadata}</p>}
            {d.pairs.length < 10 && (
              <button type="button" className="text-sm text-accent hover:underline" onClick={() => set({ pairs: [...d.pairs, { k: "", v: "" }] })}>
                + Add metadata
              </button>
            )}
          </>
        )}
      </FormDialog>

      <ConfirmDialog
        open={!!deletingDomain}
        onOpenChange={(o) => !o && setDeletingDomain(null)}
        title={`Delete ${deletingDomain?.domain}`}
        consequence={`Deleting ${deletingDomain?.domain} will remove it from the organization's domain policy. This action is immediate and cannot be undone.`}
        confirmLabel="Delete domain"
        phrase="DELETE DOMAIN"
        onConfirm={async () => {
          await write.mutateAsync(async () =>
            check(
              await api.DELETE("/dashboard/organizations/{id}/domains/{domainId}", {
                params: { path: { id: org.id, domainId: deletingDomain!.id } },
                body: { confirm: "DELETE DOMAIN" },
              }),
            ),
          );
        }}
      />
      <ConfirmDialog
        open={dialog === "delete"}
        onOpenChange={(o) => setDialog(o ? "delete" : null)}
        title="Delete organization"
        consequence={`All data associated with the ${org.name} organization will be deleted. This action is immediate and cannot be undone.`}
        confirmLabel="Delete organization"
        phrase="DELETE ORGANIZATION"
        onConfirm={async () => {
          check(await api.DELETE("/dashboard/organizations/{id}", { ...params, body: { confirm: "DELETE ORGANIZATION" } }));
          await write.mutateAsync(async () => undefined);
          navigate(`/${envId}/organizations`);
        }}
      />
    </div>
  );
}
