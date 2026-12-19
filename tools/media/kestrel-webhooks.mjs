// Kestrel's webhook endpoint, for the events and webhooks video (record-events.mjs): POST /webhooks
// takes TwerkOS's deliveries (Keycloak reaches it as http://host.docker.internal:3011/webhooks),
// checks each signature with the unchanged @workos-inc/node (webhooks.constructEvent), and answers
// 200, or 500 while "Fail deliveries" is on. GET / shows what arrived, newest first, refreshing itself.
// The recorder gives it the endpoint's signing secret (POST /secret), read through the admin API.
//   node tools/media/kestrel-webhooks.mjs          # http://localhost:3011
import { createServer } from 'node:http';
import { createRequire } from 'node:module';

const require = createRequire(new URL('../../conformance/package.json', import.meta.url));
const { WorkOS } = require('@workos-inc/node');
const workos = new WorkOS('sk_unused_for_signature_checks');
const PORT = Number(process.env.PORT ?? 3011);

const got = [];
let secret = '';
let failing = false;

const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);
const body = (req) => new Promise((r) => { let b = ''; req.on('data', (c) => (b += c)); req.on('end', () => r(b)); });

const PAGE = `<!doctype html><html><head><meta charset="utf-8"><title>Kestrel · webhooks</title><style>
body{margin:0;font:15px/1.45 system-ui,sans-serif;background:#f6f7f9;color:#14161a}
header{display:flex;align-items:center;gap:10px;padding:14px 28px;background:#fff;border-bottom:1px solid #e5e7eb}
.logo{width:28px;height:28px;border-radius:7px;background:#0f766e;color:#fff;display:grid;place-items:center;font-weight:700}
.muted{color:#6b7280;font-size:13px}.sp{flex:1}
main{max-width:1100px;margin:26px auto;padding:0 28px}
.bar{display:flex;align-items:center;gap:12px;margin-bottom:14px}
button{font:inherit;border:1px solid #d1d5db;background:#fff;border-radius:8px;padding:7px 14px;cursor:pointer}
button.on{background:#b91c1c;color:#fff;border-color:#b91c1c}
table{width:100%;border-collapse:collapse;background:#fff;border:1px solid #e5e7eb;border-radius:12px;overflow:hidden}
th,td{text-align:left;padding:10px 14px;border-bottom:1px solid #eef0f3;font-size:14px}th{color:#6b7280;font-weight:500;font-size:13px}
code{font:13px ui-monospace,monospace}.ok{color:#047857;font-weight:600}.bad{color:#b91c1c;font-weight:600}
.pill{display:inline-block;border-radius:999px;padding:1px 9px;font-size:12px;font-weight:600}.p200{background:#d1fae5;color:#065f46}.p500{background:#fee2e2;color:#991b1b}
</style></head><body><header><div class="logo">K</div><b>Kestrel</b><span class="muted">webhook endpoint · @workos-inc/node webhooks.constructEvent</span><span class="sp"></span></header>
<main><div class="bar"><b>POST /webhooks</b><span class="muted" id="count"></span><span class="sp"></span><button id="fail" data-testid="fail"></button></div>
<table><thead><tr><th>Received</th><th>Event</th><th>Event ID</th><th>Signature</th><th>Answered</th></tr></thead><tbody id="rows"></tbody></table></main>
<script>
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]);
async function load() {
  const s = await (await fetch('/state')).json();
  const b = document.getElementById('fail');
  b.textContent = s.failing ? 'Failing deliveries (answering 500)' : 'Fail deliveries';
  b.className = s.failing ? 'on' : '';
  document.getElementById('count').textContent = s.got.length + ' received';
  document.getElementById('rows').innerHTML = s.got.slice().reverse().map((g) =>
    '<tr data-testid="delivery"><td class="muted">' + new Date(g.at).toLocaleTimeString() + '</td><td><code>' + esc(g.event) + '</code></td><td><code>' + esc(g.id) + '</code></td><td class="' + (g.verified ? 'ok">✓ verified' : 'bad">✗ ' + esc(g.error)) + '</td><td><span class="pill p' + g.answered + '">' + g.answered + '</span></td></tr>').join('');
}
document.getElementById('fail').onclick = async () => { await fetch('/fail', { method: 'POST' }); load(); };
load(); setInterval(load, 700);
</script></body></html>`;

createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost');
  if (req.method === 'POST' && url.pathname === '/webhooks') {
    const raw = await body(req);
    const answered = failing ? 500 : 200;
    let entry;
    try {
      const e = await workos.webhooks.constructEvent({ payload: JSON.parse(raw), sigHeader: req.headers['workos-signature'], secret });
      entry = { event: e.event, id: e.id, verified: true };
    } catch (err) {
      let p = {};
      try { p = JSON.parse(raw); } catch {}
      entry = { event: p.event ?? '?', id: p.id ?? '?', verified: false, error: err.message.slice(0, 60) };
    }
    got.push({ at: Date.now(), answered, ...entry });
    return res.writeHead(answered).end(answered === 200 ? 'ok' : 'failing on purpose');
  }
  if (req.method === 'POST' && url.pathname === '/secret') {
    secret = (await body(req)).trim();
    got.length = 0;
    failing = false;
    return res.writeHead(204).end();
  }
  if (req.method === 'POST' && url.pathname === '/fail') {
    failing = !failing;
    return res.writeHead(204).end();
  }
  if (url.pathname === '/state') return res.writeHead(200, { 'content-type': 'application/json' }).end(JSON.stringify({ failing, got }));
  res.writeHead(200, { 'content-type': 'text/html; charset=utf-8' }).end(PAGE);
}).listen(PORT, '0.0.0.0', () => console.log(`Kestrel's webhook endpoint on http://localhost:${PORT}`));
