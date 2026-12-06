// The rehearsal's fixed values, shared by seed.mjs and run.mjs.
// The key apps keep (accepted here after the import, O-5): sk_test_ and 40 letters or digits.
export const KEY = 'sk_test_' + 'Rehearsal0Migration0Key0Not0A0Secret0000';
export const USERS = 50;
const pad = (n) => String(n).padStart(2, '0');
const domainOf = (i) => (i < 20 ? 'acme-r.test' : i < 35 ? 'globex-r.test' : 'initech-r.test');
export const email = (i) => `u${pad(i)}@${domainOf(i)}`;
export const password = (i) => `Rehearsal-${pad(i)}-Passw0rd!`;
// u00..u44 have a password on WorkOS; u00..u39 (40 users) are in the hash export; u40..u44 rely on
// the WorkOS fallback; u41 has a TOTP factor (WorkOS answers mfa_challenge); u45..u49 have none.
export const HASHED = 40;
export const WITH_PASSWORD = 45;
export const MFA_USER = 41;

