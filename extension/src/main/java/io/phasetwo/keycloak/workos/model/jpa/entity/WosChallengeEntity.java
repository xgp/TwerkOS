package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_CHALLENGE. */
@Entity
@Table(name = "WOS_CHALLENGE")
public class WosChallengeEntity {
  @Id
  @Column(name = "ID", length = 64)
  private String id;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "FACTOR_ID", length = 64)
  private String factorId;

  @Column(name = "USER_ID", length = 36)
  private String userId;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  @Column(name = "EXPIRES_AT")
  private Long expiresAt;

  @Column(name = "ATTEMPTS")
  private Integer attempts;

  @Column(name = "VERIFIED_AT")
  private Long verifiedAt;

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

  public String getFactorId() {
    return factorId;
  }

  public void setFactorId(String v) {
    this.factorId = v;
  }

  public String getUserId() {
    return userId;
  }

  public void setUserId(String v) {
    this.userId = v;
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

  public Integer getAttempts() {
    return attempts;
  }

  public void setAttempts(Integer v) {
    this.attempts = v;
  }

  public Long getVerifiedAt() {
    return verifiedAt;
  }

  public void setVerifiedAt(Long v) {
    this.verifiedAt = v;
  }
}
