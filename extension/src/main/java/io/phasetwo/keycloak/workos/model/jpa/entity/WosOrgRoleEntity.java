package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_ORG_ROLE. Organization-specific role: name, description and permissions of a Phase Two organization role that mirrors no environment role (NS-07). */
@Entity
@Table(name = "WOS_ORG_ROLE")
public class WosOrgRoleEntity {
  @Id
  @Column(name = "ID", length = 64)
  public String id;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "ORG_ID", length = 36)
  public String orgId;

  @Column(name = "SLUG", length = 128)
  public String slug;

  @Column(name = "NAME", length = 255)
  public String name;

  @Column(name = "DESCRIPTION", length = 1024)
  public String description;

  @Column(name = "PERMISSIONS", length = 1000000)
  public String permissions;

  @Column(name = "CREATED_AT")
  public Long createdAt;

  @Column(name = "UPDATED_AT")
  public Long updatedAt;
}
