package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryGroupEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The WorkOS API's directory users and groups (Directory Sync plan §6): {@code GET
 * /directories/{id}/users[/{userId}]} and {@code /groups[/{groupId}]}, and the deprecated {@code
 * /directory_users[/{id}]} and {@code /directory_groups[/{id}]}, with the answers WorkOS gave in a
 * live probe ({@code .dev/captures/dsync/workos-directory-users.json}, D-102): absolute cursors and
 * strict limits ({@link Keyset#absolutePage(Keyset.Source, java.util.function.Function, String,
 * String, String, String)}), only the users the API shows ({@link Dsync#visible}), {@code groups}
 * on every user of the deprecated routes and both spellings of the list metadata on their lists.
 */
public final class DsyncApi {
  private static final String USER = "Directory User";
  private static final String GROUP = "Directory Group";

  private final Ctx ctx;

  public DsyncApi(Ctx ctx) {
    this.ctx = ctx;
  }

  // the current routes

  /** {@code GET /directories/{id}/users}: filters {@code group}, {@code idp_id}, {@code email}. */
  public Map<String, Object> users(
      String directoryId,
      String group,
      String idpId,
      String email,
      String limit,
      String before,
      String after,
      String order) {
    String orgId = orgOf(directoryId);
    return Keyset.absolutePage(
        userSource(orgId, group, idpId, email),
        new Dsync(ctx)::userJson,
        limit,
        before,
        after,
        order);
  }

  /** {@code GET /directories/{id}/users/{userId}}. */
  public Map<String, Object> user(String directoryId, String userId) {
    String orgId = orgOf(directoryId);
    WosDirectoryUserEntity u = userById(userId);
    if (u == null || !orgId.equals(u.getOrgId())) throw WorkOSException.notFound(USER, userId);
    return new Dsync(ctx).userJson(u);
  }

  /** {@code GET /directories/{id}/groups}: filter {@code user}. */
  public Map<String, Object> groups(
      String directoryId, String user, String limit, String before, String after, String order) {
    String orgId = orgOf(directoryId);
    Dsync dsync = new Dsync(ctx);
    return Keyset.absolutePage(
        groupSource(orgId, user), g -> dsync.groupJson(g, false), limit, before, after, order);
  }

  /** {@code GET /directories/{id}/groups/{groupId}}. */
  public Map<String, Object> group(String directoryId, String groupId) {
    String orgId = orgOf(directoryId);
    WosDirectoryGroupEntity g = groupById(groupId);
    if (g == null || !orgId.equals(g.getOrgId())) throw WorkOSException.notFound(GROUP, groupId);
    return new Dsync(ctx).groupJson(g, false);
  }

  // the deprecated routes

  /**
   * {@code GET /directory_users}: {@code directory} or {@code group} is required, and {@code idp_id}
   * and {@code email} need {@code directory}, with WorkOS's 422s; each user carries its {@code
   * groups}.
   */
  public Map<String, Object> deprecatedUsers(
      String directory,
      String group,
      String idpId,
      String email,
      String limit,
      String before,
      String after,
      String order) {
    List<String[]> errors = new ArrayList<>();
    if (directory == null && group == null) {
      String both = "Please provide either \"directory\" or \"group\" parameters.";
      errors.add(new String[] {"directory", both});
      errors.add(new String[] {"group", both});
    }
    if (directory == null && idpId != null)
      errors.add(
          new String[] {
            "idp_id", "The \"directory\" parameter is required when \"idp_id\" is provided."
          });
    if (directory == null && email != null)
      errors.add(
          new String[] {
            "email", "The \"directory\" parameter is required when \"email\" is provided."
          });
    if (!errors.isEmpty()) throw WorkOSException.validation(errors);
    String orgId;
    if (directory != null) orgId = orgOf(directory);
    else {
      WosDirectoryGroupEntity g = groupById(group);
      orgId = g == null ? null : g.getOrgId();
    }
    Keyset.Source<WosDirectoryUserEntity> src =
        orgId == null ? Keyset.of(List.of()) : userSource(orgId, group, idpId, email);
    return withBothSpellings(
        Keyset.absolutePage(src, this::userWithGroups, limit, before, after, order));
  }

  /** {@code GET /directory_users/{id}}: the user with its {@code groups}. */
  public Map<String, Object> deprecatedUser(String id) {
    WosDirectoryUserEntity u = userById(id);
    if (u == null) throw WorkOSException.notFound(USER, id);
    return userWithGroups(u);
  }

  /** {@code GET /directory_groups}: {@code directory} or {@code user} is required. */
  public Map<String, Object> deprecatedGroups(
      String directory, String user, String limit, String before, String after, String order) {
    if (directory == null && user == null) {
      String both = "Please provide either \"directory\" or \"user\" parameters.";
      throw WorkOSException.validation(
          List.<String[]>of(new String[] {"directory", both}, new String[] {"user", both}));
    }
    String orgId;
    if (directory != null) orgId = orgOf(directory);
    else {
      WosDirectoryUserEntity u = userById(user);
      orgId = u == null ? null : u.getOrgId();
    }
    Dsync dsync = new Dsync(ctx);
    Keyset.Source<WosDirectoryGroupEntity> src =
        orgId == null ? Keyset.of(List.of()) : groupSource(orgId, user);
    return withBothSpellings(
        Keyset.absolutePage(src, g -> dsync.groupJson(g, false), limit, before, after, order));
  }

  /** {@code GET /directory_groups/{id}}: WorkOS answers an unknown group with a bare 404. */
  public Map<String, Object> deprecatedGroup(String id) {
    WosDirectoryGroupEntity g = groupById(id);
    if (g == null) throw new WorkOSException(404, Json.obj().with("message", "Not Found"));
    return new Dsync(ctx).groupJson(g, false);
  }

  // the admin UI (plan §8.2)

  /**
   * The admin UI's directory users of an organization, oldest first: those the API shows ({@code
   * active}, {@code inactive}), or one of those states; {@code group} a {@code directory_group_…}
   * id; {@code search} part of the email or name, any case.
   */
  public Keyset.Source<WosDirectoryUserEntity> dashboardUsers(
      String orgId, String state, String group, String search) {
    List<String> states =
        state == null ? List.of(DirectoryUsers.ACTIVE, DirectoryUsers.INACTIVE) : List.of(state);
    return userSource(orgId, group, null, states, null, search);
  }

  /** The admin UI's directory user: one the API shows, of this organization, or null. */
  public WosDirectoryUserEntity dashboardUser(String orgId, String id) {
    WosDirectoryUserEntity u = userById(id);
    return u != null && orgId.equals(u.getOrgId()) ? u : null;
  }

  /** The admin UI's groups of an organization, oldest first; {@code user} narrows to a member's. */
  public Keyset.Source<WosDirectoryGroupEntity> dashboardGroups(String orgId, String user) {
    return groupSource(orgId, user);
  }

  // helpers

  /** The organization ID of this environment's directory, or 404 {@code Directory not found}. */
  private String orgOf(String directoryId) {
    String orgId = directoryId == null ? null : new Directories(ctx).orgIdForId(directoryId);
    if (orgId == null || new Directory(ctx).orgs().getOrganizationById(ctx.realm, orgId) == null)
      throw WorkOSException.notFound("Directory", directoryId);
    return orgId;
  }

  /** The environment's directory user the API shows, by its {@code directory_user_…} id, or null. */
  private WosDirectoryUserEntity userById(String id) {
    WosDirectoryUserEntity u = id == null ? null : ctx.em.find(WosDirectoryUserEntity.class, id);
    return u != null && ctx.realm.getId().equals(u.getRealmId()) && Dsync.visible(u) ? u : null;
  }

  private WosDirectoryGroupEntity groupById(String id) {
    WosDirectoryGroupEntity g = id == null ? null : ctx.em.find(WosDirectoryGroupEntity.class, id);
    return g != null && ctx.realm.getId().equals(g.getRealmId()) ? g : null;
  }

  private Map<String, Object> userWithGroups(WosDirectoryUserEntity u) {
    Dsync dsync = new Dsync(ctx);
    Map<String, Object> j = dsync.userJson(u);
    j.put(
        "groups",
        new DirectoryGroups(ctx)
            .groupsOf(u).stream().map(g -> (Object) dsync.groupJson(g, false)).toList());
    return j;
  }

  /** Whether {@code name}, or the first and last name together, contain the lower-case text. */
  private static boolean nameMatches(Map<String, Object> f, String part) {
    String first = f.get("first_name") instanceof String s ? s : "";
    String last = f.get("last_name") instanceof String s ? s : "";
    String name = f.get("name") instanceof String s ? s : "";
    return (first + " " + last).toLowerCase(Locale.ROOT).contains(part)
        || name.toLowerCase(Locale.ROOT).contains(part);
  }

  /** WorkOS's deprecated lists carry {@code listMetadata} as well. */
  private static Map<String, Object> withBothSpellings(Map<String, Object> page) {
    page.put("listMetadata", page.get("list_metadata"));
    return page;
  }

  /**
   * The organization's directory users the API shows, oldest first by creation, narrowed by group
   * membership and exact {@code idp_id} in the query. {@code email} (any case, as WorkOS matches it)
   * is the field computed from {@code RAW}, so that filter reads the directory's rows in memory.
   */
  private Keyset.Source<WosDirectoryUserEntity> userSource(
      String orgId, String group, String idpId, String email) {
    return userSource(
        orgId, group, idpId, List.of(DirectoryUsers.ACTIVE, DirectoryUsers.INACTIVE), email, null);
  }

  /**
   * As {@link #userSource(String, String, String, String)}, for the given states, with {@code
   * search} matching part of the email or the name in any case (in memory, as {@code email}).
   */
  private Keyset.Source<WosDirectoryUserEntity> userSource(
      String orgId, String group, String idpId, List<String> states, String email, String search) {
    Map<String, Object> p = new HashMap<>();
    p.put("r", ctx.realm.getId());
    p.put("o", orgId);
    p.put("states", states);
    StringBuilder where =
        new StringBuilder("e.realmId = :r and e.orgId = :o and e.state in :states");
    if (idpId != null) {
      where.append(" and e.idpId = :i");
      p.put("i", idpId);
    }
    if (group != null) {
      where.append(
          " and exists (select 1 from WosDirectoryGroupMemberEntity m where m.realmId = :r"
              + " and m.groupId = :g and m.directoryUserId = e.id)");
      p.put("g", group);
    }
    String w = where.toString();
    if (email != null || search != null) {
      String want = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
      String part = search == null ? null : search.trim().toLowerCase(Locale.ROOT);
      List<Keyset.Row<WosDirectoryUserEntity>> rows = new ArrayList<>();
      for (Object[] r :
          Keyset.query(
              ctx.em,
              "select e from WosDirectoryUserEntity e",
              w,
              "e.createdAt",
              "e.id",
              p,
              null,
              null,
              true,
              Integer.MAX_VALUE)) {
        WosDirectoryUserEntity u = (WosDirectoryUserEntity) r[0];
        Map<String, Object> f = DirectoryUsers.fields(u);
        String e = f.get("email") instanceof String s ? s.toLowerCase(Locale.ROOT) : null;
        if (want != null && !want.equals(e)) continue;
        if (part != null && (e == null || !e.contains(part)) && !nameMatches(f, part)) continue;
        rows.add(new Keyset.Row<>(u, new Keyset.Key(u.getCreatedAt(), u.getId())));
      }
      return Keyset.of(rows);
    }
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String publicId) {
        WosDirectoryUserEntity u =
            publicId == null ? null : ctx.em.find(WosDirectoryUserEntity.class, publicId);
        return u != null && ctx.realm.getId().equals(u.getRealmId())
            ? new Keyset.Key(u.getCreatedAt(), u.getId())
            : null;
      }

      @Override
      public List<Keyset.Row<WosDirectoryUserEntity>> fetch(Keyset.Key bound, boolean asc, int n) {
        List<Keyset.Row<WosDirectoryUserEntity>> out = new ArrayList<>();
        for (Object[] r :
            Keyset.query(
                ctx.em,
                "select e from WosDirectoryUserEntity e",
                w,
                "e.createdAt",
                "e.id",
                p,
                bound == null ? null : bound.t(),
                bound == null ? null : bound.id(),
                asc,
                n)) {
          WosDirectoryUserEntity u = (WosDirectoryUserEntity) r[0];
          out.add(new Keyset.Row<>(u, new Keyset.Key(u.getCreatedAt(), u.getId())));
        }
        return out;
      }
    };
  }

  /** The organization's directory groups, narrowed to those a directory user is a member of. */
  private Keyset.Source<WosDirectoryGroupEntity> groupSource(String orgId, String user) {
    Map<String, Object> p = new HashMap<>();
    p.put("r", ctx.realm.getId());
    p.put("o", orgId);
    StringBuilder where = new StringBuilder("g.realmId = :r and g.orgId = :o");
    if (user != null) {
      where.append(
          " and exists (select 1 from WosDirectoryGroupMemberEntity m where m.realmId = :r"
              + " and m.groupId = g.id and m.directoryUserId = :u)");
      p.put("u", user);
    }
    String w = where.toString();
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String publicId) {
        WosDirectoryGroupEntity g = groupById(publicId);
        return g == null ? null : new Keyset.Key(g.getCreatedAt(), g.getId());
      }

      @Override
      public List<Keyset.Row<WosDirectoryGroupEntity>> fetch(Keyset.Key bound, boolean asc, int n) {
        List<Keyset.Row<WosDirectoryGroupEntity>> out = new ArrayList<>();
        for (Object[] r :
            Keyset.query(
                ctx.em,
                "select g from WosDirectoryGroupEntity g",
                w,
                "g.createdAt",
                "g.id",
                p,
                bound == null ? null : bound.t(),
                bound == null ? null : bound.id(),
                asc,
                n)) {
          WosDirectoryGroupEntity g = (WosDirectoryGroupEntity) r[0];
          out.add(new Keyset.Row<>(g, new Keyset.Key(g.getCreatedAt(), g.getId())));
        }
        return out;
      }
    };
  }
}
