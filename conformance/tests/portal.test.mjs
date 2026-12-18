// P1–P3 and the Admin Portal negative cases (.dev/next-scope-criteria.md §4), through the unchanged SDK.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { environment, stack } from '../lib/env.mjs';
import { suite, fails, tag, kc } from '../lib/suite.mjs';
import { sql } from '../lib/checks.mjs';
import { launch, context } from '../lib/browser.mjs';
// the Keycloak realms behind env-a and env-b (TWERKOS_ENVS can point them at another environment)
const REALM_A = stack().envs['env-a'].realm, REALM_B = stack().envs['env-b'].realm;
const { host: HOST_A, origin: ORIGIN_A, clientId: CLIENT_A } = stack().envs['env-a'];
const esc = (x) => x.replace(/[.*+?^${}()|[\]\\/]/g, '\\$&');

const S = suite('portal');
let browser;
before(async () => { browser = await launch(); });
after(async () => { await browser?.close(); });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const p2org = async (name) => (await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(name)}`))[0];

async function open(link, settle = 6000) {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  const apiCalls = [];
  page.on('response', (r) => { const u = new URL(r.url()); if (u.pathname.includes('/orgs/')) apiCalls.push(`${r.status()} ${r.request().method()} ${u.pathname}`); });
  const res = await page.goto(link).catch((e) => ({ error: e.message }));
  await sleep(settle);
  return { ctx, page, record, apiCalls, status: res?.status?.(), text: () => page.innerText('body').catch(() => '') };
}

test('P1 generateLink({ intent: "sso" }): the link opens the idp-wizard for that organization, signed in; P3 the token is stored hashed', async () => {
  const { w, save, note } = await S.setup('P1-P3');
  const o = await w.organizations.createOrganization({ name: `Portal ${tag()}` });
  const p2 = await p2org(o.name);
  const { link } = await w.adminPortal.generateLink({ intent: 'sso', organization: o.id, returnUrl: 'http://localhost:3000/settings' });
  assert.match(link, new RegExp(`^${esc(ORIGIN_A)}/portal/launch/[A-Za-z0-9_-]{43}$`));
  const token = link.split('/').pop();
  const row = sql(`select token_hash || '|' || intent || '|' || (expires_at - created_at) from wos_portal_link where org_id = '${p2.id}'`);
  assert.ok(!row.includes(token), 'the token is not in the table');
  assert.match(row, /^[0-9a-f]{64}\|sso\|300000$/, 'a hash, the intent, five minutes');
  const b = await open(link);
  assert.match(b.page.url(), new RegExp(`^${esc(ORIGIN_A)}/realms/${REALM_A}/wizard/`), `landed in the wizard: ${b.page.url()}`);
  assert.ok(b.record.navigations.some((n) => n.includes(`/realms/${REALM_A}/login-actions/action-token`)), 'through a Phase Two portal-link action token');
  // signed in as the organization's Phase Two admin, and only for this organization
  const cookies = await b.ctx.cookies(`${ORIGIN_A}/realms/${REALM_A}/`);
  assert.ok(cookies.some((c) => c.name.startsWith('KEYCLOAK_IDENTITY')), 'a Keycloak session exists in the browser');
  const me = await b.page.evaluate(async (realm) => {
    // the wizard's own token, from its oidc client storage or a silent token request
    const r = await fetch(`${location.origin}/realms/${realm}/protocol/openid-connect/auth?client_id=idp-wizard&redirect_uri=${encodeURIComponent(location.origin + `/realms/${realm}/wizard/`)}&response_type=code&scope=openid&prompt=none&code_challenge=x&code_challenge_method=plain`, { redirect: 'manual' }).catch(() => null);
    return r ? r.type : 'failed';
  }, REALM_A);
  note(`silent authorization for idp-wizard in the portal browser: ${me} (a redirect means the session is signed in)`);
  const sessions = await kc('GET', `/admin/realms/${REALM_A}/users?username=${encodeURIComponent(`org-admin-${p2.id}`)}&exact=true`);
  const userSessions = await kc('GET', `/admin/realms/${REALM_A}/users/${sessions[0].id}/sessions`);
  assert.equal(userSessions.length, 1, 'the organization admin user has the one session this link started');
  assert.ok(Object.values(userSessions[0].clients).includes('idp-wizard'));
  const text = await b.text();
  note(`wizard page: ${text.replace(/\s+/g, ' ').slice(0, 200)}`);
  note(`navigations: ${b.record.navigations.join(' -> ')}`);
  await b.ctx.close();
  save();
});

test('P2 intent domain_verification lands on the admin portal\'s domains screen for that organization', async () => {
  const { w, save, note } = await S.setup('P2');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Portal ${t}` });
  const d = await w.organizationDomains.createOrganizationDomain({ organizationId: o.id, domain: `portal-${t}.example.test` });
  const p2 = await p2org(o.name);
  const { link } = await w.adminPortal.generateLink({ intent: 'domain_verification', organization: o.id });
  const b = await open(link, 9000);
  // the portal's domains area for this organization (the portal itself may move on to its "add" sub-screen)
  assert.ok(new URL(b.page.url()).pathname.startsWith(`/realms/${REALM_A}/portal/organizations/${p2.id}/domains`), `landed in the domains area: ${b.page.url()}`);
  assert.ok(b.record.navigations.some((n) => n.endsWith(`/realms/${REALM_A}/portal/organizations/${p2.id}/domains`)), 'the link went to the domains screen');
  const text = (await b.text()).replace(/\s+/g, ' ');
  assert.match(text, /domain/i, `a domains screen: ${text.slice(0, 300)}`);
  assert.ok(b.apiCalls.some((c) => c.startsWith('200') && c.includes(`/orgs/${p2.id}`)), `the portal read this organization through Phase Two's API: ${b.apiCalls.join(' | ')}`);
  assert.ok(!b.apiCalls.some((c) => /\/orgs\/[0-9a-f-]{36}/.test(c) && !c.includes(p2.id)), 'and no other organization');
  note(`domains screen: ${text.slice(0, 260)}`);
  note(`Phase Two API calls made by the portal: ${[...new Set(b.apiCalls)].join(' | ')}`);
  assert.equal(d.state, 'pending');
  await b.ctx.close();
  save();
});

test('P4 intent dsync opens idp-wizard for that organization (its SCIM wizards; the provider list before a directory exists)', async () => {
  const { w, save, note } = await S.setup('P4');
  const o = await w.organizations.createOrganization({ name: `Portal ${tag()}` });
  const p2 = await p2org(o.name);
  const { link } = await w.adminPortal.generateLink({ intent: 'dsync', organization: o.id });
  assert.match(link, new RegExp(`^${esc(ORIGIN_A)}/portal/launch/[A-Za-z0-9_-]{43}$`));
  const r = await fetch(link, { redirect: 'manual' });
  assert.equal(r.status, 302);
  const location = new URL(r.headers.get('location'));
  assert.equal(location.pathname, `/realms/${REALM_A}/login-actions/action-token`);
  assert.equal(location.searchParams.get('client_id'), 'idp-wizard');
  const jwt = JSON.parse(Buffer.from(location.searchParams.get('key').split('.')[1], 'base64url'));
  assert.equal(jwt.org_id, p2.id);
  assert.equal(jwt.rdu, `${ORIGIN_A}/realms/${REALM_A}/wizard/?org_id=${p2.id}`);
  note(`dsync link target: ${jwt.rdu.replace(ORIGIN_A, '')}`);
  // in a browser, a second link lands in the wizard, signed in
  const again = await w.adminPortal.generateLink({ intent: 'dsync', organization: o.id });
  const b = await open(again.link);
  assert.match(b.page.url(), new RegExp(`^${esc(ORIGIN_A)}/realms/${REALM_A}/wizard/`), `landed in the wizard: ${b.page.url()}`);
  note(`wizard page: ${(await b.text()).replace(/\s+/g, ' ').slice(0, 200)}`);
  await b.ctx.close();
  save();
});

test('P-N1..N5 portal negative cases', async () => {
  const { w, raw, save } = await S.setup('P-N');
  const o = await w.organizations.createOrganization({ name: `Portal ${tag()}` });
  const p2 = await p2org(o.name);
  // N1 a link works once
  const { link } = await w.adminPortal.generateLink({ intent: 'sso', organization: o.id });
  const first = await fetch(link, { redirect: 'manual' });
  assert.equal(first.status, 302);
  assert.match(first.headers.get('location'), new RegExp(`/realms/${REALM_A}/login-actions/action-token\\?key=`));
  const second = await fetch(link, { redirect: 'manual' });
  assert.equal(second.status, 400);
  assert.equal(second.headers.get('x-workos-error'), 'portal_link_invalid');
  // the Phase Two token minted on redemption lives one minute
  const jwt = JSON.parse(Buffer.from(new URL(first.headers.get('location')).searchParams.get('key').split('.')[1], 'base64url'));
  assert.ok(jwt.exp - Math.floor(Date.now() / 1000) <= 60 && jwt.exp > Date.now() / 1000);
  assert.equal(jwt.org_id, p2.id);
  // N2 after five minutes
  const late = await w.adminPortal.generateLink({ intent: 'sso', organization: o.id });
  sql(`update wos_portal_link set expires_at = ${Date.now() - 1000} where org_id = '${p2.id}' and used_at is null`);
  assert.equal((await fetch(late.link, { redirect: 'manual' })).status, 400);
  // N3 other intents
  for (const intent of ['audit_logs', 'log_streams', 'certificate_renewal']) await fails(() => w.adminPortal.generateLink({ intent, organization: o.id }), 501, 'unsupported_operation');
  // N4 validation, with the WorkOS messages
  const e1 = await fails(() => w.adminPortal.generateLink({ intent: 'nope', organization: o.id }), 400, 'invalid_portal_link_intent');
  assert.equal(e1.message, "You must provide a valid intent to generate a Portal Link, received 'nope'.");
  const e2 = await raw('POST', '/portal/generate_link', { body: { organization: o.id } });
  assert.deepEqual(e2.body, { message: "You must provide a valid intent to generate a Portal Link, received 'undefined'.", code: 'invalid_portal_link_intent' });
  const e3 = await raw('POST', '/portal/generate_link', { body: { intent: 'sso' } });
  assert.equal(e3.status, 422);
  assert.deepEqual(e3.body, { message: 'Validation failed', errors: [{ field: 'organization', code: 'organization must be a string' }] });
  await fails(() => w.adminPortal.generateLink({ intent: 'sso', organization: 'org_01XXXXXXXXXXXXXXXXXXXXXXXX' }), 404, 'entity_not_found');
  assert.equal((await raw('POST', '/portal/generate_link', { body: { intent: 'sso', organization: o.id }, key: null })).status, 401);
  // N5 a link of one environment is unknown on another
  const fresh = await w.adminPortal.generateLink({ intent: 'sso', organization: o.id });
  const onB = await fetch(fresh.link.replace(HOST_A, stack().envs['env-b'].host), { redirect: 'manual' });
  assert.equal(onB.status, 400);
  assert.equal((await fetch(fresh.link, { redirect: 'manual' })).status, 302, 'and still good where it belongs');
  // an organization of another environment cannot be named
  const b = await environment('env-b');
  await fails(() => b.workos.adminPortal.generateLink({ intent: 'sso', organization: o.id }), 404, 'entity_not_found');
  // revoke_link needs WorkOS's external_user_id model, which has no counterpart here
  assert.equal((await raw('POST', '/portal/revoke_link', { body: { organization: o.id, external_user_id: 'x' } })).status, 501);
  save();
});
