package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_SSO_TOKEN. Standalone SSO API access token: hash of the token and the profile it answers with. */
@Getter
@Setter
@Entity
@Table(name = "WOS_SSO_TOKEN")
public class WosSsoTokenEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  @Access(AccessType.PROPERTY)
  protected String tokenHash;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "PROFILE", length = 1000000)
  protected String profile;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Override
  public boolean equals(Object o) {
    return this == o
        || (o instanceof WosSsoTokenEntity e && tokenHash != null && tokenHash.equals(e.tokenHash));
  }

  @Override
  public int hashCode() {
    return tokenHash == null ? 0 : tokenHash.hashCode();
  }
}
