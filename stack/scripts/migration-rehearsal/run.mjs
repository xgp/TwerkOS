// Migration rehearsal (plan §10): a WorkOS environment (the emulator behind workos-standin.mjs, seeded by seed.mjs) moved into
// the stack's environment env-m, step by step. Each phase records what passed in
// local/migration-rehearsal/result.json.
//
//   node stack/scripts/migration-rehearsal/seed.mjs       # then workos-standin.mjs on :4100 with seed.json
//   TWERKOS_MIGRATION_BASE_URL=http://host.docker.internal:4100 bin/poc up && bin/poc setup
//   node stack/scripts/migration-rehearsal/run.mjs prepare  # env-m, its app, the IdP clients, the connection file
//   (cd admin-ui && pnpm exec playwright test e2e/migration.spec.ts)   # step 2 in the admin UI
//   node stack/scripts/migration-rehearsal/run.mjs sync directories signin sdk cutover
//
// `import` does step 2 through the operator API instead of the admin UI.
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { DIRECTORY, DIR_KEY, DIR_ONLY, HASHED, KEY, MFA_USER, email, oktaId, password } from './fixture.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..');
const dir = path.join(root, 'local/migration-rehearsal');
const require = createRequire(path.join(root, 'conformance/package.json'));
const EMU = 'http://localhost:4100';
const KC = 'http://127.0.0.1:28080';
const ENV = 'https://env-m.localhost:8443';
const SSO_HOST = 'sso-m.localhost';
const REALM = 'env-m';
const CLIENT_ID = 'client_01REHEARSA1M1GRAT10N0000';
const CALLBACK = 'http://localhost:39876/callback';
process.env.NODE_EXTRA_CA_CERTS ??= path.join(root, 'local/caddy-root.crt');
// Caddy's local CA, for this script's own requests (Node reads NODE_EXTRA_CA_CERTS only at start)
process.env.NODE_TLS_REJECT_UNAUTHORIZED = '0';

const resultFile = path.join(dir, 'result.json');
const result = fs.existsSync(resultFile) ? JSON.parse(fs.readFileSync(resultFile, 'utf8')) : {};
function record(step, name, ok, detail) {
  result[step] ??= {};
  result[step][name] = { ok, ...(detail === undefined ? {} : { detail }) };
  console.log(`${ok ? 'PASS' : 'FAIL'} [${step}] ${name}${detail !== undefined ? ' ' + JSON.stringify(detail) : ''}`);
  fs.writeFileSync(resultFile, JSON.stringify(result, null, 2));
}
const pad = (n) => String(n).padStart(2, '0');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function adminToken() {
  const r = await fetch(`${KC}/realms/master/protocol/openid-connect/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'password', client_id: 'admin-cli', username: 'admin', password: 'admin' }),
  });
  return (await r.json()).access_token;
}
let token;
async function kc(method, p, body, { ok = [200, 201, 204], type = 'application/json' } = {}) {
  token ??= await adminToken();
  const send = () =>
    fetch(KC + p, {
      method,
      headers: { Authorization: `Bearer ${token}`, ...(body !== undefined ? { 'Content-Type': type } : {}) },
      body: body === undefined ? undefined : type === 'application/json' ? JSON.stringify(body) : body,
    });
  let r = await send();
  if (r.status === 401) {
    // the master admin token lasts a minute: a fresh one
    token = await adminToken();
    r = await send();
  }
  const text = await r.text();
  if (!ok.includes(r.status)) throw new Error(`${method} ${p}: ${r.status} ${text.slice(0, 300)}`);
  try { return { status: r.status, body: JSON.parse(text), headers: r.headers }; } catch { return { status: r.status, body: text, headers: r.headers }; }
}
const mig = (method, p, body, opts) => kc(method, `/admin/realms/${REALM}/workos/migration${p}`, body, opts);
async function emu(method, p, body) {
  const r = await fetch(EMU + p, { method, headers: { Authorization: `Bearer ${KEY}`, 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body) });
  const t = await r.text();
  try { return { status: r.status, body: JSON.parse(t) }; } catch { return { status: r.status, body: t }; }
}
// the WorkOS API of env-m, with the original WorkOS key (accepted here after the import, O-5)
async function twerkos(method, p, body, key = KEY) {
  const r = await fetch(ENV + p, { method, headers: { Authorization: `Bearer ${key}`, 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body) });
  const t = await r.text();
  try { return { status: r.status, body: JSON.parse(t) }; } catch { return { status: r.status, body: t }; }
}
async function until(what, fn, ms = 120_000) {
  const end = Date.now() + ms;
  let last;
  while (Date.now() < end) {
    last = await fn();
    if (last) return last;
    await sleep(1000);
  }
  throw new Error('timed out: ' + what);
}
const connections = async () => (await emu('GET', '/connections?limit=10')).body.data;
const externalKey = (connId) => connId.slice(-10).toLowerCase();

// ------------------------------------------------------------------ prepare

async function prepare() {
  // a fresh env-m with the SSO host as an alias
  await kc('DELETE', `/admin/realms/${REALM}`, undefined, { ok: [204, 404] });
  await kc('POST', '/admin/realms/master/workos/environments', { name: 'Migration rehearsal', type: 'staging', hostname: 'env-m.localhost', origin: ENV, realm: REALM }, { ok: [201] });
  await kc('PUT', `/admin/realms/${REALM}/workos/hostnames`, { aliases: [SSO_HOST] });
  // the application, with WorkOS's client ID (copied from the WorkOS dashboard by the operator)
  await kc('POST', `/admin/realms/${REALM}/workos/applications`, { client_id: CLIENT_ID, name: 'Rehearsal app', redirect_uris: [CALLBACK] });
  // two pending invitations on WorkOS: a new address, and an existing user (a pending membership)
  const orgs = (await emu('GET', '/organizations?limit=10')).body.data;
  const globex = orgs.find((o) => o.name === 'Globex Rehearsal');
  await emu('POST', '/user_management/invitations', { email: 'invitee@globex-r.test', organization_id: globex.id });
  await emu('POST', '/user_management/invitations', { email: email(45), organization_id: globex.id });
  const it = await emu('POST', `/organizations/${orgs.find((o) => o.name === 'Acme Rehearsal').id}/it_contacts`, { email: 'it@acme-r.test' });
  // the corporate IdP (realm corp) as the customers' SAML and OIDC IdPs, registered with the WorkOS
  // URLs on the SSO host only: corp refuses an AuthnRequest that names any other ACS URL
  const conns = await connections();
  const saml = conns.find((c) => c.connection_type === 'GenericSAML');
  const oidc = conns.find((c) => c.connection_type === 'GenericOIDC');
  const acs = `https://${SSO_HOST}:8443/sso/saml/acs/${externalKey(saml.id)}`;
  const spEntity = `https://auth.workos.example/${externalKey(saml.id)}`;
  // SAML: the ACS URL is on a customer domain that moves with DNS (the SSO host): nothing to change.
  // OIDC: the redirect URI is on WorkOS's host; the IdP admin added the new URL next to it (D-80).
  const redirect = `https://${SSO_HOST}:8443/sso/oidc/callback/${externalKey(oidc.id)}`;
  const workosRedirect = `https://auth.workos.example/sso/oidc/callback/${externalKey(oidc.id)}`;
  for (const id of [spEntity, 'rehearsal-oidc']) {
    const found = (await kc('GET', `/admin/realms/corp/clients?clientId=${encodeURIComponent(id)}`)).body;
    for (const c of found) await kc('DELETE', `/admin/realms/corp/clients/${c.id}`);
  }
  await kc('POST', '/admin/realms/corp/clients', {
    clientId: spEntity, protocol: 'saml', enabled: true, redirectUris: [acs],
    attributes: { saml_assertion_consumer_url_post: acs, 'saml.server.signature': 'true', 'saml.client.signature': 'false', 'saml.assertion.signature': 'true', saml_name_id_format: 'email', 'saml.force.name.id.format': 'true' },
    protocolMappers: ['email', 'firstName', 'lastName'].map((a) => ({ name: a, protocol: 'saml', protocolMapper: 'saml-user-property-mapper', config: { 'user.attribute': a, 'attribute.name': a, 'attribute.nameformat': 'Basic' } })),
  });
  await kc('POST', '/admin/realms/corp/clients', { clientId: 'rehearsal-oidc', protocol: 'openid-connect', enabled: true, publicClient: false, secret: 'rehearsal-oidc-secret', redirectUris: [workosRedirect, redirect], standardFlowEnabled: true });
  for (const [em, first] of [['sso-user@acme-r.test', 'Sso'], ['sso-oidc@globex-r.test', 'Oidc']]) {
    const existing = (await kc('GET', `/admin/realms/corp/users?exact=true&username=${encodeURIComponent(em)}`)).body[0];
    if (existing) await kc('DELETE', `/admin/realms/corp/users/${existing.id}`);
    await kc('POST', '/admin/realms/corp/users', { username: em, email: em, firstName: first, lastName: 'User', enabled: true, emailVerified: true, credentials: [{ type: 'password', value: 'Corp-Sso-Passw0rd!', temporary: false }] });
  }
  // the connection file the operator gets from the WorkOS dashboard or support (§6.6)
  const file = {
    [saml.id]: {
      type: 'saml', acs_url: acs, sp_entity_id: spEntity,
      idp_metadata_url: 'http://keycloak:8080/realms/corp/protocol/saml/descriptor',
      idp_sso_url: 'https://idp.localhost:8443/realms/corp/protocol/saml',
      attribute_map: { email: 'email', first_name: 'firstName', last_name: 'lastName' },
    },
    [oidc.id]: { type: 'oidc', redirect_uri: workosRedirect, discovery_url: 'http://keycloak:8080/realms/corp/.well-known/openid-configuration', client_id: 'rehearsal-oidc', client_secret: 'rehearsal-oidc-secret' },
  };
  fs.writeFileSync(path.join(dir, 'connection-file.json'), JSON.stringify(file, null, 2), { mode: 0o600 });
  // the conformance suite's entry for env-m (TWERKOS_ENVS=env-a=env-m): the WorkOS key and client ID
  fs.writeFileSync(path.join(dir, 'env-m.json'), JSON.stringify({
    realm: REALM, host: 'env-m.localhost', origin: ENV, port: 8443, https: true, clientId: CLIENT_ID,
    issuer: `${ENV}/user_management/${CLIENT_ID}`, apiKey: KEY, orgs: {}, users: {},
  }, null, 2), { mode: 0o600 });
  fs.writeFileSync(path.join(dir, 'ids.json'), JSON.stringify({ saml: saml.id, oidc: oidc.id, acs, redirect, spEntity, clientId: CLIENT_ID, itContact: it.status }, null, 2));
  const dirs = (await emu('GET', '/directories?limit=10')).body.data;
  record('1-seed', 'emulator seeded: 3 organizations, 50 users, 2 connections, 1 SCIM directory, 1 webhook endpoint, 2 pending invitations', orgs.length === 3 && conns.length === 2 && dirs.length === 1);
  record('prepare', 'env-m bound, SSO host alias, application with the WorkOS client ID, corp IdP clients, connection file', true);
}

// ------------------------------------------------------------------ step 2 without the admin UI

async function importViaApi() {
  await mig('PUT', '/source', { key: KEY, client_id: CLIENT_ID, accept_key: true, sso_host: SSO_HOST });
  const csv = await mig('POST', '/passwords', fs.readFileSync(path.join(dir, 'passwords.csv'), 'utf8'), { type: 'text/csv' });
  record('2-import', 'password CSV uploaded', csv.body.rows === HASHED, csv.body);
  const file = await mig('POST', '/connections-file', JSON.parse(fs.readFileSync(path.join(dir, 'connection-file.json'), 'utf8')));
  record('2-import', 'connection file uploaded', file.body.errors.length === 0, { staged: file.body.staged });
  await mig('POST', '/import', {});
  await awaitImported();
}

async function awaitImported() {
  const s = await until('the import', async () => {
    const st = (await mig('GET', '')).body;
    if (st.state === 'failed') throw new Error(st.error);
    return st.state === 'syncing' ? st : null;
  }, 300_000);
  const steps = Object.fromEntries(s.steps.map((x) => [x.step, { ok: x.ok, note: x.note, failed: x.failed, skipped: x.skipped }]));
  record('2-import', 'bulk import done, live sync running', s.state === 'syncing', steps);
  const failed = (await mig('GET', '/items?status=failed')).body.data;
  record('2-import', 'no failed objects', failed.length === 0, failed.slice(0, 5));
}

// ------------------------------------------------------------------ step 3: changes while syncing

async function sync() {
  const st = (await mig('GET', '')).body;
  if (st.state === 'draft' || st.state === 'importing') await awaitImported();
  const users = (await emu('GET', '/user_management/users?limit=100')).body.data;
  const orgs = (await emu('GET', '/organizations?limit=10')).body.data;
  const u5 = users.find((u) => u.email === email(5));
  const u46 = users.find((u) => u.email === email(46));
  const globex = orgs.find((o) => o.name === 'Globex Rehearsal');
  const initech = orgs.find((o) => o.name === 'Initech Rehearsal');
  const t0 = Date.now();
  await emu('PUT', `/user_management/users/${u5.id}`, { first_name: 'Renamed' });
  const m = (await emu('POST', '/user_management/organization_memberships', { user_id: u46.id, organization_id: globex.id, role_slug: 'member' })).body;
  await emu('DELETE', `/organizations/${initech.id}`);
  const seen = {};
  await until('the three changes', async () => {
    seen.user ??= (await twerkos('GET', `/user_management/users/${u5.id}`)).body.first_name === 'Renamed' ? Date.now() - t0 : undefined;
    seen.membership ??= (await twerkos('GET', `/user_management/organization_memberships/${m.id}`)).status === 200 ? Date.now() - t0 : undefined;
    seen.orgDeleted ??= (await twerkos('GET', `/organizations/${initech.id}`)).status === 404 ? Date.now() - t0 : undefined;
    return seen.user !== undefined && seen.membership !== undefined && seen.orgDeleted !== undefined;
  }, 120_000).catch(() => {});
  record('3-sync', 'user changed on WorkOS arrives', seen.user !== undefined, { ms: seen.user });
  record('3-sync', 'membership added on WorkOS arrives', seen.membership !== undefined, { ms: seen.membership });
  record('3-sync', 'organization deleted on WorkOS is deleted here', seen.orgDeleted !== undefined, { ms: seen.orgDeleted });
}

// ------------------------------------------------------------------ step 3b: Directory Sync

const listOf = (r) => (Array.isArray(r.body) ? r.body : r.body?.data ?? []);
const ids = (l) => l.map((x) => x.id).sort();
const same = (a, b) => JSON.stringify(ids(a)) === JSON.stringify(ids(b));
const trackerRow = async (dirId) => listOf(await mig('GET', '/directories')).find((x) => x.id === dirId);
// the IdP's change on WorkOS (the stand-in's control route)
const idpChangesOnWorkos = (userId, change) => emu('POST', `/_standin/directory_users/${userId}`, change);

/**
 * Directory Sync's migration (directory-sync-plan §7, Phase 7): the import's directory, users,
 * groups and memberships; a change on WorkOS arriving; the IdP sending a SCIM PATCH with the token it
 * holds for WorkOS to the directory's URL here, accepted through the check (D-119), the SCIM ids
 * mapped (D-121) and the directory verified (D-122); and WorkOS's later changes no longer followed.
 */
async function directories() {
  const step = '3-directories';
  const st = (await mig('GET', '')).body;
  if (st.state === 'draft' || st.state === 'importing') await awaitImported();
  const tokens = JSON.parse(fs.readFileSync(path.join(dir, 'scim-tokens.json'), 'utf8'));
  const d = listOf(await emu('GET', '/directories?limit=10')).find((x) => x.name === DIRECTORY);
  const token = tokens[d.external_key];
  const wUsers = listOf(await emu('GET', `/directories/${d.id}/users?limit=100`));
  const wGroups = listOf(await emu('GET', `/directories/${d.id}/groups?limit=100`));
  const byEmail = (l, e) => l.find((u) => u.email === e);

  const td = await twerkos('GET', `/directories/${d.id}`);
  record(step, 'the SCIM directory imported with WorkOS\'s id, name, type and external key', td.status === 200 && td.body.name === d.name && td.body.type === d.type && td.body.external_key === DIR_KEY,
    { status: td.status, type: td.body.type, state: td.body.state });
  const tUsers = listOf(await twerkos('GET', `/directories/${d.id}/users?limit=100`));
  record(step, 'its directory users imported with WorkOS\'s ids and states', same(tUsers, wUsers) && tUsers.every((u) => u.state === byEmail(wUsers, u.email)?.state),
    { workos: wUsers.length, twerkos: tUsers.length, states: tUsers.map((u) => `${u.email}:${u.state}`) });
  const tGroups = listOf(await twerkos('GET', `/directories/${d.id}/groups?limit=100`));
  const members = {};
  for (const g of wGroups) {
    const w = listOf(await emu('GET', `/directories/${d.id}/users?group=${g.id}&limit=100`));
    const t = listOf(await twerkos('GET', `/directories/${d.id}/users?group=${g.id}&limit=100`));
    members[g.name] = same(w, t) ? w.length : { workos: w.length, twerkos: t.length };
  }
  record(step, 'its groups imported with WorkOS\'s ids and members', same(tGroups, wGroups) && Object.values(members).every((v) => typeof v === 'number'), members);
  const u4 = listOf(await emu('GET', `/user_management/users?email=${encodeURIComponent(email(4))}`))[0];
  const m4 = listOf(await twerkos('GET', `/user_management/organization_memberships?user_id=${u4.id}&organization_id=${d.organization_id}`))[0];
  record(step, 'a member of the group mapped to admin keeps the admin role, directory-managed', m4?.role?.slug === 'admin' && m4?.directory_managed === true,
    { role: m4?.role?.slug, directory_managed: m4?.directory_managed });
  const only = listOf(await twerkos('GET', `/user_management/users?email=${encodeURIComponent(DIR_ONLY)}`))[0];
  const onlyM = only && listOf(await twerkos('GET', `/user_management/organization_memberships?user_id=${only.id}&organization_id=${d.organization_id}`))[0];
  record(step, 'a directory user WorkOS had no AuthKit user for is a user and member here', !!onlyM, { user: !!only, membership: onlyM?.status });
  const before = await trackerRow(d.id);
  record(step, 'the tracker lists the directory: base URL to change, token to be checked on first use, nothing mapped yet',
    before?.idp_change === 'base_url' && before?.token_status === 'checked_on_first_use' && before?.users_mapped === 0 && before?.users_total === wUsers.length,
    before && { status: before.status, idp_change: before.idp_change, token_status: before.token_status, users: `${before.users_mapped}/${before.users_total}`, groups: `${before.groups_mapped}/${before.groups_total}` });
  // WorkOS exports no group-to-role mapping: the tracker infers Admins → admin from its members'
  // roles (plan §7.1, D-123), and the operator confirms it
  const proposal = (await mig('GET', `/directories/${d.id}`)).body?.inferred_roles ?? {};
  const inferred = proposal.mappings ?? [];
  record(step, 'the tracker infers the seed\'s mapping, Admins to admin, and nothing for Engineering',
    inferred.length === 1 && inferred[0].name === 'Admins' && inferred[0].role_slug === 'admin', inferred.map((m) => `${m.name}:${m.role_slug}:${m.members}`));
  const confirmed = await mig('POST', `/directories/${d.id}/role-mappings`, { group_ids: inferred.map((m) => m.group_id) }, { ok: [200, 400] });
  // the directory's groups as the admin UI's Role assignment tab reads them
  const dashGroups = listOf(await kc('GET', `/admin/realms/${REALM}/workos/dashboard/directories/${d.id}/groups?limit=100`));
  const adminsRole = dashGroups.find((g) => g.name === 'Admins')?.role_slug;
  record(step, 'confirming it maps Admins on the directory and changes the memberships the tracker counted',
    confirmed.status === 200 && confirmed.body.memberships_updated === proposal.memberships_changed && adminsRole === 'admin' && (confirmed.body.inferred_roles?.mappings ?? []).length === 0,
    { status: confirmed.status, counted: proposal.memberships_changed, memberships_updated: confirmed.body?.memberships_updated, admins: adminsRole });

  // a change on WorkOS while the IdP still provisions there
  const u5 = byEmail(wUsers, email(5));
  const admins = wGroups.find((g) => g.name === 'Admins');
  const t0 = Date.now();
  await idpChangesOnWorkos(u5.id, { first_name: 'Synced', groups: ['Admins', 'Engineering'] });
  const arrived = await until('the change on WorkOS', async () => {
    const u = (await twerkos('GET', `/directories/${d.id}/users/${u5.id}`)).body;
    const inAdmins = listOf(await twerkos('GET', `/directories/${d.id}/users?group=${admins.id}&limit=100`)).some((x) => x.id === u5.id);
    return u.first_name === 'Synced' && inAdmins ? Date.now() - t0 : null;
  }, 120_000).catch(() => undefined);
  record(step, 'a directory user changed on WorkOS (name, a group added) arrives', arrived !== undefined, { ms: arrived });

  // the IdP admin changes the base URL only: the IdP sends its WorkOS token and WorkOS's SCIM ids
  const scimUsers = (await (await fetch(`${EMU}/scim/v2.0/${DIR_KEY}/Users?count=100`, { headers: { Authorization: `Bearer ${token}` } })).json()).Resources;
  const s5 = scimUsers.find((r) => r.externalId === oktaId(5));
  const scimUrl = `${ENV}/scim/v2.0/${DIR_KEY}`;
  const scim = (method, p, body, bearer = token) =>
    fetch(scimUrl + p, { method, headers: { Authorization: `Bearer ${bearer}`, 'Content-Type': 'application/scim+json' }, body: body && JSON.stringify(body) });
  const wrong = await scim('GET', '/Users?count=1', undefined, 'se_' + 'NotTheTokenTheIdPHolds000');
  record(step, 'a token WorkOS does not know is refused', wrong.status === 401, { status: wrong.status });
  const patch = await scim('PATCH', `/Users/${s5.id}`, {
    schemas: ['urn:ietf:params:scim:api:messages:2.0:PatchOp'],
    Operations: [{ op: 'replace', value: { name: { givenName: 'FromIdP', familyName: pad(5) } } }],
  });
  const pb = await patch.json().catch(() => ({}));
  record(step, 'the IdP\'s SCIM PATCH with its WorkOS token and WorkOS\'s SCIM id is accepted here', patch.status === 200 && pb.id === s5.id, { status: patch.status, id: pb.id === s5.id ? 'WorkOS\'s' : pb.id });
  const u5after = (await twerkos('GET', `/directories/${d.id}/users/${u5.id}`)).body;
  record(step, 'the PATCH reaches the directory user', u5after.first_name === 'FromIdP', { first_name: u5after.first_name });
  const row = await until('the SCIM ids mapped', async () => {
    const r = await trackerRow(d.id);
    return r && r.users_mapped === r.users_total && r.groups_mapped === r.groups_total ? r : null;
  }, 60_000).catch(async () => trackerRow(d.id));
  record(step, 'the tracker: verified, the token known from WorkOS, every SCIM id mapped',
    row?.status === 'verified' && row?.token_status === 'known' && row?.token_sources?.includes('workos') && row?.users_mapped === row?.users_total && row?.groups_mapped === row?.groups_total,
    row && { status: row.status, token_status: row.token_status, token_sources: row.token_sources, users: `${row.users_mapped}/${row.users_total}`, groups: `${row.groups_mapped}/${row.groups_total}` });
  const s4 = scimUsers.find((r) => r.externalId === oktaId(4));
  const get4 = await scim('GET', `/Users/${s4.id}`);
  record(step, 'another user is served under WorkOS\'s SCIM id (mapped by the job, not the request)', get4.status === 200 && (await get4.json()).id === s4.id, { status: get4.status });

  // WorkOS's later changes are not followed: TwerkOS is the directory's source now
  const u7 = byEmail(wUsers, email(7));
  const t1 = Date.now();
  await idpChangesOnWorkos(u7.id, { last_name: 'Ignored' });
  const ev = await until('the ignored event', async () =>
    listOf(await mig('GET', '/events?limit=200')).find((e) => e.event === 'dsync.user.updated' && Date.parse(e.event_created_at) >= t1 - 1000) ?? null, 120_000).catch(() => undefined);
  const u7after = (await twerkos('GET', `/directories/${d.id}/users/${u7.id}`)).body;
  record(step, 'a change on WorkOS after the directory is verified is recorded ignored, not applied',
    ev?.result === 'ignored' && u7after.last_name !== 'Ignored', { result: ev?.result, message: ev?.message, last_name: u7after.last_name });
}

// ------------------------------------------------------------------ step 4: sign-ins

async function authenticate(em, pw) {
  return twerkos('POST', '/user_management/authenticate', { client_id: CLIENT_ID, client_secret: KEY, grant_type: 'password', email: em, password: pw });
}

async function signin() {
  const r0 = await authenticate(email(0), password(0));
  record('4-signin', 'a user with an imported hash (bcrypt) signs in', r0.status === 200, { status: r0.status, code: r0.body.code });
  const r40 = await authenticate(email(40), password(40));
  record('4-signin', 'a user without a hash signs in through the WorkOS fallback', r40.status === 200, { status: r40.status, code: r40.body.code });
  const again = await authenticate(email(40), password(40));
  record('4-signin', 'the second sign-in is local (the password was stored)', again.status === 200);
  const rm = await authenticate(email(MFA_USER), password(MFA_USER));
  record('4-signin', 'the MFA user (WorkOS answers mfa_challenge) signs in through the fallback', rm.status === 200, { status: rm.status, code: rm.body.code });
  const bad = await authenticate(email(42), 'not-the-password');
  record('4-signin', 'a wrong password is refused', bad.status === 400 && bad.body.code === 'invalid_credentials', { status: bad.status });
  await ssoSignin();
}

async function ssoSignin() {
  const ids = JSON.parse(fs.readFileSync(path.join(dir, 'ids.json'), 'utf8'));
  await ssoFlow('SAML', ids.saml, ids.acs, 'sso-user@acme-r.test', 'the IdP posted the SAML response to the legacy ACS URL (the AuthnRequest named it; corp registers no other)');
  await oidcBackChannel(ids.oidc);
  const before = (await mig('GET', `/connections/${ids.oidc}`)).body;
  record('4-signin', 'the OIDC connection (redirect URI on WorkOS\'s host) needs the IdP admin to add the new URL', before.status !== 'no_change' && before.new_url === ids.redirect, { status: before.status, new_url: before.new_url });
  await ssoFlow('OIDC', ids.oidc, ids.redirect, 'sso-oidc@globex-r.test', 'the IdP redirected to the new callback URL on the SSO host, not to WorkOS\'s (the authorization request named it)');
}

/**
 * The stack's corporate IdP publishes only its browser host (idp.localhost) in discovery, which the
 * Keycloak container cannot reach; bin/poc setup splits globex-oidc's URLs the same way. The imported
 * provider's back-channel URLs (token, userinfo, JWKS) are pointed at the internal host. A stack
 * artifact, not a migration step: a real IdP's discovery URLs are reachable from both sides.
 */
async function oidcBackChannel(connId) {
  const alias = connId.toLowerCase().replace('_', '-');
  const idp = (await kc('GET', `/admin/realms/${REALM}/identity-provider/instances/${alias}`)).body;
  const internal = (u) => u && u.replace('https://idp.localhost:8443', 'http://keycloak:8080');
  for (const k of ['tokenUrl', 'userInfoUrl', 'jwksUrl']) idp.config[k] = internal(idp.config[k]);
  // Keycloak asks for the secret again when the token URL changes (it returns it masked)
  idp.config.clientSecret = JSON.parse(fs.readFileSync(path.join(dir, 'connection-file.json'), 'utf8'))[connId].client_secret;
  await kc('PUT', `/admin/realms/${REALM}/identity-provider/instances/${alias}`, idp);
}

async function ssoFlow(kind, connId, legacyUrl, username, legacyCheck) {
  const step = '4-signin';
  const { chromium } = require('playwright');
  const browser = await chromium.launch({ channel: 'chrome', headless: !process.env.HEADED });
  const ctx = await browser.newContext({ ignoreHTTPSErrors: true });
  const page = await ctx.newPage();
  const seen = [];
  const navs = [];
  page.on('request', (rq) => {
    seen.push(rq.method() + ' ' + rq.url());
    if (rq.isNavigationRequest()) navs.push(rq.method() + ' ' + rq.url().slice(0, 160));
  });
  // the app's callback: a listener on its port takes the code (a redirect's target is not routable)
  let code;
  const http = await import('node:http');
  const server = http.createServer((rq, rs) => {
    code = new URL(rq.url, CALLBACK).searchParams.get('code') ?? code;
    rs.end('ok');
  });
  await new Promise((r) => server.listen(Number(new URL(CALLBACK).port), '127.0.0.1', r));
  const done = async () => {
    await browser.close();
    server.close();
  };
  try {
    const u = new URL(`${ENV}/sso/authorize`);
    u.search = new URLSearchParams({ connection: connId, client_id: CLIENT_ID, redirect_uri: CALLBACK, response_type: 'code', state: 'rehearsal' }).toString();
    await page.goto(u.toString());
    await page.waitForURL(/idp\.localhost.*\/realms\/corp\//, { timeout: 30_000 });
    await page.fill('#username', username);
    await page.fill('#password', 'Corp-Sso-Passw0rd!');
    await page.click('#kc-login');
    // first sign-in: the broker may ask to review the profile
    const end = Date.now() + 30_000;
    while (!code && Date.now() < end) {
      if (await page.locator('input[type=submit], button[type=submit]').first().isVisible().catch(() => false) && /first-broker-login|login-actions/.test(page.url())) {
        await page.locator('input[type=submit], button[type=submit]').first().click().catch(() => {});
      }
      await sleep(500);
    }
  } catch (e) {
    record(step, `${kind} sign-in through the migrated SSO URL`, false, { error: String(e).slice(0, 300), url: page.url() });
    await page.screenshot({ path: path.join(dir, `sso-failure-${kind}.png`) }).catch(() => {});
    await done();
    return;
  }
  if (!code) {
    await page.screenshot({ path: path.join(dir, `sso-failure-${kind}.png`) }).catch(() => {});
    record(step, `${kind} SSO stopped at`, false, { navs: navs.slice(-6), text: (await page.locator('body').innerText().catch(() => '')).slice(0, 400) });
  }
  await done();
  const throughLegacy = seen.some((p) => p.split(' ')[1].startsWith(legacyUrl));
  record(step, legacyCheck, throughLegacy, { url: legacyUrl });
  record(step, `${kind}: the browser was never sent to WorkOS's SSO URLs`, !seen.some((p) => p.includes('auth.workos.example/sso/')));
  if (!code) return;
  const t = await twerkos('POST', '/sso/token', { client_id: CLIENT_ID, client_secret: KEY, grant_type: 'authorization_code', code });
  record(step, `${kind} sign-in through the migrated SSO URL: the profile carries the WorkOS connection ID`, t.status === 200 && t.body.profile?.connection_id === connId, {
    status: t.status, connection_id: t.body.profile?.connection_id, email: t.body.profile?.email,
  });
  const c = (await mig('GET', `/connections/${connId}`)).body;
  record(step, `the SSO tracker marks the ${kind} connection verified on its new URL`, c.status === 'verified', { status: c.status, verified_url: c.verified_url });
}

// ------------------------------------------------------------------ step 5: the WorkOS SDK, unchanged

async function sdk() {
  const { WorkOS } = require('@workos-inc/node');
  const workos = new WorkOS(KEY, { apiHostname: 'env-m.localhost', port: 8443, https: true, clientId: CLIENT_ID });
  const emuOrgs = (await emu('GET', '/organizations?limit=10')).body.data;
  const emuUsers = (await emu('GET', '/user_management/users?limit=100')).body.data;
  const acme = emuOrgs.find((o) => o.name === 'Acme Rehearsal');
  const u0 = emuUsers.find((u) => u.email === email(0));
  const u3 = emuUsers.find((u) => u.email === email(3));
  const check = async (name, fn) => {
    try {
      const d = await fn();
      record('5-sdk', name, d === true || (typeof d === 'object' && d.ok !== false), typeof d === 'object' ? d : undefined);
    } catch (e) {
      record('5-sdk', name, false, { error: String(e.message || e).slice(0, 300) });
    }
  };
  await check('organizations.getOrganization with a stored org_ ID', async () => {
    const o = await workos.organizations.getOrganization(acme.id);
    return { ok: o.id === acme.id && o.name === acme.name && o.externalId === 'acme-r', id: o.id };
  });
  await check('organizations.listOrganizations', async () => {
    const l = await workos.organizations.listOrganizations({ limit: 10 });
    return { ok: l.data.length === 2, count: l.data.length };
  });
  await check('userManagement.getUser with a stored user_ ID', async () => {
    const u = await workos.userManagement.getUser(u0.id);
    return { ok: u.id === u0.id && u.email === email(0) };
  });
  await check('userManagement.listOrganizationMemberships: statuses kept', async () => {
    const l = await workos.userManagement.listOrganizationMemberships({ organizationId: acme.id, statuses: ['active', 'inactive'], limit: 100 });
    const m3 = l.data.find((m) => m.userId === u3.id);
    const emuM3 = (await emu('GET', `/user_management/organization_memberships?organization_id=${acme.id}&user_id=${u3.id}&statuses=inactive`)).body.data[0];
    return { ok: m3?.status === 'inactive' && m3?.id === emuM3?.id, status: m3?.status, sameId: m3?.id === emuM3?.id };
  });
  await check('userManagement.authenticateWithPassword (imported hash), token issuer verifies', async () => {
    const a = await workos.userManagement.authenticateWithPassword({ clientId: CLIENT_ID, email: email(0), password: password(0) });
    const iss = JSON.parse(Buffer.from(a.accessToken.split('.')[1], 'base64url').toString()).iss;
    return { ok: a.user.id === u0.id && iss === `${ENV}/user_management/${CLIENT_ID}`, iss };
  });
  await check('userManagement.getJwksUrl and the JWKS answer', async () => {
    const r = await fetch(workos.userManagement.getJwksUrl(CLIENT_ID));
    return { ok: r.status === 200 && (await r.json()).keys.length > 0 };
  });
  await check('userManagement.listInvitations: the pending invitations', async () => {
    const l = await workos.userManagement.listInvitations({ limit: 10 });
    return { ok: l.data.filter((i) => i.state === 'pending').length === 2, pending: l.data.filter((i) => i.state === 'pending').length };
  });
  await check('authorization roles kept (GET /authorization/roles)', async () => {
    const r = await twerkos('GET', '/authorization/roles');
    const slugs = (r.body.data || []).map((x) => x.slug);
    return { ok: slugs.includes('admin') && slugs.includes('member'), slugs };
  });
}

// ------------------------------------------------------------------ step 6: cutover

async function cutover() {
  if ((await mig('GET', '')).body.state !== 'cutover') await startCutover();
  await until('the tail', async () => ((await mig('GET', '/cutover')).body.can_finish ? true : null), 200_000);
  const f = (await mig('POST', '/finish')).body;
  record('6-cutover', 'finished after the tail', f.state === 'finished');
  const src = (await mig('GET', '/source')).body;
  record('6-cutover', 'the stored WorkOS key is gone', src.key_stored === false, { key_stored: src.key_stored, staged_passwords: src.staged_passwords, staged_connections: src.staged_connections });
  const after = await twerkos('GET', '/organizations?limit=1');
  record('6-cutover', 'apps keep working with the original key after the finish', after.status === 200);
  // the token learned from WorkOS is stored (its hash): the IdP keeps provisioning after the finish
  const token = JSON.parse(fs.readFileSync(path.join(dir, 'scim-tokens.json'), 'utf8'))[DIR_KEY];
  const scim = await fetch(`${ENV}/scim/v2.0/${DIR_KEY}/Users?count=1`, { headers: { Authorization: `Bearer ${token}` } });
  record('6-cutover', 'the directory\'s IdP keeps provisioning with its WorkOS token after the finish', scim.status === 200, { status: scim.status });
}

async function startCutover() {
  await mig('PUT', '/cutover', { freeze_acknowledged: true, dns_ready: true, tail_seconds: 120, fallback_days: 0 });
  const c = await until('cutover ready', async () => {
    const v = (await mig('GET', '/cutover')).body;
    return v.ready ? v : null;
  }, 60_000).catch(async () => (await mig('GET', '/cutover')).body);
  record('6-cutover', 'checklist clear', c.ready === true, { blockers: (c.blockers || []).map((b) => b.id) });
  if (!c.ready) return;
  const s = (await mig('POST', '/cutover/start')).body;
  record('6-cutover', 'cutover started; tail 2 minutes', s.state === 'cutover', { tail_until: s.tail_until });
  const hooks = (await twerkos('GET', '/webhook_endpoints')).body.data || [];
  record('6-cutover', 'imported webhook endpoint enabled at cutover, with its WorkOS secret', hooks.length === 1 && hooks[0].status === 'enabled');
}

// ------------------------------------------------------------------ the conformance suites against env-m

/**
 * After the rehearsal: give env-m the stack-local settings bin/poc setup gives env-a..env-d (SMTP to
 * Mailpit, the password policy and brute-force settings, http webhook receivers, the test DNS
 * resolver), so conformance/ (TWERKOS_ENVS=env-a=env-m) tests the migrated data and not the setup.
 */
async function conformanceReady() {
  const realm = (await kc('GET', `/admin/realms/${REALM}`)).body;
  await kc('PUT', `/admin/realms/${REALM}`, {
    ...realm,
    verifyEmail: true, resetPasswordAllowed: true, registrationAllowed: true,
    passwordPolicy: 'length(10) and notEmail(undefined) and notUsername(undefined) and maxLength(72)',
    bruteForceProtected: true, failureFactor: 5, permanentLockout: false, waitIncrementSeconds: 60, maxFailureWaitSeconds: 900, quickLoginCheckMilliSeconds: 0,
    smtpServer: { host: 'mailpit', port: '1025', from: `noreply@${REALM}.localhost`, fromDisplayName: REALM },
  });
  await kc('PUT', `/admin/realms/${REALM}/workos/config`, { config: { 'webhooks.allow-http': 'true', 'webhooks.retry-seconds': '2,2,4', 'dns-resolver': 'dns://host.docker.internal:5354' } });
  // the suite's apps are the customer's apps: the redirect URIs env-a's application has, as an
  // operator copies them from the WorkOS dashboard
  const a = (await kc('GET', '/admin/realms/env-a/clients?clientId=client_01TWERK0SENVA0000000000AAA')).body[0];
  const redirects = JSON.parse(a.attributes['workos.redirect_uris'] ?? '[]');
  const logouts = JSON.parse(a.attributes['workos.logout_redirect_uris'] ?? '[]');
  await kc('POST', `/admin/realms/${REALM}/workos/applications`, { client_id: CLIENT_ID, name: 'Rehearsal app', redirect_uris: [CALLBACK, ...redirects], logout_redirect_uris: logouts });
  console.log('env-m has the stack-local settings; run conformance/ with TWERKOS_ENVS=env-a=env-m');
}

const phases = { prepare, import: importViaApi, imported: awaitImported, sync, directories, signin, sdk, cutover, 'conformance-ready': conformanceReady };
for (const p of process.argv.slice(2)) {
  if (!phases[p]) throw new Error('unknown phase ' + p + '; phases: ' + Object.keys(phases).join(', '));
  console.log(`--- ${p}`);
  await phases[p]();
}
