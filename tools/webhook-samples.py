#!/usr/bin/env python3
"""Builds extension/src/main/resources/workos/webhook-samples.json: one sample `data` per event type the
extension produces, for the admin UI's "Send test event" (implementation spec 9.2). Every sample is
synthetic; its keys are those of the event's `data` schema in WorkOS's OpenAPI document
(@workos/openapi-spec, which conformance test E1 also checks against). The server replaces the IDs
again at send time."""
import json, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
T = '2026-01-01T00:00:00.000Z'
def sid(p): return p + '_01HXEXAMPLE000000000000000'

user = {"id": sid("user"), "name": None, "email": "jane@example.com", "locale": None, "object": "user", "metadata": {},
        "last_name": None, "created_at": T, "first_name": None, "updated_at": T, "external_id": None,
        "email_verified": True, "last_sign_in_at": None, "profile_picture_url": None}
user_deleted = {k: v for k, v in user.items() if k != "metadata"} | {"email_verified": False}
org = {"id": sid("org"), "name": "Example Corp", "object": "organization", "domains": [], "metadata": {},
       "created_at": T, "updated_at": T, "external_id": None}
inv = {"id": sid("invitation"), "email": "jane@example.com", "state": "pending", "object": "invitation",
       "role_slug": "member", "created_at": T, "expires_at": T, "revoked_at": None, "updated_at": T,
       "accepted_at": None, "inviter_user_id": sid("user"), "organization_id": sid("org"), "accepted_user_id": None}
inv_accepted = inv | {"state": "accepted", "accepted_at": T, "inviter_user_id": None, "accepted_user_id": sid("user")}
inv_revoked = inv | {"state": "revoked", "revoked_at": T, "role_slug": None}
dom = {"object": "organization_domain", "id": sid("org_domain"), "organization_id": sid("org"), "domain": "example.com",
       "state": "verified", "verification_strategy": "manual", "verification_token": None, "created_at": T, "updated_at": T}
mem = {"object": "organization_membership", "id": sid("om"), "user_id": sid("user"), "organization_id": sid("org"),
       "status": "active", "role": {"slug": "member"}, "roles": [{"slug": "member"}], "custom_attributes": {},
       "directory_managed": False, "created_at": T, "updated_at": T}
role = {"object": "role", "slug": "admin", "resource_type_slug": "organization", "permissions": [], "created_at": T,
        "updated_at": T}
orole = {"object": "role", "organization_id": sid("org"), "slug": "org-billing", "name": "Billing", "description": None,
         "resource_type_slug": "organization", "permissions": [], "created_at": T, "updated_at": T}
perm = {"object": "permission", "id": sid("perm"), "slug": "reports:read", "name": "Read reports", "description": None,
        "system": False, "resource_type_slug": "organization", "created_at": T, "updated_at": T}
sess = {"object": "session", "id": sid("session"), "user_id": sid("user"), "organization_id": None, "status": "active",
        "auth_method": "password", "ip_address": "203.0.113.7", "user_agent": "Mozilla/5.0", "expires_at": T, "ended_at": None,
        "created_at": T, "updated_at": T}
def auth(t, status="succeeded"):
    a = {"type": t, "email": "jane@example.com", "status": status, "user_id": sid("user"), "ip_address": None, "user_agent": None}
    if status == "failed": a["error"] = {"code": "invalid_credentials", "message": "Invalid credentials."}
    if t == "sso": a["sso"] = {"organization_id": sid("org"), "connection_id": sid("conn"), "session_id": None}
    return a
code = lambda o: {"object": o, "id": sid(o), "user_id": sid("user"), "email": "jane@example.com", "expires_at": T, "created_at": T, "updated_at": T}
reset = lambda: {k: v for k, v in code("password_reset").items() if k != "updated_at"}
conn = {"object": "connection", "id": sid("conn"), "organization_id": sid("org"), "connection_type": "GenericSAML",
        "name": "Example SSO", "state": "active", "status": "linked", "domains": [], "external_key": "example-sso",
        "created_at": T, "updated_at": T}
conn_deleted = {k: v for k, v in conn.items() if k not in ("status", "domains", "external_key")}

synth = {
    "user.created": user, "user.updated": user, "user.deleted": user_deleted,
    "organization.created": org, "organization.updated": org, "organization.deleted": org,
    "organization_domain.created": dom, "organization_domain.updated": dom, "organization_domain.deleted": dom,
    "organization_domain.verified": dom, "organization_domain.verification_failed": {"reason": "domain_verification_period_expired",
                                                "organization_domain": dict(dom, state="failed")},
    "organization_membership.created": mem, "organization_membership.updated": mem, "organization_membership.deleted": mem,
    "invitation.created": inv, "invitation.accepted": inv_accepted, "invitation.revoked": inv_revoked, "invitation.resent": inv,
    "role.created": role, "role.updated": role, "role.deleted": role,
    "organization_role.created": orole, "organization_role.updated": orole, "organization_role.deleted": orole,
    "permission.created": perm, "permission.updated": perm, "permission.deleted": perm,
    "session.created": sess, "session.revoked": dict(sess, status="revoked"),
    "authentication.password_succeeded": auth("password"), "authentication.password_failed": auth("password", "failed"),
    "authentication.magic_auth_succeeded": auth("magic_auth"), "authentication.magic_auth_failed": auth("magic_auth", "failed"),
    "authentication.sso_succeeded": auth("sso"), "authentication.oauth_succeeded": auth("oauth"),
    "authentication.mfa_succeeded": auth("mfa"), "authentication.email_verification_succeeded": auth("email_verification"),
    "authentication.passkey_succeeded": auth("passkey"),
    "email_verification.created": code("email_verification"), "magic_auth.created": code("magic_auth"),
    "password_reset.created": reset(), "password_reset.succeeded": reset(),
    "connection.activated": conn, "connection.deactivated": dict(conn, state="inactive", status="unlinked"),
    "connection.deleted": conn_deleted,
}
out = {k: {"source": "synthesized", "data": synth[k]} for k in sorted(synth)}
p = root / 'extension/src/main/resources/workos/webhook-samples.json'
p.parent.mkdir(parents=True, exist_ok=True)
p.write_text(json.dumps(out, indent=1) + "\n")
print(len(out), "samples")
