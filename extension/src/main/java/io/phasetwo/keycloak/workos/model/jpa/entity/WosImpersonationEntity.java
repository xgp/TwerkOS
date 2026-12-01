package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_IMPERSONATION. A one-time impersonation ticket (P2); stored hashed, 5 minutes. */
@Getter
@Setter
@Entity
@Table(name = "WOS_IMPERSONATION")
public class WosImpersonationEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  @Access(AccessType.PROPERTY)
  protected String tokenHash;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "USER_ID", length = 36)
  protected String userId;

  @Column(name = "ORG_ID", length = 36)
  protected String orgId;

  @Column(name = "CLIENT_ID", length = 64)
  protected String clientId;

  /** JSON {@code {email, reason}} of the team member. */
  @Column(name = "IMPERSONATOR", length = 1024)
  protected String impersonator;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "USED_AT")
  protected Long usedAt;

  @Override
  public boolean equals(Object o) {
    return this == o
        || (o instanceof WosImpersonationEntity e
            && tokenHash != null
            && tokenHash.equals(e.tokenHash));
  }

  @Override
  public int hashCode() {
    return tokenHash == null ? 0 : tokenHash.hashCode();
  }
}
