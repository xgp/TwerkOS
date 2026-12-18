// Directory Sync (P6.1): each rule of WorkOS scim-bridge's docs/workos-scim-requirements.md, sent to the
// generic test directory (local/workos-scim-test.{dir,token}) to see what WorkOS answers. Skips without
// the API key or the directory files. Every user and group it makes is deleted at the end. Writes
// .dev/captures/dsync/workos-scim-requirements.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-requirements.mjs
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

async function scim(method, p, body, raw) {
  const res = await fetch(scimUrl.replace(/\/+$/, '') + p, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body === undefined ? {} : { 'Content-Type': 'application/scim+json' }),
    },
    body: body === undefined ? undefined : raw ? body : JSON.stringify(body),
  });
  const text = await res.text();
  let json;
  try { json = JSON.parse(text); } catch { json = text.length > 300 ? text.slice(0, 300) + '…' : text; }
  return { status: res.status, body: json };
}

const t = tag();
const USER = 'urn:ietf:params:scim:schemas:core:2.0:User';
const GROUP = 'urn:ietf:params:scim:schemas:core:2.0:Group';
const users = [];
const groups = [];
const steps = [];
async function step(name, fn, { keep = (b) => b } = {}) {
  const r = await fn();
  if (r.status === 201 && r.body && r.body.id) {
    (String(r.body.id).startsWith('scim_group') ? groups : users).push(r.body.id);
  }
  steps.push({ step: name, status: r.status, body: keep(r.body) });
  console.log(name, '→', r.status, r.status >= 400 ? JSON.stringify(r.body).slice(0, 200) : '');
  return r;
}
// only what tells the rule apart: the error, or the user's identity and emails
const brief = (b) =>
  b && typeof b === 'object' && b.id
    ? { id: b.id, userName: b.userName, emails: b.emails, active: b.active, displayName: b.displayName, members: b.members }
    : b;
const user = (n, extra = {}) => ({
  schemas: [USER],
  userName: `req-${n}-${t}@example.com`,
  externalId: `req-${n}-${t}`,
  name: { givenName: 'Req', familyName: n },
  emails: [{ primary: true, type: 'work', value: `req-${n}-${t}@example.com` }],
  active: true,
  ...extra,
});
// the REST list lags the SCIM write by seconds
const restByIdp = async (idp) => {
  await sleep(6000);
  const r = await get(`/directory_users?directory=${directoryId}&limit=100`);
  const u = (r.body.data || []).find((x) => x.idp_id === idp);
  return u ? { status: 200, body: { email: u.email, emails: u.emails, state: u.state, first_name: u.first_name, last_name: u.last_name } } : { status: 404, body: null };
};
const o = { keep: brief };

try {
  // userName
  await step('POST without userName', () => scim('POST', '/Users', { ...user('nouser'), userName: undefined }), o);
  await step('POST with blank userName', () => scim('POST', '/Users', user('blankuser', { userName: '  ' })), o);
  // emails
  await step('POST no emails, userName not an email', () => scim('POST', '/Users', user('noemail1', { userName: `req-noemail1-${t}`, emails: undefined })), o);
  await step('POST blank email, userName not an email', () => scim('POST', '/Users', user('noemail2', { userName: `req-noemail2-${t}`, emails: [{ primary: true, type: 'work', value: '  ' }] })), o);
  const backfill = await step('POST no emails, userName an email', () => scim('POST', '/Users', user('unemail', { emails: undefined })), o);
  await sleep(1500);
  if (backfill.body && backfill.body.id) await step('REST user whose userName is an email', () => restByIdp(`req-unemail-${t}`));
  await step('POST malformed email', () => scim('POST', '/Users', user('bademail', { emails: [{ primary: true, type: 'work', value: 'not-an-address' }] })), o);
  await step('POST email with no primary and no type', () => scim('POST', '/Users', user('notype', { emails: [{ value: `req-notype-${t}@example.com` }] })), o);
  await step('POST emails: other type, then home', () => scim('POST', '/Users', user('home', { emails: [{ type: 'other', value: `req-home-other-${t}@example.com` }, { type: 'home', value: `req-home-${t}@example.com` }] })), o);
  await sleep(1500);
  await step('REST malformed email', () => restByIdp(`req-bademail-${t}`));
  await step('REST no primary, no type', () => restByIdp(`req-notype-${t}`));
  await step('REST other then home', () => restByIdp(`req-home-${t}`));
  // uniqueness
  await step('POST dup1', () => scim('POST', '/Users', user('dup1', { userName: `ACME\\jdoe-${t}` })), o);
  await step('POST userName differing only in case', () => scim('POST', '/Users', user('dup2', { userName: `acme\\JDOE-${t}` })), o);
  const mailA = await step('POST mail A', () => scim('POST', '/Users', user('mailA', { emails: [{ primary: true, type: 'work', value: `shared-${t}@example.com` }] })), o);
  await step('POST mail B, same email other case', () => scim('POST', '/Users', user('mailB', { emails: [{ primary: true, type: 'work', value: `SHARED-${t}@example.com` }] })), o);
  if (mailA.body && mailA.body.id) {
    await step('PATCH mail A active false', () => scim('PATCH', `/Users/${mailA.body.id}`, { schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'], Operations: [{ op: 'replace', path: 'active', value: false }] }), o);
    await step('POST mail C, the deactivated user\'s email', () => scim('POST', '/Users', user('mailC', { emails: [{ primary: true, type: 'work', value: `shared-${t}@example.com` }] })), o);
  }
  // active
  await step('POST active "true"', () => scim('POST', '/Users', user('strtrue', { active: 'true' })), o);
  await step('POST active false', () => scim('POST', '/Users', user('inactive', { active: false })), o);
  const put = await step('POST for PUTs', () => scim('POST', '/Users', user('put')), o);
  if (put.body && put.body.id) {
    const id = put.body.id;
    await step('PUT active "false"', () => scim('PUT', `/Users/${id}`, user('put', { active: 'false' })), o);
    await step('PUT without userName', () => scim('PUT', `/Users/${id}`, { ...user('put'), userName: undefined }), o);
    await step('PUT without a usable email, userName not an email', () => scim('PUT', `/Users/${id}`, user('put', { userName: `req-put-${t}`, emails: [] })), o);
    await step('GET after the refused PUT', () => scim('GET', `/Users/${id}`), o);
    await step('PUT userName not an email, emails kept', () => scim('PUT', `/Users/${id}`, user('put', { userName: `req-put-${t}` })), o);
    await step('PUT userName not an email, emails []', () => scim('PUT', `/Users/${id}`, user('put', { userName: `req-put-${t}`, emails: [] })), o);
    await step('PUT userName not an email, blank email', () => scim('PUT', `/Users/${id}`, user('put', { userName: `req-put-${t}`, emails: [{ primary: true, type: 'work', value: ' ' }] })), o);
    await step('PATCH givenName null', () => scim('PATCH', `/Users/${id}`, { schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'], Operations: [{ op: 'replace', path: 'name.givenName', value: null }] }), o);
    await step('PATCH emails to blank', () => scim('PATCH', `/Users/${id}`, { schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'], Operations: [{ op: 'replace', path: 'emails', value: [] }] }), o);
    await step('GET after the PATCHes', () => scim('GET', `/Users/${id}`), o);
  }
  // types
  await step('POST emails not an array', () => scim('POST', '/Users', user('emailobj', { emails: { value: `req-emailobj-${t}@example.com` } })), o);
  await step('POST givenName a number', () => scim('POST', '/Users', user('numname', { name: { givenName: 7, familyName: 'x' } })), o);
  // names
  const noname = await step('POST without name', () => scim('POST', '/Users', user('noname', { name: undefined })), o);
  await sleep(1500);
  if (noname.body && noname.body.id) await step('REST user without name', () => restByIdp(`req-noname-${t}`));
  // held user: a refused create, then the corrected one
  await step('POST held: no usable email', () => scim('POST', '/Users', user('held', { userName: `req-held-${t}`, emails: [] })), o);
  await step('POST held corrected', () => scim('POST', '/Users', user('held', { userName: `req-held-${t}` })), o);
  // groups
  await step('POST group without displayName', () => scim('POST', '/Groups', { schemas: [GROUP], externalId: `g-noname-${t}` }), o);
  await step('POST group with blank displayName', () => scim('POST', '/Groups', { schemas: [GROUP], displayName: ' ', externalId: `g-blank-${t}` }), o);
  const g1 = await step('POST group by name only', () => scim('POST', '/Groups', { schemas: [GROUP], displayName: `Req ${t}` }), o);
  await step('POST second group, same name, no externalId', () => scim('POST', '/Groups', { schemas: [GROUP], displayName: `Req ${t}` }), o);
  await step('POST group, same name, with externalId', () => scim('POST', '/Groups', { schemas: [GROUP], displayName: `Req ${t}`, externalId: `g-ext-${t}` }), o);
  if (g1.body && g1.body.id) {
    await step('PATCH group rename', () => scim('PATCH', `/Groups/${g1.body.id}`, { schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'], Operations: [{ op: 'replace', path: 'displayName', value: `Req renamed ${t}` }] }), o);
    await step('POST group with the renamed group\'s old name', () => scim('POST', '/Groups', { schemas: [GROUP], displayName: `Req ${t}` }), o);
  }
  await step('POST group, empty member value', () => scim('POST', '/Groups', { schemas: [GROUP], displayName: `Req empty member ${t}`, members: [{ value: '' }] }), o);
  // payload size
  const big = JSON.stringify({ schemas: [GROUP], displayName: `Req big ${t}`, externalId: `g-big-${t}`, members: [], pad: 'x'.repeat(2_100_000) });
  await step('POST group body over 2,000 KB', () => scim('POST', '/Groups', big, true), o);
} finally {
  for (const id of [...new Set(groups)]) console.log('cleanup group', (await scim('DELETE', `/Groups/${id}`)).status);
  for (const id of [...new Set(users)]) console.log('cleanup user', (await scim('DELETE', `/Users/${id}`)).status);
}

const out = path.join(root, '.dev/captures/dsync/workos-scim-requirements.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic SCIM directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-requirements.mjs: the rules of scim-bridge's docs/workos-scim-requirements.md. SCIM bodies trimmed to the error or the user's identity; REST reads filtered to the probe's user.`,
      steps,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
