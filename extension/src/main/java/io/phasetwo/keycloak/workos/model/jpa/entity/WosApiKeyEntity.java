package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_API_KEY. */
@Getter
@Setter
@Entity
@Table(name = "WOS_API_KEY")
public class WosApiKeyEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "NAME", length = 255)
  protected String name;

  @Column(name = "KEY_HASH", length = 64)
  protected String keyHash;

  @Column(name = "PREFIX", length = 32)
  protected String prefix;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosApiKeyEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
