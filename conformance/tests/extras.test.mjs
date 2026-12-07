// X1–X4 and their negative cases (.dev/next-scope-criteria.md §6), through the unchanged SDK.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { environment, uniqueEmail, PASSWORD, stack } from '../lib/env.mjs';
import { suite, fails, tag, newUser, kc, kcUserId } from '../lib/suite.mjs';
import { sql, waitMail } from '../lib/checks.mjs';
import { launch, context } from '../lib/browser.mjs';
// the Keycloak realms behind env-a and env-b (TWERKOS_ENVS can point them at another environment)
const REALM_A = stack().envs['env-a'].realm, REALM_B = stack().envs['env-b'].realm;

const S = suite('extras');
const CB = 'http://localhost:3999/callback';
let browser;
before(async () => { browser = await launch(); });
after(async () => { await browser?.close(); });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Opens a URL in a page and waits for the application callback; `act(page)` drives the sign-in. */
async function drive(page, ctx, url, act) {
  let landed;
  const on = (r) => { if (r.url().startsWith('http://localhost:3999/')) landed = new URL(r.url()); };
  ctx.on('request', on);
  await page.goto(url).catch(() => {});
  if (act) await act(page);
  for (let n = 0; n < 150 && !landed; n++) await sleep(100);
  ctx.off('request', on);
  return landed;
}
async function fresh(url, act) {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  const landed = await drive(page, ctx, url, act);
  const html = landed ? null : (await page.innerText('body').catch(() => '')).replace(/\s+/g, ' ').slice(0, 300);
  await ctx.close();
  return { landed, navigations: record.navigations, html };
}
const corpLogin = (email) => async (page) => {
  await page.waitForURL('https://idp.localhost:8443/**');
  await page.fill('#username', email); await page.fill('#password', PASSWORD); await page.click('#kc-login');
};
const emailStep = async (page, email) => { await page.waitForSelector('#username'); await page.fill('#username', email); await page.click('#kc-login'); await page.waitForSelector('#password'); };

test('X1 standalone SSO API: authorize by connection and by organization, getProfileAndToken, getProfile', async () => {
  const { w, env, save, note } = await S.setup('X1');
  const conns = (await w.sso.listConnections({ limit: 100 })).data;
  const globex = conns.find((c) => c.name === 'Globex SSO'), initech = conns.find((c) => c.name === 'Initech SSO');
  const out = {};
  for (const [label, opts, email] of [['connection (OIDC)', { connection: globex.id }, 'sam@globex.test'], ['organization (OIDC)', { organization: globex.organizationId }, 'gina@globex.test'], ['connection (SAML)', { connection: initech.id }, 'ian@initech.test']]) {
    const url = w.sso.getAuthorizationUrl({ ...opts, clientId: env.clientId, redirectUri: CB, state: `state-${label}` });
    assert.equal(new URL(url).pathname, '/sso/authorize');
    const r = await fresh(url, corpLogin(email));
    assert.ok(r.landed?.searchParams.get('code'), `${label}: ${r.html} ${r.navigations.join(' | ')}`);
    assert.equal(r.landed.searchParams.get('state'), `state-${label}`);
    assert.ok(!r.navigations.some((n) => n.includes(`/realms/${REALM_A}/login-actions/authenticate`)), 'straight to the identity provider, no hosted page');
    const { accessToken, profile } = await w.sso.getProfileAndToken({ code: r.landed.searchParams.get('code'), clientId: env.clientId });
    const conn = label.includes('SAML') ? initech : globex;
    assert.equal(profile.object, 'profile');
    assert.match(profile.id, /^prof_[0-9A-Z]{26}$/);
    assert.equal(profile.email, email);
    assert.equal(profile.connectionId, conn.id);
    assert.equal(profile.connectionType, conn.type ?? conn.connectionType);
    assert.equal(profile.organizationId, conn.organizationId);
    assert.ok(profile.idpId && profile.firstName && profile.lastName);
    assert.equal(profile.rawAttributes.email, email);
    assert.equal(profile.rawAttributes.id, profile.idpId);
    assert.deepEqual(await w.sso.getProfile({ accessToken }), profile, 'the access token answers with the same profile');
    out[label] = { navigations: r.navigations, profileKeys: Object.keys(profile), rawAttributeKeys: Object.keys(profile.rawAttributes) };
  }
  // the profile ID is stable for the same person through the same connection
  const again = await fresh(w.sso.getAuthorizationUrl({ connection: globex.id, clientId: env.clientId, redirectUri: CB }), corpLogin('sam@globex.test'));
  const second = await w.sso.getProfileAndToken({ code: again.landed.searchParams.get('code'), clientId: env.clientId });
  const firstRun = await fresh(w.sso.getAuthorizationUrl({ connection: globex.id, clientId: env.clientId, redirectUri: CB }), corpLogin('sam@globex.test'));
  const third = await w.sso.getProfileAndToken({ code: firstRun.landed.searchParams.get('code'), clientId: env.clientId });
  assert.equal(second.profile.id, third.profile.id);
  note(JSON.stringify(out));
  // provider selector reaches the social provider
  const g = await fresh(w.sso.getAuthorizationUrl({ provider: 'GoogleOAuth', clientId: env.clientId, redirectUri: CB }));
  assert.ok(g.navigations.some((n) => n.includes('accounts.google.com')), g.navigations.join(' | '));
  save();
});

test('X-N1..N5 SSO API negative cases', async () => {
  const { w, um, env, raw, save } = await S.setup('X-N');
  const globex = (await w.sso.listConnections({ limit: 100 })).data.find((c) => c.name === 'Globex SSO');
  const ssoCode = async () => (await fresh(w.sso.getAuthorizationUrl({ connection: globex.id, clientId: env.clientId, redirectUri: CB }), corpLogin('sam@globex.test'))).landed.searchParams.get('code');
  // N1 the two kinds of code are not interchangeable
  const c1 = await ssoCode();
  await fails(() => um.authenticateWithCode({ clientId: env.clientId, code: c1 }), 400, 'invalid_grant');
  assert.ok((await w.sso.getProfileAndToken({ code: c1, clientId: env.clientId })).profile, 'the refused exchange left the SSO code unspent');
  const ak = await fresh(um.getAuthorizationUrl({ connectionId: globex.id, clientId: env.clientId, redirectUri: CB }), corpLogin('sam@globex.test'));
  const e1 = await fails(() => w.sso.getProfileAndToken({ code: ak.landed.searchParams.get('code'), clientId: env.clientId }), 400, 'invalid_grant');
  assert.match(e1.rawData.error_description, /has expired or is invalid\.$/);
  assert.ok((await um.authenticateWithCode({ clientId: env.clientId, code: ak.landed.searchParams.get('code') })).accessToken);
  // N2 the key is required; bad and replayed codes
  const c2 = await ssoCode();
  const form = (o) => fetch(`${env.origin}/sso/token`, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams(o) });
  const noKey = await form({ client_id: env.clientId, code: c2, grant_type: 'authorization_code' });
  assert.equal(noKey.status, 422);
  assert.deepEqual((await noKey.json()).errors, [{ field: 'client_secret', code: 'client_secret must be a string' }]);
  const wrongKey = await form({ client_id: env.clientId, client_secret: 'sk_test_wrong', code: c2, grant_type: 'authorization_code' });
  assert.equal(wrongKey.status, 400);
  assert.equal((await wrongKey.json()).error, 'invalid_client');
  const b = await environment('env-b');
  const otherEnvKey = await form({ client_id: env.clientId, client_secret: b.apiKey, code: c2, grant_type: 'authorization_code' });
  assert.equal((await otherEnvKey.json()).error, 'invalid_client', "another environment's key");
  const empty = await raw('POST', '/sso/token', { body: {}, key: null });
  assert.deepEqual(empty.body.errors.map((e) => e.field), ['client_id', 'client_secret', 'code', 'grant_type'], 'the WorkOS validation fields');
  const ok = await w.sso.getProfileAndToken({ code: c2, clientId: env.clientId });
  await fails(() => w.sso.getProfileAndToken({ code: c2, clientId: env.clientId }), 400, 'invalid_grant');
  const e2 = await fails(() => w.sso.getProfileAndToken({ code: 'nope', clientId: env.clientId }), 400, 'invalid_grant');
  assert.equal(e2.rawData.error_description, "The code 'nope' has expired or is invalid.");
  // N3 profile with a bad, missing or expired token
  assert.deepEqual((await raw('GET', '/sso/profile', { key: 'nope' })).body, { message: 'Unauthorized' });
  assert.equal((await raw('GET', '/sso/profile', { key: null })).status, 401);
  sql(`update wos_sso_token set expires_at = ${Date.now() - 1000} where expires_at > ${Date.now()}`);
  await fails(() => w.sso.getProfile({ accessToken: ok.accessToken }), 401);
  assert.equal((await raw('GET', '/sso/profile', { key: ok.accessToken })).status, 401, 'expired after ten minutes');
  // the access token is stored as a hash
  assert.equal(+sql(`select count(*) from wos_sso_token where token_hash = '${ok.accessToken}' or profile like '%${ok.accessToken}%'`), 0);
  // N4 an unregistered redirect_uri is never redirected to; an unknown client neither
  for (const url of [w.sso.getAuthorizationUrl({ connection: globex.id, clientId: env.clientId, redirectUri: 'http://localhost:3999/evil' }), w.sso.getAuthorizationUrl({ connection: globex.id, clientId: 'client_01XXXXXXXXXXXXXXXXXXXXXXXX', redirectUri: CB })]) {
    const r = await fetch(url, { redirect: 'manual' });
    assert.equal(r.status, 400);
    assert.equal(r.headers.get('location'), null);
  }
  // N5 a selector that names nothing here, or a provider that is not configured, comes back to the app as an error
  for (const [label, opts] of [['no selector', {}], ['unknown organization', { organization: 'org_01XXXXXXXXXXXXXXXXXXXXXXXX' }], ['provider not configured', { provider: 'GitHubOAuth' }]]) {
    const envc = env; // env-a has no GitHub provider
    const u = new URL(`${envc.origin}/sso/authorize`);
    for (const [k, v] of Object.entries({ client_id: envc.clientId, redirect_uri: CB, response_type: 'code', state: 's', ...opts })) u.searchParams.set(k, v);
    const r = await fetch(u, { redirect: 'manual' });
    if (label === 'unknown organization') { assert.equal(r.status, 400, label); continue; }
    assert.equal(r.status, 302, label);
    const loc = new URL(r.headers.get('location'));
    assert.equal(loc.origin + loc.pathname, CB, label);
    assert.equal(loc.searchParams.get('error'), 'invalid_request', label);
    assert.equal(loc.searchParams.get('state'), 's');
    assert.equal(loc.searchParams.get('code'), null);
  }
  // a connection of another environment is unknown
  const viaB = new URL(w.sso.getAuthorizationUrl({ connection: globex.id, clientId: b.clientId, redirectUri: CB }));
  assert.equal((await fetch(`${b.origin}${viaB.pathname}${viaB.search}`, { redirect: 'manual' })).status, 400);
  save();
});

test('X3 hosted Magic Auth: the hosted page emails a six-digit code and signs the user in with it; authentication_method MagicAuth', async () => {
  const { um, env, save, note } = await S.setup('X3');
  const u = await newUser(um);
  const url = um.getAuthorizationUrl({ provider: 'authkit', redirectUri: CB, clientId: env.clientId });
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  const landed = await drive(page, ctx, url, async (p) => {
    await emailStep(p, u.email);
    await p.click('#try-another-way');
    await p.waitForSelector('text=Email OTP');
    note(`login methods offered: ${(await p.innerText('body')).replace(/\s+/g, ' ').slice(0, 220)}`);
    await p.click('text=Email OTP');
    const mail = await waitMail(u.email, (m) => /\b\d{6}\b/.test(m.text), 20000);
    const code = mail.text.match(/\b(\d{6})\b/)[1];
    note(`email subject: ${mail.subject}`);
    const field = p.locator('input[name="code"], input[name="otp"], input[name="emailCode"], input[autocomplete="one-time-code"], input[type="text"]:not(#kc-attempted-username)').first();
    await field.waitFor();
    await field.fill(code);
    await p.click('#kc-login, input[type="submit"], button[type="submit"]');
  });
  assert.ok(landed?.searchParams.get('code'), `${(await page.innerText('body').catch(() => '')).slice(0, 300)} ${record.navigations.join(' | ')}`);
  const s = await um.authenticateWithCode({ clientId: env.clientId, code: landed.searchParams.get('code') });
  assert.equal(s.user.id, u.id);
  assert.equal(s.authenticationMethod, 'MagicAuth');
  const sessions = await um.listSessions(u.id);
  assert.equal(sessions.data[0].authMethod, 'magic_auth');
  // a wrong code does not sign in
  const { ctx: c2 } = await context(browser);
  const p2 = await c2.newPage();
  const bad = await drive(p2, c2, url, async (p) => {
    await emailStep(p, u.email); await p.click('#try-another-way'); await p.click('text=Email OTP');
    const field = p.locator('input[name="code"], input[name="otp"], input[name="emailCode"], input[autocomplete="one-time-code"], input[type="text"]:not(#kc-attempted-username)').first();
    await field.waitFor(); await field.fill('000000');
    await p.click('#kc-login, input[type="submit"], button[type="submit"]');
    await sleep(2500);
  }).catch(() => undefined);
  assert.equal(bad, undefined, 'no callback with a wrong code');
  await ctx.close(); await c2.close();
  save();
});

test('X2 passkeys: a user with a registered passkey signs in on the hosted page without a password; authentication_method Passkey', async () => {
  // env-c: Chrome only allows WebAuthn on a trusted origin, and http://localhost is one (the TLS hosts use a local CA)
  const { um, env, save, note } = await S.setup('X2', 'env-c');
  const u = await newUser(um);
  const kcId = await kcUserId('env-c', u.email);
  await kc('PUT', `/admin/realms/env-c/users/${kcId}`, { requiredActions: ['webauthn-register-passwordless'] });
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  const cdp = await ctx.newCDPSession(page);
  await cdp.send('WebAuthn.enable');
  const { authenticatorId } = await cdp.send('WebAuthn.addVirtualAuthenticator', { options: { protocol: 'ctap2', transport: 'internal', hasResidentKey: true, hasUserVerification: true, isUserVerified: true, automaticPresenceSimulation: true } });
  page.on('dialog', (d) => d.accept('conformance passkey'));
  // 1. sign in with the password once; Keycloak has the user register a passkey
  const first = await drive(page, ctx, um.getAuthorizationUrl({ provider: 'authkit', redirectUri: CB, clientId: env.clientId }), async (p) => {
    await emailStep(p, u.email);
    await p.fill('#password', PASSWORD); await p.click('#kc-login');
    await p.waitForSelector('#registerWebAuthn', { timeout: 15000 });
    await p.click('#registerWebAuthn');
  });
  assert.ok(first?.searchParams.get('code'), `registration sign-in: ${(await page.innerText('body').catch(() => '')).replace(/\s+/g, ' ').slice(0, 300)}`);
  assert.equal((await um.authenticateWithCode({ clientId: env.clientId, code: first.searchParams.get('code') })).authenticationMethod, 'Password');
  const creds = (await cdp.send('WebAuthn.getCredentials', { authenticatorId })).credentials;
  assert.equal(creds.length, 1, 'the virtual authenticator holds the passkey');
  const kcCreds = await kc('GET', `/admin/realms/env-c/users/${kcId}/credentials`);
  assert.ok(kcCreds.some((c) => c.type === 'webauthn-passwordless'), 'Keycloak holds the passkey credential');
  // 2. a fresh sign-in (prompt=login ends the browser's Keycloak session), this time with the passkey
  const second = await drive(page, ctx, um.getAuthorizationUrl({ provider: 'authkit', redirectUri: CB, clientId: env.clientId, prompt: 'login' }), async (p) => {
    await emailStep(p, u.email);
    await p.click('#try-another-way');
    await p.waitForSelector('text=/passkey|security key/i');
    note(`login methods offered: ${(await p.innerText('body')).replace(/\s+/g, ' ').slice(0, 260)}`);
    await p.click('text=/passkey|security key/i');
    await p.waitForSelector('#authenticateWebAuthnButton', { timeout: 15000 });
    await p.click('#authenticateWebAuthnButton');
  });
  assert.ok(second?.searchParams.get('code'), `passkey sign-in: ${(await page.innerText('body').catch(() => '')).replace(/\s+/g, ' ').slice(0, 300)} | ${record.navigations.slice(-6).join(' | ')}`);
  const s = await um.authenticateWithCode({ clientId: env.clientId, code: second.searchParams.get('code') });
  assert.equal(s.user.id, u.id);
  assert.equal(s.authenticationMethod, 'Passkey');
  assert.ok((await cdp.send('WebAuthn.getCredentials', { authenticatorId })).credentials[0].signCount > creds[0].signCount, 'the authenticator signed an assertion for this sign-in');
  assert.ok((await um.listSessions(u.id)).data.some((x) => x.authMethod === 'passkey'));
  // without the authenticator there is no way in by passkey
  await cdp.send('WebAuthn.removeVirtualAuthenticator', { authenticatorId });
  const third = await drive(page, ctx, um.getAuthorizationUrl({ provider: 'authkit', redirectUri: CB, clientId: env.clientId, prompt: 'login' }), async (p) => {
    await emailStep(p, u.email); await p.click('#try-another-way'); await p.click('text=/passkey|security key/i');
    await p.waitForSelector('#authenticateWebAuthnButton'); await p.click('#authenticateWebAuthnButton'); await sleep(3000);
  });
  assert.equal(third, undefined, 'no callback without the passkey');
  await ctx.close();
  save();
});

test('X4 provider=MicrosoftOAuth, GitHubOAuth and AppleOAuth route to the provider; X-N5 a provider that is not configured comes back as an error', async () => {
  const { um, env, save } = await S.setup('X4', 'env-b');
  const out = {};
  for (const [provider, host, path] of [['MicrosoftOAuth', 'login.microsoftonline.com', '/oauth2/v2.0/authorize'], ['GitHubOAuth', 'github.com', '/login'], ['AppleOAuth', 'appleid.apple.com', '/auth/authorize']]) {
    const { ctx, record } = await context(browser);
    const page = await ctx.newPage();
    const requests = [];
    ctx.on('request', (r) => { if (r.isNavigationRequest()) requests.push(r.url()); });
    await page.goto(um.getAuthorizationUrl({ provider, redirectUri: CB, clientId: env.clientId })).catch(() => {});
    await sleep(2500);
    const hit = requests.map((u) => new URL(u)).find((u) => u.hostname === host);
    assert.ok(hit, `${provider} reached ${host}: ${record.navigations.join(' | ')}`);
    assert.ok(hit.pathname.includes(path) || path === '/', `${provider}: ${hit.pathname}`);
    const broker = requests.map((u) => new URL(u)).find((u) => u.pathname.includes('/broker/'));
    assert.ok(broker, `${provider}: through the environment's broker`);
    assert.ok(!record.navigations.some((n) => n.includes('/login-actions/authenticate')), `${provider}: the hosted page is skipped`);
    const q = hit.searchParams;
    out[provider] = { reached: `${hit.origin}${hit.pathname}`, redirect_uri: q.get('redirect_uri'), client_id: q.get('client_id') };
    if (q.get('redirect_uri')) assert.match(q.get('redirect_uri'), new RegExp(`^https://env-b\\.localhost:8443/realms/${REALM_B}/broker/[a-z]+/endpoint$`));
    await ctx.close();
  }
  // env-a has none of them (Google only)
  const b = await environment('env-a');
  for (const provider of ['MicrosoftOAuth', 'GitHubOAuth', 'AppleOAuth']) {
    const r = await fetch(b.workos.userManagement.getAuthorizationUrl({ provider, redirectUri: CB, clientId: b.clientId, state: 's' }), { redirect: 'manual' });
    const loc = new URL(r.headers.get('location'));
    assert.equal(loc.origin + loc.pathname, CB);
    assert.equal(loc.searchParams.get('error'), 'invalid_request');
    assert.match(loc.searchParams.get('error_description'), /is not configured for this environment/);
  }
  // the Apple placeholder is OpenID Connect underneath, and still not an enterprise connection
  assert.ok(!(await env.workos.sso.listConnections({ limit: 100 })).data.some((c) => /apple/i.test(c.name)));
  S.save('X4-routing', out);
  save();
});
