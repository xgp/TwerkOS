package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_AUTH_CODE. */
@Entity
@Table(name = "WOS_AUTH_CODE")
public class WosAuthCodeEntity {
  @Id
  @Column(name = "CODE_HASH", length = 64)
  private String codeHash;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "CLIENT_ID", length = 64)
  private String clientId;

  @Column(name = "REDIRECT_URI", length = 2048)
  private String redirectUri;

  @Column(name = "CODE_CHALLENGE", length = 128)
  private String codeChallenge;

  @Column(name = "USER_ID", length = 36)
  private String userId;

  @Column(name = "ORGANIZATION_ID", length = 36)
  private String organizationId;

  @Column(name = "AUTH_METHOD", length = 32)
  private String authMethod;

  @Column(name = "IDP_ALIAS", length = 255)
  private String idpAlias;

  @Column(name = "AUTH_TIME")
  private Long authTime;

  @Column(name = "KC_USER_SESSION_ID", length = 64)
  private String kcUserSessionId;

  @Column(name = "EXPIRES_AT")
  private Long expiresAt;

  @Column(name = "USED_AT")
  private Long usedAt;

  public String getCodeHash() {
    return codeHash;
  }

  public void setCodeHash(String v) {
    this.codeHash = v;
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

  public String getRedirectUri() {
    return redirectUri;
  }

  public void setRedirectUri(String v) {
    this.redirectUri = v;
  }

  public String getCodeChallenge() {
    return codeChallenge;
  }

  public void setCodeChallenge(String v) {
    this.codeChallenge = v;
  }

  public String getUserId() {
    return userId;
  }

  public void setUserId(String v) {
    this.userId = v;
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

  public String getKcUserSessionId() {
    return kcUserSessionId;
  }

  public void setKcUserSessionId(String v) {
    this.kcUserSessionId = v;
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

  @Column(name = "FLOW", length = 16)
  private String flow;

  public String getFlow() {
    return flow;
  }

  public void setFlow(String x) {
    this.flow = x;
  }
}
