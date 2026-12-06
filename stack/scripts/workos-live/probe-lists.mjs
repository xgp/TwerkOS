// Live probe: list pagination, list formats, error envelopes, and the reads the importer needs.
//   node stack/scripts/workos-live/probe-lists.mjs
import { requireKey, get, post, del, capture, tag } from './lib.mjs';

requireKey();
const t = tag();
const created = { users: [], orgs: [], webhooks: [] };
const rec = {};
try {
  // seed 7 users and 1 organization
  for (let i = 0; i < 7; i++) {
    const r = await post('/user_management/users', { email: `mig-${t}-${i}@example.net`, first_name: 'Probe', last_name: `${i}`, email_verified: true });
    if (r.status !== 201 && r.status !== 200) throw new Error('create user ' + JSON.stringify(r));
    created.users.push(r.body.id);
  }
  const org = await post('/organizations', { name: `Mig probe ${t}`, external_id: `mig-${t}`, metadata: { tier: 'gold' }, domain_data: [{ domain: `mig-${t}.example.net`, state: 'verified' }] });
  rec.create_organization = { request: `POST /organizations {name, external_id, metadata, domain_data:[{state:verified}]}`, status: org.status, body: org.body };
  if (org.body?.id) created.orgs.push(org.body.id);

  // pagination: limit 3, default order, following after
  const pages = [];
  let after = null;
  for (let i = 0; i < 5; i++) {
    const q = `/user_management/users?limit=3${after ? '&after=' + after : ''}`;
    const r = await get(q);
    pages.push({ request: 'GET ' + q.replace(/after=[^&]+/, 'after=<cursor>'), status: r.status, ids: r.body.data.map((u) => u.id), created_at: r.body.data.map((u) => u.created_at), list_metadata: r.body.list_metadata, cursor_is_last_id: r.body.list_metadata?.after === r.body.data.at(-1)?.id });
    after = r.body.list_metadata?.after;
    if (!after) break;
  }
  rec.users_pagination = { note: 'default order; is list_metadata.after the last id of the page?', pages };
  const asc = await get('/user_management/users?limit=3&order=asc');
  rec.users_order_asc = { status: asc.status, created_at: asc.body.data?.map((u) => u.created_at) };
  const big = await get('/user_management/users?limit=101');
  rec.users_limit_101 = { status: big.status, body: big.status === 200 ? { count: big.body.data.length } : big.body };
  const hundred = await get('/user_management/users?limit=100');
  rec.users_limit_100 = { status: hundred.status };
  rec.user_object = { request: 'GET /user_management/users/{id}', ...(await get('/user_management/users/' + created.users[0])) };

  // organizations and their sub-reads
  rec.organization_object = { request: 'GET /organizations/{id}', ...(await get('/organizations/' + created.orgs[0])) };
  rec.it_contacts = { request: 'GET /organizations/{id}/it_contacts', ...(await get(`/organizations/${created.orgs[0]}/it_contacts`)) };
  rec.organization_roles = { request: 'GET /authorization/organizations/{id}/roles', ...(await get(`/authorization/organizations/${created.orgs[0]}/roles`)) };
  rec.organization_roles_old_path = { request: 'GET /organizations/{id}/roles', ...(await get(`/organizations/${created.orgs[0]}/roles`)) };
  rec.environment_roles = { request: 'GET /authorization/roles', ...(await get('/authorization/roles')) };
  rec.environment_roles_limit = { request: 'GET /authorization/roles?limit=1', ...(await get('/authorization/roles?limit=1')) };
  rec.permissions = { request: 'GET /authorization/permissions?limit=2', ...(await get('/authorization/permissions?limit=2')) };

  // memberships: one active, one inactive, one pending (pending needs an invitation-less create?)
  const m1 = await post('/user_management/organization_memberships', { user_id: created.users[0], organization_id: created.orgs[0], role_slug: 'member' });
  rec.create_membership = { status: m1.status, body: m1.body };
  const m2 = await post('/user_management/organization_memberships', { user_id: created.users[1], organization_id: created.orgs[0] });
  if (m2.body?.id) rec.deactivate_membership = await (await import('./lib.mjs')).put(`/user_management/organization_memberships/${m2.body.id}/deactivate`, {});
  rec.memberships_unfiltered = { request: 'GET /user_management/organization_memberships?limit=5', ...(await get('/user_management/organization_memberships?limit=5')) };
  rec.memberships_by_org = { request: 'GET /user_management/organization_memberships?organization_id=…&statuses=…', ...(await get(`/user_management/organization_memberships?organization_id=${created.orgs[0]}&statuses=active&statuses=inactive&statuses=pending`)) };
  rec.memberships_by_org_default_statuses = { request: 'GET /user_management/organization_memberships?organization_id=…', ...(await get(`/user_management/organization_memberships?organization_id=${created.orgs[0]}`)) };

  // invitations, identities, connections
  const inv = await post('/user_management/invitations', { email: `mig-${t}-invite@example.net`, organization_id: created.orgs[0] });
  rec.create_invitation = { status: inv.status, body: inv.body };
  rec.invitations_unfiltered = { request: 'GET /user_management/invitations?limit=3', ...(await get('/user_management/invitations?limit=3')) };
  rec.identities = { request: 'GET /user_management/users/{id}/identities', ...(await get(`/user_management/users/${created.users[0]}/identities`)) };
  const conns = await get('/connections?limit=5');
  rec.connections = { request: 'GET /connections?limit=5', ...conns };
  const conn = conns.body.data?.[0];
  if (conn) {
    rec.connection_object = { request: 'GET /connections/{id}', ...(await get('/connections/' + conn.id)) };
    rec.saml_idp_signing_certs = { request: 'GET /connections/{id}/saml_idp_signing_certs', ...(await get(`/connections/${conn.id}/saml_idp_signing_certs`)) };
    rec.saml_sp_signing_cert = { request: 'GET /connections/{id}/saml_sp_signing_cert', ...(await get(`/connections/${conn.id}/saml_sp_signing_cert`)) };
    rec.saml_sp_encryption_certs = { request: 'GET /connections/{id}/saml_sp_encryption_certs', ...(await get(`/connections/${conn.id}/saml_sp_encryption_certs`)) };
  }

  // webhook endpoints: is the secret readable after creation?
  const wh = await post('/webhook_endpoints', { endpoint_url: `https://mig-${t}.example.net/hook`, events: ['user.created'] });
  rec.create_webhook_endpoint = { status: wh.status, body: wh.body, secret_present: !!wh.body?.secret };
  if (wh.body?.id) created.webhooks.push(wh.body.id);
  const whl = await get('/webhook_endpoints');
  rec.webhook_endpoints_list = { request: 'GET /webhook_endpoints', status: whl.status, body: whl.body, secret_present_in_list: (whl.body.data || []).map((w) => !!w.secret && w.secret.length > 0) };
  rec.webhook_endpoints_paged = { request: 'GET /webhook_endpoints?limit=1', ...(await get('/webhook_endpoints?limit=1')) };

  // errors
  rec.not_found_user = { request: 'GET /user_management/users/user_01ZZZZZZZZZZZZZZZZZZZZZZZZ', ...(await get('/user_management/users/user_01ZZZZZZZZZZZZZZZZZZZZZZZZ')) };
  rec.not_found_org = { request: 'GET /organizations/org_01ZZZZZZZZZZZZZZZZZZZZZZZZ', ...(await get('/organizations/org_01ZZZZZZZZZZZZZZZZZZZZZZZZ')) };
  rec.bad_key = { request: 'GET /organizations?limit=1 with a wrong key', ...(await get('/organizations?limit=1', { auth: false, headers: { Authorization: 'Bearer sk_test_wrongwrongwrongwrongwrong' } })) };
  rec.bad_cursor = { request: 'GET /user_management/users?after=user_01ZZZZZZZZZZZZZZZZZZZZZZZZ', ...(await get('/user_management/users?limit=2&after=user_01ZZZZZZZZZZZZZZZZZZZZZZZZ')) };
} finally {
  for (const id of created.webhooks) await del('/webhook_endpoints/' + id);
  for (const id of created.users) await del('/user_management/users/' + id);
  for (const id of created.orgs) await del('/organizations/' + id);
}
capture('lists', rec);
