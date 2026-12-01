import { useState } from "react";
import { Link } from "react-router";
import { useQuery } from "@tanstack/react-query";
import { Button, Card, Checkbox, CopyChip, FieldGroup, FormDialog, SelectField, StatusBadge, TextField } from "../../../ui";
import { Can } from "../../permissions";
import { check, useEnvApi, useWrite, type Schemas } from "../../api";
import { PageHeader } from "../PageHeader";
import { cx } from "../../../ui";

type Methods = Schemas["AuthenticationMethods"];
type Password = Methods["password"];
type Provider = Schemas["OAuthProvider"];

const keys = {
  methods: (realm: string) => ["auth-methods", realm] as const,
  providers: (realm: string) => ["auth-providers", realm] as const,
  features: (realm: string) => ["auth-features", realm] as const,
};

const enabledBadge = (on: boolean) => <StatusBadge tone={on ? "success" : "neutral"}>{on ? "Enabled" : "Disabled"}</StatusBadge>;

const COMPLEXITY = [
  { n: 1, label: "Very guessable", text: "Protection from throttled online attacks", tone: "text-danger" },
  { n: 2, label: "Somewhat guessable", text: "Protection from unthrottled online attacks", tone: "text-warning" },
  { n: 3, label: "Safely unguessable", text: "Moderate protection from offline slow-hash scenario", tone: "text-success" },
  { n: 4, label: "Very unguessable", text: "Strong protection from offline slow-hash scenario", tone: "text-success" },
];

function useMethods() {
  const { api, realm } = useEnvApi();
  return useQuery({ queryKey: keys.methods(realm), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/settings/methods")) });
}

/** Methods (dashboard spec §6.2): SSO, Email + Password with its policy, Passkeys, Magic Auth. */
export function MethodsPage() {
  const { api, realm } = useEnvApi();
  const methods = useMethods();
  const [dialog, setDialog] = useState<null | "password" | "passkeys" | "magic">(null);
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.methods(realm)], success: "Saved" });
  const m = methods.data;
  const pw = m?.password;
  return (
    <>
      <PageHeader title="Methods" description="How users can sign in to your applications." />
      {m && pw && (
        <div className="space-y-4">
          <Card
            title="Single Sign-On"
            badge={enabledBadge(true)}
            description="Allow users to sign in with SAML and OIDC identity providers like Entra ID, Okta, and Google Workspace. Connections are set up per organization."
          />
          <Card
            title="Email + Password"
            badge={enabledBadge(pw.enabled)}
            description="Users sign in with their email address and a password."
            actions={
              <Can permission="manage_realm">
                <Button size="sm" onClick={() => setDialog("password")} data-testid="manage-password">
                  Manage
                </Button>
              </Can>
            }
            rows={[
              ["Min. password length", `${pw.min_length} characters`],
              ["Min. password complexity", pw.min_complexity ? `${pw.min_complexity} "${COMPLEXITY[pw.min_complexity - 1]!.label}"` : "None"],
              ["Password rules", [pw.require_upper && "Uppercase", pw.require_lower && "Lowercase", pw.require_number && "Number", pw.require_symbol && "Special character"].filter(Boolean).join(", ") || "None"],
              ["Compromised passwords", pw.reject_breached ? "Reject breached passwords" : "Allowed"],
              ["Password history", pw.history_enabled ? `Reject the last ${pw.history_size} passwords` : "Don't reject previously used passwords"],
            ]}
          />
          <Card
            title="Passkeys"
            badge={enabledBadge(m.passkeys.enabled)}
            description="Users sign in with a passkey on their device. On this server a passkey is offered to users who have registered one."
            actions={
              <Can permission="manage_realm">
                <Button size="sm" onClick={() => setDialog("passkeys")} data-testid="manage-passkeys">
                  Manage
                </Button>
              </Can>
            }
            rows={[["Prompt existing users to add a passkey", m.passkeys.progressive_enrollment ? "On" : "Off"]]}
          />
          <Card
            title="Magic Auth"
            badge={enabledBadge(m.magic_auth.enabled)}
            description="Users can sign in with a unique six-digit code sent to their email address. Codes are valid for 10 minutes."
            actions={
              <Can permission="manage_realm">
                <Button size="sm" onClick={() => setDialog("magic")} data-testid="manage-magic-auth">
                  Manage
                </Button>
              </Can>
            }
          />
        </div>
      )}
      {pw && (
        <FormDialog<Password>
          open={dialog === "password"}
          onOpenChange={(o) => setDialog(o ? "password" : null)}
          title="Email + Password"
          initial={pw}
          wide
          onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/password", { body: v })))}
        >
          {(d, set, errors) => (
            <>
              <Checkbox testId="password-enabled" label="Enable Email + Password" checked={d.enabled} onChange={(x) => set({ ...d, enabled: x })} />
              <FieldGroup title="Password policy — rules enforced for passwords at sign-up, reset and when set by an admin">
                <div className="grid grid-cols-2 gap-2">
                  {(["strong", "custom"] as const).map((preset) => (
                    <button
                      key={preset}
                      type="button"
                      data-testid={`preset-${preset}`}
                      onClick={() => set({ ...d, preset })}
                      className={cx("rounded-md border p-2.5 text-left text-sm", d.preset === preset ? "border-accent bg-accent/10" : "border-line hover:bg-subtle")}
                    >
                      <span className="block font-medium">{preset === "strong" ? "Strong" : "Custom"}</span>
                      <span className="text-xs text-muted">{preset === "strong" ? "Recommended for most apps" : "Full control over every rule"}</span>
                    </button>
                  ))}
                </div>
                {d.preset === "strong" ? (
                  <p className="text-[13px] text-muted">Minimum length 10, reject a zxcvbn score below 3, reject breached passwords (haveibeenpwned).</p>
                ) : (
                  <div className="space-y-3">
                    <TextField label="Minimum length (characters)" type="number" min={1} max={72} value={d.min_length} onChange={(e) => set({ ...d, min_length: Number(e.target.value) })} error={errors.min_length} />
                    <Checkbox label="At least one uppercase letter" checked={d.require_upper} onChange={(x) => set({ ...d, require_upper: x })} />
                    <Checkbox label="At least one lowercase letter" checked={d.require_lower} onChange={(x) => set({ ...d, require_lower: x })} />
                    <Checkbox label="At least one number" checked={d.require_number} onChange={(x) => set({ ...d, require_number: x })} />
                    <Checkbox label="At least one special character" checked={d.require_symbol} onChange={(x) => set({ ...d, require_symbol: x })} />
                    <div className="space-y-1">
                      <span className="block text-sm font-medium">Minimum complexity</span>
                      <div className="flex gap-1.5">
                        {COMPLEXITY.map((c) => (
                          <button
                            key={c.n}
                            type="button"
                            data-testid={`complexity-${c.n}`}
                            onClick={() => set({ ...d, min_complexity: c.n })}
                            className={cx("h-8 w-10 rounded-md border text-sm", d.min_complexity === c.n ? "border-accent bg-accent/10" : "border-line hover:bg-subtle")}
                          >
                            {c.n}
                          </button>
                        ))}
                      </div>
                      {d.min_complexity > 0 && (
                        <p className="text-xs">
                          <span className={COMPLEXITY[d.min_complexity - 1]!.tone}>{COMPLEXITY[d.min_complexity - 1]!.label}</span>{" "}
                          <span className="text-muted">{COMPLEXITY[d.min_complexity - 1]!.text}</span>
                        </p>
                      )}
                    </div>
                    <Checkbox
                      testId="reject-breached"
                      label="Reject breached passwords, sourced by haveibeenpwned."
                      description="Only the first five characters of the password's SHA-1 hash leave this server. When the service is unreachable the password is accepted."
                      checked={d.reject_breached}
                      onChange={(x) => set({ ...d, reject_breached: x })}
                    />
                    <Checkbox label="Reject each user's previously used passwords" checked={d.history_enabled} onChange={(x) => set({ ...d, history_enabled: x })} />
                    {d.history_enabled && (
                      <TextField label="Passwords remembered" type="number" min={1} max={10} value={d.history_size} onChange={(e) => set({ ...d, history_size: Number(e.target.value) })} error={errors.history_size} />
                    )}
                  </div>
                )}
              </FieldGroup>
            </>
          )}
        </FormDialog>
      )}
      {m && (
        <FormDialog
          open={dialog === "passkeys"}
          onOpenChange={(o) => setDialog(o ? "passkeys" : null)}
          title="Passkeys"
          initial={m.passkeys}
          onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/passkeys", { body: v })))}
        >
          {(d, set) => (
            <>
              <Checkbox testId="passkeys-enabled" label="Enable passkeys" checked={d.enabled} onChange={(x) => set({ ...d, enabled: x })} />
              <Checkbox
                testId="passkeys-progressive"
                label="Prompt existing users to add a passkey"
                description="Ask users with a password to create a passkey on their next sign-in. The notice can be dismissed permanently or will show every 2 weeks."
                checked={d.progressive_enrollment}
                onChange={(x) => set({ ...d, progressive_enrollment: x })}
              />
            </>
          )}
        </FormDialog>
      )}
      {m && (
        <FormDialog
          open={dialog === "magic"}
          onOpenChange={(o) => setDialog(o ? "magic" : null)}
          title="Magic Auth"
          initial={m.magic_auth}
          onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/magic-auth", { body: v })))}
        >
          {(d, set) => <Checkbox testId="magic-enabled" label="Users can sign in with a unique six-digit code sent to their email address." checked={d.enabled} onChange={(x) => set({ enabled: x })} />}
        </FormDialog>
      )}
    </>
  );
}

/** Providers (dashboard spec §6.3). There are no shared demo credentials on this server. */
export function ProvidersPage() {
  const { api, realm } = useEnvApi();
  const [editing, setEditing] = useState<Provider | null>(null);
  const providers = useQuery({ queryKey: keys.providers(realm), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/providers")) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.providers(realm)], success: "Saved" });
  return (
    <>
      <PageHeader title="Providers" description="Allow users to sign in with an account from one of these providers." />
      <div className="overflow-hidden rounded-xl border border-line bg-surface">
        <ul className="divide-y divide-line">
          {(providers.data?.data ?? []).map((p) => (
            <li key={p.slug} className="flex items-center justify-between px-5 py-3" data-testid={`provider-${p.slug}`}>
              <span className="flex items-center gap-3">
                <span className="flex h-8 w-8 items-center justify-center rounded-md border border-line bg-well text-xs font-semibold">{p.name.slice(0, 2)}</span>
                <span className="font-medium">{p.name}</span>
                {enabledBadge(p.enabled)}
                {p.needs_migration && <StatusBadge tone="warning">Uses generic OIDC; saving migrates it</StatusBadge>}
              </span>
              <Can permission="manage_realm">
                <Button size="sm" onClick={() => setEditing(p)}>
                  {p.configured ? "Manage" : "Enable"}
                </Button>
              </Can>
            </li>
          ))}
        </ul>
      </div>
      {editing && (
        <FormDialog
          open
          onOpenChange={(o) => !o && setEditing(null)}
          title={editing.name}
          description="This server has no shared demo credentials; enter your app's credentials."
          initial={{
            enabled: editing.enabled || !editing.configured,
            client_id: editing.client_id ?? "",
            client_secret: editing.client_secret ?? "",
            scopes: editing.scopes.join(" "),
            return_tokens: editing.return_tokens,
            team_id: editing.team_id ?? "",
            key_id: editing.key_id ?? "",
            private_key: editing.client_secret ?? "",
          }}
          wide
          alwaysSavable={!editing.configured}
          onSave={(v) =>
            write.mutateAsync(async () =>
              check(
                await api.PUT("/dashboard/providers/{slug}", {
                  params: { path: { slug: editing.slug } },
                  body: {
                    enabled: v.enabled,
                    client_id: v.client_id,
                    client_secret: editing.slug === "apple" ? undefined : v.client_secret,
                    scopes: v.scopes.split(/[\s,]+/).filter(Boolean),
                    return_tokens: v.return_tokens,
                    ...(editing.slug === "apple" ? { team_id: v.team_id, key_id: v.key_id, private_key: v.private_key } : {}),
                  },
                }),
              ),
            )
          }
        >
          {(d, set, errors) => (
            <>
              <Checkbox label={`Enable ${editing.name}`} checked={d.enabled} onChange={(x) => set({ ...d, enabled: x })} />
              <div className="space-y-1">
                <span className="block text-sm font-medium">Redirect URI</span>
                <CopyChip value={editing.redirect_uri} label="Redirect URI" />
              </div>
              {editing.slug === "apple" ? (
                <>
                  <TextField label="Apple Team ID" value={d.team_id} onChange={(e) => set({ ...d, team_id: e.target.value })} error={errors.team_id} />
                  <TextField label="Apple Service ID" value={d.client_id} onChange={(e) => set({ ...d, client_id: e.target.value })} error={errors.client_id} />
                  <TextField label="Apple Key ID" value={d.key_id} onChange={(e) => set({ ...d, key_id: e.target.value })} error={errors.key_id} />
                  <label className="block space-y-1 text-sm">
                    <span className="font-medium">Apple Private Key</span>
                    <textarea
                      value={d.private_key}
                      onChange={(e) => set({ ...d, private_key: e.target.value })}
                      rows={4}
                      className="w-full rounded-md border border-line bg-well p-2 font-mono text-xs outline-none focus:border-accent"
                    />
                    {errors.private_key && <span className="text-xs text-danger">{errors.private_key}</span>}
                  </label>
                </>
              ) : (
                <>
                  <TextField label="Client ID" value={d.client_id} onChange={(e) => set({ ...d, client_id: e.target.value })} error={errors.client_id} />
                  <TextField label="Client Secret" type="password" value={d.client_secret} onChange={(e) => set({ ...d, client_secret: e.target.value })} error={errors.client_secret} hint="Write-only: a saved secret shows as ********." />
                  <TextField label="Scopes" value={d.scopes} onChange={(e) => set({ ...d, scopes: e.target.value })} hint="Separated by spaces." />
                  <Checkbox label={`Return ${editing.name} OAuth tokens`} checked={d.return_tokens} onChange={(x) => set({ ...d, return_tokens: x })} />
                </>
              )}
            </>
          )}
        </FormDialog>
      )}
    </>
  );
}

const MFA = [
  { v: "off", label: "Off", text: "MFA is disabled for all users. Users who already enrolled an authenticator app are still asked for a code on this server." },
  { v: "optional", label: "Optional", text: "Users may optionally enroll in MFA and enforcement is configured by their organization membership." },
  { v: "required", label: "Required", text: "All users must enroll in MFA and are challenged each time they sign in." },
] as const;

/** Features (dashboard spec §6.4): hosted UI, sign-up, invitations, MFA, localization. */
export function FeaturesPage() {
  const { api, realm } = useEnvApi();
  const [dialog, setDialog] = useState<null | "signup" | "invitations" | "mfa" | "localization" | "impersonation">(null);
  const f = useQuery({ queryKey: keys.features(realm), enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/settings/features")) });
  const write = useWrite(async (fn: () => Promise<unknown>) => fn(), { invalidate: [keys.features(realm)], success: "Saved" });
  const d = f.data;
  const manage = (k: NonNullable<typeof dialog>, id: string) => (
    <Can permission="manage_realm">
      <Button size="sm" onClick={() => setDialog(k)} data-testid={id}>
        Manage
      </Button>
    </Can>
  );
  return (
    <>
      <PageHeader title="Features" description="Sign-up, invitations, multi-factor authentication and languages." />
      {d && (
        <div className="space-y-4">
          <Card title="Hosted UI" badge={enabledBadge(true)} description="Sign-in pages are always hosted by this server. The headless API is available too." />
          <Card
            title="JWT template"
            description="Add claims to the access tokens of this environment from the user, organization, membership and application."
            actions={
              <Link to="../edit-jwt-template" relative="path" className="inline-flex h-7 items-center rounded-md border border-line bg-well px-2.5 text-xs font-medium hover:bg-subtle" data-testid="edit-jwt-template">
                Edit
              </Link>
            }
          />
          <Card title="Sign-up" badge={enabledBadge(d.signup.enabled)} description="Allow users to sign up for your app and create their own user accounts. With sign-up off, a valid invitation still allows registration." actions={manage("signup", "manage-signup")} />
          <Card title="Invitations" description="Default invitation expiry." rows={[["Expires after", `${d.invitations.expiry_days} days`]]} actions={manage("invitations", "manage-invitations")} />
          <Card title="Multi-factor auth" badge={<StatusBadge tone={d.mfa.mode === "off" ? "neutral" : "success"}>{MFA.find((x) => x.v === d.mfa.mode)?.label}</StatusBadge>} description="Requires an authenticator app that supports one-time passcodes. Does not apply to SSO users. A passkey counts as MFA." actions={manage("mfa", "manage-mfa")} />
          <Card
            title="Localization"
            badge={enabledBadge(d.localization.enabled)}
            description="Display the hosted sign-in pages and emails in the user's browser language. Languages without a translation fall back to English."
            rows={[["Fallback language", d.localization.fallback_locale]]}
            actions={manage("localization", "manage-localization")}
          />
          <Card
            title="User impersonation"
            badge={enabledBadge(!!d.impersonation?.enabled)}
            description="Allow team members in the dashboard to sign in as any user of your app: as the user, with their permissions; the reason is logged with the session; sessions last 60 minutes. Needs the default application's Initiate login URI."
            actions={manage("impersonation", "manage-impersonation")}
          />
          <FormDialog
            open={dialog === "impersonation"}
            onOpenChange={(o) => setDialog(o ? "impersonation" : null)}
            title="User impersonation"
            initial={{ enabled: !!d.impersonation?.enabled }}
            onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/impersonation", { body: v })))}
          >
            {(x, set) => <Checkbox testId="impersonation-enabled" label="Allow team members to sign in as any user of your app" checked={x.enabled} onChange={(v) => set({ enabled: v })} />}
          </FormDialog>
          <FormDialog open={dialog === "signup"} onOpenChange={(o) => setDialog(o ? "signup" : null)} title="Sign-up" initial={d.signup} onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/signup", { body: v })))}>
            {(x, set) => <Checkbox testId="signup-enabled" label="Allow users to sign up for your app and create their own user accounts." checked={x.enabled} onChange={(v) => set({ enabled: v })} />}
          </FormDialog>
          <FormDialog open={dialog === "invitations"} onOpenChange={(o) => setDialog(o ? "invitations" : null)} title="Invitations" initial={d.invitations} onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/invitations", { body: v })))}>
            {(x, set, errors) => <TextField label="Default invitation expiry (days)" type="number" min={1} max={30} value={x.expiry_days} onChange={(e) => set({ expiry_days: Number(e.target.value) })} error={errors.expiry_days} />}
          </FormDialog>
          <FormDialog open={dialog === "mfa"} onOpenChange={(o) => setDialog(o ? "mfa" : null)} title="Multi-factor auth" initial={d.mfa} onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/mfa", { body: v })))}>
            {(x, set) => (
              <div className="space-y-2" role="radiogroup">
                {MFA.map((o) => (
                  <label key={o.v} className="flex cursor-pointer items-start gap-2.5 text-sm">
                    <input type="radio" name="mfa" className="mt-0.5 accent-accent" data-testid={`mfa-${o.v}`} checked={x.mode === o.v} onChange={() => set({ mode: o.v })} />
                    <span>
                      <span className="font-medium">{o.label}</span>
                      <span className="block text-[13px] text-muted">{o.text}</span>
                    </span>
                  </label>
                ))}
              </div>
            )}
          </FormDialog>
          <FormDialog open={dialog === "localization"} onOpenChange={(o) => setDialog(o ? "localization" : null)} title="Localization" initial={{ enabled: d.localization.enabled, fallback_locale: d.localization.fallback_locale }} onSave={(v) => write.mutateAsync(async () => check(await api.PUT("/dashboard/settings/localization", { body: v })))}>
            {(x, set, errors) => (
              <>
                <Checkbox label="Automatically display the hosted UI and emails in the user's browser language." checked={x.enabled} onChange={(v) => set({ ...x, enabled: v })} />
                <SelectField label="Fallback language" hint="Used when the user's browser language can't be detected." value={x.fallback_locale} onChange={(e) => set({ ...x, fallback_locale: e.target.value })} options={d.localization.locales.map((l) => ({ value: l, label: l }))} error={errors.fallback_locale} />
              </>
            )}
          </FormDialog>
        </div>
      )}
    </>
  );
}
