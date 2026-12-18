package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosEventEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookDeliveryEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookEndpointEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The environment's event log (NS-13). {@link #emit} appends an event in the caller's transaction,
 * so an event exists exactly when the write it describes committed, and queues one delivery per
 * subscribed webhook endpoint in the same transaction (the outbox, see {@link Webhooks}).
 */
public final class Events {
  /** Event names this server can produce. Any other name is refused where WorkOS refuses unknown names. */
  public static final Set<String> TYPES =
      Set.of(
          "user.created",
          "user.updated",
          "user.deleted",
          "organization.created",
          "organization.updated",
          "organization.deleted",
          "organization_domain.created",
          "organization_domain.updated",
          "organization_domain.deleted",
          "organization_domain.verified",
          "organization_domain.verification_failed",
          "organization_membership.created",
          "organization_membership.updated",
          "organization_membership.deleted",
          "invitation.created",
          "invitation.accepted",
          "invitation.revoked",
          "invitation.resent",
          "role.created",
          "role.updated",
          "role.deleted",
          "organization_role.created",
          "organization_role.updated",
          "organization_role.deleted",
          "permission.created",
          "permission.updated",
          "permission.deleted",
          "session.created",
          "session.revoked",
          "authentication.password_succeeded",
          "authentication.password_failed",
          "authentication.magic_auth_succeeded",
          "authentication.magic_auth_failed",
          "authentication.sso_succeeded",
          "authentication.oauth_succeeded",
          "authentication.mfa_succeeded",
          "authentication.email_verification_succeeded",
          "authentication.passkey_succeeded",
          "email_verification.created",
          "magic_auth.created",
          "password_reset.created",
          "password_reset.succeeded",
          "connection.activated",
          "connection.deactivated",
          "connection.deleted",
          Dsync.ACTIVATED,
          Dsync.DELETED,
          Dsync.USER_CREATED,
          Dsync.USER_UPDATED,
          Dsync.USER_DELETED,
          Dsync.GROUP_CREATED,
          Dsync.GROUP_UPDATED,
          Dsync.GROUP_DELETED,
          Dsync.GROUP_USER_ADDED,
          Dsync.GROUP_USER_REMOVED,
          Dsync.TOKEN_CREATED,
          Dsync.TOKEN_REVOKED);

  /**
   * Events WorkOS puts on the Events API only, never on webhooks (Directory Sync plan §5.5): no
   * delivery is queued for them, and the webhook dialog does not offer them.
   */
  public static final Set<String> EVENTS_API_ONLY =
      Set.of(Dsync.TOKEN_CREATED, Dsync.TOKEN_REVOKED);

  /**
   * Names WorkOS accepts that this server never produces (Directory Sync and the like). They are
   * accepted in filters and subscriptions, so an app written for WorkOS is not refused, and simply never fire.
   */
  public static boolean known(String name) {
    return TYPES.contains(name)
        || name.matches(
            "(dsync|connection|flag|api_key|vault|waitlist_user|group|organization_role|role|permission|user|session|authentication|organization|organization_domain|organization_membership|invitation|email_verification|magic_auth|password_reset)\\.[a-z0-9_.]+");
  }

  private final Ctx ctx;

  public Events(Ctx ctx) {
    this.ctx = ctx;
  }

  public void emit(String name, Map<String, Object> data) {
    emit(name, data, null, null);
  }

  /** @param orgInternalId the Phase Two organization the event concerns, for the organization_id filter; may be null */
  public void emit(String name, Map<String, Object> data, String orgInternalId, String clientId) {
    // a migration's import and sync write what WorkOS already announced: no second event, no
    // webhook (migration plan O-1). One check here, so no service can forget it.
    if (ctx.session.getAttribute(io.phasetwo.keycloak.workos.WorkOS.IMPORT_ATTR) != null) return;
    WosEventEntity e = new WosEventEntity();
    // monotonic: events of one request list in the order they were emitted (D-96)
    e.setId(Ids.monotonicId("event"));
    e.setRealmId(ctx.realm.getId());
    e.setEvent(name);
    e.setOrgId(orgInternalId);
    e.setUserId(userOf(data));
    e.setData(Json.write(data));
    e.setContext(Json.write(clientId == null ? Map.of() : Map.of("client_id", clientId)));
    e.setCreatedAt(ctx.now());
    ctx.em.persist(e);
    ctx.em.flush();
    if (EVENTS_API_ONLY.contains(name)) return;
    for (WosWebhookEndpointEntity ep :
        ctx.em
            .createQuery(
                "select w from WosWebhookEndpointEntity w where w.realmId = :r and w.status = 'enabled'",
                WosWebhookEndpointEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList()) {
      if (!subscribed(ep, name)) continue;
      WosWebhookDeliveryEntity d = new WosWebhookDeliveryEntity();
      d.setId(Ids.id("whd"));
      d.setRealmId(ctx.realm.getId());
      d.setEndpointId(ep.getId());
      d.setEventId(e.getId());
      d.setStatus("pending");
      d.setEventName(name);
      d.setTest(false);
      d.setAttempts(0);
      d.setNextAttemptAt(ctx.now());
      d.setCreatedAt(ctx.now());
      ctx.em.persist(d);
      ctx.em.flush();
    }
  }

  /**
   * The event log with the admin UI's filters (implementation spec 9.1), newest first by default:
   * event names, a time range (epoch millis, inclusive), the Phase Two organization, the user's public
   * ID, and {@code q}, an event ID or part of an event name. Null filters are ignored.
   */
  public Keyset.Source<Map<String, Object>> search(
      List<String> names, Long from, Long to, String orgInternalId, String userPublicId, String q) {
    StringBuilder where = new StringBuilder("e.realmId = :r");
    Map<String, Object> p = new LinkedHashMap<>();
    p.put("r", ctx.realm.getId());
    if (names != null && !names.isEmpty()) {
      where.append(" and e.event in :names");
      p.put("names", names);
    }
    if (from != null) {
      where.append(" and e.createdAt >= :from");
      p.put("from", from);
    }
    if (to != null) {
      where.append(" and e.createdAt <= :to");
      p.put("to", to);
    }
    if (orgInternalId != null) {
      where.append(" and e.orgId = :o");
      p.put("o", orgInternalId);
    }
    if (userPublicId != null) {
      where.append(" and e.userId = :u");
      p.put("u", userPublicId);
    }
    if (q != null && !q.isBlank()) {
      where.append(" and (e.id = :qid or lower(e.event) like :q)");
      p.put("qid", q.trim());
      p.put("q", "%" + q.trim().toLowerCase() + "%");
    }
    String w = where.toString();
    Keyset.Source<WosEventEntity> src =
        new Keyset.Source<>() {
          @Override
          public Keyset.Key cursor(String id) {
            WosEventEntity e = ctx.em.find(WosEventEntity.class, id);
            return e == null || !ctx.realm.getId().equals(e.getRealmId())
                ? null
                : new Keyset.Key(e.getCreatedAt(), e.getId());
          }

          @Override
          public List<Keyset.Row<WosEventEntity>> fetch(Keyset.Key bound, boolean asc, int n) {
            List<Keyset.Row<WosEventEntity>> out = new ArrayList<>();
            for (Object[] r :
                Keyset.query(
                    ctx.em,
                    "select e from WosEventEntity e",
                    w,
                    "e.createdAt",
                    "e.id",
                    p,
                    bound == null ? null : bound.t(),
                    bound == null ? null : bound.id(),
                    asc,
                    n)) {
              WosEventEntity e = (WosEventEntity) r[0];
              out.add(new Keyset.Row<>(e, new Keyset.Key(e.getCreatedAt(), e.getId())));
            }
            return out;
          }
        };
    return Keyset.map(src, this::dashboardJson);
  }

  /** One event of this environment as the admin UI's JSON, or null. */
  public Map<String, Object> find(String id) {
    WosEventEntity e = id == null ? null : ctx.em.find(WosEventEntity.class, id);
    return e == null || !ctx.realm.getId().equals(e.getRealmId()) ? null : dashboardJson(e);
  }

  /** The event JSON with the admin UI's extra fields: the organization's and user's public IDs. */
  private Map<String, Object> dashboardJson(WosEventEntity e) {
    Map<String, Object> j = eventJson(e);
    Object data = j.get("data");
    String org =
        data instanceof Map<?, ?> m && m.get("organization_id") instanceof String o
            ? o
            : data instanceof Map<?, ?> m2
                    && "organization".equals(m2.get("object"))
                    && m2.get("id") instanceof String o2
                ? o2
                : null;
    j.put("organization_id", org);
    j.put("user_id", e.getUserId());
    return j;
  }

  /** The public ID of the user an event's data is about: a user object's id, else its user_id. */
  static String userOf(Map<String, Object> data) {
    if (data == null) return null;
    if ("user".equals(data.get("object")) && data.get("id") instanceof String id) return id;
    return data.get("user_id") instanceof String u ? u : null;
  }

  @SuppressWarnings("unchecked")
  static boolean subscribed(WosWebhookEndpointEntity ep, String name) {
    try {
      return ((List<Object>)
              Json.MAPPER.readValue(ep.getEvents() == null ? "[]" : ep.getEvents(), List.class))
          .contains(name);
    } catch (Exception x) {
      return false;
    }
  }

  public static Map<String, Object> eventJson(WosEventEntity e) {
    return Json.obj()
        .with("object", "event")
        .with("id", e.getId())
        .with("event", e.getEvent())
        .with("data", Json.read(e.getData()))
        .with("created_at", Json.iso(e.getCreatedAt()))
        .with("context", Json.read(e.getContext()));
  }

  /** A copy of a WorkOS object without the keys an event payload does not carry. */
  public static Map<String, Object> without(Map<String, Object> m, String... keys) {
    Map<String, Object> c = new LinkedHashMap<>(m);
    for (String k : keys) c.remove(k);
    return c;
  }

  /** One page of the event log, oldest first. */
  public record Page(List<Map<String, Object>> data, boolean more) {}

  /**
   * Events matching {@code where} (JPQL over alias {@code e}, with {@code params}), after the event
   * with ID {@code after}, at most {@code limit}. Null when {@code after} is not an event of this
   * environment.
   */
  public Page page(String where, Map<String, Object> params, String after, int limit) {
    Long bt = null;
    String bid = null;
    if (after != null) {
      WosEventEntity c = ctx.em.find(WosEventEntity.class, after);
      if (c == null || !ctx.realm.getId().equals(c.getRealmId())) return null;
      bt = c.getCreatedAt();
      bid = c.getId();
    }
    List<Object[]> rows =
        Keyset.query(
            ctx.em,
            "select e from WosEventEntity e",
            where,
            "e.createdAt",
            "e.id",
            params,
            bt,
            bid,
            true,
            limit + 1);
    boolean more = rows.size() > limit;
    List<Map<String, Object>> data = new ArrayList<>();
    for (Object[] r : more ? rows.subList(0, limit) : rows)
      data.add(eventJson((WosEventEntity) r[0]));
    return new Page(data, more);
  }

  /**
   * The events about one user (public ID), newest first, before the event with ID {@code before}
   * (null: from the newest), at most {@code limit}. For the admin UI's user page.
   */
  public Page forUser(String userPublicId, String before, int limit) {
    Long bt = null;
    String bid = null;
    if (before != null) {
      WosEventEntity c = ctx.em.find(WosEventEntity.class, before);
      if (c == null || !ctx.realm.getId().equals(c.getRealmId())) return new Page(List.of(), false);
      bt = c.getCreatedAt();
      bid = c.getId();
    }
    List<Object[]> rows =
        Keyset.query(
            ctx.em,
            "select e from WosEventEntity e",
            "e.realmId = :r and e.userId = :u",
            "e.createdAt",
            "e.id",
            Map.of("r", ctx.realm.getId(), "u", userPublicId),
            bt,
            bid,
            false,
            limit + 1);
    boolean more = rows.size() > limit;
    List<Map<String, Object>> data = new ArrayList<>();
    for (Object[] r : more ? rows.subList(0, limit) : rows)
      data.add(eventJson((WosEventEntity) r[0]));
    return new Page(data, more);
  }
}
