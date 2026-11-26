// R1–R7 and their negative cases (docs/next-scope-criteria.md §3), through the unchanged SDK.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { environment, PASSWORD } from '../lib/env.mjs';
import { suite, fails, tag, newUser, kc, kcUserId, claims } from '../lib/suite.mjs';

const S = suite('roles');
const P2_ADMIN_ROLES = ['view-organization', 'manage-organization', 'view-members', 'manage-members', 'view-roles', 'manage-roles', 'view-invitations', 'manage-invitations', 'view-identity-providers', 'manage-identity-providers', 'delete-organization'];
const p2org = async (name, realm = 'env-a') => (await kc('GET', `/realms/${realm}/orgs?search=${encodeURIComponent(name)}`))[0];
const p2roles = async (id, realm = 'env-a') => (await kc('GET', `/realms/${realm}/orgs/${id}/roles`)).map((r) => r.name);

test('R1 an environment role is a marked Keycloak realm role, mirrored into every organization, old and new, made here or in Phase Two', async () => {
  const { w, save } = await S.setup('R1');
  const t = tag();
  const before = await w.organizations.createOrganization({ name: `Before ${t}` });
  const role = await w.authorization.createEnvironmentRole({ slug: `auditor-${t}`, name: 'Auditor', description: 'Reads everything' });
  assert.match(role.id, /^role_/);
  assert.equal(role.type, 'EnvironmentRole');
  assert.deepEqual(role.permissions, []);
  const realmRole = await kc('GET', `/admin/realms/env-a/roles/auditor-${t}`);
  assert.deepEqual(realmRole.attributes['workos.role'], ['true']);
  assert.deepEqual(realmRole.attributes['workos.name'], ['Auditor']);
  assert.equal(realmRole.description, 'Reads everything');
  assert.ok((await p2roles((await p2org(before.name)).id)).includes(`auditor-${t}`), 'mirrored into an existing organization');
  const after = await w.organizations.createOrganization({ name: `After ${t}` });
  assert.ok((await p2roles((await p2org(after.name)).id)).includes(`auditor-${t}`), 'mirrored into an organization created later through this API');
  // an organization made in Phase Two gets the environment roles through the listener
  const made = await kc('POST', '/realms/env-a/orgs', { name: `P2 ${t}` }, { raw: true });
  const p2id = made.headers.get('location').split('/').pop();
  const names = await p2roles(p2id);
  assert.ok(names.includes(`auditor-${t}`) && names.includes('member') && names.includes('admin'), 'mirrored into an organization made in Phase Two');
  save();
});

test('R2 environment roles: list, get, update, set and add permissions; permission slugs are role attributes', async () => {
  const { w, save } = await S.setup('R2');
  const t = tag();
  await w.authorization.createPermission({ slug: `reports:read-${t}`, name: 'Read reports' });
  await w.authorization.createPermission({ slug: `reports:write-${t}`, name: 'Write reports' });
  const r = await w.authorization.createEnvironmentRole({ slug: `reporter-${t}`, name: 'Reporter' });
  const list = await w.authorization.listEnvironmentRoles();
  const slugs = list.data.map((x) => x.slug);
  assert.ok(slugs.includes(`reporter-${t}`) && slugs.includes('member') && slugs.includes('admin'));
  assert.equal(slugs[slugs.length - 1], 'member', 'the default role is listed last (lowest priority)');
  assert.equal((await w.authorization.getEnvironmentRole(`reporter-${t}`)).id, r.id);
  await new Promise((x) => setTimeout(x, 20));
  const up = await w.authorization.updateEnvironmentRole(`reporter-${t}`, { name: 'Reporter (updated)', description: 'updated' });
  assert.equal(up.name, 'Reporter (updated)');
  assert.equal(up.description, 'updated');
  assert.ok(+new Date(up.updatedAt) > +new Date(r.updatedAt));
  const set = await w.authorization.setEnvironmentRolePermissions(`reporter-${t}`, { permissions: [`reports:read-${t}`] });
  assert.deepEqual(set.permissions, [`reports:read-${t}`]);
  const add = await w.authorization.addEnvironmentRolePermission(`reporter-${t}`, { permissionSlug: `reports:write-${t}` });
  assert.deepEqual(add.permissions, [`reports:read-${t}`, `reports:write-${t}`]);
  assert.deepEqual((await kc('GET', `/admin/realms/env-a/roles/reporter-${t}`)).attributes['workos.permissions'], [`reports:read-${t}`, `reports:write-${t}`]);
  save();
});

test('R3 permissions: create, list, get, update, delete (taken off every role)', async () => {
  const { w, raw, save } = await S.setup('R3');
  const t = tag();
  const p = await w.authorization.createPermission({ slug: `files:read-${t}`, name: 'Read files', description: 'd' });
  assert.match(p.id, /^permission_/);
  assert.equal(p.system, false);
  const p2 = await w.authorization.createPermission({ slug: `files:tmp-${t}`, name: 'Temp' });
  assert.equal((await w.authorization.getPermission(`files:read-${t}`)).id, p.id);
  assert.equal((await w.authorization.updatePermission(`files:tmp-${t}`, { name: 'Temp 2', description: 'x' })).name, 'Temp 2');
  const all = await (await w.authorization.listPermissions()).autoPagination();
  assert.ok(all.some((x) => x.slug === `files:read-${t}`) && all.some((x) => x.slug === `files:tmp-${t}`));
  const o = await w.organizations.createOrganization({ name: `Org ${t}` });
  await w.authorization.createEnvironmentRole({ slug: `filer-${t}`, name: 'Filer' });
  await w.authorization.setEnvironmentRolePermissions(`filer-${t}`, { permissions: [`files:read-${t}`, `files:tmp-${t}`] });
  await w.authorization.createOrganizationRole(o.id, { slug: `org-filer-${t}`, name: 'Org filer' });
  await w.authorization.setOrganizationRolePermissions(o.id, `org-filer-${t}`, { permissions: [`files:read-${t}`, `files:tmp-${t}`] });
  const del = await raw('DELETE', `/authorization/permissions/${encodeURIComponent(`files:tmp-${t}`)}`);
  assert.equal(del.status, 204);
  assert.deepEqual((await w.authorization.getEnvironmentRole(`filer-${t}`)).permissions, [`files:read-${t}`]);
  assert.deepEqual((await w.authorization.getOrganizationRole(o.id, `org-filer-${t}`)).permissions, [`files:read-${t}`]);
  await fails(() => w.authorization.getPermission(`files:tmp-${t}`), 404, 'entity_not_found');
  await fails(() => w.authorization.deletePermission(`files:tmp-${t}`), 404, 'entity_not_found');
  assert.equal(p2.slug, `files:tmp-${t}`);
  save();
});

test('R4 organization roles: create, list (environment roles first), get, update, permissions, delete; legacy route', async () => {
  const { w, raw, save } = await S.setup('R4');
  const t = tag();
  await w.authorization.createPermission({ slug: `desk:use-${t}`, name: 'Use desk' });
  await w.authorization.createPermission({ slug: `desk:book-${t}`, name: 'Book desk' });
  const o = await w.organizations.createOrganization({ name: `Org ${t}` });
  const r = await w.authorization.createOrganizationRole(o.id, { slug: `org-desk-${t}`, name: 'Desk', description: 'x' });
  assert.equal(r.type, 'OrganizationRole');
  assert.match(r.id, /^role_/);
  const list = await w.authorization.listOrganizationRoles(o.id);
  const types = list.data.map((x) => x.type);
  assert.equal(types.lastIndexOf('EnvironmentRole'), types.indexOf('OrganizationRole') - 1, 'environment roles come first');
  assert.deepEqual(list.data.filter((x) => x.type === 'OrganizationRole').map((x) => x.slug), [`org-desk-${t}`]);
  assert.equal((await w.authorization.getOrganizationRole(o.id, `org-desk-${t}`)).id, r.id);
  assert.equal((await w.authorization.getOrganizationRole(o.id, 'admin')).type, 'EnvironmentRole', 'an environment role reads through the organization');
  assert.equal((await w.authorization.updateOrganizationRole(o.id, `org-desk-${t}`, { name: 'Desk 2' })).name, 'Desk 2');
  assert.deepEqual((await w.authorization.setOrganizationRolePermissions(o.id, `org-desk-${t}`, { permissions: [`desk:use-${t}`, `desk:book-${t}`] })).permissions, [`desk:use-${t}`, `desk:book-${t}`]);
  await w.authorization.removeOrganizationRolePermission(o.id, `org-desk-${t}`, { permissionSlug: `desk:book-${t}` });
  assert.deepEqual((await w.authorization.addOrganizationRolePermission(o.id, `org-desk-${t}`, { permissionSlug: `desk:book-${t}` })).permissions, [`desk:use-${t}`, `desk:book-${t}`]);
  const legacy = await raw('GET', `/organizations/${o.id}/roles`);
  assert.equal(legacy.status, 200);
  assert.ok(legacy.body.data.some((x) => x.slug === `org-desk-${t}`) && legacy.body.data.every((x) => !('resource_type_slug' in x)));
  // it is a Phase Two organization role; its permissions are this extension's
  assert.ok((await p2roles((await p2org(o.name)).id)).includes(`org-desk-${t}`));
  await w.authorization.deleteOrganizationRole(o.id, `org-desk-${t}`);
  await fails(() => w.authorization.getOrganizationRole(o.id, `org-desk-${t}`), 404, 'entity_not_found');
  assert.ok(!(await p2roles((await p2org(o.name)).id)).includes(`org-desk-${t}`));
  save();
});

test('R5, R6 a membership with several roles: role, roles and the union of permissions in the token; changes show on refresh', async () => {
  const { w, um, env, save } = await S.setup('R5-R6');
  const t = tag();
  for (const p of ['a', 'b', 'c']) await w.authorization.createPermission({ slug: `multi:${p}-${t}`, name: p });
  await w.authorization.createEnvironmentRole({ slug: `first-${t}`, name: 'First' });
  await w.authorization.setEnvironmentRolePermissions(`first-${t}`, { permissions: [`multi:a-${t}`, `multi:b-${t}`] });
  const o = await w.organizations.createOrganization({ name: `Org ${t}` });
  await w.authorization.createOrganizationRole(o.id, { slug: `org-second-${t}`, name: 'Second' });
  await w.authorization.setOrganizationRolePermissions(o.id, `org-second-${t}`, { permissions: [`multi:b-${t}`, `multi:c-${t}`] });
  const u = await newUser(um);
  const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id, roleSlugs: [`org-second-${t}`, `first-${t}`] });
  assert.deepEqual(m.roles, [{ slug: `first-${t}` }, { slug: `org-second-${t}` }]);
  assert.deepEqual(m.role, { slug: `first-${t}` });
  const s = await um.authenticateWithPassword({ clientId: env.clientId, email: u.email, password: PASSWORD });
  const c = claims(s.accessToken);
  assert.equal(c.role, `first-${t}`);
  assert.deepEqual(c.roles, [`first-${t}`, `org-second-${t}`]);
  assert.deepEqual(c.permissions, [`multi:a-${t}`, `multi:b-${t}`, `multi:c-${t}`]);
  assert.equal(c.org_id, o.id);
  // R6: role and permission changes reach the next token without signing in again
  await um.updateOrganizationMembership(m.id, { roleSlug: `org-second-${t}` });
  await w.authorization.removeOrganizationRolePermission(o.id, `org-second-${t}`, { permissionSlug: `multi:c-${t}` });
  const r = await um.authenticateWithRefreshToken({ clientId: env.clientId, refreshToken: s.refreshToken });
  const c2 = claims(r.accessToken);
  assert.equal(c2.role, `org-second-${t}`);
  assert.deepEqual(c2.roles, [`org-second-${t}`]);
  assert.deepEqual(c2.permissions, [`multi:b-${t}`]);
  assert.equal(c2.sid, c.sid);
  save();
});

test('R7 the default role goes to memberships created without one, and can be changed per environment', async () => {
  const { w, um, env, save } = await S.setup('R7', 'env-b');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Org ${t}` });
  const u = await newUser(um), v = await newUser(um);
  assert.deepEqual((await um.createOrganizationMembership({ organizationId: o.id, userId: u.id })).role, { slug: 'member' });
  await w.authorization.createEnvironmentRole({ slug: `guest-${t}`, name: 'Guest' });
  await kc('PUT', '/realms/env-b/workos/admin/environment', { hostname: 'env-b.localhost', origin: 'https://env-b.localhost:8443', 'workos.default_role': `guest-${t}` });
  try {
    assert.deepEqual((await um.createOrganizationMembership({ organizationId: o.id, userId: v.id })).role, { slug: `guest-${t}` });
    const inv = await um.sendInvitation({ email: `invitee-${t}@example.test`, organizationId: o.id });
    assert.equal(inv.roleSlug, `guest-${t}`);
  } finally {
    await kc('PUT', '/realms/env-b/workos/admin/environment', { hostname: 'env-b.localhost', origin: 'https://env-b.localhost:8443', 'workos.default_role': null });
  }
  assert.equal(env.name, 'env-b');
  save();
});

test('R-N1..N6, N8, N9 role and permission negative cases', async () => {
  const { w, um, raw, save } = await S.setup('R-N');
  const t = tag();
  const o = await w.organizations.createOrganization({ name: `Org ${t}` }), other = await w.organizations.createOrganization({ name: `Other ${t}` });
  await w.authorization.createEnvironmentRole({ slug: `dup-${t}`, name: 'Dup' });
  await w.authorization.createOrganizationRole(o.id, { slug: `org-dup-${t}`, name: 'Dup' });
  await w.authorization.createPermission({ slug: `dup:p-${t}`, name: 'Dup' });
  // N1 duplicates
  assert.equal((await fails(() => w.authorization.createEnvironmentRole({ slug: `dup-${t}`, name: 'Dup' }), 409, 'role_slug_conflict')).message, 'Role slug already in use');
  await fails(() => w.authorization.createOrganizationRole(o.id, { slug: `org-dup-${t}`, name: 'Dup' }), 409, 'organization_role_slug_conflict');
  assert.equal((await fails(() => w.authorization.createPermission({ slug: `dup:p-${t}`, name: 'Dup' }), 409, 'permission_slug_conflict')).message, 'Permission slug already in use.');
  // N2 invalid slugs, with the captured sentences
  const s1 = await raw('POST', '/authorization/roles', { body: { slug: 'Bad Slug', name: 'x' } });
  assert.deepEqual(s1.body, { message: 'Validation failed', errors: [{ field: 'slug', code: 'Slug must contain only lowercase letters, numbers, hyphens and underscores, and cannot have leading, trailing, or consecutive separators.' }] });
  const s2 = await raw('POST', `/authorization/organizations/${o.id}/roles`, { body: { slug: `capture-${t}`, name: 'x' } });
  assert.equal(s2.status, 422);
  assert.equal(s2.body.errors[0].code, "Slug must be prefixed with 'org-', contain only lowercase letters, numbers, hyphens and underscores, and cannot have leading, trailing, or consecutive separators.");
  const s3 = await raw('POST', '/authorization/permissions', { body: { slug: 'Not A Slug!', name: 'x' } });
  assert.equal(s3.body.errors[0].code, 'Slug must contain only lowercase letters, numbers, hyphens, underscores, colons, periods, and asterisks, and cannot have leading, trailing, or consecutive separators.');
  // N3 unknown permission on a role
  const e3 = await fails(() => w.authorization.addEnvironmentRolePermission(`dup-${t}`, { permissionSlug: `nope:${t}` }), 422, 'invalid_permission_slug');
  assert.equal(e3.message, `Permission not found: 'nope:${t}'.`);
  await fails(() => w.authorization.setOrganizationRolePermissions(o.id, `org-dup-${t}`, { permissions: [`dup:p-${t}`, `nope:${t}`] }), 422, 'invalid_permission_slug');
  assert.deepEqual((await w.authorization.getOrganizationRole(o.id, `org-dup-${t}`)).permissions, [], 'the refused set changed nothing');
  // N4 an organization role does not exist for another organization
  assert.match((await fails(() => w.authorization.getOrganizationRole(other.id, `org-dup-${t}`), 404, 'entity_not_found')).message, /^Organization Role not found: '/);
  const u = await newUser(um);
  await fails(() => um.createOrganizationMembership({ organizationId: other.id, userId: u.id, roleSlug: `org-dup-${t}` }), 422, 'invalid_role');
  // N5 environment roles are not changed or deleted through the organization routes
  await fails(() => w.authorization.updateOrganizationRole(o.id, `dup-${t}`, { name: 'nope' }), 404, 'entity_not_found');
  await fails(() => w.authorization.deleteOrganizationRole(o.id, `dup-${t}`), 404, 'entity_not_found');
  await fails(() => w.authorization.getEnvironmentRole(`nope-${t}`), 404, 'entity_not_found');
  await fails(() => w.authorization.getPermission(`nope:${t}`), 404, 'entity_not_found');
  // N6 a role that members hold cannot be deleted
  const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id, roleSlug: `org-dup-${t}` });
  const e6 = await fails(() => w.authorization.deleteOrganizationRole(o.id, `org-dup-${t}`), 409, 'role_has_assignments');
  assert.equal(e6.message, `Role 'org-dup-${t}' cannot be deleted because it has user role assignments.`);
  assert.deepEqual((await um.getOrganizationMembership(m.id)).role, { slug: `org-dup-${t}` });
  // N8 Phase Two's eleven administrative roles are never WorkOS roles, even when a member holds them
  const p2 = await p2org(o.name), kcId = await kcUserId('env-a', u.email);
  await kc('PUT', `/realms/env-a/orgs/${p2.id}/roles/manage-members/users/${kcId}`, undefined, { ok: [201, 204] });
  assert.deepEqual((await um.getOrganizationMembership(m.id)).roles, [{ slug: `org-dup-${t}` }]);
  const listed = (await w.authorization.listOrganizationRoles(o.id)).data.map((r) => r.slug);
  for (const r of P2_ADMIN_ROLES) assert.ok(!listed.includes(r), r);
  await fails(() => um.updateOrganizationMembership(m.id, { roleSlug: 'manage-members' }), 422, 'invalid_role');
  await fails(() => w.authorization.getOrganizationRole(o.id, 'manage-members'), 404, 'entity_not_found');
  // N9 Fine-Grained Authorization routes are out of scope
  for (const [method, path] of [['GET', '/authorization/resources'], ['POST', `/authorization/organization_memberships/${m.id}/check`], ['GET', `/authorization/organization_memberships/${m.id}/role_assignments`], ['DELETE', '/authorization/roles/member']]) {
    const r = await raw(method, path, method === 'POST' ? { body: {} } : {});
    assert.equal(r.status, 501, `${method} ${path}`);
    assert.equal(r.body.code, 'unsupported_operation');
  }
  save();
});

test('R-N7 with several roles disabled for the environment, role_slugs is refused as real WorkOS refuses it', async () => {
  const { w, um, save } = await S.setup('R-N7', 'env-b');
  const o = await w.organizations.createOrganization({ name: `Org ${tag()}` });
  const u = await newUser(um);
  await kc('PUT', '/realms/env-b/workos/admin/environment', { hostname: 'env-b.localhost', origin: 'https://env-b.localhost:8443', 'workos.multiple_roles': 'false' });
  try {
    const e = await fails(() => um.createOrganizationMembership({ organizationId: o.id, userId: u.id, roleSlugs: ['member', 'admin'] }), 422, 'multiple_roles_not_enabled');
    assert.equal(e.message, 'Multiple roles is not enabled for this environment.');
    const m = await um.createOrganizationMembership({ organizationId: o.id, userId: u.id, roleSlug: 'admin' });
    await fails(() => um.updateOrganizationMembership(m.id, { roleSlugs: ['member', 'admin'] }), 422, 'multiple_roles_not_enabled');
  } finally {
    await kc('PUT', '/realms/env-b/workos/admin/environment', { hostname: 'env-b.localhost', origin: 'https://env-b.localhost:8443', 'workos.multiple_roles': null });
  }
  save();
});
