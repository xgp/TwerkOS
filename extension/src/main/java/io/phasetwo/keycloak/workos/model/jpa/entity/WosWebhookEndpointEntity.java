package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_WEBHOOK_ENDPOINT. Webhook endpoint of an environment. The signing secret is encrypted. */
@Entity
@Table(name = "WOS_WEBHOOK_ENDPOINT")
public class WosWebhookEndpointEntity {
  @Id
  @Column(name = "ID", length = 64)
  public String id;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "URL", length = 1024)
  public String url;

  @Column(name = "SECRET_ENC", length = 512)
  public String secretEnc;

  @Column(name = "EVENTS", length = 1000000)
  public String events;

  @Column(name = "STATUS", length = 16)
  public String status;

  @Column(name = "CREATED_AT")
  public Long createdAt;

  @Column(name = "UPDATED_AT")
  public Long updatedAt;
}
