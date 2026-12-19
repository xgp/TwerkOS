import base64
import json
import random
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

import pytest
from workos import _errors as errors
from workos.organization_membership._resource import RoleMultiple, RoleSingle
from workos.user_management._resource import PasswordPlaintext

from conftest import PASSWORD


def claims(token):
    part = token.split(".")[1]
    return json.loads(base64.urlsafe_b64decode(part + "=" * (-len(part) % 4)))


def new_user(workos, tag, prefix="py", **kw):
    return workos.user_management.create_user(email=f"{prefix}-{tag}@example.test", password=PasswordPlaintext(password=PASSWORD), email_verified=True, **kw)


def test_k3_headless_sign_in(workos, tag, evidence):
    """Password sign-in, refresh with rotation, organization selection and switch, revoke."""
    um = workos.user_management
    a = workos.organizations.create_organization(name=f"Py a {tag}")
    b = workos.organizations.create_organization(name=f"Py b {tag}")
    u = new_user(workos, tag)
    ms = workos.organization_membership
    ms.create_organization_membership(user_id=u.id, organization_id=a.id, role=RoleSingle(role_slug="admin"))
    with pytest.raises(errors.BadRequestError) as wrong:
        um.authenticate_with_password(email=u.email, password="wrong password 1")
    assert wrong.value.code == "invalid_credentials"
    s = um.authenticate_with_password(email=u.email, password=PASSWORD)
    c = claims(s.access_token)
    assert s.user.id == u.id and s.organization_id == a.id
    assert c["org_id"] == a.id and c["role"] == "admin" and c["roles"] == ["admin"] and "organization:manage" in c["permissions"]
    r = um.authenticate_with_refresh_token(refresh_token=s.refresh_token)
    assert r.refresh_token != s.refresh_token and claims(r.access_token)["sid"] == c["sid"]
    # a second membership: selection is required, then a switch through refresh
    ms.create_organization_membership(user_id=u.id, organization_id=b.id)
    with pytest.raises(errors.OrganizationSelectionRequiredError) as sel:
        um.authenticate_with_password(email=u.email, password=PASSWORD)
    pending = sel.value.pending_authentication_token
    chosen = um.authenticate_with_organization_selection(pending_authentication_token=pending, organization_id=b.id)
    assert chosen.organization_id == b.id and claims(chosen.access_token)["role"] == "member"
    switched = um.authenticate_with_refresh_token(refresh_token=chosen.refresh_token, organization_id=a.id)
    assert switched.organization_id == a.id and claims(switched.access_token)["role"] == "admin"
    um.revoke_session(session_id=claims(switched.access_token)["sid"])
    with pytest.raises(errors.BadRequestError):
        um.authenticate_with_refresh_token(refresh_token=switched.refresh_token)
    evidence.update(claims=c, selection_error=type(sel.value).__name__, wrong_password_error=type(wrong.value).__name__)


def test_k3_management_writes(workos, tag, evidence):
    orgs, um, ms = workos.organizations, workos.user_management, workos.organization_membership
    from workos.organizations.models.organization_domain_data import OrganizationDomainData
    o = orgs.create_organization(name=f"Py {tag}", external_id=f"py-{tag}", metadata={"tier": "gold"},
                                 domain_data=[OrganizationDomainData(domain=f"py-{tag}.example.test", state="pending")])
    assert o.id.startswith("org_") and o.external_id == f"py-{tag}" and o.metadata == {"tier": "gold"}
    assert orgs.get_organization_by_external_id(f"py-{tag}").id == o.id
    up = orgs.update_organization(o.id, name=f"Py renamed {tag}", metadata={"tier": None, "plan": "x"})
    assert up.name == f"Py renamed {tag}" and up.metadata == {"plan": "x"}
    with pytest.raises(errors.BadRequestError) as dup:
        orgs.create_organization(name="x", external_id=f"py-{tag}")
    assert dup.value.code == "external_id_already_used"
    d = workos.organization_domains.create_organization_domain(domain=f"py2-{tag}.example.test", organization_id=o.id)
    assert d.state == "pending" and d.verification_strategy == "dns" and d.verification_token
    u = new_user(workos, tag, first_name="Py", last_name="Thon")
    u2 = um.update_user(u.id, first_name="Changed", metadata={"k": "v"}, external_id=f"pyu-{tag}")
    assert u2.first_name == "Changed" and u2.metadata == {"k": "v"}
    assert um.get_user_by_external_id(f"pyu-{tag}").id == u.id
    m = ms.create_organization_membership(user_id=u.id, organization_id=o.id)
    assert m.status == "active" and m.role.slug == "member"
    m2 = ms.update_organization_membership(m.id, role=RoleMultiple(role_slugs=["member", "admin"]))
    assert [r.slug for r in m2.roles] == ["admin", "member"]
    assert ms.deactivate_organization_membership(m.id).status == "inactive"
    assert [x.id for x in ms.list_organization_memberships(user_id=u.id).data] == []
    assert [x.id for x in ms.list_organization_memberships(user_id=u.id, statuses=["inactive"]).data] == [m.id]
    assert ms.reactivate_organization_membership(m.id).status == "active"
    # lists through the SDK's own paging
    listed = [x.id for x in um.list_users(organization_id=o.id).auto_paging_iter()]
    assert listed == [u.id]
    ms.delete_organization_membership(m.id)
    with pytest.raises(errors.NotFoundError):
        ms.get_organization_membership(m.id)
    um.delete_user(u.id)
    with pytest.raises(errors.NotFoundError):
        um.get_user(u.id)
    orgs.delete_organization(o.id)
    with pytest.raises(errors.NotFoundError):
        orgs.get_organization(o.id)
    evidence.update(organization=o.id, membership=m.id, duplicate_external_id=dup.value.code)


def test_k3_roles_and_permissions(workos, tag, evidence):
    az, um, ms = workos.authorization, workos.user_management, workos.organization_membership
    az.create_permission(slug=f"py:read-{tag}", name="Read")
    az.create_permission(slug=f"py:write-{tag}", name="Write")
    role = az.create_environment_role(slug=f"py-role-{tag}", name="Py role")
    assert role.type == "EnvironmentRole" and role.permissions == []
    assert az.set_environment_role_permissions(f"py-role-{tag}", permissions=[f"py:read-{tag}"]).permissions == [f"py:read-{tag}"]
    o = workos.organizations.create_organization(name=f"Py roles {tag}")
    orole = az.create_organization_role(o.id, slug=f"org-py-{tag}", name="Org py")
    assert orole.type == "OrganizationRole"
    az.set_organization_role_permissions(o.id, f"org-py-{tag}", permissions=[f"py:write-{tag}"])
    slugs = [r.slug for r in az.list_organization_roles(o.id).data]
    assert f"py-role-{tag}" in slugs and slugs[-1] == f"org-py-{tag}"
    with pytest.raises(errors.ConflictError) as conflict:
        az.create_environment_role(slug=f"py-role-{tag}", name="again")
    assert conflict.value.code == "role_slug_conflict"
    u = new_user(workos, tag)
    ms.create_organization_membership(user_id=u.id, organization_id=o.id, role=RoleMultiple(role_slugs=[f"org-py-{tag}", f"py-role-{tag}"]))
    c = claims(um.authenticate_with_password(email=u.email, password=PASSWORD).access_token)
    assert c["roles"] == [f"py-role-{tag}", f"org-py-{tag}"] and c["permissions"] == [f"py:read-{tag}", f"py:write-{tag}"]
    with pytest.raises(errors.UnprocessableEntityError) as bad:
        ms.create_organization_membership(user_id=u.id, organization_id=o.id, role=RoleSingle(role_slug="no-such-role"))
    assert bad.value.code == "invalid_role"
    evidence.update(claims=c, roles=slugs)


def test_k3_invitations(workos, tag, evidence):
    um = workos.user_management
    o = workos.organizations.create_organization(name=f"Py inv {tag}")
    u = new_user(workos, tag)
    inv = um.send_invitation(email=u.email, organization_id=o.id, role_slug="admin", expires_in_days=3)
    assert inv.state == "pending" and inv.role_slug == "admin" and inv.token and inv.accept_invitation_url
    assert um.find_invitation_by_token(inv.token).id == inv.id
    assert [i.id for i in um.list_invitations(organization_id=o.id).data] == [inv.id]
    pending = workos.organization_membership.list_organization_memberships(user_id=u.id, statuses=["pending"]).data
    assert len(pending) == 1 and pending[0].status == "pending"
    s = um.authenticate_with_password(email=u.email, password=PASSWORD, invitation_token=inv.token)
    assert s.organization_id == o.id and claims(s.access_token)["role"] == "admin"
    assert um.get_invitation(inv.id).state == "accepted"
    with pytest.raises(errors.BadRequestError):
        um.authenticate_with_password(email=u.email, password=PASSWORD, invitation_token=inv.token)
    other = um.send_invitation(email=f"py-other-{tag}@example.test", organization_id=o.id)
    assert um.revoke_invitation(other.id).state == "revoked"
    with pytest.raises(errors.BadRequestError) as again:
        um.revoke_invitation(other.id)
    assert again.value.code == "invite_not_pending"
    evidence.update(invitation=inv.id, accepted_into=s.organization_id, pending_membership=pending[0].id)


def test_k3_events_and_webhook_verification(workos, tag, receiver, evidence):
    um = workos.user_management
    start = time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime(time.time() - 2))
    ep = workos.webhooks.create_webhook_endpoint(endpoint_url=receiver.url, events=["user.created", "organization.created"])
    try:
        assert ep.id.startswith("we_") and ep.secret
        u = um.create_user(email=f"py-hook-{tag}@example.test", first_name="Zoë")
        o = workos.organizations.create_organization(name=f"Py hook {tag}")
        # the event log, oldest first, through the SDK's paging
        events = [e for e in workos.events.list_events(events=["user.created", "organization.created"], range_start=start).auto_paging_iter()]
        mine = [e for e in events if getattr(e.data, "id", None) in (u.id, o.id)]
        assert [e.event for e in mine] == ["user.created", "organization.created"]
        # the deliveries, verified by the SDK itself
        for _ in range(100):
            if len(receiver.got) >= 2:
                break
            time.sleep(0.2)
        assert len(receiver.got) == 2
        verified = []
        for d in receiver.got:
            sig = d["headers"].get("Workos-Signature") or d["headers"].get("WorkOS-Signature") or {k.lower(): v for k, v in d["headers"].items()}["workos-signature"]
            event = workos.webhooks.verify_event(event_body=d["body"], event_signature=sig, secret=ep.secret)
            verified.append(event.event)
            with pytest.raises(Exception):
                workos.webhooks.verify_event(event_body=d["body"], event_signature=sig, secret="wrong-secret")
            with pytest.raises(Exception):
                workos.webhooks.verify_event(event_body=d["body"].replace(b'"object"', b'"0bject"', 1), event_signature=sig, secret=ep.secret)
        assert verified == ["user.created", "organization.created"]
        evidence.update(events=[e.id for e in mine], verified=verified, signature_format="t=<13 digits>, v1=<64 hex>")
    finally:
        workos.webhooks.delete_webhook_endpoint(ep.id)


def test_k3_portal_link_and_unsupported(workos, tag, evidence):
    o = workos.organizations.create_organization(name=f"Py portal {tag}")
    link = workos.admin_portal.generate_link(organization=o.id, intent="sso").link
    assert link.startswith("http://localhost:8090/portal/launch/")
    # dsync is served (idp-wizard's SCIM wizards); intents with no counterpart stay 501
    assert workos.admin_portal.generate_link(organization=o.id, intent="dsync").link.startswith("http://localhost:8090/portal/launch/")
    with pytest.raises(errors.ServerError) as unsupported:
        workos.admin_portal.generate_link(organization=o.id, intent="audit_logs")
    assert unsupported.value.status_code == 501 and unsupported.value.code == "unsupported_operation"
    # Directory Sync is served: an unknown directory is WorkOS's 404
    with pytest.raises(errors.NotFoundError) as dsync:
        workos.directory_sync.list_directory_users("directory_x")
    assert dsync.value.status_code == 404 and dsync.value.code == "entity_not_found"
    evidence.update(link_host=link.split("/portal/")[0], unsupported=[unsupported.value.code, dsync.value.code])


# Directory Sync (.dev/directory-sync-plan.md §10.4): one env-c directory made in the dashboard API and
# seeded the way an IdP does it, through WorkOS's SCIM URL with the directory's bearer token.
KC = "http://127.0.0.1:28080"
UNKNOWN_DIR = "directory_01AAAAAAAAAAAAAAAAAAAAAAAA"
DIRECTORY_KEYS = ["object", "id", "organization_id", "name", "external_key", "type", "state", "created_at", "updated_at"]


def _http(method, url, body=None, headers=None, form=None):
    h = dict(headers or {})
    data = None
    if form is not None:
        data = urllib.parse.urlencode(form).encode()
    elif body is not None:
        data = json.dumps(body).encode()
        h.setdefault("content-type", "application/json")
    try:
        with urllib.request.urlopen(urllib.request.Request(url, data=data, method=method, headers=h)) as r:
            status, text = r.status, r.read().decode()
    except urllib.error.HTTPError as e:
        status, text = e.code, e.read().decode()
    try:
        return status, json.loads(text) if text else None
    except ValueError:
        return status, text


def _dashboard(env, method, path, body=None):
    """The admin UI's API, as the stack's master admin."""
    form = {"grant_type": "password", "client_id": "admin-cli", "username": "admin", "password": "admin"}
    token = _http("POST", f"{KC}/realms/master/protocol/openid-connect/token", form=form)[1]["access_token"]
    status, out = _http(method, f"{KC}/admin/realms/{env['realm']}/workos/dashboard{path}", body, {"authorization": f"Bearer {token}"})
    assert status in (200, 201), f"{method} {path} -> {status} {out}"
    return out


def _scim(env, d, method, path, body=None):
    """A request to WorkOS's SCIM URL of the directory, as an IdP sends it. The token never reaches the evidence."""
    headers = {"authorization": f"Bearer {d['token']}", "accept": "application/scim+json"}
    if body is not None:
        headers["content-type"] = "application/scim+json"
    return _http(method, f"{env['origin']}/scim/v2.0/{d['external_key']}/{path}", body, headers)


def _scim_user(email, external_id):
    return {"schemas": ["urn:ietf:params:scim:schemas:core:2.0:User"], "userName": email, "externalId": external_id,
            "name": {"givenName": "Pia", "familyName": "Sync"}, "emails": [{"value": email, "primary": True, "type": "work"}], "active": True}


def _scim_group(name, external_id, member_ids):
    return {"schemas": ["urn:ietf:params:scim:schemas:core:2.0:Group"], "displayName": name, "externalId": external_id,
            "members": [{"value": m} for m in member_ids]}


def _ids(xs):
    return [x.id for x in xs]


def _one_per_page(list_fn):
    """One item per page, newest first. WorkOS's cursors on these lists are absolute (D-101, D-102): the next
    older page is `before` the last one (the SDK's auto_paging_iter follows `after`)."""
    out, before = [], None
    while True:
        page = list_fn(limit=1, **({"before": before} if before else {}))
        out += page.data
        before = page.list_metadata.before
        if not before or len(out) > 20:
            return out


@pytest.fixture(scope="module")
def dsync(env, workos):
    """An organization with a domain and its directory: three users and two groups provisioned through SCIM."""
    from workos.organizations.models.organization_domain_data import OrganizationDomainData
    t = f"{int(time.time() * 1000):x}{random.randrange(16 ** 4):04x}"
    domain = f"pyds-{t}.example.test"
    org = workos.organizations.create_organization(name=f"Py dsync {t}", domain_data=[OrganizationDomainData(domain=domain, state="pending")])
    d = _dashboard(env, "POST", f"/organizations/{org.id}/directory", {"name": f"Py dsync {t}", "type": "azure scim v2.0"})
    d["token"] = _dashboard(env, "POST", f"/directories/{d['id']}/tokens")["value"]
    emails = [f"pyds-{x}-{t}@example.test" for x in "abc"]
    # an Azure SCIM v2.0 directory takes only Entra object IDs (GUIDs) as a user's externalId
    ext = {e: str(uuid.uuid4()) for e in emails}
    scim_ids = {}
    for e in emails:
        status, body = _scim(env, d, "POST", "Users", _scim_user(e, ext[e]))
        assert status == 201, body
        scim_ids[e] = body["id"]
        time.sleep(0.005)
    status, g1 = _scim(env, d, "POST", "Groups", _scim_group(f"Py eng {t}", f"pyeng-{t}", [scim_ids[e] for e in emails[:2]]))
    assert status == 201, g1
    time.sleep(0.005)
    status, g2 = _scim(env, d, "POST", "Groups", _scim_group(f"Py ops {t}", f"pyops-{t}", [scim_ids[emails[1]]]))
    assert status == 201, g2
    ctx = {"t": t, "org": org, "domain": domain, "d": d, "emails": emails, "ext": ext, "scim_ids": scim_ids}
    yield ctx
    if not ctx.get("deleted"):
        workos.directory_sync.delete_directory(d["id"])


def test_k3_directory_sync_directories(workos, env, dsync, evidence):
    """list_directories with and without domain, get_directory, its 404, the unsupported sync."""
    ds, d, org = workos.directory_sync, dsync["d"], dsync["org"]
    # linked by the first write; the Python SDK shows WorkOS's state as it is
    one = ds.get_directory(d["id"])
    assert one.state == "linked" and one.organization_id == org.id and one.external_key == d["external_key"]
    assert one.type == "azure scim v2.0" and one.name == f"Py dsync {dsync['t']}" and one.object == "directory"
    assert _ids(ds.list_directories(organization_id=org.id).data) == [d["id"]]
    assert _ids(ds.list_directories(domain=dsync["domain"]).data) == [d["id"]]
    assert _ids(ds.list_directories(domain=dsync["domain"].upper()).data) == [d["id"]]
    assert ds.list_directories(domain=f"other-{dsync['domain']}").data == []
    assert _ids(ds.list_directories(search=f"py dsync {dsync['t']}").data) == [d["id"]]
    assert d["id"] in _ids(ds.list_directories(limit=100).data)
    # on the wire: WorkOS's field order
    status, wired = _http("GET", f"{env['origin']}/directories/{d['id']}", headers={"authorization": f"Bearer {env['apiKey']}"})
    assert status == 200 and list(wired) == DIRECTORY_KEYS
    with pytest.raises(errors.NotFoundError) as nf:
        ds.get_directory(UNKNOWN_DIR)
    assert nf.value.code == "entity_not_found"
    with pytest.raises(errors.ServerError) as sync:
        ds.create_directory_sync(d["id"])
    assert sync.value.status_code == 501 and sync.value.code == "unsupported_operation"
    evidence.update(directory={k: v for k, v in one.to_dict().items() if k not in ("external_key",)}, wire_keys=list(wired),
                    not_found=nf.value.code, sync=sync.value.code)


def test_k3_directory_sync_users_and_groups(workos, dsync, evidence):
    """Users and groups through the current methods and the deprecated ones: filters, paging, 404s, limits."""
    ds, d, t = workos.directory_sync, dsync["d"], dsync["t"]
    ea, eb, ec = dsync["emails"]
    users = ds.list_directory_users(d["id"], limit=100).data
    assert [u.email for u in users] == [ec, eb, ea], "newest first"
    by = {u.email: u for u in users}
    ua = by[ea]
    assert ua.id.startswith("directory_user_") and ua.directory_id == d["id"] and ua.organization_id == dsync["org"].id
    assert ua.idp_id == dsync["ext"][ea] and ua.first_name == "Pia" and ua.last_name == "Sync" and ua.state == "active" and ua.custom_attributes == {}
    assert ds.get_directory_user(d["id"], ua.id).to_dict() == ua.to_dict()
    assert _ids(_one_per_page(lambda **o: ds.list_directory_users(d["id"], **o))) == _ids(users)
    assert _ids(ds.list_directory_users(d["id"], idp_id=dsync["ext"][eb]).data) == [by[eb].id]
    assert _ids(ds.list_directory_users(d["id"], email=ec.upper()).data) == [by[ec].id]
    groups = ds.list_directory_groups(d["id"]).data
    assert [g.name for g in groups] == [f"Py ops {t}", f"Py eng {t}"]
    ops, eng = groups
    assert eng.id.startswith("directory_group_") and eng.idp_id == f"pyeng-{t}" and eng.directory_id == d["id"]
    assert ds.get_directory_group(d["id"], eng.id).to_dict() == eng.to_dict()
    assert sorted(_ids(ds.list_directory_users(d["id"], group=eng.id).data)) == sorted([by[ea].id, by[eb].id])
    assert sorted(_ids(ds.list_directory_groups(d["id"], user=by[eb].id).data)) == sorted([eng.id, ops.id])
    assert ds.list_directory_groups(d["id"], user=by[ec].id).data == []
    assert _ids(_one_per_page(lambda **o: ds.list_directory_groups(d["id"], **o))) == [ops.id, eng.id]
    # the deprecated methods; their users carry their groups
    with pytest.warns(DeprecationWarning):
        ub = ds.get_user(by[eb].id)
    assert ub.email == eb and sorted(_ids(ub.groups)) == sorted([eng.id, ops.id])
    assert _ids(ds.list_users(directory=d["id"]).auto_paging_iter()) == _ids(users)
    assert sorted(_ids(ds.list_users(group=eng.id).data)) == sorted([by[ea].id, by[eb].id])
    assert sorted(_ids(ds.list_groups(directory=d["id"]).data)) == sorted([eng.id, ops.id])
    assert sorted(_ids(ds.list_groups(user=by[eb].id).data)) == sorted([eng.id, ops.id])
    assert ds.get_group(ops.id).to_dict() == ops.to_dict()
    # 404s and WorkOS's 422s
    missing_user, missing_group = "directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA", "directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA"
    for call in (lambda: ds.list_directory_users(UNKNOWN_DIR), lambda: ds.get_directory_user(d["id"], missing_user),
                 lambda: ds.get_directory_group(d["id"], missing_group), lambda: ds.get_user(missing_user)):
        with pytest.raises(errors.NotFoundError):
            call()
    with pytest.raises(errors.UnprocessableEntityError):
        ds.list_directory_users(d["id"], limit=101)
    with pytest.raises(errors.UnprocessableEntityError):
        ds.list_users()
    evidence.update(users=_ids(users), groups=_ids(groups), user_keys=list(ua.to_dict()), deprecated_user_groups=sorted(_ids(ub.groups)))


def test_k3_directory_sync_deactivation_and_delete(workos, env, dsync, evidence):
    """The IdP's deactivation hides the user (D-3); delete_directory removes the directory, its users and its SCIM URL."""
    ds, d = workos.directory_sync, dsync["d"]
    ea = dsync["emails"][0]
    ua = ds.list_directory_users(d["id"], email=ea).data[0]
    # Entra ID's deactivation: a capitalised op and a string boolean
    patch = {"schemas": ["urn:ietf:params:scim:api:messages:2.0:PatchOp"], "Operations": [{"op": "Replace", "path": "active", "value": "False"}]}
    status, body = _scim(env, d, "PATCH", f"Users/{dsync['scim_ids'][ea]}", patch)
    assert status == 200, body
    with pytest.raises(errors.NotFoundError):
        ds.get_directory_user(d["id"], ua.id)
    assert ua.id not in _ids(ds.list_directory_users(d["id"]).data)
    assert _scim(env, {**d, "token": "se_wrong"}, "GET", "Users?count=1")[0] == 401
    ds.delete_directory(d["id"])
    dsync["deleted"] = True
    with pytest.raises(errors.NotFoundError):
        ds.get_directory(d["id"])
    assert ds.list_directories(organization_id=dsync["org"].id).data == []
    with pytest.raises(errors.NotFoundError):
        ds.list_directory_users(d["id"])
    assert _scim(env, d, "GET", "Users?count=1")[0] == 404
    # the organization keeps its members, no longer directory-managed (the deactivated one stays inactive)
    members = workos.organization_membership.list_organization_memberships(organization_id=dsync["org"].id, statuses=["active", "inactive"], limit=100).data
    assert sorted(m.status for m in members) == ["active", "active", "inactive"]
    # the SDK's membership model has no directory_managed: read it on the wire
    q = f"organization_id={dsync['org'].id}&statuses=active&statuses=inactive&limit=100"
    wired = _http("GET", f"{env['origin']}/user_management/organization_memberships?{q}", headers={"authorization": f"Bearer {env['apiKey']}"})[1]["data"]
    assert [m["directory_managed"] for m in wired] == [False, False, False]
    evidence.update(deleted=d["id"], member_statuses=sorted(m.status for m in members))
