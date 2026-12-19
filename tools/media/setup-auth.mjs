// A fresh start for the sign-in methods video (record-auth.mjs): env-demo as "Sign-in demo"
// (setup-feature.mjs) with Acme and two members with passwords, Dana and Jordan, and the stack's Mailpit for the
// emailed codes. Run again before each recording.
//   node tools/media/setup-auth.mjs
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { kc } from '../../stack/setup/kc.mjs';
import { D, freshEnvironment, wos } from './setup-feature.mjs';

export const PASSWORD = 'correct horse battery staple';
export const DANA = { email: 'dana@kestrel.test', first: 'Dana', last: 'Lee' };
export const JORDAN = { email: 'jordan@kestrel.test', first: 'Jordan', last: 'Reyes' };
export const SAM = { email: 'sam@kestrel.test', first: 'Sam', last: 'Okafor' };

export async function setup() {
  const env = await freshEnvironment('Sign-in demo');
  const org = await wos(env.apiKey, 'POST', '/organizations', { name: 'Acme', domain_data: [{ domain: 'acme-demo.com', state: 'verified' }] });
  const dana = await wos(env.apiKey, 'POST', '/user_management/users', { email: DANA.email, password: PASSWORD, first_name: DANA.first, last_name: DANA.last, email_verified: true });
  await wos(env.apiKey, 'POST', '/user_management/organization_memberships', { user_id: dana.id, organization_id: org.id });
  const jordan = await wos(env.apiKey, 'POST', '/user_management/users', { email: JORDAN.email, password: PASSWORD, first_name: JORDAN.first, last_name: JORDAN.last, email_verified: true });
  await wos(env.apiKey, 'POST', '/user_management/organization_memberships', { user_id: jordan.id, organization_id: org.id });
  // the passkey prompt after sign-in starts off: the video turns it on
  await kc('PUT', `${D}/settings/passkeys`, { enabled: true, progressive_enrollment: false });
  const out = new URL('../../local/media/auth/', import.meta.url);
  mkdirSync(out, { recursive: true });
  writeFileSync(new URL('setup.json', out), JSON.stringify({ org: org.id, dana: dana.id }, null, 2));
  console.log(`env-demo ready as Sign-in demo: Acme ${org.id}`);
  return { env, org, dana };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) await setup();
