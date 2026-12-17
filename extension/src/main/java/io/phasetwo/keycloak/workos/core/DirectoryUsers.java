package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.List;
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
   * (RFC 7643: {@code caseExact}); at most one while the write refuses duplicates (D-86).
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

  /**
   * Whether another directory user of the organization than {@code userId}'s already has this
   * {@code externalId} (D-86: the write keeps it unique per directory).
   */
  public boolean idpIdTaken(String orgId, String idpId, String userId) {
    return byIdpId(orgId, idpId).stream().anyMatch(e -> !e.getUserId().equals(userId));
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
      e.setCustomAttributes(
          Json.write(DirectoryUserFields.customAttributes(Json.read(raw), mappings(c))));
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
