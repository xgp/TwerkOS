// Directory Sync (P6.2b): what WorkOS does when a SCIM create names an address that User Management
// already knows: a user who signed up (made through the User Management API), and the same person
// provisioned by two directories of different organizations. Reads the User Management users and
// organization memberships for each address after the write, and after a deactivation and a DELETE.
// Sent to the generic and the Okta test directories (local/workos-scim-{test,okta}.{dir,token});
// skips without the API key or the directory files. Every directory user and User Management user it
// makes (only addresses carrying the run's tag) is deleted at the end. Writes
// .dev/captures/dsync/workos-existing-users.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-existing-users.mjs
import fs from 'node:fs';
import path from 'node:path';
import { root, requireKey, redact, get, post, del, tag, sleep } from './lib.mjs';

requireKey();
function dir(name) {
  const dirFile = path.join(root, `local/workos-scim-${name}.dir`);
  const tokenFile = path.join(root, `local/workos-scim-${name}.token`);
  if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) {
    console.log(`No ${name} test directory (local/workos-scim-${name}.*): skipping.`);
    process.exit(0);
  }
  const [id, url] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
  return { name, id, url: url.replace(/\/+$/, ''), token: fs.readFileSync(tokenFile, 'utf8').trim() };
}
const A = dir('test');
const B = dir('okta');
const secrets = [A, B].flatMap((d) => [d.token, d.url.split('/').pop()]);

function scrub(v) {
  let s = JSON.stringify(redact(v));
  for (const x of secrets) s = s.split(x).join('<redacted>');
  s = s.replace(/directory_[0-9A-Z]{26}/g, 'directory_<redacted>');
  s = s.replace(/(org|user|om|directory_user|directory_group)_[0-9A-Z]{26}/g, '$1_<redacted>');
  return JSON.parse(s);
}

async function scim(d, method, p, body) {
  const res = await fetch(d.url + p, {
    method,
    headers: {
      Authorization: `Bearer ${d.token}`,
      ...(body === undefined ? {} : { 'Content-Type': 'application/scim+json' }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json;
  try { json = JSON.parse(text); } catch { json = text.length > 300 ? text.slice(0, 300) + '…' : text; }
  return { status: res.status, body: json };
}

const t = tag();
const USER = 'urn:ietf:params:scim:schemas:core:2.0:User';
const PATCH = 'urn:ietf:params:scim:api:messages:2.0:PatchOp';
const made = []; // [dir, scim id]
const steps = [];
const orgOf = {};
// org ids are shown as A/B/other so the capture says which organization without naming it
const orgLabel = (o) => (o == null ? null : o === orgOf.test ? 'org of test directory' : o === orgOf.okta ? 'org of okta directory' : 'other org');

function record(name, r, keep) {
  steps.push({ step: name, status: r.status, body: keep ? keep(r.body) : r.body });
  console.log(name, '→', r.status, JSON.stringify(keep ? keep(r.body) : r.body).slice(0, 300));
}
const user = (n, email) => ({
  schemas: [USER],
  userName: email,
  externalId: `ex-${n}-${t}`,
  name: { givenName: 'Ex', familyName: n },
  emails: [{ primary: true, type: 'work', value: email }],
  active: true,
});
async function create(d, n, email) {
  const body = user(n, email);
  // an Okta directory takes only Okta user IDs as externalId (WorkOS's 400 otherwise)
  // (`00u` and 17 more characters, as Okta's ids are: a 13-character one was refused)
  if (d.name === 'okta') body.externalId = `00u${t}${n}xxxxxxxxxxxxxxxx`.slice(0, 20);
  const r = await scim(d, 'POST', '/Users', body);
  if (r.status === 201 && r.body?.id) made.push([d, r.body.id]);
  record(`SCIM POST ${n} to ${d.name} directory`, r, (b) => (b && b.id ? { id: 'scim id', userName: b.userName, active: b.active } : b));
  return r;
}
// What User Management shows for an address: its users, and each user's memberships.
async function um(label, email) {
  await sleep(10000);
  const users = await get(`/user_management/users?email=${encodeURIComponent(email)}&limit=10`);
  const out = [];
  for (const u of users.body.data || []) {
    const m = await get(`/user_management/organization_memberships?user_id=${u.id}&statuses=active,inactive,pending&limit=10`);
    out.push({
      user: { id: u.id, email: u.email, email_verified: u.email_verified, first_name: u.first_name, last_name: u.last_name, external_id: u.external_id },
      memberships: (m.body.data || []).map((x) => ({ organization: orgLabel(x.organization_id), status: x.status, role: x.role, directory_managed: x.directory_managed, custom_attributes: x.custom_attributes })),
    });
  }
  record(`UM ${label}`, { status: users.status, body: out });
  return out;
}
async function dirUsers(label, d, prefix) {
  const r = await get(`/directory_users?directory=${d.id}&limit=100`);
  const found = (r.body.data || []).filter((x) => String(x.idp_id).startsWith(prefix)).map((x) => ({ idp_id: x.idp_id, email: x.email, state: x.state }));
  record(`REST ${label}`, { status: r.status, body: found });
}

try {
  for (const d of [A, B]) {
    const r = await get(`/directories/${d.id}`);
    orgOf[d.name] = r.body.organization_id;
  }
  steps.push({ step: 'context', body: { same_organization: orgOf.test === orgOf.okta, test_has_org: !!orgOf.test, okta_has_org: !!orgOf.okta } });

  // 1. an address nobody has
  const fresh = `ex-fresh-${t}@example.com`;
  await create(A, 'fresh', fresh);
  await um('fresh address after the SCIM create', fresh);

  // 2. a user who signed up first (User Management API), then the directory provisions the address
  const signed = `ex-signed-${t}@example.com`;
  const u = await post('/user_management/users', { email: signed, first_name: 'Signed', last_name: 'Up', email_verified: true });
  record('UM POST user (signed up first)', u, (b) => (b && b.id ? { id: b.id, email: b.email } : b));
  const signedUser = u.body?.id;
  await um('signed-up address before the SCIM create', signed);
  const s = await create(A, 'signed', signed);
  await um('signed-up address after the SCIM create', signed);
  await dirUsers('test directory', A, `ex-`);
  if (s.body?.id) {
    const r = await scim(A, 'PATCH', `/Users/${s.body.id}`, { schemas: [PATCH], Operations: [{ op: 'replace', path: 'active', value: false }] });
    record('SCIM PATCH signed active false', r, (b) => (b && b.id ? { active: b.active } : b));
    await um('signed-up address after the deactivation', signed);
    const d1 = await scim(A, 'DELETE', `/Users/${s.body.id}`);
    record('SCIM DELETE signed', d1);
    made.splice(made.findIndex(([, id]) => id === s.body.id), 1);
    await um('signed-up address after the DELETE', signed);
  }

  // 3. the same person in two directories
  const both = `ex-both-${t}@example.com`;
  await create(A, 'both', both);
  await um('two-directory address after the first directory', both);
  await create(B, 'both', both);
  await um('two-directory address after the second directory', both);
  await dirUsers('okta directory', B, `00u${t}`);
  // an Okta directory refuses an externalId that is not an Okta user ID
  const notOkta = await scim(B, 'POST', '/Users', user('not-okta', `ex-not-okta-${t}@example.com`));
  if (notOkta.status === 201 && notOkta.body?.id) made.push([B, notOkta.body.id]);
  record('SCIM POST to okta directory with a non-Okta externalId', notOkta);
} finally {
  for (const [d, id] of made) console.log('cleanup scim user', d.name, (await scim(d, 'DELETE', `/Users/${id}`)).status);
  await sleep(5000);
  for (const kind of ['fresh', 'signed', 'both']) {
    const r = await get(`/user_management/users?email=${encodeURIComponent(`ex-${kind}-${t}@example.com`)}&limit=10`);
    for (const x of r.body.data || []) {
      if (x.email.includes(t)) console.log('cleanup UM user', kind, (await del(`/user_management/users/${x.id}`)).status);
    }
  }
}

const out = path.join(root, '.dev/captures/dsync/workos-existing-users.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic and Okta SCIM directories on WorkOS (different organizations), ${new Date().toISOString().slice(0, 10)}, probe-dsync-existing-users.mjs: a SCIM create for an address User Management already has (a user made through the User Management API; the same address in a second directory), and what User Management shows after it, a deactivation and a DELETE. Bodies trimmed; User Management reads made 10 s after each write.`,
      steps,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
