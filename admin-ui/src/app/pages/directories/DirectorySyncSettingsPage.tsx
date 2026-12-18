import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Button, Card, FormDialog, StatusBadge, TextField } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, useEnvApi, useWrite } from "../../api";
import { PageHeader } from "../PageHeader";
import { mappingsBody, type MappingRow } from "./directory";

/** The query key the directory page's Attributes tab reads the same settings with. */
export const settingsKey = (realm: string) => ["directory-sync-settings", realm] as const;

const INACTIVE = [
  {
    v: "delete",
    label: "Delete",
    text: "A user the identity provider deactivates is deleted from the directory: the Directory Sync API no longer lists it and a later reactivation gives it a new directory user ID. WorkOS's default.",
  },
  {
    v: "keep",
    label: "Keep",
    text: "A user the identity provider deactivates stays in the directory with the state inactive. Okta directories excepted: Okta's deactivation deletes the user, as on WorkOS.",
  },
] as const;

/**
 * Authentication → Directory Sync (plan §8.1): the environment's settings, what happens to a user the
 * identity provider deactivates (D-3) and the custom attributes every directory maps (D-92).
 * Both apply to a directory user on the identity provider's next write of it (D-104).
 */
export function DirectorySyncSettingsPage() {
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const canEdit = !!perms.manage_identity_providers;
  const settings = useQuery({ queryKey: settingsKey(realm), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/directory-sync/settings")) });
  const [dialog, setDialog] = useState(false);
  const [rows, setRows] = useState<MappingRow[]>([]);
  const [error, setError] = useState<string | null>(null);
  const s = settings.data;
  const stored = JSON.stringify(s?.custom_attributes ?? []);
  const toRows = (json: string): MappingRow[] => (JSON.parse(json) as Array<{ name: string; path?: string | null }>).map((m) => ({ name: m.name, path: m.path ?? "" }));
  useEffect(() => setRows(toRows(stored)), [stored]);
  const put = useWrite(
    async (body: { inactive_users?: "delete" | "keep"; custom_attributes?: ReturnType<typeof mappingsBody> }) => check(await api.PUT("/dashboard/directory-sync/settings", { body })),
    { invalidate: [settingsKey(realm)], success: "Saved" },
  );
  const predefined = s?.predefined_custom_attributes ?? {};
  const dirty = JSON.stringify(mappingsBody(rows)) !== JSON.stringify(mappingsBody(toRows(stored)));
  const set = (i: number, r: Partial<MappingRow>) => setRows(rows.map((x, j) => (j === i ? { ...x, ...r } : x)));
  const inactive = INACTIVE.find((x) => x.v === s?.inactive_users);
  return (
    <>
      <PageHeader title="Directory Sync" description="How directories provision users into this environment's organizations. Each organization's directory is set up from its Features tab." />
      {settings.isError && <p role="alert">{settings.error.message}</p>}
      {s && (
        <div className="space-y-4">
          <Card
            title="Inactive users"
            badge={<StatusBadge tone="neutral">{inactive?.label ?? s.inactive_users}</StatusBadge>}
            description={inactive?.text}
            actions={
              <Can permission="manage_identity_providers">
                <Button size="sm" onClick={() => setDialog(true)} data-testid="manage-inactive-users">
                  Manage
                </Button>
              </Can>
            }
            rows={[["Organization membership", "Deactivated either way; the user's sessions in the organization end."]]}
          />
          <FormDialog
            open={dialog}
            onOpenChange={setDialog}
            title="Inactive users"
            initial={{ inactive_users: s.inactive_users }}
            onSave={(v) => put.mutateAsync({ inactive_users: v.inactive_users })}
          >
            {(x, setX) => (
              <div className="space-y-2" role="radiogroup">
                {INACTIVE.map((o) => (
                  <label key={o.v} className="flex cursor-pointer items-start gap-2.5 text-sm">
                    <input type="radio" name="inactive-users" className="mt-0.5 accent-accent" data-testid={`inactive-${o.v}`} checked={x.inactive_users === o.v} onChange={() => setX({ inactive_users: o.v })} />
                    <span>
                      <span className="font-medium">{o.label}</span>
                      <span className="block text-[13px] text-muted">{o.text}</span>
                    </span>
                  </label>
                ))}
              </div>
            )}
          </FormDialog>
          <Card
            title="Custom attributes"
            description={`The custom_attributes every directory user carries, each read from a SCIM path of the user's record. A predefined name (${Object.keys(predefined).join(", ") || "none"}) may leave the path blank for its default. A directory can override these on its Attributes tab.`}
            actions={
              <Can permission="manage_identity_providers">
                <Button size="sm" onClick={() => setRows([...rows, { name: "", path: "" }])} data-testid="add-mapping">
                  Add attribute
                </Button>
              </Can>
            }
          >
            <div className="space-y-3 px-5 pb-4">
              {rows.length === 0 && <p className="text-sm text-muted">No custom attributes are mapped.</p>}
              {rows.map((r, i) => (
                <div key={i} className="flex items-end gap-3" data-testid="mapping-row">
                  <TextField label="Name" value={r.name} disabled={!canEdit} onChange={(e) => set(i, { name: e.target.value })} className="w-48" data-testid="mapping-name" />
                  <TextField
                    label="SCIM path"
                    value={r.path}
                    disabled={!canEdit}
                    placeholder={predefined[r.name.trim()] ?? ""}
                    onChange={(e) => set(i, { path: e.target.value })}
                    className="min-w-0 flex-1"
                    data-testid="mapping-path"
                  />
                  {canEdit && (
                    <Button size="sm" variant="ghost" aria-label="Delete attribute" onClick={() => setRows(rows.filter((_, j) => j !== i))}>
                      Delete
                    </Button>
                  )}
                </div>
              ))}
              {error && (
                <p role="alert" className="text-sm text-danger">
                  {error}
                </p>
              )}
              {canEdit && (
                <div className="flex justify-end gap-2">
                  <Button disabled={!dirty || put.isPending} onClick={() => { setError(null); setRows(toRows(stored)); }}>
                    Discard
                  </Button>
                  <Button
                    variant="primary"
                    disabled={!dirty || put.isPending}
                    data-testid="save-mappings"
                    onClick={() => {
                      setError(null);
                      put.mutate({ custom_attributes: mappingsBody(rows) }, { onError: (e) => setError(e.message) });
                    }}
                  >
                    Save
                  </Button>
                </div>
              )}
            </div>
          </Card>
        </div>
      )}
    </>
  );
}
