package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_ORG. Organization shadow: public ID and timestamps, which Phase Two organizations do not have (NS-08). */
@Entity
@Table(name = "WOS_ORG")
public class WosOrgEntity {
  @Id
  @Column(name = "ORG_ID", length = 36)
  public String orgId;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "PUBLIC_ID", length = 64)
  public String publicId;

  @Column(name = "CREATED_AT")
  public Long createdAt;

  @Column(name = "UPDATED_AT")
  public Long updatedAt;
}
