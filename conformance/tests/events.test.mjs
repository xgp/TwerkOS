// E1–E7 and their negative cases (docs/next-scope-criteria.md §5), through the unchanged SDK.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { environment, uniqueEmail, PASSWORD, ROOT } from '../lib/env.mjs';
import { suite, fails, tag, newUser, kc, kcUserId } from '../lib/suite.mjs';
import { sql } from '../lib/checks.mjs';
import { receiver } from '../lib/hook-receiver.mjs';

const S = suite('events');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const keys = (o) => Object.keys(o).sort();
/** Every event of the given names since `from`, read page by page as the SDK does. */
async function eventsSince(w, names, from, extra = {}) {
  const out = [];
  let page = await w.events.listEvents({ events: names, rangeStart: from, limit: 100, ...extra });
  for (;;) {
    out.push(...page.data);
    if (!page.listMetadata.after) break;
    page = await w.events.listEvents({ events: names, after: page.listMetadata.after, limit: 100, ...extra });
  }
  return out;
}
/** The key sets real WorkOS sent for each event type (captures/workos-real/next-scope/events.json and webhooks.json). */
function capturedShapes() {
  const shapes = {};
  for (const f of ['events', 'webhooks']) for (const e of JSON.parse(readFileSync(new URL(`captures/workos-real/next-scope/${f}.json`, ROOT), 'utf8'))) {
    for (const ev of e.events ?? (e.webhook_delivery ? [e.webhook_delivery.body] : [])) (shapes[ev.event] ??= new Set()).add(JSON.stringify(keys(ev.data)));
  }
  return shapes;
}
const ALL = ['user.created', 'user.updated', 'user.deleted', 'organization.created', 'organization.updated', 'organization.deleted', 'organization_domain.created', 'organization_domain.updated', 'organization_domain.deleted', 'organization_domain.verified',
  'organization_membership.created', 'organization_membership.updated', 'organization_membership.deleted', 'invitation.created', 'invitation.accepted', 'invitation.revoked', 'invitation.resent',
  'role.created', 'role.updated', 'organization_role.created', 'organization_role.updated', 'organization_role.deleted', 'permission.created', 'permission.updated', 'permission.deleted',
  'session.created', 'session.revoked', 'authentication.password_succeeded', 'authentication.password_failed', 'authentication.magic_auth_succeeded', 'magic_auth.created', 'connection.deleted'];

test('E1 each write through the API appends one event, shaped as real WorkOS shapes it', async () => {
  const { w, um, env, raw, wire, save, note } = await S.setup('E1');
  const t = tag(), from = new Date(Date.now() - 1000).toISOString();
  const expect = [];
  const did = async (name, fn) => { const r = await fn(); expect.push(name); return r; };
  await did('permission.created', () => w.authorization.createPermission({ slug: `ev:p-${t}`, name: 'P' }));
  await did('permission.updated', () => w.authorization.updatePermission(`ev:p-${t}`, { name: 'P2' }));
  await did('role.created', () => w.authorization.createEnvironmentRole({ slug: `ev-role-${t}`, name: 'Ev' }));
  await did('role.updated', () => w.authorization.setEnvironmentRolePermissions(`ev-role-${t}`, { permissions: [`ev:p-${t}`] }));
  const o = await did('organization.created', () => w.organizations.createOrganization({ name: `Ev ${t}` }));
  await did('organization.updated', () => w.organizations.updateOrganization({ organization: o.id, name: `Ev2 ${t}` }));
  const d = await did('organization_domain.created', () => w.organizationDomains.createOrganizationDomain({ organizationId: o.id, domain: `ev-${t}.example.test` }));
  await did('organization_domain.updated', () => w.organizationDomains.verifyOrganizationDomain(d.id));
  await did('organization_domain.deleted', () => w.organizationDomains.deleteOrganizationDomain(d.id));
  await did('organization_role.created', () => w.authorization.createOrganizationRole(o.id, { slug: `org-ev-${t}`, name: 'Org ev' }));
  await did('organization_role.updated', () => w.authorization.updateOrganizationRole(o.id, `org-ev-${t}`, { name: 'Org ev 2' }));
  await did('organization_role.deleted', () => w.authorization.deleteOrganizationRole(o.id, `org-ev-${t}`));
  const u = await did('user.created', () => um.createUser({ email: uniqueEmail('ev'), password: PASSWORD, emailVerified: true }));
  await did('user.updated', () => um.updateUser({ userId: u.id, firstName: 'Ev' }));
  const m = await did('organization_membership.created', () => um.createOrganizationMembership({ organizationId: o.id, userId: u.id }));
  await did('organization_membership.updated', () => um.updateOrganizationMembership(m.id, { roleSlug: `ev-role-${t}` }));
  const inv = await did('invitation.created', () => um.sendInvitation({ email: uniqueEmail('evinv'), organizationId: o.id }));
  await did('invitation.resent', () => um.resendInvitation(inv.id));
  await did('invitation.revoked', () => um.revokeInvitation(inv.id));
  await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: 'wrong password 1' }).catch(() => {}); expect.push('authentication.password_failed');
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }); expect.push('authentication.password_succeeded', 'session.created');
  await did('session.revoked', () => um.revokeSession({ sessionId: JSON.parse(Buffer.from(s.accessToken.split('.')[1], 'base64url')).sid }));
  await did('organization_membership.updated', () => um.deactivateOrganizationMembership(m.id));
  await did('organization_membership.deleted', () => um.deleteOrganizationMembership(m.id));
  await did('user.deleted', () => um.deleteUser(u.id));
  await did('organization.deleted', () => w.organizations.deleteOrganization(o.id));
  await did('permission.deleted', () => w.authorization.deletePermission(`ev:p-${t}`));

  const mine = (e) => JSON.stringify(e).includes(t) || JSON.stringify(e).includes(u.id) || JSON.stringify(e).includes(o.id) || JSON.stringify(e).includes(u.email);
  const got = (await eventsSince(w, ALL, from)).filter(mine);
  // role.updated also follows the permission delete (the permission leaves the role); everything else is one event per write
  assert.deepEqual(got.map((e) => e.event).filter((n) => n !== 'role.updated'), expect.filter((n) => n !== 'role.updated'), 'one event per write, in order');
  assert.ok(got.filter((e) => e.event === 'role.updated').length >= 1);
  const shapes = capturedShapes();
  const compared = [];
  // shapes are compared on the wire (the SDK renames keys): the same events, read raw
  const wireEvents = [];
  for (let after; ;) {
    const r = await raw('GET', `/events?${ALL.map((n) => `events=${n}`).join('&')}&limit=100${after ? `&after=${after}` : `&range_start=${from}`}`);
    wireEvents.push(...r.body.data); after = r.body.list_metadata.after; if (!after) break;
  }
  for (const e of wireEvents.filter(mine)) {
    assert.match(e.id, /^event_[0-9A-Z]{26}$/);
    assert.ok(e.created_at);
    if (!shapes[e.event]) continue; // not captured from real WorkOS (organization_role.deleted, session.revoked, invitation.resent, role.created)
    const allowed = [...shapes[e.event]].map((x) => JSON.parse(x));
    // session.created was captured for a session without an organization; with one, organization_id is present
    const k = keys(e.data).filter((x) => !(e.event === 'session.created' && x === 'organization_id'));
    assert.ok(allowed.some((a) => JSON.stringify(a) === JSON.stringify(k)), `${e.event}: keys ${k.join(',')} are not a captured shape (${allowed.map((a) => a.join(',')).join(' | ')})`);
    compared.push(e.event);
  }
  note(`event types whose data keys equal a shape captured from real WorkOS: ${[...new Set(compared)].join(', ')}`);
  note(`event types produced here that the capture did not include: ${[...new Set(got.map((e) => e.event))].filter((n) => !shapes[n]).join(', ')}`);
  const created = got.find((e) => e.event === 'user.created');
  assert.equal(created.data.email, u.email);
  assert.deepEqual(got.find((e) => e.event === 'authentication.password_failed').data.error, { code: 'invalid_credentials', message: `Invalid credentials for '${u.email}'.` });
  assert.ok(!('token' in got.find((e) => e.event === 'invitation.created').data), 'no invitation token in events');
  for (const e of wire.entries) if (Array.isArray(e.response?.body?.data) && e.request.url.includes('/events?')) e.response.body.data = e.response.body.data.filter(mine); // evidence: this test's events only
  save();
});

test('E2 listEvents: oldest first, the after cursor, ranges, the organization filter, the envelope', async () => {
  const { w, um, raw, save } = await S.setup('E2');
  const t = tag(), from = new Date(Date.now() - 1000).toISOString();
  const a = await w.organizations.createOrganization({ name: `E2 a ${t}` }), b = await w.organizations.createOrganization({ name: `E2 b ${t}` });
  const users = [];
  for (let i = 0; i < 5; i++) { users.push(await um.createUser({ email: uniqueEmail(`e2-${t}`) })); await sleep(3); }
  await um.createOrganizationMembership({ organizationId: a.id, userId: users[0].id });
  await um.createOrganizationMembership({ organizationId: b.id, userId: users[1].id });
  const p1 = await raw('GET', `/events?events=user.created&range_start=${from}&limit=2`);
  assert.deepEqual(Object.keys(p1.body), ['object', 'data', 'list_metadata']);
  assert.deepEqual(Object.keys(p1.body.list_metadata), ['after']);
  assert.deepEqual(Object.keys(p1.body.data[0]), ['object', 'id', 'event', 'data', 'created_at', 'context']);
  assert.equal(p1.body.data[0].object, 'event');
  const all = (await eventsSince(w, ['user.created'], from)).filter((e) => e.data.email.includes(`e2-${t}`));
  assert.deepEqual(all.map((e) => e.data.id), users.map((u) => u.id), 'oldest first');
  const after = await w.events.listEvents({ events: ['user.created'], after: all[1].id, limit: 100 });
  assert.deepEqual(after.data.filter((e) => e.data.email.includes(`e2-${t}`)).map((e) => e.data.id), users.slice(2).map((u) => u.id));
  const until = await w.events.listEvents({ events: ['user.created'], rangeStart: from, rangeEnd: new Date(all[2].createdAt).toISOString(), limit: 100 });
  assert.deepEqual(until.data.filter((e) => e.data.email.includes(`e2-${t}`)).map((e) => e.data.id), users.slice(0, 3).map((u) => u.id));
  const forA = await w.events.listEvents({ events: ['organization_membership.created', 'organization.created'], organizationId: a.id });
  assert.deepEqual(forA.data.map((e) => e.event), ['organization.created', 'organization_membership.created']);
  assert.ok(forA.data.every((e) => JSON.stringify(e.data).includes(a.id)));
  assert.deepEqual((await raw('GET', '/events?events=user.created&organization_id=org_01XXXXXXXXXXXXXXXXXXXXXXXX')).body, { object: 'list', data: [], list_metadata: { after: null } });
  assert.deepEqual((await raw('GET', '/events?events=user.created&after=event_01XXXXXXXXXXXXXXXXXXXXXXXX')).body, { object: 'list', data: [], list_metadata: { after: null } });
  // `before` and `order` are ignored, as real WorkOS ignores them
  const ign = await raw('GET', `/events?events=user.created&range_start=${from}&order=desc&before=${all[3].id}&limit=1`);
  assert.equal(ign.body.data[0].id, p1.body.data[0].id);
  const brackets = await raw('GET', `/events?events[]=user.created&range_start=${from}&limit=1`);
  assert.equal(brackets.body.data[0].id, p1.body.data[0].id);
  save();
});

test('E3 changes made outside the API reach the log through the listener', async () => {
  const { w, um, save } = await S.setup('E3');
  const t = tag(), from = new Date(Date.now() - 1000).toISOString();
  // a user made and changed in the admin console
  const email = `console-${t}@example.test`;
  const made = await kc('POST', '/admin/realms/env-a/users', { username: email, email, enabled: true, emailVerified: true, firstName: 'Con', lastName: 'Sole' }, { raw: true });
  const kcId = made.headers.get('location').split('/').pop();
  await kc('PUT', `/admin/realms/env-a/users/${kcId}`, { firstName: 'Changed' });
  // an organization, a member, a role and a role grant made in Phase Two
  const org = await kc('POST', '/realms/env-a/orgs', { name: `P2 ${t}`, domains: [`p2-${t}.example.test`] }, { raw: true });
  const p2id = org.headers.get('location').split('/').pop();
  await kc('PUT', `/realms/env-a/orgs/${p2id}`, { name: `P2 ${t}`, displayName: `P2 renamed ${t}` }, { ok: [204] });
  await kc('PUT', `/realms/env-a/orgs/${p2id}/members/${kcId}`, undefined, { ok: [201] });
  await kc('POST', `/realms/env-a/orgs/${p2id}/roles`, { name: `org-p2-${t}` }, { ok: [201] });
  await kc('PUT', `/realms/env-a/orgs/${p2id}/roles/admin/users/${kcId}`, undefined, { ok: [201] });
  await kc('DELETE', `/realms/env-a/orgs/${p2id}/members/${kcId}`, undefined, { ok: [204] });
  await kc('DELETE', `/realms/env-a/orgs/${p2id}`, undefined, { ok: [204] });
  await kc('DELETE', `/admin/realms/env-a/users/${kcId}`);
  const all = await eventsSince(w, ALL, from);
  // membership events carry IDs only: find this test's user and organization first
  const ids = all.filter((e) => JSON.stringify(e).includes(t) && ['user.created', 'organization.created'].includes(e.event)).map((e) => e.data.id);
  const got = all.filter((e) => { const j = JSON.stringify(e); return j.includes(t) || ids.some((id) => j.includes(id)); });
  const names = got.map((e) => e.event);
  for (const n of ['user.created', 'user.updated', 'organization.created', 'organization.updated', 'organization_membership.created', 'organization_role.created', 'organization_membership.updated', 'organization_membership.deleted', 'organization.deleted', 'user.deleted'])
    assert.ok(names.includes(n), `${n} (got ${names.join(', ')})`);
  const userCreated = got.find((e) => e.event === 'user.created');
  assert.match(userCreated.data.id, /^user_/, 'the listener gave the user a WorkOS ID');
  assert.equal(got.find((e) => e.event === 'user.updated').data.firstName, 'Changed');
  const orgCreated = got.find((e) => e.event === 'organization.created');
  assert.match(orgCreated.data.id, /^org_/);
  assert.deepEqual(orgCreated.data.domains.map((d) => d.domain), [`p2-${t}.example.test`]);
  assert.equal(got.find((e) => e.event === 'organization.updated').data.name, `P2 renamed ${t}`);
  const mc = got.find((e) => e.event === 'organization_membership.created');
  assert.equal(mc.data.userId, userCreated.data.id);
  assert.equal(mc.data.organizationId, orgCreated.data.id);
  assert.deepEqual(got.find((e) => e.event === 'organization_membership.updated').data.role, { slug: 'admin' });
  assert.equal(got.find((e) => e.event === 'organization_membership.deleted').data.id, mc.data.id);
  assert.equal(um !== undefined, true);
  save();
});

test('E4 webhook endpoints: create (secret), list, get, update, delete; E-N3 their validation', async () => {
  const { w, raw, save } = await S.setup('E4');
  const t = tag(), url = `https://hooks-${t}.example.test/hook`;
  const ep = await w.webhooks.createWebhookEndpoint({ endpointUrl: url, events: ['user.created', 'organization.created'] });
  assert.match(ep.id, /^we_[0-9A-Z]{26}$/);
  assert.match(ep.secret, /^[A-Za-z0-9]{25}$/);
  assert.equal(ep.status, 'enabled');
  assert.deepEqual(ep.events, ['user.created', 'organization.created']);
  const stored = sql(`select secret_enc from wos_webhook_endpoint where id = '${ep.id}'`);
  assert.ok(!stored.includes(ep.secret), 'the signing secret is encrypted at rest');
  const listed = (await (await w.webhooks.listWebhookEndpoints()).autoPagination()).find((e) => e.id === ep.id);
  assert.equal(listed.secret, ep.secret);
  const one = await raw('GET', `/webhook_endpoints/${ep.id}`);
  assert.deepEqual(Object.keys(one.body), ['object', 'id', 'endpoint_url', 'secret', 'status', 'events', 'created_at', 'updated_at']);
  assert.deepEqual((await w.webhooks.updateWebhookEndpoint({ id: ep.id, events: ['user.deleted'] })).events, ['user.deleted']);
  assert.equal((await w.webhooks.updateWebhookEndpoint({ id: ep.id, status: 'disabled' })).status, 'disabled');
  assert.equal((await w.webhooks.updateWebhookEndpoint({ id: ep.id, status: 'enabled' })).status, 'enabled');
  // E-N3
  for (const bad of ['nope', `http://hooks-${t}.example.test/hook`]) {
    const e = await raw('POST', '/webhook_endpoints', { body: { endpoint_url: bad, events: ['user.created'] }, headers: { 'x-test': 'https-only' } });
    if (bad.startsWith('http://')) { await w.webhooks.deleteWebhookEndpoint({ id: e.body.id }); continue; } // the local environments allow http receivers (workos.webhooks.allow_http); env-b below, with the setting removed, does not
    assert.deepEqual(e.body, { message: 'The `endpoint_url` must be an HTTPS URL', code: 'invalid_url' });
  }
  await kc('PUT', '/realms/env-b/workos/admin/environment', { hostname: 'env-b.localhost', origin: 'https://env-b.localhost:8443', 'workos.webhooks.allow_http': null });
  try {
    const b = await environment('env-b');
    const e = await fails(() => b.workos.webhooks.createWebhookEndpoint({ endpointUrl: `http://hooks-${t}.example.test/hook`, events: ['user.created'] }), 422, 'invalid_url');
    assert.equal(e.message, 'The `endpoint_url` must be an HTTPS URL');
  } finally { await kc('PUT', '/realms/env-b/workos/admin/environment', { hostname: 'env-b.localhost', origin: 'https://env-b.localhost:8443', 'workos.webhooks.allow_http': 'true' }); }
  const unknown = await raw('POST', '/webhook_endpoints', { body: { endpoint_url: `${url}2`, events: ['nope.nope'] } });
  assert.deepEqual(unknown.body, { code: 'invalid_request_parameters', message: 'Validation failed', errors: [{ code: 'unknown_event_type', message: '`nope.nope` is not a supported event type' }] });
  const none = await raw('POST', '/webhook_endpoints', { body: { endpoint_url: `${url}3`, events: [] } });
  assert.deepEqual(none.body.errors, [{ code: 'events_array_required', message: 'Events must be a non-empty array.' }]);
  const dup = await fails(() => w.webhooks.createWebhookEndpoint({ endpointUrl: url, events: ['user.created'] }), 409, 'duplicate_endpoint');
  assert.equal(dup.message, `A Webhook Endpoint with the endpoint url '${url}' already exists.`);
  await fails(() => w.webhooks.updateWebhookEndpoint({ id: 'we_01XXXXXXXXXXXXXXXXXXXXXXXX', status: 'disabled' }), 404, 'entity_not_found');
  const del = await raw('DELETE', `/webhook_endpoints/${ep.id}`);
  assert.equal(del.status, 204);
  await fails(() => w.webhooks.deleteWebhookEndpoint({ id: ep.id }), 404, 'entity_not_found');
  save();
});

test('E5 a delivery whose WorkOS-Signature the unchanged SDK accepts; E7 unsubscribed and disabled endpoints receive nothing; E-N5 tampering fails verification', async () => {
  const { w, um, save, note } = await S.setup('E5-E7');
  const t = tag();
  const rx = await receiver();
  try {
    const ep = await w.webhooks.createWebhookEndpoint({ endpointUrl: rx.url('/subscribed'), events: ['user.created', 'user.updated'] });
    const other = await w.webhooks.createWebhookEndpoint({ endpointUrl: rx.url('/other-events'), events: ['organization.deleted'] });
    const off = await w.webhooks.createWebhookEndpoint({ endpointUrl: rx.url('/disabled'), events: ['user.created'] });
    await w.webhooks.updateWebhookEndpoint({ id: off.id, status: 'disabled' });
    const u = await um.createUser({ email: `hook-${t}@example.test`, firstName: 'Zoë', lastName: 'O\'Brien / "quoted"' });
    const [d] = await rx.wait(1, (r) => r.path === '/subscribed');
    assert.ok(d, 'delivered');
    assert.equal(d.headers['content-type'], 'application/json');
    const sig = d.headers['workos-signature'];
    assert.match(sig, /^t=\d{13}, v1=[0-9a-f]{64}$/, 'the header as real WorkOS sends it');
    // the unchanged SDK verifies it: from the raw body, as an app's webhook route would
    const event = await w.webhooks.constructEvent({ payload: JSON.parse(d.body), sigHeader: sig, secret: ep.secret });
    assert.equal(event.event, 'user.created');
    assert.equal(event.data.id, u.id);
    assert.equal(event.data.firstName, 'Zoë');
    assert.match(event.id, /^event_/);
    assert.deepEqual(Object.keys(JSON.parse(d.body)), ['object', 'id', 'event', 'data', 'created_at', 'context']);
    // the delivered event is the one in the log
    const logged = await w.events.listEvents({ events: ['user.created'], rangeStart: new Date(Date.now() - 60000).toISOString(), limit: 100 });
    assert.ok(logged.data.some((e) => e.id === event.id));
    // E-N5
    const bad = async (o) => { try { await w.webhooks.constructEvent({ payload: JSON.parse(d.body), sigHeader: sig, secret: ep.secret, ...o }); return 'accepted'; } catch (e) { return `${e.constructor.name}: ${e.message}`; } };
    const tampered = JSON.parse(d.body); tampered.data.email = 'attacker@example.test';
    const results = {
      'wrong secret': await bad({ secret: other.secret }),
      'changed body': await bad({ payload: tampered }),
      'old timestamp (tolerance 1 ms)': await bad({ tolerance: 1 }),
      'signature of another delivery': await bad({ sigHeader: sig.replace(/v1=.{8}/, 'v1=00000000') }),
    };
    for (const [k, v] of Object.entries(results)) assert.match(v, /^SignatureVerificationException/, k);
    note(`SDK verification of tampered deliveries: ${JSON.stringify(results)}`);
    // E7
    await um.updateUser({ userId: u.id, lastName: 'Changed' });
    await rx.wait(2, (r) => r.path === '/subscribed');
    await sleep(3000);
    assert.deepEqual(rx.got.filter((r) => r.path === '/subscribed').map((r) => JSON.parse(r.body).event), ['user.created', 'user.updated']);
    assert.equal(rx.got.filter((r) => r.path === '/other-events').length, 0, 'an endpoint not subscribed to the event receives nothing');
    assert.equal(rx.got.filter((r) => r.path === '/disabled').length, 0, 'a disabled endpoint receives nothing');
    for (const e of [ep, other, off]) await w.webhooks.deleteWebhookEndpoint({ id: e.id });
  } finally { await rx.close(); }
  save();
});

test('E6 delivery is durable: a failing endpoint is retried with back-off, and a delivery pending at a restart is made after it; G7 the listener survives the restart', async () => {
  const { w, um, save, note } = await S.setup('E6');
  const t = tag();
  // retried: the first two attempts are answered 500 (the local environments retry after 2 s, 2 s, 4 s)
  const flaky = await receiver({ status: (n) => (n < 2 ? 500 : 200) });
  let ep;
  try {
    ep = await w.webhooks.createWebhookEndpoint({ endpointUrl: flaky.url(), events: ['user.created'] });
    const u = await um.createUser({ email: `retry-${t}@example.test` });
    const got = await flaky.wait(3, () => true, 30000);
    assert.equal(got.length, 3, 'two failures, then delivered');
    assert.deepEqual(got.map((g) => g.answered), [500, 500, 200]);
    assert.ok(got.every((g) => JSON.parse(g.body).data.id === u.id), 'the same event each time');
    assert.equal(new Set(got.map((g) => JSON.parse(g.body).id)).size, 1);
    const gaps = [got[1].at - got[0].at, got[2].at - got[1].at];
    assert.ok(gaps.every((g) => g >= 1500), `back-off between attempts: ${gaps.join(' ms, ')} ms`);
    const row = sql(`select status || '|' || attempts || '|' || last_status from wos_webhook_delivery where endpoint_id = '${ep.id}'`);
    assert.equal(row, 'delivered|3|200');
    note(`attempts answered ${got.map((g) => g.answered).join(', ')} with gaps of ${gaps.join(' ms and ')} ms; outbox row: ${row}`);
    await sleep(5000);
    assert.equal(flaky.got.length, 3, 'a delivered event is not sent again');
  } finally { await flaky.close(); }
  await w.webhooks.deleteWebhookEndpoint({ id: ep.id });

  // pending across a restart: the receiver is down, the server restarts, the receiver comes up, the delivery arrives
  const probe = await receiver(); const port = probe.port; await probe.close();
  const down = await w.webhooks.createWebhookEndpoint({ endpointUrl: `http://host.docker.internal:${port}/after-restart`, events: ['user.created'] });
  const v = await um.createUser({ email: `restart-${t}@example.test` });
  await sleep(3000);
  const before = sql(`select status || '|' || attempts from wos_webhook_delivery where endpoint_id = '${down.id}'`);
  assert.match(before, /^pending\|[1-9]/, 'tried, failed, still pending');
  execFileSync('docker', ['restart', 'twerkos-keycloak-1'], { stdio: 'ignore' });
  execFileSync(new URL('stack/wait-healthy.sh', ROOT).pathname, { stdio: 'ignore' });
  const up = await receiver({ port });
  try {
    const [d] = await up.wait(1, () => true, 90000);
    assert.ok(d, 'the delivery pending at the restart arrived after it');
    const event = await w.webhooks.constructEvent({ payload: JSON.parse(d.body), sigHeader: d.headers['workos-signature'], secret: down.secret });
    assert.equal(event.data.id, v.id);
    note(`before the restart: ${before}; after: ${sql(`select status || '|' || attempts from wos_webhook_delivery where endpoint_id = '${down.id}'`)}`);
  } finally { await up.close(); }
  await w.webhooks.deleteWebhookEndpoint({ id: down.id });
  // G7: the realm's listener is still there, and still hears the admin console
  assert.ok((await kc('GET', '/admin/realms/env-a/events/config')).eventsListeners.includes('workos'));
  const from = new Date(Date.now() - 1000).toISOString();
  await kc('POST', '/admin/realms/env-a/users', { username: `after-${t}@example.test`, email: `after-${t}@example.test`, enabled: true });
  assert.ok((await w.events.listEvents({ events: ['user.created'], rangeStart: from })).data.some((e) => e.data.email === `after-${t}@example.test`));
  save();
});

test('E-N1, E-N2, E-N4, E-N6 event negative cases', async () => {
  const { w, um, raw, save } = await S.setup('E-N');
  const t = tag(), from = new Date(Date.now() - 1000).toISOString();
  // N1, N2: as captured
  assert.deepEqual((await raw('GET', '/events?limit=1')).body, { message: 'One or more event names (e.g. dsync.user.created) must be provided using the events parameter.', code: 'invalid_events_request' });
  const unk = await raw('GET', '/events?events=nope.nope&limit=1');
  assert.equal(unk.status, 400);
  assert.deepEqual(unk.body, { message: "Invalid name parameter, received: 'nope.nope'. You must pass in valid event names", code: 'invalid_events_request' });
  assert.deepEqual((await raw('GET', `/events?events=user.created&range_start=${from}&after=event_01XXXXXXXXXXXXXXXXXXXXXXXX`)).body, { message: 'Only one of range_start and after may be provided.', code: 'invalid_events_request' });
  assert.deepEqual((await raw('GET', '/events?events=user.created&range_start=nope')).body, { message: 'Validation failed', errors: [{ field: 'range_start', code: 'range_start must be an ISO 8601 date string' }] });
  assert.deepEqual((await raw('GET', `/events?events=user.created&range_start=${new Date(Date.now() + 86400000).toISOString()}`)).body, { message: 'Invalid range. Date ranges cannot be in the future.', code: 'invalid_date_range_exception' });
  assert.equal((await raw('GET', '/events?events=user.created&limit=1000')).body.errors[0].code, 'limit must not be greater than 100');
  assert.equal((await raw('GET', '/events?events=user.created', { key: null })).status, 401);
  // N4: another environment sees neither the events nor the endpoints, and its endpoints get none of this environment's events
  const b = await environment('env-b');
  const rx = await receiver();
  try {
    const epB = await b.workos.webhooks.createWebhookEndpoint({ endpointUrl: rx.url('/env-b'), events: ['user.created'] });
    const epA = await w.webhooks.createWebhookEndpoint({ endpointUrl: rx.url('/env-a'), events: ['user.created'] });
    const u = await um.createUser({ email: `iso-${t}@example.test` });
    await rx.wait(1, (r) => r.path === '/env-a');
    await sleep(2500);
    assert.equal(rx.got.filter((r) => r.path === '/env-b').length, 0, "env-b's endpoint received nothing of env-a");
    assert.ok(!(await b.workos.events.listEvents({ events: ['user.created'], rangeStart: from })).data.some((e) => e.data.id === u.id));
    await fails(() => b.workos.webhooks.updateWebhookEndpoint({ id: epA.id, status: 'disabled' }), 404, 'entity_not_found');
    const mineEvent = (await w.events.listEvents({ events: ['user.created'], rangeStart: from })).data.find((e) => e.data.id === u.id);
    assert.deepEqual((await b.workos.events.listEvents({ events: ['user.created'], after: mineEvent.id })).data, [], "a cursor of env-a means nothing in env-b");
    await b.workos.webhooks.deleteWebhookEndpoint({ id: epB.id }); await w.webhooks.deleteWebhookEndpoint({ id: epA.id });
  } finally { await rx.close(); }
  // N6: a write that fails leaves no event
  const o = await w.organizations.createOrganization({ name: `EN6 ${t}`, externalId: `en6-${t}` });
  await fails(() => w.organizations.createOrganization({ name: `EN6 dup ${t}`, externalId: `en6-${t}`, domainData: [{ domain: `en6-${t}.example.test`, state: 'pending' }] }), 400, 'external_id_already_used');
  const u = await newUser(um);
  await fails(() => um.createOrganizationMembership({ organizationId: o.id, userId: u.id, roleSlug: 'no-such-role' }), 422, 'invalid_role');
  await fails(() => um.sendInvitation({ email: u.email, organizationId: o.id, roleSlug: 'no-such-role' }), 400, 'invalid_role');
  const evs = (await eventsSince(w, ['organization.created', 'organization_domain.created', 'organization_membership.created', 'invitation.created'], from)).filter((e) => JSON.stringify(e).includes(t) || JSON.stringify(e).includes(u.id));
  assert.deepEqual(evs.map((e) => e.event), ['organization.created'], 'only the write that succeeded');
  assert.equal(await kcUserId('env-a', u.email) !== undefined, true);
  save();
});
