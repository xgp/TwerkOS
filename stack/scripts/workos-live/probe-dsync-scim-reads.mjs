// Live probe (Directory Sync plan §7.3, P7.3c): the reads TwerkOS's SCIM id mapping makes on a
// migrated directory's WorkOS SCIM URL with the IdP's token. Makes three users and two groups in the
// generic test directory (local/workos-scim-test.*) through its SCIM endpoint, then reads /Users and
// /Groups in pages (1-based startIndex, count), with count 0 and above 100, /Users/{id} and
// /Groups/{id}, an unknown id, and the REST API's view of the same users, and deletes what it made.
// Reads only, besides its own users and groups. No WORKOS_API_KEY is needed for the SCIM part; the
// REST comparison is skipped without one.
//   node stack/scripts/workos-live/probe-dsync-scim-reads.mjs
// Writes .dev/captures/dsync/workos-scim-reads.json, with every id replaced by a placeholder.
import fs from 'node:fs';
import path from 'node:path';
import { root, KEY, redact, get, tag, sleep } from './lib.mjs';

const dirFile = path.join(root, 'local/workos-scim-test.dir');
const tokenFile = path.join(root, 'local/workos-scim-test.token');
if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) {
  console.log('No generic test directory (local/workos-scim-test.*): skipping.');
  process.exit(0);
}
const [directoryId, scimUrl] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
const token = fs.readFileSync(tokenFile, 'utf8').trim();
const externalKey = scimUrl.replace(/\/+$/, '').split('/').pop();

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

const names = new Map();
function scrub(v) {
  let s = JSON.stringify(redact(v));
  s = s.split(token).join('<redacted>').split(externalKey).join('{external_key}').split(directoryId).join('directory_<dir>');
  s = s.replace(/(directory_user|directory_group|directory|org|scim_user|scim_group)_[0-9A-Za-z]{26}/g, (m, k) => {
    if (!names.has(m)) names.set(m, `${k}_<${[...names.keys()].filter((x) => x.startsWith(k + '_')).length + 1}>`);
    return names.get(m);
  });
  return JSON.parse(s);
}

const t = tag();
const rec = {};
const scimUsers = [];
const scimGroups = [];
// a page as the mapping reads it: its keys, counts and ids; resources in full only when asked
const page = async (label, p, full = false) => {
  const r = await scim('GET', p);
  const b = r.body;
  rec[label] = {
    request: 'GET ' + p,
    status: r.status,
    ...(r.status === 200 && Array.isArray(b?.Resources) && !full
      ? {
          keys: Object.keys(b),
          totalResults: b.totalResults,
          startIndex: b.startIndex,
          itemsPerPage: b.itemsPerPage,
          ids: b.Resources.map((x) => x.id),
        }
      : { body: b }),
  };
  console.log(label, r.status, Array.isArray(b?.Resources) ? b.Resources.length : '');
  return r;
};

try {
  for (const n of ['a', 'b', 'c']) {
    const r = await scim('POST', '/Users', {
      schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'],
      externalId: `sr-${n}-${t}`,
      userName: `dsync-sr-${n}-${t}@example.com`,
      name: { givenName: 'Reads', familyName: `${n}-${t}` },
      emails: [{ value: `dsync-sr-${n}-${t}@example.com`, primary: true, type: 'work' }],
      title: n === 'a' ? 'Engineer' : undefined,
      active: true,
    });
    console.log('create user', n, r.status);
    if (r.status === 201) scimUsers.push(r.body.id);
  }
  for (const [n, ext] of [['One', `sr-g1-${t}`], ['Two', undefined]]) {
    const r = await scim('POST', '/Groups', {
      schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
      ...(ext ? { externalId: ext } : {}),
      displayName: `Reads ${n} ${t}`,
      members: n === 'One' ? scimUsers.slice(0, 2).map((value) => ({ value })) : [{ value: scimUsers[1] }],
    });
    console.log('create group', n, r.status);
    if (r.status === 201) scimGroups.push(r.body.id);
  }
  await sleep(2000);

  const all = await page('users_count_100', '/Users?startIndex=1&count=100', true);
  if (Array.isArray(all.body?.Resources)) {
    rec.users_count_100.body.Resources = all.body.Resources.filter((u) => scimUsers.includes(u.id));
    rec.users_count_100.note = 'Resources: only this probe\'s users; totalResults is the directory\'s';
  }
  await page('users_default', '/Users');
  await page('users_start_1_count_2', '/Users?startIndex=1&count=2');
  await page('users_start_3_count_2', '/Users?startIndex=3&count=2');
  await page('users_start_0_count_2', '/Users?startIndex=0&count=2');
  await page('users_count_0', '/Users?count=0');
  await page('users_count_1000', '/Users?startIndex=1&count=1000');
  await page('users_start_past_end', '/Users?startIndex=100000&count=10');
  await page('user_get', `/Users/${scimUsers[0]}`, true);
  await page('user_get_unknown', '/Users/scim_user_01AAAAAAAAAAAAAAAAAAAAAAAA', true);

  const gall = await page('groups_count_100', '/Groups?startIndex=1&count=100', true);
  if (Array.isArray(gall.body?.Resources)) {
    rec.groups_count_100.body.Resources = gall.body.Resources.filter((g) => scimGroups.includes(g.id));
    rec.groups_count_100.note = 'Resources: only this probe\'s groups; totalResults is the directory\'s';
  }
  await page('groups_start_1_count_1', '/Groups?startIndex=1&count=1');
  await page('groups_start_2_count_1', '/Groups?startIndex=2&count=1');
  await page('groups_excluded_members', '/Groups?startIndex=1&count=100&excludedAttributes=members');
  await page('group_get', `/Groups/${scimGroups[0]}`, true);
  await page('group_get_unknown', '/Groups/scim_group_01AAAAAAAAAAAAAAAAAAAAAAAA', true);

  if (KEY) {
    // the REST API's view of the same users: idp_id and email are what the mapping matches on
    const r = await get(`/directories/${directoryId}/users?order=asc&limit=100`);
    rec.rest_users = {
      request: 'GET /directories/{id}/users?order=asc&limit=100',
      status: r.status,
      mine: (r.body?.data || [])
        .filter((u) => u.email?.includes(`-${t}@`))
        .map((u) => ({ id: u.id, idp_id: u.idp_id, email: u.email, username: u.username })),
    };
    const g = await get(`/directories/${directoryId}/groups?order=asc&limit=100`);
    rec.rest_groups = {
      request: 'GET /directories/{id}/groups?order=asc&limit=100',
      status: g.status,
      mine: (g.body?.data || []).filter((x) => x.name?.endsWith(t)).map((x) => ({ id: x.id, idp_id: x.idp_id, name: x.name })),
    };
  }
} finally {
  for (const id of scimGroups) console.log('cleanup group', (await scim('DELETE', `/Groups/${id}`)).status);
  for (const id of scimUsers) console.log('cleanup user', (await scim('DELETE', `/Users/${id}`)).status);
}

const out = path.join(root, '.dev/captures/dsync/workos-scim-reads.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic SCIM directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-scim-reads.mjs. Users a, b, c; group One (externalId, members a and b), group Two (no externalId, member b). The directory may hold other users and groups, so page ids are the directory's.`,
      ...rec,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
