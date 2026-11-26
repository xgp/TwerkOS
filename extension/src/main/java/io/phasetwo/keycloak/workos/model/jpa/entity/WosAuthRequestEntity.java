package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_AUTH_REQUEST. */
@Entity
@Table(name = "WOS_AUTH_REQUEST")
public class WosAuthRequestEntity {
  @Id
  @Column(name = "ID", length = 64)
  private String id;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "CLIENT_ID", length = 64)
  private String clientId;

  @Column(name = "REDIRECT_URI", length = 2048)
  private String redirectUri;

  @Column(name = "STATE", length = 4000)
  private String state;

  @Column(name = "CODE_CHALLENGE", length = 128)
  private String codeChallenge;

  @Column(name = "ORGANIZATION_ID", length = 36)
  private String organizationId;

  @Column(name = "CONNECTION_ALIAS", length = 255)
  private String connectionAlias;

  @Column(name = "PROVIDER", length = 64)
  private String provider;

  @Column(name = "KC_VERIFIER", length = 128)
  private String kcVerifier;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  @Column(name = "EXPIRES_AT")
  private Long expiresAt;

  @Column(name = "STATUS", length = 16)
  private String status;

  @Column(name = "USER_ID", length = 36)
  private String userId;

  @Column(name = "KC_USER_SESSION_ID", length = 64)
  private String kcUserSessionId;

  @Column(name = "AUTH_METHOD", length = 32)
  private String authMethod;

  @Column(name = "IDP_ALIAS", length = 255)
  private String idpAlias;

  @Column(name = "AUTH_TIME")
  private Long authTime;

  @Column(name = "CSRF", length = 64)
  private String csrf;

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

  public String getState() {
    return state;
  }

  public void setState(String v) {
    this.state = v;
  }

  public String getCodeChallenge() {
    return codeChallenge;
  }

  public void setCodeChallenge(String v) {
    this.codeChallenge = v;
  }

  public String getOrganizationId() {
    return organizationId;
  }

  public void setOrganizationId(String v) {
    this.organizationId = v;
  }

  public String getConnectionAlias() {
    return connectionAlias;
  }

  public void setConnectionAlias(String v) {
    this.connectionAlias = v;
  }

  public String getProvider() {
    return provider;
  }

  public void setProvider(String v) {
    this.provider = v;
  }

  public String getKcVerifier() {
    return kcVerifier;
  }

  public void setKcVerifier(String v) {
    this.kcVerifier = v;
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

  public String getStatus() {
    return status;
  }

  public void setStatus(String v) {
    this.status = v;
  }

  public String getUserId() {
    return userId;
  }

  public void setUserId(String v) {
    this.userId = v;
  }

  public String getKcUserSessionId() {
    return kcUserSessionId;
  }

  public void setKcUserSessionId(String v) {
    this.kcUserSessionId = v;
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

  public String getCsrf() {
    return csrf;
  }

  public void setCsrf(String v) {
    this.csrf = v;
  }

  @Column(name = "INVITATION_ID", length = 64)
  private String invitationId;

  public String getInvitationId() {
    return invitationId;
  }

  public void setInvitationId(String x) {
    this.invitationId = x;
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
