// A fresh start for the organizations video (record-orgs.mjs): env-demo as "Organizations demo"
// (setup-feature.mjs) with Acme (acme-demo.com verified) and Globex; Dana a member of both; Lee, a
// user on Acme's domain who is not yet a member, for automatic membership. Run again before each
// recording.
//   node tools/media/setup-orgs.mjs
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { kc } from '../../stack/setup/kc.mjs';
import { D, freshEnvironment, wos } from './setup-feature.mjs';

export const PASSWORD = 'correct horse battery staple';
export const DANA = { email: 'dana@kestrel.test', first: 'Dana', last: 'Lee' };
export const LEE = { email: 'lee@acme-demo.com', first: 'Lee', last: 'Park' };
export const RILEY = { email: 'riley@kestrel.test', first: 'Riley', last: 'Chen' };

export async function setup() {
  const env = await freshEnvironment('Organizations demo');
  const acme = await wos(env.apiKey, 'POST', '/organizations', { name: 'Acme', domain_data: [{ domain: 'acme-demo.com', state: 'verified' }] });
  const globex = await wos(env.apiKey, 'POST', '/organizations', { name: 'Globex' });
  const user = (u) => wos(env.apiKey, 'POST', '/user_management/users', { email: u.email, password: PASSWORD, first_name: u.first, last_name: u.last, email_verified: true });
  // an environment starts with Member only; the video gives Riley Admin
  await kc('POST', `${D}/roles`, { name: 'Admin', slug: 'admin', description: 'Manages the organization' });
  const dana = await user(DANA);
  await wos(env.apiKey, 'POST', '/user_management/organization_memberships', { user_id: dana.id, organization_id: acme.id });
  await wos(env.apiKey, 'POST', '/user_management/organization_memberships', { user_id: dana.id, organization_id: globex.id });
  await user(LEE);
  // the passkey prompt would interrupt every sign-in in the video
  await kc('PUT', `${D}/settings/passkeys`, { enabled: true, progressive_enrollment: false });
  const out = new URL('../../local/media/orgs/', import.meta.url);
  mkdirSync(out, { recursive: true });
  writeFileSync(new URL('setup.json', out), JSON.stringify({ acme: acme.id, globex: globex.id, dana: dana.id }, null, 2));
  console.log(`env-demo ready as Organizations demo: Acme ${acme.id}, Globex ${globex.id}`);
  return { env, acme, globex, dana };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) await setup();
