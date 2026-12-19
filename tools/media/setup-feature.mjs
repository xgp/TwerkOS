// The environment the feature videos start from (record-sso.mjs and the others): env-demo, served on
// https://env-demo.localhost:8443 (stack/Caddyfile), made again from nothing with the name the video
// shows, the demo app (demo-app.mjs, http://localhost:3010) as its application, an API key, email
// through the stack's Mailpit, and the local settings the stack's own environments use.
//   import { freshEnvironment, wos } from './setup-feature.mjs';
//   const env = await freshEnvironment('SSO demo');     // writes local/media/demo-env.json
import { mkdirSync, writeFileSync } from 'node:fs';
import { kc, KC } from '../../stack/setup/kc.mjs';

export const REALM = 'env-demo';
export const HOST = 'env-demo.localhost';
export const ORIGIN = `https://${HOST}:8443`;
export const APP = 'http://localhost:3010';
export const CLIENT_ID = 'client_01TWERK0SDEM00000000000DEM';
export const D = `/admin/realms/${REALM}/workos/dashboard`;
export const W = `/admin/realms/${REALM}/workos`;
const OUT = new URL('../../local/media/', import.meta.url);

/** The WorkOS API of env-demo, on Keycloak's direct port with the environment's host forwarded. */
export async function wos(key, method, path, body, { ok = [200, 201, 202, 204] } = {}) {
  const r = await fetch(`${KC}/realms/${REALM}/workos${path}`, { method,
    headers: { authorization: `Bearer ${key}`, 'x-forwarded-host': HOST, 'x-forwarded-proto': 'https', 'x-forwarded-port': '8443', ...(body ? { 'content-type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined });
  const text = await r.text();
  if (!ok.includes(r.status)) throw new Error(`${method} ${path} -> ${r.status} ${text.slice(0, 300)}`);
  return text ? JSON.parse(text) : null;
}

export async function freshEnvironment(name, { settings = {} } = {}) {
  await kc('DELETE', `/admin/realms/${REALM}`, undefined, { ok: [204, 404] });
  await kc('POST', '/admin/realms/master/workos/environments', { name, type: 'production', hostname: HOST, origin: ORIGIN, realm: REALM }, { ok: [201] });
  const realm = await kc('GET', `/admin/realms/${REALM}`);
  await kc('PUT', `/admin/realms/${REALM}`, { ...realm, smtpServer: { host: 'mailpit', port: '1025', from: 'noreply@env-demo.localhost', fromDisplayName: name } });
  await kc('PUT', `${W}/config`, { config: { 'webhooks.allow-http': 'true', 'webhooks.retry-seconds': '2,4,8', 'dns-resolver': 'dns://host.docker.internal:5354', ...settings } });
  await kc('POST', `${W}/applications`, {
    client_id: CLIENT_ID, name: 'Demo app',
    redirect_uris: [`${APP}/callback`], logout_redirect_uris: [`${APP}/`], initiate_login_uri: `${APP}/login`,
  });
  const apiKey = (await kc('POST', `${W}/api-keys`, { name: 'demo app' })).value;
  const env = { realm: REALM, name, origin: ORIGIN, host: HOST, clientId: CLIENT_ID, apiKey, app: APP };
  mkdirSync(OUT, { recursive: true });
  writeFileSync(new URL('demo-env.json', OUT), JSON.stringify(env, null, 2));
  return env;
}
