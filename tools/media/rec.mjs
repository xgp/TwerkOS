// The scaffolding the feature videos share (record-sso.mjs, record-auth.mjs, record-orgs.mjs,
// record-rbac.mjs, record-events.mjs, record-branding.mjs), taken from record-dsync.mjs: a browser
// recording at 1280×800 with the caption, cursor and sentence marks of overlay.mjs, scenes timed by
// the voice (narrate.mjs's timing.json), and the helpers that point, click and type for the viewer.
//   const r = await recorder({ dir, narration: 'sso-narration.json', name: 'sso' });
//   await r.scene('title', () => r.card(html));  …  await r.finish();
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { launch, SIZE } from './lib.mjs';
import { MARK_BITS, OVERLAY } from './overlay.mjs';

const ROOT = new URL('../../', import.meta.url);
export const stack = () => JSON.parse(readFileSync(new URL('local/stack.json', ROOT)));
const GAP = 350;
const TAIL = 700;

export async function recorder({ dir, narration, name, contextOptions = {} }) {
  mkdirSync(dir, { recursive: true });
  const { scenes } = JSON.parse(readFileSync(new URL(narration, import.meta.url)));
  const timing = JSON.parse(readFileSync(join(dir, 'timing.json')));
  const browser = await launch();
  const context = await browser.newContext({ viewport: SIZE, colorScheme: 'light', ignoreHTTPSErrors: true, recordVideo: { dir, size: SIZE }, ...contextOptions });
  let page = await context.newPage();
  const t0 = Date.now();
  const now = () => (Date.now() - t0) / 1000;
  const state = { caption: '', x: -50, y: -50, mark: 0, bits: MARK_BITS };
  const draw = () => page.evaluate(OVERLAY, { ...state }).catch((e) => { if (!/context was destroyed|navigation|closed/i.test(e.message)) console.error('overlay:', e.message); });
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
  async function scrollTo(locator, block = 'start') {
    await locator.waitFor({ timeout: 30_000 });
    await locator.evaluate((el, block) => el.scrollIntoView({ behavior: 'smooth', block, inline: 'nearest' }), block);
    await pause(900);
    await locator.evaluate((el) => { for (let p = el.parentElement; p; p = p.parentElement) p.scrollLeft = 0; });
    await pause(600);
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
    await Promise.all([
      spoken,
      actions().catch(async (e) => {
        // what the page showed when a step failed, to see why without a second take
        await page.screenshot({ path: join(dir, 'failed.png') }).catch(() => {});
        console.error(`${id} failed at ${page.url()}; the page is in ${join(dir, 'failed.png')}`);
        throw e;
      }),
    ]);
    await pause(TAIL);
    console.log(`${id}: ${(now() - t).toFixed(1)} s (speech ${timing[id].reduce((a, b) => a + b, 0).toFixed(1)} s)`);
  }

  /** The team member signs in to the admin UI (before the first scene, so the video starts at the first sentence). */
  async function adminSignIn() {
    const s = stack();
    await page.goto(s.team.url);
    await page.waitForSelector('#username', { timeout: 30_000 });
    await page.fill('#username', s.team.members['dashboard-admin']);
    if (!(await page.locator('#password').count())) await page.click('#kc-login');
    await page.fill('#password', s.team.password);
    await page.click('#kc-login');
    await page.getByTestId('environment-switcher').waitFor({ timeout: 30_000 });
  }
  /** Switches the admin UI to the named environment; returns its base URL (…/twerkos/environment_…). */
  async function environment(envName) {
    await page.getByTestId('environment-switcher').click();
    await page.getByTestId('environment-option').filter({ hasText: envName }).click();
    await page.getByTestId('environment-title').filter({ hasText: envName }).waitFor();
    await page.waitForURL(/environment_[^/]+/);
    return page.url().match(/^(.*\/environment_[^/]+)/)[1];
  }
  const row = (text) => page.getByTestId('table-row').filter({ hasText: text });

  async function finish() {
    await pause(1200);
    const video = page.video();
    await context.close();
    await browser.close();
    renameSync(await video.path(), join(dir, `${name}.webm`));
    writeFileSync(join(dir, 'cues.json'), JSON.stringify({ length: now(), cues }, null, 2));
    console.log(`${join(dir, `${name}.webm`)}, ${now().toFixed(1)} s`);
  }

  return {
    get page() { return page; }, context, browser, state, draw, pause, point, click, type, scrollTo, card,
    scene, at, adminSignIn, environment, row, finish, now,
  };
}
