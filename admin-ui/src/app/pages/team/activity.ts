/**
 * WorkOS-style action names for Keycloak admin events (implementation spec 9.4). The first rule
 * whose operation and path match names the entry; paths are relative to the realm's admin root
 * (`workos/dashboard/…`, `workos/team/…`, or Keycloak's own `users/…`).
 */
type Rule = [op: string | null, path: RegExp, action: string];

const ID = "[^/]+";
const D = "workos/dashboard";

const RULES: Rule[] = [
  // organizations
  ["CREATE", new RegExp(`^${D}/organizations$`), "user.created_organization"],
  ["DELETE", new RegExp(`^${D}/organizations/${ID}$`), "user.deleted_organization"],
  [null, new RegExp(`^${D}/organizations/${ID}(/metadata)?$`), "user.updated_organization"],
  ["CREATE", new RegExp(`^${D}/organizations/${ID}/domains$`), "user.added_organization_domain"],
  ["DELETE", new RegExp(`^${D}/organizations/${ID}/domains/${ID}$`), "user.deleted_organization_domain"],
  [null, new RegExp(`^${D}/organizations/${ID}/(domain-policy|organization-policy|jit)$`), "user.updated_organization_policy"],
  ["CREATE", new RegExp(`^${D}/organizations/${ID}/members$`), "user.added_organization_member"],
  ["DELETE", new RegExp(`^${D}/organizations/${ID}/members/${ID}$`), "user.removed_organization_member"],
  [null, new RegExp(`^${D}/organizations/${ID}/members/${ID}`), "user.updated_organization_member"],
  ["CREATE", new RegExp(`^${D}/organizations/${ID}/invitations$`), "user.sent_authkit_invitation"],
  ["CREATE", new RegExp(`^${D}/organizations/${ID}/setup-link$`), "user.created_portal_setup_link"],
  ["DELETE", new RegExp(`^${D}/organizations/${ID}/setup-link$`), "user.revoked_portal_setup_link"],
  [null, new RegExp(`^${D}/organizations/${ID}/setup-link/invite$`), "user.sent_portal_setup_link"],
  [null, new RegExp(`^${D}/organizations/${ID}/connections/setup$`), "user.created_connection"],
  [null, new RegExp(`^${D}/organizations/${ID}/roles`), "user.updated_organization_roles"],
  // invitations and users
  ["CREATE", new RegExp(`^${D}/invitations$`), "user.sent_authkit_invitation"],
  [null, new RegExp(`^${D}/invitations/${ID}/resend$`), "user.resent_authkit_invitation"],
  [null, new RegExp(`^${D}/invitations/${ID}/revoke$`), "user.revoked_authkit_invitation"],
  ["CREATE", new RegExp(`^${D}/users$`), "user.created_user"],
  ["DELETE", new RegExp(`^${D}/users/${ID}$`), "user.deleted_user"],
  [null, new RegExp(`^${D}/users/${ID}/sessions/${ID}/revoke$`), "user.revoked_session"],
  [null, new RegExp(`^${D}/users/${ID}`), "user.updated_user"],
  // connections
  ["DELETE", new RegExp(`^${D}/connections/${ID}$`), "user.deleted_connection"],
  [null, new RegExp(`^${D}/connections/${ID}`), "user.updated_connection"],
  // authorization
  ["CREATE", new RegExp(`^${D}/roles$`), "user.created_role"],
  ["DELETE", new RegExp(`^${D}/roles/${ID}$`), "user.deleted_role"],
  [null, new RegExp(`^${D}/roles`), "user.updated_role"],
  ["CREATE", new RegExp(`^${D}/permissions$`), "user.created_permission"],
  ["DELETE", new RegExp(`^${D}/permissions/${ID}$`), "user.deleted_permission"],
  [null, new RegExp(`^${D}/permissions/${ID}$`), "user.updated_permission"],
  // applications and keys
  ["CREATE", new RegExp(`^${D}/applications$`), "user.created_application"],
  ["DELETE", new RegExp(`^${D}/applications/${ID}$`), "user.deleted_application"],
  [null, new RegExp(`^${D}/applications/${ID}/redirects$`), "user.updated_redirect_uris"],
  [null, new RegExp(`^${D}/applications/${ID}`), "user.updated_application"],
  ["CREATE", new RegExp(`^${D}/api-keys$`), "user.created_api_key"],
  [null, new RegExp(`^${D}/api-keys/${ID}/expiration$`), "user.updated_api_key"],
  // webhooks
  ["CREATE", new RegExp(`^${D}/webhooks$`), "user.created_webhook_endpoint"],
  ["DELETE", new RegExp(`^${D}/webhooks/${ID}$`), "user.deleted_webhook_endpoint"],
  [null, new RegExp(`^${D}/webhooks/${ID}/secret/reveal$`), "user.revealed_webhook_secret"],
  [null, new RegExp(`^${D}/webhooks/${ID}/test$`), "user.sent_test_webhook_event"],
  [null, new RegExp(`^${D}/webhooks/${ID}/deliveries/${ID}/resend$`), "user.resent_webhook_event"],
  [null, new RegExp(`^${D}/webhooks/${ID}$`), "user.updated_webhook_endpoint"],
  // settings
  [null, new RegExp(`^${D}/branding`), "user.updated_branding"],
  [null, new RegExp(`^${D}/emails/test$`), "user.sent_test_email"],
  [null, new RegExp(`^${D}/emails/`), "user.updated_email_settings"],
  [null, new RegExp(`^${D}/admin-portal$`), "user.updated_admin_portal_settings"],
  [null, new RegExp(`^${D}/(settings|providers)/`), "user.updated_authkit_settings"],
  // team and environments (master realm)
  ["CREATE", /^workos\/team\/members$/, "user.invited_team_members"],
  ["DELETE", new RegExp(`^workos/team/members/${ID}$`), "user.revoked_team_member"],
  [null, new RegExp(`^workos/team/members/${ID}/role$`), "user.changed_team_member_role"],
  [null, new RegExp(`^workos/team/members/${ID}/resend$`), "user.resent_team_invitation"],
  [null, new RegExp(`^workos/team/members/${ID}/reset-mfa$`), "user.reset_team_member_mfa"],
  [null, /^workos\/team\/settings$/, "user.updated_team_settings"],
  ["CREATE", /^workos\/environments$/, "user.created_environment"],
  [null, /^workos\/(environment|config)$/, "user.updated_environment"],
];

/** The action name of an admin event; Keycloak's own admin events are named `keycloak.<op>_<type>`. */
export function activityAction(operation: string, resourcePath: string, resourceType?: string): string {
  const path = resourcePath.replace(/^\/+/, "").replace(/\?.*$/, "");
  for (const [op, re, action] of RULES) if ((op === null || op === operation) && re.test(path)) return action;
  // another dashboard write: its operation and first segment, in the same form
  const dash = path.match(/^workos\/(?:dashboard\/)?([a-z-]+)/);
  if (dash) return `user.${operation.toLowerCase()}_${dash[1]!.replace(/-/g, "_")}`;
  return `keycloak.${operation.toLowerCase()}_${(resourceType ?? path.split("/")[0] ?? "resource").toLowerCase()}`;
}

export const SOURCE_LABEL: Record<string, string> = { dashboard: "Dashboard UI", admin_console: "Keycloak admin console", api: "API" };
