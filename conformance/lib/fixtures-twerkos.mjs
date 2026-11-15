// Fixtures on this stack are configured by hand through the Keycloak and Phase Two admin APIs,
// as the scope allows (organizations, memberships and users are not created through the WorkOS API).
import { kc, idFromLocation, createUser } from '../../stack/setup/kc.mjs';
import { PASSWORD } from './env.mjs';

export function twerkosFixtures(e) {
  const realm = e.realm;
  const O = `/realms/${realm}/orgs`;
  const fx = {
    async user({ email, password = PASSWORD, verified = true, enabled = true }) {
      const id = await createUser(realm, { email, password, verified, enabled });
      return { kcId: id, email };
    },
    async org(name, { domains = [], requireSso = false } = {}) {
      const id = await idFromLocation('POST', O, { name, displayName: name, domains, attributes: requireSso ? { 'workos.require_sso': ['true'] } : {} });
      for (const r of ['admin', 'member']) await kc('POST', `${O}/${id}/roles`, { name: r }, { ok: [201, 409] });
      for (const d of domains) await kc('PUT', `/realms/${realm}/workos/admin/organizations/${id}/domains/${d}/verified`);
      return { kcId: id, name };
    },
    async member(org, user, role = 'member') {
      await kc('PUT', `${O}/${org.kcId}/members/${user.kcId}`, undefined, { ok: [201, 204, 409] });
      await kc('PUT', `${O}/${org.kcId}/roles/${role}/users/${user.kcId}`, undefined, { ok: [201, 204] });
    },
    async removeMember(org, user) { await kc('DELETE', `${O}/${org.kcId}/members/${user.kcId}`, undefined, { ok: [204, 404] }); },
    async disable(user) { await kc('PUT', `/admin/realms/${realm}/users/${user.kcId}`, { enabled: false }); },
    async setRole(org, user, role) {
      for (const r of ['admin', 'member']) await kc('DELETE', `${O}/${org.kcId}/roles/${r}/users/${user.kcId}`, undefined, { ok: [204, 404] });
      await kc('PUT', `${O}/${org.kcId}/roles/${role}/users/${user.kcId}`, undefined, { ok: [201, 204] });
    },
    /** Public organization ID as the API shows it. */
    async orgPublicId(workos, org, user) {
      const ms = await workos.userManagement.listOrganizationMemberships({ userId: await fx.userPublicId(workos, user) });
      return ms.data.find((m) => m.organizationName === org.name)?.organizationId;
    },
    async userPublicId(workos, user) {
      const l = await workos.userManagement.listUsers({ email: user.email });
      return l.data[0]?.id;
    },
    async setAccessTokenSeconds() { /* fixed at 300 s */ },
  };
  return fx;
}
