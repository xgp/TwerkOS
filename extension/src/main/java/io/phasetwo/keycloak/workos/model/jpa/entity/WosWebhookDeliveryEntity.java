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

  /** A delivery made by "Send test event": its payload is {@link #payload}, not an event of the log. */
  @Column(name = "IS_TEST")
  protected Boolean test;

  /** Test deliveries: the event JSON sent. */
  @Column(name = "PAYLOAD", length = 1000000)
  protected String payload;

  /** The event name, for the delivery list's filter (set for every delivery made since step 9). */
  @Column(name = "EVENT_NAME", length = 64)
  protected String eventName;

  /** The first 4 KB of the receiver's last answer. */
  @Column(name = "RESPONSE_BODY", length = 4096)
  protected String responseBody;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosWebhookDeliveryEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
