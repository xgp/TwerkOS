import { readFileSync } from "node:fs";
import { expect, test, type BrowserContext, type Page } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";
// @ts-expect-error the stack's plain-JS admin helper (local stack only)
import { kc } from "../../stack/setup/kc.mjs";

// env-c serves plain HTTP on localhost, where Chrome allows WebAuthn without a trusted certificate.
const stack = JSON.parse(readFileSync(new URL("../../local/stack.json", import.meta.url), "utf8"));
const ENV = stack.envs["env-c"] as { origin: string; clientId: string; apiKey: string };
const CB = "http://localhost:3999/callback"; // a registered redirect URI nothing listens on
const PASSWORD = "Pw-for-the-e2e-user-42!";
const D = "/admin/realms/env-c/workos/dashboard";

async function wos(method: string, path: string, body?: unknown) {
  const r = await fetch(`${ENV.origin}${path}`, {
    method,
    headers: { authorization: `Bearer ${ENV.apiKey}`, "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!r.ok) throw new Error(`${method} ${path} -> ${r.status} ${await r.text()}`);
  return r.json();
}

async function newUser(prefix: string, domain = "example.com") {
  const email = `${prefix}-${Date.now().toString(36)}@${domain}`;
  await wos("POST", "/user_management/users", { email, password: PASSWORD, email_verified: true });
  return email;
}

const authorizeUrl = (extra = "") =>
  `${ENV.origin}/user_management/authorize?client_id=${ENV.clientId}&redirect_uri=${encodeURIComponent(CB)}&response_type=code&provider=authkit&state=e2e${extra}`;

/** Opens the hosted sign-in in a fresh context; resolves with the callback URL once reached. */
async function hosted(ctx: BrowserContext, steps: (p: Page) => Promise<void>, extra = "") {
  const page = await ctx.newPage();
  let landed: URL | undefined;
  await page.route(`${CB}**`, (route) => {
    landed = new URL(route.request().url());
    return route.fulfill({ status: 200, body: "landed" });
  });
  await page.goto(authorizeUrl(extra));
  await steps(page);
  for (let i = 0; i < 100 && !landed; i++) await page.waitForTimeout(100);
  if (!landed) console.log(`no callback; at ${page.url()}: ${(await page.innerText("body").catch(() => "")).replace(/\s+/g, " ").slice(0, 300)}`);
  return { page, landed };
}

async function emailStep(p: Page, email: string) {
  await p.waitForSelector("#username");
  await p.fill("#username", email);
  await p.click("#kc-login");
}

async function setting(page: Page, base: string, path: string, open: string, change: (d: ReturnType<Page["getByRole"]>) => Promise<void>) {
  await page.goto(`${base}/${path}`);
  await page.getByTestId(open).click();
  const dialog = page.getByRole("dialog");
  await change(dialog);
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(dialog).toHaveCount(0);
}

test.describe.configure({ mode: "serial" });

test("authentication: methods toggled in the admin UI change the hosted sign-in", async ({ page, browser }) => {
  test.setTimeout(240_000);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-c");
  const email = await newUser("methods");
  try {
    // Magic Auth off: after the email step the password form, and no emailed-code alternative
    await setting(page, base, "authentication/methods", "manage-magic-auth", (d) => d.getByTestId("magic-enabled").uncheck());
    await expect(page.locator("section").filter({ hasText: "Magic Auth" })).toContainText("Disabled");
    let ctx = await browser.newContext();
    let r = await hosted(ctx, async (p) => {
      await emailStep(p, email);
      await p.waitForSelector("#password");
      expect(await p.locator("#try-another-way").count()).toBe(0); // the password is the only method left (no passkey yet)
      await p.fill("#password", PASSWORD);
      await p.click("#kc-login");
    });
    expect(r.landed?.searchParams.get("code")).toBeTruthy();
    await ctx.close();

    // Magic Auth on, password off: after the email step the emailed code
    await setting(page, base, "authentication/methods", "manage-magic-auth", (d) => d.getByTestId("magic-enabled").check());
    await setting(page, base, "authentication/methods", "manage-password", (d) => d.getByTestId("password-enabled").uncheck());
    ctx = await browser.newContext();
    r = await hosted(ctx, async (p) => {
      await emailStep(p, email);
      await expect(p.locator("body")).toContainText(/access code|code/i);
      expect(await p.locator("#password").count()).toBe(0);
    });
    await ctx.close();
  } finally {
    await kc("PUT", `${D}/settings/password`, { enabled: true, preset: "custom", min_length: 10, require_upper: false, require_lower: false, require_number: false, require_symbol: false, min_complexity: 0, reject_breached: false, history_enabled: false, history_size: 5 });
    await kc("PUT", `${D}/settings/magic-auth`, { enabled: true });
  }
  await page.goto(`${base}/authentication/methods`);
  await page.screenshot({ path: "test-results/step6-methods.png", fullPage: true });
});

test("authentication: passkey prompt, a passkey sign-in, and MFA Required (a passkey counts)", async ({ page, browser }) => {
  test.setTimeout(240_000);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-c");
  const email = await newUser("passkey");
  await setting(page, base, "authentication/methods", "manage-passkeys", async (d) => {
    await d.getByTestId("passkeys-enabled").check();
    await d.getByTestId("passkeys-progressive").check();
  });
  try {
    const ctx = await browser.newContext();
    const tab = await ctx.newPage();
    const cdp = await ctx.newCDPSession(tab);
    await cdp.send("WebAuthn.enable");
    await cdp.send("WebAuthn.addVirtualAuthenticator", {
      options: { protocol: "ctap2", transport: "internal", hasResidentKey: true, hasUserVerification: true, isUserVerified: true, automaticPresenceSimulation: true },
    });
    ctx.on("page", (p) => p.on("dialog", (d) => d.accept("e2e passkey")));
    tab.on("dialog", (d) => d.accept("e2e passkey"));
    // 1. password sign-in; the prompt offers a passkey; Add passkey registers it
    let landed: URL | undefined;
    await tab.route(`${CB}**`, (route) => {
      landed = new URL(route.request().url());
      return route.fulfill({ status: 200, body: "landed" });
    });
    await tab.goto(authorizeUrl());
    await emailStep(tab, email);
    await tab.fill("#password", PASSWORD);
    await tab.click("#kc-login");
    await tab.waitForSelector("#workos-passkey-add", { timeout: 15_000 }).catch(async (e) => {
      console.log(`passkey prompt missing at ${tab.url()}: ${(await tab.innerText("body")).replace(/\s+/g, " ").slice(0, 300)}`);
      throw e;
    });
    await tab.screenshot({ path: "test-results/step6-passkey-prompt.png" });
    await tab.click("#workos-passkey-add");
    await tab.waitForSelector("#registerWebAuthn", { timeout: 15_000 });
    await tab.click("#registerWebAuthn");
    for (let i = 0; i < 100 && !landed; i++) await tab.waitForTimeout(100);
    expect(landed?.searchParams.get("code")).toBeTruthy();

    // 2. MFA Required through the UI; the passkey sign-in needs no one-time code
    await setting(page, base, "authentication/features", "manage-mfa", (d) => d.getByTestId("mfa-required").check());
    landed = undefined;
    await tab.goto(authorizeUrl("&prompt=login"));
    await emailStep(tab, email);
    await tab.click("#try-another-way");
    // the email contains "passkey" too: pick the option in the authenticator list, not the header
    await tab.locator("#kc-select-credential-form").getByText(/^(passkey|security key)$/i).first().click();
    await tab.waitForSelector("#authenticateWebAuthnButton", { timeout: 15_000 });
    await tab.click("#authenticateWebAuthnButton");
    for (let i = 0; i < 100 && !landed; i++) await tab.waitForTimeout(100);
    expect(landed?.searchParams.get("code")).toBeTruthy();
    await ctx.close();

    // 3. a password user without an authenticator app is made to enrol at this sign-in
    const other = await newUser("mfa");
    const ctx2 = await browser.newContext();
    const r = await hosted(ctx2, async (p) => {
      await emailStep(p, other);
      await p.fill("#password", PASSWORD);
      await p.click("#kc-login");
      const prompt = p.locator("#workos-passkey-later");
      if (await prompt.count()) await prompt.click();
      await expect(p.locator("body")).toContainText(/authenticator|one-time code|Mobile Authenticator/i, { timeout: 15_000 });
      await p.screenshot({ path: "test-results/step6-mfa-enrol.png" });
    });
    expect(r.landed).toBeUndefined();
    await ctx2.close();

    // 4. MFA off again: the setup that sign-in asked for is no longer asked (D-133)
    await kc("PUT", `${D}/settings/mfa`, { mode: "off" });
    const ctx3 = await browser.newContext();
    const r3 = await hosted(ctx3, async (p) => {
      await emailStep(p, other);
      await p.fill("#password", PASSWORD);
      await p.click("#kc-login");
      const prompt = p.locator("#workos-passkey-later");
      await Promise.race([prompt.waitFor({ timeout: 10_000 }), p.waitForURL(`${CB}**`, { timeout: 10_000 })]).catch(() => {});
      if (await prompt.count()) await prompt.click();
    });
    expect(r3.landed?.searchParams.get("code")).toBeTruthy();
    await ctx3.close();
  } finally {
    await kc("PUT", `${D}/settings/mfa`, { mode: "off" });
    await kc("PUT", `${D}/settings/passkeys`, { enabled: true, progressive_enrollment: false });
  }
});

test("authentication: a domain policy refuses a method it does not allow", async ({ browser }) => {
  test.setTimeout(120_000);
  const t = Date.now().toString(36);
  const domain = `policy-${t}.com`;
  const org = await kc("POST", `${D}/organizations`, { name: `Policy ${t}`, domain });
  await kc("PUT", `${D}/organizations/${org.id}/domain-policy`, { included_domains: [domain], mfa_required: false, auto_membership: false, allowed_methods: ["magic-auth"] });
  const email = await newUser("policy", domain);
  const ctx = await browser.newContext();
  const r = await hosted(ctx, async (p) => {
    await emailStep(p, email);
    // the policy allows only the emailed code; a password sign-in is refused after use
    if (await p.locator("#try-another-way").count()) {
      await p.click("#try-another-way");
      await p.click("text=/password/i");
    }
    await p.waitForSelector("#password");
    await p.fill("#password", PASSWORD);
    await p.click("#kc-login");
    await expect(p.locator("body")).toContainText("policy_method_not_allowed", { timeout: 15_000 });
    await p.screenshot({ path: "test-results/step6-policy-refused.png" });
  });
  expect(r.landed).toBeUndefined();
  await ctx.close();
  await kc("DELETE", `${D}/organizations/${org.id}`, { confirm: "DELETE ORGANIZATION" });
});

test("authentication: sign-up off through the UI; an invitation still registers, a visitor is refused", async ({ page, browser }) => {
  test.setTimeout(180_000);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-c");
  await setting(page, base, "authentication/features", "manage-signup", (d) => d.getByTestId("signup-enabled").uncheck());
  await expect(page.locator("section").filter({ hasText: "Sign-up" }).first()).toContainText("Disabled");
  await page.screenshot({ path: "test-results/step6-features.png", fullPage: true });
  try {
    // a visitor opening the registration page directly
    const ctx = await browser.newContext();
    const visitor = await hosted(ctx, async (p) => {
      await expect(p.locator("body")).toContainText("signup_disabled", { timeout: 15_000 });
      await p.screenshot({ path: "test-results/step6-signup-disabled.png" });
    }, "&screen_hint=sign-up");
    expect(visitor.landed).toBeUndefined();
    await ctx.close();

    // an invited new address registers through the hosted invitation
    const invitee = `invitee-${Date.now().toString(36)}@example.com`;
    const inv = await wos("POST", "/user_management/invitations", { email: invitee });
    const ctx2 = await browser.newContext();
    await hosted(
      ctx2,
      async (p) => {
        // Keycloak 26.8 asks for the password after the email is verified (realm verifyEmail)
        await p.waitForSelector("#kc-register-form", { timeout: 15_000 });
        await expect(p.locator("#email")).toHaveValue(invitee);
        if (await p.locator("#firstName").count()) await p.fill("#firstName", "In");
        if (await p.locator("#lastName").count()) await p.fill("#lastName", "Vited");
        await p.click("#kc-register-form [type=submit]");
        await expect(p.locator("body")).toContainText(/verify|email/i, { timeout: 15_000 });
      },
      `&invitation_token=${inv.token}`,
    );
    const users = await wos("GET", `/user_management/users?email=${encodeURIComponent(invitee)}`);
    expect(users.data.length).toBe(1);
    await ctx2.close();
  } finally {
    await kc("PUT", `${D}/settings/signup`, { enabled: true });
  }
});

test("authentication: a domain policy allowing only SSO sends the browser to the organization's connection", async ({ browser }) => {
  test.setTimeout(120_000);
  const t = Date.now().toString(36);
  const domain = `sso-only-${t}.com`;
  const org = await kc("POST", `${D}/organizations`, { name: `SSO only ${t}`, domain });
  const p2 = (await kc("GET", `/realms/env-c/orgs?search=${encodeURIComponent(`SSO only ${t}`)}`))[0];
  const alias = `sso-only-${t}`;
  await kc("POST", "/admin/realms/env-c/identity-provider/instances", {
    alias, providerId: "oidc", enabled: true, hideOnLogin: true,
    config: { authorizationUrl: "https://idp.invalid/auth", tokenUrl: "https://idp.invalid/token", clientId: "x", clientSecret: "x", "home.idp.discovery.org": p2.id },
  });
  try {
    await kc("PUT", `${D}/organizations/${org.id}/domain-policy`, { included_domains: [domain], mfa_required: false, auto_membership: false, allowed_methods: ["sso"] });
    const ctx = await browser.newContext();
    const page = await ctx.newPage();
    let reached = "";
    page.on("request", (r) => { if (r.url().startsWith("https://idp.invalid/")) reached = r.url(); });
    await page.goto(authorizeUrl());
    await emailStep(page, `someone@${domain}`);
    for (let i = 0; i < 100 && !reached; i++) await page.waitForTimeout(100);
    expect(reached).toContain("https://idp.invalid/auth");
    await ctx.close();
  } finally {
    await kc("DELETE", `/admin/realms/env-c/identity-provider/instances/${alias}`, undefined, { ok: [204, 404] });
    await kc("DELETE", `${D}/organizations/${org.id}`, { confirm: "DELETE ORGANIZATION" });
  }
});
