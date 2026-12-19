// Records the Directory Sync video (about three and a half minutes): a directory set up in the admin
// UI of the development stack, the IT admin's idp-wizard, Okta's changes arriving (okta-standin.mjs
// sends Okta's own SCIM requests), and a directory migrated from WorkOS (the rehearsal's stand-in).
//   node tools/media/narrate.mjs local/media/dsync tools/media/dsync-narration.json
//   tools/media/setup-dsync.sh                                  # before every take
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-dsync.mjs local/media/dsync
//   node tools/media/assemble-narrated.mjs local/media/dsync dsync
// See README.md.
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { launch, SIZE } from './lib.mjs';
import * as cards from './dsync-cards.mjs';
import { okta } from './okta-standin.mjs';
import { MARK_BITS, OVERLAY } from './overlay.mjs';
import { DIR_KEY, oktaId } from '../../stack/scripts/migration-rehearsal/fixture.mjs';

const ROOT = new URL('../../', import.meta.url);
const DIR = process.argv[2] ?? 'local/media/dsync';
mkdirSync(DIR, { recursive: true });
const { scenes } = JSON.parse(readFileSync(new URL('dsync-narration.json', import.meta.url)));
const timing = JSON.parse(readFileSync(join(DIR, 'timing.json')));
const stack = JSON.parse(readFileSync(new URL('local/stack.json', ROOT)));
const setup = JSON.parse(readFileSync(new URL('local/media/dsync/setup.json', ROOT)));
const REHEARSAL = new URL('local/migration-rehearsal/', ROOT).pathname;
const TEAM = { email: stack.team.members['dashboard-admin'], password: stack.team.password };
const EMU = 'http://localhost:4100';
const GAP = 350;
const TAIL = 700;
const MAYA = 'maya@acme-demo.com', JORDAN = 'jordan@acme-demo.com', PRIYA = 'priya@acme-demo.com', SAM = 'sam@okafor-consulting.com';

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
  let b;
  // a table re-rendered after a reload replaces its rows: find the row again
  for (let i = 0; ; i++) {
    try {
      await locator.waitFor({ timeout: 30_000 });
      await pause(150);
      await locator.scrollIntoViewIfNeeded();
      // keep wide panes from scrolling sideways
      await locator.evaluate((el) => { for (let p = el.parentElement; p; p = p.parentElement) p.scrollLeft = 0; });
      b = await locator.boundingBox();
      if (b) break;
    } catch (e) {
      if (i >= 4 || !/not attached|detached/i.test(e.message)) throw e;
    }
    await pause(300);
  }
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
  await locator.fill('');
  await locator.pressSequentially(text, { delay });
}
async function scrollTo(locator) {
  await locator.waitFor({ timeout: 30_000 });
  await locator.evaluate((el) => el.scrollIntoView({ behavior: 'smooth', block: 'start', inline: 'nearest' }));
  await pause(900);
  await locator.evaluate((el) => { for (let p = el.parentElement; p; p = p.parentElement) p.scrollLeft = 0; });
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

// Signed in before the first scene: the video starts at the first sentence.
await page.goto(stack.team.url);
await page.waitForSelector('#username', { timeout: 30_000 });
await page.fill('#username', TEAM.email);
if (!(await page.locator('#password').count())) await page.click('#kc-login');
await page.fill('#password', TEAM.password);
await page.click('#kc-login');
await page.getByTestId('environment-switcher').waitFor({ timeout: 30_000 });
async function environment(name) {
  await page.getByTestId('environment-switcher').click();
  await page.getByTestId('environment-option').filter({ hasText: name }).click();
  await page.getByTestId('environment-title').filter({ hasText: name }).waitFor();
  await page.waitForURL(/environment_[^/]+/);
  return page.url().match(/^(.*\/environment_[^/]+)/)[1];
}
const baseM = await environment('Migration rehearsal');
const base = await environment('Directory Sync demo');
const orgPage = (tab = '') => `${base}/organizations/${setup.org}${tab}`;
const row = (text) => page.getByTestId('table-row').filter({ hasText: text });
let dirId, idp;

await scene('title', () => card(cards.title()));
await scene('what', () => card(cards.what()));

await scene('setup', async () => {
  await page.goto(orgPage());
  await page.getByTestId('set-up-directory').waitFor();
  await pause(600);
  await point(page.getByTestId('set-up-directory'));
  await at(1);
  await click(page.getByTestId('set-up-directory'));
  const dialog = page.getByRole('dialog');
  const name = dialog.getByTestId('directory-name');
  if (await name.count()) await type(name, 'Acme Okta');
  await point(dialog.getByTestId('directory-type-select'));
  await dialog.getByTestId('directory-type-select').selectOption('okta scim v2.0');
  await pause(700);
  await click(dialog.getByRole('button', { name: 'Create directory' }));
  await page.getByTestId('directory-type').waitFor();
  dirId = page.url().match(/directories\/([^/?#]+)/)[1];
  await at(2);
  await point(page.getByText('Endpoint', { exact: true }).first(), { wait: 1200 });
  await click(page.getByRole('tab', { name: 'Tokens' }));
  await click(page.getByTestId('generate-token'));
  const token = (await page.getByTestId('secret-value').textContent()).trim();
  await point(page.getByTestId('secret-value'), { wait: 1500 });
  await click(page.getByRole('button', { name: 'Done' }));
  const endpoint = (await page.getByText(/\/scim\/v2\.0\//).first().textContent()).match(/https:\/\/\S+\/scim\/v2\.0\/[A-Za-z0-9]+/)[0];
  idp = okta(endpoint, token);
});

await scene('wizard', async () => {
  await click(page.getByRole('link', { name: 'Acme', exact: true }).first());
  await page.getByRole('button', { name: 'Invite contact' }).waitFor();
  await at(1);
  await click(page.getByRole('button', { name: 'Invite contact' }));
  // Directory Sync alone
  for (const v of ['domain_verification', 'sso', 'dsync']) {
    const box = page.getByTestId(`intent-${v}`);
    if (!(await box.count())) continue;
    const input = (await box.locator('input').count()) ? box.locator('input') : box;
    if ((await input.isChecked()) !== (v === 'dsync')) await click(box, { wait: 150 });
  }
  await pause(500);
  await click(page.getByTestId('setup-next'));
  const link = (await page.getByTestId('setup-link').textContent()).trim();
  await point(page.getByTestId('setup-link'), { wait: 900 });
  await at(2);
  await page.goto(link);
  const chooser = page.getByRole('button', { name: 'Directory Sync' });
  const verify = page.getByRole('button', { name: 'Verify SCIM is enabled', exact: true });
  await Promise.race([chooser.waitFor({ timeout: 30_000 }), verify.waitFor({ timeout: 30_000 })]);
  if (await chooser.count()) await click(chooser);
  await pause(800);
  await click(verify);
  const next = page.getByRole('button', { name: /^Continue/ }).last();
  await page.waitForFunction(() => [...document.querySelectorAll('button')].some((b) => /^Continue/.test(b.textContent.trim()) && !b.disabled));
  await click(next);
  await page.getByText('Create an Okta SCIM application').last().waitFor();
  await pause(1800);
  await click(next);
  await at(3);
  await click(page.getByRole('button', { name: 'Generate token and configure', exact: true }));
  await page.waitForFunction(() => [...document.querySelectorAll('button')].some((b) => /^Continue/.test(b.textContent.trim()) && !b.disabled));
  await click(next);
  await point(page.getByText(/\/scim\/v2\/organizations\//).last(), { wait: 1200 });
  await point(page.getByText('Copy this value now', { exact: false }).first());
});

await scene('provision', async () => {
  await page.goto(`${base}/directories/${dirId}`);
  await page.getByTestId('directory-type').waitFor();
  await at(1);
  await idp.user(1, 'Maya', 'Chen', MAYA);
  await idp.user(2, 'Jordan', 'Reyes', JORDAN);
  await idp.user(3, 'Priya', 'Natarajan', PRIYA);
  await idp.user(4, 'Sam', 'Okafor', SAM);
  await idp.group('Engineering', [MAYA, JORDAN, SAM]);
  await idp.group('Admins', [PRIYA]);
  await page.reload();
  await page.getByRole('tab', { name: 'Users · 4' }).waitFor();
  await point(row('Maya Chen'), { wait: 900 });
  await click(page.getByRole('tab', { name: 'Groups · 2' }));
  await row('Engineering').waitFor();
  await at(2);
  await page.goto(orgPage('/users'));
  await point(row(PRIYA), { wait: 900 });
  await point(row(JORDAN));
  await at(3);
  await point(row(SAM), { wait: 1600 });
  await click(page.getByRole('tab', { name: 'Invites' }).or(page.getByRole('link', { name: 'Invites', exact: true })).first());
  await point(row(SAM));
});

await scene('roles', async () => {
  await page.goto(`${base}/directories/${dirId}/roles`);
  await page.getByLabel('Role of Admins').waitFor();
  await scrollTo(page.getByText('Default role', { exact: true }).first());
  await at(1);
  await point(page.getByLabel('Role of Admins'));
  await page.getByLabel('Role of Admins').selectOption('admin');
  await page.getByTestId('toast').waitFor();
  await pause(1200);
  await at(2);
  await page.goto(orgPage('/users'));
  await point(row(PRIYA), { wait: 900 });
});

await scene('changes', async () => {
  await at(1);
  await idp.rename(JORDAN, 'Jordan', 'Reyes-Park');
  await page.reload();
  await point(row('Reyes-Park'), { wait: 600 });
  await at(2);
  await idp.add('Admins', JORDAN);
  await page.reload();
  await point(row(JORDAN), { wait: 600 });
  await at(3);
  await idp.deactivate(MAYA);
  await page.reload();
  await point(row(MAYA), { wait: 600 });
  await at(4);
  await page.goto(`${base}/directories/${dirId}/events`);
  await point(page.getByTestId('event-row').first(), { wait: 1500 });
  await page.goto(`${base}/events`);
  await point(page.getByTestId('event-row').filter({ hasText: 'organization_membership' }).first());
});

await scene('migrate', async () => {
  await card(cards.migrate());
  await at(2);
  await pause(2500);
  await page.goto(`${baseM}/migration/directories`);
  await page.getByTestId('directory-counts').waitFor();
  await pause(600);
  await click(page.getByText('Acme Rehearsal').first());
  await page.getByTestId('directory-detail').waitFor();
  await scrollTo(page.getByTestId('inferred-roles'));
  await point(page.getByTestId('inferred-role').first(), { wait: 900 });
  await click(page.getByRole('button', { name: /^Confirm/ }));
  await page.getByTestId('toast').waitFor();
});

await scene('switch', async () => {
  const detail = page.getByTestId('directory-detail');
  await scrollTo(detail);
  await point(detail.getByTestId('idp-change'), { wait: 600 });
  await at(1);
  await point(detail.getByTestId('token-status'));
  // the IdP admin changes the base URL only: its WorkOS token and WorkOS's SCIM ids come here
  const tokens = JSON.parse(readFileSync(join(REHEARSAL, 'scim-tokens.json'), 'utf8'));
  const token = tokens[DIR_KEY];
  const scimUsers = (await (await fetch(`${EMU}/scim/v2.0/${DIR_KEY}/Users?count=100`, { headers: { Authorization: `Bearer ${token}` } })).json()).Resources;
  const s5 = scimUsers.find((r) => r.externalId === oktaId(5));
  const r = await fetch(`https://env-m.localhost:8443/scim/v2.0/${DIR_KEY}/Users/${s5.id}`, {
    method: 'PATCH',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/scim+json', 'User-Agent': 'Okta SCIM Client 1.0.0' },
    body: JSON.stringify({ schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'], Operations: [{ op: 'replace', value: { name: { givenName: 'Lena', familyName: 'Fischer' } } }] }),
  });
  if (r.status !== 200) throw new Error(`the IdP's PATCH: ${r.status} ${await r.text()}`);
  await at(2);
  const until = Date.now() + 60_000;
  while (Date.now() < until) {
    await page.reload();
    await page.getByTestId('directory-counts').waitFor();
    await page.getByText('Acme Rehearsal').first().click();
    await page.getByTestId('directory-detail').waitFor();
    if ((await page.getByTestId('directory-verified').count()) && !(await page.getByTestId('directory-detail').textContent()).match(/\b0 of \d/)) break;
    await pause(1500);
  }
  await scrollTo(page.getByTestId('directory-detail'));
  await point(page.getByTestId('directory-verified'), { wait: 900 });
  await point(page.getByTestId('token-status'));
});

await scene('end', () => card(cards.end()));
await pause(1200);

const video = page.video();
await context.close();
await browser.close();
renameSync(await video.path(), join(DIR, 'dsync.webm'));
writeFileSync(join(DIR, 'cues.json'), JSON.stringify({ length: now(), cues }, null, 2));
console.log(`${join(DIR, 'dsync.webm')}, ${now().toFixed(1)} s`);
