package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_WEBHOOK_ENDPOINT. Webhook endpoint of an environment. The signing secret is encrypted. */
@Getter
@Setter
@Entity
@Table(name = "WOS_WEBHOOK_ENDPOINT")
public class WosWebhookEndpointEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "URL", length = 1024)
  protected String url;

  @Column(name = "SECRET_ENC", length = 512)
  protected String secretEnc;

  @Column(name = "EVENTS", length = 1000000)
  protected String events;

  @Column(name = "STATUS", length = 16)
  protected String status;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosWebhookEndpointEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
