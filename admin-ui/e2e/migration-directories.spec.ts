import { expect, test, type Route } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";

/**
 * Migration → Directories (Directory Sync plan §7.4, §7.5, D-122). The first test reads env-a's real
 * tracker, which has no imported directory. The second routes the tracker's answers in the browser,
 * as `TrackerCutoverTest` checks the server sends them, to check what the page shows and sends; the
 * rehearsal's WorkOS stand-in with directories (P7.5) takes it to the real server.
 */
const LIST = "**/admin/realms/*/workos/dashboard/migration/directories";
const ONE = "**/admin/realms/*/workos/dashboard/migration/directories/directory_01E2E**";

function directory(over: Record<string, unknown> = {}) {
  return {
    object: "migration_directory",
    id: "directory_01E2E",
    name: "Acme Okta",
    type: "okta scim v2.0",
    organization_id: "org_01E2E",
    organization_name: "Acme Directory Rehearsal",
    status: "not_started",
    workos_url: "https://api.workos.com/scim/v2.0/e2ekey",
    new_url: "https://env-a.localhost:8443/scim/v2.0/e2ekey",
    idp_change: "base_url",
    token_status: "unknown",
    token_sources: [],
    users_mapped: 0,
    users_total: 3,
    groups_mapped: 0,
    groups_total: 1,
    mapping_running: false,
    contact_email: null,
    note: null,
    sent_at: null,
    verified_at: null,
    ...over,
  };
}

test.describe("migration directories", () => {
  test("env-a's tracker is empty", async ({ page }) => {
    await signIn(page, team().members["dashboard-admin"]!);
    const base = await openEnvironment(page);
    const listed = page.waitForResponse((r) => r.url().endsWith("/dashboard/migration/directories") && r.request().method() === "GET");
    await page.goto(`${base}/migration/directories`);
    expect((await listed).status()).toBe(200);
    await expect(page.getByText("No directories imported.")).toBeVisible();
    await expect(page.getByRole("button", { name: "Export CSV" })).toBeDisabled();
    await expect(page.getByTestId("skipped-directories")).toHaveCount(0);
  });

  test("the tracker: IdP change, token, status, contact, message, send", async ({ page }) => {
    let d = directory();
    const sent: Array<{ method: string; path: string; body: unknown }> = [];
    let tokenTries = 0;
    await page.route(LIST, (route) =>
      route.fulfill({ json: { object: "list", data: [d], skipped: [{ id: "directory_01GSUITE", message: "not supported: gsuite directory" }] } }),
    );
    await page.route(ONE, async (route: Route) => {
      const req = route.request();
      const path = new URL(req.url()).pathname.replace(/.*\/directories\/directory_01E2E/, "");
      const body = req.postData() ? JSON.parse(req.postData()!) : undefined;
      if (req.method() !== "GET") sent.push({ method: req.method(), path, body });
      if (req.method() === "PATCH") d = { ...d, ...body };
      if (path === "/send") d = { ...d, status: "sent", sent_at: "2026-12-18T10:00:00Z" };
      if (path === "/token") {
        if (tokenTries++ === 0) return route.fulfill({ status: 422, json: { code: "invalid_request", message: "WorkOS refused the token", errors: [{ field: "value", code: "invalid", message: "WorkOS refused this token for the directory" }] } });
        d = { ...d, token_status: "known", token_sources: ["entered"], mapping_running: true };
        return route.fulfill({ status: 201, json: d });
      }
      return route.fulfill({ json: { ...d, message: `Change the SCIM base URL to ${d.new_url}. Keep provisioning on.` } });
    });

    await signIn(page, team().members["dashboard-admin"]!);
    const base = await openEnvironment(page);
    await page.goto(`${base}/migration/directories`);
    await expect(page.getByTestId("skipped-directories")).toContainText("directory_01GSUITE");
    await page.getByText("Acme Directory Rehearsal").click();
    const detail = page.getByTestId("directory-detail");
    await expect(detail.getByTestId("idp-change")).toHaveText("The base URL only");
    await expect(detail).toContainText("https://env-a.localhost:8443/scim/v2.0/e2ekey");
    await expect(detail).toContainText("https://api.workos.com/scim/v2.0/e2ekey");
    await expect(detail.getByTestId("token-status")).toContainText("unknown");
    await expect(detail.getByTestId("it-message")).toContainText("e2ekey");
    // verified comes only from the IdP's first request: no button sets it
    await expect(detail.getByTestId("status-stepper").getByRole("button")).toHaveText(["Not started", "Sent", "URL changed"]);
    await expect(detail.getByRole("button", { name: /^Send to/ })).toBeDisabled();

    // the contact, then the message sent to them
    await detail.getByRole("button", { name: "Edit contact and note" }).click();
    await page.getByLabel("Contact email").fill("it@acme.test");
    await page.getByRole("button", { name: "Save changes" }).click();
    await expect(detail).toContainText("it@acme.test");
    await detail.getByRole("button", { name: "Send to it@acme.test" }).click();
    await expect(page.getByTestId("directory-counts")).toContainText("Sent1");
    await expect(detail).not.toContainText("Not yet");

    // the status set by hand
    await detail.getByRole("button", { name: "URL changed" }).click();
    await expect(page.getByTestId("directory-counts")).toContainText("URL changed1");

    // the IdP's token: WorkOS's refusal under the field, then accepted and never shown
    await detail.getByRole("button", { name: "Enter the IdP's token" }).click();
    await page.getByLabel("Bearer token").fill("wrong-token-e2e");
    await page.getByRole("button", { name: "Check and save" }).click();
    await expect(page.getByText("WorkOS refused this token for the directory")).toBeVisible();
    await page.getByLabel("Bearer token").fill("right-token-e2e");
    await page.getByRole("button", { name: "Check and save" }).click();
    await expect(detail.getByTestId("token-status")).toContainText("known");
    await expect(detail.getByTestId("token-status")).toContainText("entered");
    await expect(detail).toContainText("Mapping SCIM IDs");
    await expect(detail.getByRole("button", { name: "Enter the IdP's token" })).toHaveCount(0);
    await expect(page.getByText("right-token-e2e")).toHaveCount(0);

    expect(sent).toEqual([
      { method: "PATCH", path: "", body: { contact_email: "it@acme.test", note: null } },
      { method: "POST", path: "/send", body: undefined },
      { method: "PATCH", path: "", body: { status: "url_changed" } },
      { method: "POST", path: "/token", body: { value: "wrong-token-e2e" } },
      { method: "POST", path: "/token", body: { value: "right-token-e2e" } },
    ]);

    // verified (the IdP's first request): the stepper is gone, the CSV carries the row and no token
    d = { ...d, status: "verified", verified_at: "2026-12-18T11:00:00Z" };
    await page.reload(); // the URL keeps ?directory=, so the detail opens again
    await expect(page.getByTestId("directory-verified")).toBeVisible();
    await expect(page.getByTestId("status-stepper")).toHaveCount(0);
    const download = page.waitForEvent("download");
    await page.getByRole("button", { name: "Export CSV" }).click();
    const csv = await (await (await download).createReadStream()).toArray();
    const text = Buffer.concat(csv).toString("utf8");
    expect(text).toContain("directory_01E2E,Acme Directory Rehearsal,okta scim v2.0");
    expect(text).toContain(",verified,it@acme.test");
    expect(text).not.toContain("right-token-e2e");
  });

  test("group roles inferred from the imported memberships (D-123): shown, some confirmed", async ({ page }) => {
    const d = directory({ token_status: "known", token_sources: ["entered"] });
    let inferred: Record<string, unknown> = {
      mappings: [
        { group_id: "directory_group_01ADM", name: "Admins", role_slug: "admin", members: 2 },
        { group_id: "directory_group_01VIEW", name: "Viewers", role_slug: "viewer", members: 1 },
      ],
      memberships_changed: 1,
    };
    const sent: Array<{ method: string; path: string; body: unknown }> = [];
    await page.route(LIST, (route) => route.fulfill({ json: { object: "list", data: [d], skipped: [] } }));
    await page.route(ONE, async (route: Route) => {
      const req = route.request();
      const path = new URL(req.url()).pathname.replace(/.*\/directories\/directory_01E2E/, "");
      if (req.method() !== "GET") sent.push({ method: req.method(), path, body: req.postData() ? JSON.parse(req.postData()!) : undefined });
      if (path === "/role-mappings") {
        // the server empties the proposal once the directory maps a group
        inferred = { mappings: [], memberships_changed: 0 };
        return route.fulfill({ json: { ...d, inferred_roles: inferred, memberships_updated: 1 } });
      }
      return route.fulfill({ json: { ...d, message: "m", inferred_roles: inferred } });
    });

    await signIn(page, team().members["dashboard-admin"]!);
    const base = await openEnvironment(page);
    await page.goto(`${base}/migration/directories?directory=directory_01E2E`);
    const roles = page.getByTestId("directory-detail").getByTestId("inferred-roles");
    await expect(roles.getByTestId("inferred-role")).toHaveCount(2);
    await expect(roles.getByTestId("inferred-role").first()).toContainText("admin · 2 members");
    await expect(roles.getByTestId("inferred-roles-summary")).toHaveText("Confirming them all changes the roles of 1 membership.");
    await expect(roles.getByRole("link", { name: "Role assignment" })).toHaveAttribute("href", /\/directories\/directory_01E2E\/roles$/);

    await roles.getByLabel("Viewers").uncheck();
    await expect(roles.getByTestId("inferred-roles-summary")).toContainText("1 of 2 ticked.");
    await roles.getByRole("button", { name: "Confirm 1 of 2" }).click();
    await expect(page.getByText("1 group mapped, 1 membership updated")).toBeVisible();
    await expect(page.getByTestId("inferred-roles")).toHaveCount(0);
    expect(sent).toEqual([{ method: "POST", path: "/role-mappings", body: { group_ids: ["directory_group_01ADM"] } }]);
  });
});
