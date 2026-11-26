package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_REFRESH_TOKEN. */
@Entity
@Table(name = "WOS_REFRESH_TOKEN")
public class WosRefreshTokenEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  private String tokenHash;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "SESSION_ID", length = 64)
  private String sessionId;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  @Column(name = "USED_AT")
  private Long usedAt;

  @Column(name = "SUCCESSOR_HASH", length = 64)
  private String successorHash;

  @Column(name = "SUCCESSOR_VALUE", length = 128)
  private String successorValue;

  @Column(name = "REVOKED")
  private Boolean revoked;

  public String getTokenHash() {
    return tokenHash;
  }

  public void setTokenHash(String v) {
    this.tokenHash = v;
  }

  public String getRealmId() {
    return realmId;
  }

  public void setRealmId(String v) {
    this.realmId = v;
  }

  public String getSessionId() {
    return sessionId;
  }

  public void setSessionId(String v) {
    this.sessionId = v;
  }

  public Long getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(Long v) {
    this.createdAt = v;
  }

  public Long getUsedAt() {
    return usedAt;
  }

  public void setUsedAt(Long v) {
    this.usedAt = v;
  }

  public String getSuccessorHash() {
    return successorHash;
  }

  public void setSuccessorHash(String v) {
    this.successorHash = v;
  }

  public String getSuccessorValue() {
    return successorValue;
  }

  public void setSuccessorValue(String v) {
    this.successorValue = v;
  }

  public Boolean getRevoked() {
    return revoked;
  }

  public void setRevoked(Boolean v) {
    this.revoked = v;
  }
}
