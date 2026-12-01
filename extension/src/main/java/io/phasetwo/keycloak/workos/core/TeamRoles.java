package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.models.AdminRoles;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;

/**
 * The admin UI's team roles (implementation spec UI-D3): composite realm roles of the master realm
 * ({@code dashboard-admin}, …), each granting a fixed set of the {@code <realm>-realm} client roles
 * on every environment. {@link #sync()} brings one environment's grants to the table below; it is
 * idempotent and runs when an environment is bound and when its type changes.
 */
@JBossLog
public final class TeamRoles {
  public static final String ADMIN = "dashboard-admin";
  public static final String DEVELOPER = "dashboard-developer";
  public static final String SANDBOX_DEVELOPER = "dashboard-sandbox-developer";
  public static final String SUPPORT = "dashboard-support";
  public static final String SUPPORT_VIEWER = "dashboard-support-viewer";

  /** Team role → display description, in order. */
  public static final Map<String, String> ROLES = new LinkedHashMap<>();

  static {
    ROLES.put(ADMIN, "Admin: every environment and the team");
    ROLES.put(DEVELOPER, "Developer: configure every environment");
    ROLES.put(SANDBOX_DEVELOPER, "Sandbox Developer: configure staging, read production");
    ROLES.put(SUPPORT, "Support: manage users, read the rest");
    ROLES.put(SUPPORT_VIEWER, "Support Viewer: read users and events");
  }

  private static final List<String> DEVELOPER_MANAGE =
      List.of(
          AdminRoles.MANAGE_REALM,
          AdminRoles.MANAGE_USERS,
          AdminRoles.MANAGE_CLIENTS,
          AdminRoles.MANAGE_IDENTITY_PROVIDERS,
          AdminRoles.MANAGE_EVENTS);
  private static final List<String> SUPPORT_GRANTS =
      List.of(
          AdminRoles.MANAGE_USERS,
          AdminRoles.VIEW_USERS,
          AdminRoles.VIEW_REALM,
          AdminRoles.VIEW_EVENTS,
          AdminRoles.VIEW_CLIENTS);
  private static final List<String> SUPPORT_VIEWER_GRANTS =
      List.of(AdminRoles.VIEW_USERS, AdminRoles.VIEW_REALM, AdminRoles.VIEW_EVENTS);

  private final Ctx ctx;

  public TeamRoles(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Creates the team roles if missing and sets this environment's grants in each. */
  public void sync() {
    RealmModel master = ctx.session.realms().getRealmByName(Config.getAdminRealm());
    ClientModel realmClient = ctx.realm.getMasterAdminClient();
    if (master == null || realmClient == null || master.getId().equals(ctx.realm.getId())) return;
    Set<String> available =
        realmClient.getRolesStream().map(RoleModel::getName).collect(Collectors.toSet());
    Set<String> views =
        available.stream().filter(r -> r.startsWith("view-")).collect(Collectors.toSet());
    Set<String> manages =
        available.stream().filter(r -> r.startsWith("manage-")).collect(Collectors.toSet());
    boolean production = WorkOS.ENVIRONMENT_PRODUCTION.equals(new Environment(ctx).type());

    Map<String, Set<String>> wanted = new LinkedHashMap<>();
    // Admin also impersonates users (admin UI P2), when the environment allows it
    Set<String> adminGrants = union(views, manages);
    if (available.contains(AdminRoles.IMPERSONATION))
      adminGrants = union(adminGrants, Set.of(AdminRoles.IMPERSONATION));
    wanted.put(ADMIN, adminGrants);
    Set<String> developer = union(views, Set.copyOf(DEVELOPER_MANAGE));
    wanted.put(DEVELOPER, developer);
    wanted.put(SANDBOX_DEVELOPER, production ? views : developer);
    wanted.put(SUPPORT, Set.copyOf(SUPPORT_GRANTS));
    wanted.put(SUPPORT_VIEWER, Set.copyOf(SUPPORT_VIEWER_GRANTS));

    for (var e : wanted.entrySet()) {
      RoleModel team = teamRole(master, e.getKey());
      Set<String> want = e.getValue();
      // remove this environment's grants that are no longer wanted (a type change)
      team.getCompositesStream()
          .filter(c -> c.isClientRole() && realmClient.getId().equals(c.getContainerId()))
          .filter(c -> !want.contains(c.getName()))
          .toList()
          .forEach(team::removeCompositeRole);
      for (String name : want) {
        RoleModel r = realmClient.getRole(name);
        if (r != null && !team.hasRole(r)) team.addCompositeRole(r);
      }
    }
    // Admin also creates environments and manages the team (master users)
    RoleModel admin = teamRole(master, ADMIN);
    RoleModel createRealm = master.getRole(AdminRoles.CREATE_REALM);
    if (createRealm != null && !admin.hasRole(createRealm)) admin.addCompositeRole(createRealm);
    ClientModel masterRealmClient = master.getMasterAdminClient();
    // the team's actions are admin events of the master realm (the Activity Log, spec 9.4)
    Activity.enable(master);
    if (masterRealmClient != null) {
      // view-events and view-realm of master: the Activity Log reads the master realm's admin
      // events
      for (String name :
          List.of(
              AdminRoles.MANAGE_USERS,
              AdminRoles.VIEW_USERS,
              AdminRoles.VIEW_EVENTS,
              AdminRoles.VIEW_REALM)) {
        RoleModel r = masterRealmClient.getRole(name);
        if (r != null && !admin.hasRole(r)) admin.addCompositeRole(r);
      }
    }
    log.debugf("Team roles synced for environment %s", ctx.realm.getName());
  }

  /** True when the user holds one of the team roles (directly or through a group). */
  public static boolean isMember(RealmModel master, UserModel user) {
    return ROLES.keySet().stream().map(master::getRole).anyMatch(r -> r != null && user.hasRole(r));
  }

  /** Distinct users holding one of the team roles directly. */
  public static long memberCount(KeycloakSession session, RealmModel master) {
    return ROLES.keySet().stream()
        .map(master::getRole)
        .filter(java.util.Objects::nonNull)
        .flatMap(r -> session.users().getRoleMembersStream(master, r))
        .map(UserModel::getId)
        .distinct()
        .count();
  }

  private static RoleModel teamRole(RealmModel master, String name) {
    RoleModel r = master.getRole(name);
    if (r == null) {
      r = master.addRole(name);
      r.setDescription(ROLES.get(name));
    }
    return r;
  }

  private static Set<String> union(Set<String> a, Set<String> b) {
    return java.util.stream.Stream.concat(a.stream(), b.stream()).collect(Collectors.toSet());
  }
}
