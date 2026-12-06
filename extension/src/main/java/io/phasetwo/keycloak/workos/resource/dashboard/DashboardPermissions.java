package io.phasetwo.keycloak.workos.resource.dashboard;

import java.util.LinkedHashMap;
import java.util.Map;
import org.keycloak.services.resources.admin.fgap.AdminPermissionEvaluator;

/**
 * The admin UI's permission areas (implementation spec §2.2), each a pair of Keycloak admin
 * permissions on the environment's realm. Every dashboard route calls one {@code require…} first;
 * {@link #summary()} tells the SPA which controls to show. The server check is the authority.
 */
public final class DashboardPermissions {
  private final AdminPermissionEvaluator auth;

  public DashboardPermissions(AdminPermissionEvaluator auth) {
    this.auth = auth;
  }

  /** Users, organizations, memberships, invitations, user sessions. */
  public void requireViewUsers() {
    auth.users().requireView();
  }

  public void requireManageUsers() {
    auth.users().requireManage();
  }

  /** Impersonating this user: Keycloak's {@code impersonation} role (admin UI P2). */
  public void requireImpersonate(org.keycloak.models.UserModel user) {
    auth.users().requireImpersonate(user);
  }

  /** Events, webhook deliveries, activity. */
  public void requireViewEvents() {
    auth.realm().requireViewEvents();
  }

  /** Settings, branding, emails, roles, permissions, Admin Portal settings; webhook endpoints. */
  public void requireViewRealm() {
    auth.realm().requireViewRealm();
  }

  public void requireManageRealm() {
    auth.realm().requireManageRealm();
  }

  /** Applications and API keys. */
  public void requireViewClients() {
    auth.clients().requireView();
  }

  /** Writing applications and API keys needs both the client and the realm permission. */
  public void requireManageClients() {
    auth.clients().requireManage();
    auth.realm().requireManageRealm();
  }

  /** SSO connections. */
  public void requireViewIdentityProviders() {
    auth.realm().requireViewIdentityProviders();
  }

  public void requireManageIdentityProviders() {
    auth.realm().requireManageIdentityProviders();
  }

  /**
   * Migration from WorkOS (migration plan O-7): it writes users and the realm's configuration at
   * once, so it needs both {@code manage-users} and {@code manage-realm}.
   */
  public void requireMigration() {
    auth.users().requireManage();
    auth.realm().requireManageRealm();
  }

  /** What the caller may do in this environment, by area, for the SPA to hide what it cannot. */
  public Map<String, Boolean> summary() {
    Map<String, Boolean> m = new LinkedHashMap<>();
    m.put("view_users", auth.users().canView());
    m.put("manage_users", auth.users().canManage());
    m.put("view_events", auth.realm().canViewEvents());
    m.put("view_realm", auth.realm().canViewRealm());
    m.put("manage_realm", auth.realm().canManageRealm());
    m.put("view_clients", auth.clients().canView());
    m.put("manage_clients", auth.clients().canManage() && auth.realm().canManageRealm());
    m.put("view_identity_providers", auth.realm().canViewIdentityProviders());
    m.put("manage_identity_providers", auth.realm().canManageIdentityProviders());
    m.put("migration", auth.users().canManage() && auth.realm().canManageRealm());
    return m;
  }
}
