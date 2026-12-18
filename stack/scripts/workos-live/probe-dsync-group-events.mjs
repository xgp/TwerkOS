// Directory Sync (P3.4): which dsync.group.* events WorkOS sends for each SCIM group write, and for
// user writes that touch a group's members: create with a member, add, remove, a removal that
// changes nothing, rename, an externalId change, PUT with a new member list, a member deactivated,
// a member deleted, a member reactivated, and DELETE of a group that has members. Runs against the
// generic test directory (local/workos-scim-test.{dir,token}); skips without the API key or the
// directory files. Writes .dev/captures/dsync/workos-group-events.json, redacted: each step with
// the events WorkOS emitted after it.
//
//   node stack/scripts/workos-live/probe-dsync-group-events.mjs
import fs from 'node:fs';
import path from 'node:path';
import { root, requireKey, redact, get, tag, sleep } from './lib.mjs';

requireKey();
const dirFile = path.join(root, 'local/workos-scim-test.dir');
const tokenFile = path.join(root, 'local/workos-scim-test.token');
if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) {
  console.log('No generic test directory (local/workos-scim-test.*): skipping.');
  process.exit(0);
}
const [directoryId, scimUrl] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
const token = fs.readFileSync(tokenFile, 'utf8').trim();
const externalKey = scimUrl.replace(/\/+$/, '').split('/').pop();

function scrub(v) {
  let s = JSON.stringify(redact(v));
  s = s.split(token).join('<redacted>').split(externalKey).join('{external_key}');
  s = s.replace(/directory_[0-9A-Z]{26}/g, 'directory_<redacted>');
  s = s.replace(/org_[0-9A-Z]{26}/g, 'org_<redacted>');
  return JSON.parse(s);
}

async function scim(method, p, body) {
  const res = await fetch(scimUrl.replace(/\/+$/, '') + p, {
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
      out.push({ event: e.event, data: d });
    }
    after = r.body.list_metadata?.after;
    if (!after || r.body.data.length < 100) break;
  }
  return out;
}

const steps = [];
async function step(name, fn) {
  const r = await fn();
  const events = await newEvents();
  steps.push({ step: name, status: r.status, events });
  console.log(name, '→', r.status, events.map((e) => e.event).join(', ') || '(no events)');
  return r;
}

const user = (email, ext, active = true) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'],
  userName: email,
  externalId: ext,
  name: { givenName: 'Probe', familyName: t },
  emails: [{ primary: true, type: 'work', value: email }],
  active,
});
const group = (displayName, externalId, members) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
  externalId,
  displayName,
  members: members.map((value) => ({ value })),
});
const patch = (...Operations) => ({
  schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
  Operations,
});
const users = [];
const groups = [];

try {
  await newEvents(); // anything before the probe's first write
  const emailA = `dsync-gev-a-${t}@example.com`;
  const a = await step('POST user A', () => scim('POST', '/Users', user(emailA, `gev-a-${t}`)));
  users.push(a.body.id);
  const b = await step('POST user B', () => scim('POST', '/Users', user(`dsync-gev-b-${t}@example.com`, `gev-b-${t}`)));
  users.push(b.body.id);
  const c = await step('POST user C', () => scim('POST', '/Users', user(`dsync-gev-c-${t}@example.com`, `gev-c-${t}`)));
  users.push(c.body.id);
  const [aId, bId, cId] = users;

  const g = await step('POST group with member A', () => scim('POST', '/Groups', group(`Probe Ev ${t}`, `gev-${t}`, [aId])));
  groups.push(g.body.id);
  const gId = g.body.id;
  await step('POST group without members', () => scim('POST', '/Groups', group(`Probe Empty ${t}`, `gev-empty-${t}`, [])))
    .then((r) => r.body?.id && groups.push(r.body.id));

  await step('PATCH add B', () => scim('PATCH', `/Groups/${gId}`, patch({ op: 'add', path: 'members', value: [{ value: bId }] })));
  await step('PATCH add B again', () => scim('PATCH', `/Groups/${gId}`, patch({ op: 'add', path: 'members', value: [{ value: bId }] })));
  await step('PATCH remove B', () => scim('PATCH', `/Groups/${gId}`, patch({ op: 'remove', path: `members[value eq "${bId}"]` })));
  await step('PATCH remove B again', () => scim('PATCH', `/Groups/${gId}`, patch({ op: 'remove', path: `members[value eq "${bId}"]` })));
  await step('PATCH rename', () => scim('PATCH', `/Groups/${gId}`, patch({ op: 'replace', path: 'displayName', value: `Probe Ev ${t} renamed` })));
  await step('PATCH rename to the same name', () => scim('PATCH', `/Groups/${gId}`, patch({ op: 'replace', path: 'displayName', value: `Probe Ev ${t} renamed` })));
  await step('PUT new externalId, members A and C', () => scim('PUT', `/Groups/${gId}`, group(`Probe Ev ${t} renamed`, `gev-new-${t}`, [aId, cId])));
  await step('PUT members C only', () => scim('PUT', `/Groups/${gId}`, group(`Probe Ev ${t} renamed`, `gev-new-${t}`, [cId])));
  await step('PATCH add A back', () => scim('PATCH', `/Groups/${gId}`, patch({ op: 'add', path: 'members', value: [{ value: aId }] })));

  await step('PATCH user C active false (member)', () =>
    scim('PATCH', `/Users/${cId}`, patch({ op: 'replace', value: { active: false } })));
  await step('PATCH user C active true', () =>
    scim('PATCH', `/Users/${cId}`, patch({ op: 'replace', value: { active: true } })));
  await step('GET group after C deactivated and reactivated', () => scim('GET', `/Groups/${gId}`));
  await step('DELETE user A (member)', () => scim('DELETE', `/Users/${aId}`));
  await step('GET group after A deleted', () => scim('GET', `/Groups/${gId}`));
  await step('POST user A again', () => scim('POST', '/Users', user(emailA, `gev-a-${t}`)))
    .then((r) => r.body?.id && users.push(r.body.id));

  await step('DELETE group with member C', () => scim('DELETE', `/Groups/${gId}`));
} finally {
  for (const id of [...new Set(groups)]) {
    const r = await scim('DELETE', `/Groups/${id}`);
    console.log('cleanup group', r.status);
  }
  for (const id of [...new Set(users)]) {
    const r = await scim('DELETE', `/Users/${id}`);
    console.log('cleanup user', r.status);
  }
  const late = await newEvents();
  steps.push({ step: 'after cleanup (late events)', events: late });
  console.log('after cleanup', late.map((e) => e.event).join(', ') || '(no events)');
}

const out = path.join(root, '.dev/captures/dsync/workos-group-events.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic SCIM directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-group-events.mjs. Each step lists the dsync events of this directory WorkOS published after it (Events API, read about 10 s later; late events can land on the next step).`,
      steps,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
