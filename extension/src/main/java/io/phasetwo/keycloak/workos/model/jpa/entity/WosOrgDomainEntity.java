package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_ORG_DOMAIN. Organization-domain object: public ID, verification token and strategy, timestamps. Verified state stays in Phase Two. */
@Getter
@Setter
@Entity
@Table(name = "WOS_ORG_DOMAIN")
public class WosOrgDomainEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "ORG_ID", length = 36)
  protected String orgId;

  @Column(name = "DOMAIN", length = 255)
  protected String domain;

  @Column(name = "STRATEGY", length = 16)
  protected String strategy;

  @Column(name = "TOKEN", length = 64)
  protected String token;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  /** Whether the domain policy covers this domain (null: yes, once verified). */
  @Column(name = "IN_DOMAIN_POLICY")
  protected Boolean inDomainPolicy;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosOrgDomainEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
