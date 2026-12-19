// Records the roles and permissions video (about three minutes): a permission created, an
// environment role given it, a member made Admin and Kestrel's token and billing page following it,
// an organization's own role added to another member next to Member, and the check in code. The
// app is Kestrel (demo-app.mjs), whose billing page needs billing:manage.
//   node tools/media/narrate.mjs local/media/rbac tools/media/rbac-narration.json
//   node tools/media/setup-rbac.mjs                                  # before every take
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/demo-app.mjs &
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-rbac.mjs local/media/rbac
//   node tools/media/assemble-narrated.mjs local/media/rbac rbac
// See README.md.
import { recorder } from './rec.mjs';
import * as cards from './feature-cards.mjs';
import { DANA, PASSWORD, RILEY } from './setup-rbac.mjs';
import { APP } from './setup-feature.mjs';

const DIR = process.argv[2] ?? 'local/media/rbac';
const r = await recorder({ dir: DIR, narration: 'rbac-narration.json', name: 'rbac' });
const { scene, at, click, point, type, pause, card, row } = r;
const page = () => r.page;

await r.adminSignIn();
const base = await r.environment('Roles demo');

// a dialog's save is done when the dialog closes
const saved = () => page().getByRole('dialog').waitFor({ state: 'detached' });
const tab = (name) => click(page().getByRole('tab', { name, exact: true }));
async function organization(name, tabName) {
  await page().goto(`${base}/organizations`);
  await click(row(name));
  if (tabName) await tab(tabName);
}
async function signIn(email) {
  await r.context.clearCookies({ domain: 'env-demo.localhost' });
  await page().goto(APP);
  if (await page().getByTestId('sign-out').count()) {
    await page().getByTestId('sign-out').click();
    await page().getByTestId('sign-in').waitFor();
  }
  await click(page().getByTestId('sign-in'));
  await page().waitForSelector('#username');
  await type(page().locator('#username'), email, 25);
  await click(page().locator('#kc-login'));
  await type(page().locator('#password'), PASSWORD, 14);
  await click(page().locator('#kc-login'));
  await page().waitForURL(`${APP}/`);
}
/** Opens a member's role dialog on the organization's Users tab. */
async function editRoles(email) {
  const m = row(email);
  await click(m.getByTestId('row-menu'));
  await click(page().getByRole('menuitem', { name: 'Edit membership role' }));
  return page().getByRole('dialog');
}

await scene('title', () => card(cards.title({ name: 'Roles and permissions', sub: 'Who can do what, in the access token', note: 'Permissions · Environment roles · Organization roles · Priority' })));
await scene('what', () => card(cards.tiles({
  heading: 'From a permission to the access token',
  items: [
    { who: 'Permission', title: 'What your code checks', items: ['<code>billing:manage</code>', '<code>projects:write</code>'], at: 0 },
    { who: 'Role', title: 'A set of permissions', items: ['Environment roles: every organization', 'Organization roles: one customer', 'Ordered by priority'], at: 1 },
    { who: 'Access token', title: 'For the session’s organization', items: ['<code>role</code>', '<code>roles</code>', '<code>permissions</code>'], at: 2 },
  ],
})));

await scene('permissions', async () => {
  await page().goto(`${base}/authorization/permissions`);
  await row('projects:read').waitFor();
  await point(row('projects:read'), { wait: 400 });
  await point(row('projects:write'), { wait: 400 });
  await at(1);
  await click(page().getByTestId('create-permission'));
  const d = page().getByRole('dialog');
  await type(d.getByLabel('Name'), 'Manage billing', 45);
  await d.getByLabel('Slug').fill('');
  await type(d.getByLabel('Slug'), 'billing:manage', 45);
  await click(d.getByRole('button', { name: 'Create permission' }));
  await saved();
  await point(row('billing:manage'), { wait: 900 });
});

await scene('roles', async () => {
  await page().goto(`${base}/authorization`);
  await row('Member').waitFor();
  await point(row('Member'), { wait: 500 });
  await point(row('Admin'), { wait: 500 });
  await at(1);
  await click(row('Admin').getByTestId('row-menu'));
  await click(page().getByRole('menuitem', { name: 'Edit role' }));
  const d = page().getByRole('dialog');
  await click(d.getByLabel('billing:manage'), { wait: 500 });
  await click(d.getByRole('button', { name: 'Save' }));
  await saved();
  await at(2);
  await point(row('Admin'), { wait: 1200 });
});

await scene('token', async () => {
  await signIn(DANA.email);
  await point(page().getByTestId('role'), { wait: 400 });
  await point(page().getByTestId('permissions'), { wait: 600 });
  await at(1);
  await point(page().getByTestId('billing'), { wait: 1000 });
  await at(2);
  await organization('Acme', 'Users');
  const d = await editRoles(DANA.email);
  await click(d.getByLabel('Admin'), { wait: 200 });
  await click(d.getByLabel('Member'), { wait: 300 });
  await click(d.getByRole('button', { name: 'Save' }));
  await saved();
  await point(row(DANA.email), { wait: 500 });
  await at(3);
  await page().goto(APP);
  await click(page().getByTestId('refresh'));
  await point(page().getByTestId('permissions'), { wait: 600 });
  await point(page().getByTestId('billing'), { wait: 1200 });
});

await scene('custom', async () => {
  await organization('Acme', 'Roles');
  await click(page().getByTestId('create-custom-role'));
  const d = page().getByRole('dialog');
  await type(d.getByLabel('Name'), 'Finance', 60);
  await at(1);
  await click(d.getByLabel('billing:manage'), { wait: 400 });
  await click(d.getByRole('button', { name: 'Create role' }));
  await saved();
  await point(row('Finance'), { wait: 900 });
  await at(2);
  await tab('Users');
  const e = await editRoles(RILEY.email);
  await click(e.getByLabel('Finance'), { wait: 500 });
  await click(e.getByRole('button', { name: 'Save' }));
  await saved();
  await at(3);
  await signIn(RILEY.email);
  await point(page().getByTestId('role'), { wait: 500 });
  await point(page().getByTestId('roles'), { wait: 500 });
  await point(page().getByTestId('permissions'), { wait: 1200 });
});

await scene('priority', async () => {
  await page().goto(`${base}/authorization`);
  await click(page().getByTestId('edit-priority'));
  await point(page().getByTestId('priority-list'), { wait: 1500 });
  await page().keyboard.press('Escape');
  await at(1);
  await organization('Acme', 'Roles');
  await click(page().getByTestId('org-edit-priority'));
  await point(page().getByTestId('priority-list'), { wait: 1500 });
  await page().keyboard.press('Escape');
  await at(2);
  await page().goto(`${base}/authorization/configuration`);
  await click(page().getByTestId('edit-multiple-roles'));
  await point(page().getByTestId('multiple-roles'), { wait: 1500 });
  await page().keyboard.press('Escape');
});

await scene('api', () => card(cards.tiles({
  heading: 'In your app',
  items: [
    { who: 'The check', title: 'One line', items: ["<code>const { permissions } = decodeJwt(accessToken)</code>", "<code>permissions.includes('billing:manage')</code>"], at: 0 },
    { who: 'WorkOS API', title: 'Authorization', items: ['<code>createPermission</code>', '<code>createEnvironmentRole</code>', '<code>createOrganizationRole</code>', '<code>updateOrganizationMembership</code>'], at: 1 },
  ],
})));

await scene('end', () => card(cards.end({ name: 'Roles and permissions', sub: 'Set in the admin UI, checked in your token.', doc: 'docs/roles-and-permissions.md' })));
await r.finish();
