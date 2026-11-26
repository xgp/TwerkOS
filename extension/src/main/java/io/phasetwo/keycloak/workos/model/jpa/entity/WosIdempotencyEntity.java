package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_IDEMPOTENCY. Idempotency-Key records (NS-16): hash of the key, hash of the request, the encrypted response; kept 24 h. */
@Getter
@Setter
@Entity
@Table(name = "WOS_IDEMPOTENCY")
public class WosIdempotencyEntity {
  @Id
  @Column(name = "KEY_HASH", length = 64)
  @Access(AccessType.PROPERTY)
  protected String keyHash;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "REQUEST_HASH", length = 64)
  protected String requestHash;

  @Column(name = "STATUS")
  protected Integer status;

  @Column(name = "RESPONSE_ENC", length = 1000000)
  protected String responseEnc;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Override
  public boolean equals(Object o) {
    return this == o
        || (o instanceof WosIdempotencyEntity e && keyHash != null && keyHash.equals(e.keyHash));
  }

  @Override
  public int hashCode() {
    return keyHash == null ? 0 : keyHash.hashCode();
  }
}
