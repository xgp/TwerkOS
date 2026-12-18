package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosSessionEntity;
import java.util.List;

/**
 * Removes this extension's rows when the Keycloak or Phase Two object they point at goes away
 * (the tables have no foreign keys: data-model.md §2). Called by the write paths and by the listener
 * for deletions made outside this API.
 */
public final class Cleanup {
  private final Ctx ctx;

  public Cleanup(Ctx ctx) {
    this.ctx = ctx;
  }

  private int del(String entity, String where, Object... kv) {
    var q =
        ctx.em
            .createQuery("delete from " + entity + " e where e.realmId = :r and " + where)
            .setParameter("r", ctx.realm.getId());
    for (int i = 0; i < kv.length; i += 2) q.setParameter((String) kv[i], kv[i + 1]);
    return q.executeUpdate();
  }

  /** Everything of a user: sessions and their refresh tokens, pending steps, codes, resets, factors, challenges, hosted state, directory users and their group memberships, ID-map rows. */
  public void userRemoved(String userId) {
    List<String> sessions =
        ctx.em
            .createQuery(
                "select s.id from WosSessionEntity s where s.realmId = :r and s.userId = :u",
                String.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("u", userId)
            .getResultList();
    if (!sessions.isEmpty())
      ctx.em
          .createQuery("delete from WosRefreshTokenEntity t where t.sessionId in :s")
          .setParameter("s", sessions)
          .executeUpdate();
    // the directory users' group memberships go before the directory users they name (D-97)
    del(
        "WosDirectoryGroupMemberEntity",
        "e.directoryUserId in (select d.id from WosDirectoryUserEntity d where d.realmId = :r and d.userId = :u)",
        "u",
        userId);
    for (String e :
        List.of(
            "WosSessionEntity",
            "WosPendingAuthEntity",
            "WosOneTimeCodeEntity",
            "WosPasswordResetEntity",
            "WosAuthFactorEntity",
            "WosChallengeEntity",
            "WosAuthRequestEntity",
            "WosAuthCodeEntity",
            "WosDirectoryUserEntity")) del(e, "e.userId = :u", "u", userId);
    del("WosIdMapEntity", "e.kind = 'membership' and e.internalId like :p", "p", "%:" + userId);
  }

  /** Everything of an organization: its shadow, domain and role rows, portal links, its directory's rows ({@link #directoryRemoved}), ID-map rows; its invitations are revoked and its sessions ended. */
  public void organizationRemoved(String orgId) {
    Sessions sessions = new Sessions(ctx);
    for (WosSessionEntity s :
        ctx.em
            .createQuery(
                "select s from WosSessionEntity s where s.realmId = :r and s.organizationId = :o and s.status = 'active'",
                WosSessionEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("o", orgId)
            .getResultList()) sessions.revoke(s);
    for (WosInvitationEntity i :
        ctx.em
            .createQuery(
                "select i from WosInvitationEntity i where i.realmId = :r and i.orgId = :o and i.state = 'pending'",
                WosInvitationEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("o", orgId)
            .getResultList()) {
      i.setState("revoked");
      i.setRevokedAt(ctx.now());
      i.setUpdatedAt(ctx.now());
      i.setP2InvitationId(null);
    }
    directoryRemoved(orgId);
    for (String e :
        List.of("WosOrgEntity", "WosOrgDomainEntity", "WosOrgRoleEntity", "WosPortalLinkEntity"))
      del(e, "e.orgId = :o", "o", orgId);
    del("WosIdMapEntity", "e.kind = 'membership' and e.internalId like :p", "p", orgId + ":%");
  }

  /**
   * The rows of an organization's directory: its directory users, groups and group memberships, and
   * the id-map rows of its id and {@code external_key} (with the organization, or the directory's
   * delete, plan §5.5).
   */
  public void directoryRemoved(String orgId) {
    // the directory's group memberships go before the groups they name (D-97)
    del(
        "WosDirectoryGroupMemberEntity",
        "e.groupId in (select g.id from WosDirectoryGroupEntity g where g.realmId = :r and g.orgId = :o)",
        "o",
        orgId);
    for (String e : List.of("WosDirectoryUserEntity", "WosDirectoryGroupEntity"))
      del(e, "e.orgId = :o", "o", orgId);
    // the directory's id and external_key (core/Directories)
    del(
        "WosIdMapEntity",
        "e.kind in ('directory', 'directory_key') and e.internalId = :o",
        "o",
        orgId);
  }

  /** A membership that ended: its ID-map row. Sessions are handled by the caller (D-24 or deactivation). */
  public void membershipRemoved(String orgId, String userId) {
    del("WosIdMapEntity", "e.kind = 'membership' and e.internalId = :i", "i", orgId + ":" + userId);
  }

  /** Ends the user's sessions in one organization (deactivation, NS-11). */
  public void endSessions(String userId, String orgId) {
    Sessions sessions = new Sessions(ctx);
    for (WosSessionEntity s :
        ctx.em
            .createQuery(
                "select s from WosSessionEntity s where s.realmId = :r and s.userId = :u and s.organizationId = :o and s.status = 'active'",
                WosSessionEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("u", userId)
            .setParameter("o", orgId)
            .getResultList()) sessions.revoke(s);
  }
}
