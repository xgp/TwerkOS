import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Button, FormDialog, MaskedSecret, SecretOnceDialog, SelectField, StatusBadge, Table, TextField, initials } from "../../../ui";
import { Can, usePermissions } from "../../permissions";
import { check, formatDate, formatDateTime, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";

type Key = Schemas["ApiKey"];

const CREATE_EXPIRY = [
  { value: "never", label: "Never" },
  { value: "1h", label: "In 1 hour" },
  { value: "24h", label: "In 24 hours" },
  { value: "3d", label: "In 3 days" },
  { value: "7d", label: "In 7 days" },
];
const EDIT_EXPIRY = [{ value: "immediately", label: "Immediately" }, { value: "current", label: "Current" }, ...CREATE_EXPIRY];

/** The API key table (dashboard spec §9), for the environment or one application. */
export function ApiKeysTable({ clientId }: { clientId?: string }) {
  const { api, realm } = useEnvApi();
  const perms = usePermissions();
  const [creating, setCreating] = useState(false);
  const [secret, setSecret] = useState<string | null>(null);
  const [editing, setEditing] = useState<Key | null>(null);
  const key = ["api-keys", realm, clientId ?? ""];
  const keys = useQuery({
    queryKey: key,
    enabled: !!realm,
    queryFn: async () => check(await api.GET("/dashboard/api-keys", { params: { query: { client_id: clientId } } })),
  });
  const apps = useQuery({ queryKey: ["applications", realm], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/applications", {})) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [["api-keys", realm]] });
  const appName = (id?: string | null) => apps.data?.data.find((a) => a.client_id === id)?.name ?? id ?? "—";
  return (
    <>
      <Table<Key>
        rows={keys.data?.data ?? []}
        loading={keys.isPending}
        rowKey={(k) => k.id}
        toolbar={
          <Can permission="manage_clients">
            <Button variant="primary" onClick={() => setCreating(true)} data-testid="create-api-key">
              Create API key
            </Button>
          </Can>
        }
        rowActions={(k) => [{ label: "Edit expiration", hidden: !perms.manage_clients || k.status === "expired", onSelect: () => setEditing(k) }]}
        empty="No API keys yet."
        columns={[
          { key: "name", header: "Name", render: (k) => <span className="font-medium">{k.name}</span> },
          { key: "key", header: "API key", render: (k) => <MaskedSecret prefix={k.masked.split("…")[0]!} last4={k.masked.split("…")[1] ?? ""} /> },
          {
            key: "by",
            header: "Created by",
            render: (k) =>
              k.created_by ? (
                <span className="flex items-center gap-2">
                  <span className="flex h-6 w-6 items-center justify-center rounded-full border border-line bg-subtle text-[10px] font-semibold">{initials(k.created_by.name)}</span>
                  {k.created_by.name}
                </span>
              ) : (
                <span className="text-muted">Creator unknown</span>
              ),
          },
          { key: "created", header: "Created", render: (k) => <span className="text-muted">{formatDate(k.created_at)}</span> },
          { key: "used", header: "Last used", render: (k) => <span className="text-muted">{k.last_used_at ? formatDateTime(k.last_used_at) : "Never"}</span> },
          ...(clientId ? [] : [{ key: "app", header: "Application", render: (k: Key) => <span className="text-muted">{appName(k.client_id)}</span> }]),
          {
            key: "exp",
            header: "Expiration",
            render: (k) => (k.status === "expired" ? <StatusBadge tone="danger">Expired</StatusBadge> : <span className="text-muted">{k.expires_at ? formatDateTime(k.expires_at) : "Never"}</span>),
          },
        ]}
      />
      <FormDialog
        open={creating}
        onOpenChange={setCreating}
        title="Create API key"
        initial={{ name: "", expires_in: "never", client_id: clientId ?? "" }}
        saveLabel="Create API key"
        onSave={async (v) => {
          const r = check(await api.POST("/dashboard/api-keys", { body: { name: v.name, expires_in: v.expires_in as "never", client_id: v.client_id || undefined } }));
          await write.mutateAsync(async () => undefined);
          setSecret(r.value);
        }}
      >
        {(d, set, errors) => (
          <>
            <TextField label="Name" value={d.name} onChange={(e) => set({ ...d, name: e.target.value })} error={errors.name} autoFocus />
            <SelectField label="Expiration" value={d.expires_in} onChange={(e) => set({ ...d, expires_in: e.target.value })} options={CREATE_EXPIRY} />
            {!clientId && (
              <SelectField
                label="Application"
                value={d.client_id}
                onChange={(e) => set({ ...d, client_id: e.target.value })}
                options={[{ value: "", label: "None" }, ...(apps.data?.data ?? []).map((a) => ({ value: a.client_id, label: a.name }))]}
              />
            )}
          </>
        )}
      </FormDialog>
      <SecretOnceDialog open={!!secret} onOpenChange={(o) => !o && setSecret(null)} title="Your API key" secret={secret ?? ""} />
      {editing && (
        <FormDialog
          open
          onOpenChange={(o) => !o && setEditing(null)}
          title="Edit secret key expiration"
          description={`Confirm the expiration for ${editing.name}. Once this key expires, you can no longer use it.`}
          initial={{ expires_in: "current" }}
          saveLabel="Confirm"
          onSave={(v) =>
            write.mutateAsync(async () =>
              check(await api.PUT("/dashboard/api-keys/{id}/expiration", { params: { path: { id: editing.id } }, body: { expires_in: v.expires_in as "never" } })),
            )
          }
        >
          {(d, set) => <SelectField label="Expiration" value={d.expires_in} onChange={(e) => set({ expires_in: e.target.value })} options={EDIT_EXPIRY} />}
        </FormDialog>
      )}
    </>
  );
}

export function ApiKeysPage() {
  return (
    <>
      <PageHeader title="API Keys" description="Secret keys for your servers. A key is shown once, when it is created: this server keeps only a hash." />
      <ApiKeysTable />
    </>
  );
}
