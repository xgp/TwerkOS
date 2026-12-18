// Directory Sync (.dev/directory-sync-plan.md §10.4), through the unchanged SDK: a directory made in
// the dashboard API, seeded the way an IdP does it (WorkOS's SCIM URL on the environment's hostname,
// with the directory's bearer token), then every `directorySync` method, current and deprecated,
// and the `dsync.*` webhooks.
import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import { stack } from '../lib/env.mjs';
import { suite, fails, tag, kc } from '../lib/suite.mjs';
import { receiver } from '../lib/hook-receiver.mjs';
import { eventSchemas, SPEC_VERSION } from '../lib/event-schemas.mjs';

const REALM_A = stack().envs['env-a'].realm;
const S = suite('directory-sync');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const UNKNOWN_DIR = 'directory_01AAAAAAAAAAAAAAAAAAAAAAAA';
const DIRECTORY_KEYS = ['object', 'id', 'organization_id', 'name', 'external_key', 'type', 'state', 'created_at', 'updated_at'];
const USER_KEYS = ['object', 'id', 'directory_id', 'organization_id', 'idp_id', 'email', 'first_name', 'last_name', 'name', 'job_title', 'username', 'emails', 'state', 'raw_attributes', 'custom_attributes', 'created_at', 'updated_at', 'roles', 'role'];
const GROUP_KEYS = ['object', 'id', 'idp_id', 'directory_id', 'organization_id', 'name', 'created_at', 'updated_at', 'raw_attributes'];
const DSYNC = ['dsync.activated', 'dsync.deleted', 'dsync.user.created', 'dsync.user.updated', 'dsync.user.deleted', 'dsync.group.created', 'dsync.group.updated', 'dsync.group.deleted', 'dsync.group.user_added', 'dsync.group.user_removed'];

/** The admin UI's API (master admin): a directory for the organization and a bearer token for it. */
async function newDirectory(orgId, name, type) {
  const dashboard = `/admin/realms/${REALM_A}/workos/dashboard`;
  const d = await kc('POST', `${dashboard}/organizations/${orgId}/directory`, { name, ...(type ? { type } : {}) });
  const token = (await kc('POST', `${dashboard}/directories/${d.id}/tokens`)).value;
  return { ...d, token };
}

/** A request to WorkOS's SCIM URL of the directory, as an IdP sends it. The token never reaches the evidence. */
async function scim(env, wire, d, method, path, body) {
  const res = await wire.fetchFn(`${env.origin}/scim/v2.0/${d.external_key}/${path}`, { method,
    headers: { authorization: `Bearer ${d.token}`, accept: 'application/scim+json', ...(body ? { 'content-type': 'application/scim+json' } : {}) },
    body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let parsed = text; try { parsed = JSON.parse(text); } catch { /* empty */ }
  return { status: res.status, body: parsed };
}
const scimUser = (email, first = 'Dee', last = 'Sync') => ({ schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'], userName: email, externalId: `ext-${email}`,
  name: { givenName: first, familyName: last }, emails: [{ value: email, primary: true, type: 'work' }], active: true });
const scimGroup = (name, externalId, members) => ({ schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'], displayName: name, externalId, members: members.map((value) => ({ value })) });
const patch = (Operations) => ({ schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'], Operations });
const ids = (xs) => xs.map((x) => x.id);
const sorted = (xs) => [...xs].sort();
/**
 * One item per page through the SDK, newest first. WorkOS's cursors on these lists are absolute
 * (D-101, D-102): the next older page is `before` the last one, so this follows `before` (the SDK's
 * autoPagination follows `after`, and returns the first page alone when a limit is given).
 */
async function onePerPage(list) {
  const out = [];
  for (let before; ;) {
    const page = await list({ limit: 1, ...(before ? { before } : {}) });
    out.push(...page.data);
    before = page.listMetadata.before;
    if (!before || out.length > 20) return out;
  }
}

// one directory, seeded once, read by the tests below in order
const ctx = {};
let rx;
after(async () => { if (rx) await rx.close(); });

test('DS1 a directory made in the dashboard API, provisioned through WorkOS\'s SCIM URL with its token: linked, its users and groups on the API', async () => {
  const { w, env, wire, raw, save, note } = await S.setup('DS1');
  const t = tag();
  rx = await receiver();
  ctx.endpoint = await w.webhooks.createWebhookEndpoint({ endpointUrl: rx.url('/dsync'), events: DSYNC });
  const org = await w.organizations.createOrganization({ name: `Dsync ${t}` });
  const d = await newDirectory(org.id, `Dsync ${t}`, 'okta scim v2.0');
  assert.match(d.id, /^directory_[0-9A-Z]{26}$/);
  assert.equal((await w.directorySync.getDirectory({ id: d.id })).state, 'validating', 'a directory with a token and no request yet');
  // a wrong token is refused, as WorkOS refuses it
  assert.equal((await scim(env, wire, { ...d, token: 'se_wrong' }, 'GET', 'Users?count=1')).status, 401);
  const emails = ['a', 'b', 'c', 'd'].map((x) => `dsync-${x}-${t}@example.test`);
  const scimIds = {};
  for (const e of emails) {
    const r = await scim(env, wire, d, 'POST', 'Users', scimUser(e));
    assert.equal(r.status, 201, JSON.stringify(r.body));
    assert.match(r.body.id, /^scim_user_/, 'the SCIM id is not the API id');
    scimIds[e] = r.body.id;
    await sleep(5);
  }
  const [ea, eb, ec, ed] = emails;
  const g1 = await scim(env, wire, d, 'POST', 'Groups', scimGroup(`Engineering ${t}`, `eng-${t}`, [scimIds[ea], scimIds[eb]]));
  assert.equal(g1.status, 201, JSON.stringify(g1.body));
  assert.match(g1.body.id, /^scim_group_/);
  const g2 = await scim(env, wire, d, 'POST', 'Groups', scimGroup(`Sales ${t}`, `sales-${t}`, [scimIds[eb]]));
  assert.equal(g2.status, 201);
  // a filter as Okta and Entra ID send it before a create
  const found = await scim(env, wire, d, 'GET', `Users?filter=${encodeURIComponent(`userName eq "${ec}"`)}`);
  assert.equal(found.body.totalResults, 1);
  assert.equal(found.body.Resources[0].id, scimIds[ec]);

  const dir = await w.directorySync.getDirectory({ id: d.id });
  // the Node SDK shows WorkOS's `linked` as `active`
  assert.equal(dir.state, 'active', 'linked by the first write');
  assert.equal((await raw('GET', `/directories/${d.id}`)).body.state, 'linked');
  assert.equal(dir.organizationId, org.id);
  assert.equal(dir.type, 'okta scim v2.0');
  Object.assign(ctx, { t, org, d, emails, scimIds, g1scim: g1.body.id, from: new Date(Date.now() - 120000).toISOString() });
  note(`directory ${d.id}, ${emails.length} users and 2 groups provisioned through ${env.origin}/scim/v2.0/<external_key>/`);
  save();
});

test('DS2 directories: listDirectories (organization, search, paging), getDirectory, the wire\'s field order and 404', async () => {
  const { w, raw, save } = await S.setup('DS2');
  const { t, org, d } = ctx;
  // a second directory, for the paging
  const org2 = await w.organizations.createOrganization({ name: `Dsync two ${t}` });
  const d2 = await newDirectory(org2.id, `Dsync two ${t}`);
  ctx.d2 = d2;
  const byOrg = await w.directorySync.listDirectories({ organizationId: org.id });
  assert.deepEqual(ids(byOrg.data), [d.id]);
  const dir = byOrg.data[0];
  assert.equal(dir.object, 'directory');
  assert.equal(dir.name, `Dsync ${t}`);
  assert.equal(dir.externalKey, d.external_key);
  assert.equal(dir.state, 'active');
  const searched = await w.directorySync.listDirectories({ search: `dsync two ${t}` });
  assert.deepEqual(ids(searched.data), [d2.id]);
  assert.equal(searched.data[0].type, 'generic scim v2.0', 'the default type');
  assert.equal(searched.data[0].state, 'validating');
  const both = await w.directorySync.listDirectories({ search: t });
  assert.deepEqual(ids(both.data), [d2.id, d.id], 'newest first');
  assert.deepEqual(ids(await (await w.directorySync.listDirectories({ search: t })).autoPagination()), [d2.id, d.id]);
  assert.deepEqual(ids(await onePerPage((o) => w.directorySync.listDirectories({ search: t, ...o }))), [d2.id, d.id]);
  const one = await w.directorySync.getDirectory({ id: d.id });
  assert.deepEqual(one, dir);
  // on the wire: WorkOS's field order, both spellings of the list metadata
  const wired = await raw('GET', `/directories?organization_id=${org.id}`);
  assert.deepEqual(Object.keys(wired.body), ['object', 'data', 'list_metadata', 'listMetadata']);
  assert.deepEqual(Object.keys(wired.body.data[0]), DIRECTORY_KEYS);
  assert.deepEqual(Object.keys((await raw('GET', `/directories/${d.id}`)).body), DIRECTORY_KEYS);
  const nf = await fails(() => w.directorySync.getDirectory({ id: UNKNOWN_DIR }), 404, 'entity_not_found');
  assert.equal(nf.rawData?.message ?? nf.message, `Directory not found: '${UNKNOWN_DIR}'.`);
  // the other environment sees none of it
  const b = await S.setup('DS2-env-b', 'env-b');
  assert.deepEqual((await b.w.directorySync.listDirectories({ organizationId: org.id })).data, []);
  await fails(() => b.w.directorySync.getDirectory({ id: d.id }), 404, 'entity_not_found');
  save();
});

test('DS3 directory users and groups: listDirectoryUsers/Groups and getDirectoryUser/Group with their filters, paging and 404s', async () => {
  const { w, raw, save } = await S.setup('DS3');
  const { t, d, emails: [ea, eb, ec, ed] } = ctx;
  const ds = w.directorySync;
  const users = (await ds.listDirectoryUsers({ directoryId: d.id, limit: 100 })).data;
  assert.equal(users.length, 4);
  assert.deepEqual(users.map((u) => u.email), [ed, ec, eb, ea], 'newest first');
  const by = Object.fromEntries(users.map((u) => [u.email, u]));
  ctx.users = by;
  const ua = by[ea];
  assert.match(ua.id, /^directory_user_[0-9A-Z]{26}$/);
  assert.equal(ua.directoryId, d.id);
  assert.equal(ua.organizationId, ctx.org.id);
  assert.equal(ua.idpId, `ext-${ea}`);
  assert.equal(ua.firstName, 'Dee');
  assert.equal(ua.lastName, 'Sync');
  assert.equal(ua.state, 'active');
  assert.deepEqual(ua.customAttributes, {});
  assert.deepEqual(ua.rawAttributes, {});
  assert.deepEqual(await ds.getDirectoryUser({ directoryId: d.id, userId: ua.id }), ua);
  assert.deepEqual(ids(await onePerPage((o) => ds.listDirectoryUsers({ directoryId: d.id, ...o }))), ids(users));
  // filters
  assert.deepEqual(ids((await ds.listDirectoryUsers({ directoryId: d.id, idpId: `ext-${eb}` })).data), [by[eb].id]);
  assert.deepEqual(ids((await ds.listDirectoryUsers({ directoryId: d.id, email: ec.toUpperCase() })).data), [by[ec].id]);

  const groups = (await ds.listDirectoryGroups({ directoryId: d.id })).data;
  assert.deepEqual(groups.map((g) => g.name), [`Sales ${t}`, `Engineering ${t}`]);
  const [sales, eng] = groups;
  ctx.groups = { sales, eng };
  assert.match(eng.id, /^directory_group_[0-9A-Z]{26}$/);
  assert.equal(eng.idpId, `eng-${t}`);
  assert.equal(eng.directoryId, d.id);
  assert.equal(eng.organizationId, ctx.org.id);
  assert.deepEqual(await ds.getDirectoryGroup({ directoryId: d.id, groupId: eng.id }), eng);
  assert.deepEqual(sorted(ids((await ds.listDirectoryUsers({ directoryId: d.id, group: eng.id })).data)), sorted([by[ea].id, by[eb].id]));
  assert.deepEqual(sorted(ids((await ds.listDirectoryGroups({ directoryId: d.id, user: by[eb].id })).data)), sorted([eng.id, sales.id]));
  assert.deepEqual((await ds.listDirectoryGroups({ directoryId: d.id, user: by[ed].id })).data, []);
  assert.deepEqual(ids(await onePerPage((o) => ds.listDirectoryGroups({ directoryId: d.id, ...o }))), [sales.id, eng.id]);

  // on the wire: WorkOS's field order
  const wu = await raw('GET', `/directories/${d.id}/users/${ua.id}`);
  assert.deepEqual(Object.keys(wu.body), USER_KEYS);
  assert.deepEqual(Object.keys((await raw('GET', `/directories/${d.id}/groups/${eng.id}`)).body), GROUP_KEYS);
  assert.deepEqual(Object.keys((await raw('GET', `/directories/${d.id}/users`)).body), ['object', 'data', 'list_metadata']);
  // 404s and WorkOS's limit
  await fails(() => ds.listDirectoryUsers({ directoryId: UNKNOWN_DIR }), 404, 'entity_not_found');
  await fails(() => ds.getDirectoryUser({ directoryId: d.id, userId: 'directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA' }), 404, 'entity_not_found');
  await fails(() => ds.getDirectoryGroup({ directoryId: d.id, groupId: 'directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA' }), 404, 'entity_not_found');
  await fails(() => ds.getDirectoryUser({ directoryId: ctx.d2.id, userId: ua.id }), 404, 'entity_not_found');
  const big = await raw('GET', `/directories/${d.id}/users?limit=101`);
  assert.equal(big.status, 422);
  save();
});

test('DS4 the deprecated methods the SDK still has: listUsers, getUser (with groups), listGroups, getGroup', async () => {
  const { w, raw, save } = await S.setup('DS4');
  const { d, users: by, groups: { sales, eng }, emails: [ea, eb] } = ctx;
  const ds = w.directorySync;
  const listed = await (await ds.listUsers({ directory: d.id })).autoPagination();
  assert.deepEqual(ids(listed), ids(Object.values(by)));
  const ub = await ds.getUser({ id: by[eb].id });
  assert.equal(ub.email, eb);
  assert.deepEqual(sorted(ids(ub.groups)), sorted([eng.id, sales.id]));
  assert.equal(ub.groups.find((g) => g.id === eng.id).name, eng.name);
  assert.deepEqual(sorted(ids((await ds.listUsers({ group: eng.id })).data)), sorted([by[ea].id, by[eb].id]));
  assert.deepEqual(sorted(ids((await ds.listGroups({ directory: d.id })).data)), sorted([eng.id, sales.id]));
  assert.deepEqual(sorted(ids((await ds.listGroups({ user: by[eb].id })).data)), sorted([eng.id, sales.id]));
  const g = await ds.getGroup({ id: sales.id });
  assert.deepEqual(g, sales);
  // WorkOS's answers on the wire: `groups` on each user, its 422 without a filter, its bare 404
  const wired = await raw('GET', `/directory_users/${by[ea].id}`);
  assert.deepEqual(Object.keys(wired.body), [...USER_KEYS, 'groups']);
  await fails(() => ds.listUsers({}), 422);
  await fails(() => ds.getUser({ id: 'directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA' }), 404, 'entity_not_found');
  const bare = await raw('GET', '/directory_groups/directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA');
  assert.equal(bare.status, 404);
  assert.deepEqual(bare.body, { message: 'Not Found' });
  save();
});

test('DS5 the IdP\'s changes: an update, a deactivation (hidden from the API, D-3), a member removed, a group renamed and deleted', async () => {
  const { w, env, wire, save } = await S.setup('DS5');
  const { t, d, scimIds, users: by, groups: { sales }, emails: [ea, eb, ec], g1scim } = ctx;
  const ds = w.directorySync;
  let r = await scim(env, wire, d, 'PATCH', `Users/${scimIds[ea]}`, patch([{ op: 'replace', path: 'name.givenName', value: 'Ada' }]));
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal((await ds.getDirectoryUser({ directoryId: d.id, userId: by[ea].id })).firstName, 'Ada');
  // Entra ID's deactivation: a capitalised op and a string boolean
  r = await scim(env, wire, d, 'PATCH', `Users/${scimIds[ec]}`, patch([{ op: 'Replace', path: 'active', value: 'False' }]));
  assert.equal(r.status, 200, JSON.stringify(r.body));
  await fails(() => ds.getDirectoryUser({ directoryId: d.id, userId: by[ec].id }), 404, 'entity_not_found');
  assert.ok(!ids((await ds.listDirectoryUsers({ directoryId: d.id })).data).includes(by[ec].id));
  r = await scim(env, wire, d, 'PATCH', `Groups/${g1scim}`, patch([{ op: 'remove', path: `members[value eq "${scimIds[eb]}"]` }]));
  assert.equal(r.status, 204, JSON.stringify(r.body));
  assert.deepEqual(ids((await ds.listDirectoryUsers({ directoryId: d.id, group: ctx.groups.eng.id })).data), [by[ea].id]);
  r = await scim(env, wire, d, 'PATCH', `Groups/${g1scim}`, patch([{ op: 'replace', value: { displayName: `Platform ${t}` } }]));
  assert.equal(r.status, 204, JSON.stringify(r.body));
  const renamed = await ds.getDirectoryGroup({ directoryId: d.id, groupId: ctx.groups.eng.id });
  assert.equal(renamed.name, `Platform ${t}`);
  assert.equal(renamed.idpId, `eng-${t}`);
  const salesScim = (await scim(env, wire, d, 'GET', `Groups?filter=${encodeURIComponent(`displayName eq "Sales ${t}"`)}`)).body.Resources[0].id;
  assert.equal((await scim(env, wire, d, 'DELETE', `Groups/${salesScim}`)).status, 204);
  await fails(() => ds.getDirectoryGroup({ directoryId: d.id, groupId: sales.id }), 404, 'entity_not_found');
  save();
});

test('DS6 dsync.* webhooks: each verified by the SDK, the ones the writes call for, data keys as in WorkOS\'s OpenAPI document; the same events on the Events API', async () => {
  const { w, raw, save, note } = await S.setup('DS6');
  const { d, users: by, groups: { eng, sales } } = ctx;
  const expected = { 'dsync.activated': 1, 'dsync.user.created': 4, 'dsync.group.created': 2, 'dsync.group.user_added': 3, 'dsync.user.updated': 1, 'dsync.user.deleted': 1,
    'dsync.group.user_removed': 1, 'dsync.group.updated': 1, 'dsync.group.deleted': 1 };
  const total = Object.values(expected).reduce((a, b) => a + b, 0);
  const mine = (body) => body.includes(d.id);
  await rx.wait(total, (x) => mine(x.body), 30000);
  await sleep(2000);
  const deliveries = rx.got.filter((x) => mine(x.body));
  const events = [];
  for (const x of deliveries) events.push(await w.webhooks.constructEvent({ payload: JSON.parse(x.body), sigHeader: x.headers['workos-signature'], secret: ctx.endpoint.secret }));
  const counts = {};
  for (const e of events) counts[e.event] = (counts[e.event] ?? 0) + 1;
  assert.deepEqual(counts, expected, 'one delivery per change');
  assert.equal(events.filter((e) => e.event.startsWith('dsync.')).length, events.length);
  // activation comes before anything the directory sends
  const ordered = await w.events.listEvents({ events: DSYNC, rangeStart: ctx.from, limit: 100 });
  const ofDir = ordered.data.filter((e) => JSON.stringify(e.data).includes(d.id));
  assert.equal(ofDir[0].event, 'dsync.activated');
  assert.deepEqual(sorted(ids(ofDir)), sorted(ids(events)), 'the delivered events are the logged ones');
  // what the SDK made of them
  const created = events.filter((e) => e.event === 'dsync.user.created').map((e) => e.data);
  assert.deepEqual(sorted(created.map((u) => u.id)), sorted(ids(Object.values(by))));
  const updated = events.find((e) => e.event === 'dsync.user.updated');
  assert.equal(updated.data.firstName, 'Ada');
  const removed = events.find((e) => e.event === 'dsync.group.user_removed');
  assert.equal(removed.data.directoryId, d.id);
  assert.equal(removed.data.group.id, eng.id);
  assert.equal(removed.data.user.id, by[ctx.emails[1]].id);
  assert.equal(events.find((e) => e.event === 'dsync.group.deleted').data.id, sales.id);
  assert.equal(events.find((e) => e.event === 'dsync.activated').data.id, d.id);
  // the raw deliveries against the schemas of @workos/openapi-spec
  const schemas = eventSchemas();
  const differences = [], compared = new Set();
  for (const x of deliveries) {
    const e = JSON.parse(x.body);
    assert.deepEqual(Object.keys(e), ['object', 'id', 'event', 'data', 'created_at', 'context']);
    const schema = schemas[e.event];
    if (!schema) continue;
    const k = Object.keys(e.data);
    const extra = k.filter((y) => !schema.properties.has(y));
    const missing = [...schema.required].filter((y) => !k.includes(y));
    if (extra.length || missing.length) differences.push(`${e.event}: not in the schema ${extra.join(',') || '-'}; required but absent ${missing.join(',') || '-'}`);
    compared.add(e.event);
  }
  assert.deepEqual(differences, [], `dsync event data against @workos/openapi-spec ${SPEC_VERSION}`);
  note(`dsync event types whose data keys match their schema in @workos/openapi-spec ${SPEC_VERSION}: ${[...compared].join(', ')}`);
  // token events are on the Events API only, never delivered
  const tokens = await raw('GET', `/events?events=dsync.token.created&range_start=${ctx.from}&limit=100`);
  assert.ok(tokens.body.data.some((e) => JSON.stringify(e.data).includes(d.id)), 'dsync.token.created on the Events API');
  save();
});

test('DS7 deleteDirectory: dsync.deleted, the directory and its users gone from the API and from SCIM, the member kept', async () => {
  const { w, env, wire, raw, save } = await S.setup('DS7');
  const { d, d2, org, users: by } = ctx;
  const ds = w.directorySync;
  await ds.deleteDirectory({ id: d.id });
  await fails(() => ds.getDirectory({ id: d.id }), 404, 'entity_not_found');
  assert.deepEqual((await ds.listDirectories({ organizationId: org.id })).data, []);
  await fails(() => ds.listDirectoryUsers({ directoryId: d.id }), 404, 'entity_not_found');
  await fails(() => ds.getUser({ id: by[ctx.emails[0]].id }), 404, 'entity_not_found');
  assert.equal((await scim(env, wire, d, 'GET', 'Users?count=1')).status, 404);
  const [hook] = await rx.wait(1, (x) => x.body.includes('"dsync.deleted"') && x.body.includes(d.id));
  assert.ok(hook, 'dsync.deleted delivered');
  const e = await w.webhooks.constructEvent({ payload: JSON.parse(hook.body), sigHeader: hook.headers['workos-signature'], secret: ctx.endpoint.secret });
  assert.equal(e.data.id, d.id);
  assert.equal(e.data.state, 'deleting');
  // the organization keeps its members, no longer directory-managed (the one the IdP deactivated stays inactive)
  const members = (await raw('GET', `/user_management/organization_memberships?organization_id=${org.id}&statuses=active&statuses=inactive&limit=100`)).body.data;
  assert.equal(members.length, 4);
  assert.deepEqual(members.map((m) => m.directory_managed), [false, false, false, false]);
  assert.deepEqual(members.map((m) => m.status).sort(), ['active', 'active', 'active', 'inactive']);
  await ds.deleteDirectory({ id: d2.id });
  await w.webhooks.deleteWebhookEndpoint({ id: ctx.endpoint.id });
  save();
});
