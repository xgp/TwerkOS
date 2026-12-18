package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.component.ComponentModel;

/**
 * Directory users, the rows of {@code WOS_DIRECTORY_USER} (Directory Sync plan §5.3). Each has two
 * ids, as WorkOS keeps them: {@code scim_user_…}, which the IdP stores and every SCIM response
 * names, and {@code directory_user_…}, the REST API's (§5.3.1). Every lookup is scoped to the
 * environment and the organization whose directory it is.
 */
@JBossLog
public final class DirectoryUsers {
  public static final String SCIM_PREFIX = "scim_user";
  public static final String ID_PREFIX = "directory_user";

  public static final String ACTIVE = "active";

  /** Deactivated by the IdP with {@code dsync-inactive-users = keep}: WorkOS's state (D-3). */
  public static final String INACTIVE = "inactive";

  /**
   * Deactivated by the IdP with {@code dsync-inactive-users = delete} (the default): the directory
   * user is deleted for the WorkOS API, while SCIM still shows the IdP its resource with {@code
   * active: false}, as WorkOS does (D-94). {@code active: true} brings it back with a new {@code
   * directory_user_…} id.
   */
  public static final String DELETED = "deleted";

  /**
   * Deleted by the IdP ({@code DELETE /Users/{id}}): gone from SCIM too (404, as WorkOS). The row is
   * kept so that SCIM does not show the Keycloak user, still an inactive member, as a new directory
   * user; a create for the same user replaces it with new ids (D-94).
   */
  public static final String REMOVED = "removed";

  private final Ctx ctx;

  public DirectoryUsers(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The organization's directory user with this {@code scim_user_…} id, or null. */
  public WosDirectoryUserEntity byScimId(String orgId, String scimId) {
    if (orgId == null || scimId == null) return null;
    return ctx.em
        .createQuery(
            "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.scimId = :s",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("s", scimId)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  /** The organization's directory user for this Keycloak user, or null. */
  public WosDirectoryUserEntity byUser(String orgId, String userId) {
    if (orgId == null || userId == null) return null;
    return ctx.em
        .createQuery(
            "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.userId = :u",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("u", userId)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  /**
   * The organization's directory users whose {@code IDP_ID} is exactly this SCIM {@code externalId}
   * (RFC 7643: {@code caseExact}). WorkOS does not keep it unique, so there may be several (D-94).
   */
  public List<WosDirectoryUserEntity> byIdpId(String orgId, String idpId) {
    if (orgId == null || idpId == null) return List.of();
    return ctx.em
        .createQuery(
            "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.idpId = :i order by e.createdAt, e.id",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("i", idpId)
        .getResultList();
  }

  /** Whether this environment keeps a deactivated directory user ({@code keep}, D-3). */
  public boolean keepsInactive() {
    return "keep".equals(ctx.realm.getAttribute(WorkOS.CONFIG_DSYNC_INACTIVE_USERS));
  }

  /**
   * The IdP deactivated the user (D-3): {@link #INACTIVE} with {@code keep}, else {@link #DELETED}.
   * Returns whether the state changed.
   */
  public boolean deactivate(WosDirectoryUserEntity e) {
    if (e == null || !ACTIVE.equals(e.getState())) return false;
    e.setState(keepsInactive() ? INACTIVE : DELETED);
    touch(e);
    return true;
  }

  /**
   * The IdP reactivated the user: an {@link #INACTIVE} one becomes active with its id, a {@link
   * #DELETED} one is a new directory user, with a new {@code directory_user_…} id and the same SCIM
   * id, as WorkOS does (Phase 0.8, D-94). Returns the active row, or null when nothing changed.
   */
  public WosDirectoryUserEntity reactivate(WosDirectoryUserEntity e) {
    if (e == null) return null;
    if (INACTIVE.equals(e.getState())) {
      e.setState(ACTIVE);
      touch(e);
      return e;
    }
    if (DELETED.equals(e.getState())) return replace(e, e.getScimId());
    return null;
  }

  /** The IdP deleted the SCIM resource: {@link #REMOVED}, and out of every group (D-98). */
  public void remove(WosDirectoryUserEntity e) {
    if (e == null || REMOVED.equals(e.getState())) return;
    e.setState(REMOVED);
    touch(e);
    new DirectoryGroups(ctx).removeEverywhere(e.getId());
  }

  /**
   * A create for a user whose resource the IdP deleted: a new directory user with new ids, as on
   * WorkOS, where a create after a {@code DELETE} answers a new {@code scim_user_…} id (D-94).
   */
  public WosDirectoryUserEntity recreate(WosDirectoryUserEntity e) {
    return replace(e, Ids.id(SCIM_PREFIX));
  }

  /** The row again as a new active directory user (the id is the primary key: a new row). */
  private WosDirectoryUserEntity replace(WosDirectoryUserEntity e, String scimId) {
    WosDirectoryUserEntity n = new WosDirectoryUserEntity();
    n.setId(Ids.id(ID_PREFIX));
    n.setScimId(scimId);
    n.setRealmId(e.getRealmId());
    n.setOrgId(e.getOrgId());
    n.setDirectoryId(e.getDirectoryId());
    n.setUserId(e.getUserId());
    n.setIdpId(e.getIdpId());
    n.setState(ACTIVE);
    n.setRaw(e.getRaw());
    n.setUserName(e.getUserName());
    n.setEmail(e.getEmail());
    n.setCustomAttributes(e.getCustomAttributes());
    long now = ctx.now();
    n.setCreatedAt(now);
    n.setUpdatedAt(now);
    // the unique keys (directory, user) and (directory, SCIM id) are the old row's
    ctx.em.remove(e);
    ctx.em.flush();
    ctx.em.persist(n);
    ctx.em.flush();
    DirectoryGroups groups = new DirectoryGroups(ctx);
    // a reactivation keeps the SCIM id and the groups; a create after DELETE has neither (D-98)
    if (scimId.equals(e.getScimId())) groups.moveMember(e.getId(), n.getId());
    else groups.removeEverywhere(e.getId());
    log.debugf("Directory user %s replaced by %s in %s", e.getId(), n.getId(), ctx.realm.getName());
    return n;
  }

  private void touch(WosDirectoryUserEntity e) {
    e.setUpdatedAt(Math.max(ctx.now(), e.getUpdatedAt() == null ? 0 : e.getUpdatedAt()));
    ctx.em.flush();
  }

  /**
   * The IdP wrote the user (a PUT or PATCH, plan §5.3.2): {@code RAW} becomes its new view, and
   * {@code IDP_ID}, {@code CUSTOM_ATTRIBUTES} and {@code UPDATED_AT} follow it. Makes the row when
   * the user has none yet (D-91).
   */
  public WosDirectoryUserEntity write(String orgId, String userId, Map<String, Object> raw) {
    WosDirectoryUserEntity e = ensure(orgId, userId, null, null);
    if (e == null) return null;
    ComponentModel c = new Directories(ctx).component(orgId);
    e.setRaw(Json.write(raw));
    keys(e, raw);
    e.setIdpId(raw.get("externalId") instanceof String s ? s : null);
    e.setCustomAttributes(Json.write(DirectoryUserFields.customAttributes(raw, mappings(c))));
    e.setUpdatedAt(Math.max(ctx.now(), e.getUpdatedAt() == null ? 0 : e.getUpdatedAt()));
    ctx.em.flush();
    return e;
  }

  /**
   * The organization's directory user for this Keycloak user, made with new ids when it has none
   * (D-91): on a create, and for a user SCIM shows that no row describes yet (provisioned through
   * Phase Two's URL before TwerkOS, or adopted). {@code raw} is the IdP's JSON, or null.
   */
  public WosDirectoryUserEntity ensure(String orgId, String userId, String raw, String idpId) {
    WosDirectoryUserEntity e = byUser(orgId, userId);
    if (e != null) return e;
    ComponentModel c = new Directories(ctx).ensure(orgId);
    if (c == null) return null;
    long now = ctx.now();
    e = new WosDirectoryUserEntity();
    e.setId(Ids.id(ID_PREFIX));
    e.setScimId(Ids.id(SCIM_PREFIX));
    e.setRealmId(ctx.realm.getId());
    e.setOrgId(orgId);
    e.setDirectoryId(c.get(Directories.ID));
    e.setUserId(userId);
    e.setIdpId(idpId);
    e.setState(ACTIVE);
    e.setRaw(raw);
    if (raw != null) {
      Map<String, Object> view = Json.read(raw);
      keys(e, view);
      e.setCustomAttributes(Json.write(DirectoryUserFields.customAttributes(view, mappings(c))));
    }
    e.setCreatedAt(now);
    e.setUpdatedAt(now);
    ctx.em.persist(e);
    ctx.em.flush();
    log.debugf(
        "Directory user %s (%s) for user %s in directory %s of %s",
        e.getId(), e.getScimId(), userId, e.getDirectoryId(), ctx.realm.getName());
    return e;
  }

  /**
   * The custom attribute mappings for a directory: the environment's {@code
   * dsync-custom-attributes} with the directory's overrides (plan §5.3.2, D-92). A stored setting
   * that no longer parses counts as none, with a warning, so that SCIM keeps working.
   */
  public List<DirectoryUserFields.Mapping> mappings(ComponentModel directory) {
    List<DirectoryUserFields.Mapping> env = List.of();
    try {
      env =
          DirectoryUserFields.parse(
              ctx.realm.getAttribute(WorkOS.CONFIG_DSYNC_CUSTOM_ATTRIBUTES), false);
    } catch (IllegalArgumentException ex) {
      log.warnf("Ignoring dsync-custom-attributes of %s: %s", ctx.realm.getName(), ex.getMessage());
    }
    if (directory == null) return env;
    try {
      return DirectoryUserFields.merge(
          env, DirectoryUserFields.parse(directory.get(Directories.CUSTOM_ATTRIBUTES), true));
    } catch (IllegalArgumentException ex) {
      log.warnf(
          "Ignoring the custom attribute overrides of directory %s: %s",
          directory.get(Directories.ID), ex.getMessage());
      return env;
    }
  }

  /** The lookup copies of {@code RAW}'s {@code userName} and the chosen email, lowercased (D-109). */
  private static void keys(WosDirectoryUserEntity e, Map<String, Object> raw) {
    e.setUserName(lower(raw.get("userName") instanceof String u ? u : null));
    e.setEmail(lower(DirectoryUserFields.email(raw)));
  }

  /** WorkOS compares {@code userName} and emails case-insensitively (D-109). */
  public static String lower(String s) {
    return s == null || s.isBlank() ? null : s.trim().toLowerCase(Locale.ROOT);
  }

  /**
   * Another of the directory's users with this {@code userName}, case-insensitively: deactivated
   * ones count, users the IdP deleted do not, as on WorkOS (D-109). Null when none.
   *
   * @param userId the Keycloak user being written, who does not count; null on a create
   */
  public WosDirectoryUserEntity userNameHolder(String orgId, String userName, String userId) {
    return holder(orgId, "e.userName", lower(userName), userId, "e.state <> :s", REMOVED);
  }

  /**
   * Another of the directory's active users with this email, case-insensitively; a deactivated
   * user's email is free, as on WorkOS (D-109). Null when none.
   */
  public WosDirectoryUserEntity emailHolder(String orgId, String email, String userId) {
    return holder(orgId, "e.email", lower(email), userId, "e.state = :s", ACTIVE);
  }

  private WosDirectoryUserEntity holder(
      String orgId, String column, String value, String userId, String stateRule, String state) {
    if (orgId == null || value == null) return null;
    var q =
        ctx.em
            .createQuery(
                "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o and "
                    + column
                    + " = :v and "
                    + stateRule
                    + (userId == null ? "" : " and e.userId <> :u")
                    + " order by e.createdAt, e.id",
                WosDirectoryUserEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("o", orgId)
            .setParameter("v", value)
            .setParameter("s", state);
    if (userId != null) q.setParameter("u", userId);
    return q.setMaxResults(1).getResultStream().findFirst().orElse(null);
  }

  /**
   * Start-up back-fill of the lookup columns for rows written before they existed (D-109),
   * idempotent. Returns the number of rows filled.
   */
  public int backfillKeys() {
    List<WosDirectoryUserEntity> rows =
        ctx.em
            .createQuery(
                "select e from WosDirectoryUserEntity e where e.realmId = :r and e.raw is not null"
                    + " and e.userName is null and e.email is null",
                WosDirectoryUserEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList();
    int n = 0;
    for (WosDirectoryUserEntity e : rows) {
      keys(e, Json.read(e.getRaw()));
      if (e.getUserName() != null || e.getEmail() != null) n++;
    }
    ctx.em.flush();
    return n;
  }

  /**
   * The directory user's fields from {@code idp_id} to {@code custom_attributes}, in WorkOS's order
   * ({@link DirectoryUserFields#fields}), read from {@code RAW} and the stored {@code
   * CUSTOM_ATTRIBUTES}.
   */
  public static Map<String, Object> fields(WosDirectoryUserEntity e) {
    Map<String, Object> raw = e.getRaw() == null ? Map.of() : Json.read(e.getRaw());
    Map<String, Object> custom =
        e.getCustomAttributes() == null ? Map.of() : Json.read(e.getCustomAttributes());
    Map<String, Object> out = DirectoryUserFields.fields(raw, custom);
    // the column is the write's answer to the IdP's externalId (D-86)
    if (out.get("idp_id") == null) out.put("idp_id", e.getIdpId());
    return out;
  }
}
