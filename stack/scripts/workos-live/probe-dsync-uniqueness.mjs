// Directory Sync (P6.1b): WorkOS's uniqueness rules for SCIM users beyond what
// probe-dsync-requirements.mjs sent: PUT and PATCH clashes, which emails count, a reactivation onto an
// email another active user now has, the REST view of two users sharing an email. Sent to the generic
// test directory (local/workos-scim-test.{dir,token}); skips without the API key or the directory
// files. Every user it makes is deleted at the end. Writes .dev/captures/dsync/workos-scim-uniqueness.json,
// redacted.
//
//   node stack/scripts/workos-live/probe-dsync-uniqueness.mjs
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
  try { json = JSON.parse(text); } catch { json = text.length > 300 ? text.slice(0, 300) + '…' : text; }
  return { status: res.status, body: json };
}

const t = tag();
const USER = 'urn:ietf:params:scim:schemas:core:2.0:User';
const PATCH = 'urn:ietf:params:scim:api:messages:2.0:PatchOp';
const users = [];
const steps = [];
async function step(name, fn) {
  const r = await fn();
  if (r.status === 201 && r.body && r.body.id) users.push(r.body.id);
  const b = r.body;
  const kept = b && typeof b === 'object' && b.id
    ? { id: b.id, userName: b.userName, emails: b.emails, active: b.active }
    : b;
  steps.push({ step: name, status: r.status, body: kept });
  console.log(name, '→', r.status, r.status >= 400 ? JSON.stringify(r.body).slice(0, 200) : '');
  return r;
}
const user = (n, extra = {}) => ({
  schemas: [USER],
  userName: `uq-${n}-${t}@example.com`,
  externalId: `uq-${n}-${t}`,
  name: { givenName: 'Uq', familyName: n },
  emails: [{ primary: true, type: 'work', value: `uq-${n}-${t}@example.com` }],
  active: true,
  ...extra,
});
const patch = (...Operations) => ({ schemas: [PATCH], Operations });
const shared = `uq-shared-${t}@example.com`;
// the REST list lags the SCIM write by seconds
const rest = async (prefix) => {
  await sleep(8000);
  const r = await get(`/directory_users?directory=${directoryId}&limit=100`);
  const found = (r.body.data || [])
    .filter((x) => String(x.idp_id).startsWith(prefix))
    .map((x) => ({ idp_id: x.idp_id, email: x.email, state: x.state }));
  return { status: r.status, body: found };
};

try {
  // userName on PUT and PATCH
  const u1 = await step('POST u1', () => scim('POST', '/Users', user('u1', { userName: `ACME\\jdoe-${t}` })));
  const u2 = await step('POST u2', () => scim('POST', '/Users', user('u2', { userName: `ACME\\other-${t}` })));
  if (u2.body?.id) {
    await step('PUT u2 with u1 userName other case', () => scim('PUT', `/Users/${u2.body.id}`, user('u2', { userName: `acme\\JDOE-${t}` })));
    await step('PATCH u2 userName to u1 other case', () => scim('PATCH', `/Users/${u2.body.id}`, patch({ op: 'replace', path: 'userName', value: `Acme\\Jdoe-${t}` })));
    await step('PUT u2 own userName other case', () => scim('PUT', `/Users/${u2.body.id}`, user('u2', { userName: `acme\\OTHER-${t}` })));
  }
  if (u1.body?.id) {
    await step('PATCH u1 active false', () => scim('PATCH', `/Users/${u1.body.id}`, patch({ op: 'replace', path: 'active', value: false })));
    await step('POST u3 with deactivated u1 userName', () => scim('POST', '/Users', user('u3', { userName: `acme\\jdoe-${t}` })));
    await step('DELETE u1', () => scim('DELETE', `/Users/${u1.body.id}`));
    await step('POST u4 with deleted u1 userName', () => scim('POST', '/Users', user('u4', { userName: `ACME\\jdoe-${t}` })));
  }
  // emails
  const mA = await step('POST mA shared', () => scim('POST', '/Users', user('mA', { emails: [{ primary: true, type: 'work', value: shared }] })));
  await step('POST mB shared mixed case', () => scim('POST', '/Users', user('mB', { emails: [{ primary: true, type: 'work', value: shared.replace('uq-shared', 'Uq-Shared') }] })));
  await step('POST mE shared as a second, non-primary email', () => scim('POST', '/Users', user('mE', { emails: [{ primary: true, type: 'work', value: `uq-mE-${t}@example.com` }, { type: 'home', value: shared }] })));
  await step('POST mF shared as userName, no emails', () => scim('POST', '/Users', user('mF', { userName: shared, emails: undefined })));
  await step('POST mG own email, userName the shared address', () => scim('POST', '/Users', user('mG', { userName: shared })));
  const mD = await step('POST mD', () => scim('POST', '/Users', user('mD')));
  if (mD.body?.id) {
    await step('PUT mD with shared', () => scim('PUT', `/Users/${mD.body.id}`, user('mD', { emails: [{ primary: true, type: 'work', value: shared }] })));
    await step('PATCH mD emails to shared', () => scim('PATCH', `/Users/${mD.body.id}`, patch({ op: 'replace', path: 'emails', value: [{ primary: true, type: 'work', value: shared }] })));
  }
  if (mA.body?.id) {
    await step('PATCH mA active false', () => scim('PATCH', `/Users/${mA.body.id}`, patch({ op: 'replace', path: 'active', value: false })));
    const mC = await step('POST mC shared after mA deactivated', () => scim('POST', '/Users', user('mC', { emails: [{ primary: true, type: 'work', value: shared }] })));
    await step('REST after mC', () => rest(`uq-m`));
    await step('PATCH mA active true while mC active', () => scim('PATCH', `/Users/${mA.body.id}`, patch({ op: 'replace', path: 'active', value: true })));
    await step('GET mA', () => scim('GET', `/Users/${mA.body.id}`));
    await step('PUT mA active true while mC active', () => scim('PUT', `/Users/${mA.body.id}`, user('mA', { emails: [{ primary: true, type: 'work', value: shared }] })));
    await step('REST after mA reactivation attempts', () => rest(`uq-m`));
    if (mC.body?.id) {
      await step('PUT mC with its own email again', () => scim('PUT', `/Users/${mC.body.id}`, user('mC', { emails: [{ primary: true, type: 'work', value: shared }] })));
    }
  }
} finally {
  for (const id of [...new Set(users)]) console.log('cleanup user', (await scim('DELETE', `/Users/${id}`)).status);
}

const out = path.join(root, '.dev/captures/dsync/workos-scim-uniqueness.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic SCIM directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-uniqueness.mjs: userName and email uniqueness on create, PUT, PATCH and reactivation. SCIM bodies trimmed to the error or the user's identity; REST reads filtered to the probe's users.`,
      steps,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
