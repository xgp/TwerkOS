import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";
// @ts-expect-error a plain ES module of the stack setup
import { kc, userId } from "../../stack/setup/kc.mjs";

// Step 10: a team member invited from the dashboard accepts by email and signs in as Support
// Viewer, read-only; the Activity Log names earlier actions; an Admin creates an environment.
const MAILPIT = "http://127.0.0.1:18025";

async function mailTo(email: string) {
  for (let i = 0; i < 60; i++) {
    const r = await (await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:"${email}"`)}`)).json();
    if (r.messages?.length) return (await fetch(`${MAILPIT}/api/v1/message/${r.messages[0].ID}`)).json();
    await new Promise((res) => setTimeout(res, 500));
  }
  throw new Error(`no email to ${email}`);
}

test.describe.configure({ mode: "serial" });

test("team: invite a Support Viewer, who accepts by email and can only read", async ({ page, browser }) => {
  test.setTimeout(150_000);
  const email = `member-${Date.now().toString(36)}@team.test`;
  try {
    await signIn(page, team().members["dashboard-admin"]!);
    await page.getByTestId("team-menu").click();
    await page.getByRole("menuitem", { name: "Invite team members" }).click();
    await page.getByTestId("invite-emails").fill(email);
    await page.getByLabel("Support Viewer").check();
    await page.getByRole("button", { name: "Send invitations" }).click();
    await expect(page.getByTestId("toast").getByText("1 invitation sent")).toBeVisible();
    await expect(page.getByTestId("member-row").filter({ hasText: email })).toBeVisible();
    await expect(page.getByRole("row").filter({ hasText: email })).toContainText("Invited");

    // the email carries Keycloak's execute-actions link
    const mail = await mailTo(email);
    const link = (mail.HTML as string).match(/href="([^"]*action-token[^"]*)"/)?.[1]?.replace(/&amp;/g, "&");
    expect(link).toBeTruthy();
    const ctx = await browser.newContext({ ignoreHTTPSErrors: true });
    const p = await ctx.newPage();
    await p.goto(link!);
    const proceed = p.getByRole("link", { name: /Click here to proceed|proceed/i });
    if (await proceed.isVisible().catch(() => false)) await proceed.click();
    await p.waitForSelector("#password-new", { timeout: 20_000 });
    await p.fill("#password-new", team().password);
    await p.fill("#password-confirm", team().password);
    await p.locator("input[type=submit], button[type=submit]").first().click();
    // Keycloak confirms, then links back to the admin UI: signed in, read-only
    await p.getByRole("link", { name: /Back to Application/i }).click();
    await p.waitForURL(/\/realms\/master\/twerkos\//, { timeout: 30_000 });
    // Keycloak's execute-actions page does not start an application session: sign in once
    await p.locator("#username, [data-testid=environment-switcher]").first().waitFor({ timeout: 30_000 });
    if (await p.locator("#username").isVisible().catch(() => false)) {
      await p.fill("#username", email);
      await p.fill("#password", team().password);
      await p.click("#kc-login");
    }
    await expect(p.getByTestId("environment-switcher")).toBeVisible({ timeout: 30_000 });
    const base = await openEnvironment(p, "env-a");
    await p.goto(`${base}/organizations`);
    await expect(p.getByTestId("page-title")).toHaveText("Organizations");
    await expect(p.locator("[data-write]")).toHaveCount(0);
    await p.getByTestId("team-menu").click();
    await expect(p.getByTestId("team-summary")).toContainText("Support Viewer");
    await ctx.close();

    // the admin sees the member active now
    await page.goto("settings/team/members");
    await expect(page.getByRole("row").filter({ hasText: email })).toContainText("Active");
    // revoke access: type the email
    await page.getByRole("row").filter({ hasText: email }).getByRole("button").last().click();
    await page.getByRole("menuitem", { name: "Revoke access" }).click();
    await page.getByTestId("confirm-phrase").fill(email);
    await page.getByRole("button", { name: "Revoke access" }).click();
    await expect(page.getByTestId("member-row").filter({ hasText: email })).toHaveCount(0);
  } finally {
    const id = await userId("master", email);
    if (id) await kc("DELETE", `/admin/realms/master/users/${id}`);
  }
});

test("the Activity Log names the team's earlier actions", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-b");
  // an action of this test, so the log is never empty
  await page.goto(`${base}/organizations`);
  await page.getByTestId("create-organization").click();
  const name = `Activity ${Date.now().toString(36)}`;
  await page.getByLabel("Name").fill(name);
  await page.getByRole("button", { name: "Create organization" }).last().click();
  await expect(page.getByRole("heading", { name })).toBeVisible();

  await page.goto("settings/team/activity");
  const rows = page.getByTestId("activity-row");
  await expect(rows.first()).toBeVisible();
  await expect(rows.filter({ hasText: "user.created_organization" }).first()).toBeVisible();
  await rows.filter({ hasText: "user.created_organization" }).first().click();
  await expect(page.getByTestId("activity-detail")).toContainText("admin@team.test");
  await expect(page.getByTestId("activity-detail")).toContainText("Dashboard UI");
  await expect(page.getByTestId("activity-detail")).toContainText("workos/dashboard/organizations");
});

test("an Admin creates an environment", async ({ page }) => {
  test.setTimeout(90_000);
  const tag = Date.now().toString(36);
  const name = `E2E ${tag}`;
  try {
    await signIn(page, team().members["dashboard-admin"]!);
    await page.getByTestId("environment-switcher").click();
    await page.getByTestId("create-environment").click();
    await page.getByTestId("environment-name").fill(name);
    await page.getByTestId("environment-hostname").fill(`e2e-${tag}.localhost`);
    await page.getByRole("button", { name: "Create environment" }).click();
    await expect(page.getByTestId("environment-title")).toHaveText(name, { timeout: 30_000 });
    await page.goto(page.url().replace(/get-started$/, "authentication/methods"));
    await expect(page.getByTestId("page-title")).toHaveText("Methods");
  } finally {
    await kc("DELETE", `/admin/realms/e2e-${tag}`, undefined, { ok: [204, 404] });
  }
});
