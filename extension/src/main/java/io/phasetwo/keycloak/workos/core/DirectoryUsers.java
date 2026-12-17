package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Ids;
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
    e.setCreatedAt(now);
    e.setUpdatedAt(now);
    ctx.em.persist(e);
    ctx.em.flush();
    log.debugf(
        "Directory user %s (%s) for user %s in directory %s of %s",
        e.getId(), e.getScimId(), userId, e.getDirectoryId(), ctx.realm.getName());
    return e;
  }
}
