// I1–I9, S1–S5 and their negative cases (.dev/next-scope-criteria.md §4), through the unchanged SDK.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { environment, uniqueEmail, PASSWORD, stack } from '../lib/env.mjs';
import { suite, fails, tag, newUser, kc, kcUserId, claims } from '../lib/suite.mjs';
import { sql, waitMail, mailTo } from '../lib/checks.mjs';
import { launch, context, keycloakPassword } from '../lib/browser.mjs';
import { KC } from '../../stack/setup/kc.mjs';
// the Keycloak realms behind env-a and env-b (TWERKOS_ENVS can point them at another environment)
const REALM_A = stack().envs['env-a'].realm, REALM_B = stack().envs['env-b'].realm;
const { host: HOST_A, origin: ORIGIN_A, clientId: CLIENT_A } = stack().envs['env-a'];
const esc = (x) => x.replace(/[.*+?^${}()|[\]\\/]/g, '\\$&');

const S = suite('invitations');
const HARNESS = 'http://localhost:3002';
const CB = 'http://localhost:3999/callback';
let browser;
before(async () => { browser = await launch(); });
after(async () => { await browser?.close(); });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const p2org = async (name) => (await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(name)}`))[0];
const p2invitations = async (id) => kc('GET', `/realms/${REALM_A}/orgs/${id}/invitations`);
async function orgAndInviter(w, um) {
  const o = await w.organizations.createOrganization({ name: `Inv ${tag()}` });
  const inviter = await newUser(um, { firstName: 'Ina', lastName: 'Viter' });
  await um.createOrganizationMembership({ organizationId: o.id, userId: inviter.id, roleSlug: 'admin' });
  return { o, inviter };
}
/** A Keycloak access token of a user, as Phase Two's own API and portal would hold (for the out-of-band cases). */
async function userToken(email) {
  await kc('POST', `/admin/realms/${REALM_A}/clients`, { clientId: 'conformance-cli', publicClient: true, directAccessGrantsEnabled: true, standardFlowEnabled: false }, { ok: [201, 409] });
  const r = await fetch(`${KC}/realms/${REALM_A}/protocol/openid-connect/token`, { method: 'POST', headers: { 'x-forwarded-host': HOST_A, 'x-forwarded-proto': 'https', 'x-forwarded-port': '8443' },
    body: new URLSearchParams({ grant_type: 'password', client_id: 'conformance-cli', username: email, password: PASSWORD, scope: 'openid email' }) });
  if (!r.ok) throw new Error(`user token: ${r.status} ${await r.text()}`);
  return (await r.json()).access_token;
}
const asUser = (token, method, path) => fetch(`${KC}${path}`, { method, headers: { authorization: `Bearer ${token}`, 'x-forwarded-host': HOST_A, 'x-forwarded-proto': 'https', 'x-forwarded-port': '8443' } });

test('I1 sendInvitation: fields, default expiry and role, a templated email, a Phase Two row while pending; I9 token stored hashed and encrypted', async () => {
  const { w, um, save, note } = await S.setup('I1-I9');
  const { o, inviter } = await orgAndInviter(w, um);
  const email = uniqueEmail('invitee');
  const i = await um.sendInvitation({ email, organizationId: o.id, inviterUserId: inviter.id });
  assert.match(i.id, /^invitation_[0-9A-Z]{26}$/);
  assert.equal(i.state, 'pending');
  assert.equal(i.email, email);
  assert.equal(i.organizationId, o.id);
  assert.equal(i.inviterUserId, inviter.id);
  assert.equal(i.roleSlug, 'member', 'the default role');
  assert.equal(i.acceptedAt, null); assert.equal(i.revokedAt, null); assert.equal(i.acceptedUserId, null);
  assert.match(i.token, /^[A-Za-z0-9]{25}$/);
  assert.ok(Math.abs(new Date(i.expiresAt) - new Date(i.createdAt) - 7 * 86400_000) < 5000, 'expires in 7 days by default');
  assert.equal(i.acceptInvitationUrl, `${ORIGIN_A}/user_management/invite?invitation_token=${i.token}&client_id=${CLIENT_A}`);
  const three = await um.sendInvitation({ email: uniqueEmail('invitee3'), organizationId: o.id, roleSlug: 'admin', expiresInDays: 3 });
  assert.equal(three.roleSlug, 'admin');
  assert.ok(Math.abs(new Date(three.expiresAt) - new Date(three.createdAt) - 3 * 86400_000) < 5000);
  // an email through a Keycloak template, with the link and the inviter
  const mail = await waitMail(email);
  assert.equal(mail.subject, `You have been invited to join ${o.name}`);
  assert.ok(mail.text.includes(`Ina Viter has invited you to join ${o.name}`) && mail.text.includes(i.acceptInvitationUrl), mail.text);
  assert.ok(mail.html.includes('Accept the invitation'));
  // Phase Two shows it while pending
  const p2 = await p2org(o.name);
  const row = (await p2invitations(p2.id)).find((x) => x.email === email);
  assert.ok(row, 'a Phase Two invitation row mirrors it');
  assert.deepEqual(row.roles, ['member']);
  // an application-wide invitation has no organization, role or Phase Two row
  const app = await um.sendInvitation({ email: uniqueEmail('appwide') });
  assert.equal(app.organizationId, null); assert.equal(app.roleSlug, null);
  // I9: neither the token nor anything it can be read from is in the table
  const stored = sql(`select token_hash || '|' || token_enc from wos_invitation where id = '${i.id}'`);
  assert.ok(!stored.includes(i.token));
  assert.match(stored, /^[0-9a-f]{64}\|[^.|]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/);
  note(`stored: sha-256 of the token, and AES-GCM ciphertext "<key id>.<iv>.<ciphertext>" (${stored.length} characters)`);
  save();
});

test('I2 get, find by token, list by organization and by email, resend', async () => {
  const { w, um, save } = await S.setup('I2');
  const { o } = await orgAndInviter(w, um);
  const email = uniqueEmail('invitee');
  const i = await um.sendInvitation({ email, organizationId: o.id });
  const other = await um.sendInvitation({ email: uniqueEmail('invitee'), organizationId: o.id });
  assert.equal((await um.getInvitation(i.id)).token, i.token);
  assert.equal((await um.findInvitationByToken(i.token)).id, i.id);
  assert.deepEqual((await um.listInvitations({ organizationId: o.id })).data.map((x) => x.id), [other.id, i.id]);
  assert.deepEqual((await um.listInvitations({ email })).data.map((x) => x.id), [i.id]);
  await sleep(20);
  const re = await um.resendInvitation(i.id);
  assert.equal(re.token, i.token, 'the same token');
  assert.ok(+new Date(re.updatedAt) > +new Date(i.updatedAt));
  for (let n = 0; n < 40 && (await mailTo(email)).length < 2; n++) await sleep(250);
  assert.equal((await mailTo(email)).length, 2, 'a second email');
  save();
});

test('I3 revoke, I4 accept: states, the Phase Two row removed, the Phase Two membership with the invitation\'s roles', async () => {
  const { w, um, save } = await S.setup('I3-I4');
  const { o } = await orgAndInviter(w, um);
  const p2 = await p2org(o.name);
  const a = await um.sendInvitation({ email: uniqueEmail('revoked'), organizationId: o.id });
  const r = await um.revokeInvitation(a.id);
  assert.equal(r.state, 'revoked');
  assert.ok(r.revokedAt);
  assert.ok(!(await p2invitations(p2.id)).some((x) => x.email === a.email), 'the Phase Two row is gone');
  assert.equal((await um.findInvitationByToken(a.token)).state, 'revoked');
  const again = await um.sendInvitation({ email: a.email, organizationId: o.id });
  assert.notEqual(again.id, a.id, 'a revoked invitation does not block a new one');
  // accept for an existing user
  const u = await newUser(um);
  const b = await um.sendInvitation({ email: u.email, organizationId: o.id, roleSlug: 'admin' });
  const acc = await um.acceptInvitation(b.id);
  assert.equal(acc.state, 'accepted');
  assert.equal(acc.acceptedUserId, u.id);
  assert.ok(acc.acceptedAt);
  const ms = (await um.listOrganizationMemberships({ userId: u.id })).data;
  assert.equal(ms.length, 1);
  assert.equal(ms[0].status, 'active');
  assert.deepEqual(ms[0].role, { slug: 'admin' });
  assert.ok(!(await p2invitations(p2.id)).some((x) => x.email === u.email));
  const p2roles = await kc('GET', `/realms/${REALM_A}/users/${await kcUserId(REALM_A, u.email)}/orgs/${p2.id}/roles`);
  assert.ok(p2roles.some((x) => x.name === 'admin'), 'the Phase Two membership holds the role');
  // accept for an email with no user: the user is made, unverified (WorkOS has one from invitation time)
  const c = await um.sendInvitation({ email: uniqueEmail('nouser'), organizationId: o.id });
  const acc2 = await um.acceptInvitation(c.id);
  const made = (await um.listUsers({ email: c.email })).data[0];
  assert.equal(acc2.acceptedUserId, made.id);
  assert.equal(made.emailVerified, false);
  save();
});

test('I5 headless: a password sign-in with the invitation token accepts it and lands in the organization; createMagicAuth with the token accepts for that email', async () => {
  const { w, um, env, save } = await S.setup('I5');
  const { o } = await orgAndInviter(w, um);
  const other = await w.organizations.createOrganization({ name: `Other ${tag()}` });
  const u = await newUser(um);
  await um.createOrganizationMembership({ organizationId: other.id, userId: u.id });
  const i = await um.sendInvitation({ email: u.email, organizationId: o.id, roleSlug: 'admin' });
  const pending = (await um.listOrganizationMemberships({ userId: u.id, statuses: ['pending'] })).data[0];
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD, invitationToken: i.token });
  assert.equal(s.organizationId, o.id, 'the session is in the invitation\'s organization, with no selection step');
  assert.equal(claims(s.accessToken).role, 'admin');
  const after = await um.getInvitation(i.id);
  assert.equal(after.state, 'accepted');
  assert.equal(after.acceptedUserId, u.id);
  const m = (await um.listOrganizationMemberships({ userId: u.id, organizationId: o.id })).data[0];
  assert.equal(m.status, 'active');
  assert.equal(m.id, pending.id, 'the pending membership kept its ID');
  // an unverified invitee: accepting through the invited address verifies it
  const unv = await newUser(um, { verified: false });
  const i2 = await um.sendInvitation({ email: unv.email, organizationId: o.id });
  const s2 = await um.authenticateWithPassword({ clientId: env.clientId, email: unv.email, password: PASSWORD, invitationToken: i2.token });
  assert.equal(s2.organizationId, o.id);
  assert.equal(s2.user.emailVerified, true);
  // Magic Auth: issuing the code with the token accepts the invitation; the grant then needs no token
  const email = uniqueEmail('magic');
  const i3 = await um.sendInvitation({ email, organizationId: o.id });
  const ma = await um.createMagicAuth({ email, invitationToken: i3.token });
  assert.equal((await um.getInvitation(i3.id)).state, 'accepted');
  const s3 = await um.authenticateWithMagicAuth({ clientId: env.clientId, email, code: ma.code });
  assert.equal(s3.organizationId, o.id);
  await fails(() => um.authenticateWithMagicAuth({ clientId: env.clientId, email, code: ma.code, invitationToken: i3.token }), 400, 'invitation_invalid');
  save();
});

/** Keycloak's hosted page, whether it opens on the email step or (with a login hint) straight on the password step. */
async function kcLogin(page, email) {
  await page.waitForSelector('#password, #username');
  if (await page.locator('#password').count() === 0) { await page.fill('#username', email); await page.click('#kc-login'); await page.waitForSelector('#password'); }
  await page.fill('#password', PASSWORD); await page.click('#kc-login');
}

/** Runs an authorize URL in a fresh browser and returns where the application callback was reached. */
async function runAuthorize(url, login) {
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  let landed;
  ctx.on('request', (r) => { if (r.url().startsWith('http://localhost:3999/')) landed = new URL(r.url()); });
  await page.goto(url).catch(() => {});
  if (login) await login(page);
  for (let n = 0; n < 150 && !landed; n++) await sleep(100);
  const html = landed ? null : (await page.innerText('body').catch(() => '')).slice(0, 300);
  await ctx.close();
  return { landed, navigations: record.navigations, html };
}

test('I6 hosted: getAuthorizationUrl with invitationToken signs an existing user in as a member; the emailed link takes a new person through sign-up into the organization', async () => {
  const { w, um, env, save, note } = await S.setup('I6');
  const { o } = await orgAndInviter(w, um);
  // (a) an existing user, the SDK's authorization URL carrying the token
  const u = await newUser(um);
  const i = await um.sendInvitation({ email: u.email, organizationId: o.id, roleSlug: 'admin' });
  const url = um.getAuthorizationUrl({ provider: 'authkit', redirectUri: CB, clientId: env.clientId, invitationToken: i.token });
  assert.equal(new URL(url).searchParams.get('invitation_token'), i.token);
  const r = await runAuthorize(url, (page) => kcLogin(page, u.email));
  assert.ok(r.landed?.searchParams.get('code'), `reached the callback with a code: ${r.html} ${r.navigations.join(' | ')}`);
  const s = await um.authenticateWithCode({ clientId: env.clientId, code: r.landed.searchParams.get('code') });
  assert.equal(s.user.id, u.id);
  assert.equal(s.organizationId, o.id);
  assert.equal(claims(s.accessToken).role, 'admin');
  assert.equal((await um.getInvitation(i.id)).state, 'accepted');
  note(`(a) navigations: ${r.navigations.join(' -> ')}`);

  // (b) a new person: the link from the email, sign-up at the hosted page, email verification, back in the app as a member
  const email = uniqueEmail('newcomer');
  const i2 = await um.sendInvitation({ email, organizationId: o.id });
  const link = (await waitMail(email)).text.match(/https:\/\/\S+invitation_token=\S+/)[0];
  assert.equal(link, i2.acceptInvitationUrl);
  const { ctx, record } = await context(browser);
  const page = await ctx.newPage();
  await page.goto(link);
  await page.waitForSelector('#kc-register-form', { timeout: 20000 }); // Keycloak's registration form: no account has this address
  assert.equal(await page.inputValue('#email'), email, 'the invited address is prefilled on sign-up');
  await page.fill('#firstName', 'New'); await page.fill('#lastName', 'Comer');
  if (await page.locator('#password').count()) { await page.fill('#password', PASSWORD); await page.fill('#password-confirm', PASSWORD); }
  await page.click('input[type="submit"], button[type="submit"]');
  const verify = (await waitMail(email, (m) => /verify/i.test(m.subject), 20000)).text.match(/https:\/\/\S+action-token\S+/)[0];
  await page.goto(verify);
  // this Keycloak asks for the password after the address is verified
  await page.waitForSelector('#password-new', { timeout: 20000 });
  await page.fill('#password-new', PASSWORD); await page.fill('#password-confirm', PASSWORD);
  await page.click('input[type="submit"], button[type="submit"]');
  await page.waitForURL(`${HARNESS}/**`, { timeout: 20000 });
  await page.waitForSelector('#state');
  assert.equal(await page.textContent('#state'), 'signed-in');
  assert.equal(await page.textContent('#email'), email);
  assert.equal(await page.textContent('#org'), o.id);
  assert.equal(await page.textContent('#role'), 'member');
  const inv = await um.getInvitation(i2.id);
  assert.equal(inv.state, 'accepted');
  assert.equal((await um.getUser(inv.acceptedUserId)).email, email);
  note(`(b) navigations: ${record.navigations.join(' -> ')}`);
  await ctx.close();
  save();
});

test('I7 expiry: the state reads expired, the token is refused, the Phase Two row is removed', async () => {
  const { w, um, env, save } = await S.setup('I7');
  const { o } = await orgAndInviter(w, um);
  const u = await newUser(um);
  const i = await um.sendInvitation({ email: u.email, organizationId: o.id, expiresInDays: 1 });
  sql(`update wos_invitation set expires_at = ${Date.now() - 1000} where id = '${i.id}'`); // D-22: the clock is moved, not waited on
  assert.equal((await um.getInvitation(i.id)).state, 'expired');
  assert.equal((await um.findInvitationByToken(i.token)).state, 'expired');
  await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD, invitationToken: i.token }), 400, 'invitation_invalid');
  await fails(() => um.acceptInvitation(i.id), 400, 'invalid_invite');
  await fails(() => um.resendInvitation(i.id), 400, 'invite_expired');
  assert.deepEqual((await um.listOrganizationMemberships({ userId: u.id, statuses: ['pending'] })).data, [], 'no pending membership any more');
  const p2 = await p2org(o.name);
  assert.ok((await p2invitations(p2.id)).some((x) => x.email === u.email), 'until the purge runs, Phase Two still shows it');
  await kc('POST', `/admin/realms/${REALM_A}/workos/purge`);
  assert.ok(!(await p2invitations(p2.id)).some((x) => x.email === u.email), 'the purge removed the Phase Two row');
  // an expired invitation does not block a new one
  assert.equal((await um.sendInvitation({ email: u.email, organizationId: o.id })).state, 'pending');
  save();
});

test('I8 NS-10: an invitation made in Phase Two is adopted; a mirrored one accepted through Phase Two is marked accepted, or undone if it had expired', async () => {
  const { w, um, save, note } = await S.setup('I8');
  const { o } = await orgAndInviter(w, um);
  const p2 = await p2org(o.name);
  // adoption
  const email = uniqueEmail('p2made');
  await kc('POST', `/realms/${REALM_A}/orgs/${p2.id}/invitations`, { email, send: false, roles: ['admin'] }, { ok: [201] });
  const adopted = (await um.listInvitations({ organizationId: o.id })).data.find((x) => x.email === email);
  assert.ok(adopted, 'it appears in listInvitations');
  assert.match(adopted.id, /^invitation_/);
  assert.match(adopted.token, /^[A-Za-z0-9]{25}$/);
  assert.equal(adopted.state, 'pending');
  assert.equal(adopted.roleSlug, 'admin');
  assert.ok(new Date(adopted.expiresAt) > new Date());
  assert.equal((await um.findInvitationByToken(adopted.token)).id, adopted.id);
  // a mirrored invitation accepted through Phase Two's own endpoint
  const u = await newUser(um, { firstName: 'P', lastName: 'Two' });
  const i = await um.sendInvitation({ email: u.email, organizationId: o.id, roleSlug: 'admin' });
  const row = (await p2invitations(p2.id)).find((x) => x.email === u.email);
  const token = await userToken(u.email);
  const acc = await asUser(token, 'POST', `/realms/${REALM_A}/orgs/me/invitations/${row.id}`);
  assert.equal(acc.status, 204);
  // Phase Two reports this from a nested transaction, so the listener settles it just after the request commits
  const settle = async (id, state) => { for (let n = 0; n < 40; n++) { const x = await um.getInvitation(id); if (x.state === state) return x; await sleep(250); } return um.getInvitation(id); };
  const settled = await settle(i.id, 'accepted');
  assert.equal(settled.state, 'accepted');
  assert.equal(settled.acceptedUserId, u.id);
  const m = (await um.listOrganizationMemberships({ userId: u.id, organizationId: o.id })).data[0];
  assert.equal(m.status, 'active');
  assert.deepEqual(m.role, { slug: 'admin' });
  const evs = await w.events.listEvents({ events: ['invitation.accepted'], organizationId: o.id });
  assert.ok(evs.data.some((e) => e.data.id === i.id), 'the listener wrote invitation.accepted');
  // the same, with an invitation that had expired: the membership is removed and the refusal logged
  const v = await newUser(um, { firstName: 'P', lastName: 'Two' });
  const j = await um.sendInvitation({ email: v.email, organizationId: o.id });
  const row2 = (await p2invitations(p2.id)).find((x) => x.email === v.email);
  sql(`update wos_invitation set expires_at = ${Date.now() - 1000} where id = '${j.id}'`);
  const since = new Date(Date.now() - 1000).toISOString();
  assert.equal((await asUser(await userToken(v.email), 'POST', `/realms/${REALM_A}/orgs/me/invitations/${row2.id}`)).status, 204);
  for (let n = 0; n < 40 && (await um.listOrganizationMemberships({ userId: v.id })).data.length; n++) await sleep(250);
  assert.equal((await um.getInvitation(j.id)).state, 'expired');
  assert.deepEqual((await um.listOrganizationMemberships({ userId: v.id, statuses: ['active', 'inactive', 'pending'] })).data, [], 'the membership Phase Two made was removed');
  const log = execFileSync('docker', ['logs', '--since', since, 'twerkos-keycloak-1'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], maxBuffer: 64 << 20 });
  const line = log.split('\n').find((l) => l.includes(`Invitation ${j.id}`) && l.includes('had expired'));
  assert.ok(line, 'the refusal is logged');
  note(`Keycloak log: ${line.replace(/^.*?WARN/, 'WARN').trim()}`);
  // rejected in Phase Two (deleted there): revoked here
  const x = await newUser(um, { firstName: 'P', lastName: 'Two' });
  const k = await um.sendInvitation({ email: x.email, organizationId: o.id });
  const row3 = (await p2invitations(p2.id)).find((y) => y.email === x.email);
  assert.equal((await asUser(await userToken(x.email), 'DELETE', `/realms/${REALM_A}/orgs/me/invitations/${row3.id}`)).status, 204);
  assert.equal((await settle(k.id, 'revoked')).state, 'revoked');
  save();
});

test('I-N1..N9 invitation negative cases', async () => {
  const { w, um, env, raw, save } = await S.setup('I-N');
  const { o, inviter } = await orgAndInviter(w, um);
  const email = uniqueEmail('invitee');
  const i = await um.sendInvitation({ email, organizationId: o.id });
  // N1 duplicates
  assert.equal((await fails(() => um.sendInvitation({ email, organizationId: o.id }), 400, 'email_already_invited_to_organization')).message, 'Email already invited to organization.');
  const appEmail = uniqueEmail('app');
  await um.sendInvitation({ email: appEmail });
  assert.equal((await fails(() => um.sendInvitation({ email: appEmail }), 400, 'email_already_invited')).message, 'Email already invited.');
  // N2 already a member; an existing user cannot be invited to the application
  assert.equal((await fails(() => um.sendInvitation({ email: inviter.email, organizationId: o.id }), 400, 'user_already_organization_member')).message, 'User already a member of organization.');
  assert.equal((await fails(() => um.sendInvitation({ email: inviter.email }), 400, 'user_already_exists')).message, 'User already exists.');
  // N3 unknown role, organization, inviter
  await fails(() => um.sendInvitation({ email: uniqueEmail('x'), organizationId: o.id, roleSlug: 'no-such-role' }), 400, 'invalid_role');
  await fails(() => um.sendInvitation({ email: uniqueEmail('x'), organizationId: 'org_01XXXXXXXXXXXXXXXXXXXXXXXX' }), 404, 'entity_not_found');
  await fails(() => um.sendInvitation({ email: uniqueEmail('x'), organizationId: o.id, inviterUserId: 'user_01XXXXXXXXXXXXXXXXXXXXXXXX' }), 404, 'entity_not_found');
  // N4 expiry bounds
  assert.equal((await fails(() => um.sendInvitation({ email: uniqueEmail('x'), organizationId: o.id, expiresInDays: 0 }), 400, 'expires_in_days_too_short')).message, 'Expires in days must be greater than 1.');
  assert.equal((await fails(() => um.sendInvitation({ email: uniqueEmail('x'), organizationId: o.id, expiresInDays: 31 }), 400, 'expires_in_days_too_long')).message, 'Expires in days must be less than or equal to 30.');
  const bad = await raw('POST', '/user_management/invitations', { body: { email: 'nope', organization_id: o.id } });
  assert.deepEqual(bad.body, { code: 'invalid_request_parameters', message: 'Validation failed', errors: [{ code: 'email_required', message: 'Email must be a valid email address.' }] });
  // N5 unknown, used and revoked tokens on a grant
  const u = await newUser(um);
  const unknown = await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD, invitationToken: 'nope' }), 404, 'entity_not_found');
  assert.equal(unknown.message, "Invite not found: 'nope'.");
  const mine = await um.sendInvitation({ email: u.email, organizationId: o.id });
  await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD, invitationToken: mine.token });
  const used = await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD, invitationToken: mine.token }), 400, 'invitation_invalid');
  assert.equal(used.rawData.error_description, 'The invitation is not found, expired, or has already been used.');
  await um.revokeInvitation(i.id);
  await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD, invitationToken: i.token }), 400, 'invitation_invalid');
  await fails(() => um.findInvitationByToken('nope'), 404, 'entity_not_found');
  await fails(() => um.getInvitation('invitation_01XXXXXXXXXXXXXXXXXXXXXXXX'), 404, 'entity_not_found');
  // N6 another environment knows neither the invitation nor its token
  const b = await environment('env-b');
  const fresh = await um.sendInvitation({ email: uniqueEmail('iso'), organizationId: o.id });
  await fails(() => b.workos.userManagement.getInvitation(fresh.id), 404, 'entity_not_found');
  await fails(() => b.workos.userManagement.findInvitationByToken(fresh.token), 404, 'entity_not_found');
  const ub = await b.workos.userManagement.createUser({ email: fresh.email, password: PASSWORD, emailVerified: true });
  await fails(() => b.workos.userManagement.authenticateWithPassword({ clientId: b.clientId, email: ub.email, password: PASSWORD, invitationToken: fresh.token }), 404, 'entity_not_found');
  assert.equal((await um.getInvitation(fresh.id)).state, 'pending');
  // N7 revoke, resend, accept when not pending
  assert.equal((await fails(() => um.revokeInvitation(i.id), 400, 'invite_not_pending')).message, 'Invite is not pending.');
  assert.equal((await fails(() => um.resendInvitation(i.id), 400, 'invite_revoked')).message, 'Invite has been revoked.');
  assert.equal((await fails(() => um.acceptInvitation(i.id), 400, 'invalid_invite')).message, 'Invite is not valid.');
  assert.equal((await fails(() => um.acceptInvitation(mine.id), 400, 'invite_has_accepted_user_id')).message, 'Invite has an accepted user ID but is still pending authentication.');
  assert.equal((await fails(() => um.revokeInvitation(mine.id), 400, 'invite_not_pending')).message, 'Invite is not pending.');
  assert.equal((await fails(() => um.resendInvitation(mine.id), 400, 'invite_accepted')).message, 'Invite has already been accepted.');
  // N8 a token offered by someone with another email is not theirs to accept: the sign-in goes on without it
  const stranger = await newUser(um);
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: stranger.email, password: PASSWORD, invitationToken: fresh.token });
  assert.ok(s.organizationId == null);
  assert.equal((await um.getInvitation(fresh.id)).state, 'pending');
  assert.deepEqual((await um.listOrganizationMemberships({ userId: stranger.id })).data, []);
  // ... and in the hosted flow
  const url = um.getAuthorizationUrl({ provider: 'authkit', redirectUri: CB, clientId: env.clientId, invitationToken: fresh.token, loginHint: stranger.email });
  const r = await runAuthorize(url, (page) => kcLogin(page, stranger.email));
  assert.ok(r.landed?.searchParams.get('code'), `${r.html} ${r.navigations.join(' | ')}`);
  const hs = await um.authenticateWithCode({ clientId: env.clientId, code: r.landed.searchParams.get('code') });
  assert.equal(hs.user.id, stranger.id);
  assert.ok(hs.organizationId == null);
  assert.equal((await um.getInvitation(fresh.id)).state, 'pending');
  // a spent token on the authorize URL sends the browser back with an error, and no code
  const rd = await runAuthorize(um.getAuthorizationUrl({ provider: 'authkit', redirectUri: CB, clientId: env.clientId, invitationToken: mine.token }));
  assert.equal(rd.landed?.searchParams.get('error'), 'invitation_invalid');
  assert.equal(rd.landed.searchParams.get('code'), null);
  // N9 Phase Two's own acceptance paths are in no environment flow
  for (const realm of [...new Set([REALM_A, 'env-a', 'env-b', 'env-c', 'env-d'])]) {
    const actions = await kc('GET', `/admin/realms/${realm}/authentication/required-actions`);
    assert.ok(!actions.some((a) => /invitation/i.test(a.alias) && a.enabled), `${realm}: no invitation required action enabled`);
    for (const f of await kc('GET', `/admin/realms/${realm}/authentication/flows`)) {
      const ex = await kc('GET', `/admin/realms/${realm}/authentication/flows/${encodeURIComponent(f.alias)}/executions`);
      assert.ok(!ex.some((x) => /invitation/i.test(x.providerId ?? '')), `${realm}/${f.alias}: no invitation authenticator`);
    }
  }
  save();
});

test('S1–S4 deactivate and reactivate: status, sessions ended, not a member for sign-in, switch and listing; roles kept', async () => {
  const { w, um, env, save } = await S.setup('S1-S4');
  const a = await w.organizations.createOrganization({ name: `Status a ${tag()}` }), b = await w.organizations.createOrganization({ name: `Status b ${tag()}` });
  const u = await newUser(um);
  const ma = await um.createOrganizationMembership({ organizationId: a.id, userId: u.id, roleSlugs: ['admin', 'member'] });
  await um.createOrganizationMembership({ organizationId: b.id, userId: u.id });
  const sel = await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }), 403, 'organization_selection_required');
  const sa = await um.authenticateWithOrganizationSelection({ clientId: env.clientId, pendingAuthenticationToken: sel.rawData.pending_authentication_token, organizationId: a.id });
  const sel2 = await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }), 403, 'organization_selection_required');
  const sb = await um.authenticateWithOrganizationSelection({ clientId: env.clientId, pendingAuthenticationToken: sel2.rawData.pending_authentication_token, organizationId: b.id });
  await sleep(20);
  // S1
  const d = await um.deactivateOrganizationMembership(ma.id);
  assert.equal(d.status, 'inactive');
  assert.ok(+new Date(d.updatedAt) > +new Date(ma.updatedAt));
  assert.deepEqual(d.roles, [{ slug: 'admin' }, { slug: 'member' }]);
  assert.equal((await um.deactivateOrganizationMembership(ma.id)).status, 'inactive', 'idempotent');
  assert.equal((await um.getOrganizationMembership(ma.id)).status, 'inactive');
  const kcId = await kcUserId(REALM_A, u.email), p2 = (await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(a.name)}`))[0];
  assert.deepEqual((await kc('GET', `/realms/${REALM_A}/orgs/${p2.id}/members/${kcId}/attributes`))['workos.status'], ['inactive'], 'stored as the Phase Two member attribute');
  for (const organizationId of [a.id, undefined]) {
    const e = await fails(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: sa.refreshToken, organizationId }), 400, 'invalid_grant');
    assert.equal(e.rawData.error_description, 'Session has already ended.');
  }
  assert.ok((await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: sb.refreshToken })).accessToken, 'the session in the other organization goes on');
  // S2
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD });
  assert.equal(s.organizationId, b.id, 'one active membership left: no selection, and it is the active one');
  await fails(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s.refreshToken, organizationId: a.id }), 400, 'organization_membership_not_found');
  assert.deepEqual((await um.listUsers({ organizationId: a.id })).data, []);
  // S3
  assert.deepEqual((await um.listOrganizationMemberships({ userId: u.id })).data.map((m) => m.organizationId), [b.id], 'default: active only');
  assert.deepEqual((await um.listOrganizationMemberships({ userId: u.id, statuses: ['inactive'] })).data.map((m) => m.id), [ma.id]);
  assert.equal((await um.listOrganizationMemberships({ userId: u.id, statuses: ['active', 'inactive'] })).data.length, 2);
  assert.deepEqual((await um.listOrganizationMemberships({ organizationId: a.id, statuses: ['inactive'] })).data.map((m) => m.id), [ma.id]);
  // the role of an inactive membership can still be changed
  assert.equal((await um.updateOrganizationMembership(ma.id, { roleSlug: 'admin' })).status, 'inactive');
  // S4
  const r = await um.reactivateOrganizationMembership(ma.id);
  assert.equal(r.status, 'active');
  assert.deepEqual(r.roles, [{ slug: 'admin' }], 'roles kept');
  assert.equal((await um.reactivateOrganizationMembership(ma.id)).status, 'active', 'idempotent');
  await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }), 403, 'organization_selection_required');
  save();
});

test('S5 pending: an open invitation of an existing user shows as a pending membership that keeps its ID', async () => {
  const { w, um, save } = await S.setup('S5');
  const { o } = await orgAndInviter(w, um);
  const u = await newUser(um);
  const i = await um.sendInvitation({ email: u.email, organizationId: o.id, roleSlug: 'admin' });
  assert.deepEqual((await um.listOrganizationMemberships({ userId: u.id })).data, [], 'not in the default listing');
  const p = (await um.listOrganizationMemberships({ userId: u.id, statuses: ['active', 'inactive', 'pending'] })).data;
  assert.equal(p.length, 1);
  assert.equal(p[0].status, 'pending');
  assert.match(p[0].id, /^om_/);
  assert.deepEqual(p[0].role, { slug: 'admin' });
  assert.equal(p[0].organizationId, o.id);
  assert.equal(+new Date(p[0].createdAt), +new Date(i.createdAt));
  assert.equal((await um.getOrganizationMembership(p[0].id)).status, 'pending');
  assert.ok((await um.listOrganizationMemberships({ organizationId: o.id, statuses: ['pending'] })).data.some((m) => m.id === p[0].id));
  await um.acceptInvitation(i.id);
  const a = (await um.listOrganizationMemberships({ userId: u.id })).data;
  assert.equal(a[0].id, p[0].id);
  assert.equal(a[0].status, 'active');
  // an invitation to an address with no user has no pending membership here (NS-11; WorkOS has one: stated limit)
  await um.sendInvitation({ email: uniqueEmail('nouser'), organizationId: o.id });
  assert.equal((await um.listOrganizationMemberships({ organizationId: o.id, statuses: ['pending'] })).data.length, 0);
  save();
});

test('S-N1..N4 status negative cases', async () => {
  const { w, um, env, raw, save } = await S.setup('S-N');
  const a = await w.organizations.createOrganization({ name: `Status a ${tag()}` }), b = await w.organizations.createOrganization({ name: `Status b ${tag()}` }), c = await w.organizations.createOrganization({ name: `Status c ${tag()}` });
  const u = await newUser(um);
  const ma = await um.createOrganizationMembership({ organizationId: a.id, userId: u.id });
  await um.createOrganizationMembership({ organizationId: b.id, userId: u.id });
  await um.createOrganizationMembership({ organizationId: c.id, userId: u.id });
  await um.deactivateOrganizationMembership(ma.id);
  // N1 the inactive organization is not offered, and cannot be selected
  const sel = await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }), 403, 'organization_selection_required');
  assert.deepEqual(sel.rawData.organizations.map((o) => o.id).sort(), [b.id, c.id].sort());
  const e = await fails(() => um.authenticateWithOrganizationSelection({ clientId: env.clientId, pendingAuthenticationToken: sel.rawData.pending_authentication_token, organizationId: a.id }), 400, 'invalid_organization_id');
  assert.match(e.message, new RegExp(`does not belong to the organization '${a.id}'\\.$`));
  assert.ok((await um.authenticateWithOrganizationSelection({ clientId: env.clientId, pendingAuthenticationToken: sel.rawData.pending_authentication_token, organizationId: b.id })).accessToken, 'the refused selection left the pending token usable');
  // N2
  const bogus = await raw('GET', `/user_management/organization_memberships?user_id=${u.id}&statuses=bogus`);
  assert.equal(bogus.status, 422);
  assert.deepEqual(bogus.body, { message: 'Validation failed', errors: [{ field: 'statuses', code: 'each value in statuses must be one of the following values: active, inactive, pending' }] });
  // N3
  const v = await newUser(um);
  await um.sendInvitation({ email: v.email, organizationId: a.id });
  const pend = await fails(() => um.createOrganizationMembership({ organizationId: a.id, userId: v.id }), 400, 'cannot_reactivate_pending_organization_membership');
  assert.equal(pend.message, 'Pending organization memberships cannot be reactivated. The invite must be accepted instead.');
  // N4
  for (const fn of [() => um.deactivateOrganizationMembership('om_01XXXXXXXXXXXXXXXXXXXXXXXX'), () => um.reactivateOrganizationMembership('om_01XXXXXXXXXXXXXXXXXXXXXXXX')]) {
    const nf = await fails(fn, 404, 'entity_not_found');
    assert.match(nf.message, /^UserOrganizationMembership not found: '/);
  }
  save();
});
