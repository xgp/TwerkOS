// A fresh start for the SSO video (record-sso.mjs): env-demo as "SSO demo" (setup-feature.mjs) with
// Acme, which owns acme-demo.com (verified), and Dana, a password user of the app. The customer's IdP
// is the stack's corporate IdP stand-in, the Keycloak realm `corp` on https://idp.localhost:8443,
// with Acme's employees as its users; idpApp() adds the SAML app the IT admin makes there, once the
// wizard has shown its ACS URL. Run again before each recording.
//   node tools/media/setup-sso.mjs
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { kc, createUser, userId } from '../../stack/setup/kc.mjs';
import { freshEnvironment, wos, ORIGIN, REALM } from './setup-feature.mjs';

export const PASSWORD = 'correct horse battery staple';
export const EMPLOYEES = [
  { email: 'maya@acme-demo.com', first: 'Maya', last: 'Chen' },
  { email: 'jordan@acme-demo.com', first: 'Jordan', last: 'Reyes' },
];
export const DANA = { email: 'dana@kestrel.test', first: 'Dana', last: 'Lee' };
export const METADATA_URL = 'http://idp.localhost:8080/realms/corp/protocol/saml/descriptor';
const ENTITY_ID = `${ORIGIN}/realms/${REALM}`;

async function removeIdpApp() {
  const found = await kc('GET', `/admin/realms/corp/clients?clientId=${encodeURIComponent(ENTITY_ID)}`);
  for (const c of found) await kc('DELETE', `/admin/realms/corp/clients/${c.id}`);
}

/** The SAML app in the customer's IdP, with the wizard's ACS URL and entity ID, sending email and names. */
export async function idpApp(acs) {
  await removeIdpApp();
  const attr = (name) => ({ name, protocol: 'saml', protocolMapper: 'saml-user-property-mapper', config: { 'user.attribute': name, 'attribute.name': name, 'attribute.nameformat': 'Basic' } });
  await kc('POST', '/admin/realms/corp/clients', {
    clientId: ENTITY_ID, name: 'Kestrel', protocol: 'saml', enabled: true, frontchannelLogout: true, redirectUris: [acs],
    attributes: { saml_assertion_consumer_url_post: acs, 'saml.server.signature': 'true', 'saml.client.signature': 'false', 'saml.assertion.signature': 'true', saml_name_id_format: 'email', 'saml.force.name.id.format': 'true' },
    protocolMappers: ['username', 'email', 'firstName', 'lastName'].map(attr),
  });
}

export async function setup() {
  const env = await freshEnvironment('SSO demo');
  const org = await wos(env.apiKey, 'POST', '/organizations', { name: 'Acme', domain_data: [{ domain: 'acme-demo.com', state: 'verified' }] });
  const dana = await wos(env.apiKey, 'POST', '/user_management/users', { email: DANA.email, password: PASSWORD, first_name: DANA.first, last_name: DANA.last, email_verified: true });
  await wos(env.apiKey, 'POST', '/user_management/organization_memberships', { user_id: dana.id, organization_id: org.id });
  await removeIdpApp();
  for (const u of EMPLOYEES) {
    const id = await userId('corp', u.email);
    if (id) await kc('DELETE', `/admin/realms/corp/users/${id}`);
    await createUser('corp', { ...u, password: PASSWORD });
  }
  const out = new URL('../../local/media/sso/', import.meta.url);
  mkdirSync(out, { recursive: true });
  writeFileSync(new URL('setup.json', out), JSON.stringify({ org: org.id }, null, 2));
  console.log(`env-demo ready as SSO demo: Acme ${org.id}`);
  return { env, org };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) await setup();
