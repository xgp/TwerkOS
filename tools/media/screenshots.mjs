// Takes the docs' screenshots against the quickstart's demo (see README.md in this folder).
//   node tools/media/screenshots.mjs [output dir, default docs/images]
// It applies the same branding to Staging as the demo video.
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { launch, adminSignIn, keycloakSignIn, openEnvironment, OIDC_APP, AUTHKIT_APP, DANA, LOGO, BRAND, SIZE } from './lib.mjs';

const OUT = process.argv[2] ?? 'docs/images';
mkdirSync(OUT, { recursive: true });
const browser = await launch();
const context = await browser.newContext({ viewport: SIZE, colorScheme: 'light' });
const page = await context.newPage();
const shot = async (name, clip) => {
  await page.waitForTimeout(600); // fonts, transitions
  await page.screenshot({ path: join(OUT, `${name}.png`), clip });
  console.log(name);
};
const title = (text) => page.getByTestId('page-title').filter({ hasText: text }).waitFor();

// The admin UI
await adminSignIn(page);
const base = await openEnvironment(page, 'Staging');
await shot('admin-overview');
await page.getByTestId('environment-switcher').click();
await page.getByTestId('environment-option').first().waitFor();
await shot('admin-environments');
await page.keyboard.press('Escape');

await page.goto(`${base}/organizations`);
await title('Organizations');
await page.getByRole('row').filter({ hasText: 'Acme' }).click();
await page.getByText('Domain policy').waitFor();
await shot('admin-organization');

await page.goto(`${base}/authentication/methods`);
await title('Methods');
await shot('admin-authentication');

// Branding, applied through the editor
await page.goto(`${base}/branding`);
await page.getByTestId('edit-branding').click();
const editor = page.getByTestId('branding-editor');
await editor.waitFor();
await editor.getByTestId('upload-logoLight').setInputFiles({ name: 'acme.svg', mimeType: 'image/svg+xml', buffer: LOGO });
await editor.getByTestId('preview-logo').waitFor();
await editor.getByTestId('color-buttonBackgroundLight').fill(BRAND.button);
await editor.getByTestId('color-pageBackgroundLight').fill(BRAND.page);
await editor.getByTestId('radius-medium').click();
await shot('admin-branding');
await editor.getByTestId('save-branding').click();
await page.getByTestId('toast').getByText('Branding saved').waitFor();

// The OIDC app: the branded sign-in page, then the tokens
await page.goto(OIDC_APP);
await page.getByRole('link', { name: 'Sign in', exact: true }).click();
await page.waitForSelector('#username');
await shot('signin-branded');
await keycloakSignIn(page, DANA);
await page.getByText('Signed in as').waitFor();
await shot('oidc-app');
await page.getByRole('link', { name: 'Sign out' }).click();
await page.getByText('Not signed in').waitFor();

// The AuthKit example: the organization choice, then signed in
await page.goto(AUTHKIT_APP);
await page.getByRole('link', { name: /sign in/i }).or(page.getByRole('button', { name: /sign in/i })).first().click();
await keycloakSignIn(page, DANA);
await page.getByText('Choose an organization').waitFor();
await shot('authkit-organization', { x: 320, y: 20, width: 640, height: 240 });
await page.getByRole('button', { name: 'Acme' }).click();
await page.getByText(/Welcome back/).waitFor();
// the example's own page, without its links to WorkOS's site below the card
await shot('authkit-signed-in', { x: 0, y: 0, width: SIZE.width, height: 470 });

// Dana's sessions, back in the admin UI
await page.goto(`${base}/users`);
await title('Users');
await page.getByRole('row').filter({ hasText: 'dana@acme.test' }).click();
await page.getByRole('tab', { name: 'Sessions' }).click();
await page.getByRole('cell', { name: 'password' }).first().waitFor();
await shot('admin-user-sessions');

await browser.close();
