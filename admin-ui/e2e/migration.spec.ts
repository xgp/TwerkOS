import { existsSync, readFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";

/**
 * Migration rehearsal step 2 (migration plan §10) in the admin UI: connect the WorkOS source, upload
 * the password CSV and the connection file, run the import, and see the Migration pages fill.
 * Needs the rehearsal's emulator and env-m: stack/scripts/migration-rehearsal (seed.mjs, then
 * run.mjs prepare). Skipped when they are not there.
 */
const dir = new URL("../../local/migration-rehearsal/", import.meta.url);
const ready = existsSync(new URL("ids.json", dir));

test.describe("migration rehearsal in the admin UI", () => {
  test.skip(!ready, "run stack/scripts/migration-rehearsal/run.mjs prepare first");
  test.setTimeout(360_000);

  test("connect, upload, import, and the pages fill", async ({ page }) => {
    const ids = JSON.parse(readFileSync(new URL("ids.json", dir), "utf8"));
    const fixture = JSON.parse(readFileSync(new URL("fixture.json", dir), "utf8"));
    await signIn(page, team().members["dashboard-admin"]!);
    const base = await openEnvironment(page, "Migration rehearsal");

    // the section is in the navigation for a caller with manage-users and manage-realm
    await expect(page.getByTestId("nav-migration")).toBeVisible();
    await page.getByTestId("nav-migration").click();
    await expect(page.getByText("Connect a WorkOS environment")).toBeVisible();

    // WorkOS source: key (write-only), client ID, accept the key, SSO host
    await page.goto(`${base}/migration/source`);
    await page.getByRole("button", { name: "Connect", exact: true }).click();
    await page.getByLabel("WorkOS API key").fill(fixture.key);
    await page.getByLabel("WorkOS client ID").fill(ids.clientId);
    await page.getByLabel("SSO host").fill("sso-m.localhost");
    await page.getByLabel("Also accept this key as an API key of this environment").check();
    await page.getByRole("button", { name: "Test and save" }).click();
    await expect(page.getByTestId("key-last4")).toHaveText(`sk_…${fixture.key.slice(-4)}`);
    await expect(page.getByText(fixture.key)).toHaveCount(0);

    // uploads: the CSV from WorkOS support and the connection file
    await page.getByTestId("password-csv").setInputFiles(new URL("passwords.csv", dir).pathname);
    await expect(page.getByTestId("password-result")).toContainText(`${fixture.hashed} rows`);
    await page.getByTestId("connection-file").setInputFiles(new URL("connection-file.json", dir).pathname);
    await expect(page.getByTestId("connection-file-result")).toContainText("2 entries");

    // Data sync: start the import, wait for the live sync
    await page.goto(`${base}/migration/data`);
    const started = page.waitForResponse((r) => r.url().endsWith("/dashboard/migration/import") && r.request().method() === "POST");
    await page.getByTestId("start-import").click();
    expect((await started).status()).toBe(200);
    await page.goto(`${base}/migration`);
    await expect(page.getByTestId("migration-state")).toContainText("Live sync", { timeout: 300_000 });
    await expect(page.getByTestId("nav-migration-badge")).toContainText("Live sync");

    await page.goto(`${base}/migration/data`);
    // the 50 users, plus the user WorkOS makes for an invitation to a new address (D-70)
    await expect(page.getByTestId("step-users")).toContainText(`${fixture.users + 1} ok`);
    await expect(page.getByTestId("step-users")).toContainText("0 failed");
    await expect(page.getByTestId("step-memberships")).toBeVisible();

    // SSO connections: both, with the URL each IdP admin adds on the SSO host
    await page.goto(`${base}/migration/sso`);
    await page.getByText("Acme Rehearsal").first().click();
    await expect(page.getByTestId("connection-detail")).toContainText(ids.acs);
    await expect(page.getByTestId("it-message")).toContainText(ids.acs);

    // Directories (Directory Sync plan §7.4, §7.5): the stand-in's SCIM directory on Acme, imported
    // with its users and groups, its row on the real server's tracker before the IdP changes anything
    const dirKey = "acmeRehearsalOkta01"; // fixture.mjs DIR_KEY
    await page.goto(`${base}/migration/directories`);
    await expect(page.getByTestId("directory-counts")).toBeVisible();
    await page.getByText("Acme Rehearsal").first().click();
    const directory = page.getByTestId("directory-detail");
    await expect(directory.getByTestId("idp-change")).toHaveText("The base URL only");
    await expect(directory).toContainText(`https://env-m.localhost:8443/scim/v2.0/${dirKey}`);
    await expect(directory).toContainText(`:4100/scim/v2.0/${dirKey}`);
    await expect(directory.getByTestId("token-status")).toContainText("checked on first use");
    // four Acme members and the user WorkOS had no AuthKit user for; Admins and Engineering
    await expect(directory).toContainText("0 of 5");
    await expect(directory).toContainText("Groups 0 of 2");
    await expect(directory.getByTestId("status-stepper")).toBeVisible();
    await expect(directory.getByTestId("it-message")).toContainText(`https://env-m.localhost:8443/scim/v2.0/${dirKey}`);

    // Applications: the app, the webhook receiver, the Events API consumers
    await page.goto(`${base}/migration/apps`);
    await expect(page.getByText("Rehearsal app")).toBeVisible();
    await expect(page.getByText("Events API consumers")).toBeVisible();

    // Cutover: the checklist is there and start is held back by the freeze and DNS
    await page.goto(`${base}/migration/cutover`);
    await expect(page.getByTestId("checklist")).toContainText("Configuration freeze acknowledged");
    await expect(page.getByTestId("start-cutover")).toBeDisabled();
    await page.screenshot({ path: new URL("admin-ui-cutover.png", dir).pathname, fullPage: true });
  });
});
