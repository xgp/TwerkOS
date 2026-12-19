package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * table WOS_MIGRATION_DIRECTORY: the directory migration tracker (Directory Sync plan §7.5, D-122).
 */
@Getter
@Setter
@Entity
@Table(name = "WOS_MIGRATION_DIRECTORY")
public class WosMigrationDirectoryEntity {
  /** realm ID | WorkOS directory ID. */
  @Id
  @Column(name = "ID", length = 100)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  @Column(name = "DIRECTORY_ID", length = 64)
  protected String directoryId;

  /** not_started, sent, url_changed (set by the operator); verified (by the first request). */
  @Column(name = "STATUS", length = 16)
  protected String status;

  @Column(name = "CONTACT_EMAIL", length = 320)
  protected String contactEmail;

  @Column(name = "NOTE", length = 1024)
  protected String note;

  @Column(name = "SENT_AT")
  protected Long sentAt;

  /** the first authenticated SCIM request at TwerkOS. */
  @Column(name = "VERIFIED_AT")
  protected Long verifiedAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;
}
