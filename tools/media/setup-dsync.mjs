// A fresh start for the Directory Sync video (record-dsync.mjs): a new environment, Directory Sync
// demo (env-ds, https://env-ds.localhost:8443), with Acme, which owns acme-demo.com (verified), and an
// Admin role beside the default Member. Run again before each recording.
//   node tools/media/setup-dsync.mjs
// Writes local/media/dsync/setup.json: the organization's id.
import { mkdirSync, writeFileSync } from 'node:fs';
import { kc } from '../../stack/setup/kc.mjs';

const REALM = 'env-ds';
const ORIGIN = 'https://env-ds.localhost:8443';
const D = `/admin/realms/${REALM}/workos/dashboard`;
const OUT = new URL('../../local/media/dsync/', import.meta.url);

await kc('DELETE', `/admin/realms/${REALM}`, undefined, { ok: [204, 404] });
await kc('POST', '/admin/realms/master/workos/environments', { name: 'Directory Sync demo', type: 'production', hostname: 'env-ds.localhost', origin: ORIGIN, realm: REALM }, { ok: [201] });
const org = await kc('POST', `${D}/organizations`, { name: 'Acme', domain: 'acme-demo.com' });
await kc('POST', `${D}/roles`, { name: 'Admin', slug: 'admin' });
await kc('PUT', `${D}/roles-priority`, { slugs: ['admin', 'member'] });
mkdirSync(OUT, { recursive: true });
writeFileSync(new URL('setup.json', OUT), JSON.stringify({ realm: REALM, origin: ORIGIN, org: org.id }, null, 2));
console.log(`env-ds ready: Acme ${org.id}`);
