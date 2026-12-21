// AJ: the unchanged @workos-inc/authkit-react 0.16.3 (on @workos-inc/authkit-js 0.20.5) in a Vite
// single-page app (apps/authkit-spa, http://localhost:5177) in devMode, the default on localhost: the
// refresh token is kept in localStorage and every call to the API is a browser fetch of
// POST /user_management/authenticate, which needs CORS (.dev/decisions.md D-136). The cookie-based
// refresh of devMode off is not implemented yet (docs/not-implemented.md).
//
// Target: env-c of local/stack.json (plain HTTP on http://localhost:8090), or any environment with
// AUTHKIT_ORIGIN=http://localhost:<port> AUTHKIT_REALM=<realm> (and KC_URL for its admin API).
// The suite creates its own application (with cors_origins) and user, and removes them after.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';
import { stack, PASSWORD, ROOT, uniqueEmail } from '../lib/env.mjs';
import { kc, createUser, userId } from '../../stack/setup/kc.mjs';

const APP = 'http://localhost:5177';
const target = process.env.AUTHKIT_ORIGIN
  ? { realm: process.env.AUTHKIT_REALM, origin: process.env.AUTHKIT_ORIGIN }
  : stack().envs[process.env.AUTHKIT_ENV ?? 'env-c'];
const api = new URL(target.origin);
const https = api.protocol === 'https:';
const port = Number(api.port || (https ? 443 : 80));
const CLIENT_ID = `client_01AUTHKITJS${Date.now().toString(36).toUpperCase().padStart(14, '0')}`;
const email = uniqueEmail('authkit-js');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let vite, browser, ctx, page;
const authenticates = []; // every authenticate response the page saw: method, status, CORS headers
const corsErrors = [];

async function reachable(url) {
  try { await fetch(url); return true; } catch { return false; }
}

before(async () => {
  await kc('POST', `/admin/realms/${target.realm}/workos/applications`, {
    client_id: CLIENT_ID, name: 'authkit-js acceptance (AJ)',
    redirect_uris: [`${APP}/`], logout_redirect_uris: [`${APP}/`], cors_origins: [APP],
  });
  await createUser(target.realm, { email, password: PASSWORD, verified: true, first: 'Aj', last: 'Spa' });
  if (!(await reachable(APP))) {
    const dir = fileURLToPath(new URL('apps/authkit-spa/', ROOT));
    vite = spawn('npx', ['vite', '--port', '5177', '--strictPort'], { cwd: dir, stdio: 'ignore', detached: true });
    for (let i = 0; i < 60 && !(await reachable(APP)); i++) await sleep(500);
    assert.ok(await reachable(APP), `the SPA did not start in apps/authkit-spa (npm install there first)`);
  }
  browser = await chromium.launch({ channel: 'chrome', headless: !process.env.HEADED });
  ctx = await browser.newContext({ ignoreHTTPSErrors: true });
  await ctx.addInitScript((c) => { window.__AUTHKIT_CFG = c; },
    { clientId: CLIENT_ID, apiHostname: api.hostname, port, https, devMode: true });
  page = await ctx.newPage();
  page.on('console', (m) => { if (/CORS/.test(m.text())) corsErrors.push(m.text().slice(0, 300)); });
  page.on('response', (r) => {
    if (!r.url().endsWith('/user_management/authenticate')) return;
    const h = r.headers();
    authenticates.push({ method: r.request().method(), status: r.status(), acao: h['access-control-allow-origin'], acac: h['access-control-allow-credentials'] });
  });
});

after(async () => {
  await browser?.close();
  if (vite) { try { process.kill(-vite.pid); } catch {} }
  const id = await userId(target.realm, email).catch(() => null);
  if (id) await kc('DELETE', `/admin/realms/${target.realm}/users/${id}`).catch(() => {});
  const [c] = await kc('GET', `/admin/realms/${target.realm}/clients?clientId=${CLIENT_ID}`).catch(() => []);
  if (c) await kc('DELETE', `/admin/realms/${target.realm}/clients/${c.id}`).catch(() => {});
});

const status = () => page.textContent('#status');
const settled = () => page.waitForFunction(() => document.querySelector('#status')?.textContent !== 'loading', null, { timeout: 15_000 });

/** The hosted page: TwerkOS's email-first flow (email, then password) or Keycloak's one form. */
async function hostedSignIn() {
  await page.waitForSelector('#username', { timeout: 15_000 });
  await page.fill('#username', email);
  if (await page.isVisible('#password')) await page.fill('#password', PASSWORD);
  await page.click('#kc-login');
  if (!(new URL(page.url()).origin === APP)) {
    const next = await Promise.race([
      page.waitForSelector('#password', { timeout: 15_000 }).then(() => 'password'),
      page.waitForURL((u) => u.origin === APP, { timeout: 15_000 }).then(() => 'app'),
    ]);
    if (next === 'password') { await page.fill('#password', PASSWORD); await page.click('#kc-login'); }
  }
  await page.waitForURL((u) => u.origin === APP, { timeout: 15_000 });
  await settled();
}

let firstToken;
test('AJ1 sign-in: the hosted page, then the code exchange as a browser fetch, allowed by CORS', async () => {
  await page.goto(`${APP}/`);
  await settled();
  assert.equal(await status(), 'signed-out');
  await page.click('#sign-in');
  await hostedSignIn();
  await page.waitForFunction(() => document.querySelector('#status')?.textContent === 'signed-in', null, { timeout: 10_000 })
    .catch(() => {});
  assert.equal(await status(), 'signed-in', `CORS errors: ${JSON.stringify(corsErrors)}`);
  assert.equal(await page.textContent('#user'), email);
  assert.deepEqual(corsErrors, []);
  const exchange = authenticates.find((a) => a.method === 'POST');
  assert.equal(exchange.status, 200);
  assert.equal(exchange.acao, APP);
  assert.equal(exchange.acac, 'true');
});

test('AJ2 getAccessToken: the application\'s issuer and a session; forceRefresh rotates the refresh token', async () => {
  firstToken = await page.evaluate(() => window.__authkit.getAccessToken());
  const claims = JSON.parse(Buffer.from(firstToken.split('.')[1], 'base64url').toString());
  assert.equal(claims.iss, `${target.origin}/user_management/${CLIENT_ID}`);
  assert.match(claims.sid, /^session_/);
  const key = `workos:refresh-token:${CLIENT_ID}`;
  const rt1 = await page.evaluate((k) => localStorage.getItem(k), key);
  assert.ok(rt1, 'devMode keeps the refresh token in localStorage');
  const t2 = await page.evaluate(() => window.__authkit.getAccessToken({ forceRefresh: true }));
  assert.notEqual(t2, firstToken);
  const rt2 = await page.evaluate((k) => localStorage.getItem(k), key);
  assert.ok(rt2 && rt2 !== rt1, 'the refresh token is rotated');
});

test('AJ3 reload: the session comes back from the stored refresh token', async () => {
  await page.reload();
  await settled();
  await page.waitForFunction(() => document.querySelector('#status')?.textContent === 'signed-in', null, { timeout: 10_000 }).catch(() => {});
  assert.equal(await status(), 'signed-in');
});

test('AJ4 a dead refresh token: the 400 is readable, so the session ends once instead of retrying', async () => {
  const key = `workos:refresh-token:${CLIENT_ID}`;
  const saved = await page.evaluate((k) => localStorage.getItem(k), key);
  await page.evaluate((k) => localStorage.setItem(k, 'not-a-refresh-token'), key);
  const before = authenticates.length;
  await page.reload();
  await settled();
  await sleep(3000); // a refresh read as a network error would be retried every second
  const posts = authenticates.slice(before).filter((a) => a.method === 'POST');
  assert.equal(await status(), 'signed-out');
  assert.equal(posts.length, 1, JSON.stringify(posts));
  assert.equal(posts[0].status, 400);
  assert.equal(posts[0].acao, APP);
  assert.deepEqual(corsErrors, []);
  // put the live token back for the sign-out step
  await page.evaluate(([k, v]) => localStorage.setItem(k, v), [key, saved]);
  await page.reload();
  await settled();
  await page.waitForFunction(() => document.querySelector('#status')?.textContent === 'signed-in', null, { timeout: 10_000 }).catch(() => {});
  assert.equal(await status(), 'signed-in');
});

test('AJ5 sign-out: back to the app signed out, and the hosted page asks again', async () => {
  await page.click('#sign-out');
  await page.waitForURL((u) => u.origin === APP, { timeout: 15_000 });
  await settled();
  assert.equal(await status(), 'signed-out');
  await page.click('#sign-in');
  await page.waitForSelector('#username', { timeout: 15_000 });
});
