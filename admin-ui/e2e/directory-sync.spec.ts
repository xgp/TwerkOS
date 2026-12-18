import { readFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";
// @ts-expect-error the stack's plain-JS admin helper (local stack only)
import { kc } from "../../stack/setup/kc.mjs";

// env-c serves plain HTTP on localhost, so the spec's own SCIM requests need no certificate.
const stack = JSON.parse(readFileSync(new URL("../../local/stack.json", import.meta.url), "utf8"));
const ENV = stack.envs["env-c"] as { origin: string };
const D = "/admin/realms/env-c/workos/dashboard";

// the second test changes env-c's Directory Sync settings, which the first one's directory reads
test.describe.configure({ mode: "serial" });

async function scim(key: string, token: string, path: string, body: unknown) {
  const r = await fetch(`${ENV.origin}/scim/v2.0/${key}/${path}`, {
    method: "POST",
    headers: { authorization: `Bearer ${token}`, "content-type": "application/scim+json" },
    body: JSON.stringify(body),
  });
  if (r.status !== 201) throw new Error(`SCIM ${path} -> ${r.status} ${await r.text()}`);
  return r.json();
}

test("directory sync: set up from Features, users and groups, a directory user, roles, attributes, tokens, settings, events, delete", async ({ page }) => {
  test.setTimeout(120_000);
  const t = Date.now().toString(36);
  const org = await kc("POST", `${D}/organizations`, { name: `PW Dsync ${t}` });
  try {
    await signIn(page, team().members["dashboard-admin"]!);
    const base = await openEnvironment(page, "env-c");
    await page.goto(`${base}/organizations/${org.id}`);

    // no directory yet: Set up makes one in TwerkOS and opens it
    const card = page.locator("section").filter({ hasText: "Directory Sync" });
    await expect(card).toContainText("set up a SCIM directory");
    await page.getByTestId("set-up-directory").click();
    const dialog = page.getByRole("dialog");
    await dialog.getByTestId("directory-type-select").selectOption("okta scim v2.0");
    await dialog.getByRole("button", { name: "Create directory" }).click();
    await expect(page.getByRole("heading", { name: `PW Dsync ${t}` })).toBeVisible();
    await expect(page.getByTestId("directory-type")).toHaveText("Okta SCIM v2.0");
    await expect(page.getByText("Unlinked")).toBeVisible();
    await expect(page.getByTestId("table-empty")).toContainText("provisions them");
    const dirId = page.url().split("/").pop()!;

    // the IdP provisions two users and a group of one
    const dir = await kc("GET", `${D}/directories/${dirId}`);
    const { value: token } = await kc("POST", `${D}/directories/${dirId}/tokens`);
    const user = (email: string, given: string) => ({
      schemas: ["urn:ietf:params:scim:schemas:core:2.0:User"],
      userName: email,
      // an Okta directory takes only an Okta user ID: 00u and 17 letters or digits (D-113)
      externalId: `00u${(given + t).padEnd(17, "0").slice(0, 17)}`,
      name: { givenName: given, familyName: "Tester" },
      emails: [{ value: email, primary: true, type: "work" }],
      active: true,
    });
    const ada = await scim(dir.external_key, token, "Users", user(`ada-${t}@example.com`, "Ada"));
    await scim(dir.external_key, token, "Users", user(`bob-${t}@example.com`, "Bob"));
    await scim(dir.external_key, token, "Groups", {
      schemas: ["urn:ietf:params:scim:schemas:core:2.0:Group"],
      displayName: "Engineering",
      members: [{ value: ada.id }],
    });

    // Users tab: both, newest first, searchable
    await page.reload();
    await expect(page.getByText("Linked")).toBeVisible();
    await expect(page.getByRole("tab", { name: "Users · 2" })).toBeVisible();
    await expect(page.getByTestId("table-row")).toHaveCount(2);
    await expect(page.getByTestId("table-row").first()).toContainText("Bob Tester");
    await page.getByPlaceholder("Search by name or email").fill("ada-");
    await expect(page.getByTestId("table-row")).toHaveCount(1);

    // Groups tab: the group and its member count, which opens the Users tab filtered to it
    await page.getByRole("tab", { name: "Groups · 1" }).click();
    await expect(page.getByTestId("table-row")).toContainText("Engineering");
    await page.getByTestId("group-members").click();
    await expect(page.getByTestId("group-filter")).toBeVisible();
    await expect(page.getByTestId("table-row")).toHaveCount(1);
    await expect(page.getByTestId("table-row")).toContainText("Ada Tester");

    // a directory user: profile, groups, custom attributes, SCIM record, link to the user
    await page.getByTestId("table-row").click();
    await expect(page.getByRole("heading", { name: "Ada Tester" })).toBeVisible();
    await expect(page.locator("section").filter({ hasText: "Groups" }).getByTestId("table-row")).toContainText("Engineering");
    await expect(page.getByTestId("json-viewer").last()).toContainText(`ada-${t}@example.com`);
    await expect(page.getByTestId("environment-user")).toHaveText(/^user_/);
    const adaUserId = (await page.getByTestId("environment-user").textContent())!.trim();

    // the Features card shows the counts
    await page.goto(`${base}/organizations/${org.id}`);
    await expect(page.getByTestId("directory-user-count")).toHaveText("2 users");
    await expect(page.getByTestId("directory-group-count")).toHaveText("1 group");
    await page.screenshot({ path: "test-results/dsync-features.png", fullPage: true });

    // Role assignment: the default role shown; mapping the group gives its member the role
    const roles = await kc("GET", `${D}/organizations/${org.id}/roles`);
    const defaultRole = roles.data.find((r: { default: boolean }) => r.default);
    const other = roles.data.find((r: { default: boolean }) => !r.default);
    await page.goto(`${base}/directories/${dirId}/roles`);
    await expect(page.getByTestId("default-role")).toHaveText(defaultRole.name);
    await page.getByTestId("group-role-select").selectOption(other.slug);
    await expect(page.getByTestId("toast").filter({ hasText: "1 membership updated" })).toBeVisible();
    const groups = await kc("GET", `${D}/directories/${dirId}/groups`);
    expect(groups.data[0].role_slug).toBe(other.slug);
    await page.getByRole("tab", { name: "Groups · 1" }).click();
    await expect(page.getByTestId("table-row")).toContainText(other.slug);

    // the organization's Users tab: both members directory managed, linked to the directory; the
    // role is the directory's now, so not editable; removing one is refused with WorkOS's message
    await page.goto(`${base}/organizations/${org.id}/users`);
    const adaRow = page.getByTestId("table-row").filter({ hasText: `ada-${t}@example.com` });
    await expect(page.getByTestId("directory-managed")).toHaveCount(2);
    await expect(adaRow.getByTestId("directory-managed").locator("a")).toHaveAttribute("href", new RegExp(`/directories/${dirId}$`));
    await adaRow.getByTestId("row-menu").click();
    await expect(page.getByRole("menuitem", { name: "View user details" })).toBeVisible();
    await expect(page.getByRole("menuitem", { name: "Edit membership role" })).toHaveCount(0);
    await page.getByRole("menuitem", { name: "Remove from organization" }).click();
    await page.getByRole("alertdialog").getByRole("button", { name: "Remove" }).click();
    await expect(page.getByRole("alertdialog")).toContainText("A directory-managed organization membership cannot be deleted");
    await page.keyboard.press("Escape");
    await expect(page.getByTestId("table-row")).toHaveCount(2);

    // the user's page: the membership with the badge, the role not editable there either
    await page.goto(`${base}/users/${adaUserId}`);
    const membership = page.locator("section").filter({ hasText: "Organization memberships" }).getByTestId("table-row");
    await expect(membership.getByTestId("directory-managed")).toBeVisible();
    await membership.getByTestId("row-menu").click();
    await expect(page.getByRole("menuitem", { name: "Remove membership" })).toBeVisible();
    await expect(page.getByRole("menuitem", { name: "Edit membership role" })).toHaveCount(0);
    await page.keyboard.press("Escape");
    await membership.getByTestId("directory-managed").locator("a").click();
    await expect(page).toHaveURL(new RegExp(`/directories/${dirId}`));
    await page.goto(`${base}/directories/${dirId}/roles`);

    // Attributes: an override of this directory, saved and shown among the mappings it applies
    const dept = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:department";
    await page.getByRole("tab", { name: "Attributes" }).click();
    await page.getByTestId("add-override").click();
    await page.getByTestId("override-name").fill("department");
    await page.getByTestId("override-path").fill(dept);
    await page.getByTestId("save-overrides").click();
    await expect(page.getByTestId("toast").filter({ hasText: "Attribute mappings saved" })).toBeVisible();
    await expect(page.getByTestId("table-row").filter({ hasText: "department" })).toContainText("This directory");
    expect((await kc("GET", `${D}/directories/${dirId}`)).custom_attributes).toEqual([{ name: "department", path: dept }]);

    // Tokens: the one the spec made, a second shown once, the limit of two, a revoke
    await page.getByRole("tab", { name: "Tokens" }).click();
    await expect(page.getByTestId("table-row")).toHaveCount(1);
    await expect(page.getByTestId("masked-secret")).toHaveText(`se_…${token.slice(-3)}`);
    await page.getByTestId("generate-token").click();
    await expect(page.getByTestId("secret-value")).toHaveText(/^se_[A-Za-z0-9]{25}$/);
    await page.getByRole("button", { name: "Done" }).click();
    await expect(page.getByTestId("table-row")).toHaveCount(2);
    await expect(page.getByTestId("generate-token")).toBeDisabled();
    await expect(page.getByTestId("token-limit")).toBeVisible();
    await page.getByTestId("table-row").first().getByTestId("row-menu").click();
    await page.getByRole("menuitem", { name: "Revoke" }).click();
    await page.getByRole("alertdialog").getByRole("button", { name: "Revoke" }).click();
    await expect(page.getByTestId("table-row")).toHaveCount(1);
    await expect(page.getByTestId("generate-token")).toBeEnabled();
    expect((await kc("GET", `${D}/directories/${dirId}/tokens`)).data).toHaveLength(1);

    // Settings: a new name and type; a switch turned off and read back
    await page.getByRole("tab", { name: "Settings" }).click();
    await expect(page.getByTestId("switch-adopt_federated_users")).toHaveText("On");
    await page.getByTestId("edit-directory").click();
    await page.getByRole("dialog").getByTestId("directory-name").fill(`PW Dsync ${t} renamed`);
    await page.getByRole("dialog").getByTestId("directory-type-select").selectOption("generic scim v2.0");
    await page.getByRole("dialog").getByRole("button", { name: "Save changes" }).click();
    await expect(page.getByRole("heading", { name: `PW Dsync ${t} renamed` })).toBeVisible();
    await expect(page.getByTestId("setting-type")).toHaveText("Custom SCIM v2.0");
    await page.getByTestId("edit-switches").click();
    await page.getByRole("dialog").getByTestId("toggle-adopt_federated_users").uncheck();
    await page.getByRole("dialog").getByRole("button", { name: "Save changes" }).click();
    await expect(page.getByTestId("switch-adopt_federated_users")).toHaveText("Off");
    const changed = await kc("GET", `${D}/directories/${dirId}`);
    expect([changed.name, changed.type, changed.adopt_federated_users, changed.enabled]).toEqual([`PW Dsync ${t} renamed`, "generic scim v2.0", false, true]);

    // Events: this directory's dsync.* events only
    await page.getByRole("tab", { name: "Events" }).click();
    await expect(page.getByTestId("event-row").first()).toBeVisible();
    const names = await page.getByTestId("event-row").locator(".font-mono").allTextContents();
    expect(names.every((n) => n.startsWith("dsync."))).toBe(true);
    for (const n of ["dsync.activated", "dsync.user.created", "dsync.group.created", "dsync.token.revoked"]) expect(names).toContain(n);

    // Delete: the typed phrase, back to the organization, which can set up a directory again
    await page.getByRole("tab", { name: "Delete" }).click();
    await page.getByTestId("delete-directory").click();
    const confirm = page.getByRole("alertdialog");
    await expect(confirm.getByRole("button", { name: "Delete directory" })).toBeDisabled();
    await confirm.getByTestId("confirm-phrase").fill("DELETE DIRECTORY");
    await confirm.getByRole("button", { name: "Delete directory" }).click();
    await expect(page).toHaveURL(new RegExp(`/organizations/${org.id}$`));
    await expect(page.locator("section").filter({ hasText: "Directory Sync" })).toContainText("set up a SCIM directory");
    await kc("GET", `${D}/directories/${dirId}`, undefined, { ok: [404] });

    // the Events page, which the tab shares, still lists every event of the environment
    await page.goto(`${base}/events`);
    await expect(page.getByTestId("export-csv")).toBeVisible();
    await expect(page.getByTestId("event-row").first()).toBeVisible();
    const all = await page.getByTestId("event-row").locator(".font-mono").allTextContents();
    expect(all).toContain("dsync.deleted");
    expect(all.some((n) => !n.startsWith("dsync."))).toBe(true);
  } finally {
    await kc("DELETE", `${D}/organizations/${org.id}`, { confirm: "DELETE ORGANIZATION" }, { ok: [204, 404] });
  }
});

test("directory sync: the environment's settings page, and dsync.* among the event types", async ({ page }) => {
  const before = await kc("GET", `${D}/directory-sync/settings`);
  try {
    await signIn(page, team().members["dashboard-admin"]!);
    const base = await openEnvironment(page, "env-c");
    await page.goto(`${base}/authentication/directory-sync`);
    await expect(page.getByRole("heading", { name: "Directory Sync" })).toBeVisible();

    // inactive users: keep, read back through the API
    await page.getByTestId("manage-inactive-users").click();
    await page.getByRole("dialog").getByTestId("inactive-keep").check();
    await page.getByRole("dialog").getByRole("button", { name: "Save changes" }).click();
    await expect(page.locator("section").filter({ hasText: "Inactive users" })).toContainText("Keep");
    expect((await kc("GET", `${D}/directory-sync/settings`)).inactive_users).toBe("keep");

    // custom attributes: a predefined name with its default path, and one with a path
    const name = Object.keys(before.predefined_custom_attributes)[0]!;
    const costCenter = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:costCenter";
    await page.getByTestId("add-mapping").click();
    await page.getByTestId("mapping-name").last().fill(name);
    await page.getByTestId("add-mapping").click();
    await page.getByTestId("mapping-name").last().fill("cost_center");
    await page.getByTestId("mapping-path").last().fill(costCenter);
    const put = page.waitForResponse((r) => r.url().endsWith("/directory-sync/settings") && r.request().method() === "PUT");
    await page.getByTestId("save-mappings").click();
    expect((await put).status()).toBe(200);
    await expect(page.getByTestId("save-mappings")).toBeDisabled();
    const saved = await kc("GET", `${D}/directory-sync/settings`);
    expect(saved.custom_attributes.slice(-2)).toEqual([{ name }, { name: "cost_center", path: costCenter }]);

    // a name that is not predefined needs a path: refused, and the page says why
    await page.getByTestId("add-mapping").click();
    await page.getByTestId("mapping-name").last().fill("not_predefined");
    await page.getByTestId("save-mappings").click();
    await expect(page.getByRole("alert")).toBeVisible();

    // dsync.* in the Events page's types; the webhook dialog's without the token events
    const types: string[] = (await kc("GET", `${D}/events/types`)).data;
    expect(types).toEqual(expect.arrayContaining(["dsync.activated", "dsync.user.created", "dsync.group.user_added", "dsync.token.created"]));
    const groups: Record<string, string[]> = (await kc("GET", `${D}/webhooks/event-types`)).groups;
    expect(groups.dsync).toContain("dsync.deleted");
    expect(groups.dsync).not.toContain("dsync.token.created");
  } finally {
    await kc("PUT", `${D}/directory-sync/settings`, { inactive_users: before.inactive_users, custom_attributes: before.custom_attributes });
  }
});
