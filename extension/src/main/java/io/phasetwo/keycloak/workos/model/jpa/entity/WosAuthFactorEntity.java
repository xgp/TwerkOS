package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_AUTH_FACTOR. */
@Getter
@Setter
@Entity
@Table(name = "WOS_AUTH_FACTOR")
public class WosAuthFactorEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "USER_ID", length = 36)
  protected String userId;

  @Column(name = "TYPE", length = 16)
  protected String type;

  @Column(name = "SECRET", length = 128)
  protected String secret;

  @Column(name = "CREDENTIAL_ID", length = 36)
  protected String credentialId;

  @Column(name = "ISSUER", length = 255)
  protected String issuer;

  @Column(name = "USER_LABEL", length = 255)
  protected String userLabel;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  @Column(name = "VERIFIED")
  protected Boolean verified;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosAuthFactorEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
