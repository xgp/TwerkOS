package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_IDEMPOTENCY. Idempotency-Key records (NS-16): hash of the key, hash of the request, the encrypted response; kept 24 h. */
@Entity
@Table(name = "WOS_IDEMPOTENCY")
public class WosIdempotencyEntity {
  @Id
  @Column(name = "KEY_HASH", length = 64)
  public String keyHash;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "REQUEST_HASH", length = 64)
  public String requestHash;

  @Column(name = "STATUS")
  public Integer status;

  @Column(name = "RESPONSE_ENC", length = 1000000)
  public String responseEnc;

  @Column(name = "CREATED_AT")
  public Long createdAt;

  @Column(name = "EXPIRES_AT")
  public Long expiresAt;
}
