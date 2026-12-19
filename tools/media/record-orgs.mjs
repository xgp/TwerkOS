// Records the organizations video (about three minutes): the organization list and a new one, an
// invitation sent from the admin UI and accepted from the email (Mailpit), a role changed and
// Kestrel's token following it, a user of two organizations choosing one and switching, and
// automatic membership by a verified email domain. The app is Kestrel (demo-app.mjs).
//   node tools/media/narrate.mjs local/media/orgs tools/media/orgs-narration.json
//   node tools/media/setup-orgs.mjs                                  # before every take
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/demo-app.mjs &
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-orgs.mjs local/media/orgs
//   node tools/media/assemble-narrated.mjs local/media/orgs orgs
// See README.md.
import { recorder } from './rec.mjs';
import * as cards from './feature-cards.mjs';
import { DANA, LEE, PASSWORD, RILEY } from './setup-orgs.mjs';
import { APP } from './setup-feature.mjs';
import { inbox, mail } from './mailpit.mjs';

const DIR = process.argv[2] ?? 'local/media/orgs';
const r = await recorder({ dir: DIR, narration: 'orgs-narration.json', name: 'orgs' });
const { scene, at, click, point, type, pause, card, row } = r;
const page = () => r.page;

await r.adminSignIn();
const base = await r.environment('Organizations demo');

// a dialog's save is done when the dialog closes
const saved = () => page().getByRole('dialog').waitFor({ state: 'detached' });
// the page's tab (role tab), not the sidebar's link of the same name
const tab = (name) => click(page().getByRole('tab', { name, exact: true }));
async function organization(name, tabName) {
  await page().goto(`${base}/organizations`);
  await click(row(name));
  if (tabName) await tab(tabName);
}
/** Signs out of Kestrel, and of the hosted page's session too, so that the next sign-in asks. */
async function fresh() {
  await r.context.clearCookies({ domain: 'env-demo.localhost' });
  await page().goto(APP);
  if (await page().getByTestId('sign-out').count()) {
    await page().getByTestId('sign-out').click();
    await page().getByTestId('sign-in').waitFor();
  }
}
async function signIn(email) {
  await fresh();
  await click(page().getByTestId('sign-in'));
  await page().waitForSelector('#username');
  await type(page().locator('#username'), email, 30);
  await click(page().locator('#kc-login'));
  await type(page().locator('#password'), PASSWORD, 16);
  await click(page().locator('#kc-login'));
}

await scene('title', () => card(cards.title({ name: 'Organizations', sub: 'Your customers, their members and their roles', note: 'Organizations · Memberships · Invitations · Domains' })));
await scene('what', () => card(cards.tiles({
  heading: 'Organizations, in WorkOS’s terms',
  items: [
    { who: 'Organization', title: 'Your customer', items: ['Members and invitations', 'Email domains', 'SSO and Directory Sync'], at: 0 },
    { who: 'Membership', title: 'A user’s place in it', items: ['Roles', 'Active, pending, inactive', '<code>org_id</code> and <code>role</code> in the token'], at: 1 },
    { who: 'Your app', title: 'The WorkOS API', items: ['<code>createOrganization</code>', '<code>sendInvitation</code>', '<code>switchToOrganization</code>'], at: 2 },
  ],
})));

await scene('create', async () => {
  await page().goto(`${base}/organizations`);
  await row('Acme').waitFor();
  await point(row('Acme'), { wait: 400 });
  await point(row('Globex'), { wait: 400 });
  await at(1);
  await click(page().getByTestId('create-organization'));
  const d = page().getByRole('dialog');
  await type(d.getByLabel('Name'), 'Initech', 60);
  await type(d.getByLabel('Domain'), 'initech-demo.com', 40);
  await click(d.getByRole('button', { name: 'Create organization' }));
  await at(2);
  await page().getByText('Initech').first().waitFor();
  await tab('Settings');
  await point(page().getByTestId('domain-row').first(), { wait: 1500 });
});

await scene('invite', async () => {
  await organization('Acme', 'Invites');
  await click(page().getByTestId('invite-user'));
  const d = page().getByRole('dialog');
  await type(d.getByLabel('Email address'), RILEY.email, 35);
  await d.getByLabel('Role').selectOption('admin');
  await point(d.getByLabel('Role'), { wait: 500 });
  await click(d.getByRole('button', { name: 'Send invite' }));
  await point(row(RILEY.email), { wait: 600 });
  await at(1);
  await fresh();
  const link = (await mail(RILEY.email)).Text.match(/https?:\/\/\S+invitation_token\S+/)[0];
  await inbox(page(), RILEY.email);
  await pause(2200);
  await at(2);
  await page().goto(link);
  await page().locator('#email').waitFor();
  await point(page().locator('#email'), { wait: 800 });
  const pw = 'otters paddle upstream at dawn';
  await type(page().locator('#password'), pw, 25);
  await type(page().locator('#password-confirm'), pw, 15);
  await type(page().locator('#firstName'), RILEY.first, 40);
  await type(page().locator('#lastName'), RILEY.last, 40);
  await click(page().getByRole('button', { name: 'Register' }));
  await page().waitForURL(`${APP}/`);
  await at(3);
  await point(page().getByTestId('org'), { wait: 600 });
  await point(page().getByTestId('role'), { wait: 600 });
});

await scene('members', async () => {
  await organization('Acme', 'Users');
  const riley = row(RILEY.email);
  await point(riley, { wait: 1000 });
  await at(1);
  await click(riley.getByTestId('row-menu'));
  await click(page().getByRole('menuitem', { name: 'Edit membership role' }));
  const d = page().getByRole('dialog');
  await click(d.getByLabel('Admin'), { wait: 200 });
  await click(d.getByLabel('Member'), { wait: 300 });
  await click(d.getByRole('button', { name: 'Save' }));
  await saved();
  await at(2);
  await page().goto(APP);
  await click(page().getByTestId('refresh'));
  await point(page().getByTestId('role'), { wait: 1200 });
});

await scene('switch', async () => {
  await signIn(DANA.email);
  await at(1);
  await page().getByRole('button', { name: 'Acme' }).waitFor();
  await point(page().getByRole('button', { name: 'Globex' }), { wait: 500 });
  await click(page().getByRole('button', { name: 'Acme' }));
  await page().waitForURL(`${APP}/`);
  await point(page().getByTestId('org'), { wait: 500 });
  await at(2);
  await page().getByTestId('org-select').selectOption({ label: 'Globex' });
  await point(page().getByTestId('org-select'), { wait: 300 });
  await click(page().getByTestId('switch'));
  await point(page().getByTestId('org'), { wait: 1200 });
});

await scene('domain', async () => {
  await organization('Acme', 'Settings');
  await point(page().getByTestId('domain-row').filter({ hasText: 'acme-demo.com' }), { wait: 600 });
  await at(1);
  await tab('Features');
  await click(page().getByTestId('edit-domain-policy'));
  const d = page().getByRole('dialog');
  await click(d.getByTestId('auto-membership'), { wait: 500 });
  await click(d.getByRole('button', { name: 'Save' }));
  await saved();
  await at(2);
  await signIn(LEE.email);
  await page().waitForURL(`${APP}/`);
  await point(page().getByTestId('org'), { wait: 1500 });
});

await scene('deactivate', async () => {
  await organization('Acme', 'Users');
  const lee = row(LEE.email);
  await click(lee.getByTestId('row-menu'));
  await click(page().getByRole('menuitem', { name: 'Deactivate membership' }));
  await at(1);
  const confirm = page().getByRole('alertdialog');
  await point(confirm, { wait: 1500 });
  await click(confirm.getByRole('button', { name: 'Deactivate', exact: true }));
  await confirm.waitFor({ state: 'detached' });
  await point(lee, { wait: 700 });
  await at(2);
  await page().goto(APP);
  await click(page().getByTestId('refresh'));
  await point(page().getByTestId('ended'), { wait: 1200 });
});

await scene('api', async () => {
  await page().goto(`${base}/events`);
  await page().getByText('organization_membership.created').first().waitFor();
  await point(page().getByText('organization_membership.created').first(), { wait: 1500 });
  await at(1);
  await pause(800);
});

await scene('end', () => card(cards.end({ name: 'Organizations', sub: 'Your customers, their people and their roles, in WorkOS’s terms.', doc: 'docs/organizations.md' })));
await r.finish();
