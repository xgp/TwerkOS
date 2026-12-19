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
import java.util.Set;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.UserModel;

/**
 * Roles from directory groups (Directory Sync plan §5.4, D-99). A group maps to at most one role
 * ({@code ROLE_SLUG}). Once a directory maps any group, it decides the roles of the memberships it
 * manages: the mapped roles of the user's groups, the highest by the organization's priority list, or
 * all of them when the environment allows multiple roles; the default role when none of the user's
 * groups is mapped. A directory that maps no group leaves memberships' roles to the API and the
 * admin UI, while its directory users show the default role (D-125).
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
    // a deprovisioned member keeps the default role until reactivated (D-129)
    if ("inactive".equals(dir.status(o, u)) || dir.removed(o, u)) return false;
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
   * last mapping puts the group's members back on the default role, as WorkOS does (D-125).
   *
   * <p>Each of the group's members whose directory user's {@code role}/{@code roles} change gets
   * {@code dsync.user.updated} with them in {@code previous_attributes} and a new {@code
   * updated_at}, as WorkOS sends on a mapping change alone (D-125); each changed membership gets
   * {@code organization_membership.updated}.
   *
   * @return how many memberships changed
   */
  public int map(OrganizationModel o, WosDirectoryGroupEntity g, String slug) {
    if (slug != null && roles.envRole(slug) == null && !roles.isOrgRole(o, slug))
      throw new InvalidRole(slug);
    if (Objects.equals(slug, g.getRoleSlug())) return 0;
    boolean wasInUse = inUse(o.getId());
    Dsync dsync = new Dsync(ctx);
    List<WosDirectoryUserEntity> members = new DirectoryGroups(ctx).members(g);
    Map<String, Dsync.Before> before = new LinkedHashMap<>();
    for (WosDirectoryUserEntity e : members) {
      Dsync.Before b = dsync.before(e);
      if (b != null) before.put(e.getId(), b);
    }
    // the mapping is TwerkOS's, not the IdP's: the group's updated_at follows RAW only (D-98)
    g.setRoleSlug(slug);
    ctx.em.flush();
    int changed;
    if (wasInUse && !inUse(o.getId())) changed = resetAndReport(o, members);
    else changed = recomputeAndReport(o, wasInUse ? members : directoryUsers(o.getId()));
    for (WosDirectoryUserEntity e : members) {
      Dsync.Before b = before.get(e.getId());
      if (b == null) continue;
      Map<String, Object> now = dsync.userJson(e);
      if (Objects.equals(b.json().get("roles"), now.get("roles"))) continue;
      e.setUpdatedAt(Math.max(ctx.now(), e.getUpdatedAt() == null ? 0 : e.getUpdatedAt()));
      ctx.em.flush();
      dsync.reportUser(o.getId(), b, e);
    }
    return changed;
  }

  /**
   * After the directory's last mapping is cleared: the directory-managed memberships of these
   * directory users go back to the default role, each change reported with {@code
   * organization_membership.updated} (D-125).
   *
   * @return how many memberships changed
   */
  int resetAndReport(OrganizationModel o, Collection<WosDirectoryUserEntity> users) {
    Members members = new Members(ctx);
    List<String> wanted = List.of(roles.defaultRole());
    int n = 0;
    for (WosDirectoryUserEntity e : users) {
      if (DirectoryUsers.REMOVED.equals(e.getState())) continue;
      UserModel u = ctx.session.users().getUserById(ctx.realm, e.getUserId());
      if (u == null || !dir.isMember(o, u) || !dir.directoryManaged(o, u)) continue;
      if (new HashSet<>(roles.rolesOf(o, u)).equals(new HashSet<>(wanted))) continue;
      roles.setRoles(o, u, wanted, 422);
      dir.touchMembership(o, u);
      members.emitUpdated(o, u);
      n++;
    }
    return n;
  }

  // ------------------------------------------------------------------ inferred mappings (§7.1)

  /** A group-to-role mapping inferred from an imported directory's memberships. */
  public record Inferred(WosDirectoryGroupEntity group, String role, int members) {}

  /** The inferred mappings, and how many memberships confirming all of them would change. */
  public record Inference(List<Inferred> mappings, int membershipsChanged) {}

  /**
   * WorkOS has no API for a directory's group-to-role mappings (plan §7.1, D-123), so they are
   * inferred from the roles its imported memberships hold: a group maps to role R when R is the one
   * role besides the default that every member of the group holds, and no larger group of the same
   * role already holds all its members (a group whose members are all admins because they are also
   * in the admins' group says nothing). Nothing is inferred once the directory maps a group: the
   * operator has decided.
   */
  public Inference infer(OrganizationModel o) {
    if (o == null || inUse(o.getId())) return new Inference(List.of(), 0);
    String def = roles.defaultRole();
    DirectoryGroups groups = new DirectoryGroups(ctx);
    Map<String, Set<String>> heldBy = new LinkedHashMap<>();
    List<Inferred> candidates = new ArrayList<>();
    Map<String, Set<String>> membersOf = new LinkedHashMap<>();
    for (WosDirectoryGroupEntity g : groups.list(o.getId(), null, null, null, 0, 10_000)) {
      List<WosDirectoryUserEntity> members = groups.members(g);
      if (members.isEmpty()) continue;
      Set<String> common = null;
      Set<String> ids = new HashSet<>();
      for (WosDirectoryUserEntity e : members) {
        Set<String> held = heldBy.computeIfAbsent(e.getId(), k -> held(o, e));
        if (common == null) common = new HashSet<>(held);
        else common.retainAll(held);
        ids.add(e.getId());
      }
      common.remove(def);
      if (common.size() != 1) continue;
      candidates.add(new Inferred(g, common.iterator().next(), members.size()));
      membersOf.put(g.getId(), ids);
    }
    List<Inferred> out = new ArrayList<>();
    for (Inferred c : candidates) {
      Set<String> mine = membersOf.get(c.group().getId());
      boolean explained =
          candidates.stream()
              .filter(h -> h != c && h.role().equals(c.role()))
              .anyMatch(
                  h -> {
                    Set<String> theirs = membersOf.get(h.group().getId());
                    return theirs.containsAll(mine)
                        && (theirs.size() > mine.size()
                            || h.group().getId().compareTo(c.group().getId()) < 0);
                  });
      if (!explained) out.add(c);
    }
    return new Inference(out, changedBy(o, out, heldBy));
  }

  /** The roles the directory user's membership holds; empty when it has none here. */
  private Set<String> held(OrganizationModel o, WosDirectoryUserEntity e) {
    UserModel u = ctx.session.users().getUserById(ctx.realm, e.getUserId());
    if (u == null || !o.hasMembership(u)) return Set.of();
    return new HashSet<>(roles.rolesOf(o, u));
  }

  /** How many directory-managed memberships the mappings would change, as {@link #recompute}. */
  private int changedBy(
      OrganizationModel o, List<Inferred> mappings, Map<String, Set<String>> heldBy) {
    if (mappings.isEmpty()) return 0;
    Map<String, String> roleOf = new LinkedHashMap<>();
    for (Inferred i : mappings) roleOf.put(i.group().getId(), i.role());
    DirectoryGroups groups = new DirectoryGroups(ctx);
    List<String> priority = roles.effectivePriority(o);
    int n = 0;
    for (WosDirectoryUserEntity e : directoryUsers(o.getId())) {
      UserModel u = ctx.session.users().getUserById(ctx.realm, e.getUserId());
      if (u == null || !dir.isMember(o, u) || !dir.directoryManaged(o, u)) continue;
      List<String> mapped =
          groups.groupsOf(e).stream()
              .map(g -> roleOf.get(g.getId()))
              .filter(Objects::nonNull)
              .toList();
      List<String> wanted = resolve(mapped, priority, roles.multipleRoles(), roles.defaultRole());
      Set<String> held = heldBy.computeIfAbsent(e.getId(), k -> held(o, e));
      if (!held.equals(new HashSet<>(wanted))) n++;
    }
    return n;
  }

  /**
   * Confirms inferred mappings: the named groups take their inferred roles together, then every
   * directory user is recomputed once (so no member passes through the default role on the way).
   *
   * @return how many memberships changed
   * @throws IllegalArgumentException naming a group that has no inferred mapping
   */
  public int confirm(OrganizationModel o, Collection<String> groupIds) {
    Map<String, Inferred> byId = new LinkedHashMap<>();
    for (Inferred i : infer(o).mappings()) byId.put(i.group().getId(), i);
    for (String id : groupIds)
      if (!byId.containsKey(id))
        throw new IllegalArgumentException("No inferred role mapping for group " + id);
    for (String id : new LinkedHashSet<>(groupIds)) {
      Inferred i = byId.get(id);
      i.group().setRoleSlug(i.role());
    }
    ctx.em.flush();
    return recomputeAndReport(o, directoryUsers(o.getId()));
  }
}
