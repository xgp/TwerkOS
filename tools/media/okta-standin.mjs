// Stands in for Okta in the Directory Sync video (record-dsync.mjs): Okta's own SCIM requests, as
// captured in .dev/captures/dsync/okta-to-workos.json, sent to a directory's SCIM URL with its token.
// Users: POST, then PUT with the whole record, and PATCH `active: false` to deactivate. Groups: POST
// with members, PATCH `add`/`remove` on members.
const SCIM = 'application/scim+json';
const USER = 'urn:ietf:params:scim:schemas:core:2.0:User';
const GROUP = 'urn:ietf:params:scim:schemas:core:2.0:Group';
const PATCH = 'urn:ietf:params:scim:api:messages:2.0:PatchOp';

/** An Okta user ID: `00u` and 17 more characters. */
const oktaId = (n) => '00u' + ('demo' + String(n).padStart(4, '0') + 'acme0GY698').slice(0, 17);

export function okta(url, token) {
  const users = new Map(); // email → { id, body }
  const groups = new Map(); // name → id
  async function send(method, path, body) {
    const r = await fetch(url + path, {
      method,
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': SCIM, Accept: SCIM, 'User-Agent': 'Okta SCIM Client 1.0.0' },
      body: body && JSON.stringify(body),
    });
    const text = await r.text();
    if (!r.ok) throw new Error(`${method} ${path}: ${r.status} ${text}`);
    return text ? JSON.parse(text) : {};
  }
  const member = (email) => ({ value: users.get(email).id, display: email });
  return {
    async user(n, first, last, email) {
      const body = {
        schemas: [USER], userName: email, name: { givenName: first, familyName: last },
        emails: [{ primary: true, value: email, type: 'work' }], displayName: `${first} ${last}`,
        locale: 'en-US', externalId: oktaId(n), groups: [], active: true,
      };
      const r = await send('POST', '/Users', body);
      users.set(email, { id: r.id, body });
      return r.id;
    },
    async rename(email, first, last) {
      const u = users.get(email);
      u.body = { ...u.body, name: { givenName: first, familyName: last }, displayName: `${first} ${last}` };
      await send('PUT', `/Users/${u.id}`, { ...u.body, id: u.id });
    },
    async deactivate(email) {
      await send('PATCH', `/Users/${users.get(email).id}`, { schemas: [PATCH], Operations: [{ op: 'replace', value: { active: false } }] });
    },
    async group(name, emails) {
      const r = await send('POST', '/Groups', { schemas: [GROUP], displayName: name, members: emails.map(member) });
      groups.set(name, r.id);
      return r.id;
    },
    async add(name, email) {
      await send('PATCH', `/Groups/${groups.get(name)}`, { schemas: [PATCH], Operations: [{ op: 'add', path: 'members', value: [member(email)] }] });
    },
  };
}
