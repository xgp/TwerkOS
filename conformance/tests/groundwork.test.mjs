// G1–G9 and their negative cases (docs/next-scope-criteria.md §1), through the unchanged SDK.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { environment, uniqueEmail, PASSWORD, ROOT } from '../lib/env.mjs';
import { suite, fails, tag, newUser, kc, kcUserId } from '../lib/suite.mjs';
import { sql } from '../lib/checks.mjs';

const S = suite('groundwork');

/** Reads a whole list page by page, by the cursor the server returns, and returns the IDs in the order read. */
async function readAll(raw, path, { limit, order }) {
  const ids = [], pages = [];
  for (let after; ;) {
    const r = await raw('GET', `${path}${path.includes('?') ? '&' : '?'}limit=${limit}&order=${order}${after ? `&after=${after}` : ''}`);
    assert.equal(r.status, 200);
    ids.push(...r.body.data.map((x) => x.id));
    pages.push(r.body.data.length);
    after = r.body.list_metadata.after;
    if (!after) break;
    assert.equal(after, r.body.data[r.body.data.length - 1].id);
  }
  return { ids, pages };
}
const slim = (wire) => { for (const e of wire.entries) if (Array.isArray(e.response?.body?.data)) e.response.body = { ...e.response.body, data: `<${e.response.body.data.length} records>` }; };

test('G1 lists page through the database: 250 organizations, 120 users and memberships, each row exactly once in both orders, one bounded query per page', async () => {
  const { w, um, env, raw, wire, note, save } = await S.setup('G1', 'env-b');
  const t = tag();
  const orgs = [];
  for (let i = 0; i < 250; i += 25) orgs.push(...await Promise.all(Array.from({ length: 25 }, (_, j) => w.organizations.createOrganization({ name: `G1 ${t} ${i + j}` }))));
  const users = [];
  for (let i = 0; i < 120; i += 20) users.push(...await Promise.all(Array.from({ length: 20 }, () => um.createUser({ email: uniqueEmail('g1') }))));
  const members = [];
  for (let i = 0; i < 120; i += 20) members.push(...await Promise.all(users.slice(i, i + 20).map((u) => um.createOrganizationMembership({ organizationId: orgs[0].id, userId: u.id }))));
  for (let i = 0; i < 30; i += 10) await Promise.all(Array.from({ length: 10 }, () => um.sendInvitation({ email: uniqueEmail('g1inv'), organizationId: orgs[1].id })));
  wire.entries.length = 0; // the evidence is the paging, not the 520 creates

  for (const order of ['desc', 'asc']) {
    const o = await readAll(raw, '/organizations', { limit: 100, order });
    const mine = o.ids.filter((id) => orgs.some((x) => x.id === id));
    assert.equal(mine.length, 250, `all 250 organizations read (${order})`);
    assert.equal(new Set(o.ids).size, o.ids.length, 'no organization read twice');
    assert.ok(o.pages.slice(0, -1).every((n) => n === 100), 'full pages');
    const u = await readAll(raw, `/user_management/users?organization_id=${orgs[0].id}`, { limit: 50, order });
    assert.deepEqual([...u.ids].sort(), users.map((x) => x.id).sort(), `all 120 users of the organization, once (${order})`);
    assert.deepEqual(u.pages, [50, 50, 20]);
    const m = await readAll(raw, `/user_management/organization_memberships?organization_id=${orgs[0].id}`, { limit: 50, order });
    assert.deepEqual([...m.ids].sort(), members.map((x) => x.id).sort(), `all 120 memberships, once (${order})`);
    const inv = await readAll(raw, `/user_management/invitations?organization_id=${orgs[1].id}`, { limit: 20, order });
    assert.equal(new Set(inv.ids).size, 30);
    note(`${order}: organizations in pages of ${o.pages.join(', ')}; users ${u.pages.join(', ')}; memberships ${m.pages.join(', ')}; invitations ${inv.pages.join(', ')}`);
  }
  // order: creation time, newest first by default
  const first = await raw('GET', '/organizations?limit=100');
  const times = first.body.data.map((x) => x.created_at);
  assert.deepEqual(times, [...times].sort().reverse());
  // the SDK's own auto-pagination reads everything
  assert.equal((await (await um.listOrganizationMemberships({ organizationId: orgs[0].id })).autoPagination()).length, 120);

  // one bounded statement per page: read the statements Postgres ran for one page of each list
  sql("alter system set log_statement = 'all'"); sql('select pg_reload_conf()');
  await new Promise((r) => setTimeout(r, 500));
  const since = new Date().toISOString();
  try {
    await raw('GET', `/organizations?limit=100&order=desc&after=${orgs[200].id}`);
    await raw('GET', `/user_management/users?organization_id=${orgs[0].id}&limit=50&after=${users[100].id}`);
    await raw('GET', `/user_management/organization_memberships?organization_id=${orgs[0].id}&limit=50&after=${members[100].id}`);
  } finally { sql('alter system reset log_statement'); sql('select pg_reload_conf()'); }
  await new Promise((r) => setTimeout(r, 500));
  const pg = spawnSync('docker', ['logs', '--since', since, 'twerkos-postgres-1'], { encoding: 'utf8', maxBuffer: 256 << 20 }); // Postgres logs to stderr
  const log = `${pg.stdout}\n${pg.stderr}`;
  const stmts = log.split('\n').filter((l) => /execute .*select/i.test(l));
  const page = (table) => stmts.filter((l) => new RegExp(`: select [^()]* from ${table} `, 'i').test(l) && /order by/i.test(l)); // the statement's own FROM, not a subquery's
  for (const [table, n] of [['wos_org', 101], ['user_entity', 51], ['organization_member', 51]]) {
    const q = page(table);
    assert.ok(q.length >= 1, `a paging statement on ${table}`);
    assert.ok(q.every((l) => /fetch first \$\d+ rows only|limit \$\d+/i.test(l)), `${table}: every paging statement is bounded`);
    note(`${table}: ${q[0].replace(/^.*?execute [^:]*: /, '').slice(0, 420)} [bound to ${n} rows]`);
  }
  slim(wire);
  save();
});

test('G2, G3 cursor semantics as captured from real WorkOS; limit and order validation', async () => {
  const { w, raw, save } = await S.setup('G2-G3', 'env-b');
  const t = tag();
  const o = [];
  for (let i = 1; i <= 5; i++) { o.push(await w.organizations.createOrganization({ name: `G2 ${t} ${i}`, domainData: [{ domain: `g2-${t}.example.test`, state: 'pending' }] })); await new Promise((r) => setTimeout(r, 5)); }
  const q = async (s) => { const r = await raw('GET', `/organizations?domains=g2-${t}.example.test&${s}`); return { data: r.body.data.map((x) => o.findIndex((y) => y.id === x.id) + 1), meta: r.body.list_metadata, both: JSON.stringify(r.body.listMetadata) === JSON.stringify(r.body.list_metadata) }; };
  const id = (n) => (n ? o[n - 1].id : null);
  // followup.json, with five organizations O1..O5 in creation order
  assert.deepEqual(await q('limit=2&order=desc'), { data: [5, 4], meta: { before: null, after: id(4) }, both: true });
  assert.deepEqual(await q('limit=2'), { data: [5, 4], meta: { before: null, after: id(4) }, both: true });
  assert.deepEqual(await q('limit=2&order=asc'), { data: [1, 2], meta: { before: null, after: id(2) }, both: true });
  assert.deepEqual(await q(`limit=2&order=desc&after=${id(3)}`), { data: [2, 1], meta: { before: id(2), after: null }, both: true });
  assert.deepEqual(await q(`limit=2&order=desc&before=${id(3)}`), { data: [5, 4], meta: { before: null, after: id(4) }, both: true });
  assert.deepEqual(await q(`limit=2&order=asc&after=${id(3)}`), { data: [4, 5], meta: { before: id(4), after: null }, both: true });
  assert.deepEqual(await q(`limit=2&order=asc&before=${id(3)}`), { data: [1, 2], meta: { before: null, after: id(2) }, both: true });
  assert.deepEqual(await q(`limit=1&order=asc&before=${id(4)}`), { data: [3], meta: { before: id(3), after: id(3) }, both: true }, 'a `before` page holds the rows nearest the cursor');
  assert.deepEqual(await q(`limit=2&order=desc&before=${id(5)}`), { data: [], meta: { before: null, after: null }, both: true });
  assert.deepEqual(await q(`limit=2&order=asc&after=${id(5)}`), { data: [], meta: { before: null, after: null }, both: true });
  assert.deepEqual(await q('limit=2&after=org_01XXXXXXXXXXXXXXXXXXXXXXXX'), { data: [], meta: { before: null, after: null }, both: true }, 'an unknown cursor is an empty page');
  const both = await raw('GET', `/organizations?limit=2&before=${id(3)}&after=${id(1)}`);
  assert.equal(both.status, 422);
  assert.deepEqual(both.body, { message: 'Validation failed', errors: [{ field: 'before', code: 'Provide either "before" or "after" parameters.' }, { field: 'after', code: 'Provide either "after" or "before" parameters.' }] });
  // G3
  for (const [qs, field, code] of [['limit=0', 'limit', 'limit must not be less than 1'], ['limit=1000', 'limit', 'limit must not be greater than 100'], ['limit=abc', 'limit', 'limit must not be less than 1'], ['limit=1&order=sideways', 'order', 'order must be one of the following values: normal, desc, asc']]) {
    for (const path of ['/organizations', '/user_management/users', '/connections']) {
      const r = await raw('GET', `${path}?${qs}`);
      assert.equal(r.status, 422, `${path}?${qs}`);
      assert.deepEqual(r.body, { message: 'Validation failed', errors: [{ field, code }] });
    }
  }
  const inv = await raw('GET', '/user_management/invitations?limit=0');
  assert.deepEqual(inv.body, { code: 'invalid_request_parameters', message: 'Validation failed', errors: [{ code: 'limit_required', message: 'limit must not be less than 1' }] });
  save();
});

test('G4 a row added or removed between two pages neither repeats nor hides another row', async () => {
  const { w, raw, save } = await S.setup('G4', 'env-b');
  const t = tag(), dom = `g4-${t}.example.test`;
  const o = [];
  for (let i = 1; i <= 6; i++) { o.push(await w.organizations.createOrganization({ name: `G4 ${t} ${i}`, domainData: [{ domain: dom, state: 'pending' }] })); await new Promise((r) => setTimeout(r, 5)); }
  const p1 = await raw('GET', `/organizations?domains=${dom}&limit=2&order=desc`);
  assert.deepEqual(p1.body.data.map((x) => x.id), [o[5].id, o[4].id]);
  // between the pages: a newer row appears at the head, and a row of the next page disappears
  const newer = await w.organizations.createOrganization({ name: `G4 ${t} 7`, domainData: [{ domain: dom, state: 'pending' }] });
  await w.organizations.deleteOrganization(o[3].id);
  const p2 = await raw('GET', `/organizations?domains=${dom}&limit=2&order=desc&after=${p1.body.list_metadata.after}`);
  assert.deepEqual(p2.body.data.map((x) => x.id), [o[2].id, o[1].id], 'no repeat of page 1, the deleted row gone, the next rows not skipped');
  const p3 = await raw('GET', `/organizations?domains=${dom}&limit=2&order=desc&after=${p2.body.list_metadata.after}`);
  assert.deepEqual(p3.body.data.map((x) => x.id), [o[0].id]);
  assert.equal(p3.body.list_metadata.after, null);
  // a cursor whose own row was deleted is an unknown cursor
  assert.deepEqual((await raw('GET', `/organizations?domains=${dom}&limit=2&after=${o[3].id}`)).body.data, []);
  assert.equal((await raw('GET', `/organizations?domains=${dom}&limit=1`)).body.data[0].id, newer.id);
  save();
});

test('G5 the purge job removes expired and used rows past their retention, and nothing still valid', async () => {
  const { w, um, env, raw, note, save } = await S.setup('G5');
  const u = await newUser(um), keep = await newUser(um);
  const kcId = await kcUserId('env-a', u.email), keepId = await kcUserId('env-a', keep.email);
  await um.createMagicAuth({ email: u.email }); await um.createMagicAuth({ email: keep.email });
  await um.createPasswordReset({ email: u.email }); await um.createPasswordReset({ email: keep.email });
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD });
  const s2 = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s.refreshToken });
  const live = await um.authenticateWithPassword({ clientId: env.clientId, email: keep.email, password: PASSWORD });
  const o = await w.organizations.createOrganization({ name: `G5 ${tag()}` });
  const idem = `g5-${tag()}`;
  await raw('POST', '/organization_domains', { body: { organization_id: o.id, domain: `g5-${tag()}.example.test` }, headers: { 'Idempotency-Key': idem } });
  const link = await w.adminPortal.generateLink({ organization: o.id, intent: 'sso' });
  const sid = JSON.parse(Buffer.from(s.accessToken.split('.')[1], 'base64url')).sid;
  await um.revokeSession({ sessionId: sid });
  // move this user's rows past their retention (the code under test is the purge, not the clock: D-22)
  const old = Date.now() - 40 * 86400_000;
  for (const t of ['wos_one_time_code', 'wos_password_reset']) sql(`update ${t} set expires_at = ${old} where user_id = '${kcId}'`);
  sql(`update wos_session set updated_at = ${old} where id = '${sid}'`);
  sql(`update wos_idempotency set expires_at = ${old} where realm_id = (select id from realm where name = 'env-a') and created_at > ${Date.now() - 60000}`);
  sql(`update wos_portal_link set expires_at = ${old} where org_id = (select org_id from wos_org where public_id = '${o.id}')`);
  sql(`update wos_event set created_at = ${old} where realm_id = (select id from realm where name = 'env-a') and data like '%${u.id}%'`);
  const counts = () => ({
    codes: +sql(`select count(*) from wos_one_time_code where user_id = '${kcId}'`), resets: +sql(`select count(*) from wos_password_reset where user_id = '${kcId}'`),
    sessions: +sql(`select count(*) from wos_session where user_id = '${kcId}'`), refresh: +sql(`select count(*) from wos_refresh_token where session_id = '${sid}'`),
    portal: +sql(`select count(*) from wos_portal_link where org_id = (select org_id from wos_org where public_id = '${o.id}')`),
    events: +sql(`select count(*) from wos_event where data like '%${u.id}%'`),
    keptCodes: +sql(`select count(*) from wos_one_time_code where user_id = '${keepId}'`), keptResets: +sql(`select count(*) from wos_password_reset where user_id = '${keepId}'`),
    keptSessions: +sql(`select count(*) from wos_session where user_id = '${keepId}' and status = 'active'`) });
  const before = counts();
  assert.ok(before.codes >= 1 && before.resets >= 1 && before.sessions >= 1 && before.refresh >= 2 && before.portal >= 1 && before.events >= 1);
  const deleted = await kc('POST', '/admin/realms/env-a/workos/purge');
  note(`purge removed: ${JSON.stringify(deleted)}`);
  const after = counts();
  note(`rows of the aged user before ${JSON.stringify(before)} and after ${JSON.stringify(after)}`);
  assert.deepEqual({ codes: after.codes, resets: after.resets, sessions: after.sessions, refresh: after.refresh, portal: after.portal, events: after.events }, { codes: 0, resets: 0, sessions: 0, refresh: 0, portal: 0, events: 0 });
  assert.deepEqual([after.keptCodes, after.keptResets, after.keptSessions], [before.keptCodes, before.keptResets, before.keptSessions], 'nothing still valid was removed');
  assert.ok((await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: live.refreshToken })).accessToken, 'a live session still refreshes');
  assert.ok(s2.refreshToken && link.link);
  // it also runs by itself: at start and hourly
  const log = execFileSync('docker', ['logs', 'twerkos-keycloak-1'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], maxBuffer: 64 << 20 });
  const line = log.split('\n').filter((l) => l.includes('WorkOS purge:')).pop();
  assert.ok(line, 'the timer ran the purge after the last start');
  note(`timer: ${line.replace(/^.*?INFO/, 'INFO').slice(0, 300)}`);
  save();
});

test('G6, G7 deleting a user in the Keycloak admin console removes the extension\'s rows and ends their sessions; the listener is enabled for every environment', async () => {
  const { w, um, env, save, note } = await S.setup('G6-G7');
  const o = await w.organizations.createOrganization({ name: `G6 ${tag()}` });
  const u = await newUser(um);
  const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id });
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD });
  await um.createMagicAuth({ email: u.email });
  await um.createPasswordReset({ email: u.email });
  await w.multiFactorAuth.createUserAuthFactor({ userId: u.id, type: 'totp' });
  const kcId = await kcUserId('env-a', u.email);
  const tables = ['wos_session', 'wos_one_time_code', 'wos_password_reset', 'wos_auth_factor', 'wos_challenge'];
  const count = () => Object.fromEntries([...tables.map((t) => [t, +sql(`select count(*) from ${t} where user_id = '${kcId}'`)]), ['wos_id_map', +sql(`select count(*) from wos_id_map where internal_id like '%:${kcId}'`)], ['wos_refresh_token', +sql(`select count(*) from wos_refresh_token where session_id = '${JSON.parse(Buffer.from(s.accessToken.split('.')[1], 'base64url')).sid}'`)]]);
  const before = count();
  assert.ok(Object.values(before).every((n) => n >= 1), JSON.stringify(before));
  await kc('DELETE', `/admin/realms/env-a/users/${kcId}`); // what the admin console does
  const after = count();
  note(`rows before ${JSON.stringify(before)}, after ${JSON.stringify(after)}`);
  assert.ok(Object.values(after).every((n) => n === 0), JSON.stringify(after));
  await fails(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s.refreshToken }), 400, 'invalid_grant');
  await fails(() => um.getUser(u.id), 404, 'entity_not_found');
  await fails(() => um.getOrganizationMembership(m.id), 404, 'entity_not_found');
  const ev = await w.events.listEvents({ events: ['user.deleted'], rangeStart: new Date(Date.now() - 60000).toISOString() });
  assert.ok(ev.data.some((e) => e.data.id === u.id), 'user.deleted reached the event log from the listener');
  // G7
  for (const realm of ['env-a', 'env-b', 'env-c', 'env-d']) assert.ok((await kc('GET', `/admin/realms/${realm}/events/config`)).eventsListeners.includes('ext-event-workos'), realm);
  save();
});

test('G8 Idempotency-Key: a replay returns the first response and creates nothing; key hashed, response encrypted; G-N1..N3', async () => {
  const { w, um, env, raw, save, note } = await S.setup('G8');
  const t = tag(), key = `idem-${t}`, body = { name: `G8 ${t}` };
  const first = await raw('POST', '/organizations', { body, headers: { 'Idempotency-Key': key } });
  const replay = await raw('POST', '/organizations', { body, headers: { 'Idempotency-Key': key } });
  assert.equal(first.status, 201);
  assert.equal(replay.status, 201);
  assert.deepEqual(replay.body, first.body);
  assert.equal(replay.headers.get('idempotent-replayed'), 'true');
  assert.equal((await kc('GET', `/realms/env-a/orgs?search=${encodeURIComponent(body.name)}`)).length, 1, 'one organization');
  // the SDK's own retry key (12.4.0 sends one on every POST) goes the same way
  const viaSdk = await w.organizations.createOrganization({ name: `G8 sdk ${t}` }, { idempotencyKey: `${key}-sdk` });
  const viaSdk2 = await w.organizations.createOrganization({ name: `G8 sdk ${t}` }, { idempotencyKey: `${key}-sdk` });
  assert.equal(viaSdk2.id, viaSdk.id);
  // stored hashed and encrypted
  const row = sql(`select key_hash || '|' || request_hash || '|' || response_enc from wos_idempotency where created_at > ${Date.now() - 60000} order by created_at desc limit 5`);
  assert.ok(!row.includes(key) && !row.includes(first.body.id) && !row.includes(body.name), 'neither the key nor the response is readable in the table');
  assert.match(row.split('\n')[0], /^[0-9a-f]{64}\|[0-9a-f]{64}\|[^.]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/);
  // G-N2: the same key with a different body is a new request, as real WorkOS treats it (captures/workos-real/next-scope/orgs.json)
  const other = await raw('POST', '/organizations', { body: { name: `G8 other ${t}` }, headers: { 'Idempotency-Key': key } });
  assert.equal(other.status, 201);
  assert.notEqual(other.body.id, first.body.id);
  // G-N1: the key is unknown in another environment
  const b = await environment('env-b');
  const inB = await fetch(`${b.origin}/organizations`, { method: 'POST', headers: { authorization: `Bearer ${b.apiKey}`, 'content-type': 'application/json', 'Idempotency-Key': key }, body: JSON.stringify(body) });
  const inBBody = await inB.json();
  assert.equal(inB.status, 201);
  assert.notEqual(inBBody.id, first.body.id);
  assert.equal(inB.headers.get('idempotent-replayed'), null);
  // a failed request is not remembered: the retry with a valid body succeeds
  const k2 = `${key}-fail`;
  assert.equal((await raw('POST', '/organizations', { body: {}, headers: { 'Idempotency-Key': k2 } })).status, 422);
  assert.equal((await raw('POST', '/organizations', { body: { name: `G8 retry ${t}` }, headers: { 'Idempotency-Key': k2 } })).status, 201);
  // G-N3: sign-in responses carry tokens and are never stored
  const u = await newUser(um);
  const n0 = +sql('select count(*) from wos_idempotency');
  const k3 = `${key}-auth`;
  const auth = (extra) => fetch(`${env.origin}/user_management/authenticate`, { method: 'POST', headers: { 'content-type': 'application/json', 'Idempotency-Key': k3 }, body: JSON.stringify({ grant_type: 'password', client_id: env.clientId, client_secret: env.apiKey, email: u.email, password: PASSWORD, ...extra }) }).then((r) => r.json());
  const a1 = await auth(), a2 = await auth();
  assert.notEqual(a1.refresh_token, a2.refresh_token, 'each sign-in is its own');
  assert.equal(+sql('select count(*) from wos_idempotency'), n0);
  note('records are kept 24 h: expires_at - created_at = ' + sql(`select distinct expires_at - created_at from wos_idempotency where created_at > ${Date.now() - 60000}`) + ' ms');
  save();
});

test('G-N4 a cursor of another environment is an empty page', async () => {
  const { w, um, raw, save } = await S.setup('G-N4');
  const b = await environment('env-b');
  const ob = await b.workos.organizations.createOrganization({ name: `GN4 ${tag()}` });
  const ub = await b.workos.userManagement.createUser({ email: uniqueEmail('gn4') });
  await w.organizations.createOrganization({ name: `GN4 a ${tag()}` });
  for (const [path, id] of [['/organizations', ob.id], ['/user_management/users', ub.id]]) {
    for (const c of ['after', 'before']) {
      const r = await raw('GET', `${path}?limit=5&${c}=${id}`);
      assert.deepEqual(r.body.data, [], `${path} ${c}`);
    }
  }
  assert.ok((await um.listUsers({ limit: 1 })).data.length === 1);
  save();
});

test('G9 captures of every new operation exist, without secrets or the environment\'s other records', async () => {
  const dir = new URL('captures/workos-real/next-scope/', ROOT);
  const files = readdirSync(dir).filter((f) => f.endsWith('.json'));
  for (const f of ['orgs', 'domains', 'users', 'memberships', 'roles', 'invitations', 'portal', 'sso', 'events', 'webhooks', 'followup']) assert.ok(files.includes(`${f}.json`), f);
  const key = existsSync(new URL('local/workos-real.env', ROOT)) ? readFileSync(new URL('local/workos-real.env', ROOT), 'utf8').match(/WORKOS_API_KEY=(.+)/)?.[1] : null;
  let entries = 0;
  for (const f of files) {
    const text = readFileSync(new URL(f, dir), 'utf8');
    entries += JSON.parse(text).length;
    if (key) assert.ok(!text.includes(key), `${f}: API key`);
    assert.ok(!/sk_(test|live)_[A-Za-z0-9]{10,}/.test(text), `${f}: an API key`);
    assert.ok(!/eyJ[A-Za-z0-9_-]{30,}\.[A-Za-z0-9_-]{30,}\./.test(text), `${f}: a token`);
    assert.ok(!/[a-z0-9-]+\.authkit\.app/.test(text), `${f}: the AuthKit domain`);
    for (const m of text.matchAll(/"(?:token|secret|accept_invitation_url|link|refresh_token|client_secret|password)": "([^"]*)"/g)) assert.match(m[1], /^<redacted/, `${f}: ${m[0].slice(0, 40)}`);
    for (const m of text.matchAll(/"email": "([^"]+)"/g)) assert.ok(m[1].startsWith('twerkos-capture-') || m[1] === 'nope', `${f}: an address of the environment (${m[1]})`);
  }
  S.save('G9', { files, entries, note: 'checked: no API key, no token, no AuthKit domain, secrets redacted, only addresses this capture created' });
});
