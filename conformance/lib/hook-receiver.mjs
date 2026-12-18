// A webhook receiver on this machine, reachable from the Keycloak container as host.docker.internal.
import { createServer } from 'node:http';

export async function receiver({ port = 0, status = () => 200 } = {}) {
  const got = [];
  const server = createServer((req, res) => {
    let body = '';
    req.on('data', (c) => (body += c));
    req.on('end', () => {
      const code = status(got.length, body);
      got.push({ at: Date.now(), path: req.url, headers: req.headers, body, answered: code });
      res.writeHead(code).end('ok');
    });
  });
  await new Promise((r) => server.listen(port, '0.0.0.0', r));
  const p = server.address().port;
  return {
    got, port: p, url: (path = '/hook') => `http://host.docker.internal:${p}${path}`,
    /** The same receiver as a sender on this machine (the in-process emulator) reaches it. */
    localUrl: (path = '/hook') => `http://127.0.0.1:${p}${path}`,
    /** Waits until `n` requests matching `match` have arrived. */
    async wait(n = 1, match = () => true, ms = 20000) {
      for (const end = Date.now() + ms; Date.now() < end;) { const m = got.filter(match); if (m.length >= n) return m; await new Promise((r) => setTimeout(r, 100)); }
      return got.filter(match);
    },
    close: () => new Promise((r) => server.close(r)),
  };
}
