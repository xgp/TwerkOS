import { expect, test } from "@playwright/test";
import { signIn, team } from "./team";

// Screenshots for the look-and-feel review, in the dark scheme the WorkOS dashboard is usually seen in.
test.use({ colorScheme: "dark", viewport: { width: 1260, height: 1460 }, deviceScaleFactor: 1 });

test("review screenshots (dark)", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = new URL(page.url()).pathname.replace(/\/get-started$/, "");
  await page.goto(`${base}/_ui`);
  await expect(page.getByTestId("table-row").first()).toBeVisible();
  await page.screenshot({ path: "test-results/review-dark-components.png" });
  await page.goto(`${base}/authentication/oauth-providers`);
  await expect(page.getByTestId("section-column")).toBeVisible();
  await page.screenshot({ path: "test-results/review-dark-section.png" });
  await page.goto(`${base}/organizations`);
  await expect(page.getByTestId("page-title")).toHaveText("Organizations");
  await page.getByTestId("team-menu").click();
  await expect(page.getByTestId("team-summary")).toBeVisible();
  await page.screenshot({ path: "test-results/review-dark-team.png" });
});

// Steps 3 to 8, for the owner's review: env-a's pages, then env-c branded and its hosted sign-in.
test("review screenshots of steps 3 to 8 (dark)", async ({ page, browser }) => {
  // it brands env-c, as e2e/branding.spec.ts does: run it on its own, REVIEW=1 npx playwright test e2e/review.spec.ts
  test.skip(!process.env.REVIEW, "set REVIEW=1 to take these screenshots");
  test.setTimeout(120_000);
  const { readFileSync } = await import("node:fs");
  const stack = JSON.parse(readFileSync(new URL("../../local/stack.json", import.meta.url), "utf8"));
  const envC = stack.envs["env-c"] as { origin: string; clientId: string };
  await signIn(page, team().members["dashboard-admin"]!);
  const shot = (name: string) => page.screenshot({ path: `test-results/review-dark-${name}.png` });
  const open = async (name: string) => {
    await page.getByTestId("environment-switcher").click();
    await page.getByTestId("environment-option").filter({ hasText: name }).click();
    await expect(page.getByTestId("environment-title")).toHaveText(name);
    return new URL(page.url()).pathname.replace(/\/get-started$/, "");
  };
  const a = await open("env-a");
  await page.goto(`${a}/organizations`);
  await expect(page.getByTestId("table-row").first()).toBeVisible();
  await shot("organizations");
  await page.getByTestId("table-row").first().click();
  await page.waitForURL(/\/organizations\/org_/);
  await page.waitForLoadState("networkidle");
  await shot("organization-detail");
  await page.goto(`${a}/users`);
  await expect(page.getByTestId("table-row").first()).toBeVisible();
  await shot("users");
  await page.goto(`${a}/authentication/methods`);
  await page.waitForLoadState("networkidle");
  await shot("authentication-methods");
  await page.goto(`${a}/applications`);
  await expect(page.getByTestId("table-row").first()).toBeVisible();
  await shot("applications");
  await page.goto(`${a}/api-keys`);
  await page.waitForLoadState("networkidle");
  await shot("api-keys");

  const c = await open("env-c");
  const logo = Buffer.from(
    '<svg xmlns="http://www.w3.org/2000/svg" width="480" height="160" viewBox="0 0 480 160"><rect width="160" height="160" rx="36" fill="#7c3aed"/><path d="M48 112 80 48l32 64z" fill="#fff"/><text x="190" y="104" font-family="Helvetica,Arial,sans-serif" font-size="64" font-weight="700" fill="#7c3aed">Acme</text></svg>',
  );
  await page.goto(`${c}/branding/edit`);
  const editor = page.getByTestId("branding-editor");
  await expect(editor).toBeVisible();
  await editor.getByTestId("color-buttonBackgroundLight").fill("7c3aed");
  await editor.getByTestId("color-buttonBackgroundDark").fill("a78bfa");
  await editor.getByTestId("color-buttonTextDark").fill("1e1b4b");
  await editor.getByTestId("color-pageBackgroundLight").fill("f5f3ff");
  await editor.getByTestId("color-pageBackgroundDark").fill("0f0d1a");
  await editor.getByTestId("color-linksLight").fill("7c3aed");
  await editor.getByTestId("color-linksDark").fill("c4b5fd");
  await editor.getByTestId("radius-medium").click();
  await editor.getByTestId("upload-logoLight").setInputFiles({ name: "logo.svg", mimeType: "image/svg+xml", buffer: logo });
  await editor.getByTestId("upload-logoDark").setInputFiles({ name: "logo.svg", mimeType: "image/svg+xml", buffer: logo });
  await expect(editor.getByTestId("preview-logo")).toBeVisible();
  await editor.getByTestId("save-branding").click();
  await expect(page.getByTestId("toast").getByText("Branding saved")).toBeVisible();
  try {
    await page.waitForTimeout(500);
    await shot("branding-editor");
    const authorize = `${envC.origin}/user_management/authorize?client_id=${envC.clientId}&redirect_uri=${encodeURIComponent("http://localhost:3999/callback")}&response_type=code&provider=authkit&state=review`;
    for (const colorScheme of ["light", "dark"] as const) {
      const ctx = await browser.newContext({ colorScheme, viewport: { width: 1260, height: 1460 }, deviceScaleFactor: 1 });
      const p = await ctx.newPage();
      await p.goto(authorize);
      await p.waitForSelector("#username");
      await p.waitForLoadState("networkidle");
      const bg = colorScheme === "light" ? "rgb(124, 58, 237)" : "rgb(167, 139, 250)";
      await expect(p.locator("#kc-login")).toHaveCSS("background-color", bg);
      await p.screenshot({ path: `test-results/review-sign-in-${colorScheme}.png` });
      await ctx.close();
    }
  } finally {
    await page.getByTestId("branding-menu").click();
    await page.getByRole("menuitem", { name: "Reset to defaults" }).click();
    await page.getByRole("button", { name: "Reset", exact: true }).click();
    await expect(page.getByTestId("toast").getByText("Branding reset")).toBeVisible();
  }
});

// Steps 9 and 10, for the owner's review: env-a's developer pages and the SSO connection page.
test("review screenshots of steps 9 and 10 (dark)", async ({ page }) => {
  test.skip(!process.env.REVIEW, "set REVIEW=1 to take these screenshots");
  test.setTimeout(120_000);
  // @ts-expect-error a plain ES module of the conformance suite
  const { receiver } = await import("../../conformance/lib/hook-receiver.mjs");
  const hook = await receiver();
  await signIn(page, team().members["dashboard-admin"]!);
  const shot = (name: string) => page.screenshot({ path: `test-results/review-dark-${name}.png` });
  await page.getByTestId("environment-switcher").click();
  await page.getByTestId("environment-option").filter({ hasText: "env-a" }).click();
  await expect(page.getByTestId("environment-title")).toHaveText("env-a");
  const a = new URL(page.url()).pathname.replace(/\/get-started$/, "");

  await page.goto(`${a}/emails/configuration`);
  await page.waitForLoadState("networkidle");
  await shot("emails");
  await page.goto(`${a}/events`);
  await expect(page.getByTestId("event-row").first()).toBeVisible();
  await page.getByTestId("event-row").first().click();
  await expect(page.getByTestId("event-detail")).toBeVisible();
  await shot("events");
  await page.getByRole("link", { name: "View details" }).click();
  await expect(page.getByTestId("event-detail")).toBeVisible();
  await shot("event-detail");

  await page.goto(`${a}/webhooks`);
  await page.getByTestId("create-endpoint").click();
  await page.getByLabel("Endpoint URL").fill(hook.url("/review"));
  await page.getByTestId("group-organization").click();
  await page.getByRole("button", { name: "Create endpoint" }).last().click();
  try {
    await page.getByTestId("send-test-event").click();
    await page.getByTestId("test-event-type").selectOption("organization.created");
    await page.getByRole("button", { name: "Send" }).click();
    await page.getByTestId("mode-test").click();
    await expect(page.getByTestId("delivery-row").first()).toContainText("Delivered", { timeout: 30_000 });
    await page.getByTestId("delivery-row").first().click();
    await expect(page.getByTestId("delivery-detail")).toContainText("HTTP 200 OK");
    await shot("webhook-endpoint");
  } finally {
    await page.getByTestId("endpoint-actions").click();
    await page.getByRole("menuitem", { name: "Delete endpoint" }).click();
    await page.getByTestId("confirm-phrase").fill("DELETE ENDPOINT");
    await page.getByRole("button", { name: "Delete endpoint" }).click();
    // wait for the deletion: an endpoint left behind would keep queueing deliveries to a closed port
    await expect(page.getByRole("heading", { name: "Webhooks" })).toBeVisible();
    await hook.close();
  }

  await page.goto(`${a}/domains`);
  await expect(page.getByTestId("domain-authkit")).toBeVisible();
  await shot("domains");
  await page.goto(`${a}/organizations`);
  await page.getByTestId("table-search").fill("Initech");
  await page.getByTestId("table-row").filter({ hasText: "Initech" }).first().click();
  await page.getByTestId("view-connection").click();
  await expect(page.getByText("Service Provider Details")).toBeVisible();
  await page.waitForLoadState("networkidle");
  await shot("sso-connection");

  await page.goto("settings/team/members");
  await expect(page.getByTestId("member-row").first()).toBeVisible();
  await page.waitForLoadState("networkidle");
  await shot("team");
  await page.goto("settings/team/activity");
  await expect(page.getByTestId("activity-row").first()).toBeVisible();
  await page.getByTestId("activity-row").filter({ hasText: "user.created_webhook_endpoint" }).first().click();
  await expect(page.getByTestId("activity-detail")).toBeVisible();
  await shot("activity-log");
});

// Step 11 (P2): one page per item with a UI.
test("review screenshots of step 11 (dark)", async ({ page }) => {
  test.skip(!process.env.REVIEW, "set REVIEW=1 to take these screenshots");
  test.setTimeout(120_000);
  await signIn(page, team().members["dashboard-admin"]!);
  const shot = (name: string) => page.screenshot({ path: `test-results/review-dark-p2-${name}.png` });
  const open = async (name: string) => {
    await page.getByTestId("environment-switcher").click();
    await page.getByTestId("environment-option").filter({ hasText: name }).click();
    await expect(page.getByTestId("environment-title")).toHaveText(name);
    return new URL(page.url()).pathname.replace(/\/get-started$/, "");
  };
  const a = await open("env-a");
  await page.goto(`${a}/authentication/analytics`);
  await expect(page.getByTestId("active-users-chart")).toBeVisible();
  await page.waitForLoadState("networkidle");
  await shot("analytics");
  await page.goto(`${a}/authentication/edit-jwt-template`);
  await page.getByTestId("jwt-template-editor").fill('{\n  "name": "{{ user.first_name || \'Someone\' }}",\n  "org_name": "{{ organization.name }}"\n}');
  await page.getByTestId("preview-jwt-template").click();
  await expect(page.getByTestId("json-viewer")).toBeVisible();
  await shot("jwt-template");
  await page.goto(`${a}/authentication/features`);
  await page.waitForLoadState("networkidle");
  await shot("features-impersonation");
  await page.goto(`${a}/authentication/oauth-providers`);
  await page.waitForLoadState("networkidle");
  await shot("providers");
  await page.goto(`${a}/users`);
  await page.getByTestId("table-row").first().click();
  await page.getByTestId("impersonate-user").click();
  await page.getByTestId("impersonation-reason").fill("Support ticket 7");
  await shot("impersonate");
  await page.keyboard.press("Escape");
  await page.getByTestId("global-search").fill("Initech");
  await expect(page.getByTestId("search-result").first()).toBeVisible();
  await shot("search");
  await page.keyboard.press("Escape");
  await page.goto(`${a}/organizations`);
  await page.getByTestId("table-search").fill("Initech");
  await page.getByTestId("table-row").filter({ hasText: "Initech" }).first().click();
  await page.getByTestId("view-connection").click();
  await page.getByTestId("edit-attribute-mapping").click();
  await shot("attribute-mapping");
  await page.keyboard.press("Escape");
  await page.getByTestId("tab-sessions").click();
  await expect(page.getByTestId("table-row").first()).toBeVisible();
  await shot("sso-sessions");
  const b = await open("env-b");
  await page.goto(`${b}/emails/events`);
  await expect(page.getByTestId("table-row").first()).toBeVisible();
  await shot("email-events");
});
