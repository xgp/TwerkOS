package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_SESSION. */
@Entity
@Table(name = "WOS_SESSION")
public class WosSessionEntity {
  @Id
  @Column(name = "ID", length = 64)
  private String id;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "USER_ID", length = 36)
  private String userId;

  @Column(name = "CLIENT_ID", length = 64)
  private String clientId;

  @Column(name = "KC_USER_SESSION_ID", length = 64)
  private String kcUserSessionId;

  @Column(name = "ORGANIZATION_ID", length = 36)
  private String organizationId;

  @Column(name = "AUTH_METHOD", length = 32)
  private String authMethod;

  @Column(name = "IDP_ALIAS", length = 255)
  private String idpAlias;

  @Column(name = "AUTH_TIME")
  private Long authTime;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  @Column(name = "UPDATED_AT")
  private Long updatedAt;

  @Column(name = "EXPIRES_AT")
  private Long expiresAt;

  @Column(name = "STATUS", length = 16)
  private String status;

  @Column(name = "IP_ADDRESS", length = 64)
  private String ipAddress;

  @Column(name = "USER_AGENT", length = 512)
  private String userAgent;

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

  public String getClientId() {
    return clientId;
  }

  public void setClientId(String v) {
    this.clientId = v;
  }

  public String getKcUserSessionId() {
    return kcUserSessionId;
  }

  public void setKcUserSessionId(String v) {
    this.kcUserSessionId = v;
  }

  public String getOrganizationId() {
    return organizationId;
  }

  public void setOrganizationId(String v) {
    this.organizationId = v;
  }

  public String getAuthMethod() {
    return authMethod;
  }

  public void setAuthMethod(String v) {
    this.authMethod = v;
  }

  public String getIdpAlias() {
    return idpAlias;
  }

  public void setIdpAlias(String v) {
    this.idpAlias = v;
  }

  public Long getAuthTime() {
    return authTime;
  }

  public void setAuthTime(Long v) {
    this.authTime = v;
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

  public Long getExpiresAt() {
    return expiresAt;
  }

  public void setExpiresAt(Long v) {
    this.expiresAt = v;
  }

  public String getStatus() {
    return status;
  }

  public void setStatus(String v) {
    this.status = v;
  }

  public String getIpAddress() {
    return ipAddress;
  }

  public void setIpAddress(String v) {
    this.ipAddress = v;
  }

  public String getUserAgent() {
    return userAgent;
  }

  public void setUserAgent(String v) {
    this.userAgent = v;
  }
}
