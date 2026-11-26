package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosEventEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookDeliveryEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookEndpointEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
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
          "connection.deleted");

  /**
   * Names real WorkOS accepts that this server never produces (Directory Sync and the like). They are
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
    WosEventEntity e = new WosEventEntity();
    e.id = Ids.id("event");
    e.realmId = ctx.realm.getId();
    e.event = name;
    e.orgId = orgInternalId;
    e.data = Json.write(data);
    e.context = Json.write(clientId == null ? Map.of() : Map.of("client_id", clientId));
    e.createdAt = ctx.now();
    ctx.em.persist(e);
    for (WosWebhookEndpointEntity ep :
        ctx.em
            .createQuery(
                "select w from WosWebhookEndpointEntity w where w.realmId = :r and w.status = 'enabled'",
                WosWebhookEndpointEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList()) {
      if (!subscribed(ep, name)) continue;
      WosWebhookDeliveryEntity d = new WosWebhookDeliveryEntity();
      d.id = Ids.id("whd");
      d.realmId = ctx.realm.getId();
      d.endpointId = ep.id;
      d.eventId = e.id;
      d.status = "pending";
      d.attempts = 0;
      d.nextAttemptAt = ctx.now();
      d.createdAt = ctx.now();
      ctx.em.persist(d);
    }
  }

  @SuppressWarnings("unchecked")
  static boolean subscribed(WosWebhookEndpointEntity ep, String name) {
    try {
      return ((List<Object>)
              Json.MAPPER.readValue(ep.events == null ? "[]" : ep.events, List.class))
          .contains(name);
    } catch (Exception x) {
      return false;
    }
  }

  public static Map<String, Object> eventJson(WosEventEntity e) {
    return Json.obj()
        .with("object", "event")
        .with("id", e.id)
        .with("event", e.event)
        .with("data", Json.read(e.data))
        .with("created_at", Json.iso(e.createdAt))
        .with("context", Json.read(e.context));
  }

  /** A copy of a WorkOS object without the keys an event payload does not carry. */
  public static Map<String, Object> without(Map<String, Object> m, String... keys) {
    Map<String, Object> c = new LinkedHashMap<>(m);
    for (String k : keys) c.remove(k);
    return c;
  }
}
