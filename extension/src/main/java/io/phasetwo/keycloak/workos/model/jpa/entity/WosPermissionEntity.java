package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_PERMISSION. Permission catalogue of an environment. */
@Getter
@Setter
@Entity
@Table(name = "WOS_PERMISSION")
public class WosPermissionEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "SLUG", length = 128)
  protected String slug;

  @Column(name = "NAME", length = 255)
  protected String name;

  @Column(name = "DESCRIPTION", length = 1024)
  protected String description;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosPermissionEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
