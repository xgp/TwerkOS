import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";
// @ts-expect-error a plain ES module of the stack setup
import { kc } from "../../stack/setup/kc.mjs";

// Step 11 (P2): Analytics, the JWT template editor, Emails → Events, Search, impersonation and the
// SSO connection's Sessions tab. env-a is read only here; settings are changed on env-b and restored.

test.describe.configure({ mode: "serial" });

test("analytics, email events and search", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-a");
  await page.goto(`${base}/authentication/analytics`);
  await expect(page.getByTestId("active-users-chart")).toBeVisible();
  await expect(page.getByText(/active: \d+ new/)).toBeVisible();
  // an invitation email on env-b, then its entry in Emails → Events
  const email = `log-${Date.now().toString(36)}@example.com`;
  await kc("POST", "/admin/realms/env-b/workos/dashboard/invitations", { email });
  const b = await openEnvironment(page, "env-b");
  await page.goto(`${b}/emails/events`);
  await expect(page.getByTestId("page-title")).toHaveText("Events");
  await expect(page.getByTestId("table-row").filter({ hasText: email })).toContainText("Submitted", { timeout: 20_000 });
  await openEnvironment(page, "env-a");
  // search finds an organization by name and opens it
  await page.getByTestId("global-search").fill("Initech");
  await page.getByTestId("search-result").filter({ hasText: "Initech" }).first().click();
  await expect(page).toHaveURL(/\/(users\/user_|organizations\/org_|sso\/connections\/conn_)/);
});

test("the SSO connection's Sessions tab lists sign-ins through it", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-a");
  await page.goto(`${base}/organizations`);
  await page.getByTestId("table-search").fill("Initech");
  await page.getByTestId("table-row").filter({ hasText: "Initech" }).first().click();
  await page.getByTestId("view-connection").click();
  await page.getByTestId("tab-sessions").click();
  await expect(page.getByTestId("table-row").first()).toContainText("Succeeded");
});

test("the JWT template editor saves and previews; an Admin impersonates a user", async ({ page, context }) => {
  test.setTimeout(90_000);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-b");
  try {
    await page.goto(`${base}/authentication/features`);
    await page.getByTestId("edit-jwt-template").click();
    await page.getByTestId("jwt-template-editor").fill('{"nick": "{{ user.first_name || \'Someone\' }}", "app": "{{ application.client_id }}"}');
    await page.getByTestId("preview-jwt-template").click();
    await expect(page.getByTestId("json-viewer")).toContainText('"app": "client_');
    await page.getByTestId("save-jwt-template").click();
    await expect(page.getByTestId("toast").getByText("JWT template saved")).toBeVisible();
    await page.getByTestId("jwt-template-editor").fill('{"sub": "x"}');
    await page.getByTestId("save-jwt-template").click();
    await expect(page.getByTestId("toast").getByText(/reserved claim/)).toBeVisible();

    // impersonation: on, then from a user's page, to the application's Initiate login URI
    await page.goto(`${base}/authentication/features`);
    await page.getByTestId("manage-impersonation").click();
    await page.getByTestId("impersonation-enabled").check();
    await page.getByRole("button", { name: "Save changes" }).click();
    await expect(page.getByTestId("toast").getByText("Saved")).toBeVisible();
    await page.goto(`${base}/users`);
    await page.getByTestId("table-row").first().click();
    await page.getByTestId("impersonate-user").click();
    await page.getByTestId("impersonation-reason").fill("Support ticket 7");
    const initiate = (await kc("GET", "/admin/realms/env-b/workos/dashboard/applications")).data[0].initiate_login_uri as string;
    const launched = context.waitForEvent("request", (r) => r.url().includes("/user_management/impersonate/"));
    const reached = context.waitForEvent("request", (r) => r.url().startsWith(initiate));
    await page.getByRole("button", { name: "Impersonate" }).click();
    expect((await launched).url()).toMatch(/^https:\/\/env-b\.localhost:8443\/user_management\/impersonate\//);
    await reached;
  } finally {
    await kc("PUT", "/admin/realms/env-b/workos/dashboard/settings/jwt-template", { template: "" });
    await kc("PUT", "/admin/realms/env-b/workos/dashboard/settings/impersonation", { enabled: false });
  }
});
