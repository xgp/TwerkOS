// Directory Sync (P6.2c): which externalId values WorkOS's Okta SCIM v2.0 directory accepts. Sends one
// create per candidate to the Okta test directory (local/workos-scim-okta.{dir,token}), then a PUT and a
// PATCH that change an accepted user's externalId to a refused value. Skips without the API key or the
// directory files. Every user it makes is deleted at the end. Writes
// .dev/captures/dsync/workos-okta-external-id.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-okta-external-id.mjs
import fs from 'node:fs';
import path from 'node:path';
import { root, requireKey, redact, tag } from './lib.mjs';

requireKey();
const dirFile = path.join(root, 'local/workos-scim-okta.dir');
const tokenFile = path.join(root, 'local/workos-scim-okta.token');
if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) {
  console.log('No Okta test directory (local/workos-scim-okta.*): skipping.');
  process.exit(0);
}
const [, scimUrl] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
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

const t = tag();
const USER = 'urn:ietf:params:scim:schemas:core:2.0:User';
const users = [];
const steps = [];
const brief = (b) => (b && typeof b === 'object' && b.id ? { id: 'scim id', externalId: b.externalId, active: b.active } : b);
let n = 0;
const user = (externalId) => {
  n++;
  const u = {
    schemas: [USER],
    userName: `okx-${n}-${t}@example.com`,
    name: { givenName: 'Okx', familyName: String(n) },
    emails: [{ primary: true, type: 'work', value: `okx-${n}-${t}@example.com` }],
    active: true,
  };
  if (externalId !== undefined) u.externalId = externalId;
  return u;
};
async function step(name, sent, fn) {
  const r = await fn();
  if (r.status === 201 && r.body && r.body.id) users.push(r.body.id);
  steps.push({ step: name, externalId: sent, status: r.status, body: brief(r.body) });
  console.log(name, JSON.stringify(sent), '→', r.status, r.status >= 400 ? JSON.stringify(r.body).slice(0, 160) : '');
  return r;
}

const a17 = 'abcDEF123ghiJKL45'; // 17 letters and digits
const candidates = [
  ['00u + 17 mixed case', '00u' + a17],
  ['00u + 17 digits', '00u' + '12345678901234567'],
  ['00u + 17 lower', '00u' + a17.toLowerCase()],
  ['00u + 16 (19 chars)', '00u' + a17.slice(0, 16)],
  ['00u + 18 (21 chars)', '00u' + a17 + 'x'],
  ['00u + 10 (13 chars)', '00u' + a17.slice(0, 10)],
  ['00u + 27 (30 chars)', '00u' + a17 + 'abcdefghij'],
  ['00U + 17 (upper prefix)', '00U' + a17],
  ['0oa + 17 (app id)', '0oa' + a17],
  ['00g + 17 (group id)', '00g' + a17],
  ['01u + 17', '01u' + a17],
  ['00u + 16 + hyphen', '00u' + a17.slice(0, 16) + '-'],
  ['00u + 16 + underscore', '00u' + a17.slice(0, 16) + '_'],
  ['leading space', ' 00u' + a17.slice(0, 16)],
  ['00u alone', '00u'],
  ['email', `okx-${t}@example.com`],
  ['GUID', '8f6c2e5a-3b1d-4c7e-9a2f-1d3e5b7c9a0b'],
  ['empty string', ''],
  ['absent', undefined],
];
const accepted = {};
for (const [name, ext] of candidates) {
  const r = await step('POST ' + name, ext, () => scim('POST', '/Users', user(ext)));
  if (r.status === 201) accepted[name] = r.body;
}
// a change of externalId on an existing user
const first = accepted['00u + 17 mixed case'];
if (first) {
  const bad = 'not-an-okta-id-' + t;
  const body = { ...user(undefined), userName: first.userName, emails: first.emails, name: first.name, externalId: bad };
  await step('PUT externalId to a non-Okta value', bad, () => scim('PUT', `/Users/${first.id}`, body));
  await step('PUT without externalId', undefined, () =>
    scim('PUT', `/Users/${first.id}`, { ...body, externalId: undefined }),
  );
  await step('PATCH replace externalId to a non-Okta value', bad, () =>
    scim('PATCH', `/Users/${first.id}`, {
      schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
      Operations: [{ op: 'replace', path: 'externalId', value: bad }],
    }),
  );
  await step('PATCH pathless externalId to a non-Okta value', bad, () =>
    scim('PATCH', `/Users/${first.id}`, {
      schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
      Operations: [{ op: 'replace', value: { externalId: bad } }],
    }),
  );
  await step('PATCH active false (externalId untouched)', null, () =>
    scim('PATCH', `/Users/${first.id}`, {
      schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
      Operations: [{ op: 'replace', path: 'active', value: false }],
    }),
  );
}
for (const id of users) {
  const r = await scim('DELETE', `/Users/${id}`);
  if (r.status !== 204) console.log('cleanup', id, r.status);
}

// the azure directory's rule, for comparison: a create without externalId
const entraDir = path.join(root, 'local/workos-scim-entra.dir');
const entraToken = path.join(root, 'local/workos-scim-entra.token');
if (fs.existsSync(entraDir) && fs.existsSync(entraToken)) {
  const [, entraUrl] = fs.readFileSync(entraDir, 'utf8').trim().split(/\s+/);
  const et = fs.readFileSync(entraToken, 'utf8').trim();
  const send = async (method, p, body) => {
    const res = await fetch(entraUrl.replace(/\/+$/, '') + p, {
      method,
      headers: { Authorization: `Bearer ${et}`, ...(body ? { 'Content-Type': 'application/scim+json' } : {}) },
      body: body ? JSON.stringify(body) : undefined,
    });
    const text = await res.text();
    try { return { status: res.status, body: JSON.parse(text) }; } catch { return { status: res.status, body: text }; }
  };
  for (const [name, ext] of [['azure: absent', undefined], ['azure: empty string', ''], ['azure: upper-case GUID', '8F6C2E5A-3B1D-4C7E-9A2F-1D3E5B7C9A0B']]) {
    const r = await step('POST ' + name, ext, () => send('POST', '/Users', user(ext)));
    if (r.status === 201) {
      users.pop();
      const d = await send('DELETE', `/Users/${r.body.id}`);
      if (d.status !== 204) console.log('cleanup', d.status);
    }
  }
}

const out = {
  source:
    "Okta SCIM v2.0 directory on WorkOS, probe-dsync-okta-external-id.mjs: one create per externalId value, then a PUT and PATCHes changing an accepted user's externalId; then the Azure SCIM v2.0 directory's answer to a create without one. Bodies trimmed.",
  captured_at: new Date().toISOString().slice(0, 10),
  steps,
};
const file = path.join(root, '.dev/captures/dsync/workos-okta-external-id.json');
fs.writeFileSync(file, JSON.stringify(scrub(out), null, 2) + '\n');
console.log('wrote', path.relative(root, file));
