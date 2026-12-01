import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";
// @ts-expect-error the stack's plain-JS admin helper (local stack only)
import { kc, userId } from "../../stack/setup/kc.mjs";

const APP = "http://localhost:3000"; // the example app on env-a (bin/poc apps)
const PASSWORD = "Pw-for-the-e2e-user-42!";

test("users: create a user, sign in through the example app, see the session, revoke it", async ({ page, browser }) => {
  test.setTimeout(180_000);
  const t = Date.now().toString(36);
  const email = `e2e-${t}@example.com`;
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page);
  await page.goto(`${base}/users`);
  await page.getByTestId("create-user").click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("First name").fill("Eve");
  await dialog.getByLabel("Last name").fill("Tester");
  await dialog.getByLabel("Email address").fill(email);
  await dialog.getByLabel("Password", { exact: true }).fill(PASSWORD);
  await dialog.getByRole("button", { name: "Create user" }).click();
  await expect(page.getByRole("heading", { name: "Eve Tester" })).toBeVisible();
  const details = page.locator("section").filter({ hasText: "User details" });
  await expect(details).toContainText("Not verified");
  await expect(details).toContainText("Inactive");
  await expect(page.getByTestId("sign-in-count")).toHaveText("0");

  // the environment requires verified email at sign-in; verify it out of band (test setup only)
  const kcId = await userId("env-a", email);
  await kc("PUT", `/admin/realms/env-a/users/${kcId}`, { emailVerified: true });

  // sign in through the unchanged example app
  const app = await browser.newContext({ ignoreHTTPSErrors: true });
  const appPage = await app.newPage();
  await appPage.goto(`${APP}/login`);
  await appPage.fill("#username", email);
  await appPage.click("#kc-login");
  await appPage.fill("#password", PASSWORD);
  await appPage.click("#kc-login");
  await appPage.waitForURL(`${APP}/**`);
  await appPage.goto(`${APP}/account`);
  await expect(appPage.getByText("Sign Out")).toBeVisible();
  await expect(appPage.locator(`input[value="${email}"]`)).toHaveCount(1);

  await page.reload();
  await expect(details).toContainText("Active");
  await expect(page.getByTestId("sign-in-count")).toHaveText("1");
  await page.screenshot({ path: "test-results/step4-user.png", fullPage: true });
  await page.getByRole("tab", { name: "Sessions" }).click();
  const session = page.getByTestId("table-row");
  await expect(session).toHaveCount(1);
  await expect(session).toContainText("password");
  await session.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Revoke session" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Revoke" }).click();
  await expect(page.getByTestId("table-empty")).toHaveText("This user hasn't signed in");

  // the app's next refresh fails: it shows the user signed out within one access-token lifetime
  let signedOut = false;
  for (let i = 0; i < 16 && !signedOut; i++) {
    await appPage.waitForTimeout(5_000);
    await appPage.goto(`${APP}/`);
    await appPage.waitForLoadState("networkidle");
    signedOut = (await appPage.innerText("body")).includes("Sign in to view your account details");
  }
  expect(signedOut).toBe(true);
  await app.close();

  // the user's events
  await page.getByRole("tab", { name: "Events" }).click();
  await expect(page.getByText("session.revoked")).toBeVisible();
  await page.getByText("session.created").first().click();
  await expect(page.getByTestId("json-viewer")).toContainText('"object": "session"');

  // the list: Active, one sign-in
  await page.goto(`${base}/users`);
  await page.getByTestId("table-search").fill(email);
  const row = page.getByTestId("table-row").filter({ hasText: email });
  await expect(row).toContainText("Active");
  await page.screenshot({ path: "test-results/step4-users.png", fullPage: true });

  // delete with the phrase
  await row.click();
  await page.getByTestId("delete-user").click();
  await page.getByTestId("confirm-phrase").fill("DELETE USER");
  await page.getByRole("alertdialog").getByRole("button", { name: "Delete user" }).click();
  await expect(page.getByTestId("page-title")).toHaveText("Users");
});

test("users: invitations tab lists and invites; a Support Viewer cannot write", async ({ page }) => {
  const t = Date.now().toString(36);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page);
  await page.goto(`${base}/users/invitations`);
  await page.getByTestId("invite-user").click();
  await page.getByRole("dialog").getByLabel("Email address").fill(`inv-${t}@example.com`);
  await page.getByRole("dialog").getByRole("button", { name: "Send invite" }).click();
  await expect(page.getByTestId("table-row").filter({ hasText: `inv-${t}@example.com` })).toContainText("Pending");
});

test("users: a Support Viewer reads users and sees no write controls", async ({ page }) => {
  await signIn(page, team().members["dashboard-support-viewer"]!);
  const base = await openEnvironment(page);
  await page.goto(`${base}/users`);
  await expect(page.getByTestId("table-row").first()).toBeVisible();
  await expect(page.locator("[data-write]")).toHaveCount(0);
  await page.getByTestId("table-row").first().click();
  for (const tab of ["Details", "Sessions", "Events"]) {
    await page.getByRole("tab", { name: tab }).click();
    await expect(page.locator("[data-write]")).toHaveCount(0);
  }
});
