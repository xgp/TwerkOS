// Wire log for evidence. Secrets are replaced before anything is written to disk.
import { mkdirSync, writeFileSync } from 'node:fs';
import { decodeJwt } from 'jose';
import { createHash } from 'node:crypto';

const SECRET_KEYS = ['client_secret', 'password', 'new_password', 'refresh_token', 'code', 'code_verifier', 'pending_authentication_token',
  'access_token', 'token', 'password_reset_token', 'secret', 'uri', 'qr_code',
  'invitation_token', 'accept_invitation_url', 'link', 'password_reset_url', 'verification_token'];

export function redact(v, path = '') {
  if (Array.isArray(v)) return v.map((x) => redact(x, path));
  if (v && typeof v === 'object') {
    const o = {};
    for (const [k, x] of Object.entries(v)) {
      if (k === 'access_token' && typeof x === 'string' && x.split('.').length === 3) {
        try { o[k] = { '<jwt claims>': decodeJwt(x) }; } catch { o[k] = '<redacted>'; }
      } else if (k === 'refresh_token' && typeof x === 'string') o[k] = `<redacted:${x.length}:fp=${createHash('sha256').update(x).digest('hex').slice(0, 8)}>`;
      // a refresh token keeps a short one-way fingerprint so the evidence can show whether two responses carry the same token
      else if (SECRET_KEYS.includes(k) && typeof x === 'string' && !(k === 'code' && (/^[a-z][a-z0-9_]*$/.test(x) || /\s/.test(x) || 'field' in v))) o[k] = `<redacted:${x.length}>`;
      // (a `code` that is a snake_case identifier, or the sentence of a field validation error, is not a secret and is kept)
      else o[k] = redact(x, `${path}.${k}`);
    }
    return o;
  }
  return v;
}

function parse(t) { try { return JSON.parse(t); } catch { return t; } }

export class Wire {
  constructor() { this.entries = []; }
  // fetchFn for the WorkOS SDK: records each exchange, changes nothing about it.
  fetchFn = async (url, init = {}) => {
    const res = await fetch(url, init);
    const text = await res.clone().text();
    let body = init.body;
    if (typeof body === 'string') body = parse(body);
    else if (body instanceof URLSearchParams) body = Object.fromEntries(body);
    this.entries.push({ request: { method: init.method ?? 'GET', url: String(url).replace(/(session_id|code)=[^&]+/g, '$1=<redacted>'), body: redact(body ?? null) },
      response: { status: res.status, body: redact(parse(text)) } });
    return res;
  };
  note(n) { this.entries.push({ note: n }); }
  save(file) {
    mkdirSync(new URL('.', file), { recursive: true });
    writeFileSync(file, JSON.stringify(this.entries, null, 2));
  }
}
