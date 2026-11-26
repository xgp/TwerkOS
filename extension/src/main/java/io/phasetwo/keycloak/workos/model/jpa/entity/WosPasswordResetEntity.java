package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_PASSWORD_RESET. */
@Entity
@Table(name = "WOS_PASSWORD_RESET")
public class WosPasswordResetEntity {
  @Id
  @Column(name = "ID", length = 64)
  private String id;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "USER_ID", length = 36)
  private String userId;

  @Column(name = "EMAIL", length = 255)
  private String email;

  @Column(name = "TOKEN_HASH", length = 64)
  private String tokenHash;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  @Column(name = "EXPIRES_AT")
  private Long expiresAt;

  @Column(name = "USED_AT")
  private Long usedAt;

  public String getId() {
    return id;
  }

  public void setId(String v) {
    this.id = v;
  }

  public String getRealmId() {
    return realmId;
  }

  public void setRealmId(String v) {
    this.realmId = v;
  }

  public String getUserId() {
    return userId;
  }

  public void setUserId(String v) {
    this.userId = v;
  }

  public String getEmail() {
    return email;
  }

  public void setEmail(String v) {
    this.email = v;
  }

  public String getTokenHash() {
    return tokenHash;
  }

  public void setTokenHash(String v) {
    this.tokenHash = v;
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
