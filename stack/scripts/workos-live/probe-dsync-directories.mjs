// Live probe (Directory Sync plan §6, P4.1): what WorkOS's directory routes answer. Read-only: lists
// and gets the directories of the environment (the test directories of local/workos-scim-*.dir),
// with each filter, paging and the 404s. Never deletes a directory.
//   node stack/scripts/workos-live/probe-dsync-directories.mjs
// Writes .dev/captures/dsync/workos-directories.json with every directory and organization id
// replaced by a placeholder.
import path from 'node:path';
import { fileURLToPath } from 'node:url';

// lib.mjs reads the capture directory when it loads
process.env.WORKOS_CAPTURE_DIR ||= path.resolve(
  path.dirname(fileURLToPath(import.meta.url)),
  '../../../.dev/captures/dsync',
);
const { requireKey, get, capture } = await import('./lib.mjs');

requireKey();

const names = new Map();
const ph = (s) =>
  s.replace(/(directory|org)_[0-9A-Z]{26}/g, (m, k) => {
    if (!names.has(m)) names.set(m, `${k}_<${names.size + 1}>`);
    return names.get(m);
  });
const scrub = (x) => JSON.parse(ph(JSON.stringify(x)).replace(/"external_key":"[^"]*"/g, '"external_key":"<key>"'));

const rec = {};
const page = async (label, q) => {
  const r = await get(q);
  rec[label] = {
    request: 'GET ' + q,
    status: r.status,
    ...(r.status === 200
      ? { ids: r.body.data.map((d) => d.id), list_metadata: r.body.list_metadata }
      : { body: r.body }),
  };
  return r;
};

const all = await get('/directories?order=asc&limit=100');
const dirs = all.body.data;
rec.list = {
  request: 'GET /directories?order=asc&limit=100',
  status: all.status,
  keys: Object.keys(all.body),
  data: dirs,
  listMetadata: all.body.listMetadata,
};
await page('list_default', '/directories');
await page('list_normal', '/directories?order=normal');

// paging: WorkOS's cursors on this list
await page('desc_limit_1', '/directories?limit=1');
await page('asc_limit_1', '/directories?order=asc&limit=1');
await page('desc_limit_2', '/directories?limit=2');
const mid = dirs[1]?.id;
if (mid) {
  await page('desc_after_mid', `/directories?limit=10&after=${mid}`);
  await page('desc_before_mid', `/directories?limit=10&before=${mid}`);
  await page('asc_after_mid', `/directories?order=asc&limit=10&after=${mid}`);
  await page('asc_before_mid', `/directories?order=asc&limit=10&before=${mid}`);
  await page('desc_after_mid_limit_1', `/directories?limit=1&after=${mid}`);
  await page('desc_before_mid_limit_1', `/directories?limit=1&before=${mid}`);
}
const first = dirs[0]?.id, last = dirs.at(-1)?.id;
if (first) {
  await page('desc_after_oldest', `/directories?limit=10&after=${first}`);
  await page('desc_before_newest', `/directories?limit=10&before=${last}`);
}
await page('after_unknown', '/directories?after=directory_01AAAAAAAAAAAAAAAAAAAAAAAA');
await page('before_unknown', '/directories?before=directory_01AAAAAAAAAAAAAAAAAAAAAAAA');
await page('after_malformed', '/directories?after=x');

// validation
for (const [label, q] of [
  ['limit_0', 'limit=0'],
  ['limit_negative', 'limit=-1'],
  ['limit_text', 'limit=abc'],
  ['limit_101', 'limit=101'],
  ['limit_1000', 'limit=1000'],
  ['order_unknown', 'order=sideways'],
  ['both_cursors', 'after=x&before=y'],
]) await page(label, '/directories?' + q);

// filters
if (dirs[0]) {
  const d = dirs.at(-1);
  await page('organization_id', '/directories?organization_id=' + d.organization_id);
  await page('organization_id_unknown', '/directories?organization_id=org_01AAAAAAAAAAAAAAAAAAAAAAAA');
  await page('organization_id_malformed', '/directories?organization_id=nope');
  for (const [label, s] of [
    ['search_word_lower', d.name.split(' ').pop().toLowerCase()],
    ['search_infix', d.name.slice(1, 5)],
    ['search_two_words', d.name.split(' ').slice(-2).join(' ')],
    ['search_type_word', 'azure'],
    ['search_none', 'zzzznomatch'],
    ['search_org_id', d.organization_id],
  ]) await page(label, '/directories?search=' + encodeURIComponent(s));
  await page('domain_unmatched', '/directories?domain=example.com');
  const one = await get('/directories/' + d.id);
  rec.get = { request: 'GET /directories/{id}', status: one.status, keys: Object.keys(one.body), body: one.body };
  const org = await get('/organizations/' + d.organization_id);
  rec.organization_domain_count = (org.body.domains || []).length;
}
for (const [label, id] of [
  ['get_unknown', 'directory_01AAAAAAAAAAAAAAAAAAAAAAAA'],
  ['get_malformed', 'nope'],
]) {
  const r = await get('/directories/' + id);
  rec[label] = { request: 'GET /directories/' + id, status: r.status, body: r.body };
}

const out = scrub(rec);
capture('workos-directories', out);
console.log(JSON.stringify(out, null, 1));
