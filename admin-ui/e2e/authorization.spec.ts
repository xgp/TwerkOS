import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";

test("authorization: permissions, roles, priority, default, delete; custom organization roles", async ({ page }) => {
  test.setTimeout(120_000);
  const t = Date.now().toString(36);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-b");

  await page.goto(`${base}/authorization/permissions`);
  await page.getByTestId("create-permission").click();
  let dialog = page.getByRole("dialog");
  await dialog.getByLabel("Name").fill(`Read reports ${t}`);
  await dialog.getByLabel("Slug").fill(`reports-${t}:read`);
  await dialog.getByRole("button", { name: "Create permission" }).click();
  await expect(page.getByTestId("table-row").filter({ hasText: `reports-${t}:read` })).toBeVisible();

  await page.goto(`${base}/authorization`);
  await expect(page.getByTestId("page-title")).toHaveText("Roles");
  await page.getByTestId("create-role").click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Name", { exact: true }).fill(`Analyst ${t}`);
  await expect(dialog.getByLabel("Slug")).toHaveValue(`analyst-${t}`);
  await dialog.getByLabel("Search permissions").fill(`reports-${t}`);
  await dialog.getByTestId("permission-options").getByRole("checkbox").first().check();
  await dialog.getByRole("button", { name: "Create role" }).click();
  const row = page.getByTestId("table-row").filter({ hasText: `analyst-${t}` });
  await expect(row).toContainText("1");

  // priority: move the new role to the top
  await page.getByTestId("edit-priority").click();
  dialog = page.getByRole("dialog");
  const items = dialog.getByTestId("priority-item");
  const n = await items.count();
  for (let i = 0; i < n; i++) await dialog.getByRole("button", { name: `Move Analyst ${t} up` }).click();
  await expect(items.first()).toContainText(`Analyst ${t}`);
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByTestId("table-row").first()).toContainText(`Analyst ${t}`);
  await page.screenshot({ path: "test-results/step5-roles.png", fullPage: true });

  // set as default, then back, then delete
  await row.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Set as default" }).click();
  await expect(row).toContainText("Default");
  const member = page.getByTestId("table-row").filter({ hasText: "member" }).first();
  await member.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Set as default" }).click();
  await expect(row).not.toContainText("Default");
  await row.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Delete role" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Delete role" }).click();
  await expect(page.getByTestId("table-row").filter({ hasText: `analyst-${t}` })).toHaveCount(0);

  // configuration
  await page.goto(`${base}/authorization/configuration`);
  await expect(page.getByTestId("page-title")).toHaveText("Configuration");
  await expect(page.getByRole("heading", { name: /Multiple roles/ })).toBeVisible();

  // a custom role in an organization
  await page.goto(`${base}/organizations`);
  await page.getByTestId("create-organization").click();
  await page.getByRole("dialog").getByLabel("Name").fill(`Roles Org ${t}`);
  await page.getByRole("dialog").getByRole("button", { name: "Create organization" }).click();
  await page.getByRole("tab", { name: "Roles" }).click();
  await page.getByTestId("create-custom-role").click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Name", { exact: true }).fill("Owner");
  await expect(dialog.getByLabel("Slug")).toHaveValue("org-owner");
  await dialog.getByRole("button", { name: "Create role" }).click();
  await expect(page.getByTestId("table-row").filter({ hasText: "org-owner" })).toContainText("Custom role");
  await page.screenshot({ path: "test-results/step5-org-roles.png", fullPage: true });
});
