// Records the narrated walkthrough (about three minutes) against the quickstart's demo.
//   node tools/media/narrate.mjs local/media/narration       # the voice, first
//   node tools/media/record-narrated.mjs local/media/narration
// Writes <dir>/walkthrough.webm and <dir>/cues.json (when each sentence starts, in seconds of video).
// See README.md in this folder for the demo it expects and for assembling the MP4.
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { launch, keycloakSignIn, ADMIN, AUTHKIT_APP, TEAM, DANA, LOGO, BRAND, SIZE } from './lib.mjs';
import * as cards from './cards.mjs';

const DIR = process.argv[2] ?? 'local/media/narration';
mkdirSync(DIR, { recursive: true });
const { scenes } = JSON.parse(readFileSync(new URL('narration.json', import.meta.url)));
const timing = JSON.parse(readFileSync(join(DIR, 'timing.json')));
const GAP = 350;  // ms between sentences
const TAIL = 700; // ms after a scene's last sentence
const KC_CONSOLE = new URL('/admin/master/console/', ADMIN).href;
const KC_ADMIN = { email: process.env.KC_ADMIN_USER ?? 'admin', password: process.env.KC_ADMIN_PASSWORD ?? 'admin' };

// The caption at the bottom and a cursor, drawn into every page (recordings do not show the mouse).
// It also draws the number of the current sentence in the bottom 6px (MARK_BITS bits, each as a
// white-black or black-white pair of 8px squares), so that assemble-narrated.mjs can find in the
// video, which does not keep wall-clock time, the frame where each sentence starts. That strip is
// cropped from the final video.
const MARK_BITS = 6;
const OVERLAY = ({ caption, x, y, mark, bits }) => {
  const add = () => {
    let k = document.getElementById('__media_mark');
    if (!k) {
      k = document.createElement('div');
      k.id = '__media_mark';
      k.style.cssText = 'position:fixed;left:0;bottom:0;height:6px;display:flex;z-index:2147483647;pointer-events:none';
      document.documentElement.appendChild(k);
    }
    k.innerHTML = Array.from({ length: bits }, (_, i) => {
      const on = (mark >> i) & 1;
      const sq = (w) => `<i style="display:block;width:8px;height:6px;background:${w ? '#fff' : '#000'}"></i>`;
      return sq(on) + sq(!on);
    }).join('');
    let c = document.getElementById('__media_caption');
    if (!c) {
      c = document.createElement('div');
      c.id = '__media_caption';
      c.style.cssText = 'position:fixed;left:50%;bottom:26px;transform:translateX(-50%);z-index:2147483647;background:rgba(17,24,39,.92);color:#fff;font:500 22px/1.35 system-ui,-apple-system,sans-serif;padding:12px 22px;border-radius:12px;box-shadow:0 8px 24px rgba(0,0,0,.25);pointer-events:none;max-width:1040px;width:max-content;text-align:center';
      document.documentElement.appendChild(c);
    }
    c.textContent = caption;
    c.style.display = caption ? 'block' : 'none';
    let m = document.getElementById('__media_cursor');
    if (!m) {
      m = document.createElement('div');
      m.id = '__media_cursor';
      m.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24"><path d="M3 2l7.5 19 2.6-7.9L21 10.5z" fill="#111" stroke="#fff" stroke-width="1.6" stroke-linejoin="round"/></svg>';
      m.style.cssText = 'position:fixed;z-index:2147483647;pointer-events:none';
      document.documentElement.appendChild(m);
      document.addEventListener('mousemove', (e) => { m.style.left = e.clientX - 3 + 'px'; m.style.top = e.clientY - 2 + 'px'; }, true);
    }
    m.style.left = x - 3 + 'px';
    m.style.top = y - 2 + 'px';
    // The development container's "temporary admin" warning and the console's first-visit tips are not part of the product.
    if (location.pathname.startsWith('/admin/') && !document.getElementById('__media_style')) {
      const s = document.createElement('style');
      s.id = '__media_style';
      s.textContent = '.pf-v5-c-banner, .pf-c-banner, [class*="pf-v5-c-banner"], .pf-v5-c-popover { display:none !important }';
      document.head.appendChild(s);
    }
  };
  if (document.documentElement) add();
  else document.addEventListener('DOMContentLoaded', add);
};

const browser = await launch();
const context = await browser.newContext({ viewport: SIZE, colorScheme: 'light', recordVideo: { dir: DIR, size: SIZE } });
const page = await context.newPage();
const t0 = Date.now();
const now = () => (Date.now() - t0) / 1000;
const state = { caption: '', x: -50, y: -50, mark: 0, bits: MARK_BITS };
const draw = () => page.evaluate(OVERLAY, { ...state }).catch((e) => { if (!/context was destroyed|navigation/i.test(e.message)) console.error('overlay:', e.message); });
page.on('load', draw);
page.on('domcontentloaded', draw);
const pause = (ms) => page.waitForTimeout(ms);

async function click(locator, { wait = 300 } = {}) {
  await locator.waitFor({ timeout: 30_000 });
  await locator.scrollIntoViewIfNeeded();
  const b = await locator.boundingBox();
  const x = b.x + b.width / 2, y = b.y + b.height / 2;
  await page.mouse.move(x, y, { steps: 14 });
  Object.assign(state, { x, y });
  await pause(wait);
  await locator.click();
}
async function type(locator, text) {
  await click(locator, { wait: 120 });
  await locator.pressSequentially(text, { delay: 28 });
}
async function signIn({ email, password }) {
  await page.waitForSelector('#username', { timeout: 30_000 });
  await type(page.locator('#username'), email);
  if (!(await page.locator('#password').count())) await click(page.locator('#kc-login'));
  await type(page.locator('#password'), password);
  await click(page.locator('#kc-login'));
}
async function card(html) {
  Object.assign(state, { x: -50, y: -50 });
  await page.setContent(html);
  await draw();
}

/** Runs a scene: its sentences as captions on their own clock, its actions alongside. */
const cues = [];
async function scene(id, actions) {
  const sentences = scenes.find((s) => s.id === id).sentences;
  const spoken = (async () => {
    for (const [i, text] of sentences.entries()) {
      state.caption = text;
      state.mark = cues.length + 1;
      await draw();
      cues.push({ scene: id, i, at: now() });
      await new Promise((r) => setTimeout(r, timing[id][i] * 1000 + GAP));
    }
  })();
  const t = now();
  await Promise.all([spoken, actions()]);
  await pause(TAIL);
  console.log(`${id}: ${(now() - t).toFixed(1)} s (speech ${timing[id].reduce((a, b) => a + b, 0).toFixed(1)} s)`);
}

let base;
await scene('title', () => card(cards.title()));
await scene('start', () => card(cards.start()));

await scene('admin', async () => {
  await page.goto(ADMIN);
  await signIn(TEAM);
  await page.getByTestId('environment-switcher').waitFor({ timeout: 30_000 });
  await pause(600);
  await click(page.getByTestId('environment-switcher'));
  await pause(1200);
  await click(page.getByTestId('environment-option').filter({ hasText: 'Staging' }));
  await page.getByTestId('environment-title').filter({ hasText: 'Staging' }).waitFor();
  base = page.url().replace(/\/get-started$/, '');
  await click(page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Organizations' }));
  await page.getByTestId('page-title').filter({ hasText: 'Organizations' }).waitFor();
  await pause(800);
  await click(page.getByRole('row').filter({ hasText: 'Acme' }));
  await pause(1500);
  await click(page.getByRole('tab', { name: 'Users' }));
  await pause(1400);
  await click(page.getByRole('tab', { name: 'Roles' }));
});

await scene('config', () => card(cards.config()));

await scene('signin', async () => {
  await page.goto(AUTHKIT_APP);
  await pause(700);
  await click(page.getByRole('button', { name: /sign in/i }).or(page.getByRole('link', { name: /sign in/i })).first());
  await signIn(DANA);
  await page.getByText('Choose an organization').waitFor({ timeout: 30_000 });
  await pause(500);
  await click(page.getByRole('button', { name: 'Acme' }));
  await page.getByText(/Welcome back/).waitFor({ timeout: 30_000 });
  await pause(900);
  await click(page.getByRole('link', { name: 'View account' }));
  await page.getByText('Permissions').waitFor({ timeout: 30_000 });
});

await scene('branding', async () => {
  await page.goto(`${base}/branding`);
  await page.getByRole('heading', { name: 'Branding' }).waitFor();
  await click(page.getByTestId('edit-branding'));
  const editor = page.getByTestId('branding-editor');
  await editor.waitFor();
  await editor.getByTestId('upload-logoLight').setInputFiles({ name: 'acme.svg', mimeType: 'image/svg+xml', buffer: LOGO });
  await editor.getByTestId('preview-logo').waitFor();
  const color = editor.getByTestId('color-buttonBackgroundLight');
  await click(color, { wait: 150 });
  await color.fill('');
  await color.pressSequentially(BRAND.button, { delay: 40 });
  const bg = editor.getByTestId('color-pageBackgroundLight');
  await click(bg, { wait: 150 });
  await bg.fill('');
  await bg.pressSequentially(BRAND.page, { delay: 40 });
  await click(editor.getByTestId('save-branding'));
  await page.getByTestId('toast').getByText('Branding saved').waitFor();
  // Signed out of the app and of Staging, to show its sign-in page again.
  await context.clearCookies({ name: 'wos-session' });
  await context.clearCookies({ domain: 'staging.localhost' });
  await page.goto(AUTHKIT_APP);
  await click(page.getByRole('button', { name: /sign in/i }).or(page.getByRole('link', { name: /sign in/i })).first());
  await page.waitForSelector('#username', { timeout: 30_000 });
  await pause(1200);
});

await scene('events', async () => {
  await page.goto(`${base}/events`);
  await page.getByRole('heading', { name: 'Events' }).waitFor();
  await pause(2000);
  await click(page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Webhooks' }));
  await page.getByRole('row').filter({ hasText: 'host.docker.internal' }).waitFor();
  await pause(700);
  await click(page.getByRole('row').filter({ hasText: 'host.docker.internal' }));
  await pause(1600);
  await page.goto(`${base}/users`);
  await page.getByTestId('page-title').filter({ hasText: 'Users' }).waitFor();
  await click(page.getByRole('row').filter({ hasText: 'dana@acme.test' }));
  await click(page.getByRole('tab', { name: 'Sessions' }));
});

await scene('keycloak', async () => {
  // Keycloak's own admin console, as its bootstrap admin.
  await context.clearCookies();
  await page.goto(`${KC_CONSOLE}#/master/realms`);
  await keycloakSignIn(page, KC_ADMIN); // filled at once: the scene's time is for the console
  await page.getByRole('link', { name: 'staging', exact: true }).waitFor({ timeout: 30_000 });
  await pause(500);
  await click(page.getByRole('link', { name: 'staging', exact: true }));
  await pause(600);
  await click(page.getByRole('link', { name: 'Identity providers' }));
  await pause(3000);
  await click(page.getByRole('link', { name: 'Authentication' }));
  await pause(1500);
});

await scene('internals', () => card(cards.internals()));
await scene('tests', () => card(cards.tests()));
await scene('end', () => card(cards.end()));
await pause(1200);

const video = page.video();
await context.close();
await browser.close();
renameSync(await video.path(), join(DIR, 'walkthrough.webm'));
writeFileSync(join(DIR, 'cues.json'), JSON.stringify({ length: now(), cues }, null, 2));
console.log(`${join(DIR, 'walkthrough.webm')}, ${now().toFixed(1)} s`);
