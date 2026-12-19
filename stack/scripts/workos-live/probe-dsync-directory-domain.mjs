// Directory Sync (plan §6, 19 Dec 2026): what WorkOS's directory routes answer for a directory whose
// organization has a domain. Adds a pending domain to the generic test directory's organization
// (local/workos-scim-test.dir), reads the directory (list, single read, the `domain` filter), then
// puts the organization's domains back as they were. Writes
// .dev/captures/dsync/workos-directory-domain.json, ids redacted.
//   node stack/scripts/workos-live/probe-dsync-directory-domain.mjs
import fs from 'node:fs';
import path from 'node:path';
import { root, requireKey, redact, get, put, tag } from './lib.mjs';

requireKey();
const [directoryId] = fs.readFileSync(path.join(root, 'local/workos-scim-test.dir'), 'utf8').trim().split(/\s+/);
const dir = await get(`/directories/${directoryId}`);
const orgId = dir.body.organization_id;
const org = await get(`/organizations/${orgId}`);
const original = (org.body.domains || []).map((d) => ({ domain: d.domain, state: d.state }));
const domain = `dsync-probe-${tag()}.example.com`;
const rec = { before: { directory: dir.body, organization_domains: org.body.domains } };
const add = await put(`/organizations/${orgId}`, { domain_data: [...original, { domain, state: 'pending' }] });
rec.add = { status: add.status, domains: add.body?.domains };
try {
  rec.single = (await get(`/directories/${directoryId}`)).body;
  const list = await get(`/directories?organization_id=${orgId}`);
  rec.list = list.body;
  rec.by_domain = (await get(`/directories?domain=${encodeURIComponent(domain)}`)).body;
  rec.by_domain_status = (await get(`/directories?domain=${encodeURIComponent(domain)}`)).status;
} finally {
  const back = await put(`/organizations/${orgId}`, { domain_data: original });
  rec.restore = { status: back.status, domains: back.body?.domains };
}
const out = path.join(root, '.dev/captures/dsync/workos-directory-domain.json');
const names = new Map();
const scrubbed = JSON.stringify(redact(rec), null, 2)
  .split(dir.body.external_key).join('<key>')
  .replace(/(directory|org_domain|org)_[0-9A-Z]{26}/g, (m, k) => {
    if (!names.has(m)) names.set(m, `${k}_<${names.size + 1}>`);
    return names.get(m);
  });
fs.writeFileSync(out, scrubbed + '\n');
console.log(scrubbed);
