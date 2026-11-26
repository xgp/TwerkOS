package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_WEBHOOK_DELIVERY. Webhook outbox: one row per event and endpoint, retried until delivered or given up. */
@Getter
@Setter
@Entity
@Table(name = "WOS_WEBHOOK_DELIVERY")
public class WosWebhookDeliveryEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "ENDPOINT_ID", length = 64)
  protected String endpointId;

  @Column(name = "EVENT_ID", length = 64)
  protected String eventId;

  @Column(name = "STATUS", length = 16)
  protected String status;

  @Column(name = "ATTEMPTS")
  protected Integer attempts;

  @Column(name = "NEXT_ATTEMPT_AT")
  protected Long nextAttemptAt;

  @Column(name = "LAST_STATUS")
  protected Integer lastStatus;

  @Column(name = "LAST_ERROR", length = 512)
  protected String lastError;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "DELIVERED_AT")
  protected Long deliveredAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosWebhookDeliveryEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
