// Records the events and webhooks video (about three minutes): the Events page and an event's JSON,
// a webhook endpoint made for Kestrel (kestrel-webhooks.mjs), a delivery verified with the SDK,
// Kestrel failing on purpose and the retries until it is delivered, a test event, and the Events API.
//   node tools/media/narrate.mjs local/media/events tools/media/events-narration.json
//   node tools/media/setup-events.mjs                                # before every take
//   node tools/media/kestrel-webhooks.mjs &                          # http://localhost:3011
//   NODE_EXTRA_CA_CERTS=local/caddy-root.crt node tools/media/record-events.mjs local/media/events
//   node tools/media/assemble-narrated.mjs local/media/events events
// See README.md.
import { kc } from '../../stack/setup/kc.mjs';
import { recorder } from './rec.mjs';
import * as cards from './feature-cards.mjs';
import { HOOK, HOOK_PAGE } from './setup-events.mjs';
import { D } from './setup-feature.mjs';

const DIR = process.argv[2] ?? 'local/media/events';
const r = await recorder({ dir: DIR, narration: 'events-narration.json', name: 'events' });
const { scene, at, click, point, type, pause, card, row } = r;
const page = () => r.page;

await r.adminSignIn();
const base = await r.environment('Events demo');

const saved = () => page().getByRole('dialog').waitFor({ state: 'detached' });
let endpoint;
const receiver = () => page().goto(HOOK_PAGE);
async function createOrganization(name) {
  await page().goto(`${base}/organizations`);
  await click(page().getByTestId('create-organization'));
  const d = page().getByRole('dialog');
  await type(d.getByLabel('Name'), name, 60);
  await click(d.getByRole('button', { name: 'Create organization' }));
  await saved();
}

await scene('title', () => card(cards.title({ name: 'Events and webhooks', sub: 'WorkOS’s events, pushed or pulled', note: 'Events API · Webhooks · Signatures · Retries' })));
await scene('what', () => card(cards.tiles({
  heading: 'One stream of events, two ways to get it',
  items: [
    { who: 'Events', title: 'Every change', items: ['WorkOS’s event names and JSON', 'Kept for 30 days'], at: 0 },
    { who: 'Your app', title: 'Pull or push', items: ['<code>events.listEvents</code> from a cursor', 'Webhooks, signed, retried'], at: 1 },
    { who: 'Admin UI', title: 'See it all', items: ['The Events page', 'Every delivery attempt'], at: 2 },
  ],
})));

await scene('events', async () => {
  await page().goto(`${base}/events`);
  const first = page().getByTestId('event-row').first();
  await first.waitFor();
  for (const n of ['organization.created', 'user.created', 'organization_membership.created']) await point(page().getByTestId('event-row').filter({ hasText: n }).first(), { wait: 500 });
  await at(1);
  await click(page().getByTestId('event-row').filter({ hasText: 'organization.created' }).first());
  await point(page().getByTestId('event-detail'), { wait: 1800 });
});

await scene('endpoint', async () => {
  await page().goto(`${base}/webhooks`);
  await click(page().getByTestId('create-endpoint'));
  const d = page().getByRole('dialog');
  await at(1);
  await type(d.getByLabel('Endpoint URL'), HOOK, 30);
  await click(d.getByTestId('group-organization'), { wait: 300 });
  await click(d.getByTestId('group-organization_membership'), { wait: 300 });
  await point(d.getByTestId('event-tree'), { wait: 600 });
  await click(d.getByRole('button', { name: 'Create endpoint' }));
  await saved();
  await page().waitForURL(/\/webhooks\/we_/);
  endpoint = page().url().match(/(we_[A-Z0-9]+)/)[1];
  // Kestrel gets the signing secret the way a deployment would: out of band, never on screen
  const { secret } = await kc('POST', `${D}/webhooks/${endpoint}/secret/reveal`);
  await fetch(`${HOOK_PAGE}/secret`, { method: 'POST', body: secret });
  await at(2);
  await point(page().getByTestId('signing-secret'), { wait: 1500 });
});

await scene('delivery', async () => {
  await createOrganization('Globex');
  await at(1);
  await receiver();
  await page().getByTestId('delivery').first().waitFor({ timeout: 20_000 });
  await point(page().getByTestId('delivery').first(), { wait: 1500 });
  await at(2);
  await page().goto(`${base}/webhooks/${endpoint}`);
  await click(page().getByTestId('delivery-row').first());
  await point(page().getByTestId('delivery-detail'), { wait: 1500 });
});

await scene('retry', async () => {
  await receiver();
  await click(page().getByTestId('fail'), { wait: 600 });
  await at(1);
  await createOrganization('Initech');
  await receiver();
  await page().locator('.p500').nth(1).waitFor({ timeout: 20_000 });
  await point(page().locator('.p500').first(), { wait: 800 });
  await at(2);
  await page().goto(`${base}/webhooks/${endpoint}`);
  await click(page().getByTestId('delivery-row').first());
  await point(page().getByTestId('delivery-detail'), { wait: 1500 });
  await at(3);
  await receiver();
  await click(page().getByTestId('fail'));
  await page().locator('tr[data-testid="delivery"] .p200').nth(1).waitFor({ timeout: 30_000 });
  await point(page().getByTestId('delivery').first(), { wait: 800 });
  await page().goto(`${base}/webhooks/${endpoint}`);
  await click(page().getByTestId('delivery-row').first());
  await point(page().getByTestId('delivery-detail'), { wait: 1200 });
});

await scene('test', async () => {
  await click(page().getByTestId('send-test-event'));
  const d = page().getByRole('dialog');
  await d.getByTestId('test-event-type').selectOption('organization_membership.created');
  await point(d.getByTestId('test-event-type'), { wait: 400 });
  await click(d.getByRole('button', { name: 'Send' }));
  await saved();
  await at(1);
  await receiver();
  await point(page().getByTestId('delivery').first(), { wait: 1500 });
});

await scene('api', () => card(cards.tiles({
  heading: 'The Events API',
  items: [
    { who: 'Your sync job', title: 'Oldest first, from a cursor', items: ["<code>events.listEvents({ events: ['user.created', 'dsync.user.updated'], after })</code>", 'Keep the last ID, ask again'], at: 0 },
    { who: 'Unchanged', title: 'WorkOS’s call', items: ['Same SDK, same filters', '<code>range_start</code>, <code>organization_id</code>, <code>limit</code>'], at: 1 },
  ],
})));

await scene('end', () => card(cards.end({ name: 'Events and webhooks', sub: 'WorkOS’s events, pushed or pulled.', doc: 'docs/events-and-webhooks.md' })));
await r.finish();
