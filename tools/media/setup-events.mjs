// A fresh start for the events and webhooks video (record-events.mjs): env-demo as "Events demo"
// (setup-feature.mjs, which also allows plain HTTP endpoints and retries after 2, 4 and 8 seconds)
// with Acme and Dana. The video makes the webhook endpoint, Kestrel's (kestrel-webhooks.mjs).
// Run again before each recording.
//   node tools/media/setup-events.mjs
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { kc } from '../../stack/setup/kc.mjs';
import { D, freshEnvironment, wos } from './setup-feature.mjs';

export const PASSWORD = 'correct horse battery staple';
export const DANA = { email: 'dana@kestrel.test', first: 'Dana', last: 'Lee' };
/** Kestrel's webhook endpoint as Keycloak reaches it, and as the browser does. */
export const HOOK = 'http://host.docker.internal:3011/webhooks';
export const HOOK_PAGE = 'http://localhost:3011';

export async function setup() {
  const env = await freshEnvironment('Events demo');
  const acme = await wos(env.apiKey, 'POST', '/organizations', { name: 'Acme', domain_data: [{ domain: 'acme-demo.com', state: 'verified' }] });
  const dana = await wos(env.apiKey, 'POST', '/user_management/users', { email: DANA.email, password: PASSWORD, first_name: DANA.first, last_name: DANA.last, email_verified: true });
  await wos(env.apiKey, 'POST', '/user_management/organization_memberships', { user_id: dana.id, organization_id: acme.id });
  await kc('PUT', `${D}/settings/passkeys`, { enabled: true, progressive_enrollment: false });
  const out = new URL('../../local/media/events/', import.meta.url);
  mkdirSync(out, { recursive: true });
  writeFileSync(new URL('setup.json', out), JSON.stringify({ acme: acme.id, dana: dana.id, apiKey: env.apiKey }, null, 2));
  console.log(`env-demo ready as Events demo: Acme ${acme.id}`);
  return { env, acme, dana };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) await setup();
