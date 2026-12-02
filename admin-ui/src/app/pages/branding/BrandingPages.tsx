import { useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { DropdownMenu } from "radix-ui";
import { ArrowLeft, Ellipsis } from "lucide-react";
import { Button, Card, ConfirmDialog, SelectField, StatusBadge, TextField, cx, useToast } from "../../../ui";
import { Can } from "../../permissions";
import { apiFor } from "../../../api/client";
import { useApp } from "../../context";
import { check, useEnvApi } from "../../api";
import { useEnvironments } from "../../queries";
import { PageHeader } from "../PageHeader";
import { DEFAULTS, PAGES, PagePreview, type Login, type PageId } from "./preview";

const FONTS = ["sans", "serif", "mono", "Inter", "Roboto", "Open Sans", "Lato", "Montserrat", "Poppins", "Source Sans 3", "Nunito", "Work Sans", "IBM Plex Sans", "DM Sans", "Manrope", "Merriweather", "Playfair Display"];
// the card's radius follows the controls' (the server accepts the same five values for both)
const RADII = [
  { v: "0px", card: "0px", label: "None" },
  { v: "4px", card: "8px", label: "Small" },
  { v: "8px", card: "12px", label: "Medium" },
  { v: "12px", card: "12px", label: "Large" },
  { v: "9999px", card: "12px", label: "Full" },
];
const COLORS: Array<[string, string]> = [
  ["pageBackground", "Page background"],
  ["buttonBackground", "Button background"],
  ["buttonText", "Button text"],
  ["links", "Links"],
];
const MORE_COLORS: Array<[string, string]> = [
  ["containerBackground", "Card background"],
  ["textColor", "Text"],
];
const EMAILS = [
  { v: "workos-invitation.ftl", label: "Invitation" },
  { v: "workos-code.ftl", label: "Magic Auth code" },
  { v: "workos-password-reset.ftl", label: "Password reset" },
];

function useBranding(realm: string) {
  const { api } = useEnvApi();
  return useQuery({ queryKey: ["branding", realm], enabled: !!realm, queryFn: async () => check(await api.GET("/dashboard/branding")) });
}

/** Branding (dashboard spec §10): the values, a preview, and the editor. */
export function BrandingPage() {
  const { realm, envId } = useEnvApi();
  const navigate = useNavigate();
  const branding = useBranding(realm);
  const [page, setPage] = useState<PageId>("sign-in");
  const [mode, setMode] = useState<"light" | "dark">("light");
  const b = branding.data;
  const login = (b?.login ?? {}) as Login;
  return (
    <>
      <PageHeader
        title="Branding"
        description="Customize the logos, colors, display name, and more across the sign-in pages, the Admin Portal, and emails."
        actions={
          <Can permission="manage_realm">
            <Button variant="primary" onClick={() => navigate(`/${envId}/branding/edit`)} data-testid="edit-branding">
              Edit branding
            </Button>
          </Can>
        }
      />
      {b && (
        <div className="grid grid-cols-[minmax(0,1fr)_22rem] gap-4">
          <div className="overflow-hidden rounded-xl border border-line">
            <div className="flex items-center gap-2 border-b border-line bg-surface px-3 py-2">
              <SelectField label="" aria-label="Page" value={page} onChange={(e) => setPage(e.target.value as PageId)} options={PAGES.map((p) => ({ value: p.id, label: p.label }))} />
              <ModeToggle mode={mode} setMode={setMode} />
            </div>
            <PagePreview login={login} page={page} mode={mode} displayName={b.display_name} />
          </div>
          <Card
            title="Values"
            compact
            badge={!b.theme_active ? <StatusBadge tone="warning">Sign-in theme not active</StatusBadge> : undefined}
            rows={[
              ["Display name", b.display_name],
              ["Appearance", String(login.appearance ?? "system")],
              ["Font", String(login.textFont ?? "sans")],
              ["Corner radius", RADII.find((r) => r.v === (login.borderRadius ?? "4px"))?.label ?? ""],
              ["Logo display", String(login.logoDisplay ?? "logo")],
              ...COLORS.map(([k, l]): [string, React.ReactNode] => [l, <Swatches key={k} light={String(login[k + "Light"] ?? DEFAULTS[k + "Light"])} dark={String(login[k + "Dark"] ?? DEFAULTS[k + "Dark"])} />]),
            ]}
          />
        </div>
      )}
    </>
  );
}

function Swatches({ light, dark }: { light: string; dark: string }) {
  return (
    <span className="flex flex-col gap-1 font-mono text-xs">
      <span className="flex items-center gap-2" title="Light">
        <span className="h-3.5 w-3.5 shrink-0 rounded border border-line" style={{ background: `#${light}` }} />#{light}
      </span>
      <span className="flex items-center gap-2" title="Dark">
        <span className="h-3.5 w-3.5 shrink-0 rounded border border-line" style={{ background: `#${dark}` }} />#{dark}
      </span>
    </span>
  );
}

function ModeToggle({ mode, setMode }: { mode: "light" | "dark"; setMode: (m: "light" | "dark") => void }) {
  return (
    <div className="ml-auto flex rounded-md border border-line p-0.5 text-xs" role="radiogroup" aria-label="Preview appearance">
      {(["light", "dark"] as const).map((m) => (
        <button key={m} type="button" data-testid={`preview-${m}`} onClick={() => setMode(m)} className={cx("rounded px-2.5 py-1 capitalize", mode === m ? "bg-subtle font-medium" : "text-muted")}>
          {m}
        </button>
      ))}
    </div>
  );
}

function readFile(f: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).split(",")[1] ?? "");
    r.onerror = () => reject(r.error);
    r.readAsDataURL(f);
  });
}

/** The full-screen editor (dashboard spec §10): Global styles, Page settings, Custom CSS; email preview. */
export function BrandingEditor() {
  const { api, realm, envId } = useEnvApi();
  const { oidc } = useApp();
  const envs = useEnvironments();
  const navigate = useNavigate();
  const toast = useToast();
  const qc = useQueryClient();
  const branding = useBranding(realm);
  const [draft, setDraft] = useState<Login>({});
  const [name, setName] = useState("");
  const [panel, setPanel] = useState<"global" | "page" | "css">("global");
  const [preview, setPreview] = useState<PageId | "email">("sign-in");
  const [emailTemplate, setEmailTemplate] = useState("workos-invitation.ftl");
  const [mode, setMode] = useState<"light" | "dark">("light");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);
  const [confirmReset, setConfirmReset] = useState(false);
  const [copyFrom, setCopyFrom] = useState<string | null>(null);
  const initial = useMemo(() => ({ login: (branding.data?.login ?? {}) as Login, name: branding.data?.display_name ?? "" }), [branding.data]);
  useEffect(() => {
    setDraft(initial.login);
    setName(initial.name);
  }, [initial]);
  const dirty = JSON.stringify(draft) !== JSON.stringify(initial.login) || name !== initial.name;
  const clean = (l: Login) => Object.fromEntries(Object.entries(l).filter(([, x]) => x !== undefined)) as Record<string, string | boolean>;
  const set = (k: string, v: string | boolean | undefined) => setDraft((d) => ({ ...d, [k]: v === "" ? undefined : v }));
  const v = (k: string) => (draft[k] ?? "") as string;

  const email = useQuery({
    queryKey: ["branding-email", realm, emailTemplate, JSON.stringify(draft)],
    enabled: !!realm && preview === "email",
    queryFn: async () => check(await api.POST("/dashboard/branding/preview/email", { body: { template: emailTemplate as "workos-invitation.ftl", draft: clean(draft) } })),
  });

  async function upload(kind: "logo" | "logo_icon" | "favicon", variant: "light" | "dark", field: string, file: File) {
    try {
      const r = check(await api.POST("/dashboard/branding/assets", { body: { kind, variant, content_type: file.type, data: await readFile(file) } }));
      set(field, r.url);
      setErrors((e) => ({ ...e, [field]: "" }));
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      setErrors((x) => ({ ...x, [field]: (e as { fields?: Record<string, string> }).fields?.file ?? msg }));
    }
  }

  async function save() {
    setSaving(true);
    setErrors({});
    try {
      check(await api.PUT("/dashboard/branding", { body: { display_name: name, login: clean(draft) } }));
      await qc.invalidateQueries({ queryKey: ["branding", realm] });
      toast.show("Branding saved");
    } catch (e) {
      const fields = (e as { fields?: Record<string, string> }).fields ?? {};
      setErrors(fields);
      const detail = Object.entries(fields).map(([k, m]) => `${k}: ${m}`).join("; ");
      toast.show(`${e instanceof Error ? e.message : "Could not save"}${detail ? ` (${detail})` : ""}`, "danger");
    } finally {
      setSaving(false);
    }
  }

  async function copy(fromRealm: string) {
    const r = check(await apiFor(oidc, fromRealm).GET("/dashboard/branding"));
    // images belong to the other environment's asset store: they are not copied
    const login = Object.fromEntries(Object.entries(r.login).filter(([k]) => !/^(logo|favicon|pageBackgroundImage)/.test(k)));
    setDraft({ ...draft, ...login });
    toast.show(`Copied from ${envs.data?.find((e) => e.realm === fromRealm)?.name ?? fromRealm}; images are not copied. Review and save.`);
  }

  const env = envs.data?.find((e) => e.id === envId);
  const emailHtml = (email.data?.html ?? "").replace(/cid:logoLight/g, `${location.origin}${String(draft.logoLight ?? "")}`);
  const colorField = (base: string, label: string) => (
    <div key={base} className="space-y-1">
      <span className="block text-[13px] font-medium">{label}</span>
      <div className="grid grid-cols-2 gap-2">
        {(["Light", "Dark"] as const).map((m) => {
          const k = base + m;
          const value = v(k);
          return (
            <label key={k} className="flex items-center gap-1.5 rounded-md border border-line bg-well px-2 py-1">
              <input type="color" aria-label={`${label} (${m.toLowerCase()})`} value={`#${value || DEFAULTS[k]}`} onChange={(e) => set(k, e.target.value.slice(1))} className="h-5 w-5 shrink-0 cursor-pointer border-0 bg-transparent p-0" />
              <input
                aria-label={`${label} hex (${m.toLowerCase()})`}
                data-testid={`color-${k}`}
                value={value}
                placeholder={DEFAULTS[k]}
                onChange={(e) => set(k, e.target.value.replace(/^#/, ""))}
                className="w-full bg-transparent font-mono text-xs outline-none"
              />
            </label>
          );
        })}
      </div>
      {(errors[base + "Light"] || errors[base + "Dark"]) && <p className="text-xs text-danger">{errors[base + "Light"] || errors[base + "Dark"]}</p>}
    </div>
  );
  const assetField = (kind: "logo" | "logo_icon" | "favicon", base: string, label: string, hint: string) => (
    <div key={base} className="space-y-1">
      <span className="block text-[13px] font-medium">{label}</span>
      <div className="grid grid-cols-2 gap-2">
        {(["light", "dark"] as const).map((m) => {
          const k = base + (m === "light" ? "Light" : "Dark");
          return (
            <div key={k} className="space-y-1 rounded-md border border-dashed border-line p-2 text-center text-xs">
              {draft[k] ? <img src={String(draft[k])} alt="" className="mx-auto max-h-10" /> : <span className="text-muted">{m}</span>}
              <input type="file" aria-label={`${label} (${m})`} data-testid={`upload-${k}`} accept={kind === "favicon" ? "image/*,.ico" : "image/png,image/jpeg,image/svg+xml"} className="block w-full text-[11px]" onChange={(e) => e.target.files?.[0] && void upload(kind, m, k, e.target.files[0])} />
              {draft[k] && (
                <button type="button" className="text-muted hover:text-ink" onClick={() => set(k, undefined)}>
                  Remove
                </button>
              )}
              {errors[k] && <p className="text-danger">{errors[k]}</p>}
            </div>
          );
        })}
      </div>
      <p className="text-[11px] text-muted">{hint}</p>
    </div>
  );

  // the form starts from the saved branding: an edit made before it loads would be overwritten
  if (!branding.data)
    return (
      <div className="fixed inset-0 z-40 flex items-center justify-center bg-canvas text-sm text-muted">
        {branding.isError ? branding.error.message : "Loading…"}
      </div>
    );

  return (
    <div className="fixed inset-0 z-40 flex flex-col bg-canvas" data-testid="branding-editor">
      <header className="flex h-12 items-center gap-3 border-b border-line bg-chrome px-3">
        <Button variant="ghost" size="sm" onClick={() => navigate(`/${envId}/branding`)} aria-label="Back">
          <ArrowLeft size={15} />
        </Button>
        <span className="text-sm font-medium">{env?.name}</span>
        <span className="text-sm text-muted">Branding</span>
        <div className="ml-auto flex items-center gap-2">
          <DropdownMenu.Root>
            <DropdownMenu.Trigger aria-label="More" data-testid="branding-menu" className="rounded-md p-1.5 text-muted hover:bg-subtle">
              <Ellipsis size={16} />
            </DropdownMenu.Trigger>
            <DropdownMenu.Portal>
              <DropdownMenu.Content align="end" sideOffset={4} className="z-50 min-w-52 rounded-xl border border-line bg-surface p-1.5 shadow-xl">
                <DropdownMenu.Sub>
                  <DropdownMenu.SubTrigger className="rounded-md px-2 py-1.5 text-sm outline-none data-[highlighted]:bg-subtle">Copy from environment</DropdownMenu.SubTrigger>
                  <DropdownMenu.Portal>
                    <DropdownMenu.SubContent className="z-50 min-w-44 rounded-xl border border-line bg-surface p-1.5 shadow-xl">
                      {(envs.data ?? []).filter((e) => e.realm !== realm).map((e) => (
                        <DropdownMenu.Item key={e.id} onSelect={() => setCopyFrom(e.realm)} className="rounded-md px-2 py-1.5 text-sm outline-none data-[highlighted]:bg-subtle">
                          {e.name}
                        </DropdownMenu.Item>
                      ))}
                    </DropdownMenu.SubContent>
                  </DropdownMenu.Portal>
                </DropdownMenu.Sub>
                <DropdownMenu.Item onSelect={() => setConfirmReset(true)} className="rounded-md px-2 py-1.5 text-sm text-danger outline-none data-[highlighted]:bg-subtle">
                  Reset to defaults
                </DropdownMenu.Item>
              </DropdownMenu.Content>
            </DropdownMenu.Portal>
          </DropdownMenu.Root>
          <Button size="sm" disabled={!dirty} onClick={() => { setDraft(initial.login); setName(initial.name); }}>
            Undo all
          </Button>
          <Button size="sm" variant="primary" disabled={!dirty || saving} onClick={save} data-testid="save-branding">
            {saving ? "Saving…" : "Save changes"}
          </Button>
        </div>
      </header>
      <div className="grid min-h-0 flex-1 grid-cols-[1fr_22rem]">
        <div className="flex min-h-0 flex-col">
          <div className="flex items-center gap-2 border-b border-line bg-surface px-3 py-2">
            <div className="flex flex-wrap gap-1 text-xs" role="tablist" aria-label="Preview">
              {[...PAGES, { id: "email" as const, label: "Email" }].map((p) => (
                <button key={p.id} type="button" role="tab" aria-selected={preview === p.id} data-testid={`preview-page-${p.id}`} onClick={() => setPreview(p.id)} className={cx("rounded-md px-2.5 py-1", preview === p.id ? "bg-subtle font-medium" : "text-muted hover:text-ink")}>
                  {p.label}
                </button>
              ))}
            </div>
            {preview === "email" ? (
              <select aria-label="Email" value={emailTemplate} onChange={(e) => setEmailTemplate(e.target.value)} className="ml-auto h-7 rounded-md border border-line bg-well px-2 text-xs">
                {EMAILS.map((e) => (
                  <option key={e.v} value={e.v}>
                    {e.label}
                  </option>
                ))}
              </select>
            ) : (
              <ModeToggle mode={mode} setMode={setMode} />
            )}
          </div>
          <div className="min-h-0 flex-1 overflow-auto">
            {preview === "email" ? (
              email.data ? (
                <div className="p-4">
                  <p className="mb-2 text-sm">
                    <span className="text-muted">Subject:</span> {email.data.subject}
                  </p>
                  <iframe title="Email preview" data-testid="email-preview" srcDoc={emailHtml} sandbox="" className="h-[40rem] w-full rounded-md border border-line bg-white" />
                </div>
              ) : (
                <p className="p-4 text-sm text-muted">{email.isError ? email.error.message : "Rendering…"}</p>
              )
            ) : (
              <PagePreview login={draft} page={preview} mode={mode} displayName={name} />
            )}
          </div>
        </div>
        <aside className="min-h-0 overflow-y-auto border-l border-line bg-surface">
          <div className="flex gap-4 border-b border-line px-4 pt-3 text-sm" role="tablist">
            {([
              ["global", "Global styles"],
              ["page", "Page settings"],
              ["css", "Custom CSS"],
            ] as const).map(([k, l]) => (
              <button key={k} type="button" role="tab" aria-selected={panel === k} onClick={() => setPanel(k)} className={cx("-mb-px border-b-2 pb-2", panel === k ? "border-ink font-medium" : "border-transparent text-muted")}>
                {l}
              </button>
            ))}
          </div>
          <div className="space-y-5 p-4">
            {panel === "global" && (
              <>
                <TextField label="Display name" hint="Used in emails, invitation pages and the Admin Portal." value={name} onChange={(e) => setName(e.target.value)} error={errors.display_name} data-testid="display-name" />
                <SelectField label="Preferred appearance" hint="System appearance will be used when available." value={v("appearance") || "system"} onChange={(e) => set("appearance", e.target.value)} options={[{ value: "system", label: "System" }, { value: "light", label: "Light" }, { value: "dark", label: "Dark" }]} />
                <SelectField label="Font family" value={v("textFont") || "sans"} onChange={(e) => { set("textFont", e.target.value); set("titleFont", e.target.value); }} options={FONTS.map((f) => ({ value: f, label: f === "sans" ? "System sans-serif" : f === "serif" ? "System serif" : f === "mono" ? "Monospace" : f }))} />
                <div className="space-y-1">
                  <span className="block text-[13px] font-medium">Corner radius</span>
                  <div className="flex gap-1">
                    {RADII.map((r) => (
                      <button key={r.v} type="button" data-testid={`radius-${r.label.toLowerCase()}`} onClick={() => { set("borderRadius", r.v); set("containerBorderRadius", r.card); }} className={cx("flex-1 rounded-md border px-1 py-1 text-xs", (v("borderRadius") || "4px") === r.v ? "border-accent bg-accent/10" : "border-line")}>
                        {r.label}
                      </button>
                    ))}
                  </div>
                </div>
                <SelectField label="Logo display" value={v("logoDisplay") || "logo"} onChange={(e) => set("logoDisplay", e.target.value)} options={[{ value: "icon", label: "Logo icon" }, { value: "logo", label: "Logo" }, { value: "none", label: "None" }]} />
                {assetField("logo", "logo", "Logo", "At least 160 px high, under 400 KB; PNG, JPEG or SVG.")}
                {assetField("logo_icon", "logoIcon", "Logo icon", "Square (1:1), at least 160 px high, under 400 KB.")}
                {assetField("favicon", "favicon", "Favicon", "At least 32×32, under 100 KB.")}
                {COLORS.map(([k, l]) => colorField(k, l))}
                <details>
                  <summary className="cursor-pointer text-[13px] text-muted">More colours</summary>
                  <div className="mt-3 space-y-4">{MORE_COLORS.map(([k, l]) => colorField(k, l))}</div>
                </details>
              </>
            )}
            {panel === "page" && (
              <>
                <TextField label="Terms of Service URL" value={v("termsUrl")} onChange={(e) => set("termsUrl", e.target.value)} error={errors.termsUrl} />
                <TextField label="Privacy Policy URL" value={v("privacyUrl")} onChange={(e) => set("privacyUrl", e.target.value)} error={errors.privacyUrl} />
                <p className="text-xs text-muted">The Split layout and the last-used sign-in badge are not available yet on this server.</p>
              </>
            )}
            {panel === "css" && (
              <label className="block space-y-1.5 text-sm">
                <span className="font-medium">Custom CSS</span>
                <span className="block text-xs text-muted">
                  Elements carry a data-element attribute: background, header, card, logo, primary-button, secondary-button, text-field, label. For example
                  <code className="mx-1 rounded bg-subtle px-1">[data-element="card"] {"{ box-shadow: none }"}</code>
                </span>
                <textarea rows={14} value={v("customCss")} onChange={(e) => set("customCss", e.target.value)} className="w-full rounded-md border border-line bg-well p-2 font-mono text-xs outline-none focus:border-accent" data-testid="custom-css" />
                {errors.customCss && <span className="text-xs text-danger">{errors.customCss}</span>}
              </label>
            )}
          </div>
        </aside>
      </div>
      <ConfirmDialog
        open={confirmReset}
        onOpenChange={setConfirmReset}
        title="Reset to defaults"
        consequence="The sign-in pages, emails and the Admin Portal go back to the default look. Uploaded images stay in the asset store."
        confirmLabel="Reset"
        onConfirm={async () => {
          check(await api.DELETE("/dashboard/branding"));
          await qc.invalidateQueries({ queryKey: ["branding", realm] });
          toast.show("Branding reset");
        }}
      />
      <ConfirmDialog
        open={!!copyFrom}
        onOpenChange={(o) => !o && setCopyFrom(null)}
        destructive={false}
        title="Copy branding"
        consequence={`Replace the colours, fonts and page settings in the editor with those of ${envs.data?.find((e) => e.realm === copyFrom)?.name ?? copyFrom}? Nothing is saved until you save.`}
        confirmLabel="Copy"
        onConfirm={() => copy(copyFrom!)}
      />
    </div>
  );
}
