package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import jakarta.persistence.EntityManager;
import java.util.LinkedHashMap;
import java.util.Map;
import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * Deletes rows that have served their purpose. Correctness never depended on it (every read checks
 * expiry and use); this keeps the tables from growing without bound. Run at start and hourly.
 */
public final class Purge {
  static final long HOUR = 3600_000L, DAY = 24 * HOUR;

  /** How long the event log keeps events (WorkOS's Events API keeps 30 days). */
  public static final long EVENT_RETENTION = 30 * DAY;

  /** How long finished webhook deliveries are kept (the admin UI's delivery log, 30 days). */
  public static final long DELIVERY_RETENTION = 30 * DAY;

  private Purge() {}

  public static Map<String, Integer> run(KeycloakSession session) {
    EntityManager em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
    long now = System.currentTimeMillis();
    Map<String, Integer> n = new LinkedHashMap<>();
    // short-lived, single-use rows: kept a day past expiry so a replay can still be told from an
    // unknown value
    for (String e :
        new String[] {
          "WosAuthCodeEntity",
          "WosPendingAuthEntity",
          "WosOneTimeCodeEntity",
          "WosPasswordResetEntity",
          "WosChallengeEntity",
          "WosPortalLinkEntity"
        })
      n.put(
          e,
          em.createQuery("delete from " + e + " x where x.expiresAt < :t")
              .setParameter("t", now - DAY)
              .executeUpdate());
    n.put(
        "WosAuthRequestEntity",
        em.createQuery("delete from WosAuthRequestEntity x where x.expiresAt < :t")
            .setParameter("t", now - HOUR)
            .executeUpdate());
    n.put(
        "WosIdempotencyEntity",
        em.createQuery("delete from WosIdempotencyEntity x where x.expiresAt < :t")
            .setParameter("t", now)
            .executeUpdate());
    n.put(
        "WosSsoTokenEntity",
        em.createQuery("delete from WosSsoTokenEntity x where x.expiresAt < :t")
            .setParameter("t", now)
            .executeUpdate());
    n.put(
        "WosAuthFactorEntity",
        em.createQuery(
                "delete from WosAuthFactorEntity x where x.verified = false and x.createdAt < :t")
            .setParameter("t", now - DAY)
            .executeUpdate());
    // sessions past their lifetime end; ended sessions and their refresh tokens go after 30 days
    em.createQuery(
            "update WosSessionEntity s set s.status = 'expired', s.updatedAt = :now where s.status = 'active' and s.expiresAt < :now")
        .setParameter("now", now)
        .executeUpdate();
    n.put(
        "WosRefreshTokenEntity",
        em.createQuery(
                "delete from WosRefreshTokenEntity t where (t.usedAt is not null and t.usedAt < :used) or t.sessionId in (select s.id from WosSessionEntity s where s.status <> 'active' and s.updatedAt < :ended)")
            .setParameter("used", now - DAY)
            .setParameter("ended", now - 30 * DAY)
            .executeUpdate());
    n.put(
        "WosSessionEntity",
        em.createQuery(
                "delete from WosSessionEntity s where s.status <> 'active' and s.updatedAt < :t")
            .setParameter("t", now - 30 * DAY)
            .executeUpdate());
    // the outbox keeps finished deliveries 30 days for the admin UI's delivery log (WorkOS shows
    // the
    // past 30 days); the event log keeps 30 days
    n.put(
        "WosWebhookDeliveryEntity",
        em.createQuery(
                "delete from WosWebhookDeliveryEntity d where d.status <> 'pending' and d.createdAt < :t")
            .setParameter("t", now - DELIVERY_RETENTION)
            .executeUpdate());
    n.put(
        "WosEventEntity",
        em.createQuery(
                "delete from WosEventEntity e where e.createdAt < :t and not exists (select 1 from WosWebhookDeliveryEntity d where d.eventId = e.id and d.status = 'pending')")
            .setParameter("t", now - EVENT_RETENTION)
            .executeUpdate());
    n.put(
        "WosEmailLogEntity",
        em.createQuery("delete from WosEmailLogEntity e where e.createdAt < :t")
            .setParameter("t", now - EmailLog.RETENTION)
            .executeUpdate());
    // an invitation past its expiry no longer has a Phase Two row (NS-09)
    int unmirrored = 0;
    for (WosInvitationEntity i :
        em.createQuery(
                "select i from WosInvitationEntity i where i.state = 'pending' and i.expiresAt < :now and i.p2InvitationId is not null",
                WosInvitationEntity.class)
            .setParameter("now", now)
            .getResultList()) {
      RealmModel realm = session.realms().getRealm(i.getRealmId());
      if (realm == null) {
        i.setP2InvitationId(null);
        continue;
      }
      new Invitations(new Ctx(session, realm)).unmirror(i);
      unmirrored++;
    }
    n.put("expired invitations unmirrored", unmirrored);
    return n;
  }
}
