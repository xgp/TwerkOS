// Records the README's demo video against the quickstart's demo (see README.md in this folder).
//   node tools/media/record-demo.mjs <output dir>
// It changes Staging's branding; start from a fresh demo container (README.md in this folder).
import { mkdirSync, readdirSync, renameSync } from 'node:fs';
import { join } from 'node:path';
import { launch, openEnvironment, ADMIN, OIDC_APP, AUTHKIT_APP, TEAM, DANA, LOGO, BRAND, SIZE } from './lib.mjs';

const OUT = process.argv[2] ?? 'local/media';
mkdirSync(OUT, { recursive: true });

// The caption at the bottom and a cursor, drawn into every page (recordings do not show the mouse).
const OVERLAY = ({ caption, x, y }) => {
  const add = () => {
    let c = document.getElementById('__media_caption');
    if (!c) {
      c = document.createElement('div');
      c.id = '__media_caption';
      c.style.cssText = 'position:fixed;left:50%;bottom:28px;transform:translateX(-50%);z-index:2147483647;background:rgba(17,24,39,.92);color:#fff;font:600 20px/1.3 system-ui,-apple-system,sans-serif;padding:12px 22px;border-radius:12px;box-shadow:0 8px 24px rgba(0,0,0,.25);pointer-events:none;white-space:nowrap';
      document.documentElement.appendChild(c);
    }
    c.textContent = caption;
    c.style.display = caption ? 'block' : 'none';
    let m = document.getElementById('__media_cursor');
    if (!m) {
      m = document.createElement('div');
      m.id = '__media_cursor';
      m.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24"><path d="M3 2l7.5 19 2.6-7.9L21 10.5z" fill="#111" stroke="#fff" stroke-width="1.6" stroke-linejoin="round"/></svg>';
      m.style.cssText = 'position:fixed;z-index:2147483647;pointer-events:none;transition:none';
      document.documentElement.appendChild(m);
      document.addEventListener('mousemove', (e) => { m.style.left = e.clientX - 3 + 'px'; m.style.top = e.clientY - 2 + 'px'; }, true);
    }
    m.style.left = x - 3 + 'px';
    m.style.top = y - 2 + 'px';
  };
  if (document.documentElement) add();
  else document.addEventListener('DOMContentLoaded', add);
};

const browser = await launch();
const context = await browser.newContext({ viewport: SIZE, colorScheme: 'light', recordVideo: { dir: OUT, size: SIZE } });
const page = await context.newPage();
const state = { caption: '', x: SIZE.width / 2, y: SIZE.height / 2 };
const draw = () => page.evaluate(OVERLAY, { ...state }).catch((e) => { if (!/context was destroyed|navigation/i.test(e.message)) console.error('overlay:', e.message); });
page.on('load', draw);
page.on('domcontentloaded', draw);
const pause = (ms) => page.waitForTimeout(ms);
const caption = async (text) => { state.caption = text; await draw(); };

/** Moves the cursor to the element in steps, then clicks it. */
async function click(locator, { wait = 350 } = {}) {
  await locator.waitFor();
  await locator.scrollIntoViewIfNeeded();
  const b = await locator.boundingBox();
  const x = b.x + b.width / 2, y = b.y + b.height / 2;
  await page.mouse.move(x, y, { steps: 18 });
  Object.assign(state, { x, y });
  await pause(wait);
  await locator.click();
}
async function type(locator, text) {
  await click(locator, { wait: 150 });
  await locator.pressSequentially(text, { delay: 35 });
}
async function signIn({ email, password }) {
  await page.waitForSelector('#username', { timeout: 30_000 });
  await type(page.locator('#username'), email);
  if (!(await page.locator('#password').count())) await click(page.locator('#kc-login'));
  await type(page.locator('#password'), password);
  await click(page.locator('#kc-login'));
}

// 1. The admin UI and two environments
await page.goto(ADMIN);
await caption('TwerkOS: the WorkOS API on Keycloak, self-hosted');
await signIn(TEAM);
await page.getByTestId('environment-switcher').waitFor({ timeout: 30_000 });
await caption('One admin UI for every environment');
await pause(1500);
await click(page.getByTestId('environment-switcher'));
await pause(900);
await click(page.getByTestId('environment-option').filter({ hasText: 'Production' }));
await page.getByTestId('environment-title').filter({ hasText: 'Production' }).waitFor();
await pause(1300);
const base = await openEnvironment(page, 'Staging');
await pause(600);

// 2. Organizations
await caption('Organizations, users, roles and API keys');
await click(page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Organizations' }));
await page.getByTestId('page-title').filter({ hasText: 'Organizations' }).waitFor();
await pause(1200);
await click(page.getByRole('row').filter({ hasText: 'Acme' }));
await pause(2200);

// 3. Branding
await caption('Brand the hosted sign-in pages');
await page.goto(`${base}/branding`);
await page.getByRole('heading', { name: 'Branding' }).waitFor();
await pause(900);
await click(page.getByTestId('edit-branding'));
const editor = page.getByTestId('branding-editor');
await editor.waitFor();
await pause(500);
await editor.getByTestId('upload-logoLight').setInputFiles({ name: 'acme.svg', mimeType: 'image/svg+xml', buffer: LOGO });
await editor.getByTestId('preview-logo').waitFor();
await pause(700);
const color = editor.getByTestId('color-buttonBackgroundLight');
await click(color);
await color.fill('');
await color.pressSequentially(BRAND.button, { delay: 60 });
const bg = editor.getByTestId('color-pageBackgroundLight');
await click(bg);
await bg.fill('');
await bg.pressSequentially(BRAND.page, { delay: 60 });
await click(editor.getByTestId('radius-medium'));
await pause(1200);
await click(editor.getByTestId('save-branding'));
await page.getByTestId('toast').getByText('Branding saved').waitFor();
await pause(1200);

// 4. A plain OpenID Connect app through Keycloak's standard flow
await caption("Any OpenID Connect app: Keycloak's standard flow");
await page.goto(OIDC_APP);
await pause(1000);
await click(page.getByRole('link', { name: 'Sign in', exact: true }));
await pause(800);
await signIn(DANA);
await page.getByText('Signed in as').waitFor();
await pause(1200);
await page.mouse.wheel(0, 380);
await pause(1600);
await page.mouse.wheel(0, -380);
await click(page.getByRole('link', { name: 'Sign out' }));
await page.getByText('Not signed in').waitFor();

// 5. WorkOS's AuthKit example, unchanged
await caption('WorkOS SDK apps run unchanged: AuthKit Next.js');
await page.goto(AUTHKIT_APP);
await pause(1300);
await click(page.getByRole('link', { name: /sign in/i }).or(page.getByRole('button', { name: /sign in/i })).first());
await pause(600);
await signIn(DANA);
await page.getByText('Choose an organization').waitFor({ timeout: 30_000 });
await pause(1000);
await click(page.getByRole('button', { name: 'Acme' }));
await page.getByText(/Welcome back/).waitFor({ timeout: 30_000 });
await pause(2200);

// 6. Back in the admin UI: Dana's sessions
await caption("Every user's sessions, in the admin UI");
await page.goto(`${base}/users`);
await page.getByTestId('page-title').filter({ hasText: 'Users' }).waitFor();
await pause(700);
await click(page.getByRole('row').filter({ hasText: 'dana@acme.test' }));
await click(page.getByRole('tab', { name: 'Sessions' }));
await pause(2500);
await caption('Open source, built on Keycloak: github.com/xgp/TwerkOS');
await pause(2500);

const video = page.video();
await context.close();
await browser.close();
const path = await video.path();
renameSync(path, join(OUT, 'demo.webm'));
for (const f of readdirSync(OUT)) if (f.endsWith('.webm') && f !== 'demo.webm') console.log('extra video', f);
console.log(join(OUT, 'demo.webm'));
