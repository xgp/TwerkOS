// Observation-only preload for the Next.js server (NODE_OPTIONS=--require). It records the host and
// path of every outbound HTTP request the app server makes, so a run can show that no request left
// for a WorkOS host. It also copies the raw tokens of /user_management/authenticate responses to a
// local, untracked file so the acceptance suite can replay refresh tokens. It changes no request.
const fs = require('node:fs');
const net = require('node:net');
const http = require('node:http');
const https = require('node:https');
const LOG = process.env.OUTBOUND_LOG;
const TOKENS = process.env.TOKENS_LOG;
function record(entry) { if (LOG) fs.appendFileSync(LOG, JSON.stringify({ t: Date.now(), ...entry }) + '\n'); }
const origFetch = globalThis.fetch;
globalThis.fetch = async function (input, init) {
  const url = new URL(typeof input === 'string' || input instanceof URL ? String(input) : input.url);
  const res = await origFetch.call(this, input, init);
  record({ via: 'fetch', method: init?.method ?? 'GET', host: url.host, path: url.pathname, status: res.status });
  if (TOKENS && url.pathname === '/user_management/authenticate' && res.ok) {
    res.clone().json().then((j) => {
      let grant; try { grant = JSON.parse(init.body).grant_type; } catch {}
      fs.appendFileSync(TOKENS, JSON.stringify({ t: Date.now(), grant, access_token: j.access_token, refresh_token: j.refresh_token, organization_id: j.organization_id }) + '\n');
    }).catch(() => {});
  }
  return res;
};
for (const [mod, scheme] of [[http, 'http'], [https, 'https']]) {
  const orig = mod.request;
  mod.request = function (...args) {
    const a = args[0];
    const url = typeof a === 'string' || a instanceof URL ? new URL(String(a)) : new URL(`${scheme}://${a.hostname ?? a.host}${a.port ? ':' + a.port : ''}${a.path ?? '/'}`);
    record({ via: scheme, method: (typeof a === 'object' && a.method) || 'GET', host: url.host, path: url.pathname });
    return orig.apply(this, args);
  };
}

// Every TCP connection the process opens, including those from Next's edge sandbox (middleware),
// whose fetch does not go through the patched global above.
const origConnect = net.Socket.prototype.connect;
net.Socket.prototype.connect = function (...args) {
  try {
    const o = Array.isArray(args[0]) ? args[0][0] : args[0];
    const host = typeof o === 'object' ? (o.host ?? o.path ?? 'localhost') : (typeof args[1] === 'string' ? args[1] : 'localhost');
    const port = typeof o === 'object' ? o.port : o;
    record({ via: 'tcp', host: `${host}${port ? ':' + port : ''}` });
  } catch {}
  return origConnect.apply(this, args);
};
