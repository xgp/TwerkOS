import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Button, Card, Checkbox, FieldGroup, FormDialog, StatusBadge, TextField, useToast } from "../../../ui";
import { Can } from "../../permissions";
import { check, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";

type Smtp = Schemas["Smtp"];
type Toggles = NonNullable<Schemas["EmailConfiguration"]["emails"]>;

const keys = {
  smtp: (realm: string) => ["emails-smtp", realm] as const,
  config: (realm: string) => ["emails-config", realm] as const,
};

/** The authentication emails and the event each one follows (dashboard spec §11). */
const EMAILS: Array<{ key: keyof Toggles; label: string; event: string }> = [
  { key: "magic_auth", label: "Magic Auth", event: "magic_auth.created" },
  { key: "invitation", label: "User invitation", event: "invitation.created" },
  { key: "email_verification", label: "Email verification", event: "email_verification.created" },
  { key: "password_reset", label: "Password reset", event: "password_reset.created" },
];

/** Emails → Providers (dashboard spec §11, implementation §8): SMTP only, and the test email. */
export function EmailProvidersPage() {
  const { api, realm } = useEnvApi();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [sending, setSending] = useState(false);
  const smtp = useQuery({ queryKey: keys.smtp(realm), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/emails/smtp")) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.smtp(realm)], success: "Saved" });
  const s = smtp.data;
  return (
    <>
      <PageHeader
        title="Providers"
        description="Get more control over deliverability, reputation, and volume by configuring your own email provider."
        actions={
          <Can permission="manage_realm">
            <Button
              disabled={!s?.configured || sending}
              data-testid="send-test-email"
              onClick={async () => {
                setSending(true);
                try {
                  const r = check(await api.POST("/dashboard/emails/test"));
                  toast.show(`Test email sent to ${r.sent_to}`);
                } catch (e) {
                  toast.show(e instanceof Error ? e.message : String(e), "danger");
                } finally {
                  setSending(false);
                }
              }}
            >
              Send test email
            </Button>
          </Can>
        }
      />
      {s && (
        <div className="space-y-4">
          <Card
            title="SMTP"
            badge={<StatusBadge tone={s.configured ? "success" : "neutral"}>{s.configured ? "Enabled" : "Not configured"}</StatusBadge>}
            description={
              s.configured
                ? "Every email of this environment is sent through this SMTP server."
                : "This environment has no SMTP server, so it sends no email. Configure one to send sign-in, invitation and reset emails."
            }
            actions={
              <Can permission="manage_realm">
                <Button size="sm" onClick={() => setEditing(true)} data-testid="configure-smtp">
                  {s.configured ? "Manage" : "Configure"}
                </Button>
              </Can>
            }
            rows={
              s.configured
                ? [
                    ["Host", `${s.host}:${s.port}`],
                    ["From", s.from_display_name ? `${s.from_display_name} <${s.from}>` : s.from],
                    ["Reply to", s.reply_to ?? <span className="text-muted">None</span>],
                    ["Authentication", s.auth ? `${s.user} (password set)` : <span className="text-muted">None</span>],
                    ["Encryption", s.ssl ? "SSL/TLS" : s.starttls ? "STARTTLS" : <span className="text-muted">None</span>],
                  ]
                : undefined
            }
          />
          <p className="text-[13px] text-muted">
            Amazon SES, Cloudflare, Mailgun, Postmark, Resend and SendGrid are not offered as API providers on this server. Each of them offers SMTP
            credentials, which work here.
          </p>
        </div>
      )}
      {s && (
        <FormDialog<Smtp>
          open={editing}
          onOpenChange={setEditing}
          title="SMTP"
          description="The server and the sender address of this environment's emails."
          initial={{
            host: s.host ?? "",
            port: s.port ?? 587,
            from: s.from ?? "",
            from_display_name: s.from_display_name ?? "",
            reply_to: s.reply_to ?? "",
            auth: s.auth ?? false,
            user: s.user ?? "",
            password: s.password ?? "",
            starttls: s.starttls ?? true,
            ssl: s.ssl ?? false,
          }}
          onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/emails/smtp", { body: v })))}
        >
          {(d, set, errors) => (
            <>
              <div className="grid grid-cols-[1fr_7rem] gap-3">
                <TextField label="Host" value={d.host} onChange={(e) => set({ ...d, host: e.target.value })} error={errors.host} autoFocus />
                <TextField label="Port" type="number" value={d.port} onChange={(e) => set({ ...d, port: Number(e.target.value) })} error={errors.port} />
              </div>
              <TextField label="From" hint="Default from address for any sent emails." value={d.from} onChange={(e) => set({ ...d, from: e.target.value })} error={errors.from} />
              <TextField label="From display name" value={d.from_display_name ?? ""} onChange={(e) => set({ ...d, from_display_name: e.target.value })} />
              <TextField label="Reply to" value={d.reply_to ?? ""} onChange={(e) => set({ ...d, reply_to: e.target.value })} error={errors.reply_to} />
              <FieldGroup title="Security">
                <Checkbox label="STARTTLS" checked={!!d.starttls} onChange={(on) => set({ ...d, starttls: on })} />
                <Checkbox label="SSL/TLS" checked={!!d.ssl} onChange={(on) => set({ ...d, ssl: on })} />
                <Checkbox label="Authentication" checked={!!d.auth} onChange={(on) => set({ ...d, auth: on })} />
              </FieldGroup>
              {d.auth && (
                <>
                  <TextField label="User" value={d.user ?? ""} onChange={(e) => set({ ...d, user: e.target.value })} error={errors.user} />
                  <TextField label="Password" type="password" value={d.password ?? ""} onChange={(e) => set({ ...d, password: e.target.value })} error={errors.password} />
                </>
              )}
            </>
          )}
        </FormDialog>
      )}
    </>
  );
}

/** Emails → Configuration (dashboard spec §11): which authentication emails this server sends. */
export function EmailConfigurationPage() {
  const { api, realm } = useEnvApi();
  const [editing, setEditing] = useState(false);
  const conf = useQuery({ queryKey: keys.config(realm), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/emails/configuration")) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.config(realm)], success: "Saved" });
  const t = conf.data?.emails;
  return (
    <>
      <PageHeader title="Configuration" description="Configure which emails this server sends to your users on your behalf." />
      {t && (
        <Card
          title="Authentication emails"
          description="Emails sent during sign-up, sign-in, invitations and password resets."
          actions={
            <Can permission="manage_realm">
              <Button size="sm" onClick={() => setEditing(true)} data-testid="manage-emails">
                Manage
              </Button>
            </Can>
          }
          rows={EMAILS.map((e) => [e.label, <StatusBadge key={e.key} tone={t[e.key] ? "success" : "neutral"}>{t[e.key] ? "Enabled" : "Disabled"}</StatusBadge>])}
        />
      )}
      {t && (
        <FormDialog<Toggles>
          open={editing}
          onOpenChange={setEditing}
          title="Authentication emails"
          description="Make sure that you deliver the disabled emails on your own via the corresponding events. The events are emitted either way."
          initial={t}
          onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/emails/configuration", { body: { emails: v } })))}
        >
          {(d, set) => (
            <div className="space-y-3">
              {EMAILS.map((e) => (
                <Checkbox
                  key={e.key}
                  testId={`email-${e.key}`}
                  label={e.label}
                  description={<span className="font-mono text-xs">{e.event}</span>}
                  checked={!!d[e.key]}
                  onChange={(on) => set({ ...d, [e.key]: on })}
                />
              ))}
            </div>
          )}
        </FormDialog>
      )}
    </>
  );
}
