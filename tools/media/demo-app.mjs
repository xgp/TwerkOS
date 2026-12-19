// The app the feature videos sign in to: "Kestrel", a small SaaS page on the unchanged
// @workos-inc/node (conformance/'s copy) against env-demo (setup-feature.mjs). It shows what an app
// gets from AuthKit: the user, the organization, the role, the permissions and how the user signed
// in, with a button that refreshes the session (new claims without signing in again), an
// organization switcher, a Billing panel that needs the billing:manage permission, and sign-out.
//   node tools/media/demo-app.mjs            # http://localhost:3010, reads local/media/demo-env.json
// The environment is read again on every sign-in, so a fresh setup needs no restart.
import { createServer } from 'node:http';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import { createRequire } from 'node:module';

const require = createRequire(new URL('../../conformance/package.json', import.meta.url));
const { WorkOS } = require('@workos-inc/node');
const PORT = Number(process.env.PORT ?? 3010);
const env = () => JSON.parse(readFileSync(new URL('../../local/media/demo-env.json', import.meta.url)));
const workos = () => {
  const e = env();
  const u = new URL(e.origin);
  return { e, w: new WorkOS(e.apiKey, { apiHostname: u.hostname, port: Number(u.port), https: true, clientId: e.clientId }) };
};
const sessions = new Map();
const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const claims = (jwt) => JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url').toString());
const METHOD = { Password: 'Password', MagicAuth: 'Magic Auth (emailed code)', Passkey: 'Passkey', SSO: 'Single sign-on', GoogleOAuth: 'Google', MicrosoftOAuth: 'Microsoft', GitHubOAuth: 'GitHub', AppleOAuth: 'Apple' };

const page = (body) => `<!doctype html><html><head><meta charset="utf-8"><title>Kestrel</title><style>
  body { margin:0; font:16px/1.5 system-ui,-apple-system,sans-serif; background:#f6f7fb; color:#111827 }
  header { display:flex; align-items:center; gap:12px; padding:16px 32px; background:#fff; border-bottom:1px solid #e5e7eb }
  header b { font-size:20px } .logo { width:30px; height:30px; border-radius:8px; background:#0f766e; color:#fff; display:grid; place-items:center; font-weight:800 }
  header .sp { flex:1 } main { max-width:980px; margin:28px auto; padding:0 24px; display:grid; grid-template-columns:1fr 1fr; gap:20px }
  .card { background:#fff; border:1px solid #e5e7eb; border-radius:14px; padding:20px 24px } .card h2 { margin:0 0 12px; font-size:17px }
  .wide { grid-column:1 / -1 } dl { display:grid; grid-template-columns:150px 1fr; gap:6px 12px; margin:0 } dt { color:#6b7280 } dd { margin:0; font-weight:600 }
  .pill { display:inline-block; background:#ecfdf5; color:#047857; border:1px solid #a7f3d0; border-radius:999px; padding:1px 10px; margin:2px 4px 2px 0; font:600 13px ui-monospace,Menlo,monospace }
  .no { background:#fef2f2; color:#b91c1c; border-color:#fecaca }
  button, .btn { font:600 15px system-ui; border:0; border-radius:10px; padding:10px 18px; background:#0f766e; color:#fff; cursor:pointer; text-decoration:none; display:inline-block }
  .ghost { background:#fff; color:#111827; border:1px solid #d1d5db } select { font:15px system-ui; padding:8px; border-radius:8px; border:1px solid #d1d5db }
  .hero { grid-column:1 / -1; text-align:center; padding:80px 24px } .hero h1 { font-size:40px; margin:0 0 8px } .hero p { color:#6b7280; margin:0 0 28px }
  .muted { color:#6b7280; font-size:14px } form { display:inline }
</style></head><body><header><div class="logo">K</div><b>Kestrel</b><span class="muted">example app · @workos-inc/node</span><span class="sp"></span>${body.nav ?? ''}</header><main>${body.main}</main></body></html>`;

async function signedIn(s) {
  const { w } = workos();
  const c = claims(s.accessToken);
  const memberships = (await w.userManagement.listOrganizationMemberships({ userId: s.user.id, statuses: ['active'] })).data;
  const orgs = await Promise.all(memberships.map(async (m) => ({ id: m.organizationId, name: (await w.organizations.getOrganization(m.organizationId)).name })));
  const current = orgs.find((o) => o.id === c.org_id);
  const perms = c.permissions ?? [];
  const billing = perms.includes('billing:manage');
  return page({
    nav: `<span>${esc(s.user.email)}</span><a class="btn ghost" href="/logout" data-testid="sign-out">Sign out</a>`,
    main: `
    <section class="card" data-testid="who"><h2>Signed in</h2><dl>
      <dt>Name</dt><dd>${esc([s.user.firstName, s.user.lastName].filter(Boolean).join(' ') || '—')}</dd>
      <dt>Email</dt><dd>${esc(s.user.email)}</dd>
      <dt>Signed in with</dt><dd data-testid="method">${esc(METHOD[s.method] ?? s.method)}</dd>
      <dt>Organization</dt><dd data-testid="org">${esc(current?.name ?? '—')}</dd></dl></section>
    <section class="card" data-testid="access"><h2>Access token</h2><dl>
      <dt>role</dt><dd data-testid="role">${esc(c.role ?? '—')}</dd>
      <dt>roles</dt><dd data-testid="roles">${(c.roles ?? []).map((r) => `<span class="pill">${esc(r)}</span>`).join('') || '—'}</dd>
      <dt>permissions</dt><dd data-testid="permissions">${perms.map((p) => `<span class="pill">${esc(p)}</span>`).join('') || '—'}</dd>
      ${Object.keys(c).filter((k) => !['iss', 'sub', 'sid', 'jti', 'exp', 'iat', 'nbf', 'org_id', 'role', 'roles', 'permissions', 'entitlements', 'feature_flags', 'client_id', 'aud', 'azp', 'auth_time', 'acr', 'scope', 'typ', 'session_state'].includes(k)).map((k) => `<dt>${esc(k)}</dt><dd data-testid="claim-${esc(k)}">${esc(JSON.stringify(c[k]))}</dd>`).join('')}
      </dl>
      <p><form method="post" action="/refresh"><button data-testid="refresh">Refresh session</button></form>
      ${orgs.length > 1 ? `<form method="post" action="/switch"><select name="org" data-testid="org-select">${orgs.map((o) => `<option value="${o.id}"${o.id === c.org_id ? ' selected' : ''}>${esc(o.name)}</option>`).join('')}</select> <button class="ghost" data-testid="switch">Switch</button></form>` : ''}</p></section>
    <section class="card wide" data-testid="billing"><h2>Billing</h2>${billing
      ? '<p><span class="pill">billing:manage</span> Plan: <b>Team</b>, 24 seats. <a class="btn ghost" href="#">Change plan</a></p>'
      : '<p><span class="pill no">billing:manage</span> Your role does not include billing. Ask an admin of your organization.</p>'}</section>`,
  });
}

function cookie(req) { return /(?:^|; )kestrel=([^;]+)/.exec(req.headers.cookie ?? '')?.[1]; }
const form = (req) => new Promise((r) => { let b = ''; req.on('data', (d) => (b += d)); req.on('end', () => r(new URLSearchParams(b))); });

createServer(async (req, res) => {
  const url = new URL(req.url, `http://localhost:${PORT}`);
  const go = (to, headers = {}) => { res.writeHead(302, { location: to, ...headers }); res.end(); };
  try {
    const sid = cookie(req), s = sid && sessions.get(sid);
    if (url.pathname === '/login') {
      const { e, w } = workos();
      return go(w.userManagement.getAuthorizationUrl({ provider: 'authkit', clientId: e.clientId, redirectUri: `${e.app}/callback`, loginHint: url.searchParams.get('login_hint') ?? undefined, screenHint: url.searchParams.get('screen_hint') ?? undefined }));
    }
    if (url.pathname === '/callback') {
      const { e, w } = workos();
      const r = await w.userManagement.authenticateWithCode({ clientId: e.clientId, code: url.searchParams.get('code'), ipAddress: req.socket.remoteAddress?.replace(/^::ffff:/, ''), userAgent: req.headers['user-agent'] });
      const id = randomUUID();
      sessions.set(id, { user: r.user, accessToken: r.accessToken, refreshToken: r.refreshToken, method: r.authenticationMethod });
      return go('/', { 'set-cookie': `kestrel=${id}; Path=/; HttpOnly; SameSite=Lax` });
    }
    if (url.pathname === '/refresh' || url.pathname === '/switch') {
      if (!s) return go('/');
      const { e, w } = workos();
      const organizationId = url.pathname === '/switch' ? (await form(req)).get('org') : undefined;
      let r;
      try {
        r = await w.userManagement.authenticateWithRefreshToken({ clientId: e.clientId, refreshToken: s.refreshToken, organizationId });
      } catch (err) {
        // a revoked session, or one that ended: signed out, as an AuthKit app would be
        sessions.delete(sid);
        return go(`/?ended=${encodeURIComponent(err.error ?? err.code ?? 'session_ended')}`, { 'set-cookie': 'kestrel=; Path=/; Max-Age=0' });
      }
      Object.assign(s, { accessToken: r.accessToken, refreshToken: r.refreshToken, user: r.user });
      return go('/');
    }
    if (url.pathname === '/logout') {
      if (!s) return go('/');
      sessions.delete(sid);
      const { w } = workos();
      return go(w.userManagement.getLogoutUrl({ sessionId: claims(s.accessToken).sid, returnTo: `${env().app}/` }), { 'set-cookie': 'kestrel=; Path=/; Max-Age=0' });
    }
    res.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
    res.end(s ? await signedIn(s) : page({ main: `<section class="hero"><h1>Kestrel</h1><p>Projects for teams. Sign in with your work account.</p>${url.searchParams.get('ended') ? `<p data-testid="ended" style="color:#b91c1c">Your session ended (${esc(url.searchParams.get('ended'))}). Sign in again.</p>` : ''}<a class="btn" href="/login" data-testid="sign-in">Sign in</a> <a class="btn ghost" href="/login?screen_hint=sign-up">Sign up</a></section>` }));
  } catch (err) {
    console.error(err);
    if (res.headersSent) return res.end();
    res.writeHead(500, { 'content-type': 'text/html; charset=utf-8' });
    res.end(page({ main: `<section class="card wide"><h2>Error</h2><pre>${esc(err.message)}</pre><a class="btn" href="/">Back</a></section>` }));
  }
}).listen(PORT, () => console.log(`Kestrel on http://localhost:${PORT}`));
