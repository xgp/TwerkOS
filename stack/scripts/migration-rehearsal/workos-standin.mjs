// The rehearsal's WorkOS: the WorkOS emulator (@workos/emulate, .dev/emulator) with what Directory
// Sync's migration reads and the emulator lacks (D-103), on one port.
//
//   node stack/scripts/migration-rehearsal/workos-standin.mjs <seed.json> [port]
//
// The emulator runs in this process on port+1, and a front on `port` (0.0.0.0) serves:
//   - GET /directories/{id}/users[/{id}] and /groups[/{id}] (`?group=` on users): WorkOS's routes,
//     with the fields and key order of .dev/captures/dsync/ (as extension's support/WorkOSStub), read
//     from the emulator's store; WorkOS's absolute `after` cursor, oldest first with `order=asc`;
//   - GET /scim/v2.0/{external_key}/Users[/{id}] and /Groups[/{id}]: the directory's SCIM endpoint,
//     WorkOS's records (`scim_user_…`/`scim_group_…` ids, the paging of workos-scim-reads.json) with
//     the directory's own bearer token, which the IdP holds; WorkOS's SCIM 401 otherwise;
//   - POST /_standin/directory_users/{id}: the IdP's change on WorkOS (`first_name`, `last_name`,
//     `state`, `groups` by name), written to the emulator's store, whose hooks record the dsync.*
//     events the emulator's own /events serves;
// and hands every other request to the emulator unchanged.
//
// Writes local/migration-rehearsal/scim-tokens.json ({external_key: token}, mode 600): the token
// each directory's IdP holds, which the rehearsal sends to TwerkOS as the IdP would.
import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..');
const out = path.join(root, 'local/migration-rehearsal');
const emulateDir = path.join(root, '.dev/emulator/node_modules/@workos/emulate/dist');
const { createEmulator } = await import(pathToFileURL(path.join(emulateDir, 'index.js')).href);
const { getWorkOSStore } = await import(pathToFileURL(path.join(emulateDir, 'workos/index.js')).href);

const seedFile = process.argv[2] ?? path.join(out, 'seed.json');
const PORT = Number(process.argv[3] ?? 4100);
const seed = JSON.parse(fs.readFileSync(seedFile, 'utf8'));
const KEYS = new Set(Object.keys(seed.apiKeys ?? {}));

const emulator = await createEmulator({
  port: PORT + 1,
  hostname: '127.0.0.1',
  requestsPerMinute: 100000,
  seed,
  // tokens name the stand-in's public URL, as they named the emulator's when it served it alone
  issuer: `http://localhost:${PORT}`,
});
const ws = getWorkOSStore(emulator.store);

// each directory's bearer token, as WorkOS mints them (se_ and 25 letters or digits)
const tokens = {};
for (const d of ws.directories.all())
  tokens[d.external_key] = 'se_' + crypto.randomBytes(32).toString('base64').replace(/[^A-Za-z0-9]/g, '').slice(0, 25);
fs.mkdirSync(out, { recursive: true });
fs.writeFileSync(path.join(out, 'scim-tokens.json'), JSON.stringify(tokens, null, 2), { mode: 0o600 });

// ------------------------------------------------------------------ WorkOS's fields (captures/dsync/)

const roleOf = (u) => {
  // the organization membership's role, as WorkOS shows it on the directory user
  const user = ws.users.all().find((x) => x.email?.toLowerCase() === u.email?.toLowerCase());
  const m = user && ws.organizationMemberships.all().find((x) => x.user_id === user.id && x.organization_id === u.organization_id);
  const slug = m?.role?.slug ?? u.role?.slug ?? 'member';
  return slug;
};
function directoryUser(u) {
  const slug = roleOf(u);
  return {
    object: 'directory_user', id: u.id, directory_id: u.directory_id, organization_id: u.organization_id,
    idp_id: u.idp_id, email: u.email, first_name: u.first_name ?? null, last_name: u.last_name ?? null,
    name: null, job_title: null, username: null, emails: [], state: u.state, raw_attributes: {},
    custom_attributes: u.custom_attributes ?? {}, created_at: u.created_at, updated_at: u.updated_at,
    roles: [{ slug }], role: { slug },
  };
}
function directoryGroup(g) {
  return {
    object: 'directory_group', id: g.id, idp_id: g.idp_id, directory_id: g.directory_id,
    organization_id: g.organization_id, name: g.name, created_at: g.created_at, updated_at: g.updated_at,
    raw_attributes: {},
  };
}
// the id the IdP holds for a WorkOS object: its own, fixed for the object's life
const scimId = (o) => (o.object === 'directory_user' ? 'scim_user_' : 'scim_group_') + o.id.slice(o.id.lastIndexOf('_') + 1);
const meta = (type, o) => ({ resourceType: type, created: o.created_at, lastModified: o.updated_at });
function scimUser(u) {
  const name = {};
  if (u.first_name != null) name.givenName = u.first_name;
  if (u.last_name != null) name.familyName = u.last_name;
  return {
    name, active: u.state === 'active', emails: [{ type: 'work', value: u.email, primary: true }],
    schemas: ['urn:ietf:params:scim:schemas:core:2.0:User', 'urn:ietf:params:scim:schemas:extension:enterprise:2.0:User'],
    userName: u.username ?? u.email, ...(u.idp_id != null ? { externalId: u.idp_id } : {}),
    id: scimId(u), meta: meta('User', u),
  };
}
function scimGroup(g) {
  const members = usersOf(g.directory_id)
    .filter((u) => u.groups.some((x) => x.id === g.id))
    .map((u) => ({ value: scimId(u), display: u.email }));
  return {
    schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
    ...(g.idp_id != null && g.idp_id !== g.name ? { externalId: g.idp_id } : {}),
    displayName: g.name, members, id: scimId(g), meta: meta('Group', g),
  };
}
const usersOf = (dirId) => ws.directoryUsers.all().filter((u) => u.directory_id === dirId);
const groupsOf = (dirId) => ws.directoryGroups.all().filter((g) => g.directory_id === dirId);

// WorkOS's absolute cursors (D-101, D-102): `after` names the last object seen, in the list's order
function page(items, q) {
  const asc = q.get('order') === 'asc';
  const sorted = items.slice().sort((a, b) => (a.created_at.localeCompare(b.created_at) || a.id.localeCompare(b.id)) * (asc ? 1 : -1));
  const limit = Math.max(1, Math.min(Number(q.get('limit') ?? 10) || 10, 100));
  let start = 0;
  const after = q.get('after');
  if (after) start = sorted.findIndex((x) => x.id === after) + 1;
  const data = sorted.slice(start, start + limit);
  const more = start + limit < sorted.length;
  return { data, list_metadata: { before: start > 0 && data.length ? data[0].id : null, after: more ? data[data.length - 1].id : null } };
}

// ------------------------------------------------------------------ the front

function send(res, status, body) {
  const b = JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(b) });
  res.end(b);
}
const scimError = (res, status, detail) =>
  send(res, status, { schemas: ['urn:ietf:params:scim:api:messages:2.0:Error'], detail, status: String(status) });
const apiKeyOk = (req) => KEYS.has((req.headers.authorization ?? '').replace(/^Bearer /, ''));
const notFound = (res, what, id) => send(res, 404, { message: `${what} not found: '${id}'.`, code: 'entity_not_found', entity_id: id });

async function body(req) {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  return Buffer.concat(chunks);
}

function directories(req, res, parts, q) {
  // parts: [directories, id, users|groups, id?]
  if (!apiKeyOk(req)) return send(res, 401, { message: 'Unauthorized' });
  const dir = ws.directories.get(parts[1]);
  if (!dir) return notFound(res, 'Directory', parts[1]);
  const users = parts[2] === 'users';
  if (parts[3]) {
    const o = users ? ws.directoryUsers.get(parts[3]) : ws.directoryGroups.get(parts[3]);
    if (!o || o.directory_id !== dir.id) return notFound(res, users ? 'DirectoryUser' : 'DirectoryGroup', parts[3]);
    return send(res, 200, users ? directoryUser(o) : directoryGroup(o));
  }
  let items = users ? usersOf(dir.id) : groupsOf(dir.id);
  const group = q.get('group');
  if (users && group) items = items.filter((u) => u.groups.some((g) => g.id === group));
  const p = page(items, q);
  return send(res, 200, { object: 'list', data: p.data.map(users ? directoryUser : directoryGroup), list_metadata: p.list_metadata });
}

function scim(req, res, parts, q) {
  // parts: [scim, v2.0, external_key, Users|Groups, id?]
  const dir = ws.directories.all().find((d) => d.external_key === parts[2]);
  if (!dir) return send(res, 404, { message: 'Not Found' });
  if (req.headers.authorization !== `Bearer ${tokens[dir.external_key]}`) return scimError(res, 401, 'Unauthorized');
  if (req.method !== 'GET' || !['Users', 'Groups'].includes(parts[3]) || parts.length > 5) return send(res, 404, { message: 'Not Found' });
  const users = parts[3] === 'Users';
  const all = users ? usersOf(dir.id).map(scimUser) : groupsOf(dir.id).map(scimGroup);
  if (parts[4]) {
    const one = all.find((r) => r.id === parts[4]);
    return one ? send(res, 200, one) : scimError(res, 404, `${users ? 'User' : 'Group'} '${parts[4]}' not found`);
  }
  // 1-based startIndex, 0 read as 1 (workos-scim-reads.json)
  const start = Math.max(1, Number(q.get('startIndex') ?? 1) || 1);
  const count = Number(q.get('count') ?? 100);
  const Resources = all.slice(start - 1, start - 1 + count);
  return send(res, 200, {
    schemas: ['urn:ietf:params:scim:api:messages:2.0:ListResponse'],
    totalResults: all.length, Resources, startIndex: start, itemsPerPage: Resources.length,
  });
}

async function change(req, res, parts) {
  // parts: [_standin, directory_users, id]
  if (!apiKeyOk(req)) return send(res, 401, { message: 'Unauthorized' });
  const u = ws.directoryUsers.get(parts[2]);
  if (!u) return notFound(res, 'DirectoryUser', parts[2]);
  const b = JSON.parse((await body(req)).toString() || '{}');
  const patch = {};
  for (const k of ['first_name', 'last_name', 'state']) if (k in b) patch[k] = b[k];
  if (Array.isArray(b.groups)) {
    patch.groups = b.groups.map((name) => {
      const g = groupsOf(u.directory_id).find((x) => x.name === name);
      if (!g) throw new Error('no group ' + name);
      return { object: 'directory_group', id: g.id, name: g.name };
    });
  }
  // the store's update hook records dsync.user.updated and the group changes, as WorkOS would
  ws.directoryUsers.update(u.id, patch);
  return send(res, 200, directoryUser(ws.directoryUsers.get(u.id)));
}

async function forward(req, res) {
  const headers = { ...req.headers };
  delete headers.host;
  delete headers['content-length'];
  const b = req.method === 'GET' || req.method === 'HEAD' ? undefined : await body(req);
  const r = await fetch(`http://127.0.0.1:${PORT + 1}${req.url}`, { method: req.method, headers, body: b, redirect: 'manual' });
  const out = Buffer.from(await r.arrayBuffer());
  const h = {};
  r.headers.forEach((v, k) => {
    if (!['content-encoding', 'transfer-encoding', 'content-length', 'connection'].includes(k)) h[k] = v;
  });
  const cookies = r.headers.getSetCookie?.() ?? [];
  if (cookies.length) h['set-cookie'] = cookies;
  h['content-length'] = out.length;
  res.writeHead(r.status, h);
  res.end(out);
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://standin');
    const parts = url.pathname.split('/').filter(Boolean);
    if (req.method === 'GET' && parts[0] === 'directories' && parts.length >= 3 && parts.length <= 4 && ['users', 'groups'].includes(parts[2]))
      return directories(req, res, parts, url.searchParams);
    if (parts[0] === 'scim' && parts[1] === 'v2.0' && parts.length >= 3) return scim(req, res, parts, url.searchParams);
    if (req.method === 'POST' && parts[0] === '_standin' && parts[1] === 'directory_users' && parts.length === 3)
      return await change(req, res, parts);
    return await forward(req, res);
  } catch (e) {
    send(res, 500, { message: String(e.message ?? e) });
  }
});
server.listen(PORT, '0.0.0.0', () =>
  console.log(`WorkOS stand-in on :${PORT} (the emulator on 127.0.0.1:${PORT + 1}); ${Object.keys(tokens).length} SCIM directories`));
