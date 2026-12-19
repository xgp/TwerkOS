// Live check (Directory Sync plan §7, P7.5b): what a migration reads from WorkOS for Directory Sync,
// asked of WorkOS's own test directories, so that the rehearsal's stand-in
// (stack/scripts/migration-rehearsal/workos-standin.mjs) and the container tests' support/WorkOSStub
// serve the routes and fields TwerkOS relies on as WorkOS does. Each check names the reader:
//   - Importer's `directories` step: GET /directories?order=asc, paged by list_metadata.after; the
//     fields Directories.importDirectory reads; the SCIM URL it derives (API host + /scim/v2.0/ +
//     external_key) equal to the one WorkOS gives the IdP.
//   - Importer's `directory_users` and `directory_groups` steps and EventSync's re-reads:
//     GET /directories/{id}/users|groups?order=asc paged by `after`, ?group= for a group's members,
//     /directories/{id}/users/{uid} and /groups/{gid}; the fields DirectoryUsers.importUser and
//     DirectoryGroups.importGroup read.
//   - EventSync: the Events API accepts its ten dsync.* names in one filter.
//   - ScimTokenCheck (D-119, D-120): GET {scim_url}/Users?count=1 answers 200 with the IdP's token and
//     401 with another.
//   - ScimIdMapping (D-121): /Users and /Groups paged with 1-based startIndex, records whose
//     externalId is the REST idp_id (else userName or email), the REST group's idp_id the SCIM
//     group's externalId else its displayName.
// The generic directory gets two users and a group through its SCIM endpoint for the run (deleted
// after); the Okta and Entra ID directories are only read. Needs WORKOS_API_KEY (.env) and
// local/workos-scim-*.{dir,token}; skips without them. Exits 1 when a check fails.
//   node stack/scripts/workos-live/check-dsync-migration-reads.mjs
// Writes .dev/captures/dsync/workos-migration-reads.json (keys, statuses and results; no ids).
import fs from 'node:fs';
import path from 'node:path';
import { root, BASE, requireKey, get, tag, sleep } from './lib.mjs';

requireKey();

const DIRS = [
  ['generic', 'workos-scim-test'],
  ['okta', 'workos-scim-okta'],
  ['entra', 'workos-scim-entra'],
]
  .map(([label, f]) => {
    const dir = path.join(root, `local/${f}.dir`);
    const tok = path.join(root, `local/${f}.token`);
    if (!fs.existsSync(dir) || !fs.existsSync(tok)) return null;
    const [id, scimUrl] = fs.readFileSync(dir, 'utf8').trim().split(/\s+/);
    return { label, id, scimUrl: scimUrl.replace(/\/+$/, ''), token: fs.readFileSync(tok, 'utf8').trim() };
  })
  .filter(Boolean);
if (!DIRS.length) {
  console.log('No WorkOS test directories (local/workos-scim-*.dir): skipping.');
  process.exit(0);
}

// what the import entry points read (Directories.importDirectory, DirectoryUsers.importUser,
// DirectoryGroups.importGroup); `member_ids` is the importer's own, from ?group=
const DIRECTORY_FIELDS = ['id', 'organization_id', 'external_key', 'name', 'type', 'state', 'created_at', 'updated_at'];
const USER_FIELDS = ['id', 'directory_id', 'idp_id', 'email', 'first_name', 'last_name', 'state', 'roles', 'custom_attributes', 'created_at', 'updated_at'];
const GROUP_FIELDS = ['id', 'directory_id', 'idp_id', 'name', 'created_at', 'updated_at'];
const DSYNC_EVENTS = [
  'dsync.activated', 'dsync.deleted', 'dsync.user.created', 'dsync.user.updated', 'dsync.user.deleted',
  'dsync.group.created', 'dsync.group.updated', 'dsync.group.deleted', 'dsync.group.user_added', 'dsync.group.user_removed',
];

const results = [];
let failed = 0;
function check(scope, what, ok, detail) {
  results.push({ scope, check: what, ok: !!ok, ...(detail === undefined ? {} : { detail }) });
  if (!ok) failed++;
  console.log(`${ok ? 'ok  ' : 'FAIL'} [${scope}] ${what}${detail === undefined || ok ? '' : ' ' + JSON.stringify(detail)}`);
}
const missing = (o, fields) => fields.filter((f) => !(f in (o || {})));

async function scim(d, method, p, body, bearer = d.token) {
  const res = await fetch(d.scimUrl + p, {
    method,
    headers: { Authorization: `Bearer ${bearer}`, ...(body === undefined ? {} : { 'Content-Type': 'application/scim+json' }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json;
  try { json = JSON.parse(text); } catch { json = text; }
  return { status: res.status, body: json };
}

// every page of a REST list as the importer reads it (order=asc, `after` from list_metadata)
async function all(p, limit = 100) {
  const out = [];
  let after;
  for (let i = 0; i < 50; i++) {
    const sep = p.includes('?') ? '&' : '?';
    const r = await get(`${p}${sep}order=asc&limit=${limit}${after ? `&after=${after}` : ''}`);
    if (r.status !== 200) return { status: r.status, data: out };
    out.push(...r.body.data);
    after = r.body.list_metadata?.after;
    if (!after) break;
  }
  return { status: 200, data: out };
}

// every SCIM page as ScimIdMapping reads it (1-based startIndex, count 100)
async function scimAll(d, kind) {
  const out = [];
  for (let start = 1; start < 10_000; start += 100) {
    const r = await scim(d, 'GET', `/${kind}?startIndex=${start}&count=100`);
    if (r.status !== 200) return { status: r.status, data: out };
    out.push(...(r.body.Resources || []));
    if (!(r.body.Resources || []).length || out.length >= r.body.totalResults) break;
  }
  return { status: 200, data: out };
}

const shapes = {}; // keys seen, for the capture
const t = tag();
const seeded = { users: [], groups: [] };
const generic = DIRS.find((d) => d.label === 'generic');

try {
  // seed the generic directory so its lists are not empty: two users (one in a group with an
  // externalId) and the group
  if (generic) {
    for (const n of ['a', 'b']) {
      const r = await scim(generic, 'POST', '/Users', {
        schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'],
        externalId: `mr-${n}-${t}`,
        userName: `dsync-mr-${n}-${t}@example.com`,
        name: { givenName: 'Reads', familyName: `${n}-${t}` },
        emails: [{ value: `dsync-mr-${n}-${t}@example.com`, primary: true, type: 'work' }],
        active: true,
      });
      check('generic', `seed: SCIM create of user ${n}`, r.status === 201, { status: r.status });
      if (r.status === 201) seeded.users.push(r.body.id);
    }
    const g = await scim(generic, 'POST', '/Groups', {
      schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
      externalId: `mr-g-${t}`,
      displayName: `Migration reads ${t}`,
      members: seeded.users.slice(0, 1).map((value) => ({ value })),
    });
    check('generic', 'seed: SCIM create of a group with one member', g.status === 201, { status: g.status });
    if (g.status === 201) seeded.groups.push(g.body.id);
    await sleep(3000); // WorkOS's REST lists lag its SCIM writes by seconds
  }

  // the `directories` step
  const dirs = await all('/directories', 10);
  check('directories', 'GET /directories?order=asc pages to the end', dirs.status === 200, { status: dirs.status });
  const paged = await get('/directories?order=asc&limit=1');
  check('directories', 'a one-item page names the next with list_metadata.after',
    paged.status === 200 && (dirs.data.length < 2 || typeof paged.body.list_metadata?.after === 'string'),
    { status: paged.status, after: typeof paged.body?.list_metadata?.after });

  // the Events API filter EventSync sends
  const ev = await get(`/events?events=${DSYNC_EVENTS.join(',')}&limit=1`);
  check('events', 'the Events API takes the ten dsync.* names in one filter', ev.status === 200, { status: ev.status, body: ev.status === 200 ? undefined : ev.body });

  for (const d of DIRS) {
    const s = d.label;
    const listed = dirs.data.find((x) => x.id === d.id);
    check(s, 'the directory is in the list', !!listed);
    if (!listed) continue;
    shapes.directory ??= Object.keys(listed);
    check(s, 'the list carries every field importDirectory reads', missing(listed, DIRECTORY_FIELDS).length === 0, missing(listed, DIRECTORY_FIELDS));
    check(s, 'the SCIM URL derived from external_key is the IdP\'s', `${BASE}/scim/v2.0/${listed.external_key}` === d.scimUrl,
      { derived_ends_with: listed.external_key === d.scimUrl.split('/').pop() });
    const one = await get(`/directories/${d.id}`);
    check(s, 'GET /directories/{id} (EventSync\'s re-read) has the same fields',
      one.status === 200 && missing(one.body, DIRECTORY_FIELDS).length === 0, { status: one.status });

    // the token check
    const ok = await scim(d, 'GET', '/Users?count=1');
    check(s, 'token check: GET /Users?count=1 with the IdP\'s token is 200', ok.status === 200, { status: ok.status });
    const wrong = await scim(d, 'GET', '/Users?count=1', undefined, 'se_' + 'NotTheTokenTheIdPHolds' + t);
    check(s, 'token check: another token is 401', wrong.status === 401, { status: wrong.status });

    // the `directory_users` and `directory_groups` steps
    const users = await all(`/directories/${d.id}/users`);
    const groups = await all(`/directories/${d.id}/groups`);
    check(s, 'GET /directories/{id}/users?order=asc pages to the end', users.status === 200, { status: users.status });
    check(s, 'GET /directories/{id}/groups?order=asc pages to the end', groups.status === 200, { status: groups.status });
    if (users.data.length > 1) {
      const p1 = await get(`/directories/${d.id}/users?order=asc&limit=1`);
      const p2 = p1.body?.list_metadata?.after && (await get(`/directories/${d.id}/users?order=asc&limit=1&after=${p1.body.list_metadata.after}`));
      check(s, 'users: `after` names the next page, oldest first',
        p2?.status === 200 && p2.body.data[0]?.id === users.data[1].id, { first: p1.status, second: p2?.status });
    }
    for (const u of users.data) {
      shapes.directory_user ??= Object.keys(u);
      const m = missing(u, USER_FIELDS);
      if (m.length) check(s, 'a directory user carries every field importUser reads', false, m);
    }
    for (const g of groups.data) {
      shapes.directory_group ??= Object.keys(g);
      const m = missing(g, GROUP_FIELDS);
      if (m.length) check(s, 'a directory group carries every field importGroup reads', false, m);
    }
    check(s, `${users.data.length} users and ${groups.data.length} groups read with their fields`, true);
    if (users.data[0]) {
      const r = await get(`/directories/${d.id}/users/${users.data[0].id}`);
      check(s, 'GET /directories/{id}/users/{uid} (EventSync\'s re-read)', r.status === 200 && missing(r.body, USER_FIELDS).length === 0, { status: r.status });
    }
    for (const g of groups.data.slice(0, 5)) {
      const r = await get(`/directories/${d.id}/groups/${g.id}`);
      const mem = await all(`/directories/${d.id}/users?group=${g.id}`);
      check(s, `group ${groups.data.indexOf(g) + 1}: GET …/groups/{gid} and its members by ?group=`,
        r.status === 200 && missing(r.body, GROUP_FIELDS).length === 0 && mem.status === 200 && mem.data.every((x) => users.data.some((u) => u.id === x.id)),
        { status: r.status, members: mem.status });
    }

    // the SCIM id mapping
    const su = await scimAll(d, 'Users');
    const sg = await scimAll(d, 'Groups');
    check(s, 'SCIM /Users and /Groups page with startIndex and count', su.status === 200 && sg.status === 200, { users: su.status, groups: sg.status });
    check(s, 'SCIM ids are scim_user_… and scim_group_…',
      su.data.every((x) => x.id?.startsWith('scim_user_')) && sg.data.every((x) => x.id?.startsWith('scim_group_')));
    const lower = (v) => (typeof v === 'string' ? v.toLowerCase() : null);
    const unmatched = users.data.filter((u) => {
      const byExt = u.idp_id ? su.data.filter((x) => x.externalId === u.idp_id) : [];
      if (byExt.length === 1) return false;
      const e = lower(u.email);
      return su.data.filter((x) => lower(x.userName) === e || (x.emails || []).some((m) => lower(m.value) === e)).length !== 1;
    });
    check(s, 'every directory user has one SCIM record by externalId = idp_id, else userName or email',
      unmatched.length === 0, { unmatched: unmatched.length, of: users.data.length });
    const gUnmatched = groups.data.filter((g) => sg.data.filter((x) => (x.externalId ?? x.displayName) === g.idp_id || (!x.externalId && x.displayName === g.name)).length !== 1);
    check(s, 'every group has one SCIM record by externalId (else displayName) = idp_id',
      gUnmatched.length === 0, { unmatched: gUnmatched.length, of: groups.data.length });
    if (su.data[0]) {
      const r = await scim(d, 'GET', `/Users/${su.data[0].id}`);
      check(s, 'SCIM GET /Users/{id} (the lazy path)', r.status === 200 && r.body.id === su.data[0].id, { status: r.status });
    }
    const unknown = await scim(d, 'GET', '/Users/scim_user_01AAAAAAAAAAAAAAAAAAAAAAAA');
    check(s, 'SCIM GET of an unknown user is 404', unknown.status === 404, { status: unknown.status });
  }
} finally {
  if (generic) {
    for (const id of seeded.groups) console.log('cleanup group', (await scim(generic, 'DELETE', `/Groups/${id}`)).status);
    for (const id of seeded.users) console.log('cleanup user', (await scim(generic, 'DELETE', `/Users/${id}`)).status);
  }
}

const out = path.join(root, '.dev/captures/dsync/workos-migration-reads.json');
fs.writeFileSync(out, JSON.stringify({
  source: `WorkOS's generic, Okta and Entra ID test directories, ${new Date().toISOString().slice(0, 10)}, check-dsync-migration-reads.mjs. The generic directory got two users and a group for the run. Keys are the first object of each kind seen.`,
  keys: shapes,
  results,
}, null, 2) + '\n');
console.log('wrote', path.relative(root, out));
console.log(`${results.length - failed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);
