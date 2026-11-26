package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_SSO_TOKEN. Standalone SSO API access token: hash of the token and the profile it answers with. */
@Entity
@Table(name = "WOS_SSO_TOKEN")
public class WosSsoTokenEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  public String tokenHash;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "PROFILE", length = 1000000)
  public String profile;

  @Column(name = "CREATED_AT")
  public Long createdAt;

  @Column(name = "EXPIRES_AT")
  public Long expiresAt;
}
