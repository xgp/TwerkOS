import { readFileSync } from "node:fs";
import { expect, test, type Browser } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";

// env-c serves plain HTTP on localhost; its hosted sign-in uses the twerkos login theme.
const stack = JSON.parse(readFileSync(new URL("../../local/stack.json", import.meta.url), "utf8"));
const ENV = stack.envs["env-c"] as { origin: string; clientId: string; apiKey: string };
const CB = "http://localhost:3999/callback";
const MAILPIT = "http://127.0.0.1:18025";
const LOGO = Buffer.from(
  '<svg xmlns="http://www.w3.org/2000/svg" width="320" height="160" viewBox="0 0 320 160"><rect width="320" height="160" rx="24" fill="#e11d48"/><circle cx="80" cy="80" r="40" fill="#fff"/></svg>',
);

const authorizeUrl = () =>
  `${ENV.origin}/user_management/authorize?client_id=${ENV.clientId}&redirect_uri=${encodeURIComponent(CB)}&response_type=code&provider=authkit&state=e2e`;

/** The hosted sign-in page as a browser with this colour scheme sees it. */
async function signInPage(browser: Browser, colorScheme: "light" | "dark") {
  const ctx = await browser.newContext({ colorScheme });
  const p = await ctx.newPage();
  await p.goto(authorizeUrl());
  await p.waitForSelector("#username");
  const style = (sel: string, prop: string) => p.locator(sel).first().evaluate((el, prop) => getComputedStyle(el).getPropertyValue(prop), prop);
  return { ctx, p, style };
}

async function mailTo(email: string) {
  for (let i = 0; i < 60; i++) {
    const r = await (await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:"${email}"`)}`)).json();
    if (r.messages?.length) return (await fetch(`${MAILPIT}/api/v1/message/${r.messages[0].ID}`)).json();
    await new Promise((res) => setTimeout(res, 500));
  }
  throw new Error(`no email to ${email}`);
}

test.describe.configure({ mode: "serial" });

test("branding: colours and logo saved in the editor reach the hosted sign-in and emails", async ({ page, browser }) => {
  test.setTimeout(180_000);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-c");
  await page.goto(`${base}/branding`);
  await expect(page.getByRole("heading", { name: "Branding" })).toBeVisible();
  await page.getByTestId("edit-branding").click();
  const editor = page.getByTestId("branding-editor");
  await expect(editor).toBeVisible();
  try {
    // env-c keeps its display name: other specs, running in parallel, find the environment by it
    await expect(editor.getByTestId("display-name")).toHaveValue("env-c");
    await editor.getByTestId("color-buttonBackgroundLight").fill("e11d48");
    await editor.getByTestId("color-buttonBackgroundDark").fill("22c55e");
    await editor.getByTestId("color-pageBackgroundLight").fill("fdf2f8");
    await editor.getByTestId("color-pageBackgroundDark").fill("111827");
    await editor.getByTestId("radius-medium").click();
    await editor.getByTestId("upload-logoLight").setInputFiles({ name: "logo.svg", mimeType: "image/svg+xml", buffer: LOGO });
    await expect(editor.getByTestId("preview-logo")).toHaveAttribute("src", /\/workos\/assets\//);
    // the mock preview follows the draft before saving
    await expect(editor.getByTestId("page-preview").locator('[data-element="primary-button"]').first()).toHaveCSS("background-color", "rgb(225, 29, 72)");
    await editor.getByTestId("save-branding").click();
    await expect(page.getByTestId("toast").getByText("Branding saved")).toBeVisible();

    // light: the theme reads _providerConfig.branding.login
    const light = await signInPage(browser, "light");
    expect(await light.style("#kc-login", "background-color")).toBe("rgb(225, 29, 72)");
    expect(await light.style("body", "background-color")).toBe("rgb(253, 242, 248)");
    expect(await light.style("#kc-login", "border-top-left-radius")).toBe("8px");
    await expect(light.p.locator('[data-element="logo"]')).toHaveAttribute("src", /\/workos\/assets\//);
    const logo = await light.p.locator('[data-element="logo"]').getAttribute("src");
    const served = await light.p.request.get(new URL(logo!, ENV.origin).toString());
    expect(served.status()).toBe(200);
    expect(served.headers()["content-type"]).toContain("image/svg+xml");
    await light.ctx.close();
    // dark: the dark values
    const dark = await signInPage(browser, "dark");
    expect(await dark.style("#kc-login", "background-color")).toBe("rgb(34, 197, 94)");
    expect(await dark.style("body", "background-color")).toBe("rgb(17, 24, 39)");
    await dark.ctx.close();

    // the email preview and a real email carry the logo and the display name
    await editor.getByTestId("preview-page-email").click();
    await expect(editor.getByTestId("email-preview")).toBeVisible();
    const srcdoc = await editor.getByTestId("email-preview").getAttribute("srcdoc");
    expect(srcdoc).toContain("env-c");
    expect(srcdoc).toContain("/workos/assets/");
    const to = `brand-${Date.now().toString(36)}@example.com`;
    const r = await fetch(`${ENV.origin}/user_management/invitations`, {
      method: "POST",
      headers: { authorization: `Bearer ${ENV.apiKey}`, "content-type": "application/json" },
      body: JSON.stringify({ email: to }),
    });
    expect(r.status).toBe(201);
    const mail = await mailTo(to);
    expect(mail.HTML).toContain('src="cid:logoLight"');
    expect(mail.HTML).toContain("env-c");
    expect(mail.HTML.toLowerCase()).toContain("#e11d48");
    expect((mail.Inline ?? []).map((a: { ContentID: string }) => a.ContentID)).toContain("logoLight");
  } finally {
    // Reset to defaults leaves env-c as the acceptance suite expects it
    await page.goto(`${base}/branding/edit`);
    await page.getByTestId("branding-menu").click();
    await page.getByRole("menuitem", { name: "Reset to defaults" }).click();
    await page.getByRole("button", { name: "Reset", exact: true }).click();
    await expect(page.getByTestId("toast").getByText("Branding reset")).toBeVisible();
  }
});

test("branding: a Support viewer sees the page without the editor", async ({ page }) => {
  const viewer = team().members["dashboard-support-viewer"];
  test.skip(!viewer, "no support viewer in the stack");
  await signIn(page, viewer!);
  const base = await openEnvironment(page, "env-c");
  await page.goto(`${base}/branding`);
  await expect(page.getByRole("heading", { name: "Branding" })).toBeVisible();
  await expect(page.getByTestId("edit-branding")).toHaveCount(0);
});
