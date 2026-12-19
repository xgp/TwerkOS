// Directory Sync (P2.7b): what WorkOS does with a SCIM user across deactivation, reactivation, DELETE
// and a create after DELETE, and with a second user that has the same externalId (D-93). Runs against
// the generic test directory (local/workos-scim-test.{dir,token}); skips without the API key or the
// directory files. Writes .dev/captures/dsync/workos-user-lifecycle.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-lifecycle.mjs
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
const emailA = `dsync-probe-a-${t}@example.com`;
const emailB = `dsync-probe-b-${t}@example.com`;
const ext = `probe-${t}`;
const restUsers = async () => {
  const r = await get(`/directory_users?directory=${directoryId}&limit=100`);
  const mine = (r.body.data || []).filter((u) => (u.email || '').includes(t));
  return { status: r.status, body: mine.map((u) => ({ id: u.id, email: u.email, state: u.state, idp_id: u.idp_id })) };
};
const cleanup = [];

try {
  const a = await step('POST A', () => scim('POST', '/Users', user(emailA, ext)));
  const aId = a.body.id;
  cleanup.push(aId);
  const b = await step('POST B with A\'s externalId', () => scim('POST', '/Users', user(emailB, ext)));
  if (b.body && b.body.id) cleanup.push(b.body.id);
  await step('REST users after creates', restUsers);
  await step('PATCH A active false', () =>
    scim('PATCH', `/Users/${aId}`, {
      schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
      Operations: [{ op: 'replace', value: { active: false } }],
    }));
  await sleep(1500);
  await step('GET A after deactivation', () => scim('GET', `/Users/${aId}`));
  await step('filter A by userName after deactivation', () =>
    scim('GET', `/Users?filter=${encodeURIComponent(`userName eq "${emailA}"`)}`));
  await step('REST users after deactivation', restUsers);
  await step('POST A again while deactivated', () => scim('POST', '/Users', user(emailA, ext)));
  await step('PATCH A active true', () =>
    scim('PATCH', `/Users/${aId}`, {
      schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
      Operations: [{ op: 'replace', path: 'active', value: true }],
    }));
  await sleep(1500);
  await step('REST users after reactivation', restUsers);
  await step('POST A again while active', () => scim('POST', '/Users', user(emailA, ext)));
  await step('DELETE A', () => scim('DELETE', `/Users/${aId}`));
  await sleep(1500);
  await step('GET A after DELETE', () => scim('GET', `/Users/${aId}`));
  await step('PATCH A active true after DELETE', () =>
    scim('PATCH', `/Users/${aId}`, {
      schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
      Operations: [{ op: 'replace', path: 'active', value: true }],
    }));
  await step('REST users after DELETE', restUsers);
  const again = await step('POST A after DELETE', () => scim('POST', '/Users', user(emailA, ext)));
  if (again.body && again.body.id) cleanup.push(again.body.id);
  await sleep(1500);
  await step('REST users after the create after DELETE', restUsers);
} finally {
  for (const id of [...new Set(cleanup)]) {
    const r = await scim('DELETE', `/Users/${id}`);
    console.log('cleanup', r.status);
  }
}

const out = path.join(root, '.dev/captures/dsync/workos-user-lifecycle.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic SCIM directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-lifecycle.mjs. SCIM bodies trimmed to the response; REST lists filtered to the probe's users.`,
      steps,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
