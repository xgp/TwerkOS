package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_ONE_TIME_CODE. */
@Entity
@Table(name = "WOS_ONE_TIME_CODE")
public class WosOneTimeCodeEntity {
  @Id
  @Column(name = "ID", length = 64)
  private String id;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "USER_ID", length = 36)
  private String userId;

  @Column(name = "EMAIL", length = 255)
  private String email;

  @Column(name = "KIND", length = 32)
  private String kind;

  @Column(name = "CODE", length = 16)
  private String code;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  @Column(name = "EXPIRES_AT")
  private Long expiresAt;

  @Column(name = "ATTEMPTS")
  private Integer attempts;

  @Column(name = "USED_AT")
  private Long usedAt;

  @Column(name = "SUPERSEDED")
  private Boolean superseded;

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

  public String getKind() {
    return kind;
  }

  public void setKind(String v) {
    this.kind = v;
  }

  public String getCode() {
    return code;
  }

  public void setCode(String v) {
    this.code = v;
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

  public Long getUsedAt() {
    return usedAt;
  }

  public void setUsedAt(Long v) {
    this.usedAt = v;
  }

  public Boolean getSuperseded() {
    return superseded;
  }

  public void setSuperseded(Boolean v) {
    this.superseded = v;
  }
}
