import type { CSSProperties, ReactNode } from "react";

/** The branding fields (Auth.it's names) the editor works on. */
export type Login = Record<string, string | boolean | undefined>;

/** The theme's defaults (login-theme/src/login/theme.tsx), so the mock matches an unbranded page. */
export const DEFAULTS: Record<string, string> = {
  pageBackgroundLight: "f2f2f2",
  containerBackgroundLight: "ffffff",
  textColorLight: "3c474e",
  buttonBackgroundLight: "0284c7",
  buttonTextLight: "ffffff",
  linksLight: "3fa1e3",
  pageBackgroundDark: "1a1a1a",
  containerBackgroundDark: "333333",
  textColorDark: "f2f2f2",
  buttonBackgroundDark: "444444",
  buttonTextDark: "ffffff",
  linksDark: "3fa1e3",
  borderRadius: "4px",
  containerBorderRadius: "8px",
  titleFont: "sans",
  textFont: "sans",
  appearance: "system",
  logoDisplay: "logo",
};

export const PAGES = [
  { id: "sign-in", label: "Sign-in" },
  { id: "sign-up", label: "Sign-up" },
  { id: "magic", label: "Magic code" },
  { id: "reset", label: "Password reset" },
  { id: "invitation", label: "Accept invitation" },
] as const;
export type PageId = (typeof PAGES)[number]["id"];

const FAMILIES: Record<string, string> = { sans: "ui-sans-serif, system-ui, sans-serif", serif: "ui-serif, Georgia, serif", mono: "ui-monospace, monospace" };
const family = (f: string) => (FAMILIES[f] ?? `"${f}", ui-sans-serif, system-ui, sans-serif`);

/**
 * A mock of the sign-in theme's pages, built from the same fields (as Auth.it's editor did): what
 * the real pages look like, without Keycloak. The real pages load Google Fonts; this preview, inside
 * the admin UI's CSP, shows the fallback family.
 */
export function PagePreview({ login, page, mode, displayName }: { login: Login; page: PageId; mode: "light" | "dark"; displayName: string }) {
  const v = (k: string) => String(login[k] ?? DEFAULTS[k] ?? "");
  const c = (base: string) => `#${v(base + (mode === "light" ? "Light" : "Dark"))}`;
  const radius = v("borderRadius");
  const logo = (mode === "light" ? login.logoLight : login.logoDark) as string | undefined;
  const icon = (mode === "light" ? login.logoIconLight : login.logoIconDark) as string | undefined;
  const display = v("logoDisplay");
  const pageStyle: CSSProperties = { background: c("pageBackground"), color: c("textColor"), fontFamily: family(v("textFont")) };
  const card: CSSProperties = { background: c("containerBackground"), borderRadius: v("containerBorderRadius") };
  const button: CSSProperties = { background: c("buttonBackground"), color: c("buttonText"), borderRadius: radius };
  const input: CSSProperties = { borderRadius: radius, border: `1px solid ${c("textColor")}55`, background: "transparent", color: c("textColor") };
  const link: CSSProperties = { color: c("links") };
  const field = (label: string, value = "") => (
    <label className="block space-y-1 text-left text-[13px]" data-element="label">
      <span className="font-semibold">{label}</span>
      <span className="block h-9 px-3 py-2 text-[13px] opacity-70" style={input} data-element="text-field">
        {value}
      </span>
    </label>
  );
  const primary = (text: string) => (
    <span className="block w-full py-2.5 text-center text-[13px] font-medium" style={button} data-element="primary-button">
      {text}
    </span>
  );
  const title = (text: string) => (
    <h2 className="text-center text-xl font-semibold" style={{ fontFamily: family(v("titleFont")) }} data-element="header">
      {text}
    </h2>
  );
  const bodies: Record<PageId, ReactNode> = {
    "sign-in": (
      <>
        {title(`Sign in to ${displayName}`)}
        {field("Email", "jane@example.com")}
        {primary("Continue")}
        {login.signupEnabled !== false && (
          <p className="text-center text-[13px]">
            New user? <span style={link}>Sign up</span>
          </p>
        )}
      </>
    ),
    "sign-up": (
      <>
        {title("Create your account")}
        {field("Email")}
        {field("First name")}
        {field("Last name")}
        {primary("Sign up")}
        <p className="text-center text-[13px]">
          <span style={link}>Back to sign in</span>
        </p>
      </>
    ),
    magic: (
      <>
        {title("Enter access code")}
        <p className="text-center text-[13px] opacity-80">We sent a six-digit code to jane@example.com.</p>
        {field("One-time code")}
        {primary("Submit")}
        <p className="text-center text-[13px]">
          <span style={link}>Resend</span>
        </p>
      </>
    ),
    reset: (
      <>
        {title("Forgot your password?")}
        {field("Email", "jane@example.com")}
        {primary("Submit")}
        <p className="text-center text-[13px]">
          <span style={link}>Back to sign in</span>
        </p>
      </>
    ),
    invitation: (
      <>
        {title("Join Acme")}
        <p className="text-center text-[13px] opacity-80">You have been invited to join Acme on {displayName}.</p>
        {primary("Accept invitation")}
      </>
    ),
  };
  return (
    <div className="flex h-full min-h-[34rem] items-center justify-center p-8" style={pageStyle} data-testid="page-preview" data-element="background">
      <div className="w-full max-w-sm space-y-5 p-10 shadow-sm" style={card} data-element="card">
        {display === "logo" && logo && <img src={logo} alt="" className="mx-auto max-h-12 max-w-[60%]" data-testid="preview-logo" />}
        {display === "icon" && (icon || logo) && <img src={(icon || logo)!} alt="" className="mx-auto h-10 w-10 object-contain" />}
        {bodies[page]}
        {(login.termsUrl || login.privacyUrl) && (
          <p className="flex justify-center gap-3 text-[11px]">
            {login.termsUrl && <span style={link}>Terms of Service</span>}
            {login.privacyUrl && <span style={link}>Privacy Policy</span>}
          </p>
        )}
      </div>
    </div>
  );
}
