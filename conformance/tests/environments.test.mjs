// E1–E3 and the environment negative cases (decided-scope-plan §3.3).
import { test, after, before } from 'node:test';
import assert from 'node:assert/strict';
import { decodeJwt, decodeProtectedHeader } from 'jose';
import { environment, rejects, uniqueEmail, PASSWORD, EVIDENCE, stack } from '../lib/env.mjs';
import { Wire } from '../lib/wire.mjs';
import { assertOauthError } from '../lib/checks.mjs';
import { launch, context, keycloakPassword } from '../lib/browser.mjs';
import { sealSession } from '../lib/apps.mjs';
import { writeFileSync, mkdirSync } from 'node:fs';
// the Keycloak realms behind env-a and env-b (TWERKOS_ENVS can point them at another environment)
const REALM_A = stack().envs['env-a'].realm, REALM_B = stack().envs['env-b'].realm;

let browser;
before(async () => { browser = await launch(); });
after(async () => { await browser?.close(); });
const save = (name, data) => { mkdirSync(new URL('environments/', EVIDENCE), { recursive: true }); writeFileSync(new URL(`environments/${name}.json`, EVIDENCE), JSON.stringify(data, null, 2)); };

test('E1 two environments, each with its own hostname, API key, client ID, signing key and issuer', async () => {
  const a = await environment('env-a'), b = await environment('env-b');
  const da = await (await fetch(`${a.origin}/user_management/${a.clientId}/.well-known/openid-configuration`)).json();
  const db = await (await fetch(`${b.origin}/user_management/${b.clientId}/.well-known/openid-configuration`)).json();
  const ka = await (await fetch(`${a.origin}/sso/jwks/${a.clientId}`)).json();
  const kb = await (await fetch(`${b.origin}/sso/jwks/${b.clientId}`)).json();
  assert.notEqual(new URL(a.origin).host, new URL(b.origin).host);
  assert.notEqual(a.clientId, b.clientId);
  assert.notEqual(a.apiKey, b.apiKey);
  assert.equal(da.issuer, a.issuer); assert.equal(db.issuer, b.issuer); assert.notEqual(da.issuer, db.issuer);
  const kidsA = ka.keys.map((k) => k.kid), kidsB = kb.keys.map((k) => k.kid);
  assert.deepEqual(kidsA.filter((k) => kidsB.includes(k)), []);
  assert.notEqual(ka.keys[0].n, kb.keys[0].n);
  const ta = await a.workos.userManagement.authenticateWithPassword({ clientId: a.clientId, email: 'solo@umbrella.test', password: PASSWORD });
  const tb = await b.workos.userManagement.authenticateWithPassword({ clientId: b.clientId, email: 'solo@umbrella.test', password: PASSWORD });
  assert.ok(kidsA.includes(decodeProtectedHeader(ta.accessToken).kid));
  assert.ok(kidsB.includes(decodeProtectedHeader(tb.accessToken).kid));
  save('E1', { 'env-a': { host: new URL(a.origin).host, clientId: a.clientId, issuer: da.issuer, kids: kidsA, apiKeyPrefix: a.apiKey.slice(0, 12) + '…' },
    'env-b': { host: new URL(b.origin).host, clientId: b.clientId, issuer: db.issuer, kids: kidsB, apiKeyPrefix: b.apiKey.slice(0, 12) + '…' } });
});

test('E2 the same email in both environments is two unrelated users; user and organization lists never cross', async () => {
  const a = await environment('env-a'), b = await environment('env-b');
  const email = uniqueEmail('twin');
  await a.fx.user({ email }); await b.fx.user({ email });
  const ua = (await a.workos.userManagement.listUsers({ email })).data, ub = (await b.workos.userManagement.listUsers({ email })).data;
  assert.equal(ua.length, 1); assert.equal(ub.length, 1); assert.notEqual(ua[0].id, ub[0].id);
  const crossGet = await rejects(() => a.workos.userManagement.getUser(ub[0].id));
  assert.equal(crossGet.status, 404);
  const oa = new Set((await a.workos.organizations.listOrganizations({ limit: 100 })).data.map((o) => o.id));
  const ob = new Set((await b.workos.organizations.listOrganizations({ limit: 100 })).data.map((o) => o.id));
  assert.deepEqual([...oa].filter((x) => ob.has(x)), []);
  const allA = new Set((await a.workos.userManagement.listUsers({ limit: 100 })).data.map((u) => u.id));
  assert.ok(!allA.has(ub[0].id));
  const ra = await a.workos.userManagement.authenticateWithPassword({ clientId: a.clientId, email, password: PASSWORD });
  assert.equal(ra.user.id, ua[0].id);
  save('E2', { email, envAUser: ua[0].id, envBUser: ub[0].id, crossGetStatus: crossGet.status, orgsA: [...oa].length, orgsB: [...ob].length });
});

test('E3 an application configured for env-a rejects an access token minted by env-b', async () => {
  const b = await environment('env-b');
  const tb = await b.workos.userManagement.authenticateWithPassword({ clientId: b.clientId, email: 'solo@umbrella.test', password: PASSWORD });
  const { ctx } = await context(browser);
  const sealed = await sealSession(3000, { accessToken: tb.accessToken, refreshToken: tb.refreshToken, user: tb.user });
  await ctx.addCookies([{ name: 'wos-session', value: sealed, url: 'http://localhost:3000', httpOnly: true, sameSite: 'Lax' }]);
  const page = await ctx.newPage();
  await page.goto('http://localhost:3000/account');
  await page.waitForLoadState('networkidle');
  const landed = new URL(page.url());
  assert.notEqual(`${landed.origin}${landed.pathname}`, 'http://localhost:3000/account');
  assert.equal((await ctx.cookies('http://localhost:3000')).find((c) => c.value === sealed), undefined, 'env-b session discarded');
  save('E3', { tokenIss: decodeJwt(tb.accessToken).iss, appIssuer: (await environment('env-a')).issuer, landedOn: `${landed.host}${landed.pathname}` });
  await ctx.close();
});

test('N-E API key of one environment with the client ID of the other: refused', async () => {
  const wire = new Wire();
  const a = await environment('env-a', { wire }), b = await environment('env-b', { wire });
  // env-a host, env-a client, env-b key
  const keyB = await environment('env-a', { wire, apiKey: b.apiKey });
  assertOauthError(await rejects(() => keyB.workos.userManagement.authenticateWithPassword({ clientId: a.clientId, email: 'solo@umbrella.test', password: PASSWORD })), 'invalid_client');
  // env-a host, env-b client, env-a key
  assertOauthError(await rejects(() => a.workos.userManagement.authenticateWithPassword({ clientId: b.clientId, email: 'solo@umbrella.test', password: PASSWORD })), 'invalid_client');
  // management API with the other environment's key
  assert.equal((await rejects(() => keyB.workos.userManagement.listUsers())).status, 401);
  wire.save(new URL('environments/N-E-cross-key.json', EVIDENCE));
});

test('N-E refresh token, authorization code and pending token from one environment are refused by the other', async () => {
  const wire = new Wire();
  const a = await environment('env-a', { wire }), b = await environment('env-b', { wire });
  const ra = await a.workos.userManagement.authenticateWithPassword({ clientId: a.clientId, email: 'solo@umbrella.test', password: PASSWORD });
  assertOauthError(await rejects(() => b.workos.userManagement.authenticateWithRefreshToken({ clientId: b.clientId, refreshToken: ra.refreshToken })), 'invalid_grant');
  assertOauthError(await rejects(() => b.workos.userManagement.authenticateWithRefreshToken({ clientId: a.clientId, refreshToken: ra.refreshToken })), 'invalid_client');
  // authorization code: obtain one for env-a through the hosted flow
  const { url, codeVerifier } = await a.workos.userManagement.getAuthorizationUrlWithPKCE({ provider: 'authkit', redirectUri: 'http://localhost:3999/callback', clientId: a.clientId });
  const { ctx } = await context(browser); const page = await ctx.newPage(); let landed;
  ctx.on('request', (r) => { if (r.url().startsWith('http://localhost:3999/')) landed = new URL(r.url()); });
  await page.goto(url); await keycloakPassword(page, 'solo@umbrella.test', PASSWORD);
  for (let i = 0; i < 50 && !landed; i++) await new Promise((r) => setTimeout(r, 100));
  await ctx.close();
  const code = landed.searchParams.get('code');
  assertOauthError(await rejects(() => b.workos.userManagement.authenticateWithCode({ clientId: b.clientId, code, codeVerifier })), 'invalid_grant');
  assert.ok((await a.workos.userManagement.authenticateWithCode({ clientId: a.clientId, code, codeVerifier })).accessToken, 'still valid in its own environment');
  // pending token
  const email = uniqueEmail('pend'); await a.fx.user({ email, verified: false });
  const p = await rejects(() => a.workos.userManagement.authenticateWithPassword({ clientId: a.clientId, email, password: PASSWORD }));
  const e = await rejects(() => b.workos.userManagement.authenticateWithEmailVerification({ clientId: b.clientId, pendingAuthenticationToken: p.rawData.pending_authentication_token, code: '000000' }));
  assert.equal(e.status, 400);
  assert.equal(e.rawData.message, 'The pending_authentication_token is not valid for this request.');
  wire.save(new URL('environments/N-E-cross-tokens.json', EVIDENCE));
});

test('N-E one environment\'s client ID on the other\'s hostname: authorize, JWKS and discovery are not found', async () => {
  const a = await environment('env-a'), b = await environment('env-b');
  const jwks = await fetch(`${b.origin}/sso/jwks/${a.clientId}`);
  const disc = await fetch(`${b.origin}/user_management/${a.clientId}/.well-known/openid-configuration`);
  const auth = await fetch(`${b.origin}/user_management/authorize?client_id=${a.clientId}&redirect_uri=${encodeURIComponent('http://localhost:3000/callback')}&response_type=code&provider=authkit&state=s`, { redirect: 'manual' });
  assert.equal(jwks.status, 404); assert.equal((await jwks.json()).code, 'entity_not_found');
  assert.equal(disc.status, 404);
  assert.equal(auth.status, 400); assert.equal(auth.headers.get('location'), null); assert.equal(auth.headers.get('x-workos-error'), 'client_id_invalid');
  // path-based access to the other realm on this host is refused too
  const viaPath = await fetch(`${b.origin}/realms/${REALM_A}/workos/sso/jwks/${a.clientId}`);
  assert.equal(viaPath.status, 404);
  save('N-E-cross-host', { jwks: jwks.status, discovery: disc.status, authorize: { status: auth.status, location: auth.headers.get('location'), error: auth.headers.get('x-workos-error') }, otherRealmByPath: viaPath.status });
});

test('env-c (plain HTTP, for Okta/Entra in the owner\'s browser): hosted sign-in works with issuer validation on', async () => {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  await page.goto('http://localhost:3004/login');
  await keycloakPassword(page, 'solo@umbrella.test', PASSWORD);
  await page.waitForURL('http://localhost:3004/**');
  await page.goto('http://localhost:3004/account');
  assert.ok((await page.content()).includes('solo@umbrella.test'));
  save('env-c-hosted', { navigations: record.navigations });
  await ctx.close();
});

test('R4 unsupported operations return a clear error through the SDK (no partial or silent behaviour)', async () => {
  const wire = new Wire(); const a = await environment('env-a', { wire });
  // operations that stay out of scope: Google Workspace's directory sync, Audit Logs, Widgets, FGA, other portal intents
  const calls = {
    'Directory Sync: POST /directories/{id}/sync': () => a.workos.post('/directories/directory_x/sync', {}),
    'auditLogs.createEvent': () => a.workos.auditLogs.createEvent('org_x', { action: 'x', occurredAt: new Date(), actor: { id: 'u', type: 'user' }, targets: [], context: { location: '127.0.0.1' } }),
    'Widgets: POST /widgets/token': () => a.workos.post('/widgets/token', { organization_id: 'org_x', user_id: 'user_x', scopes: ['widgets:users-table:manage'] }),
    'adminPortal.generateLink (audit_logs)': () => a.workos.adminPortal.generateLink({ organization: 'org_x', intent: 'audit_logs' }),
    'FGA: GET /authorization/resources': () => a.workos.get('/authorization/resources'),
    'passwordless.createSession': () => a.workos.passwordless.createSession({ email: 'x@example.test', type: 'MagicLink' }),
  };
  const out = {};
  for (const [name, fn] of Object.entries(calls)) {
    const e = await rejects(fn);
    assert.equal(e.status, 501, name);
    assert.equal(e.rawData?.code ?? e.code, 'unsupported_operation', name);
    out[name] = { status: e.status, exception: e.constructor.name, message: e.message };
  }
  // Directory Sync is served now: an unknown directory answers WorkOS's 404 (captures/dsync/workos-directory-users.json)
  const dir = await rejects(() => a.workos.directorySync.listUsers({ directory: 'directory_x' }));
  assert.equal(dir.status, 404);
  assert.equal(dir.rawData?.code ?? dir.code, 'entity_not_found');
  assert.equal(dir.message, "Directory not found: 'directory_x'.");
  out['directorySync.listUsers (unknown directory)'] = { status: dir.status, exception: dir.constructor.name, message: dir.message };
  save('R4-unsupported', out);
});
