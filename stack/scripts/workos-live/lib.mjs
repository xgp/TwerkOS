// Shared helpers for the live WorkOS probes of the migration work (.dev/migration-implementation-plan.md
// Phase 0). They read the key from the repository's .env (and the client ID from local/workos-real.env),
// never print either, and write trimmed, redacted captures under .dev/captures/migration/.
//
// These scripts write to the WorkOS account they are given (to seed what they observe). Point them only
// at a disposable development environment. The extension itself never writes to WorkOS.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
export const root = path.resolve(here, '../../..');
export const captureDir = process.env.WORKOS_CAPTURE_DIR || path.join(root, '.dev/captures/migration');

function readEnv(file) {
  const out = {};
  if (!fs.existsSync(file)) return out;
  for (const line of fs.readFileSync(file, 'utf8').split('\n')) {
    const m = line.match(/^\s*([A-Z_][A-Z0-9_]*)\s*=\s*(.*)\s*$/);
    if (m) out[m[1]] = m[2].replace(/^['"]|['"]$/g, '');
  }
  return out;
}

const env = { ...readEnv(path.join(root, 'local/workos-real.env')), ...readEnv(path.join(root, '.env')) };
export const KEY = process.env.WORKOS_API_KEY || env.WORKOS_API_KEY;
export const CLIENT_ID = process.env.WORKOS_CLIENT_ID || env.WORKOS_CLIENT_ID;
export const BASE = process.env.WORKOS_BASE_URL || 'https://api.workos.com';

export function requireKey() {
  if (!KEY) {
    console.log('WORKOS_API_KEY is not set (.env): skipping the live WorkOS probes.');
    process.exit(0);
  }
}

// Values that identify the account: replaced before anything is written or printed.
const secrets = () => [KEY, CLIENT_ID].filter(Boolean);
export function redact(value) {
  let s = typeof value === 'string' ? value : JSON.stringify(value);
  for (const x of secrets()) s = s.split(x).join('<redacted>');
  s = s.replace(/environment_[0-9A-Z]{26}/g, 'environment_<redacted>');
  s = s.replace(/client_[0-9A-Z]{26}/g, 'client_<redacted>');
  s = s.replace(/project_[0-9A-Z]{26}/g, 'project_<redacted>');
  s = s.replace(/"(access_token|refresh_token|token|secret|pending_authentication_token|accept_invitation_url|verification_token)":"[^"]*"/g, '"$1":"<redacted>"');
  return typeof value === 'string' ? s : JSON.parse(s);
}

export async function call(method, p, body, { auth = true, headers = {} } = {}) {
  const h = { ...headers };
  if (auth) h.Authorization = `Bearer ${KEY}`;
  if (body !== undefined) h['Content-Type'] = 'application/json';
  for (let attempt = 0; ; attempt++) {
    const res = await fetch(BASE + p, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body) });
    const text = await res.text();
    let json;
    try { json = JSON.parse(text); } catch { json = text; }
    const keep = {};
    for (const k of ['retry-after', 'x-ratelimit-limit', 'x-ratelimit-remaining', 'x-ratelimit-reset', 'x-request-id']) {
      if (res.headers.get(k) != null) keep[k] = k === 'x-request-id' ? '<id>' : res.headers.get(k);
    }
    if (res.status === 429 && attempt < 5) {
      const wait = Number(res.headers.get('retry-after') || 1) * 1000;
      console.log(`429 on ${method} ${p}; Retry-After ${res.headers.get('retry-after')}`);
      await new Promise((r) => setTimeout(r, wait));
      continue;
    }
    return { status: res.status, headers: keep, body: json };
  }
}
export const get = (p, o) => call('GET', p, undefined, o);
export const post = (p, b, o) => call('POST', p, b, o);
export const put = (p, b, o) => call('PUT', p, b, o);
export const del = (p, o) => call('DELETE', p, undefined, o);

/** Writes one capture file: the requests made and the trimmed, redacted responses. */
export function capture(name, record) {
  fs.mkdirSync(captureDir, { recursive: true });
  const file = path.join(captureDir, name + '.json');
  const out = redact({ captured_at: new Date().toISOString().slice(0, 10), ...record });
  fs.writeFileSync(file, JSON.stringify(out, null, 2) + '\n');
  console.log('wrote', path.relative(root, file));
}

export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
export const tag = () => Math.random().toString(36).slice(2, 8);
