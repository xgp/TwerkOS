// Live probe: the Events API. Which events each write emits, their payloads, ordering, the `after`
// cursor, `range_start`, and how long an event takes to appear.
//   node stack/scripts/workos-live/probe-events.mjs
import { requireKey, get, post, put, del, capture, tag, sleep } from './lib.mjs';

requireKey();
const t = tag();
const rec = { writes: [] };
const FAMILIES = [
  'user.created', 'user.updated', 'user.deleted',
  'organization.created', 'organization.updated', 'organization.deleted',
  'organization_domain.created', 'organization_domain.updated', 'organization_domain.deleted', 'organization_domain.verified', 'organization_domain.verification_failed',
  'organization_membership.created', 'organization_membership.updated', 'organization_membership.deleted',
  'role.created', 'role.updated', 'role.deleted',
  'organization_role.created', 'organization_role.updated', 'organization_role.deleted',
  'permission.created', 'permission.updated', 'permission.deleted',
  'invitation.created', 'invitation.accepted', 'invitation.revoked', 'invitation.resent',
  'connection.activated', 'connection.deactivated', 'connection.deleted',
];

const w = async (what, p) => {
  const at = new Date().toISOString();
  const r = await p;
  rec.writes.push({ what, at, status: r.status });
  if (r.status >= 300) console.log('write failed', what, JSON.stringify(r.body));
  return r;
};

// no events filter: required or not?
rec.no_filter = { request: 'GET /events?limit=1', ...(await get('/events?limit=1')) };
rec.default_order_probe = { request: 'GET /events?events=user.created&limit=3', ...(await get('/events?events=user.created&limit=3')) };

const t0 = new Date(Date.now() - 1000).toISOString();
rec.range_start = '<t0>';
let user, org, om, inv, role;
try {
  user = (await w('create user', post('/user_management/users', { email: `mig-ev-${t}@example.net`, first_name: 'Ev', email_verified: true }))).body;
  await w('update user', put('/user_management/users/' + user.id, { first_name: 'Ev2', metadata: { k: 'v' } }));
  org = (await w('create organization', post('/organizations', { name: `Mig ev ${t}`, domain_data: [{ domain: `mig-ev-${t}.example.net`, state: 'pending' }] }))).body;
  await w('update organization (name, add verified domain)', put('/organizations/' + org.id, { name: `Mig ev ${t} renamed`, domain_data: [{ domain: `mig-ev-${t}.example.net`, state: 'pending' }, { domain: `mig-ev2-${t}.example.net`, state: 'verified' }] }));
  role = (await w('create organization role', post(`/authorization/organizations/${org.id}/roles`, { slug: `org-mig-${t}`, name: 'Mig role' }))).body;
  om = (await w('create membership', post('/user_management/organization_memberships', { user_id: user.id, organization_id: org.id }))).body;
  await w('update membership role', put('/user_management/organization_memberships/' + om.id, { role_slug: role?.slug || 'member' }));
  await w('deactivate membership', put(`/user_management/organization_memberships/${om.id}/deactivate`, {}));
  await w('reactivate membership', put(`/user_management/organization_memberships/${om.id}/reactivate`, {}));
  inv = (await w('create invitation', post('/user_management/invitations', { email: `mig-ev-inv-${t}@example.net`, organization_id: org.id }))).body;
  await w('revoke invitation', post(`/user_management/invitations/${inv.id}/revoke`, {}));
  await w('delete membership', del('/user_management/organization_memberships/' + om.id));
  if (role?.slug) await w('delete organization role', del(`/authorization/organizations/${org.id}/roles/${role.slug}`));
  await w('delete user', del('/user_management/users/' + user.id));
  await w('delete organization', del('/organizations/' + org.id));
  user = org = null;

  // poll until the events stop growing, measuring when each first appears
  const events = encodeURIComponent(FAMILIES.join(','));
  const firstSeen = {};
  const started = Date.now();
  let all = [];
  for (let i = 0; i < 30; i++) {
    const r = await get(`/events?events=${events}&range_start=${encodeURIComponent(t0)}&limit=100`);
    if (r.status !== 200) { rec.poll_error = r; break; }
    all = r.body.data;
    for (const e of all) firstSeen[e.id] ??= Date.now() - started;
    if (i > 3 && all.length >= rec.writes.length) break;
    await sleep(2000);
  }
  const mine = all.filter((e) => JSON.stringify(e.data).includes(t));
  rec.events_after_writes = {
    request: 'GET /events?events=<families>&range_start=<t0>&limit=100',
    count: mine.length,
    order: mine.map((e) => [e.event, e.created_at, e.id]),
    oldest_first: mine.every((e, i) => i === 0 || mine[i - 1].created_at <= e.created_at),
    ms_until_seen_after_last_write: mine.map((e) => firstSeen[e.id]),
    list_metadata: undefined,
  };
  rec.event_payloads = Object.fromEntries(mine.map((e) => [e.event + ' ' + e.id.slice(-4), e]));

  // cursor: page with limit 2 and follow `after`; and `after` without range_start
  const pages = [];
  let after = null;
  for (let i = 0; i < 4; i++) {
    const q = `/events?events=${events}&limit=2${after ? '&after=' + after : '&range_start=' + encodeURIComponent(t0)}`;
    const r = await get(q);
    pages.push({ request: q.includes('after=') ? 'GET /events?events=…&limit=2&after=<cursor>' : 'GET /events?events=…&limit=2&range_start=<t0>', status: r.status, events: r.body.data?.map((e) => [e.event, e.id]), list_metadata: r.body.list_metadata, cursor_is_last_id: r.body.list_metadata?.after === r.body.data?.at(-1)?.id });
    after = r.body.list_metadata?.after;
    if (!after) break;
  }
  rec.cursor_pages = pages;
  if (after) {
    const both = await get(`/events?events=${events}&limit=2&after=${after}&range_start=${encodeURIComponent(t0)}`);
    rec.after_with_range_start = { request: 'GET /events?…&after=<cursor>&range_start=<t0>', status: both.status, body: both.status === 200 ? { n: both.body.data.length } : both.body };
  }
  const last = mine.at(-1)?.id;
  if (last) {
    const tail = await get(`/events?events=${events}&limit=10&after=${last}`);
    rec.after_last_event = { request: 'GET /events?…&after=<newest event id>', status: tail.status, count: tail.body.data?.length, list_metadata: tail.body.list_metadata };
  }
  rec.range_start_too_old = { request: 'GET /events?events=user.created&range_start=<100 days ago>', ...(await get(`/events?events=user.created&limit=1&range_start=${encodeURIComponent(new Date(Date.now() - 100 * 864e5).toISOString())}`)) };
  rec.unknown_event_name = { request: 'GET /events?events=not.real', ...(await get('/events?events=not.real&limit=1')) };
} finally {
  if (user) await del('/user_management/users/' + user.id);
  if (org) await del('/organizations/' + org.id);
  const r = await get('/user_management/users?limit=100');
  for (const u of r.body.data || []) if (u.email.includes(t)) await del('/user_management/users/' + u.id);
}
capture('events', rec);
