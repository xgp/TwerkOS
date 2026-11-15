// A local HTTP CONNECT proxy that sends api.workos.com to this stack (Caddy, env-d) instead of WorkOS.
// It lets an unchanged app that hard-codes the WorkOS API host run against Keycloak by configuration
// only: Node's built-in proxy support (NODE_USE_ENV_PROXY=1, HTTPS_PROXY=...) for the app server, and
// --proxy-server for a browser. TLS is not intercepted; Caddy serves api.workos.com with its local CA.
//
//   node stack/workos-proxy.mjs --port 3128 --strict        app servers: any other host is refused
//   node stack/workos-proxy.mjs --port 3129                 browsers: other hosts pass through
//
// Every CONNECT is logged as one JSON line to --log (default local/logs/workos-proxy-<port>.jsonl).
import net from 'node:net';
import http from 'node:http';
import { appendFileSync, mkdirSync } from 'node:fs';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const arg = (name, dflt) => { const i = process.argv.indexOf(`--${name}`); return i > 0 ? process.argv[i + 1] : dflt; };
const PORT = Number(arg('port', 3128));
const STRICT = process.argv.includes('--strict');
const TARGET = { host: arg('target-host', '127.0.0.1'), port: Number(arg('target-port', 8443)) };
const MAPPED = new Set(['api.workos.com:443']);
const LOG = arg('log', fileURLToPath(new URL(`../local/logs/workos-proxy-${PORT}.jsonl`, import.meta.url)));
mkdirSync(dirname(LOG), { recursive: true });
const log = (o) => appendFileSync(LOG, JSON.stringify({ t: new Date().toISOString(), ...o }) + '\n');

const server = http.createServer((req, res) => {
  // plain-HTTP proxying is not offered: WorkOS is HTTPS only, and browsers bypass proxies for localhost
  log({ method: req.method, url: req.url, action: 'refused-plain-http' });
  res.writeHead(405).end('CONNECT only\n');
});

server.on('connect', (req, client, head) => {
  const target = req.url.toLowerCase();
  const mapped = MAPPED.has(target);
  if (!mapped && STRICT) {
    log({ connect: target, action: 'refused' });
    client.end('HTTP/1.1 403 Forbidden\r\n\r\n');
    return;
  }
  const [host, port] = mapped ? [TARGET.host, TARGET.port] : [target.replace(/:\d+$/, ''), Number(target.split(':').pop()) || 443];
  log({ connect: target, action: mapped ? `mapped to ${host}:${port}` : 'passed through' });
  const upstream = net.connect(port, host, () => {
    client.write('HTTP/1.1 200 Connection Established\r\n\r\n');
    if (head?.length) upstream.write(head);
    upstream.pipe(client); client.pipe(upstream);
  });
  const close = () => { upstream.destroy(); client.destroy(); };
  upstream.on('error', (e) => { log({ connect: target, action: 'upstream-error', error: e.message }); client.end('HTTP/1.1 502 Bad Gateway\r\n\r\n'); });
  client.on('error', close);
});

server.listen(PORT, '127.0.0.1', () => console.log(`workos-proxy on 127.0.0.1:${PORT} (${STRICT ? 'strict' : 'pass-through'}) -> api.workos.com = ${TARGET.host}:${TARGET.port}`));
