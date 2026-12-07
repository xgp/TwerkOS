package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_MIGRATION_ITEM: per-object import result (migration from WorkOS). */
@Getter
@Setter
@Entity
@Table(name = "WOS_MIGRATION_ITEM")
public class WosMigrationItemEntity {
  /** realm ID | kind | WorkOS ID. */
  @Id
  @Column(name = "ID", length = 200)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  @Column(name = "KIND", length = 32)
  protected String kind;

  @Column(name = "WORKOS_ID", length = 128)
  protected String workosId;

  /** SHA-256 of the source object: a re-run skips it when unchanged. */
  @Column(name = "SOURCE_HASH", length = 64)
  protected String sourceHash;

  /** ok, note, failed, skipped. */
  @Column(name = "STATUS", length = 16)
  protected String status;

  @Column(name = "MESSAGE", length = 1024)
  protected String message;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;
}
