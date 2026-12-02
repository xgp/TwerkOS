// A minimal OpenID Connect app for Keycloak's standard flow (authorization code with PKCE), with no
// dependencies: Node 22 or later. It signs in through an environment's hosted sign-in pages, so changes
// made in the TwerkOS admin UI (methods, MFA, branding, policies) show up in its sign-in.
//
//   node demo/oidc-app/server.mjs        then open http://localhost:3001
//
// Settings (environment variables):
//   OIDC_ISSUER     default http://staging.localhost:8080/realms/staging (the demo template's Staging)
//   OIDC_CLIENT_ID  default oidc-demo
//   PORT            default 3001
import { createServer } from 'node:http';
import { createHash, createPublicKey, randomBytes, verify } from 'node:crypto';

const ISSUER = process.env.OIDC_ISSUER ?? 'http://staging.localhost:8080/realms/staging';
const CLIENT_ID = process.env.OIDC_CLIENT_ID ?? 'oidc-demo';
const PORT = Number(process.env.PORT ?? 3001);
const BASE = `http://localhost:${PORT}`;

const b64url = (buf) => Buffer.from(buf).toString('base64url');
const pending = new Map(); // state -> { verifier, nonce, prompt }
const sessions = new Map(); // session id -> { idToken, claims, accessClaims }
let discovery;

async function config() {
  if (!discovery) {
    const r = await fetch(`${ISSUER}/.well-known/openid-configuration`);
    if (!r.ok) throw new Error(`discovery: ${r.status} from ${ISSUER}`);
    discovery = await r.json();
  }
  return discovery;
}

const decode = (jwt) => JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url').toString());

// The ID token's signature (RS256 against the issuer's JWKS), issuer, audience, expiry and nonce.
async function verifyIdToken(idToken, nonce) {
  const [h, p, s] = idToken.split('.');
  const header = JSON.parse(Buffer.from(h, 'base64url').toString());
  const { keys } = await (await fetch((await config()).jwks_uri)).json();
  const jwk = keys.find((k) => k.kid === header.kid);
  if (!jwk || header.alg !== 'RS256') throw new Error(`no RS256 key ${header.kid}`);
  if (!verify('RSA-SHA256', Buffer.from(`${h}.${p}`), createPublicKey({ key: jwk, format: 'jwk' }), Buffer.from(s, 'base64url')))
    throw new Error('bad signature');
  const c = decode(idToken);
  if (c.iss !== ISSUER) throw new Error(`issuer ${c.iss}`);
  if (![c.aud].flat().includes(CLIENT_ID)) throw new Error(`audience ${c.aud}`);
  if (c.exp * 1000 < Date.now()) throw new Error('expired');
  if (c.nonce !== nonce) throw new Error('nonce');
  return c;
}

const esc = (s) => String(s).replace(/[&<>"]/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[ch]);
const page = (body) => `<!doctype html><meta charset="utf-8"><title>OIDC demo app</title>
<style>body{font:15px system-ui;max-width:760px;margin:40px auto;padding:0 16px;color-scheme:light dark}
a.b{display:inline-block;padding:8px 14px;border:1px solid #888;border-radius:6px;text-decoration:none;margin-right:8px}
pre{background:#8881;padding:12px;border-radius:6px;overflow:auto}</style>
<h1>OIDC demo app</h1><p>Keycloak's standard flow against <code>${esc(ISSUER)}</code>, client <code>${esc(CLIENT_ID)}</code>.</p>${body}`;

function cookie(req, name) {
  return (req.headers.cookie ?? '').split(/;\s*/).map((c) => c.split('=')).find(([k]) => k === name)?.[1];
}

async function handle(req, res) {
  const url = new URL(req.url, BASE);
  const send = (status, html, headers = {}) => { res.writeHead(status, { 'content-type': 'text/html; charset=utf-8', ...headers }); res.end(html); };
  const redirect = (to, headers = {}) => { res.writeHead(302, { location: to, ...headers }); res.end(); };

  if (url.pathname === '/') {
    const s = sessions.get(cookie(req, 'sid'));
    if (!s)
      return send(200, page(`<p>Not signed in.</p>
<a class="b" href="/login">Sign in</a><a class="b" href="/login?prompt=create">Sign up</a><a class="b" href="/login?prompt=login">Sign in again (prompt=login)</a>`));
    return send(200, page(`<p>Signed in as <b>${esc(s.claims.email ?? s.claims.sub)}</b>.</p>
<a class="b" href="/login?prompt=login">Sign in again</a><a class="b" href="/logout">Sign out</a>
<h2>ID token</h2><pre>${esc(JSON.stringify(s.claims, null, 2))}</pre>
<h2>Access token</h2><pre>${esc(JSON.stringify(s.accessClaims, null, 2))}</pre>`));
  }

  if (url.pathname === '/login') {
    const verifier = b64url(randomBytes(32));
    const state = b64url(randomBytes(16));
    const nonce = b64url(randomBytes(16));
    pending.set(state, { verifier, nonce });
    const auth = new URL((await config()).authorization_endpoint);
    auth.search = new URLSearchParams({
      response_type: 'code', client_id: CLIENT_ID, redirect_uri: `${BASE}/callback`, scope: 'openid email profile',
      state, nonce, code_challenge: b64url(createHash('sha256').update(verifier).digest()), code_challenge_method: 'S256',
      ...(url.searchParams.get('prompt') ? { prompt: url.searchParams.get('prompt') } : {}),
    });
    return redirect(auth.toString());
  }

  if (url.pathname === '/callback') {
    const p = pending.get(url.searchParams.get('state'));
    pending.delete(url.searchParams.get('state'));
    if (url.searchParams.get('error'))
      return send(400, page(`<p>The sign-in ended with <code>${esc(url.searchParams.get('error'))}</code>: ${esc(url.searchParams.get('error_description') ?? '')}</p><a class="b" href="/">Back</a>`));
    if (!p) return send(400, page('<p>Unknown or used state. <a href="/">Start again</a>.</p>'));
    const r = await fetch((await config()).token_endpoint, {
      method: 'POST',
      body: new URLSearchParams({ grant_type: 'authorization_code', code: url.searchParams.get('code'), redirect_uri: `${BASE}/callback`, client_id: CLIENT_ID, code_verifier: p.verifier }),
    });
    const tokens = await r.json();
    if (!r.ok) return send(400, page(`<p>Token request failed:</p><pre>${esc(JSON.stringify(tokens, null, 2))}</pre>`));
    const claims = await verifyIdToken(tokens.id_token, p.nonce);
    const sid = b64url(randomBytes(16));
    sessions.set(sid, { idToken: tokens.id_token, claims, accessClaims: decode(tokens.access_token) });
    return redirect('/', { 'set-cookie': `sid=${sid}; Path=/; HttpOnly; SameSite=Lax` });
  }

  if (url.pathname === '/logout') {
    const sid = cookie(req, 'sid');
    const s = sessions.get(sid);
    sessions.delete(sid);
    const end = new URL((await config()).end_session_endpoint);
    end.search = new URLSearchParams({ client_id: CLIENT_ID, post_logout_redirect_uri: `${BASE}/`, ...(s ? { id_token_hint: s.idToken } : {}) });
    return redirect(end.toString(), { 'set-cookie': 'sid=; Path=/; Max-Age=0' });
  }

  send(404, page('<p>Not found.</p>'));
}

createServer((req, res) =>
  handle(req, res).catch((e) => {
    res.writeHead(500, { 'content-type': 'text/plain' });
    res.end(`Error: ${e.message}\n`);
  }),
).listen(PORT, () => console.log(`OIDC demo app on ${BASE} (issuer ${ISSUER}, client ${CLIENT_ID})`));
