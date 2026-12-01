import { readFileSync } from "node:fs";
import { expect, type Page } from "@playwright/test";

/** The team members `bin/poc setup` creates; their password is in the untracked local/stack.json. */
export function team() {
  const stack = JSON.parse(readFileSync(new URL("../../local/stack.json", import.meta.url), "utf8"));
  return stack.team as { password: string; members: Record<string, string> };
}

/** Opens the admin UI and signs in on the master realm's page. */
export async function signIn(page: Page, email: string) {
  await page.goto("");
  await page.waitForSelector("#username", { timeout: 20_000 });
  await page.fill("#username", email);
  if (await page.locator("#password").count()) {
    await page.fill("#password", team().password);
  } else {
    await page.click("#kc-login");
    await page.fill("#password", team().password);
  }
  await page.click("#kc-login");
  await expect(page.getByTestId("environment-switcher")).toBeVisible({ timeout: 20_000 });
}

/** Opens env-a and returns the environment's base path (/…/twerkos/environment_…). */
export async function openEnvironment(page: Page, name = "env-a"): Promise<string> {
  await page.getByTestId("environment-switcher").click();
  await page.getByTestId("environment-option").filter({ hasText: name }).click();
  await expect(page.getByTestId("environment-title")).toHaveText(name);
  return new URL(page.url()).pathname.replace(/\/get-started$/, "");
}

