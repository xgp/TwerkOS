package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_EMAIL_LOG. An email the environment was asked to send, and its outcome (P2). */
@Getter
@Setter
@Entity
@Table(name = "WOS_EMAIL_LOG")
public class WosEmailLogEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  /** magic_auth, invitation, email_verification, password_reset, or other. */
  @Column(name = "TYPE", length = 32)
  protected String type;

  @Column(name = "TEMPLATE", length = 128)
  protected String template;

  @Column(name = "RECIPIENT", length = 320)
  protected String recipient;

  /** submitted, failed or not_sent. */
  @Column(name = "STATUS", length = 16)
  protected String status;

  @Column(name = "ERROR", length = 512)
  protected String error;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosEmailLogEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
