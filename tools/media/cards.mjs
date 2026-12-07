// Full-screen cards for the narrated walkthrough (title, terminal, configuration, internals, tests, end).
// Each is a whole HTML document for page.setContent; the bottom 140px stay clear for the caption.

const STYLE = `
<style>
  :root { --bg:#0b1020; --panel:#121a2e; --line:#26314d; --text:#e5e7eb; --muted:#94a3b8; --accent:#a78bfa; --ok:#4ade80; --key:#7dd3fc; }
  * { box-sizing:border-box; margin:0 }
  html,body { height:100%; background:var(--bg); color:var(--text); font:400 22px/1.45 system-ui,-apple-system,"Segoe UI",sans-serif }
  .wrap { height:100%; padding:56px 72px 150px; display:flex; flex-direction:column; justify-content:center; gap:28px }
  h1 { font-size:76px; font-weight:800; letter-spacing:-.02em }
  h2 { font-size:38px; font-weight:700; letter-spacing:-.01em }
  .sub { font-size:30px; color:var(--muted) }
  .url { font:600 26px ui-monospace,"SF Mono",Menlo,monospace; color:var(--accent) }
  .mono { font:400 19px/1.6 ui-monospace,"SF Mono",Menlo,monospace }
  .panel { background:var(--panel); border:1px solid var(--line); border-radius:14px; padding:22px 26px }
  .term .bar { display:flex; gap:8px; margin:-6px 0 14px } .term .bar i { width:12px; height:12px; border-radius:50%; background:#334155 }
  .prompt { color:var(--ok) } .dim { color:var(--muted) } .hl { color:var(--accent); font-weight:700 }
  .line { opacity:0; transition:opacity .25s } .line.on { opacity:1 }
  .cursor::after { content:"▍"; color:var(--muted); animation:b 1s steps(1) infinite } @keyframes b { 50% { opacity:0 } }
  .env .k { color:var(--key) } .env .row { padding:2px 8px; border-radius:6px } .env .row.mark { background:rgba(167,139,250,.16); outline:1px solid rgba(167,139,250,.45) }
  .flow { display:grid; grid-template-columns:repeat(4,1fr); gap:18px; align-items:stretch }
  .box { background:var(--panel); border:1px solid var(--line); border-radius:14px; padding:18px 18px; font-size:19px; position:relative; opacity:0; transform:translateY(8px); transition:all .4s }
  .box.on { opacity:1; transform:none }
  .box b { display:block; font-size:21px; margin-bottom:6px } .box code { font:16px ui-monospace,Menlo,monospace; color:var(--key); word-break:break-all }
  .box:not(:last-child)::after { content:"→"; position:absolute; right:-17px; top:50%; transform:translateY(-50%); color:var(--muted); font-size:22px }
  table { border-collapse:collapse; width:100% } td,th { text-align:left; padding:10px 14px; border-bottom:1px solid var(--line) } th { color:var(--muted); font-weight:600; font-size:18px }
  td.n { font:700 24px ui-monospace,Menlo,monospace; color:var(--ok) }
  .chips { display:flex; flex-wrap:wrap; gap:10px } .chip { border:1px solid var(--line); border-radius:999px; padding:4px 14px; font-size:18px; color:var(--muted) }
</style>`;

export const doc = (body, script = '') => `<!doctype html><html><head><meta charset="utf-8">${STYLE}</head><body>${body}<script>${script}</script></body></html>`;

/** Reveals the elements matching sel one by one, `ms` apart, after `first` ms. */
export const reveal = (sel, first, ms) => `
  document.querySelectorAll(${JSON.stringify(sel)}).forEach((el, i) => setTimeout(() => el.classList.add('on'), ${first} + i * ${ms}));`;

export const title = () => doc(`
<div class="wrap" style="align-items:flex-start">
  <h1>TwerkOS</h1>
  <div class="sub">The WorkOS API, served by Keycloak</div>
  <div class="url" style="margin-top:18px">github.com/xgp/TwerkOS</div>
</div>`);

export const start = () => doc(`
<div class="wrap">
  <div class="panel term mono">
    <div class="bar"><i></i><i></i><i></i></div>
    <div id="cmd"><span class="prompt">$</span> <span id="typed"></span><span class="cursor"></span></div>
    <div class="line dim">…</div>
    <div class="line"><span class="dim">INFO [io.phasetwo.keycloak.workos.core.Templates] (main)</span> Applied the template <span class="hl">demo.json</span></div>
    <div class="line"><span class="dim">INFO [io.quarkus] (main)</span> Keycloak 26.8.2 on JVM (powered by Quarkus 3.40.1.1) started in 10.4s. Listening on: http://0.0.0.0:8080</div>
    <div class="line" style="margin-top:14px">Admin UI&nbsp;&nbsp;<span class="hl">http://localhost:8080/realms/master/twerkos/</span></div>
    <div class="line">Staging&nbsp;&nbsp;&nbsp;<span class="hl">http://staging.localhost:8080</span>&nbsp;&nbsp;&nbsp;Production&nbsp;&nbsp;<span class="hl">http://production.localhost:8080</span></div>
  </div>
</div>`, `
  const cmd = 'docker run --name twerkos -p 8080:8080 \\\\\\n    -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \\\\\\n    -v "$PWD/templates:/opt/keycloak/data/twerkos-import:ro" \\\\\\n    quay.io/garth/twerkos:latest start-dev';
  const t = document.getElementById('typed'); let i = 0;
  const step = () => { if (i <= cmd.length) { t.innerHTML = cmd.slice(0, i++).replace(/\\n/g, '<br>'); setTimeout(step, 14); } else {
    document.querySelector('.cursor').remove();
    ${reveal('.line', 400, 700)}
  } };
  setTimeout(step, 300);`);

export const config = () => doc(`
<div class="wrap">
  <h2>WorkOS's AuthKit Next.js example: <span class="dim">.env.local</span></h2>
  <div class="panel env mono">
    <div class="row"><span class="k">WORKOS_CLIENT_ID</span>=client_01DEM0STAG1NG0000000000000</div>
    <div class="row"><span class="k">WORKOS_API_KEY</span>=sk_test_TwerkOSDemoStagingKeyNotASecret0000</div>
    <div class="row"><span class="k">WORKOS_COOKIE_PASSWORD</span>=demo-cookie-password-at-least-32-characters</div>
    <div class="row"><span class="k">NEXT_PUBLIC_WORKOS_REDIRECT_URI</span>=http://localhost:3000/callback</div>
    <div class="row m"><span class="k">WORKOS_API_HOSTNAME</span>=staging.localhost</div>
    <div class="row m"><span class="k">WORKOS_API_PORT</span>=8080</div>
    <div class="row m"><span class="k">WORKOS_API_HTTPS</span>=false</div>
  </div>
  <div class="sub" style="font-size:24px">No code changes. <span class="dim">@workos-inc/authkit-nextjs 4.6.3, @workos-inc/node 12.4.0</span></div>
</div>`, `
  setTimeout(() => document.querySelectorAll('.row.m').forEach((r) => r.classList.add('mark')), 5200);
  setTimeout(() => document.querySelectorAll('.row')[0].classList.add('mark'), 7600);
  setTimeout(() => document.querySelectorAll('.row')[1].classList.add('mark'), 7600);`);

export const internals = () => doc(`
<div class="wrap">
  <h2>Inside Keycloak</h2>
  <div class="flow">
    <div class="box"><b>WorkOS SDK</b><code>GET http://staging.localhost/<br>user_management/users</code></div>
    <div class="box"><b>Host filter</b>A <code>@PreMatching</code> JAX-RS filter maps the host to a realm</div>
    <div class="box"><b>WorkOS API</b>A <code>RealmResourceProvider</code> at <code>/realms/staging/workos</code></div>
    <div class="box"><b>Keycloak</b>Users, sessions, clients, identity providers, keycloak-orgs</div>
  </div>
  <div class="flow" style="grid-template-columns:repeat(3,1fr)">
    <div class="box"><b>A write</b>and its event, in one transaction</div>
    <div class="box"><b>Outbox row</b>one per webhook endpoint, retry schedule in the row</div>
    <div class="box"><b>Delivery</b>signed <code>WorkOS-Signature</code>, retried after a restart</div>
  </div>
</div>`, `${reveal('.flow:first-of-type .box', 300, 900)} ${reveal('.flow:last-of-type .box', 7400, 600)}`);

export const tests = () => doc(`
<div class="wrap">
  <h2>WorkOS's own SDKs, unchanged</h2>
  <div class="panel">
    <table>
      <tr><th>Acceptance run</th><th>Passed</th><th>Failed</th></tr>
      <tr><td>@workos-inc/node 12.3.0, authkit-nextjs 4.6.3</td><td class="n">127</td><td class="n">0</td></tr>
      <tr><td>@workos-inc/node 12.4.0, authkit-nextjs 4.6.3</td><td class="n">127</td><td class="n">0</td></tr>
      <tr><td>Python workos 10.9.0</td><td class="n">6</td><td class="n">0</td></tr>
    </table>
  </div>
  <div class="line">
    <div class="dim" style="margin-bottom:10px">Not built yet (docs/not-implemented.md)</div>
    <div class="chips"><span class="chip">Directory Sync</span><span class="chip">Audit Logs</span><span class="chip">Fine-grained authorization</span><span class="chip">Vault</span><span class="chip">Feature flags</span><span class="chip">Radar</span><span class="chip">…</span></div>
  </div>
</div>`, reveal('.line', 8200, 0));

export const end = () => doc(`
<div class="wrap" style="align-items:flex-start">
  <h1 style="font-size:64px">TwerkOS</h1>
  <div class="url">github.com/xgp/TwerkOS</div>
  <div class="sub" style="font-size:26px">Apache 2.0 &nbsp;·&nbsp; Quickstart: docs/quickstart.md &nbsp;·&nbsp; Built on Keycloak and Phase Two's extensions</div>
</div>`);
