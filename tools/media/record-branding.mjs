// Records the branding video (about three minutes): Kestrel's hosted sign-in with the default look,
// the branding editor (display name, logo, colours, corner radius) with its page, dark mode and
// email previews and custom CSS, the saved branding on the hosted page and in Dana's emailed code
// (Mailpit), and the environment's SMTP settings and email switches.
//   node tools/media/narrate.mjs local/media/branding tools/media/branding-narration.json
//   node tools/media/setup-branding.mjs                              # before every take
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/demo-app.mjs &
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-branding.mjs local/media/branding
//   node tools/media/assemble-narrated.mjs local/media/branding branding
// See README.md.
import { recorder } from './rec.mjs';
import * as cards from './feature-cards.mjs';
import { DANA, LOGO } from './setup-branding.mjs';
import { APP } from './setup-feature.mjs';
import { closeInbox, inbox } from './mailpit.mjs';

const DIR = process.argv[2] ?? 'local/media/branding';
const r = await recorder({ dir: DIR, narration: 'branding-narration.json', name: 'branding' });
const { scene, at, click, point, type, pause, card } = r;
const page = () => r.page;
const TEAL = '0f766e';

await r.adminSignIn();
const base = await r.environment('Branding demo');

/** Kestrel's hosted sign-in, at the email step. */
async function hosted() {
  await r.context.clearCookies({ domain: 'env-demo.localhost' });
  await page().goto(`${APP}/login`);
  await page().waitForSelector('#username');
}
const preview = (id) => click(page().getByTestId(`preview-page-${id}`), { wait: 900 });

await scene('title', () => card(cards.title({ name: 'Branding', sub: 'Hosted pages and emails that look like your app', note: 'Logo · Colours · Dark mode · Emails · Custom CSS' })));
await scene('what', () => card(cards.tiles({
  heading: 'One brand, every page and email',
  items: [
    { who: 'Hosted pages', title: 'AuthKit’s screens', items: ['Sign-in and sign-up', 'Codes and password reset', 'Invitations'], at: 0 },
    { who: 'Emails', title: 'Sent by TwerkOS', items: ['Invitation', 'Magic Auth code', 'Password reset'], at: 1 },
    { who: 'Admin UI', title: 'Branding editor', items: ['Live preview', 'Light and dark', 'Custom CSS'], at: 2 },
  ],
})));

await scene('before', async () => {
  await hosted();
  await point(page().locator('#username'), { wait: 1500 });
  await at(1);
  await pause(600);
});

await scene('editor', async () => {
  await page().goto(`${base}/branding/edit`);
  await page().getByTestId('branding-editor').waitFor();
  await pause(800);
  await at(1);
  const name = page().getByTestId('display-name');
  await name.fill('');
  await type(name, 'Kestrel', 70);
  await at(2);
  await point(page().getByTestId('upload-logoLight'), { wait: 300 });
  await page().getByTestId('upload-logoLight').setInputFiles(LOGO);
  await page().getByTestId('preview-logo').first().waitFor().catch(() => {});
  await pause(1200);
  await at(3);
  const button = page().getByTestId('color-buttonBackgroundLight');
  await point(button, { wait: 200 });
  await button.fill('');
  await type(button, TEAL, 90);
  const links = page().getByTestId('color-linksLight');
  await links.fill('');
  await type(links, TEAL, 60);
  await click(page().getByTestId('radius-large'), { wait: 1200 });
});

await scene('pages', async () => {
  for (const id of ['sign-up', 'magic', 'reset', 'invitation']) await preview(id);
  await at(1);
  await preview('sign-in');
  await click(page().getByTestId('preview-dark'), { wait: 1800 });
  await click(page().getByTestId('preview-light'), { wait: 400 });
});

await scene('email', async () => {
  await preview('email');
  await page().getByTestId('email-preview').waitFor();
  await point(page().getByTestId('email-preview'), { wait: 1800 });
  await at(1);
  await preview('sign-in');
  await click(page().getByRole('tab', { name: 'Custom CSS' }));
  const css = page().getByTestId('custom-css');
  await type(css, '[data-element="card"] { box-shadow: none; }', 22);
  await pause(1500);
});

await scene('live', async () => {
  const done = page().waitForResponse((res) => /\/branding/.test(res.url()) && res.request().method() !== 'GET');
  await click(page().getByTestId('save-branding'));
  await done;
  await page().getByRole('button', { name: 'Save changes' }).and(page().locator(':disabled')).waitFor();
  await hosted();
  await point(page().locator('#username'), { wait: 1500 });
  await at(1);
  await type(page().locator('#username'), DANA.email, 25);
  await click(page().locator('#kc-login'));
  await click(page().locator('#try-another-way'));
  await click(page().getByRole('button', { name: /^Email OTP/ }).first());
  await page().locator('#otp').waitFor();
  await inbox(page(), DANA.email);
  await pause(2500);
  await closeInbox(page());
});

await scene('smtp', async () => {
  await page().goto(`${base}/emails/providers`);
  await page().getByTestId('configure-smtp').waitFor();
  await point(page().getByTestId('configure-smtp'), { wait: 1500 });
  await at(1);
  await page().goto(`${base}/emails/configuration`);
  await page().getByTestId('manage-emails').waitFor();
  await point(page().getByTestId('manage-emails'), { wait: 400 });
  await click(page().getByTestId('manage-emails'), { wait: 1500 });
  await page().keyboard.press('Escape');
});

await scene('end', () => card(cards.end({ name: 'Branding', sub: 'Your logo, colours and emails, on every hosted page.', doc: 'docs/branding.md' })));
await r.finish();
