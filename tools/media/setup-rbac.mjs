// A fresh start for the roles and permissions video (record-rbac.mjs): env-demo as "Roles demo"
// (setup-feature.mjs) with the permissions projects:read and projects:write, the roles Member
// (projects:read, the default) and Admin (both), and Acme with two members, Dana and Riley. The
// video creates billing:manage and Acme's own Finance role. Run again before each recording.
//   node tools/media/setup-rbac.mjs
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { kc } from '../../stack/setup/kc.mjs';
import { D, freshEnvironment, wos } from './setup-feature.mjs';

export const PASSWORD = 'correct horse battery staple';
export const DANA = { email: 'dana@kestrel.test', first: 'Dana', last: 'Lee' };
export const RILEY = { email: 'riley@kestrel.test', first: 'Riley', last: 'Chen' };

export async function setup() {
  const env = await freshEnvironment('Roles demo');
  await kc('POST', `${D}/permissions`, { name: 'View projects', slug: 'projects:read', description: 'See the projects of the organization' });
  await kc('POST', `${D}/permissions`, { name: 'Edit projects', slug: 'projects:write', description: 'Create and change projects' });
  await kc('PUT', `${D}/roles/member`, { permissions: ['projects:read'] });
  await kc('POST', `${D}/roles`, { name: 'Admin', slug: 'admin', description: 'Manages the organization', permissions: ['projects:read', 'projects:write'] });
  const acme = await wos(env.apiKey, 'POST', '/organizations', { name: 'Acme', domain_data: [{ domain: 'acme-demo.com', state: 'verified' }] });
  const ids = {};
  for (const [k, u] of Object.entries({ dana: DANA, riley: RILEY })) {
    const made = await wos(env.apiKey, 'POST', '/user_management/users', { email: u.email, password: PASSWORD, first_name: u.first, last_name: u.last, email_verified: true });
    await wos(env.apiKey, 'POST', '/user_management/organization_memberships', { user_id: made.id, organization_id: acme.id });
    ids[k] = made.id;
  }
  // the passkey prompt would interrupt every sign-in in the video
  await kc('PUT', `${D}/settings/passkeys`, { enabled: true, progressive_enrollment: false });
  const out = new URL('../../local/media/rbac/', import.meta.url);
  mkdirSync(out, { recursive: true });
  writeFileSync(new URL('setup.json', out), JSON.stringify({ acme: acme.id, ...ids }, null, 2));
  console.log(`env-demo ready as Roles demo: Acme ${acme.id}`);
  return { env, acme };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) await setup();
