// The tests an app might run in CI, against a TwerkOS started with templates/ci.json.
// They use the unchanged WorkOS SDK; only the API's address differs from production.
//   TWERKOS_URL   default http://localhost:8080 (the CI environment answers on localhost)
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { WorkOS } from '@workos-inc/node';

const url = new URL(process.env.TWERKOS_URL ?? 'http://localhost:8080');
// The template's fixed key and client ID: the same in every run, so they can live in the workflow.
const workos = new WorkOS('sk_test_TwerkOSCiKeyNotASecret00000000000', {
  clientId: 'client_01C1TEST000000000000000000',
  apiHostname: url.hostname,
  port: Number(url.port),
  https: url.protocol === 'https:',
});
const clientId = 'client_01C1TEST000000000000000000';

/** The claims of an access token (the tests only read them; the SDK's session helpers verify). */
const claims = (jwt) => JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url'));

test('the template seeded the organizations', async () => {
  const { data } = await workos.organizations.listOrganizations();
  assert.deepEqual(data.map((o) => o.name).sort(), ['Acme', 'Globex']);
});

test('an admin signs in and the token carries the role and its permissions', async () => {
  const auth = await workos.userManagement.authenticateWithPassword({
    clientId, email: 'alice@acme.test', password: 'ci-password-alice',
  });
  assert.equal(auth.user.email, 'alice@acme.test');
  const token = claims(auth.accessToken);
  assert.equal(token.role, 'admin');
  assert.ok(token.permissions.includes('billing:manage'));
});

test('a member does not get billing:manage', async () => {
  const auth = await workos.userManagement.authenticateWithPassword({
    clientId, email: 'bob@acme.test', password: 'ci-password-bob',
  });
  const token = claims(auth.accessToken);
  assert.equal(token.role, 'member');
  assert.ok(!token.permissions?.includes('billing:manage'));
});

test('a wrong password is refused', async () => {
  await assert.rejects(
    workos.userManagement.authenticateWithPassword({ clientId, email: 'bob@acme.test', password: 'wrong' }),
  );
});

test('a user the test creates can be made an admin of an organization', async () => {
  const email = `carol+${Date.now()}@acme.test`;
  const user = await workos.userManagement.createUser({ email, password: 'ci-password-carol', emailVerified: true });
  const acme = (await workos.organizations.listOrganizations()).data.find((o) => o.name === 'Acme');
  await workos.userManagement.createOrganizationMembership({ userId: user.id, organizationId: acme.id, roleSlug: 'admin' });
  const auth = await workos.userManagement.authenticateWithPassword({ clientId, email, password: 'ci-password-carol' });
  assert.equal(auth.organizationId, acme.id);
  assert.equal(claims(auth.accessToken).role, 'admin');
});

test('Magic Auth works without an inbox: the API returns the code', async () => {
  const email = `dave+${Date.now()}@acme.test`;
  const magic = await workos.userManagement.createMagicAuth({ email });
  const { code } = await workos.userManagement.getMagicAuth(magic.id);
  const auth = await workos.userManagement.authenticateWithMagicAuth({ clientId, email, code });
  assert.equal(auth.user.email, email);
});

test('the changes are events, as on WorkOS', async () => {
  const { data } = await workos.events.listEvents({ events: ['user.created'] });
  assert.ok(data.some((e) => e.data.email.startsWith('carol+')));
});
