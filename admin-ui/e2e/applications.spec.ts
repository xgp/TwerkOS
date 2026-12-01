import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";

test("applications: create, redirects with a wildcard, sessions, delete; API keys shown once and revoked", async ({ page }) => {
  test.setTimeout(120_000);
  const t = Date.now().toString(36);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-b");

  await page.goto(`${base}/get-started`);
  await expect(page.getByTestId("env-block")).toContainText("WORKOS_CLIENT_ID=client_");

  await page.goto(`${base}/applications`);
  await expect(page.getByTestId("table-row").filter({ hasText: "Default" })).toHaveCount(1);
  await page.getByTestId("create-application").click();
  await page.getByRole("dialog").getByLabel("Name").fill(`App ${t}`);
  await page.getByRole("dialog").getByRole("button", { name: "Create application" }).click();
  await expect(page.getByRole("heading", { name: `App ${t}` })).toBeVisible();
  await expect(page.getByTestId("env-block")).toContainText("WORKOS_CLIENT_ID=client_");

  // redirects: a default, then a wildcard that cannot be the default
  await page.getByRole("tab", { name: "Redirects" }).click();
  await page.getByRole("button", { name: "Edit Redirect URIs" }).click();
  let dialog = page.getByRole("dialog");
  await dialog.getByLabel("URI").fill("http://localhost:3000/callback");
  await dialog.getByRole("button", { name: "Add" }).click();
  await dialog.getByLabel("URI").fill(`https://*.app-${t}.com/callback`);
  await dialog.getByRole("button", { name: "Add" }).click();
  await expect(dialog.getByRole("button", { name: "Set as default" })).toBeDisabled();
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(page.getByTestId("redirect-row-redirect")).toContainText("http://localhost:3000/callback +1 more");
  // an invalid one is refused under its row
  await page.getByRole("button", { name: "Edit Redirect URIs" }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("URI").fill("https://*.com/callback");
  await dialog.getByRole("button", { name: "Add" }).click();
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(dialog.getByText("One * in the left-most label, not on a public suffix")).toBeVisible();
  await page.keyboard.press("Escape");
  await page.screenshot({ path: "test-results/step7-redirects.png", fullPage: true });

  // sessions: the access token may not outlive the session
  await page.getByRole("tab", { name: "Sessions" }).click();
  await page.getByTestId("edit-sessions").click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Maximum session length", { exact: true }).fill("1");
  await dialog.getByLabel("Maximum session length unit").selectOption({ label: "Hours" });
  await dialog.getByLabel("Access token duration", { exact: true }).fill("2");
  await dialog.getByLabel("Access token duration unit").selectOption({ label: "Hours" });
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(dialog.getByText("The access token cannot outlive the session")).toBeVisible();
  await dialog.getByLabel("Access token duration", { exact: true }).fill("10");
  await dialog.getByLabel("Access token duration unit").selectOption({ label: "Minutes" });
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(page.locator("section").filter({ hasText: "Session lifetime" })).toContainText("10 minutes");

  // an API key for this application: shown once, then masked; revoked immediately
  await page.getByRole("tab", { name: "API keys" }).click();
  await page.getByTestId("create-api-key").click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Name").fill(`key-${t}`);
  await dialog.getByLabel("Expiration").selectOption("7d");
  await dialog.getByRole("button", { name: "Create API key" }).click();
  const value = (await page.getByTestId("secret-value").textContent())!;
  expect(value).toMatch(/^sk_test_/);
  await page.getByRole("button", { name: "Done" }).click();
  const row = page.getByTestId("table-row").filter({ hasText: `key-${t}` });
  await expect(row.getByTestId("masked-secret")).toHaveText(`sk_test_…${value.slice(-4)}`);
  await expect(row).toContainText("Ada");
  await row.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Edit expiration" }).click();
  await page.getByRole("dialog").getByLabel("Expiration").selectOption("immediately");
  await page.getByRole("dialog").getByRole("button", { name: "Confirm" }).click();
  await expect(row).toContainText("Expired");
  await page.goto(`${base}/api-keys`);
  await expect(page.getByTestId("table-row").filter({ hasText: `key-${t}` })).toContainText(`App ${t}`);
  await page.screenshot({ path: "test-results/step7-api-keys.png", fullPage: true });

  // delete the application
  await page.goto(`${base}/applications`);
  await page.getByTestId("table-row").filter({ hasText: `App ${t}` }).click();
  await page.getByRole("button", { name: "Delete application" }).click();
  await page.getByTestId("confirm-phrase").fill("DELETE APPLICATION");
  await page.getByRole("alertdialog").getByRole("button", { name: "Delete application" }).click();
  await expect(page.getByTestId("page-title")).toHaveText("Applications");
});
