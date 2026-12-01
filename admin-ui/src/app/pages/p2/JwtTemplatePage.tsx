import { useEffect, useState } from "react";
import { Link } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { Button, JsonViewer, TextField, useToast } from "../../../ui";
import { Can } from "../../permissions";
import { check, useEnvApi } from "../../api";
import { PageHeader } from "../PageHeader";

const SCHEMA: Record<string, string[]> = {
  user: ["id", "email", "first_name", "last_name", "email_verified", "profile_picture_url", "external_id", "metadata.*", "created_at"],
  organization: ["id", "name", "external_id", "metadata.*", "domains"],
  organization_membership: ["id", "status", "role.slug", "roles", "created_at"],
  application: ["client_id", "name"],
};

const EXAMPLE = `{
  "name": "{{ user.first_name || 'Someone' }}",
  "org_name": "{{ organization.name }}"
}`;

/** JWT template editor (P2, dashboard spec §6.4): code, schema, preview. */
export function JwtTemplatePage() {
  const { api, realm, envId } = useEnvApi();
  const toast = useToast();
  const saved = useQuery({ queryKey: ["jwt-template", realm], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/settings/jwt-template")) });
  const [draft, setDraft] = useState("");
  const [userId, setUserId] = useState("");
  const [preview, setPreview] = useState<{ user?: Record<string, unknown>; claims?: Record<string, unknown>; error?: string } | null>(null);
  // the saved template fills the editor once, before it can be edited, so a late load never
  // overwrites what was typed
  const [loaded, setLoaded] = useState(false);
  useEffect(() => {
    if (saved.data && !loaded) {
      setDraft(saved.data.template ?? "");
      setLoaded(true);
    }
  }, [saved.data, loaded]);
  const run = async () => {
    try {
      const r = check(await api.POST("/dashboard/settings/jwt-template/preview", { body: { template: draft || "{}", user_id: userId || undefined } }));
      setPreview({ user: r.user as Record<string, unknown>, claims: r.claims as Record<string, unknown> });
    } catch (e) {
      const fields = (e as { fields?: Record<string, string> }).fields;
      setPreview({ error: fields?.template ?? fields?.user_id ?? (e as Error).message });
    }
  };
  const save = async () => {
    try {
      check(await api.PUT("/dashboard/settings/jwt-template", { body: { template: draft } }));
      await saved.refetch();
      toast.show("JWT template saved");
    } catch (e) {
      const fields = (e as { fields?: Record<string, string> }).fields;
      toast.show(fields?.template ?? (e as Error).message, "danger");
    }
  };
  return (
    <>
      <PageHeader
        title="JWT template"
        description={
          <>
            Extra claims in the access tokens of this environment, merged after the token's own (they cannot be overwritten). Values may use{" "}
            <code className="rounded bg-subtle px-1">{"{{ user.first_name || 'Someone' }}"}</code>. <Link className="text-accent hover:underline" to={`/${envId}/authentication/features`}>Back to Features</Link>
          </>
        }
        actions={
          <Can permission="manage_realm">
            <Button onClick={() => setDraft(saved.data?.template ?? "")} disabled={draft === (saved.data?.template ?? "")}>
              Discard
            </Button>
            <Button variant="primary" onClick={() => void save()} disabled={draft === (saved.data?.template ?? "")} data-testid="save-jwt-template">
              Save
            </Button>
          </Can>
        }
      />
      <div className="grid grid-cols-[3fr_2fr] gap-4">
        <div className="space-y-3">
          <textarea
            data-testid="jwt-template-editor"
            disabled={!loaded}
            spellCheck={false}
            className="h-80 w-full rounded-md border border-line bg-well p-3 font-mono text-xs outline-none focus:border-accent"
            placeholder={EXAMPLE}
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
          />
          <div className="rounded-md border border-line p-3 text-xs">
            <div className="mb-1 font-semibold text-muted">Variables</div>
            {Object.entries(SCHEMA).map(([k, v]) => (
              <div key={k} className="font-mono">
                <span className="text-ink">{k}</span>
                <span className="text-muted">: {v.join(", ")}</span>
              </div>
            ))}
            <div className="mt-1 text-muted">Reserved claims: {saved.data?.reserved?.join(", ")}</div>
          </div>
        </div>
        <div className="space-y-3">
          <TextField label="Preview as user (ID; empty picks one)" value={userId} onChange={(e) => setUserId(e.target.value)} placeholder="user_…" />
          <Button onClick={() => void run()} data-testid="preview-jwt-template">
            Preview
          </Button>
          {preview?.error && <p className="text-sm text-danger" role="alert">{preview.error}</p>}
          {preview?.claims && (
            <>
              <p className="text-sm text-muted">You are previewing {String(preview.user?.email ?? "")}</p>
              <JsonViewer value={preview.claims} />
            </>
          )}
        </div>
      </div>
    </>
  );
}
