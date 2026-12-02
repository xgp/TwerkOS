// Shared helpers for the docs' screenshots and the demo video. They drive the quickstart's demo:
// the published image with demo/templates/demo.json on port 8080, demo/oidc-app on 3001, and the
// AuthKit Next.js example on 3000 (docs/quickstart.md).
import { createRequire } from 'node:module';

const require = createRequire(new URL('../../conformance/package.json', import.meta.url));
const { chromium } = require('playwright');

/** Google Chrome, as the conformance suites use it. */
// The window size keeps Chrome's screencast at the full viewport; without it, video loses the bottom.
export const launch = (opts = {}) =>
  chromium.launch({ channel: 'chrome', args: [`--window-size=${SIZE.width},${SIZE.height}`], ...opts });

export const ADMIN = process.env.ADMIN_UI_URL ?? 'http://localhost:8080/realms/master/twerkos/';
export const OIDC_APP = process.env.OIDC_APP_URL ?? 'http://localhost:3001/';
export const AUTHKIT_APP = process.env.AUTHKIT_APP_URL ?? 'http://localhost:3000/';
export const TEAM = { email: 'admin@demo.test', password: process.env.TWERKOS_DEMO_PASSWORD ?? 'demo-admin-password' };
export const DANA = { email: 'dana@acme.test', password: 'correct horse battery staple' };
export const SIZE = { width: 1280, height: 800 };

/** The branding both scripts apply to Staging: a logo of our own, a violet button, a tinted page. */
export const BRAND = { button: '7c3aed', page: 'f5f3ff' };
export const LOGO = Buffer.from(`<svg xmlns="http://www.w3.org/2000/svg" width="168" height="40" viewBox="0 0 168 40">
<rect x="2" y="4" width="32" height="32" rx="9" fill="#7c3aed"/><path d="M11 28 18 12l7 16" stroke="#fff" stroke-width="3.5" fill="none" stroke-linecap="round" stroke-linejoin="round"/>
<text x="44" y="29" font-family="Helvetica, Arial, sans-serif" font-size="24" font-weight="700" fill="#1f2937">Acme</text></svg>`);

/** Keycloak's sign-in form: username first, then the password, on one page or two. */
export async function keycloakSignIn(page, { email, password }) {
  await page.waitForSelector('#username', { timeout: 30_000 });
  await page.fill('#username', email);
  if (!(await page.locator('#password').count())) await page.click('#kc-login');
  await page.fill('#password', password);
  await page.click('#kc-login');
}

export async function adminSignIn(page) {
  await page.goto(ADMIN);
  await keycloakSignIn(page, TEAM);
  await page.getByTestId('environment-switcher').waitFor({ timeout: 30_000 });
}

/** Switches to the named environment and returns its base URL (…/twerkos/environment_…). */
export async function openEnvironment(page, name) {
  await page.getByTestId('environment-switcher').click();
  await page.getByTestId('environment-option').filter({ hasText: name }).click();
  await page.getByTestId('environment-title').filter({ hasText: name }).waitFor();
  return page.url().replace(/\/get-started$/, '');
}
