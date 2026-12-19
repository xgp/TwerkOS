// Records the SSO video (about three and a half minutes): a connection set up through the IT
// admin's setup link and idp-wizard's Keycloak SAML wizard, the connection in the admin UI, a first
// sign-in by email domain to the demo app (demo-app.mjs) through the customer's IdP (the stack's
// corporate IdP stand-in), the organization policy, the events, and connections migrated from WorkOS.
//   node tools/media/narrate.mjs local/media/sso tools/media/sso-narration.json
//   node tools/media/setup-sso.mjs                                   # before every take
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/demo-app.mjs &
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-sso.mjs local/media/sso
//   node tools/media/assemble-narrated.mjs local/media/sso sso
// See README.md.
import { readFileSync } from 'node:fs';
import { recorder } from './rec.mjs';
import * as cards from './feature-cards.mjs';
import { idpApp, METADATA_URL, PASSWORD } from './setup-sso.mjs';
import { APP } from './setup-feature.mjs';

const DIR = process.argv[2] ?? 'local/media/sso';
const setup = JSON.parse(readFileSync(new URL('../../local/media/sso/setup.json', import.meta.url)));
const MAYA = 'maya@acme-demo.com';
const r = await recorder({ dir: DIR, narration: 'sso-narration.json', name: 'sso' });
const { scene, at, click, point, type, pause, card, row, scrollTo } = r;
const page = () => r.page;

await r.adminSignIn();
const base = await r.environment('SSO demo');
const orgPage = (tab = '') => `${base}/organizations/${setup.org}${tab}`;
let connId;

await scene('title', () => card(cards.title({ name: 'Single Sign-On', sub: "WorkOS's SSO, served from Keycloak", note: 'SAML · OpenID Connect · Okta, Entra ID, Google Workspace and dozens more' })));
await scene('what', () => card(cards.pipe({
  heading: 'How it fits together',
  tiles: [
    { who: "Customer's IdP", title: 'SAML or OIDC', text: 'Okta, Entra ID, Google Workspace, …' },
    { who: 'TwerkOS', title: 'Connection', text: "On the organization; the hosted page routes by the email's verified domain", at: 1 },
    { who: 'Your app', title: 'Unchanged', text: 'WorkOS SDKs: user, organization, <code>authentication_method: SSO</code>', at: 2 },
  ],
  arrows: ['SAML / OIDC', 'AuthKit'],
})));

await scene('setup', async () => {
  await page().goto(orgPage());
  await page().getByTestId('invite-contact').waitFor();
  await pause(500);
  await point(page().getByText('acme-demo.com').first(), { wait: 900 });
  await at(1);
  await point(page().getByText('Single Sign-On', { exact: true }).first(), { wait: 600 });
  await point(page().getByTestId('configure-manually'), { wait: 600 });
  await click(page().getByTestId('invite-contact'));
  // Single sign-on alone
  for (const v of ['domain_verification', 'sso', 'dsync']) {
    const box = page().getByTestId(`intent-${v}`);
    if (!(await box.count())) continue;
    const input = (await box.locator('input').count()) ? box.locator('input') : box;
    if ((await input.isChecked()) !== (v === 'sso')) await click(box, { wait: 150 });
  }
  await at(2);
  await click(page().getByTestId('setup-next'));
  await point(page().getByTestId('setup-link'), { wait: 1200 });
});

await scene('wizard', async () => {
  const link = (await page().getByTestId('setup-link').textContent()).trim();
  await page().goto(link);
  const search = page().getByPlaceholder('Search providers...');
  await search.waitFor({ timeout: 30_000 });
  await pause(1500);
  await page().mouse.wheel(0, 500);
  await pause(1200);
  await at(1);
  await type(search, 'Keycloak', 70);
  await pause(500);
  await click(page().getByText('Keycloak', { exact: true }).first());
  const acsEl = page().getByText(/\/broker\/.*\/endpoint/).first();
  await acsEl.waitFor();
  const acs = (await acsEl.textContent()).match(/https:\/\/\S+\/endpoint/)[0];
  // the IT admin adds the app to the IdP with these values (off screen)
  await idpApp(acs);
  await at(2);
  await point(acsEl, { wait: 1500 });
  await point(page().getByText('Entity ID', { exact: true }).first(), { wait: 1500 });
  const next = page().getByRole('button', { name: /^Continue/ }).last();
  await click(next);
  await at(3);
  const url = page().getByLabel(/Metadata URL/);
  await type(url, METADATA_URL, 18);
  await click(page().getByRole('button', { name: 'Validate URL' }));
  await page().getByText('Validated').waitFor();
  await pause(900);
  await click(next);
  await at(4);
  await page().getByText('Configure Attribute Mapping').last().waitFor();
  await pause(1400);
  await click(next);
  await pause(700);
  await click(next);
  const dn = page().getByLabel(/Display name/);
  if (await dn.count()) await type(dn, 'Acme SSO', 45);
  await click(page().getByRole('button', { name: 'Create SAML Identity Provider' }));
  await page().getByText(/created successfully/).waitFor();
  await pause(1200);
});

await scene('connection', async () => {
  await page().goto(orgPage());
  const view = page().getByTestId('view-connection');
  await view.waitFor();
  await point(page().getByText('Active', { exact: true }).first(), { wait: 900 });
  await at(1);
  await click(view);
  await page().getByText('Service Provider Details').waitFor();
  connId = page().url().match(/connections\/([^/?#]+)/)[1];
  await point(page().getByText('ACS URL', { exact: true }).first(), { wait: 800 });
  await scrollTo(page().getByText('Identity provider configuration').first());
  await point(page().getByText('IdP SSO URL').first(), { wait: 600 });
  await point(page().getByText('X.509 certificate').first(), { wait: 600 });
  await at(2);
  await scrollTo(page().getByTestId('attribute-mapping'), 'center');
  await point(page().getByTestId('attribute-mapping'), { wait: 600 });
});

await scene('signin', async () => {
  // the setup link signed this browser in to the environment as the portal's user: a new visitor
  await r.context.clearCookies({ domain: 'env-demo.localhost' });
  await page().goto(APP);
  await page().getByTestId('sign-in').waitFor();
  await pause(800);
  await at(1);
  await click(page().getByTestId('sign-in'));
  await page().waitForSelector('#username', { timeout: 30_000 });
  await type(page().locator('#username'), MAYA, 45);
  await click(page().locator('#kc-login'));
  await page().waitForURL('https://idp.localhost:8443/**');
  await pause(900);
  await at(2);
  await type(page().locator('#username'), MAYA, 30);
  await type(page().locator('#password'), PASSWORD, 20);
  await click(page().locator('#kc-login'));
  await page().waitForURL(`${APP}/`);
  await point(page().getByTestId('method'), { wait: 1200 });
  await at(3);
  await point(page().getByTestId('org'), { wait: 900 });
  await point(page().getByTestId('role'));
});

await scene('policy', async () => {
  await page().goto(orgPage('/users'));
  await point(row(MAYA), { wait: 900 });
  await at(1);
  await page().goto(orgPage());
  await scrollTo(page().getByTestId('edit-organization-policy'), 'center');
  await click(page().getByTestId('edit-organization-policy'));
  await click(page().getByTestId('domain-sso'), { wait: 400 });
  await pause(900);
  await click(page().getByRole('button', { name: 'Save' }));
  await page().getByTestId('toast').waitFor();
  await pause(700);
  await at(2);
  await scrollTo(page().getByTestId('configure-jit'), 'center');
  await point(page().getByText('JIT-provision SSO users').first(), { wait: 600 });
  await click(page().getByTestId('configure-jit'));
  await point(page().getByTestId('sso-jit'), { wait: 1500 });
  await click(page().getByRole('button', { name: 'Cancel' }));
});

// the policy scene leaves the organization's page open: the sidebar's link, with no page load
await r.page.getByRole('link', { name: 'Events', exact: true }).first().click();
await r.page.getByTestId('event-row').first().waitFor();
await scene('events', async () => {
  const ev = (t) => page().getByTestId('event-row').filter({ hasText: t }).first();
  await point(ev('authentication.sso_succeeded'), { wait: 700 });
  await point(ev('user.created'), { wait: 500 });
  await click(ev('organization_membership.created'));
  await pause(1200);
  await at(1);
  await click(ev('authentication.sso_succeeded'));
});

await scene('migrate', () => card(cards.tiles({
  heading: 'Connections moved from WorkOS',
  items: [
    { title: 'Imported with their IDs', items: ['<code>conn_…</code> kept, on the same organization', 'IdP details from the connection file'], at: 0 },
    { title: "WorkOS's URLs answered", items: ['<code>/sso/saml/acs/{key}</code>, <code>/sso/oidc/callback/{key}</code>', 'Nothing to change once DNS moves, or one URL added'], at: 1 },
    { title: 'Key pairs kept', items: ["A connection's own signing key", 'The IdP keeps its certificate'], at: 2 },
  ],
})));

await scene('end', () => card(cards.end({ name: 'Single Sign-On', sub: 'Set up by you or by your customer. The API your app already uses.', doc: 'docs/sso.md' })));
await r.finish();
