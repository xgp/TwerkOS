// Directory Sync (P6.3): what WorkOS's SCIM server answers about a deactivated user, by directory type.
// The port of Okta's CRUD file (conformance/scim/okta-scim.test.mjs) found the Okta test directory
// answering 404 to GET /Users/{id} after Okta's pathless `active: false`, where D-94's probe of the
// generic directory saw 200 with `active: false`. For each test directory (generic, Okta, Azure) and
// each way of deactivating (pathless PATCH, PATCH with `path: active`, PUT), with and without Okta's
// User-Agent: the GET, the `userName` and `externalId` filters and the list after it, then the
// reactivation (pathless PATCH `active: true`) and a create of the same `userName` while deactivated.
// Skips without the API key or the directory files. Every user it makes is deleted at the end.
// Writes .dev/captures/dsync/workos-deactivated-reads.json, redacted.
//
//   node stack/scripts/workos-live/probe-dsync-deactivated-reads.mjs
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { root, requireKey, redact, tag } from './lib.mjs';

requireKey();
const dirs = {};
for (const [k, f] of [['generic', 'test'], ['okta', 'okta'], ['azure', 'entra']]) {
  const dirFile = path.join(root, `local/workos-scim-${f}.dir`);
  const tokenFile = path.join(root, `local/workos-scim-${f}.token`);
  if (!fs.existsSync(dirFile) || !fs.existsSync(tokenFile)) continue;
  const [, url] = fs.readFileSync(dirFile, 'utf8').trim().split(/\s+/);
  dirs[k] = { url: url.replace(/\/+$/, ''), token: fs.readFileSync(tokenFile, 'utf8').trim() };
}
if (!Object.keys(dirs).length) {
  console.log('No test directories (local/workos-scim-*): skipping.');
  process.exit(0);
}

const OKTA_UA = 'Okta SCIM Client 1.0.0';
async function scim(k, method, p, body, ua) {
  const d = dirs[k];
  const res = await fetch(d.url + p, {
    method,
    headers: { Authorization: `Bearer ${d.token}`, ...(ua ? { 'User-Agent': ua } : {}), ...(body === undefined ? {} : { 'Content-Type': 'application/scim+json' }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json;
  try { json = JSON.parse(text); } catch { json = text; }
  return { status: res.status, body: json };
}

const t = tag();
const USER = 'urn:ietf:params:scim:schemas:core:2.0:User';
const PATCH = 'urn:ietf:params:scim:api:messages:2.0:PatchOp';
const made = [];
const steps = [];
const brief = (b) => (b && typeof b === 'object' && b.id ? { id: b.id.startsWith('scim_') ? 'scim id' : b.id, active: b.active } : b && b.Resources ? { totalResults: b.totalResults, active: b.Resources.map((r) => r.active) } : b);
const externalIdFor = (k, email) => {
  const h = crypto.createHash('sha256').update(email).digest('hex');
  if (k === 'okta') return '00u' + h.slice(0, 17);
  if (k === 'azure') return `${h.slice(0, 8)}-${h.slice(8, 12)}-4${h.slice(13, 16)}-a${h.slice(17, 20)}-${h.slice(20, 32)}`;
  return `ext-${email}`;
};
let n = 0;
async function step(k, name, fn) {
  const r = await fn();
  steps.push({ directory: k, step: name, status: r.status, body: brief(r.body) });
  console.log(k, name, '→', r.status, JSON.stringify(brief(r.body)).slice(0, 140));
  return r;
}

const ways = {
  'pathless PATCH': (active) => ['PATCH', { schemas: [PATCH], Operations: [{ op: 'replace', value: { active } }] }],
  'PATCH path active': (active) => ['PATCH', { schemas: [PATCH], Operations: [{ op: 'replace', path: 'active', value: active }] }],
  PUT: (active, u) => ['PUT', { ...u, active }],
};
for (const k of Object.keys(dirs)) {
  for (const [way, make] of Object.entries(ways)) {
    for (const ua of k === 'okta' ? [OKTA_UA, undefined] : [undefined]) {
      const label = `${way}${ua ? ', Okta User-Agent' : ''}`;
      n++;
      const email = `deact-${n}-${t}@example.com`;
      const u = { schemas: [USER], userName: email, externalId: externalIdFor(k, email), name: { givenName: 'Deact', familyName: String(n) },
        emails: [{ primary: true, type: 'work', value: email }], active: true };
      const c = await step(k, `${label}: create`, () => scim(k, 'POST', '/Users', u, ua));
      if (c.status !== 201) continue;
      const id = c.body.id;
      made.push([k, id]);
      const [m, b] = make(false, u);
      await step(k, `${label}: deactivate`, () => scim(k, m, `/Users/${id}`, b, ua));
      await step(k, `${label}: GET by id`, () => scim(k, 'GET', `/Users/${id}`, undefined, ua));
      await step(k, `${label}: userName filter`, () => scim(k, 'GET', `/Users?filter=${encodeURIComponent(`userName eq "${email}"`)}`, undefined, ua));
      await step(k, `${label}: externalId filter`, () => scim(k, 'GET', `/Users?filter=${encodeURIComponent(`externalId eq "${u.externalId}"`)}`, undefined, ua));
      await step(k, `${label}: create again while deactivated`, async () => {
        const r = await scim(k, 'POST', '/Users', u, ua);
        if (r.status !== 201) return r;
        if (r.body.id !== id) made.push([k, r.body.id]);
        return { status: r.status, body: { id: r.body.id === id ? "the deactivated user's scim id" : 'a new scim id', active: r.body.active } };
      });
      const [m2, b2] = ways['pathless PATCH'](true);
      await step(k, `${label}: reactivate (pathless PATCH)`, () => scim(k, m2, `/Users/${id}`, b2, ua));
      await step(k, `${label}: GET by id after reactivation`, () => scim(k, 'GET', `/Users/${id}`, undefined, ua));
    }
  }
}
for (const [k, id] of made) {
  const r = await scim(k, 'DELETE', `/Users/${id}`);
  if (r.status !== 204) console.log('cleanup', k, r.status);
}

let s = JSON.stringify(redact({
  source: 'Generic, Okta and Azure SCIM v2.0 test directories on WorkOS, probe-dsync-deactivated-reads.mjs: a user deactivated three ways (and on the Okta directory with and without Okta\'s User-Agent), then read by id, by filters, created again, and reactivated. Bodies trimmed.',
  captured_at: new Date().toISOString().slice(0, 10),
  steps,
}));
for (const d of Object.values(dirs)) s = s.split(d.token).join('<redacted>').split(d.url.split('/').pop()).join('{external_key}');
s = s.replace(/(directory|org|organization)_[0-9A-Z]{26}/g, '$1_<redacted>');
const file = path.join(root, '.dev/captures/dsync/workos-deactivated-reads.json');
fs.writeFileSync(file, JSON.stringify(JSON.parse(s), null, 2) + '\n');
console.log('wrote', path.relative(root, file));
