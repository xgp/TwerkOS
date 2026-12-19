// Directory Sync (D-99, the owner's check of 19 Dec 2026): how WorkOS's role assignment (a
// directory's group-to-role mappings, set in the dashboard only) shows on a directory user and in
// the events. Staged, because the mapping is changed by hand in the dashboard between stages:
//
//   node stack/scripts/workos-live/probe-dsync-role-assignment.mjs setup    # a group, a user in it
//   node stack/scripts/workos-live/probe-dsync-role-assignment.mjs read <label>
//   node stack/scripts/workos-live/probe-dsync-role-assignment.mjs cleanup
//
// On the generic test directory (local/workos-scim-test.{dir,token}). Each stage reads the
// directory user (its `role`/`roles`), the organization's memberships for the user's email, any
// User Management user with that email, and the directory's new dsync.* and
// organization_membership.* events. State in local/role-probe.json; the record in
// .dev/captures/dsync/workos-role-assignment.json, redacted.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { root, requireKey, redact, get, tag, sleep } from './lib.mjs';

requireKey();
const [stage, label] = process.argv.slice(2);
const dirFile = path.join(root, 'local/workos-scim-test.dir');
const tokenFile = path.join(root, 'local/workos-scim-test.token');
const stateFile = path.join(root, 'local/role-probe.json');
const outFile = path.join(root, '.dev/captures/dsync/workos-role-assignment.json');
const [directoryId, scimUrlRaw] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
const scimUrl = scimUrlRaw.replace(/\/+$/, '');
const token = fs.readFileSync(tokenFile, 'utf8').trim();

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

const state = fs.existsSync(stateFile) ? JSON.parse(fs.readFileSync(stateFile, 'utf8')) : {};
const record = fs.existsSync(outFile) && stage !== 'setup'
  ? JSON.parse(fs.readFileSync(outFile, 'utf8'))
  : { directory_id: directoryId, steps: [] };

const FAMILIES = [
  'dsync.user.created', 'dsync.user.updated', 'dsync.user.deleted',
  'dsync.group.created', 'dsync.group.user_added', 'dsync.group.user_removed', 'dsync.group.deleted',
  'organization_membership.created', 'organization_membership.updated',
  'organization_membership.deleted', 'invitation.created', 'user.created',
].join(',');

async function events() {
  await sleep(10000);
  const out = [];
  let after;
  for (;;) {
    const q = `/events?events=${FAMILIES}&limit=100&${after ? 'after=' + after : 'range_start=' + encodeURIComponent(state.t0)}`;
    const r = await get(q);
    if (r.status !== 200) return [{ error: r.status, body: r.body }];
    for (const e of r.body.data) {
      if ((state.seen || []).includes(e.id)) continue;
      const d = e.data || {};
      const mine = (d.directory_id || d.group?.directory_id) === directoryId
        || d.organization_id === state.org || d.email === state.email || d.user?.email === state.email;
      if (!mine) continue;
      (state.seen ||= []).push(e.id);
      out.push({ event: e.event, created_at: e.created_at, data: d });
    }
    after = r.body.list_metadata?.after;
    if (!after || r.body.data.length < 100) break;
  }
  return out;
}

async function snapshot(name) {
  const du = state.directoryUser ? await get(`/directory_users/${state.directoryUser}`) : null;
  const um = await get(`/user_management/users?email=${encodeURIComponent(state.email)}`);
  const memberships = [];
  for (const u of um.body?.data || []) {
    const m = await get(`/user_management/organization_memberships?user_id=${u.id}&organization_id=${state.org}`);
    memberships.push(...(m.body?.data || []));
  }
  const step = {
    step: name,
    at: new Date().toISOString(),
    directory_user: du && { status: du.status, role: du.body?.role, roles: du.body?.roles, groups: du.body?.groups?.map((g) => g.name), state: du.body?.state },
    user_management_users: (um.body?.data || []).map((u) => ({ id: u.id, email: u.email })),
    memberships: memberships.map((m) => ({ id: m.id, status: m.status, role: m.role, roles: m.roles, directory_managed: m.directory_managed })),
    events: await events(),
  };
  record.steps.push(step);
  console.log(JSON.stringify(step, null, 2));
}

if (stage === 'setup') {
  const dir = await get(`/directories/${directoryId}`);
  const t = tag();
  Object.assign(state, {
    t0: new Date(Date.now() - 5000).toISOString(),
    org: dir.body.organization_id,
    email: `role-probe-${t}@example.com`,
    seen: [],
  });
  const g = await scim('POST', '/Groups', {
    schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
    displayName: `Role Probe ${t}`,
    externalId: crypto.randomUUID(),
  });
  const u = await scim('POST', '/Users', {
    schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'],
    userName: state.email,
    externalId: crypto.randomUUID(),
    name: { givenName: 'Role', familyName: 'Probe' },
    emails: [{ value: state.email, primary: true, type: 'work' }],
    active: true,
  });
  const add = await scim('PATCH', `/Groups/${g.body.id}`, {
    schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
    Operations: [{ op: 'add', path: 'members', value: [{ value: u.body.id }] }],
  });
  state.scimGroup = g.body.id;
  state.scimUser = u.body.id;
  state.groupName = g.body.displayName;
  console.log('SCIM', g.status, u.status, add.status, 'group', state.groupName);
  await sleep(5000);
  const list = await get(`/directory_users?directory=${directoryId}&limit=100`);
  state.directoryUser = list.body.data.find((d) => d.email === state.email || d.username === state.email)?.id;
  fs.writeFileSync(stateFile, JSON.stringify(state, null, 2));
  await snapshot('setup: user in an unmapped group');
} else if (stage === 'read') {
  await snapshot(label || 'read');
} else if (stage === 'cleanup') {
  const du = await scim('DELETE', `/Users/${state.scimUser}`);
  const dg = await scim('DELETE', `/Groups/${state.scimGroup}`);
  console.log('cleanup', du.status, dg.status);
  await snapshot('cleanup: user and group deleted');
  fs.rmSync(stateFile);
}
fs.writeFileSync(stateFile + (stage === 'cleanup' ? '.done' : ''), JSON.stringify(state, null, 2));
fs.writeFileSync(outFile, JSON.stringify(redact(record), null, 2) + '\n');
