// Minimal Keycloak admin client for the local stack (direct port, no TLS).
export const KC = process.env.KC_URL ?? 'http://127.0.0.1:28080';
let token, tokenAt = 0;
export async function adminToken() {
  if (token && Date.now() - tokenAt < 30_000) return token;
  const r = await fetch(`${KC}/realms/master/protocol/openid-connect/token`, {
    method: 'POST', body: new URLSearchParams({ grant_type: 'password', client_id: 'admin-cli', username: 'admin', password: 'admin' }) });
  if (!r.ok) throw new Error(`admin token: ${r.status} ${await r.text()}`);
  token = (await r.json()).access_token; tokenAt = Date.now();
  return token;
}
export async function kc(method, path, body, { ok = [200, 201, 204], raw = false } = {}) {
  const r = await fetch(`${KC}${path}`, {
    method, headers: { authorization: `Bearer ${await adminToken()}`, ...(body !== undefined ? { 'content-type': 'application/json' } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await r.text();
  if (!ok.includes(r.status)) throw new Error(`${method} ${path} -> ${r.status} ${text.slice(0, 400)}`);
  if (raw) return { status: r.status, text, headers: r.headers };
  try { return text ? JSON.parse(text) : null; } catch { return text; }
}
export async function idFromLocation(method, path, body) {
  const r = await fetch(`${KC}${path}`, { method, headers: { authorization: `Bearer ${await adminToken()}`, 'content-type': 'application/json' }, body: JSON.stringify(body) });
  if (r.status !== 201) throw new Error(`${method} ${path} -> ${r.status} ${await r.text()}`);
  return r.headers.get('location').split('/').pop();
}
export async function userId(realm, email) {
  const u = await kc('GET', `/admin/realms/${realm}/users?email=${encodeURIComponent(email)}&exact=true`);
  return u[0]?.id;
}
export async function createUser(realm, { email, password, verified = true, first, last, enabled = true }) {
  const id = await idFromLocation('POST', `/admin/realms/${realm}/users`, {
    username: email, email, emailVerified: verified, enabled, firstName: first, lastName: last,
    credentials: password ? [{ type: 'password', value: password, temporary: false }] : [] });
  return id;
}
