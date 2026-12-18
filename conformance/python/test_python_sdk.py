import base64
import json
import time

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
    with pytest.raises(errors.ServerError) as unsupported:
        workos.admin_portal.generate_link(organization=o.id, intent="dsync")
    assert unsupported.value.status_code == 501 and unsupported.value.code == "unsupported_operation"
    # Directory Sync is served: an unknown directory is WorkOS's 404
    with pytest.raises(errors.NotFoundError) as dsync:
        workos.directory_sync.list_directory_users("directory_x")
    assert dsync.value.status_code == 404 and dsync.value.code == "entity_not_found"
    evidence.update(link_host=link.split("/portal/")[0], unsupported=[unsupported.value.code, dsync.value.code])
