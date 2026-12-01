import { useEffect, useState } from "react";
import { Dialog as RadixDialog } from "radix-ui";
import { Button, Checkbox, ConfirmDialog, TextField, useToast } from "../../../ui";
import { FormError } from "../../../ui";
import { check, formatDate, useEnvApi, useWrite } from "../../api";
import { orgKeys, type OrganizationDetail } from "./queries";

/**
 * Invite an IT contact (dashboard spec §4.9): pick the features, Next creates the setup link at once,
 * then email it or copy it. The link is shown only here, when it is created; Manage shows its expiry
 * and Revoke.
 */
export function ItContactDialog({ open, onOpenChange, org }: { open: boolean; onOpenChange: (o: boolean) => void; org: OrganizationDetail }) {
  const { api, realm } = useEnvApi();
  const toast = useToast();
  const [intents, setIntents] = useState<string[]>(["domain_verification", "sso"]);
  const [link, setLink] = useState<string | null>(null);
  const [email, setEmail] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [revoking, setRevoking] = useState(false);
  const refresh = useWrite(async () => undefined, { invalidate: [orgKeys.one(realm, org.id)] });
  const params = { params: { path: { id: org.id } } };
  const active = org.setup_link.state === "active";
  useEffect(() => {
    if (open) {
      setLink(null);
      setEmail("");
      setError(null);
    }
  }, [open]);

  async function next() {
    setError(null);
    try {
      const created = check(await api.POST("/dashboard/organizations/{id}/setup-link", { ...params, body: { intents: intents as Array<"sso" | "domain_verification"> } }));
      setLink(created.link ?? null);
      await refresh.mutateAsync(undefined);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function invite() {
    setError(null);
    try {
      check(await api.POST("/dashboard/organizations/{id}/setup-link/invite", { ...params, body: { email } }));
      toast.show(`Setup link sent to ${email}`);
      onOpenChange(false);
    } catch (e) {
      setError(e instanceof FormError ? (e.fields.email ?? e.message) : String(e));
    }
  }

  const step = link ? "share" : active ? "manage" : "features";
  return (
    <>
      <RadixDialog.Root open={open && !revoking} onOpenChange={onOpenChange}>
        <RadixDialog.Portal>
          <RadixDialog.Overlay className="fixed inset-0 z-40 bg-black/40" />
          <RadixDialog.Content className="fixed left-1/2 top-1/2 z-50 w-[30rem] max-w-[calc(100vw-2rem)] -translate-x-1/2 -translate-y-1/2 rounded-xl border border-line bg-surface p-5 shadow-2xl">
            <RadixDialog.Title className="text-base font-semibold">
              {step === "manage" ? "Setup link" : "Invite an IT contact"}
            </RadixDialog.Title>
            {step === "features" && (
              <>
                <RadixDialog.Description className="mt-1 text-sm text-muted">Choose the features the contact can set up.</RadixDialog.Description>
                <div className="mt-4 space-y-2.5">
                  {[
                    ["domain_verification", "Domain Verification"],
                    ["sso", "Single Sign-On"],
                  ].map(([v, label]) => (
                    <Checkbox
                      key={v}
                      testId={`intent-${v}`}
                      label={label}
                      checked={intents.includes(v!)}
                      onChange={(on) => setIntents(on ? [...intents, v!] : intents.filter((x) => x !== v))}
                    />
                  ))}
                </div>
              </>
            )}
            {step === "share" && (
              <>
                <RadixDialog.Description className="mt-1 text-sm text-muted">
                  Send an email to a contact to set up this organization. Alternatively, you can share a setup link with them directly.
                </RadixDialog.Description>
                <p className="mt-3 rounded-md border border-warning/40 bg-warning/10 p-2 text-sm text-warning">
                  Setup links are shown only once, when they are created. Revoke an existing link to invalidate it and create a new one.
                </p>
                <div className="mt-4 space-y-3">
                  <TextField label="IT contact email" placeholder="admin@example.com" value={email} onChange={(e) => setEmail(e.target.value)} />
                  <code className="block break-all rounded-md border border-line bg-subtle p-2 font-mono text-xs" data-testid="setup-link">
                    {link}
                  </code>
                </div>
              </>
            )}
            {step === "manage" && (
              <RadixDialog.Description className="mt-1 text-sm text-muted">
                This setup link will expire on {formatDate(org.setup_link.expires_at)}. It covers{" "}
                {org.setup_link.intents.map((i) => (i === "sso" ? "Single Sign-On" : "Domain Verification")).join(" and ")}. The link
                itself was shown when it was created.
              </RadixDialog.Description>
            )}
            {error && (
              <p role="alert" className="mt-3 text-sm text-danger">
                {error}
              </p>
            )}
            <div className="mt-5 flex justify-end gap-2">
              {step === "features" && (
                <>
                  <RadixDialog.Close asChild>
                    <Button>Cancel</Button>
                  </RadixDialog.Close>
                  <Button variant="primary" disabled={intents.length === 0} onClick={next} data-testid="setup-next">
                    Next
                  </Button>
                </>
              )}
              {step === "share" && (
                <>
                  <Button onClick={() => link && navigator.clipboard.writeText(link).then(() => toast.show("Setup link copied"))}>Copy setup link</Button>
                  <Button variant="primary" disabled={!email} onClick={invite} data-testid="setup-invite">
                    Invite
                  </Button>
                </>
              )}
              {step === "manage" && (
                <>
                  <Button variant="danger" onClick={() => setRevoking(true)} data-testid="setup-revoke">
                    Revoke
                  </Button>
                  <RadixDialog.Close asChild>
                    <Button variant="primary">Done</Button>
                  </RadixDialog.Close>
                </>
              )}
            </div>
          </RadixDialog.Content>
        </RadixDialog.Portal>
      </RadixDialog.Root>
      <ConfirmDialog
        open={revoking}
        onOpenChange={setRevoking}
        title="Revoke setup link"
        consequence="The setup link will no longer be accessible and any existing setup sessions will be revoked."
        confirmLabel="Revoke"
        onConfirm={async () => {
          check(await api.DELETE("/dashboard/organizations/{id}/setup-link", params));
          await refresh.mutateAsync(undefined);
          toast.show("Setup link revoked");
          onOpenChange(false);
        }}
      />
    </>
  );
}
