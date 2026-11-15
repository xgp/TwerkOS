// Fixtures on the emulator go through its WorkOS API.
import { PASSWORD } from './env.mjs';

export function emulatorFixtures(workos) {
  const fx = {
    async user({ email, password = PASSWORD, verified = true }) {
      const u = await workos.userManagement.createUser({ email, password, emailVerified: verified });
      return { id: u.id, email };
    },
    async org(name, { domains = [] } = {}) {
      const o = await workos.organizations.createOrganization({ name, domainData: domains.map((domain) => ({ domain, state: 'verified' })) });
      return { id: o.id, name };
    },
    async member(org, user, role = 'member') {
      await workos.userManagement.createOrganizationMembership({ organizationId: org.id, userId: user.id, roleSlug: role });
    },
    async removeMember(org, user) {
      const ms = await workos.userManagement.listOrganizationMemberships({ userId: user.id, organizationId: org.id });
      for (const m of ms.data) await workos.userManagement.deleteOrganizationMembership(m.id);
    },
    async disable() { throw new Error('not available on the emulator'); },
    async setRole(org, user, role) {
      const ms = await workos.userManagement.listOrganizationMemberships({ userId: user.id, organizationId: org.id });
      await workos.userManagement.updateOrganizationMembership(ms.data[0].id, { roleSlug: role });
    },
    async orgPublicId(_w, org) { return org.id; },
    async userPublicId(_w, user) { return user.id; },
  };
  return fx;
}
