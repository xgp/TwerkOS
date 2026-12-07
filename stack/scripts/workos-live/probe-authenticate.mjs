// Live probe: POST /user_management/authenticate (password grant) answers, for the WorkOS password
// fallback (plan Phase 4): which codes mean "the password was right".
//   node stack/scripts/workos-live/probe-authenticate.mjs
import { requireKey, CLIENT_ID, get, post, del, capture, tag } from './lib.mjs';

requireKey();
if (!CLIENT_ID) { console.log('WORKOS_CLIENT_ID is not set: skipping'); process.exit(0); }
const t = tag();
const PW = `Mig-${t}-Passw0rd!x`;
const rec = {};
const users = [];
const orgs = [];
// the client secret is the key; lib.call redacts it from captures
import { KEY } from './lib.mjs';
const authReal = (email, password, extra = {}) =>
  post('/user_management/authenticate', { client_id: CLIENT_ID, client_secret: KEY, grant_type: 'password', email, password, ...extra }, { auth: false });
const trim = (r) => ({ status: r.status, body: r.body && typeof r.body === 'object' ? Object.fromEntries(Object.entries(r.body).filter(([k]) => !['access_token', 'refresh_token', 'user'].includes(k)).concat(r.body.user ? [['user', { id: r.body.user.id }]] : [])) : r.body });
try {
  const mk = async (email, verified = true) => {
    const r = await post('/user_management/users', { email, password: PW, email_verified: verified });
    if (r.body?.id) users.push(r.body.id);
    return r;
  };
  const u1 = await mk(`mig-auth-${t}@example.net`);
  rec.create_user_with_password = { status: u1.status };
  rec.correct_password_no_org = trim(await authReal(`mig-auth-${t}@example.net`, PW));
  rec.wrong_password = trim(await authReal(`mig-auth-${t}@example.net`, PW + 'x'));
  rec.unknown_email = trim(await authReal(`mig-nobody-${t}@example.net`, PW));
  rec.wrong_client_secret = trim(await post('/user_management/authenticate', { client_id: CLIENT_ID, client_secret: 'sk_test_wrongwrongwrongwrong', grant_type: 'password', email: `mig-auth-${t}@example.net`, password: PW }, { auth: false }));
  rec.no_client_secret_bearer_instead = trim(await post('/user_management/authenticate', { client_id: CLIENT_ID, grant_type: 'password', email: `mig-auth-${t}@example.net`, password: PW }));

  await mk(`mig-unv-${t}@example.net`, false);
  rec.unverified_email = trim(await authReal(`mig-unv-${t}@example.net`, PW));
  rec.unverified_email_wrong_password = trim(await authReal(`mig-unv-${t}@example.net`, PW + 'x'));

  // two organizations
  const u2 = await mk(`mig-two-${t}@example.net`);
  for (const n of [1, 2]) {
    const o = await post('/organizations', { name: `Mig auth ${t} ${n}` });
    orgs.push(o.body.id);
    await post('/user_management/organization_memberships', { user_id: u2.body.id, organization_id: o.body.id });
  }
  rec.two_organizations = trim(await authReal(`mig-two-${t}@example.net`, PW));
  rec.two_organizations_wrong_password = trim(await authReal(`mig-two-${t}@example.net`, PW + 'x'));

  // TOTP factor
  const u3 = await mk(`mig-mfa-${t}@example.net`);
  const f = await post(`/user_management/users/${u3.body.id}/auth_factors`, { type: 'totp', totp_issuer: 'Mig', totp_user: `mig-mfa-${t}@example.net` });
  rec.enroll_totp = { status: f.status, verified_note: 'factor enrolled through the API, not verified with a code' };
  rec.totp_enrolled_unverified = trim(await authReal(`mig-mfa-${t}@example.net`, PW));
  rec.totp_wrong_password = trim(await authReal(`mig-mfa-${t}@example.net`, PW + 'x'));

  // a user whose password was never set
  await post('/user_management/users', { email: `mig-nopw-${t}@example.net`, email_verified: true }).then((r) => r.body?.id && users.push(r.body.id));
  rec.no_password_set = trim(await authReal(`mig-nopw-${t}@example.net`, PW));
} finally {
  for (const id of users) await del('/user_management/users/' + id);
  for (const id of orgs) await del('/organizations/' + id);
}
capture('authenticate', rec);
for (const [k, v] of Object.entries(rec)) console.log(k, JSON.stringify(v).slice(0, 300));
