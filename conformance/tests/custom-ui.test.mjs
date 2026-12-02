// CU: the unchanged WorkOS custom-UI example (workos/workos-custom-ui-authkit-example, @workos-inc/node
// 12.3.0) against env-d, which answers as api.workos.com through stack/workos-proxy.mjs (.dev/decisions.md D-28).
// The example is driven through its own React UI and API routes in Chrome; the browser uses the
// pass-through proxy (:3129), the example's server the strict one (:3128).
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import https from 'node:https';
import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import { chromium } from 'playwright';
import { stack, PASSWORD, EVIDENCE, ROOT } from '../lib/env.mjs';
import { mailpitCode } from '../lib/checks.mjs';

const APP = 'http://localhost:5176';
const env = stack().envs['env-d'];
const CA = readFileSync(new URL('local/caddy-root.crt', ROOT));
const PROXY_LOG = (port) => new URL(`local/logs/workos-proxy-${port}.jsonl`, ROOT);
const OUTBOUND = new URL('local/outbound/3007.jsonl', ROOT);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const lines = (u) => (existsSync(u) ? readFileSync(u, 'utf8').trim().split('\n').filter(Boolean).map((l) => JSON.parse(l)) : []);
const save = (name, data) => { mkdirSync(new URL('custom-ui/', EVIDENCE), { recursive: true }); writeFileSync(new URL(`custom-ui/${name}.json`, EVIDENCE), JSON.stringify(data, null, 2)); };

/** env-d's API as the SDK sees it: https://api.workos.com, reached at Caddy with that SNI. */
function envD(path, { method = 'GET', body } = {}) {
  return new Promise((resolve, reject) => {
    const req = https.request({ host: '127.0.0.1', port: 8443, servername: 'api.workos.com', ca: CA, method, path,
      headers: { host: 'api.workos.com', authorization: `Bearer ${env.apiKey}`, ...(body ? { 'content-type': 'application/json' } : {}) } }, (res) => {
      let t = ''; res.on('data', (d) => (t += d)); res.on('end', () => resolve({ status: res.statusCode, body: t ? JSON.parse(t) : null }));
    });
    req.on('error', reject); if (body) req.write(JSON.stringify(body)); req.end();
  });
}
const orgsByName = async () => Object.fromEntries((await envD('/organizations?limit=100')).body.data.map((o) => [o.name, o.id]));
const connectionFor = async (domain) => (await envD(`/connections?domain=${domain}`)).body.data[0];

let browser, proxyStart, outboundStart;
before(async () => {
  browser = await chromium.launch({ channel: 'chrome', headless: !process.env.HEADED, args: ['--proxy-server=http://127.0.0.1:3129'] });
  proxyStart = lines(PROXY_LOG(3128)).length; outboundStart = lines(OUTBOUND).length;
});
after(async () => { await browser?.close(); });

async function newPage() {
  const ctx = await browser.newContext({ ignoreHTTPSErrors: true });
  const page = await ctx.newPage();
  const navs = [];
  // navigation requests, including ones answered by a redirect (which never become a committed page)
  ctx.on('request', (r) => { if (r.isNavigationRequest() && r.frame() === page.mainFrame()) navs.push(r.url().replace(/([?&](code|state|token|session_id|code_challenge)=)[^&]+/g, '$1<redacted>')); });
  return { ctx, page, navs };
}
async function emailStep(page, email) {
  await page.goto(APP);
  await page.fill('#login-email', email);
  await page.getByRole('button', { name: 'Continue' }).click();
}
async function passwordStep(page, password = PASSWORD) {
  await page.waitForSelector('#login-password');
  await page.fill('#login-password', password);
  await page.getByRole('button', { name: 'Sign in with Password' }).click();
}
const dashboard = (page) => page.getByRole('heading', { name: 'Dashboard' }).waitFor({ timeout: 20_000 });
const session = async (ctx) => { const r = await ctx.request.get(`${APP}/api/auth/session`); return { status: r.status(), body: await r.json(), setCookie: r.headers()['set-cookie'] ?? '' }; };
async function corpLogin(page, email) {
  await page.waitForURL('https://idp.localhost:8443/**', { timeout: 20_000 });
  await page.fill('#username', email); await page.fill('#password', PASSWORD); await page.click('#kc-login');
}

test('CU1 email-first: an address in a connection\'s domain is sent to SSO, any other to credentials (listConnections domain filter)', async () => {
  const check = async (email) => (await (await fetch(`${APP}/api/auth/check-email`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ email }) })).json());
  const globex = await connectionFor('globex.test'), initech = await connectionFor('initech.test');
  const r = { globex: await check('sam@globex.test'), initech: await check('ian@initech.test'), acme: await check('dana@acme.test'), other: await check('x@nowhere.test') };
  assert.equal(r.globex.method, 'sso'); assert.match(r.globex.ssoUrl, new RegExp(globex.id));
  assert.equal(r.initech.method, 'sso'); assert.match(r.initech.ssoUrl, new RegExp(initech.id));
  assert.equal(r.acme.method, 'credentials'); assert.equal(r.other.method, 'credentials');
  assert.equal((await envD('/connections?domain=acme.test')).body.data.length, 0);
  save('CU1', r);
});

test('CU2 password, one organization: dashboard, session with organization, role and permissions', async () => {
  const { ctx, page, navs } = await newPage();
  await emailStep(page, 'solo@umbrella.test'); await passwordStep(page); await dashboard(page);
  const orgs = await orgsByName();
  await page.getByText(`Org: ${orgs.Umbrella}`).waitFor();
  const s = await session(ctx);
  assert.equal(s.status, 200); assert.equal(s.body.user.email, 'solo@umbrella.test');
  assert.equal(s.body.organizationId, orgs.Umbrella); assert.equal(s.body.role, 'admin');
  assert.ok(Array.isArray(s.body.permissions) && s.body.permissions.length > 0);
  save('CU2', { navs, session: { ...s.body, setCookie: undefined } }); await ctx.close();
});

test('CU3 several organizations: the picker lists them; choosing one signs in to it; an SSO-only one is refused', async () => {
  const { ctx, page, navs } = await newPage();
  await emailStep(page, 'dana@acme.test'); await passwordStep(page);
  for (const n of ['Acme', 'Globex', 'Umbrella']) await page.getByRole('button', { name: `Select ${n}` }).waitFor();
  // SSO-only Globex through the example's own org-selection route: refused, no session
  await page.getByRole('button', { name: 'Select Globex' }).click();
  // the example shows the error's description: WorkOS's sso_required text
  await page.getByText('User must authenticate using one of the matching connections.').first().waitFor({ timeout: 10_000 }); // shown in the error callout and the example's log panel
  assert.equal((await session(ctx)).status, 401, 'no session for the SSO-only organization');
  await page.getByRole('button', { name: 'Select Acme' }).click();
  await dashboard(page);
  const orgs = await orgsByName();
  const s = await session(ctx);
  assert.equal(s.body.organizationId, orgs.Acme); assert.equal(s.body.role, 'admin');
  save('CU3', { navs, session: s.body }); await ctx.close();
});

test('CU4 Magic Auth: code sent by email, verified in the UI, signed in', async () => {
  const { ctx, page, navs } = await newPage();
  await emailStep(page, 'solo@umbrella.test');
  await page.waitForSelector('#login-password');
  await page.getByRole('button', { name: 'Send Magic Code Instead' }).click();
  await page.waitForSelector('#magic-code');
  let code; for (let i = 0; i < 30 && !code; i++) { code = await mailpitCode('solo@umbrella.test').catch(() => null); if (!code) await sleep(300); }
  assert.match(code, /^\d{6}$/);
  await page.fill('#magic-code', code);
  await page.getByRole('button', { name: /verify/i }).click();
  await dashboard(page);
  assert.equal((await session(ctx)).body.user.email, 'solo@umbrella.test');
  save('CU4', { navs }); await ctx.close();
});

for (const [label, email, domain] of [['OIDC', 'sam@globex.test', 'globex.test'], ['SAML', 'ian@initech.test', 'initech.test']]) {
  test(`CU5 enterprise SSO (${label}) from email-first detection: IdP sign-in, callback, member of the connection's organization`, async () => {
    const { ctx, page, navs } = await newPage();
    await emailStep(page, email);
    await corpLogin(page, email);
    await dashboard(page);
    const conn = await connectionFor(domain);
    const s = await session(ctx);
    assert.equal(s.body.user.email, email);
    assert.equal(s.body.organizationId, conn.organization_id);
    save(`CU5-${label}`, { navs, session: s.body }); await ctx.close();
  });
}

test('CU6 Google: the example\'s Google route reaches accounts.google.com', async () => {
  const { ctx, page, navs } = await newPage();
  await page.goto(`${APP}/api/auth/google`, { waitUntil: 'commit' }).catch(() => {});
  for (let i = 0; i < 50 && !navs.some((n) => n.includes('accounts.google.com')); i++) await sleep(200);
  assert.ok(navs.some((n) => n.includes('accounts.google.com')), navs.join(' | '));
  save('CU6', { navs }); await ctx.close();
});

test('CU7 organization switch (sealed-session refresh with organizationId), CSRF-protected', async () => {
  const { ctx, page } = await newPage();
  await emailStep(page, 'dana@acme.test'); await passwordStep(page);
  await page.getByRole('button', { name: 'Select Acme' }).click(); await dashboard(page);
  const orgs = await orgsByName();
  const { csrfToken } = await (await ctx.request.get(`${APP}/api/auth/csrf-token`)).json();
  const r = await ctx.request.post(`${APP}/api/auth/switch-org`, { headers: { 'x-csrf-token': csrfToken }, data: { organizationId: orgs.Umbrella } });
  const body = await r.json();
  assert.equal(r.status(), 200, JSON.stringify(body)); assert.equal(body.status, 'switched');
  assert.equal(body.organizationId, orgs.Umbrella); assert.equal(body.role, 'member');
  assert.equal((await session(ctx)).body.organizationId, orgs.Umbrella);
  const bad = await ctx.request.post(`${APP}/api/auth/switch-org`, { headers: { 'x-csrf-token': csrfToken }, data: { organizationId: orgs.Initech } });
  assert.notEqual(bad.status(), 200, 'switch to a non-member organization refused');
  save('CU7', { switched: body, nonMember: { status: bad.status(), body: await bad.json() } }); await ctx.close();
});

test('CU8 expired access token (60 s in env-d): the session endpoint refreshes transparently and re-seals the cookie', { timeout: 120_000 }, async () => {
  const { ctx, page } = await newPage();
  await emailStep(page, 'solo@umbrella.test'); await passwordStep(page); await dashboard(page);
  const first = await session(ctx);
  assert.equal(first.setCookie, '', 'fresh token: no re-seal');
  await sleep(65_000);
  const second = await session(ctx);
  assert.equal(second.status, 200, JSON.stringify(second.body));
  assert.match(second.setCookie, /wos-session=/, 'refreshed: cookie re-sealed');
  save('CU8', { before: first.body, after: second.body }); await ctx.close();
});

test('CU9 sign out: the logout URL (api.workos.com) ends the session and returns to the app', async () => {
  const { ctx, page, navs } = await newPage();
  await emailStep(page, 'solo@umbrella.test'); await passwordStep(page); await dashboard(page);
  const userId = (await session(ctx)).body.user.id;
  const activeBefore = (await envD(`/user_management/users/${userId}/sessions?limit=100`)).body.data.length;
  // wait for the browser's visit to the logout URL and its redirect back (the page starts on the app's URL)
  const back = page.waitForResponse((r) => r.url().startsWith('https://api.workos.com/user_management/sessions/logout'), { timeout: 20_000 });
  await page.getByRole('button', { name: /sign out|log ?out/i }).last().click();
  const logoutResponse = await back;
  assert.equal(logoutResponse.status(), 302);
  assert.equal(logoutResponse.headers().location, `${APP}/`);
  await page.waitForLoadState('load');
  assert.ok(navs.some((n) => n.startsWith('https://api.workos.com/user_management/sessions/logout')), navs.join(' | '));
  assert.equal((await session(ctx)).status, 401);
  const activeAfter = (await envD(`/user_management/users/${userId}/sessions?limit=100`)).body.data.length;
  assert.equal(activeAfter, activeBefore - 1, 'the WorkOS session was revoked');
  save('CU9', { navs, activeBefore, activeAfter }); await ctx.close();
});

test('CU10 sign-in endpoint (/api/auth/initiate): hosted sign-in through provider=authkit, back to the app', async () => {
  const { ctx, page, navs } = await newPage();
  await page.goto(`${APP}/api/auth/initiate`);
  await page.waitForSelector('#username', { timeout: 20_000 });
  await page.fill('#username', 'solo@umbrella.test'); await page.click('#kc-login');
  await page.waitForSelector('#password'); await page.fill('#password', PASSWORD); await page.click('#kc-login');
  await dashboard(page);
  assert.equal((await session(ctx)).body.user.email, 'solo@umbrella.test');
  save('CU10', { navs }); await ctx.close();
});

test('CU11 nothing reached WorkOS: every connection of the example\'s server went to the local proxy, which mapped api.workos.com to this stack', async () => {
  const proxy = lines(PROXY_LOG(3128)).slice(proxyStart);
  assert.ok(proxy.length > 0, 'the server used the proxy');
  assert.ok(proxy.every((l) => l.connect === 'api.workos.com:443' && l.action.startsWith('mapped to 127.0.0.1')), JSON.stringify(proxy.filter((l) => !l.action.startsWith('mapped'))));
  // every TCP connection the server opened (apps/outbound-log.cjs): loopback, or a local IPC pipe (tsx)
  const remote = lines(OUTBOUND).slice(outboundStart).filter((l) => l.via === 'tcp').map((l) => String(l.host));
  assert.ok(remote.every((h) => h.startsWith('/') || /^(127\.0\.0\.1|::1|\[::1\]|localhost)(:|$)/.test(h)), `non-local connections: ${[...new Set(remote)].join(', ')}`);
  const browserProxy = lines(PROXY_LOG(3129)).filter((l) => l.connect === 'api.workos.com:443');
  assert.ok(browserProxy.every((l) => l.action.startsWith('mapped to 127.0.0.1')));
  save('CU11', { serverProxyConnects: proxy.length, serverSockets: [...new Set(remote)], browserApiWorkosConnects: browserProxy.length });
});
