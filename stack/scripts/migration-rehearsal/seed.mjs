// Migration rehearsal (plan §10), step 1: the WorkOS emulator's seed and the password CSV.
//   node stack/scripts/migration-rehearsal/seed.mjs
// Writes local/migration-rehearsal/{seed.json,passwords.csv,fixture.json} (untracked: the CSV holds
// password hashes, if only of rehearsal users).
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..');
const out = path.join(root, 'local/migration-rehearsal');
fs.mkdirSync(out, { recursive: true });

import { DIRECTORY, DIR_KEY, DIR_ONLY, DIR_USERS, HASHED, KEY, MFA_USER, USERS, WITH_PASSWORD, email, oktaId, password } from './fixture.mjs';

const pad = (n) => String(n).padStart(2, '0');

const users = [];
for (let i = 0; i < USERS; i++) {
  const u = { email: email(i), first_name: 'User', last_name: pad(i), email_verified: true };
  if (i < WITH_PASSWORD) u.password = password(i);
  if (i === MFA_USER) u.totp = true;
  users.push(u);
}
const membersOf = (lo, hi, extra = []) => {
  const m = [];
  for (let i = lo; i < hi; i++) m.push({ email: email(i), role: 'member', status: 'active' });
  return m.concat(extra);
};
const seed = {
  apiKeys: { [KEY]: { environment: 'rehearsal' } },
  permissions: [
    { slug: 'widgets:read', name: 'Read widgets' },
    { slug: 'widgets:write', name: 'Write widgets' },
  ],
  roles: [
    { slug: 'admin', name: 'Admin', permissions: ['widgets:read', 'widgets:write'] },
    { slug: 'member', name: 'Member', permissions: ['widgets:read'] },
  ],
  users,
  organizations: [
    {
      name: 'Acme Rehearsal',
      external_id: 'acme-r',
      domains: [{ domain: 'acme-r.test', state: 'verified' }],
      // u03 is an inactive member; u00 is an admin
      memberships: membersOf(0, 20).map((m) =>
        m.email === email(3) ? { ...m, status: 'inactive' } : m.email === email(0) ? { ...m, role: 'admin' } : m),
    },
    {
      name: 'Globex Rehearsal',
      domains: [{ domain: 'globex-r.test', state: 'verified' }],
      // u01 and u02 are in two organizations
      memberships: membersOf(20, 35, [
        { email: email(1), role: 'member', status: 'active' },
        { email: email(2), role: 'admin', status: 'active' },
      ]),
    },
    {
      name: 'Initech Rehearsal',
      domains: [{ domain: 'initech-r.test', state: 'verified' }],
      memberships: membersOf(35, 50),
    },
  ],
  connections: [
    { name: 'Acme SAML', organization: 'Acme Rehearsal', connection_type: 'GenericSAML' },
    { name: 'Globex OIDC', organization: 'Globex Rehearsal', connection_type: 'GenericOIDC' },
  ],
  // one SCIM directory: its users, two groups, Admins mapped to the admin role (WorkOS stamps the
  // mapped role on the membership, which the memberships step carries over)
  directories: [
    {
      name: DIRECTORY,
      organization: 'Acme Rehearsal',
      type: 'okta scim v2.0',
      external_key: DIR_KEY,
      groups: [{ name: 'Admins', role: 'admin' }, 'Engineering'],
      users: [
        ...DIR_USERS.map((i) => ({
          email: email(i), first_name: 'User', last_name: pad(i), idp_id: oktaId(i),
          state: i === 6 ? 'inactive' : 'active', groups: i === 4 ? ['Admins'] : ['Engineering'],
        })),
        { email: DIR_ONLY, first_name: 'Scim', last_name: 'Only', idp_id: oktaId(99), groups: ['Engineering'] },
      ],
    },
  ],
  webhookEndpoints: [{ endpoint_url: 'https://hooks.rehearsal.test/workos', events: ['user.created', 'user.updated'], status: 'enabled' }],
};
fs.writeFileSync(path.join(out, 'seed.json'), JSON.stringify(seed, null, 2));

// The export WorkOS support would send: email,password_hash,first_name,last_name (bcrypt, cost 10)
const rows = ['email,password_hash,first_name,last_name'];
for (let i = 0; i < HASHED; i++) {
  const h = execFileSync('htpasswd', ['-nbBC', '10', 'u', password(i)]).toString().trim().split(':')[1].replace(/^\$2y\$/, '$2b$');
  rows.push(`${email(i)},${h},User,${pad(i)}`);
}
fs.writeFileSync(path.join(out, 'passwords.csv'), rows.join('\n') + '\n', { mode: 0o600 });
fs.writeFileSync(
  path.join(out, 'fixture.json'),
  JSON.stringify({ key: KEY, users: USERS, hashed: HASHED, withPassword: WITH_PASSWORD, mfaUser: MFA_USER }, null, 2),
);
console.log('wrote', path.relative(root, out), '(seed.json, passwords.csv with', HASHED, 'hashes)');
