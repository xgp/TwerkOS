// P1–P5 and the identity-provider negative cases (decided-scope-plan §3.2), env-a.
// Generic OIDC (Globex) and generic SAML (Initech) point at the stand-in corporate IdP realm "corp".
// Okta and Entra connections are exercised when configured (local/stack.json okta/entra entries).
import { test, after, before } from 'node:test';
import assert from 'node:assert/strict';
import { decodeJwt } from 'jose';
import { environment, rejects, uniqueEmail, PASSWORD, EVIDENCE, stack } from '../lib/env.mjs';
import { Wire } from '../lib/wire.mjs';
import { verifyAccessToken } from '../lib/checks.mjs';
import { launch, context, keycloakPassword } from '../lib/browser.mjs';
import { kc, createUser } from '../../stack/setup/kc.mjs';
import { writeFileSync, mkdirSync } from 'node:fs';
// the Keycloak realms behind env-a and env-b (TWERKOS_ENVS can point them at another environment)
const REALM_A = stack().envs['env-a'].realm, REALM_B = stack().envs['env-b'].realm;

let browser;
before(async () => { browser = await launch(); });
after(async () => { await browser?.close(); });
const save = (name, data) => { mkdirSync(new URL('providers/', EVIDENCE), { recursive: true }); writeFileSync(new URL(`providers/${name}.json`, EVIDENCE), JSON.stringify(data, null, 2)); };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const CB = 'http://localhost:3999/callback';

async function connections(env) {
  const list = (await env.workos.sso.listConnections({ limit: 100 })).data;
  return { all: list, globex: list.find((c) => c.name === 'Globex SSO'), initech: list.find((c) => c.name === 'Initech SSO') };
}

/** Runs an authorize URL in a fresh browser; `login(page)` signs in at the IdP. Returns the callback URL reached. */
async function run(url, login) {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  let landed;
  ctx.on('request', (r) => { if (r.url().startsWith('http://localhost:3999/')) landed = new URL(r.url()); });
  await page.goto(url);
  if (login) await login(page);
  for (let i = 0; i < 100 && !landed; i++) await sleep(100);
  const html = landed ? null : (await page.innerText('body').catch(() => '')).slice(0, 400);
  await ctx.close();
  return { landed, navigations: record.navigations, html };
}
const corpLogin = (email) => async (page) => {
  await page.waitForURL('https://idp.localhost:8443/**');
  await page.fill('#username', email); await page.fill('#password', PASSWORD); await page.click('#kc-login');
};

async function exchange(env, wire, landed, codeVerifier) {
  return env.workos.userManagement.authenticateWithCode({ clientId: env.clientId, code: landed.searchParams.get('code'), codeVerifier });
}

test('P1 connection_id sends the browser to that IdP; organization_id of an organization with a connection sends it to its IdP', async () => {
  const wire = new Wire(); const env = await environment('env-a', { wire });
  const c = await connections(env);
  const out = {};
  for (const [label, opts, idpPath] of [
    ['connection_id (OIDC)', { connectionId: c.globex.id }, '/realms/corp/protocol/openid-connect/auth'],
    ['connection_id (SAML)', { connectionId: c.initech.id }, '/realms/corp/protocol/saml'],
    ['organization_id', { organizationId: c.globex.organizationId }, '/realms/corp/protocol/openid-connect/auth'],
  ]) {
    const { url } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ ...opts, redirectUri: CB, clientId: env.clientId });
    const r = await run(url);
    const hit = r.navigations.find((n) => n.includes(`https://idp.localhost:8443${idpPath}`));
    assert.ok(hit, `${label} reached ${idpPath}: ${r.navigations.join(' | ')}`);
    assert.ok(!r.navigations.some((n) => n.includes(`/realms/${REALM_A}/login-actions`)), `${label}: hosted page skipped`);
    out[label] = r.navigations;
  }
  save('P1', out);
});

test('P2 provider=GoogleOAuth sends the browser to Google; the hosted page offers Google', async () => {
  const env = await environment('env-a');
  const { url } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ provider: 'GoogleOAuth', redirectUri: CB, clientId: env.clientId });
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  await page.goto(url, { waitUntil: 'commit' }).catch(() => {});
  for (let i = 0; i < 50 && !record.navigations.some((n) => n.includes('accounts.google.com')); i++) await sleep(100);
  const google = record.navigations.find((n) => n.includes('accounts.google.com'));
  assert.ok(google, 'reached accounts.google.com');
  const p2 = await ctx.newPage();
  await p2.goto('http://localhost:3000/login');
  await p2.waitForSelector('#username');
  const offered = await p2.isVisible('text=Sign in with Google');
  assert.ok(offered, 'hosted page offers Google');
  save('P2', { navigations: record.navigations, hostedPageOffersGoogle: offered, googleCredentials: stack().googleConfigured ? 'owner-supplied' : 'placeholder: full Google sign-in not run (.dev/needs-owner.md)' });
  await ctx.close();
});

for (const [label, connKey, email] of [['OIDC', 'globex', null], ['SAML', 'initech', null]]) {
  test(`P3 (${label}) first enterprise sign-in creates a verified user and a membership; session scoped to the organization, method SSO`, async () => {
    const wire = new Wire(); const env = await environment('env-a', { wire });
    const c = (await connections(env))[connKey];
    const domain = connKey === 'globex' ? 'globex.test' : 'initech.test';
    const who = email ?? uniqueEmail('first', domain);
    await createUser('corp', { email: who, password: PASSWORD, first: 'First', last: 'Login' });
    assert.equal((await env.workos.userManagement.listUsers({ email: who })).data.length, 0, 'no account before');
    const { url, codeVerifier } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: c.id, redirectUri: CB, clientId: env.clientId });
    const r = await run(url, corpLogin(who));
    assert.ok(r.landed?.searchParams.get('code'), `code issued (${r.html ?? ''})`);
    const res = await exchange(env, wire, r.landed, codeVerifier);
    assert.equal(res.authenticationMethod, 'SSO');
    assert.equal(res.user.emailVerified, true);
    assert.equal(res.organizationId, c.organizationId);
    const claims = await verifyAccessToken(env, res.accessToken);
    assert.equal(claims.org_id, c.organizationId);
    assert.equal(claims.role, 'member');
    const ms = await env.workos.userManagement.listOrganizationMemberships({ userId: res.user.id });
    assert.deepEqual(ms.data.map((m) => m.organizationId), [c.organizationId]);
    wire.note(`navigations: ${r.navigations.join(' | ')}`);
    wire.save(new URL(`providers/P3-${label}.json`, EVIDENCE));
  });
}

test('P4 an email in the verified domain of an SSO-required organization is routed to its IdP from the hosted page', async () => {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  await page.goto('http://localhost:3000/login');
  await page.waitForSelector('#username');
  await page.fill('#username', 'gina@globex.test');
  await page.click('#kc-login');
  await page.waitForURL('https://idp.localhost:8443/**');
  assert.ok(page.url().includes('/realms/corp/'));
  save('P4', { navigations: record.navigations });
  await ctx.close();
});

test('P5 listConnections shows each enterprise connection with its organization, type and state; Google is not listed', async () => {
  const wire = new Wire(); const env = await environment('env-a', { wire });
  const { all } = await connections(env);
  for (const c of all) { assert.ok(c.organizationId, c.name); assert.ok(c.type); assert.equal(c.state, 'active'); }
  assert.ok(all.find((c) => c.type === 'GenericOIDC') && all.find((c) => c.type === 'GenericSAML'));
  assert.ok(!all.some((c) => c.type === 'GoogleOAuth'));
  const one = await env.workos.sso.getConnection(all[0].id);
  assert.equal(one.id, all[0].id);
  wire.save(new URL('providers/P5.json', EVIDENCE));
});

test('P7 just-in-time provisioning off (admin UI): a new SSO user of the verified domain is refused with organization_membership_required; on again, provisioned', async () => {
  const env = await environment('env-a');
  const c = (await connections(env)).globex;
  const jit = (on) => kc('PUT', `/admin/realms/${REALM_A}/workos/dashboard/organizations/${c.organizationId}/jit`, { sso_jit: on });
  const who = uniqueEmail('jit', 'globex.test');
  await createUser('corp', { email: who, password: PASSWORD, first: 'Jit', last: 'User' });
  await jit(false);
  try {
    const { url } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: c.id, redirectUri: CB, clientId: env.clientId });
    const off = await run(url, corpLogin(who));
    assert.equal(off.landed?.searchParams.get('error'), 'access_denied');
    assert.equal(off.landed?.searchParams.get('error_description'), 'organization_membership_required');
    assert.equal(off.landed?.searchParams.get('code'), null);
  } finally { await jit(true); }
  const { url, codeVerifier } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: c.id, redirectUri: CB, clientId: env.clientId });
  const on = await run(url, corpLogin(who));
  assert.ok(on.landed?.searchParams.get('code'), `code issued (${on.html ?? ''})`);
  const res = await env.workos.userManagement.authenticateWithCode({ clientId: env.clientId, code: on.landed.searchParams.get('code'), codeVerifier });
  assert.equal(res.organizationId, c.organizationId);
  save('P7-jit', { off: 'organization_membership_required', on: res.organizationId });
});

test('P8 a connection as idp-wizard makes it (keycloak-orgs\' post org broker login, emails not trusted): JIT off refuses with no membership; on, one organization_membership.created and a verified email (D-131)', async () => {
  const env = await environment('env-a');
  const c = (await connections(env)).globex;
  const I = `/admin/realms/${REALM_A}/identity-provider/instances/globex-oidc`;
  const before = await kc('GET', I);
  const jit = (on) => kc('PUT', `/admin/realms/${REALM_A}/workos/dashboard/organizations/${c.organizationId}/jit`, { sso_jit: on });
  const who = uniqueEmail('wizard', 'globex.test');
  await createUser('corp', { email: who, password: PASSWORD, first: 'Wiz', last: 'Ard' });
  const since = new Date().toISOString();
  await kc('PUT', I, { ...before, trustEmail: false, postBrokerLoginFlowAlias: 'post org broker login' });
  try {
    await jit(false);
    try {
      const { url } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: c.id, redirectUri: CB, clientId: env.clientId });
      const off = await run(url, corpLogin(who));
      assert.equal(off.landed?.searchParams.get('error_description'), 'organization_membership_required');
      const u = (await env.workos.userManagement.listUsers({ email: who })).data[0];
      if (u) assert.equal((await env.workos.userManagement.listOrganizationMemberships({ userId: u.id, statuses: ['active', 'inactive', 'pending'] })).data.length, 0, 'no membership while JIT is off');
    } finally { await jit(true); }
    const { url, codeVerifier } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: c.id, redirectUri: CB, clientId: env.clientId });
    const on = await run(url, corpLogin(who));
    assert.ok(on.landed?.searchParams.get('code'), `code issued (${on.html ?? ''})`);
    const res = await env.workos.userManagement.authenticateWithCode({ clientId: env.clientId, code: on.landed.searchParams.get('code'), codeVerifier });
    assert.equal(res.organizationId, c.organizationId);
    assert.equal(res.user.emailVerified, true);
    let created = [];
    for (let i = 0; i < 20 && !created.length; i++) {
      const ev = await env.workos.events.listEvents({ events: ['organization_membership.created'], rangeStart: since, limit: 100 });
      created = ev.data.filter((e) => e.data.userId === res.user.id || e.data.user_id === res.user.id);
      if (!created.length) await sleep(250);
    }
    assert.equal(created.length, 1, 'one organization_membership.created');
    save('P8-wizard-connection', { off: 'organization_membership_required', on: res.organizationId, emailVerified: res.user.emailVerified, created: created.map((e) => e.id) });
  } finally { await kc('PUT', I, before); }
});

// ------------------------------------------------------------------ negative cases

test('N-P enterprise sign-in with an email outside the organization\'s verified domains is not joined to it', async () => {
  const wire = new Wire(); const env = await environment('env-a', { wire });
  const c = (await connections(env)).globex;
  const { url } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: c.id, redirectUri: CB, clientId: env.clientId });
  const r = await run(url, corpLogin('olly@outside.test'));
  assert.equal(r.landed?.searchParams.get('error'), 'access_denied');
  assert.equal(r.landed?.searchParams.get('error_description'), 'profile_not_allowed_outside_organization');
  assert.equal(r.landed?.searchParams.get('code'), null);
  const u = (await env.workos.userManagement.listUsers({ email: 'olly@outside.test' })).data[0];
  if (u) assert.equal((await env.workos.userManagement.listOrganizationMemberships({ userId: u.id })).data.length, 0);
  save('N-P-outside-domain', { callback: `${r.landed.origin}${r.landed.pathname}?${[...r.landed.searchParams].filter(([k]) => k !== 'state').map(([k, v]) => `${k}=${v}`).join('&')}`, navigations: r.navigations });
});

test('N-P enterprise sign-in matching an existing account whose email is unverified does not link without verification', async () => {
  const env = await environment('env-a');
  const c = (await connections(env)).initech;
  const email = uniqueEmail('existing', 'initech.test');
  await createUser('corp', { email, password: PASSWORD, first: 'Ex', last: 'Isting' });
  await env.fx.user({ email, verified: false });
  const { url } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: c.id, redirectUri: CB, clientId: env.clientId });
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage(); let landed;
  ctx.on('request', (r) => { if (r.url().startsWith('http://localhost:3999/')) landed = r.url(); });
  await page.goto(url);
  await corpLogin(email)(page);
  await page.waitForURL(`https://env-a.localhost:8443/realms/${REALM_A}/**`);
  await page.waitForLoadState('networkidle');
  const text = await page.innerText('body');
  assert.ok(/already exists|Account already exists|link/i.test(text), `Keycloak asks to confirm the existing account: ${text.slice(0, 200)}`);
  assert.equal(landed, undefined, 'no code issued');
  const users = await kc('GET', `/admin/realms/${REALM_A}/users?email=${encodeURIComponent(email)}&exact=true`);
  const links = await kc('GET', `/admin/realms/${REALM_A}/users/${users[0].id}/federated-identity`);
  assert.deepEqual(links, [], 'not linked');
  save('N-P-existing-unverified', { page: text.slice(0, 400), navigations: record.navigations, federatedIdentities: links });
  await ctx.close();
});

test('N-P connection_id from another environment is refused before any redirect', async () => {
  const a = await environment('env-a'), b = await environment('env-b');
  const bConn = (await b.workos.sso.listConnections()).data[0];
  const url = a.workos.userManagement.getAuthorizationUrl({ connectionId: bConn.id, redirectUri: CB, clientId: a.clientId, state: 's' });
  const r = await fetch(url, { redirect: 'manual' });
  assert.equal(r.status, 400); assert.equal(r.headers.get('location'), null); assert.equal(r.headers.get('x-workos-error'), 'connection_invalid');
  save('N-P-cross-env-connection', { status: r.status, location: r.headers.get('location'), error: r.headers.get('x-workos-error') });
});

/** Walks the IdP's answer by hand so it can be altered: OIDC redirect (state) or SAML auto-post form (SAMLResponse). */
async function tamperedIdpResponse(env, conn, email, kind) {
  const { url } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: conn.id, redirectUri: CB, clientId: env.clientId });
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage(); let landed, altered;
  ctx.on('request', (r) => { if (r.url().startsWith('http://localhost:3999/')) landed = r.url(); });
  await ctx.route('https://idp.localhost:8443/realms/corp/login-actions/authenticate**', async (route) => {
    if (route.request().method() !== 'POST') return route.continue();
    const resp = await route.fetch({ maxRedirects: 0 });
    if (kind === 'oidc') {
      const loc = new URL(resp.headers()['location']);
      loc.searchParams.set('state', loc.searchParams.get('state').slice(0, -3) + 'zzz');
      altered = 'state';
      return route.fulfill({ status: 200, contentType: 'text/html', body: `<script>location.href=${JSON.stringify(loc.toString())}</script>` });
    }
    let html = await resp.text();
    const m = html.match(/name="SAMLResponse" value="([^"]+)"/);
    const xml = Buffer.from(m[1], 'base64').toString('utf8');
    const changed = xml.replace(/>([^<@>]+)@initech\.test</, '>attacker@initech.test<');
    assert.notEqual(changed, xml);
    altered = 'NameID in a signed assertion';
    html = html.replace(m[1], Buffer.from(changed, 'utf8').toString('base64'));
    return route.fulfill({ status: resp.status(), headers: resp.headers(), body: html });
  });
  await page.goto(url);
  await corpLogin(email)(page);
  await sleep(3000);
  const text = (await page.innerText('body').catch(() => '')).slice(0, 300);
  await ctx.close();
  return { landed, altered, text, navigations: record.navigations };
}

test('N-P tampered OIDC state or SAML response: sign-in fails at Keycloak and no code is issued', async () => {
  const env = await environment('env-a');
  const c = await connections(env);
  const oidc = await tamperedIdpResponse(env, c.globex, 'sam@globex.test', 'oidc');
  assert.equal(oidc.landed, undefined, 'no code after a tampered OIDC state');
  const samlUser = uniqueEmail('sig', 'initech.test');
  await createUser('corp', { email: samlUser, password: PASSWORD, first: 'S', last: 'Ig' });
  const saml = await tamperedIdpResponse(env, c.initech, samlUser, 'saml');
  assert.equal(saml.landed, undefined, 'no code after a tampered SAML assertion');
  save('N-P-tampered', { oidc: { altered: oidc.altered, page: oidc.text }, saml: { altered: saml.altered, page: saml.text } });
});

test('P6 a second sign-in through a connection, as a different user, in a browser that is still signed in replaces the first (found with Okta after Entra)', async () => {
  const wire = new Wire(); const env = await environment('env-a', { wire });
  const c = await connections(env);
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  const landed = [];
  ctx.on('request', (r) => { if (r.url().startsWith(CB)) landed.push(new URL(r.url())); });
  const signIn = async (conn, email) => {
    const { url, codeVerifier } = await env.workos.userManagement.getAuthorizationUrlWithPKCE({ connectionId: conn.id, redirectUri: CB, clientId: env.clientId });
    const n = landed.length;
    await page.goto(url);
    await corpLogin(email)(page);
    for (let i = 0; i < 100 && landed.length === n; i++) await sleep(100);
    const got = landed[n];
    assert.ok(got?.searchParams.get('code'), `code issued for ${email}; page: ${got ? '' : (await page.innerText('body').catch(() => '')).slice(0, 300)}`);
    return exchange(env, wire, got, codeVerifier);
  };
  const first = await signIn(c.globex, 'sam@globex.test');
  assert.equal(first.user.email, 'sam@globex.test');
  // a different person at the IdP; this browser's env-a Keycloak session (sam) is still alive
  await ctx.clearCookies({ domain: 'idp.localhost' });
  const second = await signIn(c.initech, 'ian@initech.test');
  assert.equal(second.user.email, 'ian@initech.test');
  assert.equal(second.organizationId, c.initech.organizationId);
  // the first sign-in's WorkOS session is unaffected: its refresh token still works
  const refreshed = await env.workos.userManagement.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: first.refreshToken });
  assert.equal(decodeJwt(refreshed.accessToken).sid, decodeJwt(first.accessToken).sid);
  await ctx.close();
  save('P6-second-user-same-browser', { navigations: record.navigations, wire: wire.entries });
});
