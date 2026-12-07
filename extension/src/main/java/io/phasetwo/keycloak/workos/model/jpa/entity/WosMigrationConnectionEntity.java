package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_MIGRATION_CONNECTION: the SSO connection migration tracker (migration from WorkOS). */
@Getter
@Setter
@Entity
@Table(name = "WOS_MIGRATION_CONNECTION")
public class WosMigrationConnectionEntity {
  /** realm ID | WorkOS connection ID. */
  @Id
  @Column(name = "ID", length = 100)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  @Column(name = "CONNECTION_ID", length = 64)
  protected String connectionId;

  /** not_started, sent, url_added, verified (set); no_change and blocked are computed. */
  @Column(name = "STATUS", length = 16)
  protected String status;

  /** the connection file entry, encrypted, until the connection is imported. */
  @Column(name = "CONFIG_ENC", length = 1000000)
  protected String configEnc;

  @Column(name = "CURRENT_ACS_URL", length = 1024)
  protected String currentAcsUrl;

  @Column(name = "CONTACT_EMAIL", length = 320)
  protected String contactEmail;

  @Column(name = "NOTE", length = 1024)
  protected String note;

  @Column(name = "SENT_AT")
  protected Long sentAt;

  @Column(name = "VERIFIED_AT")
  protected Long verifiedAt;

  /** the URL the verifying sign-in was posted to. */
  @Column(name = "VERIFIED_URL", length = 1024)
  protected String verifiedUrl;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;
}
