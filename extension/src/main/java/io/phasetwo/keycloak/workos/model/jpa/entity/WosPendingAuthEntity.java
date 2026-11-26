package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_PENDING_AUTH. */
@Entity
@Table(name = "WOS_PENDING_AUTH")
public class WosPendingAuthEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  private String tokenHash;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "CLIENT_ID", length = 64)
  private String clientId;

  @Column(name = "USER_ID", length = 36)
  private String userId;

  @Column(name = "STEP", length = 32)
  private String step;

  @Column(name = "AUTH_METHOD", length = 32)
  private String authMethod;

  @Column(name = "AUTH_TIME")
  private Long authTime;

  @Column(name = "DATA", length = 2048)
  private String data;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  @Column(name = "EXPIRES_AT")
  private Long expiresAt;

  @Column(name = "USED_AT")
  private Long usedAt;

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

  public String getClientId() {
    return clientId;
  }

  public void setClientId(String v) {
    this.clientId = v;
  }

  public String getUserId() {
    return userId;
  }

  public void setUserId(String v) {
    this.userId = v;
  }

  public String getStep() {
    return step;
  }

  public void setStep(String v) {
    this.step = v;
  }

  public String getAuthMethod() {
    return authMethod;
  }

  public void setAuthMethod(String v) {
    this.authMethod = v;
  }

  public Long getAuthTime() {
    return authTime;
  }

  public void setAuthTime(Long v) {
    this.authTime = v;
  }

  public String getData() {
    return data;
  }

  public void setData(String v) {
    this.data = v;
  }

  public Long getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(Long v) {
    this.createdAt = v;
  }

  public Long getExpiresAt() {
    return expiresAt;
  }

  public void setExpiresAt(Long v) {
    this.expiresAt = v;
  }

  public Long getUsedAt() {
    return usedAt;
  }

  public void setUsedAt(Long v) {
    this.usedAt = v;
  }
}
