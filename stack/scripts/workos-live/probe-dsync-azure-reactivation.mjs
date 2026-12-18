// Directory Sync (P6.3c): what WorkOS does when an Azure SCIM v2.0 directory receives a create that
// names a deactivated user's `userName`. D-114's probe found 201 with the same SCIM id and `active:
// true`; it did not look at the body kept, the `directory_user_…` id, the groups or the events.
// On the Azure test directory (local/workos-scim-entra.{dir,token}): users A and B in a group; A
// deactivated by Entra ID's PATCH (`"Replace"`, `"False"`); A created again with a different
// `externalId`, names, title and a second email; A's SCIM record, the API's directory users, the
// group's users and the dsync events after each step. Then: a create naming A while A is active,
// and a create in another case after a second deactivation. Skips without the API key or the
// directory files. Cleans up after itself.
// Writes .dev/captures/dsync/workos-azure-reactivation.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-azure-reactivation.mjs
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { root, requireKey, redact, get, tag, sleep } from './lib.mjs';

requireKey();
const dirFile = path.join(root, 'local/workos-scim-entra.dir');
const tokenFile = path.join(root, 'local/workos-scim-entra.token');
if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) {
  console.log('No Azure test directory (local/workos-scim-entra.*): skipping.');
  process.exit(0);
}
const [directoryId, scimUrlRaw] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
const scimUrl = scimUrlRaw.replace(/\/+$/, '');
const token = fs.readFileSync(tokenFile, 'utf8').trim();
const externalKey = scimUrl.split('/').pop();

async function scim(method, p, body) {
  const res = await fetch(scimUrl + p, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body === undefined ? {} : { 'Content-Type': 'application/scim+json' }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json;
  try { json = JSON.parse(text); } catch { json = text; }
  return { status: res.status, body: json };
}

const FAMILIES = [
  'dsync.group.created', 'dsync.group.updated', 'dsync.group.deleted',
  'dsync.group.user_added', 'dsync.group.user_removed',
  'dsync.user.created', 'dsync.user.updated', 'dsync.user.deleted',
].join(',');
const t = tag();
const t0 = new Date(Date.now() - 5000).toISOString();
const seen = new Set();

/** The events of this directory WorkOS has published since the last call, oldest first. */
async function newEvents() {
  await sleep(10000);
  const out = [];
  let after;
  for (;;) {
    const q = `/events?events=${FAMILIES}&limit=100&${after ? 'after=' + after : 'range_start=' + encodeURIComponent(t0)}`;
    const r = await get(q);
    if (r.status !== 200) return [{ error: r.status, body: r.body }];
    for (const e of r.body.data) {
      if (seen.has(e.id)) continue;
      const d = e.data || {};
      if ((d.directory_id || d.group?.directory_id) !== directoryId) continue;
      seen.add(e.id);
      const brief = { event: e.event };
      const u = d.user || (d.id && d.email !== undefined ? d : null);
      if (u?.id) dirUserIds.add(u.id);
      if (u) brief.user = { id: u.id, email: u.email, state: u.state, first_name: u.first_name, idp_id: u.idp_id, job_title: u.job_title };
      if (d.group) brief.group = d.group.name;
      if (d.previous_attributes) brief.previous_attributes = d.previous_attributes;
      out.push(brief);
    }
    after = r.body.list_metadata?.after;
    if (!after || r.body.data.length < 100) break;
  }
  return out;
}

const brief = (u) => ({ id: u.id, email: u.email, state: u.state, first_name: u.first_name, idp_id: u.idp_id, job_title: u.job_title, emails: (u.emails || []).map((e) => e.value) });
const mine = (list) => (list || []).filter((u) => JSON.stringify(u.emails || u.email || '').includes(t)).map(brief);
let groupId;
const dirUserIds = new Set();
async function api() {
  const users = await get(`/directory_users?directory=${directoryId}&limit=100`);
  const inGroup = groupId ? await get(`/directory_users?group=${groupId}&limit=100`) : null;
  const byId = {};
  for (const id of dirUserIds) {
    const r = await get(`/directory_users/${id}`);
    byId[id] = r.status === 200 ? { status: 200, ...brief(r.body), groups: (r.body.groups || []).map((g) => g.name) } : { status: r.status };
  }
  return {
    directory_users: users.status === 200 ? mine(users.body.data) : users.status,
    group_users: inGroup ? (inGroup.status === 200 ? mine(inGroup.body.data) : inGroup.status) : undefined,
    by_id: byId,
  };
}

const steps = [];
async function step(name, fn) {
  const r = fn ? await fn() : {};
  const events = await newEvents();
  const view = await api();
  for (const u of Array.isArray(view.directory_users) ? view.directory_users : []) dirUserIds.add(u.id);
  steps.push({ step: name, status: r.status, scim: r.brief, events, api: view });
  console.log(name, '→', r.status ?? '', events.map((e) => e.event).join(', ') || '(no events)');
  return r;
}

const guid = (s) => {
  const h = crypto.createHash('sha256').update(s).digest('hex');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-4${h.slice(13, 16)}-a${h.slice(17, 20)}-${h.slice(20, 32)}`;
};
const user = (email, extra = {}) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:User', 'urn:ietf:params:scim:schemas:extension:enterprise:2.0:User'],
  userName: email,
  externalId: guid(email),
  name: { givenName: 'Azure', familyName: t },
  emails: [{ primary: true, type: 'work', value: email }],
  title: 'First',
  active: true,
  ...extra,
});
const PATCH = 'urn:ietf:params:scim:api:messages:2.0:PatchOp';
const deactivate = (id) => scim('PATCH', `/Users/${id}`, {
  schemas: [PATCH], Operations: [{ op: 'Replace', path: 'active', value: 'False' }],
});
const emailA = `azure-react-a-${t}@example.com`;
const emailB = `azure-react-b-${t}@example.com`;
const emailC = `azure-react-c-${t}@example.com`;
const emailD = `azure-react-d-${t}@example.com`;
const second = {
  externalId: guid(emailA + '#2'),
  name: { givenName: 'Second', familyName: t },
  emails: [{ primary: true, type: 'work', value: emailA }, { type: 'home', value: `home-${t}@example.com` }],
  title: 'Second',
};
const scimUsers = [];
let scimGroup;
/** The SCIM answer, trimmed: the id compared with A's, and the fields the create changes. */
let aId;
const trim = (b) => {
  if (!b || typeof b !== 'object' || !b.id) return b;
  return {
    id: b.id === aId ? 'A' : (b.id.startsWith('scim_') ? 'another scim id' : b.id),
    active: b.active, userName: b.userName, externalId: b.externalId === guid(emailA) ? 'first' : b.externalId === second.externalId ? 'second' : b.externalId,
    givenName: b.name?.givenName, title: b.title, emails: (b.emails || []).map((e) => e.value),
    meta: b.meta ? { created_eq_lastModified: b.meta.created === b.meta.lastModified } : undefined,
  };
};
const wrap = async (p) => { const r = await p; return { ...r, brief: trim(r.body) }; };

try {
  const a = await step('create A', () => wrap(scim('POST', '/Users', user(emailA))));
  aId = a.body.id;
  scimUsers.push(aId);
  steps[0].scim = trim(a.body);
  const b = await step('create B', () => wrap(scim('POST', '/Users', user(emailB))));
  scimUsers.push(b.body.id);
  const g = await step('create group with A and B', () => wrap(scim('POST', '/Groups', {
    schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
    displayName: `Azure react ${t}`,
    externalId: guid('group' + t),
    members: [{ value: aId }, { value: b.body.id }],
  })));
  scimGroup = g.body.id;
  const groups = await get(`/directory_groups?directory=${directoryId}&limit=100`);
  groupId = (groups.body.data || []).find((x) => x.name === `Azure react ${t}`)?.id;
  await step('read group (no write)');
  await step('deactivate A (Entra PATCH)', () => wrap(deactivate(aId)));
  await step('GET A', () => wrap(scim('GET', `/Users/${aId}`)));
  const again = await step('create A again (new externalId, names, title, a second email)', () => wrap(scim('POST', '/Users', user(emailA, second))));
  if (again.body?.id) scimUsers.push(again.body.id);
  await step('GET A after the create', () => wrap(scim('GET', `/Users/${aId}`)));
  await step('externalId filter, first', async () => {
    const r = await scim('GET', `/Users?filter=${encodeURIComponent(`externalId eq "${guid(emailA)}"`)}`);
    return { status: r.status, brief: { totalResults: r.body.totalResults } };
  });
  await step('GET group', async () => {
    const r = await scim('GET', `/Groups/${scimGroup}`);
    return { status: r.status, brief: { members: (r.body.members || []).map((m) => (m.value === aId ? 'A' : 'other')) } };
  });
  await step('create A while active', () => wrap(scim('POST', '/Users', user(emailA, second))));
  await step('deactivate A again', () => wrap(deactivate(aId)));
  const upper = await step('create A in upper case', () => wrap(scim('POST', '/Users', user(emailA.toUpperCase(), { externalId: guid(emailA) }))));
  if (upper.body?.id) scimUsers.push(upper.body.id);
  const c = await step('create C with A\'s externalId while A is active', () => wrap(scim('POST', '/Users', user(emailC, { externalId: guid(emailA) }))));
  if (c.body?.id) scimUsers.push(c.body.id);
  await step('deactivate A a third time', () => wrap(deactivate(aId)));
  const same = await step('create A (same userName and externalId; new names, title, a second email)', () => wrap(scim('POST', '/Users', user(emailA, { ...second, externalId: guid(emailA) }))));
  if (same.body?.id) scimUsers.push(same.body.id);
  await step('GET A after it', () => wrap(scim('GET', '/Users/' + aId)));
  await step('deactivate B', () => wrap(deactivate(b.body.id)));
  const d = await step('create D with B\'s externalId while B is deactivated', () => wrap(scim('POST', '/Users', user(emailD, { externalId: guid(emailB) }))));
  if (d.body?.id) { scimUsers.push(d.body.id); steps[steps.length - 1].scim.same_as_b = d.body.id === b.body.id; }
  await step('create A with active false while deactivated', async () => {
    await deactivate(aId);
    return wrap(scim('POST', '/Users', user(emailA, { active: false })));
  });
} finally {
  if (scimGroup) console.log('cleanup group', (await scim('DELETE', `/Groups/${scimGroup}`)).status);
  for (const id of [...new Set(scimUsers)]) console.log('cleanup', (await scim('DELETE', `/Users/${id}`)).status);
}
await step('after cleanup');

let s = JSON.stringify(redact({
  source: `Azure SCIM v2.0 test directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-azure-reactivation.mjs. Each step: the SCIM answer (trimmed; "A" is A's first SCIM id), the dsync events of this directory WorkOS published after it (Events API, read about 10 s later), the API's directory users and group users made by the probe, and the probe's directory users read by id.`,
  steps,
}));
s = s.split(token).join('<redacted>').split(externalKey).join('{external_key}');
const labels = new Map();
s = s.replace(/directory_user_[0-9A-Z]{26}/g, (id) => {
  if (!labels.has(id)) labels.set(id, `directory_user_<${labels.size + 1}>`);
  return labels.get(id);
});
s = s.replace(/(directory|org|organization|directory_group|scim_user|scim_group)_[0-9A-Z]{26}/g, '$1_<redacted>');
const out = path.join(root, '.dev/captures/dsync/workos-azure-reactivation.json');
fs.writeFileSync(out, JSON.stringify(JSON.parse(s), null, 2) + '\n');
console.log('wrote', path.relative(root, out));
