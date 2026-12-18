// Directory Sync P6.2 (plan Phase 0.7, §10.3): WorkOS's scim-bridge, run unchanged in DEMO_MODE, as a
// SCIM client against a directory: its IdP simulator seeds and churns the directory, and the end
// state is read back through the WorkOS API.
//
// The simulator drives only the bridge's bundled demo directory, and only while both of that
// directory's legs are the bundled fakes (a safety check in `drivableDemoDirectory`). It sends its
// SCIM requests to `PUBLIC_URL` + `/scim/v2`, though, so this script starts the bridge with
// `PUBLIC_URL` at a forwarder of its own, which sends each request to the target directory's SCIM
// URL with the target's token (the bridge's proxy is never in the path). Every request the
// simulator makes, and the answer, is recorded at the forwarder.
//
//   node stack/scripts/scim-bridge-demo.mjs            # a new directory of env-c's "scim-bridge demo" organization
//   node stack/scripts/scim-bridge-demo.mjs workos     # WorkOS's generic test directory (live)
//
// Needs scim-bridge in local/scim-bridge with its dependencies installed (`npm install`, with
// better-sqlite3's and esbuild's install scripts allowed). The stack target needs `bin/poc up` and
// `bin/poc setup`; the WorkOS target needs WORKOS_API_KEY (.env) and local/workos-scim-test.{dir,token},
// and skips without them. The WorkOS target deletes every user and group it made at the end. The
// stack target deletes the earlier run's directory of the same organization first and keeps the
// Keycloak users it makes, so from the second run on its creates take existing members back (D-112).
// Writes a redacted record: conformance/evidence/twerkos/directory-sync/P6.2-scim-bridge.json for the
// stack, .dev/captures/dsync/scim-bridge-demo-workos.json for WorkOS. Exits 1 on a failed check.
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import os from 'node:os';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '../..');
const bridgeDir = path.join(root, 'local/scim-bridge');
const TARGET = process.argv[2] === 'workos' ? 'workos' : 'twerkos';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const WORKOS_CAPTURE = path.join(root, '.dev/captures/dsync/scim-bridge-demo-workos.json');
const REUSED = 'create a group with a renamed group\'s old name';
const reusedRefusal = (e) => e.method === 'POST' && e.path === '/Groups' && e.status === 409 && e.response?.scimType === 'uniqueness';
/**
 * The fixed run's changes: 5 seeded users, Bob's reactivation and Frank created; 3 seeded members,
 * Bob's again on reactivation, and Frank's added; Alice renamed; Bob deactivated and Eve deleted;
 * Alice removed from Engineering (none for Eve's deletion or Engineering's, D-100).
 */
const ONE_PER_CHANGE = { 'dsync.user.created': 7, 'dsync.group.created': 2, 'dsync.group.user_added': 5, 'dsync.user.updated': 1,
  'dsync.user.deleted': 2, 'dsync.group.user_removed': 1, 'dsync.group.updated': 1, 'dsync.group.deleted': 1 };
const tag = Math.random().toString(36).slice(2, 8);

if (!fs.existsSync(path.join(bridgeDir, 'node_modules/.bin/tsx'))) {
  console.log('scim-bridge is not installed in local/scim-bridge (clone it, then npm install): skipping.');
  process.exit(0);
}

// ---- the target: a SCIM URL and token, and the WorkOS API that reads the directory back ----

let target; // { scimUrl, token, apiBase, apiKey, directoryId, organizationId, secrets[] }
if (TARGET === 'workos') {
  const lib = await import('./workos-live/lib.mjs');
  lib.requireKey();
  const dirFile = path.join(root, 'local/workos-scim-test.dir');
  const tokenFile = path.join(root, 'local/workos-scim-test.token');
  if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) {
    console.log('No generic test directory (local/workos-scim-test.*): skipping.');
    process.exit(0);
  }
  const [directoryId, scimUrl] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
  const token = fs.readFileSync(tokenFile, 'utf8').trim();
  const dir = await (await fetch(`${lib.BASE}/directories/${directoryId}`, { headers: { authorization: `Bearer ${lib.KEY}` } })).json();
  target = { scimUrl, token, apiBase: lib.BASE, apiKey: lib.KEY, directoryId, organizationId: dir.organization_id,
    secrets: [lib.KEY, token, scimUrl.replace(/\/+$/, '').split('/').pop()] };
} else {
  const { kc } = await import('../setup/kc.mjs');
  const env = JSON.parse(fs.readFileSync(path.join(root, 'local/stack.json'), 'utf8')).envs['env-c'];
  const api = async (method, p, body) => {
    const r = await fetch(env.origin + p, { method, headers: { authorization: `Bearer ${env.apiKey}`, ...(body ? { 'content-type': 'application/json' } : {}) },
      body: body ? JSON.stringify(body) : undefined });
    if (!r.ok) throw new Error(`${method} ${p} -> ${r.status} ${await r.text()}`);
    return r.json();
  };
  // one organization for every run, its directory deleted and set up again (D-112): the Keycloak
  // users and memberships an earlier run's directory made stay, and the new directory takes the
  // members back
  const ORG = 'scim-bridge demo';
  let org;
  for (let after; !org;) {
    const page = await api('GET', `/organizations?limit=100${after ? `&after=${after}` : ''}`);
    org = page.data.find((o) => o.name === ORG);
    after = page.list_metadata?.after;
    if (!after) break;
  }
  if (!org) org = await api('POST', '/organizations', { name: ORG });
  for (const old of (await api('GET', `/directories?organization_id=${org.id}`)).data) {
    const r = await fetch(`${env.origin}/directories/${old.id}`, { method: 'DELETE', headers: { authorization: `Bearer ${env.apiKey}` } });
    if (r.status !== 202) throw new Error(`DELETE /directories/${old.id} -> ${r.status} ${await r.text()}`);
    console.log(`deleted the earlier run's directory ${old.id}`);
  }
  // the simulator's seeded addresses that already have a user (an earlier run's members)
  const seeded = ['alice.anderson', 'bob.baker', 'carol.clarke', 'dave.diaz', 'eve.evans'].map((n) => `${n}@acme.test`);
  let existing = 0;
  for (const email of seeded) existing += (await api('GET', `/user_management/users?email=${encodeURIComponent(email)}`)).data.length;
  const dashboard = `/admin/realms/${env.realm}/workos/dashboard`;
  const d = await kc('POST', `${dashboard}/organizations/${org.id}/directory`, { name: `scim-bridge ${tag}`, type: 'generic scim v2.0' });
  const token = (await kc('POST', `${dashboard}/directories/${d.id}/tokens`)).value;
  target = { scimUrl: `${env.origin}/scim/v2.0/${d.external_key}`, token, apiBase: env.origin, apiKey: env.apiKey,
    directoryId: d.id, organizationId: org.id, secrets: [env.apiKey, token, d.external_key], existingSeeded: existing };
}

function scrub(v) {
  let s = JSON.stringify(v);
  for (const x of target.secrets.filter(Boolean)) s = s.split(x).join('<redacted>');
  s = s.replace(/environment_[0-9A-Z]{26}/g, 'environment_<redacted>');
  if (TARGET === 'workos') {
    s = s.replace(/directory_[0-9A-Z]{26}/g, 'directory_<redacted>').replace(/org_[0-9A-Z]{26}/g, 'org_<redacted>');
  }
  return JSON.parse(s);
}

async function api(p) {
  for (;;) {
    const r = await fetch(target.apiBase + p, { headers: { authorization: `Bearer ${target.apiKey}` } });
    if (r.status === 429) { await sleep(Number(r.headers.get('retry-after') || 1) * 1000); continue; }
    if (!r.ok) throw new Error(`GET ${p} -> ${r.status} ${await r.text()}`);
    return r.json();
  }
}
async function all(p) {
  const out = [];
  for (let after; ;) {
    const page = await api(`${p}&limit=100${after ? `&after=${after}` : ''}`);
    out.push(...page.data);
    after = page.list_metadata?.after;
    if (!after || page.data.length < 100) return out;
  }
}

// ---- the forwarder: the simulator's `/scim/v2/…` to the target's SCIM URL ----

const exchanges = [];
const forwarder = http.createServer(async (req, res) => {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const body = Buffer.concat(chunks).toString();
  const rest = req.url.replace(/^\/scim\/v2/, '');
  // as an IdP sends it: the target's token, no bridge-only header
  const headers = { authorization: `Bearer ${target.token}`, accept: 'application/scim+json' };
  if (body) headers['content-type'] = req.headers['content-type'] || 'application/scim+json';
  let status, text, contentType;
  for (;;) {
    const r = await fetch(target.scimUrl.replace(/\/+$/, '') + rest, { method: req.method, headers, body: body || undefined });
    status = r.status; text = await r.text(); contentType = r.headers.get('content-type');
    if (status !== 429) break;
    await sleep(Number(r.headers.get('retry-after') || 1) * 1000);
  }
  let reqJson, resJson;
  try { reqJson = JSON.parse(body); } catch { reqJson = body || undefined; }
  try { resJson = JSON.parse(text); } catch { resJson = text || undefined; }
  exchanges.push({ method: req.method, path: rest, request: reqJson, status, response: resJson });
  res.writeHead(status, contentType ? { 'content-type': contentType } : {});
  res.end(text);
});
await new Promise((r) => forwarder.listen(0, '127.0.0.1', r));
const forwarderUrl = `http://127.0.0.1:${forwarder.address().port}`;

// ---- the bridge, unchanged, in DEMO_MODE ----

const port = 18000 + Math.floor(Math.random() * 1000);
const dbDir = fs.mkdtempSync(path.join(os.tmpdir(), 'scim-bridge-'));
const bridge = spawn(path.join(bridgeDir, 'node_modules/.bin/tsx'), ['server/index.ts'], {
  cwd: bridgeDir,
  env: { ...process.env, DEMO_MODE: 'true', PANEL_AUTH_DISABLED: 'true', PORT: String(port), PUBLIC_URL: forwarderUrl,
    DATABASE_PATH: path.join(dbDir, 'bridge.db'), WORKOS_API_KEY: '' },
  stdio: ['ignore', 'pipe', 'pipe'],
});
let bridgeLog = '';
bridge.stdout.on('data', (d) => { bridgeLog += d; });
bridge.stderr.on('data', (d) => { bridgeLog += d; });
const idp = `http://127.0.0.1:${port}/__demo/idp`;
let directoryId;
for (let i = 0; ; i++) {
  try {
    // an unknown id answers with the one directory the simulator drives
    const r = await fetch(`${idp}/state?directoryId=none`);
    directoryId = (await r.json()).known?.[0]?.id;
    if (directoryId) break;
  } catch { /* not up yet */ }
  if (i > 120 || bridge.exitCode !== null) {
    console.error(bridgeLog);
    throw new Error('scim-bridge did not start, or has no demo directory');
  }
  await sleep(500);
}
console.log(`scim-bridge demo on :${port}, simulator → ${forwarderUrl} → ${TARGET} directory`);

async function sim(p, body) {
  const r = await fetch(`${idp}${p}`, { method: body ? 'POST' : 'GET', headers: { 'content-type': 'application/json' },
    body: body ? JSON.stringify({ directoryId, ...body }) : undefined });
  const json = await r.json();
  if (!r.ok) throw new Error(`simulator ${p} -> ${r.status} ${JSON.stringify(json)}`);
  return json;
}
const state = () => sim(`/state?directoryId=${directoryId}`);
const userId = async (userName) => (await state()).users.find((u) => u.user_name === userName).id;
const groupId = async (name) => (await state()).groups.find((g) => g.display_name === name).id;

const checks = [];
function check(name, ok, detail) {
  checks.push({ check: name, ok: !!ok, ...(ok ? {} : { detail }) });
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${ok ? '' : `: ${JSON.stringify(detail)}`}`);
}

const FAMILIES = ['dsync.user.created', 'dsync.user.updated', 'dsync.user.deleted', 'dsync.group.created',
  'dsync.group.updated', 'dsync.group.deleted', 'dsync.group.user_added', 'dsync.group.user_removed'].join(',');
async function eventsSince(t0) {
  const out = [];
  for (let after; ;) {
    const page = await api(`/events?events=${FAMILIES}&limit=100&${after ? `after=${after}` : `range_start=${encodeURIComponent(t0)}`}`);
    for (const e of page.data) {
      const d = e.data || {};
      if ((d.directory_id || d.group?.directory_id) === target.directoryId) out.push(e.event);
    }
    after = page.list_metadata?.after;
    if (!after || page.data.length < 100) return out;
  }
}

/** The simulator's view against the API's: active users, groups by name, each group's active members. */
async function compare(label) {
  if (TARGET === 'workos') await sleep(10000); // WorkOS's REST lists lag its SCIM writes by seconds
  const s = await state();
  const byId = Object.fromEntries(s.users.map((u) => [u.id, u]));
  // only what this run made: WorkOS's test directory is shared with the probes
  const mine = (x) => x.created_at >= t0;
  const users = (await all(`/directory_users?directory=${target.directoryId}`)).filter(mine);
  const groups = (await all(`/directory_groups?directory=${target.directoryId}`)).filter(mine);
  const sorted = (xs) => [...xs].sort();
  const want = sorted(s.users.filter((u) => u.active === 1).map((u) => u.user_name.toLowerCase()));
  const got = sorted(users.filter((u) => u.state === 'active').map((u) => (u.email || u.username || '').toLowerCase()));
  check(`${label}: the API's active users are the simulator's`, JSON.stringify(want) === JSON.stringify(got), { want, got });
  const inactive = users.filter((u) => u.state !== 'active').map((u) => ({ email: u.email, state: u.state }));
  // a group the target refused stays in the simulator without a SCIM id
  const made = s.groups.filter((g) => g.scim_id);
  const wantGroups = sorted(made.map((g) => g.display_name));
  const gotGroups = sorted(groups.map((g) => g.name));
  check(`${label}: the API's groups are the simulator's`, JSON.stringify(wantGroups) === JSON.stringify(gotGroups), { wantGroups, gotGroups });
  const members = {};
  for (const g of made) {
    const apiGroup = groups.find((x) => x.name === g.display_name);
    const wantM = sorted(s.members.filter((m) => m.group_id === g.id).map((m) => byId[m.user_id]).filter((u) => u?.active === 1).map((u) => u.user_name.toLowerCase()));
    const gotM = apiGroup ? sorted((await all(`/directory_users?group=${apiGroup.id}`)).map((u) => (u.email || '').toLowerCase())) : null;
    members[g.display_name] = gotM;
    check(`${label}: ${g.display_name}'s active members`, JSON.stringify(wantM) === JSON.stringify(gotM), { wantM, gotM });
  }
  return { users: got, inactive_users_listed: inactive, groups: gotGroups, members };
}

const record = { target: TARGET, steps: [] };
// on the stack: how many of the 5 seeded addresses an earlier run's directory had made (D-112)
if (TARGET === 'twerkos') {
  record.seeded_users_existing_before = target.existingSeeded;
  console.log(`${target.existingSeeded} of the 5 seeded addresses already have a user`);
}
const t0 = new Date(Date.now() - 5000).toISOString();
let failed = false;
try {
  const step = async (name, p, body) => {
    const from = exchanges.length;
    const r = await sim(p, body);
    const ex = exchanges.slice(from);
    record.steps.push({ step: name, requests: ex });
    console.log(`${name}: ${ex.map((e) => `${e.method} ${e.path.replace(/[0-9A-Za-z_-]{20,}/g, '{id}')} ${e.status}`).join(', ') || '(no request)'}`);
    return r;
  };
  const action = (name, body) => step(name, '/action', body);

  // the fixed run: the simulator's seed, then each of its verbs once
  await step('seed (5 users, 2 groups, 3 members)', '/seed', {});
  const alice = await userId('alice.anderson@acme.test');
  const bob = await userId('bob.baker@acme.test');
  const eve = await userId('eve.evans@acme.test');
  const eng = await groupId('Engineering');
  const sales = await groupId('Sales');
  await action('rename a user', { action: 'rename-user', userId: alice, givenName: 'Alicia', familyName: 'Anderson' });
  await action('deactivate a user', { action: 'deactivate-user', userId: bob });
  record.after_deactivate = await compare('after deactivating a member');
  await action('reactivate the user', { action: 'reactivate-user', userId: bob });
  await action('remove a member', { action: 'remove-member', groupId: eng, userId: alice });
  await action('rename a group', { action: 'rename-group', groupId: sales, displayName: 'Sales Team' });
  // the simulator names a group's externalId after its display name, so a new group with a renamed
  // group's old name reuses that group's externalId (its churn does this): refused, as identity is
  // the current externalId (D-110)
  await action(REUSED, { action: 'create-group', displayName: 'Sales' });
  const frank = (await action('create a user', { action: 'create-user', userName: `frank.foster.${tag}@acme.test`, givenName: 'Frank', familyName: 'Foster' })).user;
  await action('add a member', { action: 'add-member', groupId: sales, userId: frank.id });
  await action('delete a user (a group member)', { action: 'delete-user', userId: eve });
  await action('delete a group', { action: 'delete-group', groupId: eng });
  const fixed = record.steps.filter((s) => s.step !== REUSED).flatMap((s) => s.requests);
  check('every request of the fixed run answered 2xx', fixed.every((e) => e.status >= 200 && e.status < 300),
    fixed.filter((e) => e.status >= 300).map((e) => ({ method: e.method, path: e.path, status: e.status, response: e.response })));
  const reused = record.steps.find((s) => s.step === REUSED).requests[0];
  check('a group reusing a renamed group\'s externalId is refused with 409 uniqueness', reused?.status === 409 && reused.response?.scimType === 'uniqueness', reused);
  record.after_fixed_run = await compare('after the fixed run');
  // events lag the writes, on WorkOS by seconds and unevenly: read until two reads 10 s apart agree
  const counts = async () => (await eventsSince(t0)).reduce((acc, e) => ({ ...acc, [e]: (acc[e] || 0) + 1 }), {});
  await sleep(2000);
  record.events_fixed_run = await counts();
  for (let i = 0; TARGET === 'workos' && i < 6; i++) {
    await sleep(10000);
    const again = await counts();
    if (JSON.stringify(again) === JSON.stringify(record.events_fixed_run)) break;
    record.events_fixed_run = again;
  }
  console.log('events of the fixed run:', JSON.stringify(record.events_fixed_run));

  // the stack against WorkOS's run of the same steps, when its capture is there
  if (TARGET === 'twerkos' && fs.existsSync(WORKOS_CAPTURE)) {
    const w = JSON.parse(fs.readFileSync(WORKOS_CAPTURE, 'utf8'));
    const statuses = (steps) => steps.map((s) => `${s.step}: ${s.requests.map((e) => `${e.method} ${e.status}`).join(', ')}`);
    const want = statuses(w.steps), got = statuses(record.steps);
    check('each step of the fixed run answered as WorkOS answered it', JSON.stringify(want) === JSON.stringify(got),
      want.map((x, i) => (x === got[i] ? null : { workos: x, twerkos: got[i] })).filter(Boolean));
    // the same keys and values; their order is not part of the answer
    const sortKeys = (o) => (o && typeof o === 'object' && !Array.isArray(o) ? Object.fromEntries(Object.keys(o).sort().map((k) => [k, sortKeys(o[k])])) : o);
    const errs = (steps) => steps.flatMap((s) => s.requests).filter((e) => e.status >= 400).map((e) => sortKeys(e.response));
    check('its error bodies are WorkOS\'s', JSON.stringify(errs(w.steps)) === JSON.stringify(errs(record.steps)), { workos: errs(w.steps), twerkos: errs(record.steps) });
  }
  // one event per change (D-96, D-100). WorkOS gave exactly these in one run of three; in the
  // others it left out events of changes made seconds apart (D-111), so its counts are recorded
  // in its capture, not checked.
  if (TARGET === 'twerkos') {
    const ev = (o) => JSON.stringify(Object.entries(o).sort());
    check('one event per change of the fixed run', ev(ONE_PER_CHANGE) === ev(record.events_fixed_run), { want: ONE_PER_CHANGE, got: record.events_fixed_run });
  }

  // the simulator's own churn (random verbs every 300 ms), on the stack only: WorkOS's directory is shared
  if (TARGET === 'twerkos') {
    const from = exchanges.length;
    await sim('/auto/start', { intervalMs: 300 });
    await sleep(15000);
    await sim('/auto/stop', {});
    await sleep(1500);
    const churn = exchanges.slice(from);
    record.churn = churn.map((e) => ({ method: e.method, path: e.path, status: e.status, ...(e.status >= 300 ? { response: e.response } : {}) }));
    console.log(`churn: ${churn.length} requests, statuses ${JSON.stringify(churn.reduce((a, e) => ({ ...a, [e.status]: (a[e.status] || 0) + 1 }), {}))}`);
    check('the churn made requests', churn.length >= 10, churn.length);
    // the one refusal the fixed run shows WorkOS also gives: a new group on a renamed group's externalId
    check('every churn request answered 2xx, or 409 for a reused group externalId', churn.every((e) => (e.status >= 200 && e.status < 300) || reusedRefusal(e)),
      churn.filter((e) => e.status >= 300 && !reusedRefusal(e)).map((e) => ({ method: e.method, path: e.path, status: e.status, response: e.response })));
    record.after_churn = await compare('after the churn');
  }

  // the simulator's activity log agrees with the forwarder
  const s = await state();
  const unexpected = s.activity.filter((a) => !a.ok && !(a.action === 'create group' && a.status === 409));
  check('the simulator logged no other failed request', unexpected.length === 0, unexpected);
} catch (e) {
  failed = true;
  console.error(e);
} finally {
  // leave WorkOS's shared directory as it was: delete what the run made
  if (TARGET === 'workos') {
    try {
      const s = await state();
      for (const g of s.groups) await sim('/action', { action: 'delete-group', groupId: g.id });
      for (const u of s.users) await sim('/action', { action: 'delete-user', userId: u.id });
      console.log(`cleanup: ${s.groups.length} groups and ${s.users.length} users deleted`);
    } catch (e) { failed = true; console.error('cleanup failed', e); }
  }
  // the stack keeps the Keycloak users the run made: the next run's directory takes them back
  // (D-112)
  bridge.kill();
  forwarder.close();
  fs.rmSync(dbDir, { recursive: true, force: true });
}

record.checks = checks;
const out = TARGET === 'workos'
  ? path.join(root, '.dev/captures/dsync/scim-bridge-demo-workos.json')
  : path.join(root, 'conformance/evidence/twerkos/directory-sync/P6.2-scim-bridge.json');
fs.mkdirSync(path.dirname(out), { recursive: true });
fs.writeFileSync(out, JSON.stringify(scrub({
  source: `scim-bridge ${JSON.parse(fs.readFileSync(path.join(bridgeDir, 'package.json'), 'utf8')).version} in DEMO_MODE, unchanged; its IdP simulator's requests forwarded to ${TARGET === 'workos' ? "WorkOS's generic test directory" : "a generic SCIM directory on the stack's env-c"} (stack/scripts/scim-bridge-demo.mjs), ${new Date().toISOString().slice(0, 10)}`,
  ...record,
}), null, 2) + '\n');
console.log('wrote', path.relative(root, out));
const bad = checks.filter((c) => !c.ok).length;
console.log(`${checks.length - bad} checks passed, ${bad} failed`);
process.exit(failed || bad ? 1 : 0);
