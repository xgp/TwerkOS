package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_ORG_DOMAIN. Organization-domain object: public ID, verification token and strategy, timestamps. Verified state stays in Phase Two. */
@Entity
@Table(name = "WOS_ORG_DOMAIN")
public class WosOrgDomainEntity {
  @Id
  @Column(name = "ID", length = 64)
  public String id;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "ORG_ID", length = 36)
  public String orgId;

  @Column(name = "DOMAIN", length = 255)
  public String domain;

  @Column(name = "STRATEGY", length = 16)
  public String strategy;

  @Column(name = "TOKEN", length = 64)
  public String token;

  @Column(name = "CREATED_AT")
  public Long createdAt;

  @Column(name = "UPDATED_AT")
  public Long updatedAt;
}
