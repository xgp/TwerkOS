package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryGroupEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.UserModel;

/**
 * Roles from directory groups (Directory Sync plan §5.4, D-99). A group maps to at most one role
 * ({@code ROLE_SLUG}). Once a directory maps any group, it decides the roles of the memberships it
 * manages: the mapped roles of the user's groups, the highest by the organization's priority list, or
 * all of them when the environment allows multiple roles; the default role when none of the user's
 * groups is mapped. A directory that maps no group leaves roles to the API and the admin UI.
 *
 * <p>The roles are granted as every role is ({@link Roles#setRoles}), as the Phase Two organization
 * roles of the same name, so tokens, {@code organization_membership.role} and the directory user's
 * {@code role}/{@code roles} follow without more code.
 */
@JBossLog
public final class DirectoryRoles {
  private final Ctx ctx;
  private final Roles roles;
  private final Directory dir;

  public DirectoryRoles(Ctx ctx) {
    this.ctx = ctx;
    this.roles = new Roles(ctx);
    this.dir = new Directory(ctx);
  }

  /**
   * The resolver: the roles a member of groups mapped to {@code mapped} holds. Pure.
   *
   * @param mapped the mapped roles of the member's groups, valid ones only, in any order
   * @param priority the organization's priority list, highest first
   * @param multiple whether the environment allows multiple roles
   * @param defaultRole the environment's default role, for a member of no mapped group
   * @return the roles, highest priority first; never empty
   */
  public static List<String> resolve(
      Collection<String> mapped, List<String> priority, boolean multiple, String defaultRole) {
    List<String> ordered =
        Roles.order(new ArrayList<>(new LinkedHashSet<>(mapped)), priority).stream()
            .filter(Objects::nonNull)
            .toList();
    if (ordered.isEmpty()) return List.of(defaultRole);
    return multiple ? ordered : List.of(ordered.get(0));
  }

  /** Whether the organization's directory maps any group to a role. */
  public boolean inUse(String orgId) {
    return !ctx.em
        .createQuery(
            "select g.id from WosDirectoryGroupEntity g where g.realmId = :r and g.orgId = :o"
                + " and g.roleSlug is not null",
            String.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setMaxResults(1)
        .getResultList()
        .isEmpty();
  }

  /** The mapped role slugs of the directory user's groups (as stored; possibly no longer valid). */
  List<String> mappedRoles(WosDirectoryUserEntity e) {
    return ctx.em
        .createQuery(
            "select distinct g.roleSlug from WosDirectoryGroupMemberEntity m,"
                + " WosDirectoryGroupEntity g where m.realmId = :r and m.directoryUserId = :u"
                + " and g.id = m.groupId and g.realmId = :r and g.orgId = :o"
                + " and g.roleSlug is not null",
            String.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("u", e.getId())
        .setParameter("o", e.getOrgId())
        .getResultList();
  }

  /** The roles the directory gives this directory user in the organization. */
  public List<String> rolesFor(OrganizationModel o, WosDirectoryUserEntity e) {
    // a role deleted since it was mapped no longer counts
    List<String> valid =
        mappedRoles(e).stream()
            .filter(s -> roles.envRole(s) != null || roles.isOrgRole(o, s))
            .sorted()
            .toList();
    return resolve(valid, roles.effectivePriority(o), roles.multipleRoles(), roles.defaultRole());
  }

  /**
   * Gives the directory user's membership the roles its groups map to, when the directory maps any
   * group and manages the membership. Emits nothing: the caller reports the membership.
   *
   * @return true when the membership's roles changed
   */
  public boolean recompute(OrganizationModel o, WosDirectoryUserEntity e) {
    if (o == null || e == null || DirectoryUsers.REMOVED.equals(e.getState())) return false;
    if (!o.getId().equals(e.getOrgId()) || !inUse(o.getId())) return false;
    UserModel u = ctx.session.users().getUserById(ctx.realm, e.getUserId());
    if (u == null || !o.hasMembership(u) || !dir.directoryManaged(o, u)) return false;
    List<String> wanted = rolesFor(o, e);
    if (new HashSet<>(roles.rolesOf(o, u)).equals(new HashSet<>(wanted))) return false;
    roles.setRoles(o, u, wanted, 422);
    dir.touchMembership(o, u);
    log.debugf(
        "Directory roles %s for %s in %s of %s", wanted, e.getId(), o.getId(), ctx.realm.getName());
    return true;
  }

  /**
   * {@link #recompute} for each directory user, each changed membership reported with {@code
   * organization_membership.updated}.
   *
   * @return how many memberships changed
   */
  public int recomputeAndReport(OrganizationModel o, Collection<WosDirectoryUserEntity> users) {
    if (o == null || users.isEmpty() || !inUse(o.getId())) return 0;
    Members members = new Members(ctx);
    int n = 0;
    Map<String, WosDirectoryUserEntity> once = new LinkedHashMap<>();
    for (WosDirectoryUserEntity e : users) once.putIfAbsent(e.getId(), e);
    for (WosDirectoryUserEntity e : once.values()) {
      if (!recompute(o, e)) continue;
      members.emitUpdated(o, ctx.session.users().getUserById(ctx.realm, e.getUserId()));
      n++;
    }
    return n;
  }

  /** The directory users of the organization's directory that a recomputation may change. */
  List<WosDirectoryUserEntity> directoryUsers(String orgId) {
    return ctx.em
        .createQuery(
            "select u from WosDirectoryUserEntity u where u.realmId = :r and u.orgId = :o"
                + " and u.state <> :removed order by u.createdAt, u.id",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("removed", DirectoryUsers.REMOVED)
        .getResultList();
  }

  /** Thrown by {@link #map} for a slug that is not a role of the organization. */
  public static final class InvalidRole extends RuntimeException {
    InvalidRole(String slug) {
      super("No role " + slug + " in this organization");
    }
  }

  /**
   * {@link #map} for the admin UI, by the group's {@code directory_group_…} id.
   *
   * @return the group's mapping and how many memberships changed; null when the organization's
   *     directory has no such group
   */
  public Map<String, Object> mapGroup(OrganizationModel o, String groupId, String slug) {
    WosDirectoryGroupEntity g = new DirectoryGroups(ctx).byId(o.getId(), groupId);
    if (g == null) return null;
    int changed = map(o, g, slug);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("object", "directory_group_role");
    out.put("group_id", g.getId());
    out.put("name", g.getName());
    out.put("role_slug", g.getRoleSlug());
    out.put("memberships_updated", changed);
    return out;
  }

  /**
   * Maps the group to a role, or clears its mapping ({@code slug} null), and recomputes the
   * memberships it changes: the group's members, or every directory user when the directory starts
   * mapping groups with this one (the users in no mapped group go to the default role). Clearing the
   * last mapping leaves the roles as they are.
   *
   * @return how many memberships changed
   */
  public int map(OrganizationModel o, WosDirectoryGroupEntity g, String slug) {
    if (slug != null && roles.envRole(slug) == null && !roles.isOrgRole(o, slug))
      throw new InvalidRole(slug);
    if (Objects.equals(slug, g.getRoleSlug())) return 0;
    boolean wasInUse = inUse(o.getId());
    // the mapping is TwerkOS's, not the IdP's: the group's updated_at follows RAW only (D-98)
    g.setRoleSlug(slug);
    ctx.em.flush();
    List<WosDirectoryUserEntity> affected =
        wasInUse ? new DirectoryGroups(ctx).members(g) : directoryUsers(o.getId());
    return recomputeAndReport(o, affected);
  }
}
