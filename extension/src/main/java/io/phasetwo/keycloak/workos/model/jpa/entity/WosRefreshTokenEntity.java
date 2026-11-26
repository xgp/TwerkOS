package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_REFRESH_TOKEN. */
@Getter
@Setter
@Entity
@Table(name = "WOS_REFRESH_TOKEN")
public class WosRefreshTokenEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  @Access(AccessType.PROPERTY)
  protected String tokenHash;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "SESSION_ID", length = 64)
  protected String sessionId;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "USED_AT")
  protected Long usedAt;

  @Column(name = "SUCCESSOR_HASH", length = 64)
  protected String successorHash;

  @Column(name = "SUCCESSOR_VALUE", length = 128)
  protected String successorValue;

  @Column(name = "REVOKED")
  protected Boolean revoked;

  @Override
  public boolean equals(Object o) {
    return this == o
        || (o instanceof WosRefreshTokenEntity e
            && tokenHash != null
            && tokenHash.equals(e.tokenHash));
  }

  @Override
  public int hashCode() {
    return tokenHash == null ? 0 : tokenHash.hashCode();
  }
}
