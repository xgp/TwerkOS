// AuthKit's hosted sign-in in a headless browser, as an app's end-to-end test would drive it: the
// SDK's authorization URL, the hosted page, then the code exchanged with the SDK. No app runs: the
// test reads the code from the browser's request to the app's callback, which nothing answers.
//   npx playwright install chromium   (once)
//   TWERKOS_URL   default http://localhost:8080
import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { WorkOS } from '@workos-inc/node';

const url = new URL(process.env.TWERKOS_URL ?? 'http://localhost:8080');
const clientId = 'client_01C1TEST000000000000000000';
const workos = new WorkOS('sk_test_TwerkOSCiKeyNotASecret00000000000', {
  clientId, apiHostname: url.hostname, port: Number(url.port), https: url.protocol === 'https:',
});
// PLAYWRIGHT_CHANNEL=chrome uses the installed Google Chrome instead of Playwright's Chromium
const browser = await chromium.launch({ channel: process.env.PLAYWRIGHT_CHANNEL });
after(() => browser.close());

test('Alice signs in on the hosted page and the app gets her session', async () => {
  const page = await browser.newPage();
  // every request the page makes, to check that the hosted page needs nothing from the internet
  const hosts = new Set();
  page.on('request', (r) => hosts.add(new URL(r.url()).host));
  // the app's callback, reached by a redirect: the request is enough, it needs no answer
  const callback = page
    .waitForRequest((r) => r.url().startsWith('http://localhost:3000/callback'))
    .then((r) => new URL(r.url()).searchParams.get('code'));
  await page.goto(workos.userManagement.getAuthorizationUrl({
    provider: 'authkit', clientId, redirectUri: 'http://localhost:3000/callback',
  }));
  // identifier first: the email, then the password on the next page
  await page.getByLabel('Email').fill('alice@acme.test');
  await page.getByRole('button', { name: /sign in/i }).click();
  await page.locator('#password').fill('ci-password-alice');
  await page.getByRole('button', { name: /sign in/i }).click();
  const code = await callback;
  const auth = await workos.userManagement.authenticateWithCode({ clientId, code });
  assert.equal(auth.user.email, 'alice@acme.test');
  assert.deepEqual([...hosts].sort(), [url.host, 'localhost:3000'].sort());
});
