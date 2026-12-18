// Directory Sync (P6.3b): what WorkOS's API and events show when an Okta SCIM v2.0 directory's user
// is deactivated. D-114's probe found the SCIM user gone after `active: false` on an Okta directory
// (GET 404, filters empty, a create a new SCIM id); it did not read the WorkOS API or the events.
// On the Okta test directory (local/workos-scim-okta.{dir,token}): a group, two users in it; user A
// deactivated by Okta's pathless PATCH, user B by PUT; after each step the directory users and the
// group's users from the API, the deactivated users by their `directory_user_…` id, and the dsync
// events of this directory WorkOS published. Then A created again (a new SCIM id) and read the same
// way. Skips without the API key or the directory files. Cleans up after itself.
// Writes .dev/captures/dsync/workos-okta-deactivation.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-okta-deactivation.mjs
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { root, requireKey, redact, get, tag, sleep } from './lib.mjs';

requireKey();
const dirFile = path.join(root, 'local/workos-scim-okta.dir');
const tokenFile = path.join(root, 'local/workos-scim-okta.token');
if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) {
  console.log('No Okta test directory (local/workos-scim-okta.*): skipping.');
  process.exit(0);
}
const [directoryId, scimUrlRaw] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
const scimUrl = scimUrlRaw.replace(/\/+$/, '');
const token = fs.readFileSync(tokenFile, 'utf8').trim();
const externalKey = scimUrl.split('/').pop();
const OKTA_UA = 'Okta SCIM Client 1.0.0';

async function scim(method, p, body) {
  const res = await fetch(scimUrl + p, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      'User-Agent': OKTA_UA,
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
      if (d.user) brief.user = { id: d.user.id, email: d.user.email, state: d.user.state };
      else if (d.id) brief.user = { id: d.id, email: d.email, state: d.state };
      if (d.group) brief.group = d.group.name;
      if (d.previous_attributes) brief.previous_attributes = d.previous_attributes;
      out.push(brief);
    }
    after = r.body.list_metadata?.after;
    if (!after || r.body.data.length < 100) break;
  }
  return out;
}

const mine = (list) => (list || []).filter((u) => (u.email || '').includes(t)).map((u) => ({ id: u.id, email: u.email, state: u.state }));
let groupId;
const dirUserIds = new Set();
async function api() {
  const users = await get(`/directory_users?directory=${directoryId}&limit=100`);
  const inGroup = groupId ? await get(`/directory_users?group=${groupId}&limit=100`) : null;
  const byId = {};
  for (const id of dirUserIds) {
    const r = await get(`/directory_users/${id}`);
    byId[id] = r.status === 200 ? { status: 200, state: r.body.state, email: r.body.email } : { status: r.status, body: r.body };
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

const oktaId = (email) => '00u' + crypto.createHash('sha256').update(email).digest('hex').slice(0, 17);
const user = (email) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'],
  userName: email,
  externalId: oktaId(email),
  name: { givenName: 'Okta', familyName: t },
  emails: [{ primary: true, type: 'work', value: email }],
  active: true,
});
const PATCH = 'urn:ietf:params:scim:api:messages:2.0:PatchOp';
const emailA = `okta-deact-a-${t}@example.com`;
const emailB = `okta-deact-b-${t}@example.com`;
const scimUsers = [];
let scimGroup;
const wrap = async (p) => { const r = await p; return { ...r, brief: r.body && r.body.id ? { id: r.body.id.startsWith('scim_') ? 'scim id' : r.body.id, active: r.body.active } : r.body }; };

try {
  const a = await step('create A', () => wrap(scim('POST', '/Users', user(emailA))));
  scimUsers.push(a.body.id);
  const b = await step('create B', () => wrap(scim('POST', '/Users', user(emailB))));
  scimUsers.push(b.body.id);
  const g = await step('create group with A and B', () => wrap(scim('POST', '/Groups', {
    schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
    displayName: `Okta deact ${t}`,
    members: [{ value: a.body.id }, { value: b.body.id }],
  })));
  scimGroup = g.body.id;
  const groups = await get(`/directory_groups?directory=${directoryId}&limit=100`);
  groupId = (groups.body.data || []).find((x) => x.name === `Okta deact ${t}`)?.id;
  await step('read group (no write)');
  await step('deactivate A (pathless PATCH)', () => wrap(scim('PATCH', `/Users/${a.body.id}`, {
    schemas: [PATCH], Operations: [{ op: 'replace', value: { active: false } }],
  })));
  await step('deactivate B (PUT)', () => wrap(scim('PUT', `/Users/${b.body.id}`, { ...user(emailB), active: false })));
  await step('GET A by SCIM id', () => wrap(scim('GET', `/Users/${a.body.id}`)));
  await step('GET group', async () => {
    const r = await scim('GET', `/Groups/${scimGroup}`);
    return { status: r.status, brief: { members: (r.body.members || []).length } };
  });
  const again = await step('create A again', () => wrap(scim('POST', '/Users', user(emailA))));
  if (again.body && again.body.id) {
    scimUsers.push(again.body.id);
    again.brief = { ...again.brief, same_scim_id: again.body.id === a.body.id };
    steps[steps.length - 1].scim = again.brief;
  }
  await step('GET group after the create', async () => {
    const r = await scim('GET', `/Groups/${scimGroup}`);
    return { status: r.status, brief: { members: (r.body.members || []).length } };
  });
  await step('DELETE the old A', () => wrap(scim('DELETE', `/Users/${a.body.id}`)));
} finally {
  if (scimGroup) console.log('cleanup group', (await scim('DELETE', `/Groups/${scimGroup}`)).status);
  for (const id of [...new Set(scimUsers)]) console.log('cleanup', (await scim('DELETE', `/Users/${id}`)).status);
}
await step('after cleanup');

let s = JSON.stringify(redact({
  source: `Okta SCIM v2.0 test directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-okta-deactivation.mjs (Okta's User-Agent). Each step: the SCIM answer (trimmed), the dsync events of this directory WorkOS published after it (Events API, read about 10 s later), and the API's directory users and group users made by the probe, and the probe's directory users read by id.`,
  steps,
}));
s = s.split(token).join('<redacted>').split(externalKey).join('{external_key}');
// directory users by their order of first sight, so that a new id after a step shows
const labels = new Map();
s = s.replace(/directory_user_[0-9A-Z]{26}/g, (id) => {
  if (!labels.has(id)) labels.set(id, `directory_user_<${labels.size + 1}>`);
  return labels.get(id);
});
s = s.replace(/(directory|org|organization|directory_group|scim_user|scim_group)_[0-9A-Z]{26}/g, '$1_<redacted>');
const out = path.join(root, '.dev/captures/dsync/workos-okta-deactivation.json');
fs.writeFileSync(out, JSON.stringify(JSON.parse(s), null, 2) + '\n');
console.log('wrote', path.relative(root, out));
