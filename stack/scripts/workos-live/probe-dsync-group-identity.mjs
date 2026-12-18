// Directory Sync (P6.1c): how WorkOS decides a SCIM group's identity (`externalId`, else
// `displayName`) and when two collide, sent to the generic test directory
// (local/workos-scim-test.{dir,token}). Skips without the API key or the directory files. Every group
// it makes is deleted at the end. Writes .dev/captures/dsync/workos-group-identity.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-group-identity.mjs
import fs from 'node:fs';
import path from 'node:path';
import { root, requireKey, redact, tag, sleep } from './lib.mjs';

requireKey();
const dirFile = path.join(root, 'local/workos-scim-test.dir');
const tokenFile = path.join(root, 'local/workos-scim-test.token');
if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) {
  console.log('No generic test directory (local/workos-scim-test.*): skipping.');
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
const GROUP = 'urn:ietf:params:scim:schemas:core:2.0:Group';
const PATCH = 'urn:ietf:params:scim:api:messages:2.0:PatchOp';
const groups = [];
const steps = [];
const brief = (b) =>
  b && typeof b === 'object' && b.id ? { id: b.id, externalId: b.externalId, displayName: b.displayName } : b;
async function step(name, fn) {
  const r = await fn();
  if (r.status === 201 && r.body && r.body.id) groups.push(r.body.id);
  steps.push({ step: name, status: r.status, body: brief(r.body) });
  console.log(name, '→', r.status, r.status >= 400 ? JSON.stringify(r.body).slice(0, 200) : '');
  return r;
}
const post = (g) => scim('POST', '/Groups', { schemas: [GROUP], ...g });
const rename = (id, name) =>
  scim('PATCH', `/Groups/${id}`, { schemas: [PATCH], Operations: [{ op: 'replace', path: 'displayName', value: name }] });

try {
  await step('POST "" displayName', () => post({ displayName: '', externalId: `gi-empty-${t}` }));
  const a = await step('POST A by name only', () => post({ displayName: `GI A ${t}` }));
  await step('POST name only, A\'s name in other case', () => post({ displayName: `gi a ${t}` }));
  await step('POST with externalId equal to A\'s name', () => post({ displayName: `GI other ${t}`, externalId: `GI A ${t}` }));
  const x = await step('POST X with externalId', () => post({ displayName: `GI X ${t}`, externalId: `gi-x-${t}` }));
  await step('POST name only, named as X\'s externalId', () => post({ displayName: `gi-x-${t}` }));
  await step('POST with X\'s externalId in other case', () => post({ displayName: `GI X2 ${t}`, externalId: `GI-X-${t}` }));
  const b = await step('POST B by name only', () => post({ displayName: `GI B ${t}` }));
  if (a.body && a.body.id) {
    await step('PATCH rename A', () => rename(a.body.id, `GI A new ${t}`));
    await step('POST name only, A\'s new name', () => post({ displayName: `GI A new ${t}` }));
  }
  if (b.body && b.body.id) {
    await step('PATCH rename B onto A\'s old name', () => rename(b.body.id, `GI A ${t}`));
    await step('GET B', () => scim('GET', `/Groups/${b.body.id}`));
    await step('PUT B renamed', () => scim('PUT', `/Groups/${b.body.id}`, { schemas: [GROUP], displayName: `GI B put ${t}` }));
    await step('POST name only, B\'s first name after PUT', () => post({ displayName: `GI B ${t}` }));
  }
  if (x.body && x.body.id) {
    await step('PATCH X\'s externalId changed', () =>
      scim('PATCH', `/Groups/${x.body.id}`, { schemas: [PATCH], Operations: [{ op: 'replace', path: 'externalId', value: `gi-x2-${t}` }] }));
    await step('GET X', () => scim('GET', `/Groups/${x.body.id}`));
    await step('POST with X\'s first externalId', () => post({ displayName: `GI X3 ${t}`, externalId: `gi-x-${t}` }));
  }
  if (x.body && x.body.id) {
    await step('POST with X\'s new externalId', () => post({ displayName: `GI X4 ${t}`, externalId: `gi-x2-${t}` }));
    await step('POST name only, X\'s displayName', () => post({ displayName: `GI X ${t}` }));
  }
  const c = await step('POST C by name only', () => post({ displayName: `GI C ${t}` }));
  if (c.body && c.body.id) {
    await step('PATCH rename C', () => rename(c.body.id, `GI C new ${t}`));
    await step('POST name only, C\'s old name', () => post({ displayName: `GI C ${t}` }));
    await step('POST with externalId equal to C\'s new name', () => post({ displayName: `GI C3 ${t}`, externalId: `GI C new ${t}` }));
    await step('PATCH rename C again', () => rename(c.body.id, `GI C newer ${t}`));
    await step('POST name only, C\'s middle name', () => post({ displayName: `GI C new ${t}` }));
  }
  if (a.body && a.body.id) {
    await step('DELETE A', () => scim('DELETE', `/Groups/${a.body.id}`));
    await step('POST name only, deleted A\'s first name', () => post({ displayName: `GI A ${t}` }));
  }
  // the same questions with time for WorkOS to settle between the write and the check
  const d = await step('POST D by name only', () => post({ displayName: `GI D ${t}` }));
  const e = await step('POST E by name only', () => post({ displayName: `GI E ${t}` }));
  const f = await step('POST F with externalId', () => post({ displayName: `GI F ${t}`, externalId: `gi-f-${t}` }));
  await sleep(8000);
  if (d.body && d.body.id && e.body && e.body.id) {
    await step('PATCH rename E onto D\'s name (settled)', () => rename(e.body.id, `GI D ${t}`));
    await step('PUT E onto D\'s name (settled)', () => scim('PUT', `/Groups/${e.body.id}`, { schemas: [GROUP], displayName: `GI D ${t}` }));
    await step('PATCH E externalId onto F\'s (settled)', () =>
      scim('PATCH', `/Groups/${e.body.id}`, { schemas: [PATCH], Operations: [{ op: 'replace', path: 'externalId', value: `gi-f-${t}` }] }));
    await step('GET E', () => scim('GET', `/Groups/${e.body.id}`));
    await step('PATCH rename D', () => rename(d.body.id, `GI D new ${t}`));
    await sleep(8000);
    await step('POST name only, D\'s old name (settled)', () => post({ displayName: `GI D ${t}` }));
    await step('POST name only, D\'s new name (settled)', () => post({ displayName: `GI D new ${t}` }));
    await step('DELETE D', () => scim('DELETE', `/Groups/${d.body.id}`));
    await sleep(8000);
    await step('POST name only, deleted D\'s name (settled)', () => post({ displayName: `GI D new ${t}` }));
  }
  if (f.body && f.body.id) {
    await step('PATCH F\'s externalId changed', () =>
      scim('PATCH', `/Groups/${f.body.id}`, { schemas: [PATCH], Operations: [{ op: 'replace', path: 'externalId', value: `gi-f2-${t}` }] }));
    await sleep(8000);
    await step('POST with F\'s first externalId (settled)', () => post({ displayName: `GI F3 ${t}`, externalId: `gi-f-${t}` }));
  }
  await step('POST member value a number', () => post({ displayName: `GI num ${t}`, members: [{ value: 7 }] }));
  await step('POST member without value', () => post({ displayName: `GI noval ${t}`, members: [{ display: 'x' }] }));
} finally {
  for (const id of [...new Set(groups)]) console.log('cleanup group', (await scim('DELETE', `/Groups/${id}`)).status);
}

const out = path.join(root, '.dev/captures/dsync/workos-group-identity.json');
fs.writeFileSync(
  out,
  JSON.stringify(
    scrub({
      source: `Generic SCIM directory on WorkOS, ${new Date().toISOString().slice(0, 10)}, probe-dsync-group-identity.mjs: a group's identity (externalId, else displayName) and its collisions. Bodies trimmed to the error or the group's identity.`,
      steps,
    }),
    null,
    2,
  ) + '\n',
);
console.log('wrote', path.relative(root, out));
