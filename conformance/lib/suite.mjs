// What every next-scope suite shares: an environment handle with a wire log, evidence paths, raw calls for
// what the SDK does not expose, and Keycloak / Phase Two admin calls for the "out of band" cases.
import { mkdirSync, writeFileSync } from 'node:fs';
import { environment, EVIDENCE, uniqueEmail, PASSWORD } from './env.mjs';
import { Wire, redact } from './wire.mjs';
export { kc, userId as kcUserId } from '../../stack/setup/kc.mjs';

export function suite(dir) {
  const ev = (name) => new URL(`${dir}/${name}.json`, EVIDENCE);
  return {
    ev,
    async setup(name, envName = 'env-a') {
      const wire = new Wire();
      const env = await environment(envName, { wire });
      const notes = [];
      return { env, wire, w: env.workos, um: env.workos.userManagement, note: (n) => wire.note(n), notes,
        raw: (method, path, opts) => raw(env, wire, method, path, opts), save: () => wire.save(ev(name)) };
    },
    save(name, data) { mkdirSync(new URL(`${dir}/`, EVIDENCE), { recursive: true }); writeFileSync(ev(name), JSON.stringify(redact(data), null, 2)); },
  };
}

/** A request to the environment's API with its key, recorded in the wire log. Returns { status, body, headers }. */
export async function raw(env, wire, method, path, { body, headers = {}, key = env.apiKey, redirect = 'manual' } = {}) {
  const res = await wire.fetchFn(`${env.origin}${path}`, { method, redirect,
    headers: { ...(key ? { authorization: `Bearer ${key}` } : {}), ...(body !== undefined ? { 'content-type': 'application/json' } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await res.text();
  let parsed = text; try { parsed = JSON.parse(text); } catch { /* not JSON */ }
  return { status: res.status, body: parsed, headers: res.headers };
}

let n = 0;
export const tag = () => `${Date.now().toString(36)}${(n++).toString(36)}`;
export async function newUser(um, { verified = true, password = PASSWORD, prefix = 'ns', ...rest } = {}) {
  return um.createUser({ email: uniqueEmail(prefix), password, emailVerified: verified, ...rest });
}
/** The error an SDK call throws, with its HTTP status and WorkOS code checked. */
export async function fails(fn, status, code) {
  let e;
  try { await fn(); } catch (x) { e = x; }
  if (!e) throw new Error(`expected a ${status} ${code ?? ''} error`);
  const got = e.rawData?.code ?? e.code ?? e.rawData?.error ?? e.error;
  if (e.status !== status || (code && got !== code)) throw new Error(`expected ${status} ${code ?? ''}, got ${e.status} ${got} ${JSON.stringify(e.rawData ?? e.message)}`);
  return e;
}
export const claims = (token) => JSON.parse(Buffer.from(token.split('.')[1], 'base64url'));
