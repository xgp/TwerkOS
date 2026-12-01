import { expect, test, type Page } from "@playwright/test";
import { signIn, team } from "./team";

const P1_ROUTES: Array<[string, string]> = [
  ["get-started", "Overview"],
  ["organizations", "Organizations"],
  ["users", "Users"],
  ["applications", "Applications"],
  ["authentication/methods", "Methods"],
  ["authentication/oauth-providers", "Providers"],
  ["authentication/features", "Features"],
  ["authorization", "Roles"],
  ["authorization/permissions", "Permissions"],
  ["authorization/configuration", "Configuration"],
  ["admin-portal", "Admin Portal"],
  ["domains", "Domains"],
  ["api-keys", "API Keys"],
  ["branding", "Branding"],
  ["emails", "Providers"],
  ["emails/configuration", "Configuration"],
  ["events", "Events"],
  ["webhooks", "Webhooks"],
];

async function environmentBase(page: Page, name: string): Promise<string> {
  await page.getByTestId("environment-switcher").click();
  await page.getByTestId("environment-option").filter({ hasText: name }).click();
  await expect(page.getByTestId("environment-title")).toHaveText(name);
  return new URL(page.url()).pathname.replace(/\/get-started$/, "");
}

test("an Admin signs in, the switcher lists env-a to env-d and searches", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  await expect(page).toHaveURL(/\/realms\/master\/twerkos\/environment_[0-9A-Z]+\/get-started$/);
  await page.getByTestId("environment-switcher").click();
  const names = await page.getByTestId("environment-option").allTextContents();
  for (const env of ["env-a", "env-b", "env-c", "env-d"]) expect(names.some((n) => n.includes(env))).toBe(true);
  await page.getByLabel("Search environments").fill("env-c");
  await expect(page.getByTestId("environment-option")).toHaveCount(1);
  await page.keyboard.press("Escape");
  await environmentBase(page, "env-b");
  await expect(page.getByTestId("permissions")).toContainText("manage_realm");
  await page.screenshot({ path: "test-results/step2-overview-light.png" });
});

test("every P1 route renders in the shell; out-of-scope items are absent", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await environmentBase(page, "env-a");
  for (const [path, title] of P1_ROUTES) {
    await page.goto(`${base}/${path}`);
    await expect(page.getByTestId("page-title")).toHaveText(title === "Overview" ? "Overview" : title);
  }
  const nav = await page.getByRole("navigation", { name: "Main" }).textContent();
  for (const out of ["Agents", "Radar", "Audit Logs", "Feature Flags", "Pipes", "Vault", "Actions", "IdP Attributes", "Test SSO"]) {
    expect(nav).not.toContain(out);
  }
  await page.goto(`${base}/organizations`);
  await expect(page.locator("[data-write]")).toHaveCount(1);
  await page.screenshot({ path: "test-results/step2-organizations-admin.png" });
});

test("a Support Viewer sees every route and no write controls", async ({ page }) => {
  await signIn(page, team().members["dashboard-support-viewer"]!);
  const base = await environmentBase(page, "env-a");
  const perms = await page.getByTestId("permissions").textContent();
  expect(perms).toContain("view_users");
  expect(perms).not.toContain("manage_realm");
  for (const [path] of P1_ROUTES) {
    await page.goto(`${base}/${path}`);
    await expect(page.getByTestId("page-title")).toBeVisible();
    await expect(page.locator("[data-write]")).toHaveCount(0);
  }
  await page.getByTestId("team-menu").click();
  await expect(page.getByText("Invite team members")).toHaveCount(0);
  await expect(page.getByTestId("team-summary")).toContainText("Support Viewer");
});

test("components: the type-to-confirm dialog, the form dialog and dark mode", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await environmentBase(page, "env-a");
  await page.setViewportSize({ width: 1280, height: 1700 }); // the page scrolls inside <main>
  await page.goto(`${base}/_ui`);
  await expect(page.getByTestId("table-row")).toHaveCount(10);
  await page.getByTestId("page-next").click();
  await page.getByTestId("table-search").fill("Acme");
  await expect(page.getByTestId("table-row").first()).toContainText("Acme");
  await page.getByTestId("table-search").fill("");
  await page.screenshot({ path: "test-results/step2-components-light.png" });

  await page.getByRole("button", { name: "Delete organization" }).first().click();
  const confirm = page.getByRole("alertdialog");
  await expect(confirm.getByRole("button", { name: "Delete organization" })).toBeDisabled();
  await page.getByTestId("confirm-phrase").fill("DELETE ORGANIZATION");
  await expect(confirm.getByRole("button", { name: "Delete organization" })).toBeEnabled();
  await page.screenshot({ path: "test-results/step2-confirm.png" });
  await page.keyboard.press("Escape");

  await page.getByRole("button", { name: "Edit policy" }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByRole("button", { name: "Save changes" })).toBeDisabled();
  await dialog.getByLabel("Domain").fill("not a domain");
  await dialog.getByRole("button", { name: "Save changes" }).click();
  await expect(dialog.getByText("Invalid domain")).toBeVisible();
  await page.screenshot({ path: "test-results/step2-dialog-error.png" });
  await page.keyboard.press("Escape");

  await page.getByTestId("account-menu").click();
  await page.getByTestId("appearance-dark").click();
  await expect(page.locator("html")).toHaveClass(/dark/);
  await page.keyboard.press("Escape");
  await expect(page.getByRole("button", { name: "Secondary" })).toHaveCSS("background-color", "rgb(11, 11, 12)");
  await page.screenshot({ path: "test-results/step2-components-dark.png" });
  await page.getByTestId("account-menu").click();
  await page.getByTestId("appearance-system").click();
});

test("a deep link survives a reload (SPA fallback and session restore)", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await environmentBase(page, "env-a");
  await page.goto(`${base}/authentication/features`);
  await page.reload();
  await expect(page.getByTestId("page-title")).toHaveText("Features", { timeout: 20_000 });
});

test("sections with sub-pages open a second column; the main navigation lists sections only", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await environmentBase(page, "env-a");
  await page.getByTestId("nav-authentication").click();
  await expect(page).toHaveURL(new RegExp(`${base}/authentication/analytics$`));
  const column = page.getByTestId("section-column");
  await expect(column).toContainText("Authentication");
  await expect(column.getByRole("link", { name: "Providers" })).toBeVisible();
  await expect(column).toContainText("Related");
  const main = page.getByRole("navigation", { name: "Main" });
  await expect(main.getByRole("link", { name: "Methods" })).toHaveCount(0);
  await expect(main.getByTestId("nav-authentication")).toHaveAttribute("aria-current", "page");
  await column.getByRole("link", { name: "Providers" }).click();
  await expect(page.getByTestId("page-title")).toHaveText("Providers");
  await page.screenshot({ path: "test-results/step2-section-column.png" });
  await page.getByTestId("nav-organizations").click();
  await expect(page.getByTestId("section-column")).toHaveCount(0);
});

test("the navigation hides with the toggle next to the logo and stays hidden after a reload", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  await expect(page.getByTestId("sidebar")).toBeVisible();
  await page.getByTestId("nav-toggle").click();
  await expect(page.getByTestId("sidebar")).toHaveCount(0);
  await page.screenshot({ path: "test-results/step2-nav-hidden.png" });
  await page.reload();
  await expect(page.getByTestId("environment-switcher")).toBeVisible({ timeout: 20_000 });
  await expect(page.getByTestId("sidebar")).toHaveCount(0);
  await page.getByTestId("nav-toggle").click();
  await expect(page.getByTestId("sidebar")).toBeVisible();
});

test("the team picker shows the team, its member count and the Admin's actions", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  await page.getByTestId("team-menu").click();
  await expect(page.getByTestId("team-summary")).toContainText("TwerkOS (local)");
  await expect(page.getByTestId("team-summary")).toContainText(/\d+ members?/);
  await expect(page.getByText("Invite team members")).toBeVisible();
  await expect(page.getByText("Team settings")).toBeVisible();
  await page.screenshot({ path: "test-results/step2-team-menu.png" });
});
