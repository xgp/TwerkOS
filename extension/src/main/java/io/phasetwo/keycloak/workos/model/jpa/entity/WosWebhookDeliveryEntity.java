package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_WEBHOOK_DELIVERY. Webhook outbox: one row per event and endpoint, retried until delivered or given up. */
@Entity
@Table(name = "WOS_WEBHOOK_DELIVERY")
public class WosWebhookDeliveryEntity {
  @Id
  @Column(name = "ID", length = 64)
  public String id;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "ENDPOINT_ID", length = 64)
  public String endpointId;

  @Column(name = "EVENT_ID", length = 64)
  public String eventId;

  @Column(name = "STATUS", length = 16)
  public String status;

  @Column(name = "ATTEMPTS")
  public Integer attempts;

  @Column(name = "NEXT_ATTEMPT_AT")
  public Long nextAttemptAt;

  @Column(name = "LAST_STATUS")
  public Integer lastStatus;

  @Column(name = "LAST_ERROR", length = 512)
  public String lastError;

  @Column(name = "CREATED_AT")
  public Long createdAt;

  @Column(name = "DELIVERED_AT")
  public Long deliveredAt;
}
