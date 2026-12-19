// A fresh start for the branding video (record-branding.mjs): env-demo as "Branding demo"
// (setup-feature.mjs) with its default look, Acme and Dana. The video brands it as Kestrel with
// tools/media/assets/kestrel-logo.png. Run again before each recording.
//   node tools/media/setup-branding.mjs
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { kc } from '../../stack/setup/kc.mjs';
import { D, freshEnvironment, wos } from './setup-feature.mjs';

export const PASSWORD = 'correct horse battery staple';
export const DANA = { email: 'dana@kestrel.test', first: 'Dana', last: 'Lee' };
export const LOGO = fileURLToPath(new URL('assets/kestrel-logo.png', import.meta.url));

export async function setup() {
  const env = await freshEnvironment('Branding demo');
  const acme = await wos(env.apiKey, 'POST', '/organizations', { name: 'Acme', domain_data: [{ domain: 'acme-demo.com', state: 'verified' }] });
  const dana = await wos(env.apiKey, 'POST', '/user_management/users', { email: DANA.email, password: PASSWORD, first_name: DANA.first, last_name: DANA.last, email_verified: true });
  await wos(env.apiKey, 'POST', '/user_management/organization_memberships', { user_id: dana.id, organization_id: acme.id });
  await kc('PUT', `${D}/settings/passkeys`, { enabled: true, progressive_enrollment: false });
  const out = new URL('../../local/media/branding/', import.meta.url);
  mkdirSync(out, { recursive: true });
  writeFileSync(new URL('setup.json', out), JSON.stringify({ acme: acme.id, dana: dana.id }, null, 2));
  console.log(`env-demo ready as Branding demo: Acme ${acme.id}`);
  return { env, acme, dana };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) await setup();
