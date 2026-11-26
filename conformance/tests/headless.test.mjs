// H1–H11 and the headless negative cases (decided-scope-plan §3.1), through unchanged @workos-inc/node 12.3.0.
import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import { authenticator } from 'otplib';
import { decodeJwt } from 'jose';
import { environment, uniqueEmail, rejects, PASSWORD, EVIDENCE, TARGET, closeEmulator } from '../lib/env.mjs';
import { Wire } from '../lib/wire.mjs';
import { verifyAccessToken, assertOauthError, assertCoded, errorsOf, sql, mailpitCode } from '../lib/checks.mjs';

after(closeEmulator);
const twerkos = TARGET === 'twerkos';
const ev = (name) => new URL(`headless/${name}.json`, EVIDENCE);

async function setup(name) {
  const wire = new Wire();
  const env = await environment('env-a', { wire });
  return { env, wire, w: env.workos, um: env.workos.userManagement, save: () => wire.save(ev(name)) };
}

async function orgUser(env, { orgs = 1, verified = true, role = 'member' } = {}) {
  const user = await env.fx.user({ email: uniqueEmail('h'), verified });
  const list = [];
  for (let i = 0; i < orgs; i++) {
    const o = await env.fx.org(`Org ${uniqueEmail('o').split('@')[0]}`);
    await env.fx.member(o, user, i === 0 ? role : 'member');
    list.push(o);
  }
  return { user, orgs: list };
}

async function enrolTotp(w, um, env, user) {
  const userId = await env.fx.userPublicId(w, user);
  const { authenticationFactor: f, authenticationChallenge: ch } = await w.multiFactorAuth.createUserAuthFactor({ userId, type: 'totp', totpIssuer: 'TwerkOS', totpUser: user.email });
  return { userId, factor: f, enrolChallenge: ch, code: () => authenticator.generate(f.totp.secret) };
}

test('H1 password sign-in: one org, verified, no MFA; session refreshes, switches and signs out like a hosted one', async () => {
  const { env, um, w, save } = await setup('H1');
  const { user, orgs } = await orgUser(env, { role: 'admin' });
  const r = await um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD });
  assert.ok(r.user?.id && r.accessToken && r.refreshToken);
  assert.equal(r.authenticationMethod, 'Password');
  const claims = await verifyAccessToken(env, r.accessToken);
  assert.equal(claims.sub, r.user.id);
  assert.equal(r.organizationId, await env.fx.orgPublicId(w, orgs[0], user));
  assert.equal(claims.org_id, r.organizationId);
  assert.equal(claims.role, 'admin');
  assert.ok(Array.isArray(claims.permissions));
  // refresh
  const r2 = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: r.refreshToken });
  const c2 = await verifyAccessToken(env, r2.accessToken);
  assert.equal(c2.sid, claims.sid);
  assert.notEqual(r2.refreshToken, r.refreshToken);
  // switch into a second organization joined after sign-in
  const o2 = await env.fx.org(`Org ${uniqueEmail('o2').split('@')[0]}`);
  await env.fx.member(o2, user, 'member');
  const o2id = await env.fx.orgPublicId(w, o2, user);
  const r3 = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: r2.refreshToken, organizationId: o2id });
  const c3 = await verifyAccessToken(env, r3.accessToken);
  assert.equal(c3.org_id, o2id);
  assert.equal(c3.role, 'member');
  assert.equal(c3.sid, claims.sid);
  // sign out (revoke) ends the session: refresh becomes invalid_grant
  await um.revokeSession({ sessionId: claims.sid });
  const err = await rejects(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: r3.refreshToken }));
  assertOauthError(err, 'invalid_grant');
  save();
});

test('H2 wrong password: invalid_credentials in the code/message shape, no tokens', async () => {
  const { env, um, save } = await setup('H2');
  const { user } = await orgUser(env);
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: 'wrong password 123' }));
  assertCoded(err, 'invalid_credentials', 400);
  assert.equal(typeof err.rawData.message, 'string');
  assert.equal(err.rawData.access_token, undefined);
  save();
});

test('H3 unverified email: email_verification_required, emailed code completes the sign-in, method Password', async () => {
  const { env, um, w, save } = await setup('H3');
  const { user } = await orgUser(env, { verified: false });
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  assertCoded(err, 'email_verification_required', 403);
  assert.equal(err.name, 'AuthenticationException');
  const pending = err.rawData.pending_authentication_token;
  assert.ok(pending);
  const ev1 = await um.getEmailVerification(err.rawData.email_verification_id);
  if (twerkos) {
    // mail leaves after the request commits, so poll for it
    let mailed; for (let i = 0; i < 40 && mailed !== ev1.code; i++) { mailed = await mailpitCode(user.email).catch(() => null); if (mailed !== ev1.code) await new Promise((r) => setTimeout(r, 250)); }
    assert.equal(mailed, ev1.code, 'the code was emailed');
  }
  const r = await um.authenticateWithEmailVerification({ clientId: env.clientId, pendingAuthenticationToken: pending, code: ev1.code });
  assert.equal(r.authenticationMethod, 'Password');
  assert.equal(r.user.emailVerified, true);
  await verifyAccessToken(env, r.accessToken);
  save();
});

test('H4 TOTP: mfa_challenge lists the factor; challenge + authenticateWithTotp completes', async () => {
  const { env, um, w, save } = await setup('H4');
  const { user } = await orgUser(env);
  const t = await enrolTotp(w, um, env, user);
  const v = await w.multiFactorAuth.verifyChallenge({ authenticationChallengeId: t.enrolChallenge.id, code: t.code() });
  assert.equal(v.valid, true);
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  assertCoded(err, 'mfa_challenge', 403);
  assert.deepEqual(err.rawData.authentication_factors.map((f) => f.id), [t.factor.id]);
  const ch = await w.multiFactorAuth.challengeFactor({ authenticationFactorId: t.factor.id });
  await new Promise((res) => setTimeout(res, 31_000)); // next TOTP window: the enrolment code is single-use
  const r = await um.authenticateWithTotp({ clientId: env.clientId, pendingAuthenticationToken: err.rawData.pending_authentication_token, authenticationChallengeId: ch.id, code: t.code() });
  await verifyAccessToken(env, r.accessToken);
  save();
});

test('H5 enrolment: factor listed and challenged only after its enrolment challenge is verified', async () => {
  const { env, um, w, save } = await setup('H5');
  const { user } = await orgUser(env);
  const t = await enrolTotp(w, um, env, user);
  assert.ok(t.factor.totp.secret, 'secret returned');
  assert.equal((await w.multiFactorAuth.listUserAuthFactors({ userId: t.userId })).data.length, 0, 'not listed before verification');
  const r0 = await um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD });
  assert.ok(r0.accessToken, 'not challenged before verification');
  const bad = await w.multiFactorAuth.verifyChallenge({ authenticationChallengeId: t.enrolChallenge.id, code: '000000' === t.code() ? '111111' : '000000' });
  assert.equal(bad.valid, false);
  assert.equal((await w.multiFactorAuth.listUserAuthFactors({ userId: t.userId })).data.length, 0);
  const ok = await w.multiFactorAuth.verifyChallenge({ authenticationChallengeId: t.enrolChallenge.id, code: t.code() });
  assert.equal(ok.valid, true);
  assert.deepEqual((await w.multiFactorAuth.listUserAuthFactors({ userId: t.userId })).data.map((f) => f.id), [t.factor.id]);
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  assertCoded(err, 'mfa_challenge', 403);
  save();
});

test('H6 several memberships: organization_selection_required, selection scopes the session with that role', async () => {
  const { env, um, w, save } = await setup('H6');
  const { user, orgs } = await orgUser(env, { orgs: 2, role: 'admin' });
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  assertCoded(err, 'organization_selection_required', 403);
  assert.equal(err.rawData.organizations.length, 2);
  const second = await env.fx.orgPublicId(w, orgs[1], user);
  const r = await um.authenticateWithOrganizationSelection({ clientId: env.clientId, pendingAuthenticationToken: err.rawData.pending_authentication_token, organizationId: second });
  const c = await verifyAccessToken(env, r.accessToken);
  assert.equal(r.organizationId, second);
  assert.equal(c.org_id, second);
  assert.equal(c.role, 'member');
  save();
});

test('H7 Magic Auth: existing user signs in; unknown email creates an unverified user; a second code retires the first', async () => {
  const { env, um, w, save } = await setup('H7');
  const { user } = await orgUser(env);
  const m1 = await um.createMagicAuth({ email: user.email });
  const r = await um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: m1.code });
  assert.equal(r.authenticationMethod, 'MagicAuth');
  await verifyAccessToken(env, r.accessToken);
  const fresh = uniqueEmail('magic');
  const m2 = await um.createMagicAuth({ email: fresh });
  const created = await um.getUser(m2.userId);
  assert.equal(created.emailVerified, false);
  const m3 = await um.createMagicAuth({ email: fresh });
  const errOld = await rejects(() => um.authenticateWithMagicAuth({ clientId: env.clientId, email: fresh, code: m2.code === m3.code ? '000001' : m2.code }));
  assertCoded(errOld, 'invalid_one_time_code', 400);
  const r2 = await um.authenticateWithMagicAuth({ clientId: env.clientId, email: fresh, code: m3.code });
  assert.equal(r2.user.emailVerified, true);
  save();
});

test('H8 password reset: new password works, old fails, every session ends, email verified', async () => {
  const { env, um, save } = await setup('H8');
  const { user } = await orgUser(env, { verified: false });
  const m = await um.createMagicAuth({ email: user.email }); // a session to be ended (Magic Auth verifies the email)
  const s1 = await um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: m.code });
  const reset = await um.createPasswordReset({ email: user.email });
  assert.ok(reset.passwordResetToken);
  const NEW = 'a different strong passphrase';
  const res = await um.resetPassword({ token: reset.passwordResetToken, newPassword: NEW });
  assert.equal(res.user.emailVerified, true);
  const errOld = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  assertCoded(errOld, 'invalid_credentials', 400);
  const ok = await um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: NEW });
  assert.ok(ok.accessToken);
  const errSess = await rejects(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s1.refreshToken }));
  assertOauthError(errSess, 'invalid_grant');
  save();
});

test('H9 createUser: can sign in; weak password -> password_strength_error with errors; duplicate refused', async () => {
  const { env, um, save } = await setup('H9');
  const email = uniqueEmail('created');
  const u = await um.createUser({ email, password: PASSWORD, emailVerified: true });
  assert.equal(u.email, email);
  const r = await um.authenticateWithPassword({ clientId: env.clientId, email, password: PASSWORD });
  assert.ok(r.accessToken);
  const weak = await rejects(() => um.createUser({ email: uniqueEmail('weak'), password: 'short' }));
  assertCoded(weak, 'password_strength_error', 400);
  assert.equal(weak.name, 'BadRequestException');
  assert.ok(Array.isArray(errorsOf(weak)) && errorsOf(weak).length > 0);
  // shapes as captured from real WorkOS (captures/workos-real/authenticated/create-user-errors.json)
  const short = errorsOf(weak).find((e) => e.code === 'password_too_short');
  assert.ok(short, 'password_too_short reported');
  assert.equal(typeof short.minimum_length, 'number');
  assert.match(short.message, /^The provided password does not meet the minimum length requirements/);
  const dup = await rejects(() => um.createUser({ email, password: PASSWORD }));
  assertCoded(dup, 'user_creation_error', 400);
  assert.equal(errorsOf(dup)?.[0]?.code, 'email_not_available');
  save();
});

test('H10 SSO-required organization: password sign-in returns sso_required with connection IDs, no tokens', { skip: !twerkos && 'needs an SSO-required organization with a connection, which the emulator only takes from a seed file' }, async () => {
  const { env, um, w, save } = await setup('H10');
  // Globex (env-a) requires SSO and owns the globex-oidc connection; its verified domain is globex.test.
  const user = await env.fx.user({ email: uniqueEmail('pw', 'globex.test') });
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  assert.equal(err.rawData.error, 'sso_required');
  // status and body as captured from real WorkOS (captures/workos-real/authenticated/*: password grant, SSO-covered email)
  assert.equal(err.status, 400);
  assert.equal(err.rawData.error_description, 'User must authenticate using one of the matching connections.');
  assert.equal(err.rawData.email, user.email);
  assert.ok(Array.isArray(err.rawData.connection_ids) && err.rawData.connection_ids.length === 1);
  assert.equal(err.rawData.access_token, undefined);
  const conn = await w.sso.getConnection(err.rawData.connection_ids[0]);
  assert.equal(conn.name, 'Globex SSO');
  save();
});

test('H11 pending token works only on its own grant; misuse leaves it usable', async () => {
  const { env, um, w, save } = await setup('H11');
  const { user, orgs } = await orgUser(env, { orgs: 2 });
  const t = await enrolTotp(w, um, env, user);
  await w.multiFactorAuth.verifyChallenge({ authenticationChallengeId: t.enrolChallenge.id, code: t.code() });
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  assertCoded(err, 'mfa_challenge', 403);
  const pending = err.rawData.pending_authentication_token;
  // step-up skipped: MFA token on the organization-selection grant
  const org = await env.fx.orgPublicId(w, orgs[0], user);
  const skip = await rejects(() => um.authenticateWithOrganizationSelection({ clientId: env.clientId, pendingAuthenticationToken: pending, organizationId: org }));
  assert.equal(skip.status, 400);
  assert.equal(skip.rawData.message, 'The pending_authentication_token is not valid for this request.');
  assert.equal(skip.rawData.code, undefined);
  const wrongGrant = await rejects(() => um.authenticateWithEmailVerification({ clientId: env.clientId, pendingAuthenticationToken: pending, code: '123456' }));
  assert.equal(wrongGrant.status, 400);
  // still usable for the right grant
  const ch = await w.multiFactorAuth.challengeFactor({ authenticationFactorId: t.factor.id });
  await new Promise((res) => setTimeout(res, 31_000));
  const sel = await rejects(() => um.authenticateWithTotp({ clientId: env.clientId, pendingAuthenticationToken: pending, authenticationChallengeId: ch.id, code: t.code() }));
  assertCoded(sel, 'organization_selection_required', 403);
  save();
});

// ------------------------------------------------------------------ negative cases

test('N-H pending token with another client ID or another environment\'s API key is refused and not advanced', { skip: !twerkos && 'needs two environments' }, async () => {
  const { env, um, save, wire } = await setup('N-H-pending-cross');
  const { user } = await orgUser(env, { verified: false });
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  const pending = err.rawData.pending_authentication_token;
  const code = (await um.getEmailVerification(err.rawData.email_verification_id)).code;
  const envB = await environment('env-b', { wire });
  const e1 = await rejects(() => um.authenticateWithEmailVerification({ clientId: envB.clientId, pendingAuthenticationToken: pending, code }));
  assertOauthError(e1, 'invalid_client');
  const crossKey = await environment('env-a', { wire, apiKey: envB.apiKey });
  const e2 = await rejects(() => crossKey.workos.userManagement.authenticateWithEmailVerification({ clientId: env.clientId, pendingAuthenticationToken: pending, code }));
  assertOauthError(e2, 'invalid_client');
  const e3 = await rejects(() => envB.workos.userManagement.authenticateWithEmailVerification({ clientId: envB.clientId, pendingAuthenticationToken: pending, code }));
  assert.equal(e3.status, 400, 'env-b does not know env-a\'s pending token');
  const ok = await um.authenticateWithEmailVerification({ clientId: env.clientId, pendingAuthenticationToken: pending, code });
  assert.ok(ok.accessToken, 'not advanced by the refused attempts');
  save();
});

test('N-H one-time code reused after success: one_time_code_previously_used', async () => {
  const { env, um, save } = await setup('N-H-code-reuse');
  const { user } = await orgUser(env);
  const m = await um.createMagicAuth({ email: user.email });
  await um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: m.code });
  const err = await rejects(() => um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: m.code }));
  assertCoded(err, 'one_time_code_previously_used', 400);
  save();
});

test('N-H three wrong codes then the right one: too_many_attempts until a new code; expired code: one_time_code_expired', async () => {
  const { env, um, save } = await setup('N-H-code-attempts');
  const { user } = await orgUser(env);
  const m = await um.createMagicAuth({ email: user.email });
  const wrong = m.code === '999999' ? '999998' : '999999';
  for (let i = 0; i < 3; i++) assertCoded(await rejects(() => um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: wrong })), 'invalid_one_time_code', 400);
  assertCoded(await rejects(() => um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: m.code })), 'one_time_code_too_many_attempts', 400);
  const m2 = await um.createMagicAuth({ email: user.email });
  if (twerkos) {
    sql(`update wos_one_time_code set expires_at = 0 where id = '${m2.id}'`); // simulate the 10-minute lifetime passing
    assertCoded(await rejects(() => um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: m2.code })), 'one_time_code_expired', 400);
    const m3 = await um.createMagicAuth({ email: user.email });
    assert.ok((await um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: m3.code })).accessToken);
  } else {
    assert.ok((await um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: m2.code })).accessToken);
  }
  save();
});

test('N-H TOTP with a challenge of another user: user_mismatch, no session', async () => {
  const { env, um, w, save } = await setup('N-H-user-mismatch');
  const a = await orgUser(env); const b = await orgUser(env);
  const ta = await enrolTotp(w, um, env, a.user); await w.multiFactorAuth.verifyChallenge({ authenticationChallengeId: ta.enrolChallenge.id, code: ta.code() });
  const tb = await enrolTotp(w, um, env, b.user); await w.multiFactorAuth.verifyChallenge({ authenticationChallengeId: tb.enrolChallenge.id, code: tb.code() });
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: a.user.email, password: PASSWORD }));
  const chB = await w.multiFactorAuth.challengeFactor({ authenticationFactorId: tb.factor.id });
  const mm = await rejects(() => um.authenticateWithTotp({ clientId: env.clientId, pendingAuthenticationToken: err.rawData.pending_authentication_token, authenticationChallengeId: chB.id, code: tb.code() }));
  assertCoded(mm, 'user_mismatch', 400);
  save();
});

test('N-H password, Magic Auth and TOTP grants without the API key are refused', async () => {
  const wire = new Wire();
  const env = await environment('env-a', { wire });
  const { WorkOS } = await import('@workos-inc/node');
  const u = new URL(env.origin);
  const pub = new WorkOS({ clientId: env.clientId, apiHostname: u.hostname, port: +(u.port || 443), https: u.protocol === 'https:', fetchFn: wire.fetchFn });
  const body = (grant, extra) => ({ grant_type: grant, client_id: env.clientId, ...extra });
  for (const [g, x] of [['password', { email: 'a@b.test', password: 'x' }], ['urn:workos:oauth:grant-type:magic-auth:code', { email: 'a@b.test', code: '123456' }], ['urn:workos:oauth:grant-type:mfa-totp', { pending_authentication_token: 'p', authentication_challenge_id: 'c', code: '1' }]]) {
    const r = await wire.fetchFn(`${env.origin}/user_management/authenticate`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body(g, x)) });
    assert.equal(r.status, 400, g);
    assert.equal((await r.json()).error, 'invalid_client', g);
  }
  assert.ok(pub);
  wire.save(ev('N-H-no-api-key'));
});

test('N-H repeated wrong passwords: Keycloak brute-force lock applies even to the right password', { skip: !twerkos && 'Keycloak behaviour' }, async () => {
  const { env, um, save } = await setup('N-H-brute-force');
  const { user } = await orgUser(env);
  for (let i = 0; i < 5; i++) await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: `wrong-${i}-password`, ipAddress: '203.0.113.7' }));
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD, ipAddress: '203.0.113.7' }));
  assertCoded(err, 'invalid_credentials', 400);
  save();
});

test('N-H organization-selection naming a non-member organization: organization_membership_not_found, no session', async () => {
  const { env, um, w, save } = await setup('N-H-orgsel-nonmember');
  const { user } = await orgUser(env, { orgs: 2 });
  const other = await orgUser(env);
  const err = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  const foreign = await env.fx.orgPublicId(w, other.orgs[0], other.user);
  const e = await rejects(() => um.authenticateWithOrganizationSelection({ clientId: env.clientId, pendingAuthenticationToken: err.rawData.pending_authentication_token, organizationId: foreign }));
  assert.equal(e.rawData.error ?? e.rawData.code, 'organization_membership_not_found');
  save();
});

test('N-H disabled user: no tokens and the same answer for right and wrong passwords', { skip: !twerkos && 'disabling a user is not in the WorkOS API' }, async () => {
  const { env, um, save } = await setup('N-H-disabled');
  const { user } = await orgUser(env);
  await env.fx.disable(user);
  const right = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD }));
  const wrong = await rejects(() => um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: 'not the password' }));
  assert.deepEqual(right.rawData, wrong.rawData);
  assertCoded(right, 'invalid_credentials', 400);
  const m = await rejects(() => um.authenticateWithMagicAuth({ clientId: env.clientId, email: user.email, code: '123456' }));
  assert.ok(m.status >= 400 && !m.rawData.access_token);
  save();
});

test('N-H Magic Auth code for one email used with another: refused', async () => {
  const { env, um, save } = await setup('N-H-magic-other-email');
  const a = await orgUser(env); const b = await orgUser(env);
  const m = await um.createMagicAuth({ email: a.user.email });
  await um.createMagicAuth({ email: b.user.email });
  const err = await rejects(() => um.authenticateWithMagicAuth({ clientId: env.clientId, email: b.user.email, code: m.code }));
  assert.ok(err.status === 400 && !err.rawData.access_token);
  save();
});

test('N-H password reset token reused, or used after 15 minutes: refused', async () => {
  const { env, um, save } = await setup('N-H-reset-token');
  const { user } = await orgUser(env);
  const r = await um.createPasswordReset({ email: user.email });
  await um.resetPassword({ token: r.passwordResetToken, newPassword: 'first new strong passphrase' });
  const again = await rejects(() => um.resetPassword({ token: r.passwordResetToken, newPassword: 'second new strong passphrase' }));
  assert.ok(again.status >= 400);
  if (twerkos) {
    const r2 = await um.createPasswordReset({ email: user.email });
    sql(`update wos_password_reset set expires_at = 0 where id = '${r2.id}'`);
    const late = await rejects(() => um.resetPassword({ token: r2.passwordResetToken, newPassword: 'third new strong passphrase' }));
    assertCoded(late, 'password_reset_error', 400);
  }
  save();
});

test('N-H a member removed from the session\'s organization: naming it fails, otherwise the organization is dropped', async () => {
  const { env, um, w, save } = await setup('N-H-removed-member');
  const { user, orgs } = await orgUser(env, { role: 'admin' });
  const r = await um.authenticateWithPassword({ clientId: env.clientId, email: user.email, password: PASSWORD });
  const orgId = r.organizationId;
  await env.fx.removeMember(orgs[0], user);
  // authkit-nextjs names the current org_id on every refresh: refused, token not rotated
  const e = await rejects(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: r.refreshToken, organizationId: orgId }));
  assertOauthError(e, 'organization_membership_not_found', 400);
  // a refresh naming no organization continues without the stale one
  const r2 = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: r.refreshToken });
  const c = await verifyAccessToken(env, r2.accessToken);
  assert.equal(c.org_id, undefined);
  assert.equal(c.role, undefined);
  save();
});
