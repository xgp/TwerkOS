package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_CHALLENGE. */
@Getter
@Setter
@Entity
@Table(name = "WOS_CHALLENGE")
public class WosChallengeEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "FACTOR_ID", length = 64)
  protected String factorId;

  @Column(name = "USER_ID", length = 36)
  protected String userId;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "ATTEMPTS")
  protected Integer attempts;

  @Column(name = "VERIFIED_AT")
  protected Long verifiedAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosChallengeEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
