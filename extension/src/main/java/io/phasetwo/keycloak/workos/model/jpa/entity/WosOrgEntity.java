package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_ORG. Organization shadow: public ID and timestamps, which Phase Two organizations do not have (NS-08). */
@Getter
@Setter
@Entity
@Table(name = "WOS_ORG")
public class WosOrgEntity {
  @Id
  @Column(name = "ORG_ID", length = 36)
  @Access(AccessType.PROPERTY)
  protected String orgId;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "PUBLIC_ID", length = 64)
  protected String publicId;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosOrgEntity e && orgId != null && orgId.equals(e.orgId));
  }

  @Override
  public int hashCode() {
    return orgId == null ? 0 : orgId.hashCode();
  }
}
