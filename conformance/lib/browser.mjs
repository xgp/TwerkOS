// Browser driver for hosted journeys: the owner's installed Google Chrome, launched by Playwright
// with a throwaway profile. TLS errors are ignored only inside this test browser (Caddy's local CA).
import { chromium } from 'playwright';

const WORKOS_HOSTS = /(^|\.)workos\.com$|(^|\.)authkit\.app$|(^|\.)workos\.dev$/;

export async function launch() {
  const browser = await chromium.launch({ channel: 'chrome', headless: process.env.HEADED ? false : true });
  return browser;
}

/** A browser context that records every request host and every navigation. */
export async function context(browser) {
  const ctx = await browser.newContext({ ignoreHTTPSErrors: true });
  const record = { hosts: new Set(), navigations: [], workosHits: [] };
  ctx.on('request', (r) => {
    const u = new URL(r.url());
    record.hosts.add(u.host);
    if (WORKOS_HOSTS.test(u.hostname)) record.workosHits.push(r.url());
    if (r.isNavigationRequest()) record.navigations.push(`${r.method()} ${u.origin}${u.pathname}`);
  });
  return { ctx, record };
}

/** Keycloak hosted page: email first (Phase Two home-IdP discovery), then password. */
export async function keycloakPassword(page, email, password) {
  await page.waitForSelector('#username');
  await page.fill('#username', email);
  await page.click('#kc-login');
  await page.waitForSelector('#password');
  await page.fill('#password', password);
  await page.click('#kc-login');
}

export async function pickOrganization(page, name) {
  await page.waitForSelector('text=Choose an organization');
  await page.click(`button:has-text("${name}")`);
}

export function isWorkosHost(host) { return WORKOS_HOSTS.test(host.split(':')[0]); }
