package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_MIGRATION_APP: integrations the operator adds by hand, and the ticks on derived ones (migration from WorkOS). */
@Getter
@Setter
@Entity
@Table(name = "WOS_MIGRATION_APP")
public class WosMigrationAppEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  @Column(name = "NAME", length = 255)
  protected String name;

  @Column(name = "KIND", length = 32)
  protected String kind;

  @Column(name = "CLIENT_ID", length = 64)
  protected String clientId;

  /** JSON: the manual checklist items ticked, for this and for derived entries. */
  @Column(name = "CHECKS", length = 1000000)
  protected String checks;

  @Column(name = "CREATED_AT")
  protected Long createdAt;
}
