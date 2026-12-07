// W1–W17 and their negative cases (.dev/next-scope-criteria.md §2), through the unchanged SDK.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { environment, uniqueEmail, PASSWORD, stack } from '../lib/env.mjs';
import { suite, fails, tag, newUser, kc, kcUserId, claims } from '../lib/suite.mjs';
import { sql } from '../lib/checks.mjs';
import { startDnsStub } from '../lib/dns-stub.mjs';
// the Keycloak realms behind env-a and env-b (TWERKOS_ENVS can point them at another environment)
const REALM_A = stack().envs['env-a'].realm, REALM_B = stack().envs['env-b'].realm;

const S = suite('management');
const iso = /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z$/;

test('W1 createOrganization: name, domains, external_id, metadata; a Phase Two organization', async () => {
  const { w, save } = await S.setup('W1');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Org ${t}`, domainData: [{ domain: `a-${t}.example.test`, state: 'pending' }, { domain: `b-${t}.example.test`, state: 'verified' }], externalId: `ext-${t}`, metadata: { tier: 'gold', seats: '5' } });
  assert.match(o.id, /^org_[0-9A-Z]{26}$/);
  assert.equal(o.name, `Org ${t}`);
  assert.equal(o.externalId, `ext-${t}`);
  assert.deepEqual(o.metadata, { tier: 'gold', seats: '5' });
  assert.equal(+new Date(o.createdAt), +new Date(o.updatedAt));
  assert.equal(o.allowProfilesOutsideOrganization, false);
  const byName = Object.fromEntries(o.domains.map((d) => [d.domain, d]));
  assert.equal(byName[`a-${t}.example.test`].state, 'pending');
  assert.equal(byName[`b-${t}.example.test`].state, 'verified');
  assert.equal(byName[`b-${t}.example.test`].verificationStrategy, 'manual');
  assert.match(byName[`a-${t}.example.test`].id, /^org_domain_/);
  // it is a Phase Two organization, with the WorkOS ID as an attribute
  const p2 = await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(`Org ${t}`)}`);
  assert.equal(p2.length, 1);
  assert.equal(p2[0].displayName, `Org ${t}`);
  assert.deepEqual(p2[0].attributes['workos.id'], [o.id]);
  assert.deepEqual(new Set(p2[0].domains), new Set([`a-${t}.example.test`, `b-${t}.example.test`]));
  save();
});

test('W2 get, get by external ID, update (name, metadata with null removal, external_id to null, domain_data replace)', async () => {
  const { w, save } = await S.setup('W2');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Org ${t}`, externalId: `ext-${t}`, metadata: { tier: 'gold', seats: '5' }, domainData: [{ domain: `a-${t}.example.test`, state: 'pending' }] });
  assert.equal((await w.organizations.getOrganization(o.id)).id, o.id);
  assert.equal((await w.organizations.getOrganizationByExternalId(`ext-${t}`)).id, o.id);
  await new Promise((r) => setTimeout(r, 20));
  const u1 = await w.organizations.updateOrganization({ organization: o.id, name: `Renamed ${t}` });
  assert.equal(u1.name, `Renamed ${t}`);
  assert.ok(+new Date(u1.updatedAt) > +new Date(o.updatedAt));
  assert.equal(+new Date(u1.createdAt), +new Date(o.createdAt));
  const u2 = await w.organizations.updateOrganization({ organization: o.id, metadata: { plan: 'x', tier: null } });
  assert.deepEqual(u2.metadata, { seats: '5', plan: 'x' });
  const u3 = await w.organizations.updateOrganization({ organization: o.id, externalId: null });
  assert.equal(u3.externalId, null);
  const u4 = await w.organizations.updateOrganization({ organization: o.id, domainData: [{ domain: `a-${t}.example.test`, state: 'verified' }, { domain: `c-${t}.example.test`, state: 'pending' }] });
  assert.deepEqual(u4.domains.map((d) => `${d.domain}:${d.state}`).sort(), [`a-${t}.example.test:verified`, `c-${t}.example.test:pending`]);
  assert.notEqual(u4.domains.find((d) => d.domain.startsWith('a-')).id, o.domains[0].id, 'domain objects are made anew, as WorkOS does');
  const u5 = await w.organizations.updateOrganization({ organization: o.id, domainData: [] });
  assert.deepEqual(u5.domains, []);
  save();
});

test('W3 deleteOrganization: 202 Accepted, then gone with its memberships, invitations and sessions', async () => {
  const { w, um, env, raw, save } = await S.setup('W3');
  const o = await w.organizations.createOrganization({ name: `Org ${tag()}` });
  const u = await newUser(um);
  const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id });
  const inv = await um.sendInvitation({ email: uniqueEmail('inv'), organizationId: o.id });
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD });
  assert.equal(s.organizationId, o.id);
  const del = await raw('DELETE', `/organizations/${o.id}`);
  assert.equal(del.status, 202);
  assert.equal(del.body, 'Accepted');
  await fails(() => w.organizations.getOrganization(o.id), 404, 'entity_not_found');
  await fails(() => um.getOrganizationMembership(m.id), 404, 'entity_not_found');
  assert.equal((await um.listOrganizationMemberships({ userId: u.id })).data.length, 0);
  assert.equal((await um.getInvitation(inv.id)).state, 'revoked');
  await fails(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s.refreshToken }), 400, 'invalid_grant');
  assert.equal((await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(o.name)}`)).length, 0);
  save();
});

test('W4 listOrganizations with the domains filter', async () => {
  const { w, save } = await S.setup('W4');
  const t = tag();
  const a = await w.organizations.createOrganization({ name: `Org a ${t}`, domainData: [{ domain: `list-${t}.example.test`, state: 'pending' }] });
  await w.organizations.createOrganization({ name: `Org b ${t}`, domainData: [{ domain: `other-${t}.example.test`, state: 'pending' }] });
  const l = await w.organizations.listOrganizations({ domains: [`list-${t}.example.test`] });
  assert.deepEqual(l.data.map((o) => o.id), [a.id]);
  save();
});

test('W-N1..N7 organization negative cases', async () => {
  const { w, raw, save } = await S.setup('W-N-organizations');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Org ${t}`, externalId: `ext-${t}` });
  const e1 = await fails(() => w.organizations.createOrganization({ name: `Other ${t}`, externalId: `ext-${t}` }), 400, 'external_id_already_used');
  assert.equal(e1.message, 'The external_id provided has already been assigned to another organization.');
  const e2 = await raw('POST', '/organizations', { body: {} });
  assert.equal(e2.status, 422);
  assert.deepEqual(e2.body, { message: 'Validation failed', errors: [{ field: 'name', code: 'name must be a string' }] });
  const e3 = await raw('POST', '/organizations', { body: { name: 'x', metadata: { n: 5 } } });
  assert.deepEqual(e3.body, { message: 'Validation failed', errors: [{ field: 'metadata', code: 'metadata must be a single-level object with string values' }] });
  const unknown = 'org_01XXXXXXXXXXXXXXXXXXXXXXXX';
  for (const fn of [() => w.organizations.getOrganization(unknown), () => w.organizations.updateOrganization({ organization: unknown, name: 'x' }), () => w.organizations.deleteOrganization(unknown), () => w.organizations.getOrganizationByExternalId(`nope-${t}`)]) {
    const e = await fails(fn, 404, 'entity_not_found');
    assert.match(e.message, /^Organization not found: '/);
  }
  const e5 = await raw('POST', '/organizations', { body: { name: 'x', domain_data: [{ domain: 'not a domain', state: 'pending' }] } });
  assert.deepEqual(e5.body, { message: 'Validation failed', errors: [{ field: 'domain_data.0.domain', code: 'domain must be valid domain name' }] });
  const e6 = await raw('POST', '/organizations', { body: { name: 'x', domain_data: [{ domain: 'gmail.com', state: 'verified' }] } });
  assert.equal(e6.status, 422);
  assert.equal(e6.body.message, 'The domain gmail.com is a public consumer domain and cannot be attached to an organization.');
  // another environment does not know this organization
  const b = await environment('env-b');
  await fails(() => b.workos.organizations.getOrganization(o.id), 404, 'entity_not_found');
  // a duplicate name is allowed, as in WorkOS
  const dup = await w.organizations.createOrganization({ name: `Org ${t}` });
  assert.notEqual(dup.id, o.id);
  assert.equal(dup.name, o.name);
  // a refused create leaves nothing behind
  assert.equal((await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(`Other ${t}`)}`)).length, 0);
  assert.equal((await raw('POST', '/organizations', { body: { name: 'x' }, key: null })).status, 401);
  save();
});

test('W5, W6 organization domains: create (pending, dns, token), get, verify without a record, delete', async () => {
  const { w, raw, save } = await S.setup('W5-W6');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Org ${t}` });
  const d = await w.organizationDomains.createOrganizationDomain({ organizationId: o.id, domain: `UP-${t}.Example.test` });
  assert.equal(d.domain, `up-${t}.example.test`);
  assert.equal(d.state, 'pending');
  assert.equal(d.verificationStrategy, 'dns');
  assert.match(d.verificationToken, /^[0-9a-f]{64}$/);
  assert.equal(d.organizationId, o.id);
  assert.deepEqual(await w.organizationDomains.getOrganizationDomain(d.id), d);
  assert.equal((await w.organizations.getOrganization(o.id)).domains[0].id, d.id);
  const v = await raw('POST', `/organization_domains/${d.id}/verify`, { body: {} });
  assert.equal(v.status, 201);
  assert.equal(v.body.state, 'pending');
  const del = await raw('DELETE', `/organization_domains/${d.id}`);
  assert.equal(del.status, 204);
  const e = await fails(() => w.organizationDomains.getOrganizationDomain(d.id), 404, 'entity_not_found');
  assert.match(e.message, /^Organization Domain not found: '/);
  await fails(() => w.organizationDomains.deleteOrganizationDomain(d.id), 404, 'entity_not_found');
  assert.deepEqual((await w.organizations.getOrganization(o.id)).domains, []);
  save();
});

test('W7 a domain verified through its DNS TXT record becomes verified, and routing follows it', async () => {
  const { w, um, env, save } = await S.setup('W7');
  const t = tag();
  const dns = await startDnsStub();
  try {
    const o = await w.organizations.createOrganization({ name: `Org ${t}` });
    const d = await w.organizationDomains.createOrganizationDomain({ organizationId: o.id, domain: `dns-${t}.example.test` });
    assert.equal((await w.organizationDomains.verifyOrganizationDomain(d.id)).state, 'pending', 'no record yet');
    dns.txt(`_org-domain-ownership.dns-${t}.example.test`, 'something else');
    assert.equal((await w.organizationDomains.verifyOrganizationDomain(d.id)).state, 'pending', 'a wrong record does not verify');
    dns.txt(`_org-domain-ownership.dns-${t}.example.test`, d.verificationToken);
    const v = await w.organizationDomains.verifyOrganizationDomain(d.id);
    assert.equal(v.state, 'verified');
    assert.ok(dns.queries.some((q) => q === `_org-domain-ownership.dns-${t}.example.test`), 'the server asked the resolver');
    // Phase Two sees the same verified domain (its home-IdP discovery and JIT rules read this flag)
    const p2 = await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(`Org ${t}`)}`);
    const dom = await kc('GET', `/realms/${REALM_A}/orgs/${p2[0].id}/domains/dns-${t}.example.test`);
    assert.equal(dom.verified, true);
    assert.equal(dom.record_value ?? dom.recordValue, d.verificationToken, "the token is the value Phase Two's own verify screen expects");
    // routing follows it: with SSO required and a connection, a password sign-in from that domain is sent to the connection
    // the organization policy (admin UI step 3; the legacy attribute workos.require_sso is read once at first sight)
    await kc('PUT', `/admin/realms/${REALM_A}/workos/dashboard/organizations/${d.organizationId}/organization-policy`, { domain_sso_required: true, guest_sso_required: true, mfa_required: false });
    await kc('POST', `/admin/realms/${REALM_A}/identity-provider/instances`, { alias: `idp-${t}`, providerId: 'oidc', enabled: true, hideOnLogin: true,
      config: { authorizationUrl: 'https://idp.invalid/auth', tokenUrl: 'https://idp.invalid/token', clientId: 'x', clientSecret: 'x', 'home.idp.discovery.org': p2[0].id } });
    const u = await um.createUser({ email: `someone@dns-${t}.example.test`, password: PASSWORD, emailVerified: true });
    const e = await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }), 400, 'sso_required');
    assert.equal(e.rawData.connection_ids.length, 1);
    await fails(() => w.organizationDomains.verifyOrganizationDomain(d.id), 400, 'domain_already_verified');
  } finally { await dns.close(); await kc('DELETE', `/admin/realms/${REALM_A}/identity-provider/instances/idp-${t}`, undefined, { ok: [204, 404] }); }
  save();
});

test('W8 NS-14: a domain another organization has verified cannot be added or verified; with the setting off, WorkOS\'s behaviour applies', async () => {
  const { w, env, raw, save, note } = await S.setup('W8');
  const t = tag();
  const a = await w.organizations.createOrganization({ name: `Org a ${t}`, domainData: [{ domain: `u-${t}.example.test`, state: 'verified' }] });
  const b = await w.organizations.createOrganization({ name: `Org b ${t}` });
  const e1 = await fails(() => w.organizationDomains.createOrganizationDomain({ organizationId: b.id, domain: `u-${t}.example.test` }), 409, 'domain_verified_by_another_organization');
  assert.match(e1.message, /is verified by another organization/);
  await fails(() => w.organizations.createOrganization({ name: `Org c ${t}`, domainData: [{ domain: `u-${t}.example.test`, state: 'pending' }] }), 409, 'domain_verified_by_another_organization');
  await fails(() => w.organizations.updateOrganization({ organization: b.id, domainData: [{ domain: `u-${t}.example.test`, state: 'verified' }] }), 409, 'domain_verified_by_another_organization');
  // a pending domain is not a claim: two organizations may both have it pending; the first to verify wins
  const p1 = await w.organizationDomains.createOrganizationDomain({ organizationId: a.id, domain: `p-${t}.example.test` });
  const p2 = await w.organizationDomains.createOrganizationDomain({ organizationId: b.id, domain: `p-${t}.example.test` });
  assert.equal(p2.state, 'pending');
  const { startDnsStub: stub } = await import('../lib/dns-stub.mjs');
  const dns = await stub();
  try {
    dns.txt(`_org-domain-ownership.p-${t}.example.test`, p1.verificationToken);
    assert.equal((await w.organizationDomains.verifyOrganizationDomain(p1.id)).state, 'verified');
    await fails(() => w.organizationDomains.verifyOrganizationDomain(p2.id), 409, 'domain_verified_by_another_organization');
  } finally { await dns.close(); }
  // the environment setting that reproduces WorkOS: the add is accepted, pending
  await kc('PUT', `/admin/realms/${REALM_B}/workos/config`, { config: { 'domain-uniqueness': 'off' } });
  try {
    const eb = await environment('env-b', { wire: env.wire });
    const x = await eb.workos.organizations.createOrganization({ name: `Org x ${t}`, domainData: [{ domain: `off-${t}.example.test`, state: 'verified' }] });
    const y = await eb.workos.organizations.createOrganization({ name: `Org y ${t}` });
    const d = await eb.workos.organizationDomains.createOrganizationDomain({ organizationId: y.id, domain: `off-${t}.example.test` });
    assert.equal(d.state, 'pending');
    note(`with workos.domain_uniqueness=off (env-b), organization ${y.id} was given the domain organization ${x.id} has verified, as WorkOS allows`);
  } finally {
    await kc('PUT', `/admin/realms/${REALM_B}/workos/config`, { config: { 'domain-uniqueness': null } });
  }
  save();
});

test('W9 a conflict made out of band in Phase Two is logged, and domain routing picks neither organization', async () => {
  const { w, um, env, save, note } = await S.setup('W9');
  const t = tag();
  const domain = `clash-${t}.example.test`;
  const a = await w.organizations.createOrganization({ name: `Org a ${t}`, domainData: [{ domain, state: 'verified' }] });
  const pa = (await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(`Org a ${t}`)}`))[0];
  await kc('PUT', `/admin/realms/${REALM_A}/workos/dashboard/organizations/${a.id}/organization-policy`, { domain_sso_required: true, guest_sso_required: true, mfa_required: false });
  await kc('POST', `/admin/realms/${REALM_A}/identity-provider/instances`, { alias: `idp-${t}`, providerId: 'oidc', enabled: true, hideOnLogin: true,
    config: { authorizationUrl: 'https://idp.invalid/auth', tokenUrl: 'https://idp.invalid/token', clientId: 'x', clientSecret: 'x', 'home.idp.discovery.org': pa.id } });
  const u = await um.createUser({ email: `someone@${domain}`, password: PASSWORD, emailVerified: true });
  await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }), 400, 'sso_required');
  // out of band: Phase Two lets a second organization hold and verify the same domain
  const pb = await kc('POST', `/realms/${REALM_A}/orgs`, { name: `Org b ${t}`, domains: [domain] }, { raw: true });
  const pbId = pb.headers.get('location').split('/').pop();
  await kc('PUT', `/admin/realms/${REALM_A}/workos/organizations/${pbId}/domains/${domain}/verified`);
  const since = new Date(Date.now() - 1000).toISOString();
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD });
  assert.ok(s.organizationId == null, 'neither organization claims the user by domain');
  const { execFileSync } = await import('node:child_process');
  const log = execFileSync('docker', ['logs', '--since', since, 'twerkos-keycloak-1'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
  const line = log.split('\n').find((l) => l.includes(`Domain ${domain} is verified by more than one organization`));
  assert.ok(line, 'the conflict is logged');
  note(`Keycloak log: ${line.replace(/^.*?WARN/, 'WARN').trim()}`);
  assert.equal(a.domains[0].state, 'verified');
  await kc('DELETE', `/admin/realms/${REALM_A}/identity-provider/instances/idp-${t}`, undefined, { ok: [204, 404] });
  save();
});

test('W-N8..N11 domain negative cases', async () => {
  const { w, raw, save } = await S.setup('W-N-domains');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Org ${t}`, domainData: [{ domain: `v-${t}.example.test`, state: 'verified' }] });
  await w.organizationDomains.createOrganizationDomain({ organizationId: o.id, domain: `d-${t}.example.test` });
  const e = await fails(() => w.organizationDomains.createOrganizationDomain({ organizationId: o.id, domain: `d-${t}.example.test` }), 409, 'domain_already_exists');
  assert.equal(e.message, 'Domain already exists for this organization.');
  const v = await fails(() => w.organizationDomains.verifyOrganizationDomain(o.domains[0].id), 400, 'domain_already_verified');
  assert.equal(v.message, 'Domain is already verified.');
  await fails(() => w.organizationDomains.createOrganizationDomain({ organizationId: 'org_01XXXXXXXXXXXXXXXXXXXXXXXX', domain: `x-${t}.example.test` }), 404, 'entity_not_found');
  for (const fn of [(id) => w.organizationDomains.getOrganizationDomain(id), (id) => w.organizationDomains.verifyOrganizationDomain(id), (id) => w.organizationDomains.deleteOrganizationDomain(id)])
    await fails(() => fn('org_domain_01XXXXXXXXXXXXXXXXXXXXXXXX'), 404, 'entity_not_found');
  const m = await raw('POST', '/organization_domains', { body: {} });
  assert.equal(m.status, 422);
  assert.deepEqual(m.body, { message: 'Validation failed', errors: [{ field: 'domain', code: 'domain must be valid domain name' }, { field: 'organization_id', code: 'organization_id must be a string' }] });
  const bad = await raw('POST', '/organization_domains', { body: { organization_id: o.id, domain: 'nope' } });
  assert.deepEqual(bad.body.errors, [{ field: 'domain', code: 'domain must be valid domain name' }]);
  save();
});

test('W10, W12 updateUser: names, metadata, external_id, locale, email_verified, password; get by external ID', async () => {
  const { um, env, save } = await S.setup('W10-W12');
  const t = tag();
  const u = await um.createUser({ email: uniqueEmail('upd'), password: PASSWORD, emailVerified: false, firstName: 'Up', lastName: 'Date', externalId: `ext-u-${t}`, metadata: { k: 'v' } });
  assert.equal(u.name, null, 'name is its own field, not first + last');
  await new Promise((r) => setTimeout(r, 20));
  const a = await um.updateUser({ userId: u.id, firstName: 'New', lastName: 'Name' });
  assert.equal(`${a.firstName} ${a.lastName}`, 'New Name');
  assert.ok(+new Date(a.updatedAt) > +new Date(u.updatedAt));
  assert.equal(+new Date(a.createdAt), +new Date(u.createdAt));
  assert.deepEqual((await um.updateUser({ userId: u.id, metadata: { a: '1', k: null } })).metadata, { a: '1' });
  assert.equal((await um.updateUser({ userId: u.id, externalId: `ext-u2-${t}` })).externalId, `ext-u2-${t}`);
  assert.equal((await um.getUserByExternalId(`ext-u2-${t}`)).id, u.id);
  assert.equal((await um.updateUser({ userId: u.id, locale: 'fr' })).locale, 'fr');
  assert.equal((await um.updateUser({ userId: u.id, emailVerified: true })).emailVerified, true);
  const before = await um.getUser(u.id);
  assert.equal(+new Date((await um.updateUser({ userId: u.id })).updatedAt), +new Date(before.updatedAt), 'an empty update changes nothing');
  const pw = `Changed-${t}-password`;
  await um.updateUser({ userId: u.id, password: pw });
  await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }), 400, 'invalid_credentials');
  assert.equal((await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: pw })).user.id, u.id);
  save();
});

test('W11 email change: unverified unless vouched for; the new address signs in, the old one does not', async () => {
  const { um, env, save } = await S.setup('W11');
  const u = await newUser(um);
  const next = uniqueEmail('changed');
  const c = await um.updateUser({ userId: u.id, email: next });
  assert.equal(c.email, next);
  assert.equal(c.emailVerified, false);
  await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD }), 400, 'invalid_credentials');
  await fails(() => um.authenticateWithPassword({ clientId: env.clientId, email: next, password: PASSWORD }), 403, 'email_verification_required');
  const again = uniqueEmail('changed2');
  const c2 = await um.updateUser({ userId: u.id, email: again, emailVerified: true });
  assert.equal(c2.emailVerified, true);
  assert.equal((await um.authenticateWithPassword({ clientId: env.clientId, email: again, password: PASSWORD })).user.email, again);
  assert.deepEqual((await um.listUsers({ email: next })).data, []);
  save();
});

test('W13 deleteUser: 200, then gone with memberships, sessions and every row of the extension', async () => {
  const { w, um, env, raw, save } = await S.setup('W13');
  const o = await w.organizations.createOrganization({ name: `Org ${tag()}` });
  const u = await newUser(um);
  const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id });
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD });
  await um.createMagicAuth({ email: u.email });
  await um.createPasswordReset({ email: u.email });
  const kcId = await kcUserId(REALM_A, u.email);
  const count = () => +sql(`select (select count(*) from wos_session where user_id='${kcId}') + (select count(*) from wos_one_time_code where user_id='${kcId}') + (select count(*) from wos_password_reset where user_id='${kcId}') + (select count(*) from wos_id_map where internal_id like '%:${kcId}')`);
  assert.ok(count() >= 4);
  const del = await raw('DELETE', `/user_management/users/${u.id}`);
  assert.equal(del.status, 200);
  assert.equal(del.body, '');
  await fails(() => um.getUser(u.id), 404, 'entity_not_found');
  await fails(() => um.deleteUser(u.id), 404, 'entity_not_found');
  const e = await fails(() => um.getOrganizationMembership(m.id), 404, 'entity_not_found');
  assert.match(e.message, /^UserOrganizationMembership not found: '/);
  await fails(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s.refreshToken }), 400, 'invalid_grant');
  assert.equal(count(), 0);
  assert.equal(await kcUserId(REALM_A, u.email), undefined);
  save();
});

test('W-N12..N16 user negative cases', async () => {
  const { um, raw, save } = await S.setup('W-N-users');
  const t = tag();
  const u = await newUser(um), other = await um.createUser({ email: uniqueEmail('other'), externalId: `ext-o-${t}` });
  const e1 = await fails(() => um.updateUser({ userId: u.id, email: other.email }), 400, 'email_not_available');
  assert.equal(e1.message, 'This email is not available.');
  const e2 = await raw('PUT', `/user_management/users/${u.id}`, { body: { email: 'nope' } });
  assert.equal(e2.status, 422);
  assert.deepEqual(e2.body, { code: 'invalid_request_parameters', message: 'Validation failed', errors: [{ code: 'email_required', message: 'Email must be a valid email address.' }] });
  const e3 = await fails(() => um.updateUser({ userId: u.id, externalId: `ext-o-${t}` }), 400, 'external_id_already_used');
  assert.equal(e3.message, 'The external_id provided has already been assigned to another user.');
  await fails(() => um.updateUser({ userId: 'user_01XXXXXXXXXXXXXXXXXXXXXXXX', firstName: 'x' }), 404, 'entity_not_found');
  await fails(() => um.deleteUser('user_01XXXXXXXXXXXXXXXXXXXXXXXX'), 404, 'entity_not_found');
  await fails(() => um.getUserByExternalId(`nope-${t}`), 404, 'entity_not_found');
  const e5 = await raw('PUT', `/user_management/users/${u.id}`, { body: { password: 'short' } });
  assert.equal(e5.status, 400);
  assert.equal(e5.body.code, 'password_strength_error');
  assert.equal(e5.body.errors[0].code, 'password_too_short');
  const e6 = await raw('PUT', `/user_management/users/${u.id}`, { body: { metadata: { k: 'v'.repeat(700) } } });
  assert.deepEqual(e6.body.errors, [{ code: 'metadata_required', message: 'metadata must have no values exceeding 600 characters in length.' }]);
  assert.equal((await um.getUser(u.id)).email, u.email, 'refused updates changed nothing');
  save();
});

test('W14, W15 createOrganizationMembership: default role, given role, object fields; an existing one is returned, an inactive one reactivated', async () => {
  const { w, um, save } = await S.setup('W14-W15');
  const o = await w.organizations.createOrganization({ name: `Org ${tag()}` });
  const u = await newUser(um), v = await newUser(um);
  const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id });
  assert.match(m.id, /^om_[0-9A-Z]{26}$/);
  assert.equal(m.status, 'active');
  assert.deepEqual(m.role, { slug: 'member' });
  assert.deepEqual(m.roles, [{ slug: 'member' }]);
  assert.equal(m.organizationName, o.name);
  assert.equal(m.userId, u.id);
  assert.equal(m.organizationId, o.id);
  assert.ok(Math.abs(Date.now() - new Date(m.createdAt)) < 60000);
  const again = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id });
  assert.equal(again.id, m.id, 'creating an existing membership returns it');
  assert.equal(+new Date(again.updatedAt), +new Date(m.updatedAt));
  const a = await um.createOrganizationMembership({ organizationId: o.id, userId: v.id, roleSlug: 'admin' });
  assert.deepEqual(a.role, { slug: 'admin' });
  await um.deactivateOrganizationMembership(a.id);
  const re = await um.createOrganizationMembership({ organizationId: o.id, userId: v.id });
  assert.equal(re.id, a.id);
  assert.equal(re.status, 'active');
  assert.deepEqual(re.role, { slug: 'member' }, 'reactivated with the default role');
  // Phase Two sees the member with the role
  const p2 = (await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(o.name)}`))[0];
  const roles = await kc('GET', `/realms/${REALM_A}/users/${await kcUserId(REALM_A, u.email)}/orgs/${p2.id}/roles`);
  assert.ok(roles.some((r) => r.name === 'member'));
  save();
});

test('W16 updateOrganizationMembership (role, several roles) and deleteOrganizationMembership', async () => {
  const { w, um, env, raw, save } = await S.setup('W16');
  const o = await w.organizations.createOrganization({ name: `Org ${tag()}` });
  const u = await newUser(um);
  const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id });
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD });
  assert.equal(claims(s.accessToken).role, 'member');
  await new Promise((r) => setTimeout(r, 20));
  const up = await um.updateOrganizationMembership(m.id, { roleSlug: 'admin' });
  assert.deepEqual(up.roles, [{ slug: 'admin' }]);
  assert.ok(+new Date(up.updatedAt) > +new Date(m.updatedAt));
  const both = await um.updateOrganizationMembership(m.id, { roleSlugs: ['member', 'admin'] });
  assert.deepEqual(both.roles, [{ slug: 'admin' }, { slug: 'member' }], 'by priority');
  assert.deepEqual(both.role, { slug: 'admin' });
  const del = await raw('DELETE', `/user_management/organization_memberships/${m.id}`);
  assert.equal(del.status, 200);
  assert.equal(del.body, '');
  await fails(() => um.getOrganizationMembership(m.id), 404, 'entity_not_found');
  await fails(() => um.deleteOrganizationMembership(m.id), 404, 'entity_not_found');
  // the session of the former member: naming the organization fails, naming none drops it (D-24)
  await fails(() => um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s.refreshToken, organizationId: o.id }), 400, 'organization_membership_not_found');
  const r = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s.refreshToken });
  assert.ok(r.organizationId == null);
  save();
});

test('W17 deleteConnection removes the identity provider', async () => {
  const { w, save } = await S.setup('W17');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Org ${t}`, domainData: [{ domain: `conn-${t}.example.test`, state: 'verified' }] });
  const p2 = (await kc('GET', `/realms/${REALM_A}/orgs?search=${encodeURIComponent(o.name)}`))[0];
  await kc('POST', `/admin/realms/${REALM_A}/identity-provider/instances`, { alias: `del-${t}`, displayName: `Del ${t}`, providerId: 'oidc', enabled: true, hideOnLogin: true,
    config: { authorizationUrl: 'https://idp.invalid/auth', tokenUrl: 'https://idp.invalid/token', clientId: 'x', clientSecret: 'x', 'home.idp.discovery.org': p2.id } });
  const list = await w.sso.listConnections({ organizationId: o.id });
  assert.equal(list.data.length, 1);
  const c = list.data[0];
  assert.equal(c.name, `Del ${t}`);
  assert.equal((await w.sso.getConnection(c.id)).id, c.id);
  await w.sso.deleteConnection(c.id);
  await fails(() => w.sso.getConnection(c.id), 404, 'entity_not_found');
  assert.deepEqual((await w.sso.listConnections({ organizationId: o.id })).data, []);
  await kc('GET', `/admin/realms/${REALM_A}/identity-provider/instances/del-${t}`, undefined, { ok: [404] });
  await fails(() => w.sso.deleteConnection(c.id), 404, 'entity_not_found');
  await fails(() => w.sso.deleteConnection('conn_01XXXXXXXXXXXXXXXXXXXXXXXX'), 404, 'entity_not_found');
  save();
});

test('W-N17..N21 membership negative cases', async () => {
  const { w, um, raw, save } = await S.setup('W-N-memberships');
  const o = await w.organizations.createOrganization({ name: `Org ${tag()}` });
  const u = await newUser(um);
  const e1 = await fails(() => um.createOrganizationMembership({ organizationId: o.id, userId: u.id, roleSlug: 'no-such-role' }), 422, 'invalid_role');
  assert.equal(e1.message, 'The role is invalid.');
  assert.equal((await um.listOrganizationMemberships({ userId: u.id })).data.length, 0, 'the refused create made no membership');
  const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id });
  const e2 = await raw('PUT', `/user_management/organization_memberships/${m.id}`, { body: { role_slug: 'admin', role_slugs: ['admin'] } });
  assert.equal(e2.status, 422);
  assert.deepEqual(e2.body, { code: 'invalid_request_parameters', message: 'The role_slug parameter cannot be used when role_slugs is provided.' });
  await fails(() => um.updateOrganizationMembership(m.id, { roleSlugs: [] }), 422, 'invalid_role');
  await fails(() => um.updateOrganizationMembership(m.id, { roleSlug: 'no-such-role' }), 422, 'invalid_role');
  const e3 = await raw('POST', '/user_management/organization_memberships', { body: { organization_id: o.id, user_id: 'user_01XXXXXXXXXXXXXXXXXXXXXXXX' } });
  assert.equal(e3.status, 404);
  assert.deepEqual(e3.body, { code: 'entities_not_found', ids: ['user_01XXXXXXXXXXXXXXXXXXXXXXXX', o.id], message: 'Multiple resources not found.' });
  await fails(() => um.createOrganizationMembership({ organizationId: 'org_01XXXXXXXXXXXXXXXXXXXXXXXX', userId: u.id }), 404, 'entity_not_found');
  const e4 = await raw('POST', '/user_management/organization_memberships', { body: {} });
  assert.equal(e4.status, 422);
  assert.deepEqual(e4.body.errors, [{ code: 'user_id_string_required', message: 'User Id must be a non-empty string.' }, { code: 'organization_id_string_required', message: 'Organization Id must be a non-empty string.' }]);
  const e5 = await raw('GET', '/user_management/organization_memberships');
  assert.equal(e5.status, 400);
  assert.deepEqual(e5.body, { message: 'At least one of organization_id or user_id must be provided.', code: 'missing_user_id_or_organization_id' });
  for (const fn of [() => um.updateOrganizationMembership('om_01XXXXXXXXXXXXXXXXXXXXXXXX', { roleSlug: 'member' }), () => um.deleteOrganizationMembership('om_01XXXXXXXXXXXXXXXXXXXXXXXX'), () => um.getOrganizationMembership('om_01XXXXXXXXXXXXXXXXXXXXXXXX')])
    await fails(fn, 404, 'entity_not_found');
  assert.deepEqual((await um.getOrganizationMembership(m.id)).roles, [{ slug: 'member' }]);
  save();
});
