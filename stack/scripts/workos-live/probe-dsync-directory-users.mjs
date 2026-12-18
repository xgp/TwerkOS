// Live probe (Directory Sync plan §6, P4.2): what WorkOS's directory user and group routes answer,
// current (/directories/{id}/users|groups) and deprecated (/directory_users, /directory_groups).
// Makes three users and two groups in the generic test directory (local/workos-scim-test.*) through
// its SCIM endpoint, reads the REST routes with each filter, paging and the 404s and 422s, then
// deactivates one user to see which routes still show it, and deletes everything it made.
//   node stack/scripts/workos-live/probe-dsync-directory-users.mjs
// Writes .dev/captures/dsync/workos-directory-users.json, with every id replaced by a placeholder.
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
  s = s.split(token).join('<redacted>').split(externalKey).join('{external_key}');
  s = s.replace(/(directory_user|directory_group|directory|org|scim_user|scim_group)_[0-9A-Za-z]{26}/g, (m, k) => {
    if (!names.has(m)) names.set(m, `${k}_<${[...names.keys()].filter((x) => x.startsWith(k + '_')).length + 1}>`);
    return names.get(m);
  });
  return JSON.parse(s);
}

const t = tag();
const rec = {};
const show = async (label, q, full = false) => {
  const r = await get(q);
  rec[label] = {
    request: 'GET ' + q,
    status: r.status,
    ...(r.status === 200 && Array.isArray(r.body?.data) && !full
      ? { keys: Object.keys(r.body), ids: r.body.data.map((d) => d.id), list_metadata: r.body.list_metadata }
      : { body: r.body }),
  };
  console.log(label, r.status);
  return r;
};

const user = (email, ext, given) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'],
  userName: email,
  externalId: ext,
  name: { givenName: given, familyName: t },
  emails: [{ primary: true, type: 'work', value: email }],
  active: true,
});
const group = (displayName, externalId, members) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
  externalId,
  displayName,
  members: members.map((value) => ({ value })),
});
const patch = (...Operations) => ({ schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'], Operations });

const scimUsers = [];
const scimGroups = [];
try {
  for (const n of ['a', 'b', 'c']) {
    const r = await scim('POST', '/Users', user(`dsync-du-${n}-${t}@example.com`, `du-${n}-${t}`, n.toUpperCase()));
    if (r.status !== 201) throw new Error('user create ' + r.status + ' ' + JSON.stringify(r.body));
    scimUsers.push(r.body.id);
    await sleep(1100); // distinct creation seconds
  }
  const [sa, sb, sc] = scimUsers;
  const g1 = await scim('POST', '/Groups', group(`Probe DU One ${t}`, `du-g1-${t}`, [sa, sb]));
  scimGroups.push(g1.body.id);
  await sleep(1100);
  const g2 = await scim('POST', '/Groups', group(`Probe DU Two ${t}`, `du-g2-${t}`, [sb]));
  scimGroups.push(g2.body.id);
  await sleep(3000);

  const D = directoryId;
  const all = await show('users_all_asc', `/directories/${D}/users?order=asc&limit=100`, true);
  const mine = all.body.data.filter((u) => u.email?.endsWith(`${t}@example.com`));
  const [ua, ub, uc] = ['a', 'b', 'c'].map((n) => mine.find((u) => u.email.startsWith(`dsync-du-${n}-`)));
  rec.users_all_asc.body.data = mine; // only this probe's users
  const groupsAll = await show('groups_all_asc', `/directories/${D}/groups?order=asc&limit=100`, true);
  const gmine = groupsAll.body.data.filter((g) => g.name?.endsWith(t));
  rec.groups_all_asc.body.data = gmine;
  const [gOne, gTwo] = [gmine.find((g) => g.name.includes('One')), gmine.find((g) => g.name.includes('Two'))];

  // users: paging (only meaningful when this probe's users are the directory's newest)
  await show('users_default', `/directories/${D}/users`);
  await show('users_desc_limit_1', `/directories/${D}/users?limit=1`);
  await show('users_asc_limit_1', `/directories/${D}/users?order=asc&limit=1`);
  await show('users_desc_after_b', `/directories/${D}/users?limit=10&after=${ub.id}`);
  await show('users_desc_before_b', `/directories/${D}/users?limit=10&before=${ub.id}`);
  await show('users_asc_after_b', `/directories/${D}/users?order=asc&limit=10&after=${ub.id}`);
  await show('users_asc_before_b', `/directories/${D}/users?order=asc&limit=10&before=${ub.id}`);
  await show('users_normal_after_b', `/directories/${D}/users?order=normal&limit=10&after=${ub.id}`);
  await show('users_normal_before_b', `/directories/${D}/users?order=normal&limit=10&before=${ub.id}`);
  await show('users_after_unknown', `/directories/${D}/users?after=directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA`);
  await show('users_limit_0', `/directories/${D}/users?limit=0`);
  await show('users_limit_101', `/directories/${D}/users?limit=101`);
  await show('users_both_cursors', `/directories/${D}/users?after=x&before=y`);
  // users: filters
  await show('users_group', `/directories/${D}/users?group=${gOne.id}`);
  await show('users_group_unknown', `/directories/${D}/users?group=directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA`);
  await show('users_idp_id', `/directories/${D}/users?idp_id=du-b-${t}`);
  await show('users_email', `/directories/${D}/users?email=dsync-du-c-${t}@example.com`);
  await show('users_email_upper', `/directories/${D}/users?email=DSYNC-DU-C-${t}@EXAMPLE.COM`);
  await show('users_unknown_directory', `/directories/directory_01AAAAAAAAAAAAAAAAAAAAAAAA/users`);
  // users: get
  await show('user_get', `/directories/${D}/users/${ua.id}`, true);
  await show('user_get_unknown', `/directories/${D}/users/directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA`, true);
  await show('user_get_wrong_directory', `/directories/directory_01AAAAAAAAAAAAAAAAAAAAAAAA/users/${ua.id}`, true);

  // groups
  await show('groups_default', `/directories/${D}/groups`);
  await show('groups_desc_limit_1', `/directories/${D}/groups?limit=1`);
  await show('groups_desc_after_two', `/directories/${D}/groups?limit=10&after=${gTwo.id}`);
  await show('groups_desc_before_one', `/directories/${D}/groups?limit=10&before=${gOne.id}`);
  await show('groups_asc_after_one', `/directories/${D}/groups?order=asc&limit=10&after=${gOne.id}`);
  await show('groups_user', `/directories/${D}/groups?user=${ub.id}`);
  await show('groups_user_unknown', `/directories/${D}/groups?user=directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA`);
  await show('group_get', `/directories/${D}/groups/${gOne.id}`, true);
  await show('group_get_unknown', `/directories/${D}/groups/directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA`, true);
  await show('groups_unknown_directory', `/directories/directory_01AAAAAAAAAAAAAAAAAAAAAAAA/groups`);

  // deprecated routes
  await show('dep_users_directory', `/directory_users?directory=${D}&limit=3`, true);
  await show('dep_users_group', `/directory_users?group=${gOne.id}`);
  await show('dep_users_none', `/directory_users`, true);
  await show('dep_users_idp_id_alone', `/directory_users?idp_id=du-b-${t}`, true);
  await show('dep_users_email_alone', `/directory_users?email=dsync-du-c-${t}@example.com`, true);
  await show('dep_users_idp_id', `/directory_users?directory=${D}&idp_id=du-b-${t}`);
  await show('dep_users_directory_and_group', `/directory_users?directory=${D}&group=${gTwo.id}`);
  await show('dep_users_unknown_directory', `/directory_users?directory=directory_01AAAAAAAAAAAAAAAAAAAAAAAA`, true);
  await show('dep_user_get', `/directory_users/${ub.id}`, true);
  await show('dep_user_get_unknown', `/directory_users/directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA`, true);
  await show('dep_groups_directory', `/directory_groups?directory=${D}`);
  await show('dep_groups_user', `/directory_groups?user=${ub.id}`);
  await show('dep_groups_none', `/directory_groups`, true);
  await show('dep_group_get', `/directory_groups/${gOne.id}`, true);
  await show('dep_group_get_unknown', `/directory_groups/directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA`, true);

  // a deactivated user (the environment's default: deleted)
  await scim('PATCH', `/Users/${sc}`, patch({ op: 'replace', value: { active: false } }));
  await sleep(3000);
  await show('after_deactivate_users', `/directories/${D}/users?order=asc&limit=100`);
  await show('after_deactivate_get', `/directories/${D}/users/${uc.id}`, true);
  await show('after_deactivate_dep_get', `/directory_users/${uc.id}`, true);
  await show('after_deactivate_email', `/directories/${D}/users?email=dsync-du-c-${t}@example.com`);
} finally {
  for (const id of scimGroups) console.log('cleanup group', (await scim('DELETE', `/Groups/${id}`)).status);
  for (const id of scimUsers) console.log('cleanup user', (await scim('DELETE', `/Users/${id}`)).status);
}

const out = path.join(root, '.dev/captures/dsync/workos-directory-users.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic SCIM directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-directory-users.mjs. Users a, b, c made a second apart; group One has a and b, group Two has b. "ids" lists are whole pages of the directory (the directory may hold other users).`,
      ...rec,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
