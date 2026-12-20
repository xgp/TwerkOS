// Records the CI video (about two and a half minutes): demo/ci's template, TwerkOS started with it on
// port 8080, the example app's tests on the unchanged WorkOS SDK, Alice signing in on the hosted page
// (in the recorded browser) and the Playwright test of it, then the GitHub Actions and GitLab CI steps.
// Everything in the terminal is run for real; port 8080 must be free, and demo/ci needs `npm ci`.
//   node tools/media/narrate.mjs local/media/ci tools/media/ci-narration.json
//   node tools/media/record-ci.mjs local/media/ci
//   node tools/media/assemble-narrated.mjs local/media/ci ci
// TWERKOS_IMAGE picks the image (default quay.io/garth/twerkos:latest); EXTRA_MOUNT adds one more
// -v to the docker run (to try an extension jar the image does not have yet), and is not shown.
import { execFileSync } from 'node:child_process';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { recorder } from './rec.mjs';
import * as cards from './feature-cards.mjs';
import { code, command, focus, print, run, terminal } from './term-cards.mjs';

const DIR = process.argv[2] ?? 'local/media/ci';
const CI = fileURLToPath(new URL('../../demo/ci/', import.meta.url));
const IMAGE = process.env.TWERKOS_IMAGE ?? 'quay.io/garth/twerkos:latest';
const KEY = 'sk_test_TwerkOSCiKeyNotASecret00000000000';
const CLIENT = 'client_01C1TEST000000000000000000';
const { WorkOS } = createRequire(CI + 'package.json')('@workos-inc/node');
const workos = new WorkOS(KEY, { clientId: CLIENT, apiHostname: 'localhost', port: 8080, https: false });

const docker = (...a) => execFileSync('docker', a, { stdio: ['ignore', 'pipe', 'pipe'] }).toString().trim();
try { docker('rm', '-f', 'twerkos'); } catch {}

const r = await recorder({ dir: DIR, narration: 'ci-narration.json', name: 'ci' });
const { scene, at, click, type, point, pause, card } = r;
const page = () => r.page;

await scene('title', () => card(cards.title({ name: 'TwerkOS in CI', sub: 'Your app’s auth tests, against a fresh WorkOS API', note: 'One container · A template · The unchanged SDK' })));

await scene('why', () => card(cards.tiles({
  heading: 'Testing sign-in when the API is hosted',
  items: [
    { who: 'Shared staging', title: 'One environment for every job', items: ['Users pile up between runs', 'Branches see each other’s data'], at: 0 },
    { who: 'An environment per run', title: 'Created through the API', items: ['A real key in every job', 'Cleanup when a run fails'], at: 1 },
    { who: 'TwerkOS', title: 'A container in the job', items: ['Started empty, seeded from a template', 'Thrown away at the end'], at: 2 },
  ],
})));

await scene('template', async () => {
  await card(code({ files: [{ name: 'templates/ci.json (abridged)', lines: [
    '{ "environments": [{',
    ['env', '  "name": "CI", "hostname": "localhost", "origin": "http://localhost:8080",'],
    ['perm', '  "permissions": [{ "slug": "billing:manage", "name": "Manage billing" },'],
    ['perm', '                  { "slug": "members:invite", "name": "Invite members" }],'],
    ['perm', '  "roles": [{ "slug": "admin", "name": "Admin", "permissions": ["billing:manage", "members:invite"] }],'],
    ['app', '  "applications": [{ "client_id": "client_01C1TEST000000000000000000", "name": "App under test",'],
    ['app', '                     "redirect_uris": ["http://localhost:3000/callback"] }],'],
    ['app', '  "api_keys": [{ "name": "CI key", "value": "sk_test_TwerkOSCiKeyNotASecret00000000000" }],'],
    ['org', '  "organizations": [{ "name": "Acme", "domains": ["acme.test"] },'],
    ['org', '                    { "name": "Globex", "domains": ["globex.test"] }],'],
    ['org', '  "users": [{ "email": "alice@acme.test", "password": "ci-password-alice",'],
    ['org', '              "memberships": [{ "organization": "Acme", "role": "admin" }] },'],
    ['org', '            { "email": "bob@acme.test", "password": "ci-password-bob",'],
    ['org', '              "memberships": [{ "organization": "Acme" }] }]'],
    '}] }',
  ] }] }));
  await at(1);
  await focus(page(), ['env', 'perm', 'app']);
  await at(2);
  await focus(page(), 'org');
  await at(3);
  await focus(page(), 'app');
});

await scene('start', async () => {
  await card(terminal('my-app/test'));
  await command(page(), 'docker run -d --name twerkos -p 8080:8080 -e PHASETWO_ANALYTICS_DISABLED=true \\\n    -v "$PWD/templates:/opt/keycloak/data/twerkos-import:ro" \\\n    quay.io/garth/twerkos start-dev', 9);
  const extra = process.env.EXTRA_MOUNT ? ['-v', process.env.EXTRA_MOUNT] : [];
  const id = docker('run', '-d', '--name', 'twerkos', '-p', '8080:8080', '-e', 'PHASETWO_ANALYTICS_DISABLED=true',
    '-v', `${CI}templates:/opt/keycloak/data/twerkos-import:ro`, ...extra, IMAGE, 'start-dev');
  await print(page(), id, 'dim');
  await command(page(), 'npm run wait');
  const t = Date.now();
  await run(page(), 'npm', ['run', 'wait'], { cwd: CI, show: (l) => (l.startsWith('>') ? [l, 'dim'] : l.trim() ? [l, 'ok'] : null) });
  await print(page(), `(${((Date.now() - t) / 1000).toFixed(0)} s)`, 'dim');
  await pause(2500);
});

await scene('tests', async () => {
  await card(terminal('my-app/test'));
  await command(page(), 'npm test');
  // the spec reporter, as in a developer's terminal (a pipe gets TAP)
  await run(page(), 'npm', ['test'], {
    cwd: CI, env: { NODE_OPTIONS: '--test-reporter=spec' },
    show: (l) => (!l.trim() ? null : l.startsWith('>') ? [l, 'dim'] : /^\s*✔/.test(l) ? [l.replace(/ \([\d.]+m?s\)$/, ''), 'ok'] : /^\s*✖/.test(l) ? [l, 'bad'] : /^ℹ (tests|pass|fail)/.test(l) ? [l, 'hl'] : /^ℹ/.test(l) ? null : l),
  });
});

await scene('browser', async () => {
  // the app's callback is answered here, in the browser, so that nothing needs to listen on port 3000
  const cdp = await r.context.newCDPSession(page());
  let code;
  const gotCode = new Promise((resolve) => cdp.on('Fetch.requestPaused', async (e) => {
    // the callback, and anything the page asks for after it (its favicon), answered alike
    code ??= new URL(e.request.url).searchParams.get('code');
    await cdp.send('Fetch.fulfillRequest', { requestId: e.requestId, responseCode: 200, responseHeaders: [{ name: 'Content-Type', value: 'text/html' }],
      body: Buffer.from('<!doctype html><body style="font:20px system-ui;padding:40px;background:#fff">App under test: signing in…</body>').toString('base64') });
    if (code) resolve();
  }));
  await cdp.send('Fetch.enable', { patterns: [{ urlPattern: 'http://localhost:3000/*', requestStage: 'Request' }] });
  await page().goto(workos.userManagement.getAuthorizationUrl({ provider: 'authkit', clientId: CLIENT, redirectUri: 'http://localhost:3000/callback' }));
  await at(1);
  await type(page().getByLabel('Email'), 'alice@acme.test', 45);
  await click(page().getByRole('button', { name: /sign in/i }));
  await type(page().locator('#password'), 'ci-password-alice', 45);
  await click(page().getByRole('button', { name: /sign in/i }));
  await gotCode;
  await at(2);
  const auth = await workos.userManagement.authenticateWithCode({ clientId: CLIENT, code });
  const claims = JSON.parse(Buffer.from(auth.accessToken.split('.')[1], 'base64url'));
  await card(code_({ code, auth, claims }));
  await at(3);
  await card(terminal('my-app/test'));
  await command(page(), 'npm run test:e2e');
  await run(page(), 'npm', ['run', 'test:e2e'], {
    cwd: CI, env: { NODE_OPTIONS: '--test-reporter=spec', PLAYWRIGHT_CHANNEL: 'chrome' },
    show: (l) => (!l.trim() ? null : l.startsWith('>') ? [l, 'dim'] : /^\s*✔/.test(l) ? [l.replace(/ \([\d.]+m?s\)$/, ''), 'ok'] : /^\s*✖/.test(l) ? [l, 'bad'] : /^ℹ (tests|pass|fail)/.test(l) ? [l, 'hl'] : /^ℹ/.test(l) ? null : l),
  });
});

/** The callback, as the app sees it: the code, then what authenticateWithCode returned. */
function code_({ code, auth, claims }) {
  return cards.tiles({
    heading: 'http://localhost:3000/callback',
    items: [
      { who: 'The browser brings', title: 'A code', items: [`<code>code=${code.slice(0, 18)}…</code>`, 'From the hosted sign-in page'] },
      { who: 'authenticateWithCode returns', title: auth.user.email, items: [
        `<code>organizationId: ${auth.organizationId}</code>`,
        `<code>role: ${claims.role}</code>`,
        `<code>permissions: ${claims.permissions.join(', ')}</code>`,
      ] },
    ],
  });
}

await scene('workflow', async () => {
  await card(code({ files: [
    { name: '.github/workflows/test.yml', lines: [
      ['gh', 'steps:'],
      ['gh', '  - uses: actions/checkout@v4'],
      ['gh', '  - run: |'],
      ['gh', '      docker run -d --name twerkos -p 8080:8080 \\'],
      ['gh', '        -e PHASETWO_ANALYTICS_DISABLED=true \\'],
      ['gh', '        -v "$PWD/test/twerkos:/opt/keycloak/…:ro" \\'],
      ['gh', '        quay.io/garth/twerkos:20261219205750 start-dev'],
      ['gh', '  - uses: actions/setup-node@v4'],
      ['gh', '  - run: npm ci'],
      ['gh', '  - run: npm run wait'],
      ['gh', '  - run: npm test'],
    ] },
    { name: 'Dockerfile, then .gitlab-ci.yml', lines: [
      ['gl', 'FROM quay.io/garth/twerkos:20261219205750'],
      ['gl', 'COPY test/twerkos/ /opt/keycloak/data/twerkos-import/'],
      ['gl', 'CMD ["start-dev"]'],
      '',
      ['gl', 'test:'],
      ['gl', '  image: node:22'],
      ['gl', '  services:'],
      ['gl', '    - { name: …/my-app/twerkos-ci, alias: twerkos }'],
      ['gl', '  variables:'],
      ['gl', '    TWERKOS_HOSTNAME: twerkos'],
      ['gl', '    WORKOS_API_HOSTNAME: twerkos'],
      ['gl', '  script: [npm ci, npm test]'],
    ] },
  ] }));
  await focus(page(), 'gh');
  await at(1);
  await focus(page(), 'gl');
  await at(2);
  await focus(page(), []);
});

await scene('end', () => card(cards.end({ name: 'TwerkOS in CI', sub: 'A fresh WorkOS API for every test run.', doc: 'docs/ci-testing.md' })));
await r.finish();
try { docker('rm', '-f', 'twerkos'); } catch {}
