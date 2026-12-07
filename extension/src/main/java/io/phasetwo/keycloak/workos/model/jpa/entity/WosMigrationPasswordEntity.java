package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_MIGRATION_PASSWORD: staged password hashes for users not imported yet; removed once applied (migration from WorkOS). */
@Getter
@Setter
@Entity
@Table(name = "WOS_MIGRATION_PASSWORD")
public class WosMigrationPasswordEntity {
  /** realm ID | SHA-256 of the lower-case email. */
  @Id
  @Column(name = "ID", length = 128)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  @Column(name = "EMAIL", length = 320)
  protected String email;

  /** the exported hash, encrypted. */
  @Column(name = "HASH_ENC", length = 1000000)
  protected String hashEnc;

  /** bcrypt, argon2id, pbkdf2, unsupported. */
  @Column(name = "FORMAT", length = 32)
  protected String format;

  @Column(name = "CREATED_AT")
  protected Long createdAt;
}
