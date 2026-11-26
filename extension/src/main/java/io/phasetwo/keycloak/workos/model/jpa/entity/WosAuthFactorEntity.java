package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_AUTH_FACTOR. */
@Entity
@Table(name = "WOS_AUTH_FACTOR")
public class WosAuthFactorEntity {
  @Id
  @Column(name = "ID", length = 64)
  private String id;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "USER_ID", length = 36)
  private String userId;

  @Column(name = "TYPE", length = 16)
  private String type;

  @Column(name = "SECRET", length = 128)
  private String secret;

  @Column(name = "CREDENTIAL_ID", length = 36)
  private String credentialId;

  @Column(name = "ISSUER", length = 255)
  private String issuer;

  @Column(name = "USER_LABEL", length = 255)
  private String userLabel;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  @Column(name = "UPDATED_AT")
  private Long updatedAt;

  @Column(name = "VERIFIED")
  private Boolean verified;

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

  public String getType() {
    return type;
  }

  public void setType(String v) {
    this.type = v;
  }

  public String getSecret() {
    return secret;
  }

  public void setSecret(String v) {
    this.secret = v;
  }

  public String getCredentialId() {
    return credentialId;
  }

  public void setCredentialId(String v) {
    this.credentialId = v;
  }

  public String getIssuer() {
    return issuer;
  }

  public void setIssuer(String v) {
    this.issuer = v;
  }

  public String getUserLabel() {
    return userLabel;
  }

  public void setUserLabel(String v) {
    this.userLabel = v;
  }

  public Long getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(Long v) {
    this.createdAt = v;
  }

  public Long getUpdatedAt() {
    return updatedAt;
  }

  public void setUpdatedAt(Long v) {
    this.updatedAt = v;
  }

  public Boolean getVerified() {
    return verified;
  }

  public void setVerified(Boolean v) {
    this.verified = v;
  }
}
