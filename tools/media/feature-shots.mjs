// The feature docs' screenshots (docs/images/<feature>-*.png), taken from env-demo as a feature
// video's recording leaves it (record-sso.mjs and the others): no caption, no cursor.
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/feature-shots.mjs sso
// The demo app (demo-app.mjs) must be running for the shots that show it.
import { readFileSync } from 'node:fs';
import { launch, SIZE } from './lib.mjs';
import { stack } from './rec.mjs';
import { kc } from '../../stack/setup/kc.mjs';
import { APP, D } from './setup-feature.mjs';

const feature = process.argv[2];
const IMAGES = new URL('../../docs/images/', import.meta.url);
const browser = await launch();
const ctx = await browser.newContext({ viewport: SIZE, colorScheme: 'light', ignoreHTTPSErrors: true });
const page = await ctx.newPage();
const shot = async (name, locator) => {
  await page.waitForTimeout(700);
  const path = new URL(`${feature}-${name}.png`, IMAGES).pathname;
  if (locator) await locator.screenshot({ path });
  else await page.screenshot({ path });
  console.log(path);
};
const setup = (f) => JSON.parse(readFileSync(new URL(`../../local/media/${f}/setup.json`, import.meta.url)));

async function admin(envName) {
  const s = stack();
  await page.goto(s.team.url);
  await page.waitForSelector('#username', { timeout: 30_000 });
  await page.fill('#username', s.team.members['dashboard-admin']);
  if (!(await page.locator('#password').count())) await page.click('#kc-login');
  await page.fill('#password', s.team.password);
  await page.click('#kc-login');
  await page.getByTestId('environment-switcher').click();
  await page.getByTestId('environment-option').filter({ hasText: envName }).click();
  await page.waitForURL(/environment_[^/]+/);
  return page.url().match(/^(.*\/environment_[^/]+)/)[1];
}
/** Signs in to the demo app in a fresh context; `login(page)` does the sign-in pages. */
async function app(login) {
  const c = await browser.newContext({ viewport: SIZE, colorScheme: 'light', ignoreHTTPSErrors: true });
  const p = await c.newPage();
  await p.goto(`${APP}/login`);
  await login(p);
  await p.waitForURL(`${APP}/`);
  return p;
}

const SHOTS = {
  async sso() {
    const { PASSWORD } = await import('./setup-sso.mjs');
    const { org } = setup('sso');
    const base = await admin('SSO demo');
    const conn = (await kc('GET', `${D}/organizations/${org}`)).connections[0];
    await page.goto(`${base}/sso/connections/${conn.id}`);
    await page.getByTestId('attribute-mapping').waitFor();
    await shot('connection');
    // the wizard's first step, from a new setup link
    await kc('DELETE', `${D}/organizations/${org}/setup-link`, undefined, { ok: [200, 204, 404] });
    const { link } = await kc('POST', `${D}/organizations/${org}/setup-link`, { intents: ['sso'] });
    const w = await (await browser.newContext({ viewport: SIZE, ignoreHTTPSErrors: true })).newPage();
    await w.goto(link);
    await w.getByPlaceholder('Search providers...').fill('Keycloak');
    await w.getByText('Keycloak', { exact: true }).first().click();
    await w.getByText(/\/broker\/.*\/endpoint/).first().waitFor();
    await w.waitForTimeout(700);
    await w.screenshot({ path: new URL('sso-wizard.png', IMAGES).pathname });
    await kc('DELETE', `${D}/organizations/${org}/setup-link`, undefined, { ok: [200, 204, 404] });
    const p = await app(async (p) => {
      await p.fill('#username', 'maya@acme-demo.com');
      await p.click('#kc-login');
      await p.waitForURL('https://idp.localhost:8443/**');
      await p.fill('#username', 'maya@acme-demo.com');
      await p.fill('#password', PASSWORD);
      await p.click('#kc-login');
    });
    await p.waitForTimeout(500);
    await p.screenshot({ path: new URL('sso-signed-in.png', IMAGES).pathname });
  },
  async authentication() {
    const { DANA, PASSWORD } = await import('./setup-auth.mjs');
    // the video leaves MFA required; Dana's sign-in below is a password one
    await kc('PUT', `${D}/settings/mfa`, { mode: 'off' });
    const base = await admin('Sign-in demo');
    await page.goto(`${base}/authentication/methods`);
    await page.getByTestId('manage-password').waitFor();
    await shot('methods');
    // the hosted page's other ways to sign in, after the email
    const w = await (await browser.newContext({ viewport: SIZE, colorScheme: 'light', ignoreHTTPSErrors: true })).newPage();
    await w.goto(`${APP}/login`);
    await w.fill('#username', DANA.email);
    await w.click('#kc-login');
    await w.click('#try-another-way');
    await w.getByRole('button', { name: /^Email OTP/ }).waitFor();
    await w.waitForTimeout(700);
    await w.screenshot({ path: new URL('authentication-another-way.png', IMAGES).pathname });
    // a session for Dana (the video revoked Jordan's), then her Sessions tab
    await app(async (p) => {
      await p.fill('#username', DANA.email);
      await p.click('#kc-login');
      await p.fill('#password', PASSWORD);
      await p.click('#kc-login');
      const later = p.locator('#workos-passkey-later');
      await Promise.race([later.waitFor(), p.waitForURL(`${APP}/`)]).catch(() => {});
      if (await later.count()) await later.click();
    });
    await page.goto(`${base}/users`);
    await page.getByTestId('table-row').filter({ hasText: DANA.email }).click();
    await page.getByRole('link', { name: 'Sessions', exact: true }).or(page.getByRole('tab', { name: 'Sessions' })).first().click();
    await page.getByTestId('table-row').first().waitFor();
    await shot('sessions');
  },
  async organizations() {
    const base = await admin('Organizations demo');
    const { acme } = setup('orgs');
    const tab = (name) => page.getByRole('tab', { name, exact: true }).click();
    await page.goto(`${base}/organizations/${acme}`);
    await tab('Users');
    await page.getByTestId('table-row').first().waitFor();
    await shot('members');
    await tab('Invites');
    await page.getByTestId('invite-user').click();
    await page.getByRole('dialog').getByLabel('Email address').fill('sam@kestrel.test');
    await page.getByRole('dialog').getByLabel('Role').selectOption('admin');
    await shot('invite');
    await page.keyboard.press('Escape');
    await tab('Features');
    await page.getByTestId('edit-domain-policy').click();
    await page.getByTestId('auto-membership').waitFor();
    await shot('domain-policy');
  },
  async 'roles-and-permissions'() {
    const base = await admin('Roles demo');
    const { acme } = setup('rbac');
    await page.goto(`${base}/authorization`);
    await page.getByTestId('table-row').filter({ hasText: 'Admin' }).waitFor();
    await shot('roles');
    await page.getByTestId('table-row').filter({ hasText: 'Admin' }).getByTestId('row-menu').click();
    await page.getByRole('menuitem', { name: 'Edit role' }).click();
    await page.getByTestId('permission-options').waitFor();
    await shot('edit-role');
    await page.keyboard.press('Escape');
    await page.goto(`${base}/organizations/${acme}`);
    await page.getByRole('tab', { name: 'Roles', exact: true }).click();
    await page.getByTestId('table-row').filter({ hasText: 'Finance' }).waitFor();
    await shot('organization-roles');
  },
  async 'events-and-webhooks'() {
    const base = await admin('Events demo');
    await page.goto(`${base}/events`);
    await page.getByTestId('event-row').filter({ hasText: 'organization.created' }).first().click();
    await page.getByTestId('event-detail').waitFor();
    await shot('events');
    const ep = (await kc('GET', `${D}/webhooks`)).data[0];
    await page.goto(`${base}/webhooks/${ep.id}`);
    // the delivery that failed, then was delivered
    const rows = page.getByTestId('delivery-row');
    await rows.first().waitFor();
    const n = await rows.count();
    for (let i = 0; i < n; i++) {
      await rows.nth(i).click();
      if (/Attempt [2-9]/i.test(await page.getByTestId('delivery-detail').innerText())) break;
    }
    await shot('delivery');
    await page.getByTestId('endpoint-actions').waitFor();
    await page.goto(`${base}/webhooks`);
    await page.getByTestId('create-endpoint').click();
    await page.getByRole('dialog').getByLabel('Endpoint URL').fill('https://kestrel.example/webhooks/workos');
    await page.getByRole('dialog').getByTestId('group-organization').click();
    await shot('create-endpoint');
  },
  async branding() {
    // after record-branding.mjs: the environment is branded as Kestrel
    const base = await admin('Branding demo');
    await page.goto(`${base}/branding/edit`);
    await page.getByTestId('branding-editor').waitFor();
    await page.waitForTimeout(800);
    await shot('editor');
    await page.getByTestId('preview-page-email').click();
    await page.getByTestId('email-preview').waitFor();
    await page.waitForTimeout(800);
    await shot('email');
    const w = await (await browser.newContext({ viewport: SIZE, colorScheme: 'light', ignoreHTTPSErrors: true })).newPage();
    await w.goto(`${APP}/login`);
    await w.waitForSelector('#username');
    await w.waitForTimeout(700);
    await w.screenshot({ path: new URL('branding-hosted.png', IMAGES).pathname });
    console.log(new URL('branding-hosted.png', IMAGES).pathname);
  },
};

await SHOTS[feature]();
await browser.close();
