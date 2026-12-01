import { expect, test } from "@playwright/test";
import { signIn, team } from "./team";

// Screenshots for the look-and-feel review, in the dark scheme the WorkOS dashboard is usually seen in.
test.use({ colorScheme: "dark", viewport: { width: 1260, height: 1460 }, deviceScaleFactor: 1 });

test("review screenshots (dark)", async ({ page }) => {
  await signIn(page, team().members["dashboard-admin"]!);
  const base = new URL(page.url()).pathname.replace(/\/get-started$/, "");
  await page.goto(`${base}/_ui`);
  await expect(page.getByTestId("table-row").first()).toBeVisible();
  await page.screenshot({ path: "test-results/review-dark-components.png" });
  await page.goto(`${base}/authentication/oauth-providers`);
  await expect(page.getByTestId("section-column")).toBeVisible();
  await page.screenshot({ path: "test-results/review-dark-section.png" });
  await page.goto(`${base}/organizations`);
  await expect(page.getByTestId("page-title")).toHaveText("Organizations");
  await page.getByTestId("team-menu").click();
  await expect(page.getByTestId("team-summary")).toBeVisible();
  await page.screenshot({ path: "test-results/review-dark-team.png" });
});
