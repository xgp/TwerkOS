// Option 1 acceptance criteria 1–9 and negative cases (poc-scope-options.md), hosted path, env-a.
// Browser: Google Chrome via Playwright. Apps: example app :3000 (unchanged source), switch harness :3002.
import { test, after, before } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { decodeJwt, SignJWT, generateKeyPair, exportJWK } from 'jose';
import { environment, rejects, PASSWORD, EVIDENCE, ROOT, stack } from '../lib/env.mjs';
import { Wire } from '../lib/wire.mjs';
import { verifyAccessToken, assertOauthError } from '../lib/checks.mjs';
import { launch, context, keycloakPassword, pickOrganization, isWorkosHost } from '../lib/browser.mjs';
import { outbound, tokens, sealSession, APP_DIRS } from '../lib/apps.mjs';
import { writeFileSync, mkdirSync } from 'node:fs';
// the Keycloak realms behind env-a and env-b (TWERKOS_ENVS can point them at another environment)
const REALM_A = stack().envs['env-a'].realm, REALM_B = stack().envs['env-b'].realm;

let browser;
before(async () => { browser = await launch(); });
after(async () => { await browser?.close(); });
const ev = (name) => new URL(`hosted/${name}.json`, EVIDENCE);
const save = (name, data) => { mkdirSync(new URL('hosted/', EVIDENCE), { recursive: true }); writeFileSync(ev(name), JSON.stringify(data, null, 2)); };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const APP = 'http://localhost:3000';
const HARNESS = 'http://localhost:3002';

async function signInExample(email = 'dana@acme.test', org = 'Acme') {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  const since = Date.now();
  await page.goto(`${APP}/login`);
  await keycloakPassword(page, email, PASSWORD);
  if (org) await pickOrganization(page, org);
  await page.waitForURL(`${APP}/**`);
  const tok = tokens(3000).filter((t) => t.t >= since && t.grant === 'authorization_code').pop();
  return { ctx, record, page, tok, since };
}

async function signInHarness(email, org) {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  await page.goto(`${HARNESS}/login`);
  await keycloakPassword(page, email, PASSWORD);
  if (org) await pickOrganization(page, org);
  await page.waitForURL(`${HARNESS}/**`);
  await page.waitForSelector('#state');
  return { ctx, record, page };
}
const harnessState = async (page) => ({
  state: await page.textContent('#state'), org: await page.textContent('#org').catch(() => null),
  role: await page.textContent('#role').catch(() => null), sid: await page.textContent('#sid').catch(() => null) });

test('C1 example app source differs from upstream only in configuration (SDK pins and .env.local)', () => {
  const status = execFileSync('git', ['-C', new URL(APP_DIRS[3000], ROOT).pathname, 'status', '--porcelain', '--ignored=no'], { encoding: 'utf8' }).split('\n').filter(Boolean).map((l) => l.slice(3));
  const head = execFileSync('git', ['-C', new URL(APP_DIRS[3000], ROOT).pathname, 'rev-parse', 'HEAD'], { encoding: 'utf8' }).trim();
  assert.equal(head, 'fe32ebf9830735b53426b22d2d4d5cb19d0547ab');
  assert.deepEqual(status.sort(), ['package-lock.json', 'package.json']);
  const diff = execFileSync('git', ['-C', new URL(APP_DIRS[3000], ROOT).pathname, 'diff', 'package.json'], { encoding: 'utf8' });
  save('C1', { head, status, packageJsonDiff: diff, note: '.env.local is ignored by the upstream .gitignore and holds only environment values' });
});

test('C2 C3 C4 J1: sign-in on the hosted page; cookie set; protected page shows the email; token verifies with issuer; no WorkOS host contacted', async () => {
  const { ctx, record, page, tok, since } = await signInExample();
  await page.goto(`${APP}/account`);
  assert.equal(new URL(page.url()).pathname, '/account');
  assert.ok((await page.content()).includes('dana@acme.test'), 'protected page renders the email');
  const cookies = await ctx.cookies(APP);
  assert.ok(cookies.find((c) => c.name === 'wos-session' && c.httpOnly), 'session cookie set');
  const env = await environment('env-a');
  const claims = await verifyAccessToken(env, tok.access_token);
  assert.equal(claims.iss, env.issuer);
  assert.ok(claims.sid && typeof claims.auth_time === 'number');
  assert.equal(claims.org_id, tok.organization_id);
  assert.equal(claims.role, 'admin');
  assert.ok(claims.permissions.includes('organization:manage'));
  const server = outbound(3000).filter((o) => o.t >= since);
  assert.ok(server.some((o) => o.via === 'tcp'), 'connection log active');
  assert.deepEqual(server.filter((o) => isWorkosHost(o.host)), [], 'app server contacted no WorkOS host');
  const remote = [...new Set(server.filter((o) => o.via === 'tcp').map((o) => o.host))];
  assert.ok(remote.includes('env-a.localhost:8443'), 'the app talked to the environment host');
  // Other remote hosts are recorded in the evidence (Next.js dev server's npm registry version check).
  assert.deepEqual(record.workosHits, [], 'browser contacted no WorkOS host');
  save('C2-C3-C4-J1', { navigations: record.navigations, browserHosts: [...record.hosts], serverRequests: server.filter((o) => o.via !== 'tcp').map((o) => `${o.method} ${o.host}${o.path} -> ${o.status ?? ''}`), serverTcpConnections: remote, claims, cookie: 'wos-session (HttpOnly)' });
  await ctx.close();
});

test('C5 two simultaneous refreshes of one refresh token both succeed with the same new refresh token', async () => {
  const wire = new Wire();
  const env = await environment('env-a', { wire });
  const { ctx, tok } = await signInExample();
  const [a, b] = await Promise.all([1, 2].map(() => env.workos.userManagement.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: tok.refresh_token })));
  assert.equal(a.refreshToken, b.refreshToken);
  assert.notEqual(a.refreshToken, tok.refresh_token);
  assert.equal(decodeJwt(a.accessToken).sid, decodeJwt(b.accessToken).sid);
  wire.save(ev('C5'));
  await ctx.close();
});

test('C6 replay 5 s after rotation returns the same successor; 40 s after the successor was used it is invalid_grant and the app signs the user out', async () => {
  const wire = new Wire();
  const env = await environment('env-a', { wire });
  const um = env.workos.userManagement;
  // API-level contract
  const { ctx: c0, tok: t0 } = await signInExample();
  await c0.close();
  const r1 = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: t0.refresh_token });
  await sleep(5_000);
  const replay = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: t0.refresh_token });
  assert.equal(replay.refreshToken, r1.refreshToken, 'same successor within the grace period');
  await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: r1.refreshToken }); // successor used now
  await sleep(40_000);
  const late = await rejects(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: t0.refresh_token }));
  assertOauthError(late, 'invalid_grant', 400);
  wire.note('in-app: the app cookie holds a token whose successor was used more than 30 s ago');
  // In the app: another party rotates the app's token and uses the successor; the app's next refresh is terminal.
  const { ctx, page, tok } = await signInExample();
  const x = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: tok.refresh_token });
  await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: x.refreshToken });
  // Wait past the access token's expiry: while the old token is still valid, authkit-nextjs keeps
  // serving it after a failed proactive refresh (Appendix A §6.7); once expired, the refresh is terminal.
  await sleep(65_000);
  await page.goto(`${APP}/`);
  await page.waitForLoadState('networkidle');
  const body = await page.innerText('body');
  assert.ok(body.includes('Sign in to view your account details'), 'app shows the user signed out');
  assert.equal((await ctx.cookies(APP)).find((c) => c.name === 'wos-session'), undefined, 'session cookie deleted');
  wire.save(ev('C6'));
  await ctx.close();
});

test('C7 J3 switch: token org and role follow the target; a second browser in the other organization keeps its own after refresh', async () => {
  const a = await signInHarness('dana@acme.test', 'Acme');
  const b = await signInHarness('dana@acme.test', 'Acme');
  const a0 = await harnessState(a.page), b0 = { ...(await harnessState(b.page)), iat: await b.page.textContent('#iat') };
  assert.equal(a0.role, 'admin');
  await a.page.click('button[data-org-name="Umbrella"]');
  await a.page.waitForFunction((before) => document.querySelector('#org')?.textContent !== before, a0.org, { timeout: 15_000 });
  await a.page.goto(`${HARNESS}/`);
  const a1 = await harnessState(a.page);
  assert.notEqual(a1.org, a0.org);
  assert.equal(a1.role, 'member');
  assert.equal(a1.sid, a0.sid, 'same session, re-scoped');
  await sleep(35_000); // b's 60 s token enters the refresh buffer
  await b.page.goto(`${HARNESS}/`);
  const b1 = { ...(await harnessState(b.page)), iat: await b.page.textContent('#iat') };
  assert.notEqual(b1.iat, b0.iat, 'b refreshed (new access token)');
  assert.equal(b1.sid, b0.sid);
  assert.equal(b1.org, b0.org, 'other browser keeps its organization');
  assert.equal(b1.role, 'admin');
  save('C7-J3', { a: { before: a0, after: a1 }, b: { before: b0, afterRefresh: b1 } });
  await a.ctx.close(); await b.ctx.close();
});

test('C8 after sign-out, visiting sign-in prompts for credentials again', async () => {
  const { ctx, page, record } = await signInExample();
  await page.goto(`${APP}/`);
  await page.click('button:has-text("Sign Out")');
  await page.waitForURL(`${APP}/**`);
  await page.waitForLoadState('networkidle');
  assert.ok((await page.innerText('body')).includes('Sign in to view your account details'));
  await page.goto(`${APP}/login`);
  await page.waitForSelector('#username', { timeout: 10_000 });
  save('C8', { navigations: record.navigations, finalUrl: page.url().replace(/[?].*/, '') });
  await ctx.close();
});

test('C9 after revocation the next refresh fails terminally and the app shows the user signed out within one access-token lifetime', async () => {
  const wire = new Wire();
  const env = await environment('env-a', { wire });
  const { ctx, page, tok } = await signInExample();
  const sid = decodeJwt(tok.access_token).sid;
  const revokedAt = Date.now();
  await env.workos.userManagement.revokeSession({ sessionId: sid });
  let signedOutAt;
  while (Date.now() - revokedAt < 75_000) {
    await sleep(5_000);
    await page.goto(`${APP}/`);
    await page.waitForLoadState('networkidle');
    if ((await page.innerText('body')).includes('Sign in to view your account details')) { signedOutAt = Date.now(); break; }
  }
  assert.ok(signedOutAt, 'signed out');
  assert.ok(signedOutAt - revokedAt <= 60_000 + 5_000, `within one access-token lifetime (60 s): ${signedOutAt - revokedAt} ms`);
  const late = await rejects(() => env.workos.userManagement.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: tok.refresh_token }));
  assertOauthError(late, 'invalid_grant', 400);
  wire.note(`signed out ${signedOutAt - revokedAt} ms after revocation`);
  wire.save(ev('C9'));
  await ctx.close();
});

// ------------------------------------------------------------------ negative cases

/** Raw OAuth client on the test redirect URI http://localhost:3999/callback (intercepted, nothing listens there). */
async function rawCode(env, { email = 'solo@umbrella.test' } = {}) {
  const { url, codeVerifier, state } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ provider: 'authkit', redirectUri: 'http://localhost:3999/callback', clientId: env.clientId });
  const { ctx } = await context(browser);
  const page = await ctx.newPage();
  let landed;
  ctx.on('request', (r) => { if (r.url().startsWith('http://localhost:3999/')) landed = new URL(r.url()); });
  await page.goto(url);
  await keycloakPassword(page, email, PASSWORD);
  for (let i = 0; i < 50 && !landed; i++) await sleep(100);
  await ctx.close();
  assert.equal(landed.searchParams.get('state'), state, 'state returned byte for byte');
  return { code: landed.searchParams.get('code'), codeVerifier };
}

test('NC1 NC2 wrong code_verifier is invalid_grant and leaves the code unspent; a replayed code is rejected', async () => {
  const wire = new Wire();
  const env = await environment('env-a', { wire });
  const { code, codeVerifier } = await rawCode(env);
  const bad = await rejects(() => env.workos.userManagement.authenticateWithCode({ clientId: env.clientId, code, codeVerifier: codeVerifier.split('').reverse().join('') }));
  assertOauthError(bad, 'invalid_grant', 400);
  const ok = await env.workos.userManagement.authenticateWithCode({ clientId: env.clientId, code, codeVerifier });
  assert.ok(ok.accessToken, 'contract: a failed verifier does not burn the code');
  const replay = await rejects(() => env.workos.userManagement.authenticateWithCode({ clientId: env.clientId, code, codeVerifier }));
  assertOauthError(replay, 'invalid_grant', 400);
  wire.save(ev('NC1-NC2'));
});

test('NC3 unregistered redirect_uri is rejected before any redirect', async () => {
  const env = await environment('env-a');
  const url = env.workos.userManagement.getAuthorizationUrl({ provider: 'authkit', redirectUri: 'https://evil.example/callback', clientId: env.clientId, state: 's' });
  const r = await fetch(url, { redirect: 'manual' });
  assert.equal(r.status, 400);
  assert.equal(r.headers.get('location'), null);
  assert.equal(r.headers.get('x-workos-error'), 'redirect_uri_invalid');
  save('NC3', { url: url.replace(/client_id=[^&]+/, 'client_id=…'), status: r.status, location: r.headers.get('location'), error: r.headers.get('x-workos-error') });
});

test('NC4 state altered in transit: the SDK rejects the callback and no session is created', async () => {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  // Redirected requests cannot be routed, so the final password POST is answered by walking its
  // redirect chain by hand (Keycloak -> bridge callback -> app callback) and altering the state.
  let tampered;
  await ctx.route(`https://env-a.localhost:8443/realms/${REALM_A}/login-actions/authenticate**`, async (route) => {
    if (route.request().method() !== 'POST') return route.continue();
    const resp = await route.fetch({ maxRedirects: 0 });
    const loc = resp.headers()['location'];
    if (resp.status() !== 302 || !loc?.includes('/workos/callback')) return route.fulfill({ response: resp });
    const bridge = await ctx.request.get(loc, { maxRedirects: 0 });
    const app = new URL(bridge.headers()['location']);
    const st = app.searchParams.get('state');
    app.searchParams.set('state', st.slice(0, -4) + (st.slice(-4) === 'AAAA' ? 'BBBB' : 'AAAA'));
    tampered = app.toString().replace(/code=[^&]+/, 'code=<redacted>');
    await route.fulfill({ status: 200, contentType: 'text/html', body: `<script>location.href=${JSON.stringify(app.toString())}</script>` });
  });
  await page.goto(`${APP}/login`);
  await keycloakPassword(page, 'solo@umbrella.test', PASSWORD);
  await page.waitForURL(`${APP}/callback**`);
  await page.waitForLoadState('networkidle');
  assert.ok(tampered, 'callback reached with an altered state');
  assert.equal((await ctx.cookies(APP)).find((c) => c.name === 'wos-session'), undefined, 'no session cookie');
  save('NC4', { tamperedCallback: tampered, navigations: record.navigations, body: (await page.innerText('body')).slice(0, 300) });
  await ctx.close();
});

test('NC6 switch to an organization the user is not a member of: organization_membership_not_found; refresh token not rotated', async () => {
  const wire = new Wire();
  const env = await environment('env-a', { wire });
  const um = env.workos.userManagement;
  const r = await um.authenticateWithPassword({ clientId: env.clientId, email: 'solo@umbrella.test', password: PASSWORD });
  const acme = env.e.orgs.acme && (await um.listOrganizationMemberships({ userId: (await um.listUsers({ email: 'dana@acme.test' })).data[0].id })).data.find((m) => m.organizationName === 'Acme').organizationId;
  const err = await rejects(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: r.refreshToken, organizationId: acme }));
  assertOauthError(err, 'organization_membership_not_found', 400);
  const again = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: r.refreshToken });
  const next = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: again.refreshToken });
  assert.ok(next.accessToken, 'the token was still the head of its family: the failed switch did not rotate it');
  wire.save(ev('NC6'));
});

test('NC7 token signed by a different key, or with a different issuer: the app treats the session as invalid', async () => {
  const env = await environment('env-a');
  const real = await env.workos.userManagement.authenticateWithPassword({ clientId: env.clientId, email: 'solo@umbrella.test', password: PASSWORD });
  const claims = decodeJwt(real.accessToken);
  const { privateKey } = await generateKeyPair('RS256');
  const forged = await new SignJWT({ ...claims }).setProtectedHeader({ alg: 'RS256', kid: decodeJwt(real.accessToken).kid ?? 'forged' }).sign(privateKey);
  const envB = await environment('env-b');
  const other = await envB.workos.userManagement.authenticateWithPassword({ clientId: envB.clientId, email: 'solo@umbrella.test', password: PASSWORD });
  const results = {};
  for (const [label, at] of [['forged-key', forged], ['other-issuer (env-b token)', other.accessToken]]) {
    const { ctx } = await context(browser);
    const sealed = await sealSession(3000, { accessToken: at, refreshToken: real.refreshToken, user: real.user });
    await ctx.addCookies([{ name: 'wos-session', value: sealed, url: APP, httpOnly: true, sameSite: 'Lax' }]);
    const page = await ctx.newPage();
    await page.goto(`${APP}/account`);
    await page.waitForLoadState('networkidle');
    const url = new URL(page.url());
    results[label] = { landedOn: `${url.host}${url.pathname}`, sessionCookieKept: !!(await ctx.cookies(APP)).find((c) => c.name === 'wos-session' && c.value === sealed) };
    assert.notEqual(url.toString(), `${APP}/account`, `${label}: protected page not served`);
    assert.equal(results[label].sessionCookieKept, false, `${label}: cookie discarded`);
    await ctx.close();
  }
  save('NC7', results);
});

test('NC8 switch into an SSO-only organization from a password session: browser goes to sign in; no token for that organization first', async () => {
  const a = await signInHarness('dana@acme.test', 'Acme');
  const before = await harnessState(a.page);
  const since = Date.now();
  await a.page.click('button[data-org-name="Globex"]');
  await a.page.waitForURL('https://idp.localhost:8443/**');
  const atIdp = Date.now();
  const early = tokens(3002).filter((t) => t.t >= since && t.organization_id && t.t <= atIdp);
  assert.deepEqual(early, [], 'no token issued before the IdP sign-in');
  await a.page.fill('#username', 'dana@acme.test');
  await a.page.fill('#password', PASSWORD);
  await a.page.click('#kc-login');
  await a.page.waitForURL(`${HARNESS}/**`);
  await a.page.goto(`${HARNESS}/`);
  const after = await harnessState(a.page);
  const globex = tokens(3002).filter((t) => t.t >= since).pop();
  assert.equal(after.state, 'signed-in');
  assert.equal(after.org, globex.organization_id);
  assert.notEqual(after.org, before.org);
  save('NC8', { before, navigations: a.record.navigations, after, method: decodeJwt(globex.access_token) });
  await a.ctx.close();
});

test('NC9 return_to pointing at an unregistered host is rejected', async () => {
  const env = await environment('env-a');
  const r = await env.workos.userManagement.authenticateWithPassword({ clientId: env.clientId, email: 'solo@umbrella.test', password: PASSWORD });
  const sid = decodeJwt(r.accessToken).sid;
  const url = env.workos.userManagement.getLogoutUrl({ sessionId: sid, returnTo: 'https://evil.example/' });
  const res = await fetch(url, { redirect: 'manual' });
  assert.equal(res.status, 400);
  assert.equal(res.headers.get('location'), null);
  const ok = env.workos.userManagement.getLogoutUrl({ sessionId: (await env.workos.userManagement.authenticateWithPassword({ clientId: env.clientId, email: 'solo@umbrella.test', password: PASSWORD })).accessToken && decodeJwt((await env.workos.userManagement.authenticateWithPassword({ clientId: env.clientId, email: 'solo@umbrella.test', password: PASSWORD })).accessToken).sid, returnTo: 'http://localhost:3000/' });
  const res2 = await fetch(ok, { redirect: 'manual' });
  assert.equal(res2.status, 302);
  assert.equal(res2.headers.get('location'), 'http://localhost:3000/');
  save('NC9', { unregistered: { status: res.status, location: res.headers.get('location') }, registered: { status: res2.status, location: res2.headers.get('location') } });
});
