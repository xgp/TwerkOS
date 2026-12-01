import { readFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { openEnvironment, signIn, team } from "./team";
// @ts-expect-error a plain ES module of the conformance suite
import { receiver } from "../../conformance/lib/hook-receiver.mjs";
// @ts-expect-error a plain ES module of the stack setup
import { createUser, kc } from "../../stack/setup/kc.mjs";

// Step 9: Webhooks (a test event delivered to a receiver on this machine, disable), Configure
// manually through Phase Two's SSO wizard against the stand-in corporate IdP (realm corp), Emails,
// Admin Portal settings and Domains. env-b, so no spec renames a shared environment.
const stack = JSON.parse(readFileSync(new URL("../../local/stack.json", import.meta.url), "utf8"));
void stack;

test.describe.configure({ mode: "serial" });

test("webhooks: a test event is delivered, and a disabled endpoint receives nothing", async ({ page }) => {
  test.setTimeout(120_000);
  const hook = await receiver();
  try {
    await signIn(page, team().members["dashboard-admin"]!);
    const base = await openEnvironment(page, "env-b");
    await page.goto(`${base}/webhooks`);
    await page.getByTestId("create-endpoint").click();
    const url = hook.url(`/e2e-${Date.now()}`);
    await page.getByLabel("Endpoint URL").fill(url);
    await page.getByTestId("group-user").click();
    await page.getByRole("button", { name: "Create endpoint" }).last().click();
    await expect(page.getByRole("heading", { name: url })).toBeVisible();

    // Send Test Event shows the sample, then sends it marked test
    await page.getByTestId("send-test-event").click();
    await page.getByTestId("test-event-type").selectOption("user.created");
    await expect(page.getByTestId("json-viewer")).toContainText('"event": "user.created"');
    await page.getByRole("button", { name: "Send" }).click();
    await expect(page.getByTestId("toast").getByText("Test event sent")).toBeVisible();
    await page.getByTestId("mode-test").click();
    const row = page.getByTestId("delivery-row").first();
    await expect(row).toContainText("Delivered", { timeout: 30_000 });
    await row.click();
    await expect(page.getByTestId("delivery-detail")).toContainText("HTTP 200 OK");
    await expect(page.getByTestId("delivery-detail")).toContainText("Delivery Attempt 1");
    const got = await hook.wait(1, (r: { path: string }) => r.path.startsWith("/e2e-"));
    expect(JSON.parse(got[0].body).event).toBe("user.created");
    expect(got[0].headers["workos-signature"]).toMatch(/^t=\d+, v1=[0-9a-f]{64}$/);

    // the secret is revealed on request
    await page.getByTestId("reveal-secret").click();
    await expect(page.getByTestId("signing-secret")).not.toContainText("•");

    // disabled: an event that happens meanwhile is never delivered; enabled again, the next one is
    await page.getByTestId("endpoint-actions").click();
    await page.getByRole("menuitem", { name: "Disable endpoint" }).click();
    await page.getByRole("button", { name: "Disable endpoint" }).click();
    await expect(page.getByTestId("toast").getByText("Endpoint disabled")).toBeVisible();
    await expect(page.getByTestId("send-test-event")).toBeDisabled();
    const tag = Date.now().toString(36);
    await createUser("env-b", { email: `wh-off-${tag}@example.com`, password: "Str0ng-and-l0ng-enough!" });
    await page.getByTestId("endpoint-actions").click();
    await page.getByRole("menuitem", { name: "Enable endpoint" }).click();
    await expect(page.getByTestId("toast").getByText("Endpoint enabled")).toBeVisible();
    await createUser("env-b", { email: `wh-on-${tag}@example.com`, password: "Str0ng-and-l0ng-enough!" });
    const live = await hook.wait(2, (r: { path: string }) => r.path.startsWith("/e2e-"));
    const bodies = live.map((r: { body: string }) => r.body);
    expect(bodies.some((b: string) => b.includes(`wh-on-${tag}`))).toBe(true);
    expect(bodies.some((b: string) => b.includes(`wh-off-${tag}`))).toBe(false);
    await page.getByTestId("mode-live").click();
    await expect(page.getByTestId("delivery-row").first()).toContainText("user.created");

    // delete with the phrase
    await page.getByTestId("endpoint-actions").click();
    await page.getByRole("menuitem", { name: "Delete endpoint" }).click();
    await page.getByTestId("confirm-phrase").fill("DELETE ENDPOINT");
    await page.getByRole("button", { name: "Delete endpoint" }).click();
    await expect(page.getByRole("heading", { name: "Webhooks" })).toBeVisible();
  } finally {
    await hook.close();
  }
});

test("Configure manually opens the SSO wizard; the connection made there shows Active", async ({ page, context }) => {
  test.setTimeout(180_000);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-b");
  const name = `Wizard ${Date.now().toString(36)}`;
  await page.goto(`${base}/organizations`);
  await page.getByTestId("create-organization").click();
  await page.getByLabel("Name").fill(name);
  await page.getByRole("button", { name: "Create organization" }).last().click();
  await expect(page.getByRole("heading", { name })).toBeVisible();

  await page.getByTestId("configure-manually").click();
  await page.getByTestId("idp-select").selectOption("saml/saml");
  const [wizard] = await Promise.all([context.waitForEvent("page"), page.getByRole("button", { name: "Open setup wizard" }).click()]);
  await wizard.waitForURL(/\/wizard\/wizard\/saml\/saml\?org_id=/, { timeout: 30_000 });

  // the generic SAML steps: Next through the instructions, then the metadata URL of the stand-in
  // IdP as Keycloak reaches it, then create
  const metadata = "http://localhost:8080/realms/corp/protocol/saml/descriptor";
  for (let i = 0; i < 12; i++) {
    const field = wizard.getByPlaceholder("https://your-idp.example.com/metadata");
    if ((await field.isVisible().catch(() => false)) && !(await field.inputValue())) {
      await field.fill(metadata);
      await wizard.getByRole("button", { name: "Validate URL" }).click();
    }
    for (const box of await wizard.getByRole("checkbox").all()) if (!(await box.isChecked())) await box.check().catch(() => undefined);
    const create = wizard.getByRole("button", { name: /^(Create|Finish|Create Identity Provider|Create SAML Identity Provider)$/ });
    if (await create.isVisible().catch(() => false) && (await create.isEnabled())) {
      await create.click();
      break;
    }
    const next = wizard.getByRole("button", { name: /^(Next|Continue)$/ });
    await expect(next).toBeEnabled({ timeout: 15_000 });
    await next.click();
  }
  await expect(wizard.getByText(/Setup is complete/i).first()).toBeVisible({ timeout: 30_000 });
  if (process.env.WIZARD_SHOT) await wizard.screenshot({ path: process.env.WIZARD_SHOT });
  await wizard.close();

  await page.reload();
  await expect(page.getByTestId("view-connection")).toBeVisible({ timeout: 20_000 });
  await page.getByTestId("view-connection").click();
  await expect(page.getByText("Service Provider Details")).toBeVisible();
  await expect(page.getByText("Active", { exact: true }).first()).toBeVisible();
  await expect(page.getByTestId("config-incomplete")).toHaveCount(0);
  await expect(page.getByTestId("attribute-mapping")).toContainText("NameID");

  // tidy up: delete the connection (type the phrase)
  await page.getByTestId("connection-actions").click();
  await page.getByRole("menuitem", { name: "Delete connection" }).click();
  await page.getByTestId("confirm-phrase").fill("DELETE CONNECTION");
  await page.getByRole("button", { name: "Delete connection" }).click();
  await expect(page.getByRole("heading", { name })).toBeVisible();
});

test("emails, Admin Portal settings and Domains", async ({ page }) => {
  test.setTimeout(90_000);
  await signIn(page, team().members["dashboard-admin"]!);
  const base = await openEnvironment(page, "env-b");
  await page.goto(`${base}/emails/configuration`);
  await page.getByTestId("manage-emails").click();
  await page.getByTestId("email-magic_auth").uncheck();
  await page.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByTestId("toast").getByText("Saved")).toBeVisible();
  await expect(page.getByText("Disabled")).toBeVisible();
  await page.getByTestId("manage-emails").click();
  await page.getByTestId("email-magic_auth").check();
  await page.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByText("Disabled")).toHaveCount(0);

  await page.goto(`${base}/emails/providers`);
  await expect(page.getByText("mailpit:1025")).toBeVisible();

  await page.goto(`${base}/admin-portal`);
  await expect(page.getByTestId("not-yet-used").first()).toBeVisible();
  await page.getByTestId("edit-success-urls").click();
  await page.getByLabel("Single Sign-On").fill("ftp://nope");
  await page.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByText("Enter an http:// or https:// URL")).toBeVisible();
  const done = `https://app.example.com/sso-done-${Date.now().toString(36)}`;
  await page.getByLabel("Single Sign-On").fill(done);
  await page.getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByText(done)).toBeVisible();

  await page.goto(`${base}/domains`);
  await expect(page.getByTestId("domain-authkit")).toHaveText(/env-b/);
  await expect(page.getByTestId("domain-email")).toHaveText(/env-b/);
  // the stack's own kc helper, so it stays imported
  void kc;
});
