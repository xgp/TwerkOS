import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";

test("organizations: create, domain, policies, invite, members, delete", async ({ page }) => {
  test.setTimeout(120_000);
  const t = Date.now().toString(36);
  const name = `PW Org ${t}`;
  const domain = `pw-${t}.com`;
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page);
  await page.goto(`${base}/organizations`);
  await expect(page.getByTestId("page-title")).toHaveText("Organizations");

  // create, with a domain that is verified at once
  await page.getByTestId("create-organization").click();
  const create = page.getByRole("dialog");
  await create.getByLabel("Name").fill(name);
  await create.getByLabel("Domain").fill("acme.test");
  await create.getByRole("button", { name: "Create organization" }).click();
  await expect(create.getByText("Reserved domains such as .example and .test cannot be added")).toBeVisible();
  await create.getByLabel("Domain").fill(domain);
  await create.getByRole("button", { name: "Create organization" }).click();
  await expect(page.getByRole("heading", { name })).toBeVisible();
  await expect(page.getByText(domain).first()).toBeVisible();

  // a second domain from Settings
  await page.getByRole("tab", { name: "Settings" }).click();
  await page.getByTestId("add-domain").click();
  await page.getByRole("dialog").getByLabel("Domain").fill(`second-${domain}`);
  await page.getByRole("dialog").getByRole("button", { name: "Add domain" }).click();
  await expect(page.getByTestId("domain-row")).toHaveCount(2);
  await expect(page.getByTestId("domain-row").filter({ hasText: `second-${domain}` })).toContainText("Verified");

  // both policies and JIT
  await page.getByRole("tab", { name: "Features" }).click();
  await page.getByTestId("edit-domain-policy").click();
  let dialog = page.getByRole("dialog");
  await dialog.getByTestId("auto-membership").check();
  await dialog.getByTestId("method-magic-auth").uncheck();
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(dialog).toHaveCount(0);
  const domainCard = page.locator("section").filter({ hasText: "Domain policy" });
  await expect(domainCard).toContainText("Automatic membership");
  await expect(domainCard).toContainText("Enabled");
  await expect(domainCard).not.toContainText("Magic Auth");

  await page.getByTestId("edit-organization-policy").click();
  dialog = page.getByRole("dialog");
  await dialog.getByTestId("guest-sso").check();
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(page.locator("section").filter({ hasText: "Organization policy" })).toContainText("Required");

  await page.getByTestId("configure-jit").click();
  await page.getByRole("dialog").getByTestId("sso-jit").uncheck();
  await page.getByRole("dialog").getByRole("button", { name: "Save changes" }).click();
  await expect(page.locator("section").filter({ hasText: "User provisioning" })).toContainText("Disabled");
  await page.screenshot({ path: "test-results/step3-features.png", fullPage: true });

  // invite an address with no account: Pending in Users, Pending in Invites; resend; revoke
  const invitee = `invitee-${t}@example.com`;
  await page.getByRole("tab", { name: "Invites" }).click();
  await page.getByTestId("invite-user").click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Email address").fill(invitee);
  await dialog.getByRole("button", { name: "Send invite" }).click();
  await expect(page.getByTestId("table-row").filter({ hasText: invitee })).toContainText("Pending");
  await page.getByRole("tab", { name: "Users" }).click();
  const pendingRow = page.getByTestId("table-row").filter({ hasText: invitee });
  await expect(pendingRow).toContainText("Pending");
  await pendingRow.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Resend invitation" }).click();
  await pendingRow.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Revoke invitation" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Revoke" }).click();
  await expect(page.getByTestId("table-row").filter({ hasText: invitee })).toHaveCount(0);
  await page.getByRole("tab", { name: "Invites" }).click();
  await expect(page.getByTestId("table-row").filter({ hasText: invitee })).toContainText("Revoked");

  // add an existing user, change the role, deactivate
  await page.getByRole("tab", { name: "Users" }).click();
  await page.getByTestId("add-user").click();
  dialog = page.getByRole("dialog");
  await dialog.getByLabel("Search users").fill("nobody@example.test");
  await dialog.getByTestId("user-results").getByText("nobody@example.test").click();
  await expect(dialog.getByTestId("user-chip")).toHaveCount(1);
  await dialog.getByRole("button", { name: "Add user" }).click();
  const row = page.getByTestId("table-row").filter({ hasText: "nobody@example.test" });
  await expect(row).toContainText("Active");
  await expect(row).toContainText("Member");
  await row.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Edit membership role" }).click();
  dialog = page.getByRole("dialog");
  await dialog.getByText("Admin", { exact: true }).click();
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(row).toContainText("Admin");
  await row.getByTestId("row-menu").click();
  await page.getByRole("menuitem", { name: "Deactivate membership" }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Deactivate" }).click();
  await expect(row).toContainText("Inactive");
  await page.screenshot({ path: "test-results/step3-users.png", fullPage: true });

  // setup link: shown once
  await page.getByRole("tab", { name: "Features" }).click();
  await page.getByTestId("invite-contact").click();
  // Directory Sync is offered beside SSO and Domain Verification (P5.4), off by default
  await expect(page.getByTestId("intent-dsync")).not.toBeChecked();
  await page.getByTestId("intent-dsync").check();
  await page.getByTestId("setup-next").click();
  await expect(page.getByTestId("setup-link")).toContainText("/portal/launch/");
  await page.keyboard.press("Escape");
  await page.getByTestId("invite-contact").click();
  await expect(page.getByRole("dialog")).toContainText("will expire on");
  await expect(page.getByRole("dialog")).toContainText("Domain Verification, Single Sign-On and Directory Sync");
  await expect(page.getByTestId("setup-link")).toHaveCount(0);
  await page.getByRole("dialog").getByRole("button", { name: "Done" }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);

  // delete, with the phrase
  await page.getByRole("tab", { name: "Settings" }).click();
  await page.getByTestId("delete-organization").click();
  const confirm = page.getByRole("alertdialog");
  await expect(confirm.getByRole("button", { name: "Delete organization" })).toBeDisabled();
  await page.getByTestId("confirm-phrase").fill("DELETE ORGANIZATION");
  await confirm.getByRole("button", { name: "Delete organization" }).click();
  await expect(page.getByTestId("page-title")).toHaveText("Organizations");
  await page.getByTestId("table-search").fill(name);
  await expect(page.getByTestId("table-empty")).toBeVisible();
});

test("organizations: a Support Viewer reads an organization and sees no write controls", async ({ page }) => {
  await signIn(page, team().members["dashboard-support-viewer"]!);
  const base = await openEnvironment(page);
  await page.goto(`${base}/organizations`);
  await page.getByTestId("table-search").fill("Acme");
  await page.getByTestId("table-row").filter({ hasText: "Acme" }).first().click();
  await expect(page.getByRole("heading", { name: "Acme" })).toBeVisible();
  for (const tab of ["Features", "Users", "Invites", "Roles", "Settings"]) {
    await page.getByRole("tab", { name: tab }).click();
    await expect(page.locator("[data-write]")).toHaveCount(0);
  }
  await page.getByRole("tab", { name: "Users" }).click();
  await expect(page.getByTestId("table-row").first()).toBeVisible();
});
