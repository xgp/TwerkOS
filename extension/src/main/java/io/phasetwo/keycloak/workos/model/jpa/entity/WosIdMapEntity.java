package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_ID_MAP. */
@Getter
@Setter
@Entity
@Table(name = "WOS_ID_MAP")
public class WosIdMapEntity {
  @Id
  @Column(name = "PUBLIC_ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String publicId;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "KIND", length = 32)
  protected String kind;

  @Column(name = "INTERNAL_ID", length = 255)
  protected String internalId;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Override
  public boolean equals(Object o) {
    return this == o
        || (o instanceof WosIdMapEntity e && publicId != null && publicId.equals(e.publicId));
  }

  @Override
  public int hashCode() {
    return publicId == null ? 0 : publicId.hashCode();
  }
}
