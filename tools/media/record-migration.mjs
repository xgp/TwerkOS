// Records the migration video (about four and a half minutes): a real migration in the admin UI of
// the development stack, from the rehearsal's WorkOS emulator into env-m.
//   node tools/media/narrate.mjs local/media/migration tools/media/migration-narration.json
//   node tools/media/record-migration.mjs local/media/migration      # migration.webm and cues.json
//   node tools/media/assemble-narrated.mjs local/media/migration migration
// It needs a fresh env-m and emulator, as the rehearsal starts (stack/scripts/migration-rehearsal/
// rehearse.sh up to `run.mjs prepare`): the video connects, uploads and imports. See README.md.
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { launch, SIZE } from './lib.mjs';
import * as cards from './migration-cards.mjs';
import { MARK_BITS, OVERLAY } from './overlay.mjs';
import { KEY, email } from '../../stack/scripts/migration-rehearsal/fixture.mjs';

const ROOT = new URL('../../', import.meta.url);
const DIR = process.argv[2] ?? 'local/media/migration';
const REHEARSAL = new URL('local/migration-rehearsal/', ROOT).pathname;
mkdirSync(DIR, { recursive: true });
const { scenes } = JSON.parse(readFileSync(new URL('migration-narration.json', import.meta.url)));
const timing = JSON.parse(readFileSync(join(DIR, 'timing.json')));
const stack = JSON.parse(readFileSync(new URL('local/stack.json', ROOT)));
const TEAM = { email: stack.team.members['dashboard-admin'], password: stack.team.password };
const EMU = 'http://localhost:4100';
const GAP = 350;
const TAIL = 700;

const browser = await launch();
const context = await browser.newContext({ viewport: SIZE, colorScheme: 'light', ignoreHTTPSErrors: true, recordVideo: { dir: DIR, size: SIZE } });
const page = await context.newPage();
const t0 = Date.now();
const now = () => (Date.now() - t0) / 1000;
const state = { caption: '', x: -50, y: -50, mark: 0, bits: MARK_BITS };
const draw = () => page.evaluate(OVERLAY, { ...state }).catch((e) => { if (!/context was destroyed|navigation/i.test(e.message)) console.error('overlay:', e.message); });
page.on('load', draw);
page.on('domcontentloaded', draw);
const pause = (ms) => page.waitForTimeout(ms);

async function point(locator, { wait = 300 } = {}) {
  await locator.waitFor({ timeout: 30_000 });
  await locator.scrollIntoViewIfNeeded();
  const b = await locator.boundingBox();
  const x = b.x + Math.min(b.width / 2, 160), y = b.y + b.height / 2;
  await page.mouse.move(x, y, { steps: 14 });
  Object.assign(state, { x, y });
  await pause(wait);
}
async function click(locator, opts) {
  await point(locator, opts);
  await locator.click();
}
async function type(locator, text, delay = 28) {
  await click(locator, { wait: 120 });
  await locator.pressSequentially(text, { delay });
}
/** Scrolls the page smoothly so that the locator is near the top. */
async function scrollTo(locator) {
  await locator.waitFor({ timeout: 30_000 });
  await locator.evaluate((el) => el.scrollIntoView({ behavior: 'smooth', block: 'start' }));
  await pause(900);
}
async function card(html) {
  Object.assign(state, { x: -50, y: -50 });
  await page.setContent(html);
  await draw();
}

// A scene: its sentences as captions on their own clock, its actions alongside. `at(n)` waits for
// sentence n; a card's [data-at=n] elements appear when it starts.
const cues = [];
let started = [];
const at = (n) => started[n].promise;
async function scene(id, actions) {
  const sentences = scenes.find((s) => s.id === id).sentences;
  started = sentences.map(() => { let resolve; const promise = new Promise((r) => (resolve = r)); return { promise, resolve }; });
  const spoken = (async () => {
    for (const [i, text] of sentences.entries()) {
      state.caption = text;
      state.mark = cues.length + 1;
      await draw();
      await page.evaluate((n) => document.querySelectorAll(`[data-at="${n}"]`).forEach((e) => e.classList.add('on')), i).catch(() => {});
      cues.push({ scene: id, i, at: now() });
      started[i].resolve();
      await new Promise((r) => setTimeout(r, timing[id][i] * 1000 + GAP));
    }
  })();
  const t = now();
  await Promise.all([spoken, actions()]);
  await pause(TAIL);
  console.log(`${id}: ${(now() - t).toFixed(1)} s (speech ${timing[id].reduce((a, b) => a + b, 0).toFixed(1)} s)`);
}

async function migrationState() {
  return page.evaluate(() => document.querySelector('[data-testid="migration-state"]')?.textContent ?? '');
}

// Signed in before the first scene: the video starts at the first sentence.
await page.goto(stack.team.url);
await page.waitForSelector('#username', { timeout: 30_000 });
await page.fill('#username', TEAM.email);
if (!(await page.locator('#password').count())) await page.click('#kc-login');
await page.fill('#password', TEAM.password);
await page.click('#kc-login');
await page.getByTestId('environment-switcher').waitFor({ timeout: 30_000 });
await page.getByTestId('environment-switcher').click();
await page.getByTestId('environment-option').filter({ hasText: 'Migration rehearsal' }).click();
await page.getByTestId('environment-title').filter({ hasText: 'Migration rehearsal' }).waitFor();
const base = page.url().replace(/\/get-started$/, '');
const nav = (label) => page.getByTestId('section-column').getByRole('link', { name: label, exact: true });

await scene('title', () => card(cards.title()));
await scene('trial', () => card(cards.trial()));

await scene('source', async () => {
  await page.goto(`${base}/migration`);
  await page.getByText('Connect a WorkOS environment').waitFor();
  await pause(900);
  await click(nav('WorkOS source'));
  await page.getByRole('heading', { name: 'WorkOS source' }).waitFor();
  await at(1);
  await click(page.getByRole('button', { name: 'Connect', exact: true }));
  await type(page.getByLabel('WorkOS API key'), KEY, 12);
  await type(page.getByLabel('SSO host'), 'sso-m.localhost');
  await at(2);
  await click(page.getByLabel('Also accept this key as an API key of this environment'));
  await pause(900);
  await click(page.getByRole('button', { name: 'Test and save' }));
  await page.getByTestId('key-last4').waitFor();
  await at(3);
  await point(page.getByRole('button', { name: 'Upload password CSV' }));
  await page.getByTestId('password-csv').setInputFiles(join(REHEARSAL, 'passwords.csv'));
  await page.getByTestId('password-result').waitFor();
  await pause(1500);
  await point(page.getByRole('button', { name: 'Upload connection file' }));
  await page.getByTestId('connection-file').setInputFiles(join(REHEARSAL, 'connection-file.json'));
  await page.getByTestId('connection-file-result').waitFor();
});

await scene('import', async () => {
  await click(nav('Data sync'));
  await page.getByTestId('start-import').waitFor();
  await pause(600);
  await click(page.getByTestId('start-import'));
  await at(1);
  await click(nav('Status'));
  await page.getByTestId('migration-state').waitFor();
  await at(3);
  // the import runs on: wait for it here, on the Status page
  const until = Date.now() + 300_000;
  while (!/Live sync/.test(await migrationState()) && Date.now() < until) await pause(1000);
  await pause(800);
  await click(nav('Data sync'));
  await page.getByTestId('step-users').waitFor();
});

await scene('live', async () => {
  await scrollTo(page.getByRole('heading', { name: 'Live sync', exact: true }));
  await at(1);
  // a change on WorkOS while the sync runs: a user renamed
  const users = await (await fetch(`${EMU}/user_management/users?limit=100`, { headers: { Authorization: `Bearer ${KEY}` } })).json();
  const u = users.data.find((x) => x.email === email(5));
  await fetch(`${EMU}/user_management/users/${u.id}`, { method: 'PUT', headers: { Authorization: `Bearer ${KEY}`, 'Content-Type': 'application/json' }, body: JSON.stringify({ first_name: 'Priya' }) });
  const events = page.getByTestId('recent-events');
  await scrollTo(page.getByRole('heading', { name: 'Recent events', exact: true }));
  await events.getByText('user.updated').first().waitFor({ timeout: 60_000 });
  await point(events.getByText('user.updated').first());
});

await scene('carried', () => card(cards.carried()));

await scene('apps', async () => {
  await page.goto(`${base}/migration/apps`);
  await page.getByText('Rehearsal app').first().waitFor();
  await pause(800);
  await click(page.getByText('Rehearsal app').first());
  await at(1);
  await pause(1200);
  await click(page.getByText('Events API consumers').first());
});

await scene('sso', async () => {
  await click(nav('SSO connections'));
  await page.getByText('Acme Rehearsal').first().waitFor();
  await at(1);
  await click(page.getByText('Acme Rehearsal').first());
  await at(2);
  await click(page.getByText('Globex Rehearsal').first());
  await point(page.getByTestId('connection-detail').getByText('Add this URL'));
  await at(3);
  await scrollTo(page.getByTestId('it-message'));
  await point(page.getByTestId('it-message'));
});

await scene('directories', async () => {
  await click(nav('Directories'));
  await page.getByTestId('directories').waitFor();
});

await scene('cutover', async () => {
  await click(nav('Cutover'));
  await page.getByTestId('checklist').waitFor();
  await pause(800);
  await point(page.getByTestId('checklist'));
  await at(1);
  await click(page.getByLabel('Configuration is frozen on WorkOS'));
  await pause(900);
  await click(page.getByLabel('The DNS records below are ready to change'));
  await pause(900);
  await point(page.getByTestId('start-cutover'));
  await at(2);
  await scrollTo(page.getByRole('heading', { name: 'DNS records', exact: true }));
  await at(3);
  await scrollTo(page.getByRole('heading', { name: 'Window', exact: true }));
});

await scene('people', () => card(cards.people()));
await scene('end', () => card(cards.end()));
await pause(1200);

const video = page.video();
await context.close();
await browser.close();
renameSync(await video.path(), join(DIR, 'migration.webm'));
writeFileSync(join(DIR, 'cues.json'), JSON.stringify({ length: now(), cues }, null, 2));
console.log(`${join(DIR, 'migration.webm')}, ${now().toFixed(1)} s`);
