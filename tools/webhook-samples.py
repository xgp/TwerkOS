#!/usr/bin/env python3
"""Builds extension/src/main/resources/workos/webhook-samples.json: one sample `data` per event type the
extension produces, for the admin UI's "Send test event" (implementation spec 9.2). Captured payloads
from captures/workos-real/next-scope/events.json are used with IDs, emails, names and times replaced;
the other types are synthesized in the same shapes. The server replaces the IDs again at send time."""
import json, re, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
d = json.load(open(root / 'captures/workos-real/next-scope/events.json'))
cap = {}
def walk(o):
    if isinstance(o, dict):
        if o.get('object') == 'event':
            cap.setdefault(o['event'], o['data']); return
        for v in o.values(): walk(v)
    elif isinstance(o, list):
        for v in o: walk(v)
walk(d)
idre = re.compile(r'^([a-z_]+)_01[0-9A-Z]{24}$')
T = '2026-01-01T00:00:00.000Z'
def sid(p): return p + '_01HXEXAMPLE000000000000000'
def san(o):
    if isinstance(o, dict): return {k: san(v) for k, v in o.items()}
    if isinstance(o, list): return [san(v) for v in o]
    if isinstance(o, str):
        m = idre.match(o)
        if m: return sid(m.group(1))
        if '@' in o: return 'jane@example.com'
        if o.startswith('twerkos-capture'): return 'Example Corp'
        if re.match(r'^\d{4}-\d\d-\d\dT', o): return T
        if o.startswith('http'): return 'https://example.com/accept'
    return o
captured = {k: san(v) for k, v in cap.items()}

user = captured.get('user.created')
org = captured.get('organization.created')
inv = captured.get('invitation.created')
dom = {"object": "organization_domain", "id": sid("org_domain"), "organization_id": sid("org"), "domain": "example.com",
       "state": "verified", "verification_strategy": "manual", "verification_token": None, "created_at": T, "updated_at": T}
mem = {"object": "organization_membership", "id": sid("om"), "user_id": sid("user"), "organization_id": sid("org"),
       "organization_name": "Example Corp", "status": "active", "role": {"slug": "member"}, "roles": [{"slug": "member"}],
       "created_at": T, "updated_at": T}
role = {"object": "role", "id": sid("role"), "slug": "admin", "name": "Admin", "description": None, "type": "EnvironmentRole",
        "permissions": [], "created_at": T, "updated_at": T}
orole = dict(role, slug="org-billing", name="Billing", type="OrganizationRole", organization_id=sid("org"))
perm = {"object": "permission", "id": sid("perm"), "slug": "reports:read", "name": "Read reports", "description": None,
        "system": False, "created_at": T, "updated_at": T}
sess = {"object": "session", "id": sid("session"), "user_id": sid("user"), "organization_id": None, "status": "active",
        "auth_method": "password", "ip_address": "203.0.113.7", "user_agent": "Mozilla/5.0", "expires_at": T,
        "created_at": T, "updated_at": T}
def auth(t, status="succeeded"):
    a = {"type": t, "email": "jane@example.com", "status": status, "user_id": sid("user"), "ip_address": None, "user_agent": None}
    if status == "failed": a["error"] = {"code": "invalid_credentials", "message": "Invalid credentials."}
    return a
code = lambda o: {"object": o, "id": sid(o), "user_id": sid("user"), "email": "jane@example.com", "expires_at": T, "created_at": T, "updated_at": T}
conn = {"object": "connection", "id": sid("conn"), "organization_id": sid("org"), "connection_type": "GenericSAML",
        "name": "Example SSO", "state": "active", "status": "linked", "domains": [], "created_at": T, "updated_at": T}

synth = {
    "user.created": user, "user.updated": user, "user.deleted": user,
    "organization.created": org, "organization.updated": org, "organization.deleted": org,
    "organization_domain.created": dom, "organization_domain.updated": dom, "organization_domain.deleted": dom,
    "organization_domain.verified": dom, "organization_domain.verification_failed": dict(dom, state="failed"),
    "organization_membership.created": mem, "organization_membership.updated": mem, "organization_membership.deleted": mem,
    "invitation.created": inv, "invitation.accepted": inv, "invitation.revoked": inv, "invitation.resent": inv,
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
    "password_reset.created": code("password_reset"), "password_reset.succeeded": code("password_reset"),
    "connection.activated": conn, "connection.deactivated": dict(conn, state="inactive", status="unlinked"),
    "connection.deleted": conn,
}
out = {}
for k in sorted(synth):
    if k in captured: out[k] = {"source": "captured", "data": captured[k]}
    else: out[k] = {"source": "synthesized", "data": synth[k]}
p = root / 'extension/src/main/resources/workos/webhook-samples.json'
p.parent.mkdir(parents=True, exist_ok=True)
p.write_text(json.dumps(out, indent=1) + "\n")
print(len(out), "samples,", sum(1 for v in out.values() if v["source"] == "captured"), "captured")
