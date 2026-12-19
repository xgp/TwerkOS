// Directory Sync (19 Dec 2026): `userName eq` filters on a directory's SCIM `/Users`, the same cases
// against WorkOS's generic test directory and a TwerkOS directory on the stack, so the two can be
// compared (Metatavu answers `userName eq` from the Keycloak username, D-109). On the stack the
// cases also run on Phase Two's own SCIM URL (`/realms/{realm}/scim/v2/organizations/{orgId}`),
// and one user goes through create, read, PATCH and DELETE there, read back through WorkOS's URL
// and the WorkOS API.
//
//   node stack/scripts/workos-live/probe-dsync-username-filter.mjs workos   # needs .env and local/workos-scim-test.*
//   node stack/scripts/workos-live/probe-dsync-username-filter.mjs stack    # needs bin/poc up && bin/poc setup
//
// Writes .dev/captures/dsync/workos-username-filter.json or
// conformance/evidence/twerkos/directory-sync/username-filter.json, secrets redacted. Deletes the
// users it made; on the stack, the directory too.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '../../..');
const TARGET = process.argv[2] === 'stack' ? 'stack' : 'workos';
const t = Math.random().toString(36).slice(2, 8);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let target; // { urls: {label: scimBase}, token, apiBase, apiKey, directoryId, secrets, cleanup }
if (TARGET === 'workos') {
  const lib = await import('./lib.mjs');
  lib.requireKey();
  const [directoryId, scimUrl] = fs
    .readFileSync(path.join(root, 'local/workos-scim-test.dir'), 'utf8').trim().split(/\s+/);
  const token = fs.readFileSync(path.join(root, 'local/workos-scim-test.token'), 'utf8').trim();
  target = {
    urls: { workos: scimUrl.replace(/\/+$/, '') }, token, apiBase: lib.BASE, apiKey: lib.KEY, directoryId,
    secrets: [lib.KEY, token, scimUrl.replace(/\/+$/, '').split('/').pop()], cleanup: async () => {},
  };
} else {
  const { kc, KC } = await import('../../setup/kc.mjs');
  const env = JSON.parse(fs.readFileSync(path.join(root, 'local/stack.json'), 'utf8')).envs['env-c'];
  const api = async (method, p, body) => {
    const r = await fetch(env.origin + p, {
      method, headers: { authorization: `Bearer ${env.apiKey}`, ...(body ? { 'content-type': 'application/json' } : {}) },
      body: body ? JSON.stringify(body) : undefined,
    });
    const text = await r.text();
    let out = null;
    try { out = text ? JSON.parse(text) : null; } catch { out = text; }
    return { status: r.status, body: out };
  };
  const org = (await api('POST', '/organizations', { name: `userName filter probe ${t}` })).body;
  const dashboard = `/admin/realms/${env.realm}/workos/dashboard`;
  const d = await kc('POST', `${dashboard}/organizations/${org.id}/directory`, { name: `userName probe ${t}`, type: 'generic scim v2.0' });
  const token = (await kc('POST', `${dashboard}/directories/${d.id}/tokens`)).value;
  const internal = (await kc('GET', `/realms/${env.realm}/orgs?search=${encodeURIComponent(org.name)}`))
    .find((o) => o.name === org.name).id;
  target = {
    urls: {
      workos: `${env.origin}/scim/v2.0/${d.external_key}`,
      phasetwo: `${KC}/realms/${env.realm}/scim/v2/organizations/${internal}`,
    },
    token, apiBase: env.origin, apiKey: env.apiKey, directoryId: d.id,
    secrets: [env.apiKey, token, d.external_key],
    cleanup: async () => {
      const del = await api('DELETE', `/directories/${d.id}`);
      const odel = await api('DELETE', `/organizations/${org.id}`);
      return { directory: del.status, organization: odel.status };
    },
  };
}

async function scim(base, method, p, body) {
  for (;;) {
    const r = await fetch(base + p, {
      method,
      headers: {
        authorization: `Bearer ${target.token}`, accept: 'application/scim+json',
        ...(body === undefined ? {} : { 'content-type': 'application/scim+json' }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    if (r.status === 429) { await sleep(Number(r.headers.get('retry-after') || 1) * 1000); continue; }
    const text = await r.text();
    let json;
    try { json = JSON.parse(text); } catch { json = text || undefined; }
    return { status: r.status, body: json };
  }
}
async function api(p) {
  const r = await fetch(target.apiBase + p, { headers: { authorization: `Bearer ${target.apiKey}` } });
  return { status: r.status, body: await r.json().catch(() => null) };
}

const user = (userName, email) => ({
  schemas: ['urn:ietf:params:scim:schemas:core:2.0:User'],
  userName, externalId: crypto.randomUUID(), active: true,
  name: { givenName: 'Filter', familyName: 'Probe' },
  emails: [{ value: email, primary: true, type: 'work' }],
});

const A = `uf-a-${t}@example.com`;
const B = `uf-b-${t}`; const Bemail = `uf-b-${t}@example.com`;
const C = `Uf-C-${t}@Example.com`;
const rec = { target: TARGET, at: new Date().toISOString(), created: {}, filters: {}, phasetwo_lifecycle: null };
const made = [];
const main = target.urls.workos;
try {
  for (const [k, u] of [['A', user(A, A)], ['B', user(B, Bemail)], ['C', user(C, C.toLowerCase())]]) {
    const r = await scim(main, 'POST', '/Users', u);
    rec.created[k] = { userName: u.userName, status: r.status, userName_back: r.body?.userName };
    if (r.status === 201) made.push(r.body.id);
  }
  const cases = {
    'A exact': A, 'A upper case': A.toUpperCase(), 'B (not an address)': B, "B's email": Bemail,
    'C exact (mixed case)': C, 'C lower case': C.toLowerCase(), unknown: `nobody-${t}@example.com`,
  };
  for (const [label, base] of Object.entries(target.urls)) {
    rec.filters[label] = {};
    for (const [name, v] of Object.entries(cases)) {
      const r = await scim(base, 'GET', `/Users?filter=${encodeURIComponent(`userName eq "${v}"`)}`);
      rec.filters[label][name] = {
        status: r.status, totalResults: r.body?.totalResults,
        userNames: (r.body?.Resources || []).map((x) => x.userName),
      };
    }
  }
  if (target.urls.phasetwo) {
    const p2 = target.urls.phasetwo;
    const D = `uf-d-${t}@example.com`;
    const steps = {};
    const c = await scim(p2, 'POST', '/Users', user(D, D));
    steps.create = { status: c.status, id_prefix: String(c.body?.id).replace(/_.*/, '_'), location_base: String(c.body?.meta?.location).includes('/scim/v2/organizations/') ? 'phasetwo' : c.body?.meta?.location };
    const id = c.body?.id;
    steps.read_workos_url = (await scim(main, 'GET', `/Users/${id}`)).status;
    steps.read_phasetwo_url = (await scim(p2, 'GET', `/Users/${id}`)).status;
    const p = await scim(p2, 'PATCH', `/Users/${id}`, {
      schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
      Operations: [{ op: 'replace', path: 'name.givenName', value: 'Patched' }],
    });
    steps.patch = { status: p.status, givenName: p.body?.name?.givenName };
    await sleep(1500);
    const du = await api(`/directory_users?directory=${target.directoryId}&limit=100`);
    const row = (du.body?.data || []).find((x) => x.email === D);
    steps.api_directory_user = row ? { first_name: row.first_name, state: row.state } : null;
    steps.delete = (await scim(p2, 'DELETE', `/Users/${id}`)).status;
    steps.read_after_delete = (await scim(main, 'GET', `/Users/${id}`)).status;
    const ev = await api(`/events?events=dsync.user.created,dsync.user.updated,dsync.user.deleted&limit=100`);
    steps.events = (ev.body?.data || []).filter((e) => e.data?.email === D).map((e) => e.event);
    rec.phasetwo_lifecycle = steps;
  }
} finally {
  for (const id of made) await scim(main, 'DELETE', `/Users/${id}`);
  rec.cleanup = await target.cleanup();
}
let s = JSON.stringify(rec, null, 2);
for (const x of target.secrets.filter(Boolean)) s = s.split(x).join('<redacted>');
const out = TARGET === 'workos'
  ? path.join(root, '.dev/captures/dsync/workos-username-filter.json')
  : path.join(root, 'conformance/evidence/twerkos/directory-sync/username-filter.json');
fs.writeFileSync(out, s.replace(/(directory|org)_[0-9A-Z]{26}/g, '$1_<id>') + '\n');
console.log(s);
