package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_AUTH_REQUEST. */
@Getter
@Setter
@Entity
@Table(name = "WOS_AUTH_REQUEST")
public class WosAuthRequestEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "CLIENT_ID", length = 64)
  protected String clientId;

  @Column(name = "REDIRECT_URI", length = 2048)
  protected String redirectUri;

  @Column(name = "STATE", length = 4000)
  protected String state;

  @Column(name = "CODE_CHALLENGE", length = 128)
  protected String codeChallenge;

  @Column(name = "ORGANIZATION_ID", length = 36)
  protected String organizationId;

  @Column(name = "CONNECTION_ALIAS", length = 255)
  protected String connectionAlias;

  @Column(name = "PROVIDER", length = 64)
  protected String provider;

  @Column(name = "KC_VERIFIER", length = 128)
  protected String kcVerifier;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "STATUS", length = 16)
  protected String status;

  @Column(name = "USER_ID", length = 36)
  protected String userId;

  @Column(name = "KC_USER_SESSION_ID", length = 64)
  protected String kcUserSessionId;

  @Column(name = "AUTH_METHOD", length = 32)
  protected String authMethod;

  @Column(name = "IDP_ALIAS", length = 255)
  protected String idpAlias;

  @Column(name = "AUTH_TIME")
  protected Long authTime;

  @Column(name = "CSRF", length = 64)
  protected String csrf;

  @Column(name = "INVITATION_ID", length = 64)
  protected String invitationId;

  @Column(name = "FLOW", length = 16)
  protected String flow;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosAuthRequestEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
