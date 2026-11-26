package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_ORG_ROLE. Organization-specific role: name, description and permissions of a Phase Two organization role that mirrors no environment role (NS-07). */
@Getter
@Setter
@Entity
@Table(name = "WOS_ORG_ROLE")
public class WosOrgRoleEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "ORG_ID", length = 36)
  protected String orgId;

  @Column(name = "SLUG", length = 128)
  protected String slug;

  @Column(name = "NAME", length = 255)
  protected String name;

  @Column(name = "DESCRIPTION", length = 1024)
  protected String description;

  @Column(name = "PERMISSIONS", length = 1000000)
  protected String permissions;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosOrgRoleEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
