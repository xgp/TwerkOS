// Directory Sync (P3.2): what WorkOS's SCIM endpoint does with groups: create with and without
// externalId, a duplicate displayName, a duplicate externalId, filters, paging, attribute selection,
// PATCH (members one at a time, an unknown member, pathless rename, rename onto another group's
// name), PUT, DELETE, and a member the IdP deactivates. Runs against the generic test directory
// (local/workos-scim-test.{dir,token}); skips without the API key or the directory files. Writes
// .dev/captures/dsync/workos-groups.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-groups.mjs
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
  return { status: res.status, location: res.headers.get('location'), body: json };
}

const steps = [];
async function step(name, fn) {
  const r = await fn();
  steps.push({ step: name, ...r });
  console.log(name, '→', r.status);
  return r;
}

const t = tag();
const user = (email, ext) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'],
  userName: email,
  externalId: ext,
  name: { givenName: 'Probe', familyName: t },
  emails: [{ primary: true, type: 'work', value: email }],
  active: true,
});
const group = (displayName, externalId, members) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:Group'],
  ...(externalId === undefined ? {} : { externalId }),
  displayName,
  members: members.map((value) => ({ value })),
});
const patch = (...Operations) => ({
  schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
  Operations,
});
const nameA = `Probe Eng ${t}`;
const nameB = `Probe Ops ${t}`;
const nameC = `Probe Okta ${t}`;
const restGroups = async () => {
  const r = await get(`/directory_groups?directory=${directoryId}&limit=100`);
  const mine = (r.body.data || []).filter((g) => (g.name || '').includes(t) || (g.idp_id || '').includes(t));
  return { status: r.status, body: mine };
};
const users = [];
const groups = [];

try {
  const a = await step('POST user A', () => scim('POST', '/Users', user(`dsync-grp-a-${t}@example.com`, `grp-a-${t}`)));
  users.push(a.body.id);
  const b = await step('POST user B', () => scim('POST', '/Users', user(`dsync-grp-b-${t}@example.com`, `grp-b-${t}`)));
  users.push(b.body.id);
  const [aId, bId] = users;

  const g1 = await step('POST group 1 with member A', () => scim('POST', '/Groups', group(nameA, `grp-ext-${t}`, [aId])));
  groups.push(g1.body.id);
  const g1Id = g1.body.id;
  const dupName = await step('POST group with group 1\'s displayName', () =>
    scim('POST', '/Groups', group(nameA, `grp-ext-other-${t}`, [])));
  if (dupName.body && dupName.body.id) groups.push(dupName.body.id);
  const dupExt = await step('POST group with group 1\'s externalId', () =>
    scim('POST', '/Groups', group(nameB, `grp-ext-${t}`, [])));
  if (dupExt.body && dupExt.body.id) groups.push(dupExt.body.id);
  const okta = await step('POST group without externalId (Okta)', () => scim('POST', '/Groups', group(nameC, undefined, [])));
  if (okta.body && okta.body.id) groups.push(okta.body.id);
  const unknown = await step('POST group with an unknown member', () =>
    scim('POST', '/Groups', group(`Probe Unknown ${t}`, `grp-unk-${t}`, ['scim_user_01AAAAAAAAAAAAAAAAAAAAAAAA'])));
  if (unknown.body && unknown.body.id) groups.push(unknown.body.id);

  await step('GET group 1', () => scim('GET', `/Groups/${g1Id}`));
  await step('GET group 1 excludedAttributes=members', () => scim('GET', `/Groups/${g1Id}?excludedAttributes=members`));
  await step('GET group 1 attributes=displayName', () => scim('GET', `/Groups/${g1Id}?attributes=displayName`));
  await step('GET unknown group', () => scim('GET', '/Groups/scim_group_01AAAAAAAAAAAAAAAAAAAAAAAA'));
  await step('filter displayName eq', () =>
    scim('GET', `/Groups?filter=${encodeURIComponent(`displayName eq "${nameA}"`)}`));
  await step('filter displayName eq, other case', () =>
    scim('GET', `/Groups?filter=${encodeURIComponent(`displayName eq "${nameA.toUpperCase()}"`)}`));
  await step('filter externalId eq', () =>
    scim('GET', `/Groups?filter=${encodeURIComponent(`externalId eq "grp-ext-${t}"`)}`));
  await step('filter displayName eq, no match', () =>
    scim('GET', `/Groups?filter=${encodeURIComponent(`displayName eq "nothing-${t}"`)}`));
  await step('list startIndex=1 count=1', () => scim('GET', '/Groups?startIndex=1&count=1'));

  await step('PATCH add member B', () => scim('PATCH', `/Groups/${g1Id}`, patch({ op: 'Add', path: 'members', value: [{ value: bId }] })));
  await step('PATCH add an unknown member', () =>
    scim('PATCH', `/Groups/${g1Id}`, patch({ op: 'add', path: 'members', value: [{ value: 'scim_user_01AAAAAAAAAAAAAAAAAAAAAAAA' }] })));
  await step('GET group 1 after the adds', () => scim('GET', `/Groups/${g1Id}`));
  await step('PATCH remove member A by filter', () =>
    scim('PATCH', `/Groups/${g1Id}`, patch({ op: 'remove', path: `members[value eq "${aId}"]` })));
  await step('PATCH remove a member not in the group', () =>
    scim('PATCH', `/Groups/${g1Id}`, patch({ op: 'remove', path: `members[value eq "${aId}"]` })));
  await step('PATCH pathless rename (Okta)', () =>
    scim('PATCH', `/Groups/${g1Id}`, patch({ op: 'replace', value: { id: g1Id, displayName: `${nameA} renamed` } })));
  if (okta.body && okta.body.id) {
    await step('PATCH rename onto group 1\'s name', () =>
      scim('PATCH', `/Groups/${okta.body.id}`, patch({ op: 'replace', path: 'displayName', value: `${nameA} renamed` })));
  }
  await step('PATCH with attributes=displayName', () =>
    scim('PATCH', `/Groups/${g1Id}?attributes=displayName`, patch({ op: 'add', path: 'members', value: [{ value: aId }] })));
  await step('PUT group 1 with member B only', () =>
    scim('PUT', `/Groups/${g1Id}`, group(`${nameA} put`, `grp-ext-${t}`, [bId])));
  await step('GET group 1 after PUT', () => scim('GET', `/Groups/${g1Id}`));

  await step('PATCH user B active false', () =>
    scim('PATCH', `/Users/${bId}`, patch({ op: 'replace', value: { active: false } })));
  await sleep(1500);
  await step('GET group 1 after B deactivated', () => scim('GET', `/Groups/${g1Id}`));
  await step('REST groups', restGroups);

  await step('DELETE group 1', () => scim('DELETE', `/Groups/${g1Id}`));
  await step('GET group 1 after DELETE', () => scim('GET', `/Groups/${g1Id}`));
  await step('DELETE group 1 again', () => scim('DELETE', `/Groups/${g1Id}`));
} finally {
  for (const id of [...new Set(groups)]) {
    const r = await scim('DELETE', `/Groups/${id}`);
    console.log('cleanup group', r.status);
  }
  for (const id of [...new Set(users)]) {
    const r = await scim('DELETE', `/Users/${id}`);
    console.log('cleanup user', r.status);
  }
}

const out = path.join(root, '.dev/captures/dsync/workos-groups.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic SCIM directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-groups.mjs. REST list filtered to the probe's groups.`,
      steps,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
