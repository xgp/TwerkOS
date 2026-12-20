// Records the self-hosted and air-gapped video (about two and a half minutes): who needs it, what
// stays inside, the outbound connections, demo/air-gapped's Compose file, its tests run for real on
// a network with no route out, the proof from inside the container, and bringing the image in.
// Postgres and TwerkOS start before the recording (hidden), so the run scene shows the tests.
//   node tools/media/narrate.mjs local/media/airgap tools/media/airgap-narration.json
//   node tools/media/record-airgap.mjs local/media/airgap
//   node tools/media/assemble-narrated.mjs local/media/airgap airgap
// COMPOSE_OVERRIDE adds a Compose file to every command (to try an extension jar the image does not
// have yet), and is not shown. demo/ci needs `npm ci`.
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { doc } from './cards.mjs';
import { recorder } from './rec.mjs';
import * as cards from './feature-cards.mjs';
import { code, command, focus, print, run, terminal } from './term-cards.mjs';

const DIR = process.argv[2] ?? 'local/media/airgap';
const ROOT = fileURLToPath(new URL('../../', import.meta.url));
const FILE = 'demo/air-gapped/docker-compose.yml';
const files = ['-f', FILE, ...(process.env.COMPOSE_OVERRIDE ? ['-f', process.env.COMPOSE_OVERRIDE] : [])];
const compose = (...a) => execFileSync('docker', ['compose', ...files, ...a], { cwd: ROOT, stdio: ['ignore', 'pipe', 'pipe'] }).toString();

compose('down', '-v');
compose('up', '-d', '--wait', 'postgres', 'twerkos');

const r = await recorder({ dir: DIR, narration: 'airgap-narration.json', name: 'airgap' });
const { scene, at, pause, card } = r;
const page = () => r.page;

await scene('title', () => card(cards.title({ name: 'Self-hosted and air-gapped', sub: 'The WorkOS API, inside your customer’s network', note: 'No hosted dependency · No route out · The unchanged SDK' })));

await scene('who', () => card(cards.tiles({
  heading: 'When a hosted identity service is not an option',
  items: [
    { who: 'Regulated', title: 'Identities stay on their servers', items: ['Governments and the public sector', 'Healthcare, life sciences, pharma', 'Payments and finance'], at: 0 },
    { who: 'Closed networks', title: 'No route to the internet', items: ['Defense, energy, industrial sites', 'On-premises deployments of your product'], at: 1 },
    { who: 'On WorkOS today', title: 'Hosted only', items: ['Lose the customer', 'Or keep a second sign-in system'], at: 2 },
  ],
})));

await scene('inside', () => card(cards.tiles({
  heading: 'What stays inside',
  items: [
    { who: 'Served by TwerkOS', title: 'Every page and email', items: ['Admin UI, hosted sign-in', 'Admin Portal, emails', 'No CDN, license server or account'], at: 0 },
    { who: 'Their database', title: 'Every secret', items: ['Users and password hashes', 'Sessions and signing keys', 'Events'], at: 1 },
    { who: 'Your app', title: 'The same SDK calls', items: ['AuthKit, organizations, roles', 'SSO, Directory Sync, webhooks', 'Only the address and keys change'], at: 2 },
  ],
})));

await scene('outbound', () => card(doc(`
<style>[data-at] { opacity:0; transition:opacity .45s } [data-at].on { opacity:1 } td { font-size:19px } code { font:600 16px ui-monospace,Menlo,monospace; color:var(--ok) }</style>
<div class="wrap" style="gap:18px">
  <h2>Every outbound connection, and how to turn it off</h2>
  <table>
    <tr><th>Feature</th><th>Connects to</th><th>In a closed network</th></tr>
    <tr data-at="1"><td>Usage statistics (base image)</td><td>stats.authit.dev</td><td><code>PHASETWO_ANALYTICS_DISABLED=true</code></td></tr>
    <tr data-at="1"><td>Breached-password check</td><td>api.pwnedpasswords.com</td><td>Off unless chosen, or a mirror</td></tr>
    <tr data-at="1"><td>Google fonts in branding · social sign-in</td><td>Google, the providers</td><td>Don’t choose them</td></tr>
    <tr data-at="2"><td>SSO · Directory Sync</td><td>Their identity provider · their SCIM client calls in</td><td>Hosts they name</td></tr>
    <tr data-at="2"><td>Webhooks · email</td><td>Your app’s endpoints · their SMTP relay</td><td>Hosts they name</td></tr>
  </table>
  <div class="dim" data-at="0" style="font-size:18px">docs/self-hosted-and-air-gapped.md#outbound-connections</div>
</div>`)));

await scene('compose', async () => {
  await card(code({ files: [{ name: 'demo/air-gapped/docker-compose.yml (abridged)', lines: [
    ['net', 'networks:'],
    ['net', '  airgap:'],
    ['net', '    internal: true             # no route to anything outside'],
    'services:',
    ['pg', '  postgres:  { image: postgres:17, networks: [airgap] }'],
    ['tw', '  twerkos:'],
    ['tw', '    image: quay.io/garth/twerkos'],
    ['tw', '    command: start --optimized'],
    ['tw', '    networks: [airgap]'],
    ['tw', '    environment:'],
    ['tw', '      KC_DB_URL: jdbc:postgresql://postgres/twerkos'],
    ['tw', '      KC_HOSTNAME: http://twerkos:8080'],
    ['tw', '      PHASETWO_ANALYTICS_DISABLED: "true"'],
    ['tw', '    volumes: [../ci/templates:/opt/keycloak/data/twerkos-import:ro]'],
    ['ts', '  tests:'],
    ['ts', '    image: mcr.microsoft.com/playwright:v1.56.1-noble'],
    ['ts', '    networks: [airgap]'],
    ['ts', '    command: node --test …  # the WorkOS SDK and Chromium'],
  ] }] }));
  await focus(page(), 'net');
  await at(1);
  await focus(page(), 'tw');
});

await scene('run', async () => {
  await card(terminal('twerkos'));
  await command(page(), `docker compose -f ${FILE} up \\\n    --abort-on-container-exit --exit-code-from tests`, 14);
  await run(page(), 'docker', ['compose', ...files, 'up', '--abort-on-container-exit', '--exit-code-from', 'tests'], {
    cwd: ROOT,
    show: (l) => {
      const m = l.match(/^tests-1\s+\|\s?(.*)$/);
      if (m) {
        const t = m[1];
        if (/^✔/.test(t)) return [`tests-1  | ${t.replace(/ \([\d.]+m?s\)$/, '')}`, 'ok'];
        if (/^✖/.test(t)) return [`tests-1  | ${t}`, 'bad'];
        if (/^ℹ (tests|pass|fail) /.test(t)) return [`tests-1  | ${t}`, 'hl'];
        if (/^TwerkOS answers/.test(t)) return [`tests-1  | ${t}`];
        return null;
      }
      if (/Container .*(Running|Started|Created)$/.test(l.trim())) return [l.trim(), 'dim'];
      if (/exited with code/.test(l)) return [l.trim(), 'dim'];
      return null;
    },
  });
  await pause(1500);
  // up --abort-on-container-exit stops everything; the proof needs the server again (no need to wait)
  compose('start', 'postgres', 'twerkos');
});

await scene('proof', async () => {
  await card(terminal('twerkos'));
  await command(page(), `docker compose -f ${FILE} exec twerkos \\\n    bash -c 'exec 3<>/dev/tcp/1.1.1.1/443 && echo connected'`, 14);
  await run(page(), 'docker', ['compose', ...files, 'exec', '-T', 'twerkos', 'bash', '-c', 'exec 3<>/dev/tcp/1.1.1.1/443 && echo connected'], { cwd: ROOT, show: (l) => (l.trim() ? [l, /unreachable/.test(l) ? 'hl' : ''] : null) });
  await at(1);
  await command(page(), `docker compose -f ${FILE} logs twerkos \\\n    | grep -iE 'usage statistics|UnknownHost|unreachable|timed out'`, 12);
  await run(page(), 'sh', ['-c', `docker compose ${files.join(' ')} logs --no-color twerkos | grep -iE 'usage statistics|UnknownHost|unreachable|timed out'`], {
    cwd: ROOT, show: (l) => (l.trim() ? [l.replace(/^twerkos-1\s+\|\s?/, 'twerkos-1  | '), 'ok'] : null),
  });
  await pause(3000);
});

await scene('image', async () => {
  await card(code({ files: [{ name: 'Bringing it in', lines: [
    ['img', '# on a connected machine'],
    ['img', 'docker pull quay.io/garth/twerkos:20261219205750'],
    ['img', 'docker save quay.io/garth/twerkos:20261219205750 | gzip > twerkos-20261219205750.tar.gz'],
    ['img', 'sha256sum twerkos-20261219205750.tar.gz        # and again on the other side'],
    '',
    ['img', '# inside'],
    ['img', 'docker load < twerkos-20261219205750.tar.gz'],
    ['img', 'docker tag quay.io/garth/twerkos:20261219205750 registry.internal/twerkos:20261219205750'],
    ['img', 'docker push registry.internal/twerkos:20261219205750'],
    '',
    ['mig', '# moving from WorkOS: migrate on a connected server, through the cutover, then'],
    ['mig', 'pg_dump -Fc twerkos > twerkos.dump          # outside'],
    ['mig', 'pg_restore -d twerkos twerkos.dump          # inside'],
  ] }] }));
  await focus(page(), 'img');
  await at(1);
  await focus(page(), 'mig');
});

await scene('end', () => card(cards.end({ name: 'Self-hosted and air-gapped', sub: 'The WorkOS API, with no route out.', doc: 'docs/self-hosted-and-air-gapped.md' })));
await r.finish();
compose('down', '-v');
