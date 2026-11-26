import assert from 'node:assert/strict';
import { createRemoteJWKSet, jwtVerify } from 'jose';
import { execFileSync } from 'node:child_process';

const jwksCache = new Map();
/** Verifies an access token the way authkit-nextjs does with WORKOS_ISSUER set (signature, iss, sid, auth_time). */
export async function verifyAccessToken(env, token) {
  const url = `${env.origin}/sso/jwks/${env.clientId}`;
  if (!jwksCache.has(url)) jwksCache.set(url, createRemoteJWKSet(new URL(url)));
  const { payload } = await jwtVerify(token, jwksCache.get(url), { issuer: env.issuer });
  assert.equal(typeof payload.sid, 'string', 'sid');
  assert.equal(typeof payload.auth_time, 'number', 'auth_time');
  assert.equal(payload.sub_type, undefined);
  return payload;
}

export function assertOauthError(err, error, status = 400) {
  assert.equal(err.status, status, `status for ${error}`);
  assert.equal(err.rawData?.error ?? err.error, error);
}

export function assertCoded(err, code, status) {
  if (status) assert.equal(err.status, status, `status for ${code}`);
  assert.equal(err.rawData?.code ?? err.code, code);
}

/** The `errors` list of a coded error (the SDK raises BadRequestException for {code, errors}). */
export function errorsOf(err) {
  return err.rawData?.errors ?? err.errors;
}

/** Runs SQL in the stack's Postgres (test hook used only to simulate elapsed time). */
export function sql(statement) {
  return execFileSync('docker', ['exec', 'twerkos-postgres-1', 'psql', '-U', 'keycloak', '-d', 'keycloak', '-tAc', statement], { encoding: 'utf8' }).trim();
}

export async function mailpitCode(email) {
  const r = await fetch(`http://127.0.0.1:18025/api/v1/search?query=${encodeURIComponent(`to:${email}`)}`);
  const j = await r.json();
  const m = j.messages?.[0];
  if (!m) return null;
  const msg = await (await fetch(`http://127.0.0.1:18025/api/v1/message/${m.ID}`)).json();
  return (msg.Text.match(/\b(\d{6})\b/) ?? [])[1] ?? null;
}

/** Messages Mailpit holds for an address, newest first, with their text. */
export async function mailTo(email) {
  const r = await fetch(`http://127.0.0.1:18025/api/v1/search?query=${encodeURIComponent(`to:${email}`)}`);
  const out = [];
  for (const m of (await r.json()).messages ?? []) {
    const msg = await (await fetch(`http://127.0.0.1:18025/api/v1/message/${m.ID}`)).json();
    out.push({ subject: msg.Subject, text: msg.Text, html: msg.HTML });
  }
  return out;
}
/** Waits for a message to an address (optionally matching), returns it. */
export async function waitMail(email, match = () => true, ms = 10000) {
  for (const end = Date.now() + ms; Date.now() < end;) {
    const m = (await mailTo(email)).find(match);
    if (m) return m;
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error(`no mail to ${email}`);
}
