package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_PENDING_AUTH. */
@Getter
@Setter
@Entity
@Table(name = "WOS_PENDING_AUTH")
public class WosPendingAuthEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  @Access(AccessType.PROPERTY)
  protected String tokenHash;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "CLIENT_ID", length = 64)
  protected String clientId;

  @Column(name = "USER_ID", length = 36)
  protected String userId;

  @Column(name = "STEP", length = 32)
  protected String step;

  @Column(name = "AUTH_METHOD", length = 32)
  protected String authMethod;

  @Column(name = "AUTH_TIME")
  protected Long authTime;

  @Column(name = "DATA", length = 2048)
  protected String data;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "USED_AT")
  protected Long usedAt;

  @Override
  public boolean equals(Object o) {
    return this == o
        || (o instanceof WosPendingAuthEntity e
            && tokenHash != null
            && tokenHash.equals(e.tokenHash));
  }

  @Override
  public int hashCode() {
    return tokenHash == null ? 0 : tokenHash.hashCode();
  }
}
