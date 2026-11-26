package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_PASSWORD_RESET. */
@Getter
@Setter
@Entity
@Table(name = "WOS_PASSWORD_RESET")
public class WosPasswordResetEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "USER_ID", length = 36)
  protected String userId;

  @Column(name = "EMAIL", length = 255)
  protected String email;

  @Column(name = "TOKEN_HASH", length = 64)
  protected String tokenHash;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "USED_AT")
  protected Long usedAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosPasswordResetEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
