package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_AUTH_CODE. */
@Getter
@Setter
@Entity
@Table(name = "WOS_AUTH_CODE")
public class WosAuthCodeEntity {
  @Id
  @Column(name = "CODE_HASH", length = 64)
  @Access(AccessType.PROPERTY)
  protected String codeHash;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "CLIENT_ID", length = 64)
  protected String clientId;

  @Column(name = "REDIRECT_URI", length = 2048)
  protected String redirectUri;

  @Column(name = "CODE_CHALLENGE", length = 128)
  protected String codeChallenge;

  @Column(name = "USER_ID", length = 36)
  protected String userId;

  @Column(name = "ORGANIZATION_ID", length = 36)
  protected String organizationId;

  @Column(name = "AUTH_METHOD", length = 32)
  protected String authMethod;

  @Column(name = "IDP_ALIAS", length = 255)
  protected String idpAlias;

  @Column(name = "AUTH_TIME")
  protected Long authTime;

  @Column(name = "KC_USER_SESSION_ID", length = 64)
  protected String kcUserSessionId;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "USED_AT")
  protected Long usedAt;

  @Column(name = "FLOW", length = 16)
  protected String flow;

  /** Impersonation (P2): JSON {@code {email, reason}} of the team member, or null. */
  @Column(name = "IMPERSONATOR", length = 1024)
  protected String impersonator;

  @Override
  public boolean equals(Object o) {
    return this == o
        || (o instanceof WosAuthCodeEntity e && codeHash != null && codeHash.equals(e.codeHash));
  }

  @Override
  public int hashCode() {
    return codeHash == null ? 0 : codeHash.hashCode();
  }
}
