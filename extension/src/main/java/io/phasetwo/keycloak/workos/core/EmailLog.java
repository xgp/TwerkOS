package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosEmailLogEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * Emails → Events (admin UI P2, implementation spec §8): a row per email the environment was asked
 * to send, written by the extension's mailer and by the {@code workos-email} template provider for
 * Keycloak's own emails. SMTP gives no delivery feedback, so the outcome is {@code submitted} (the
 * server accepted it), {@code failed} (with the error), or {@code not_sent} (the email type is
 * switched off). Kept 30 days.
 */
@JBossLog
public final class EmailLog {
  public static final long RETENTION = 30L * 24 * 3600 * 1000;

  /** Records an outcome; a failure to record is logged, never raised: the email matters more. */
  public static void record(
      KeycloakSession session,
      RealmModel realm,
      String type,
      String template,
      String recipient,
      String status,
      String error) {
    if (realm == null) return;
    try {
      EntityManager em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
      WosEmailLogEntity e = new WosEmailLogEntity();
      e.setId(Ids.id("email"));
      e.setRealmId(realm.getId());
      e.setType(type == null ? "other" : type);
      e.setTemplate(template);
      e.setRecipient(
          recipient == null ? null : recipient.substring(0, Math.min(320, recipient.length())));
      e.setStatus(status);
      e.setError(error == null ? null : error.substring(0, Math.min(512, error.length())));
      e.setCreatedAt(System.currentTimeMillis());
      em.persist(e);
      em.flush();
    } catch (RuntimeException x) {
      log.debugf(x, "Could not record the email log of %s", realm.getName());
    }
  }

  private final Ctx ctx;

  public EmailLog(Ctx ctx) {
    this.ctx = ctx;
  }

  static Map<String, Object> json(WosEmailLogEntity e) {
    return Json.obj()
        .with("object", "email_event")
        .with("id", e.getId())
        .with("type", e.getType())
        .with("template", e.getTemplate())
        .with("recipient", e.getRecipient())
        .with("status", e.getStatus())
        .with("error", e.getError())
        .with("created_at", Json.iso(e.getCreatedAt()));
  }

  /** The log, newest first, filtered by recipient or template ({@code q}), status and time. */
  public Keyset.Source<Map<String, Object>> search(String q, List<String> statuses, Long from) {
    StringBuilder where = new StringBuilder("e.realmId = :r");
    Map<String, Object> p = new HashMap<>();
    p.put("r", ctx.realm.getId());
    if (q != null && !q.isBlank()) {
      where.append(
          " and (lower(e.recipient) like :q or lower(e.template) like :q or e.type like :q)");
      p.put("q", "%" + q.trim().toLowerCase() + "%");
    }
    if (statuses != null && !statuses.isEmpty()) {
      where.append(" and e.status in :st");
      p.put("st", statuses);
    }
    long floor = ctx.now() - RETENTION;
    where.append(" and e.createdAt >= :from");
    p.put("from", from == null ? floor : Math.max(from, floor));
    String w = where.toString();
    Keyset.Source<WosEmailLogEntity> src =
        new Keyset.Source<>() {
          @Override
          public Keyset.Key cursor(String id) {
            WosEmailLogEntity e = ctx.em.find(WosEmailLogEntity.class, id);
            return e == null || !ctx.realm.getId().equals(e.getRealmId())
                ? null
                : new Keyset.Key(e.getCreatedAt(), e.getId());
          }

          @Override
          public List<Keyset.Row<WosEmailLogEntity>> fetch(Keyset.Key bound, boolean asc, int n) {
            List<Keyset.Row<WosEmailLogEntity>> out = new ArrayList<>();
            for (Object[] r :
                Keyset.query(
                    ctx.em,
                    "select e from WosEmailLogEntity e",
                    w,
                    "e.createdAt",
                    "e.id",
                    p,
                    bound == null ? null : bound.t(),
                    bound == null ? null : bound.id(),
                    asc,
                    n)) {
              WosEmailLogEntity e = (WosEmailLogEntity) r[0];
              out.add(new Keyset.Row<>(e, new Keyset.Key(e.getCreatedAt(), e.getId())));
            }
            return out;
          }
        };
    return Keyset.map(src, EmailLog::json);
  }
}
