package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_ONE_TIME_CODE. */
@Getter
@Setter
@Entity
@Table(name = "WOS_ONE_TIME_CODE")
public class WosOneTimeCodeEntity {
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

  @Column(name = "KIND", length = 32)
  protected String kind;

  @Column(name = "CODE", length = 16)
  protected String code;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "ATTEMPTS")
  protected Integer attempts;

  @Column(name = "USED_AT")
  protected Long usedAt;

  @Column(name = "SUPERSEDED")
  protected Boolean superseded;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosOneTimeCodeEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
