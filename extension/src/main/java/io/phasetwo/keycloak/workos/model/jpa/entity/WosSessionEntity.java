package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_SESSION. */
@Getter
@Setter
@Entity
@Table(name = "WOS_SESSION")
public class WosSessionEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "USER_ID", length = 36)
  protected String userId;

  @Column(name = "CLIENT_ID", length = 64)
  protected String clientId;

  @Column(name = "KC_USER_SESSION_ID", length = 64)
  protected String kcUserSessionId;

  @Column(name = "ORGANIZATION_ID", length = 36)
  protected String organizationId;

  @Column(name = "AUTH_METHOD", length = 32)
  protected String authMethod;

  @Column(name = "IDP_ALIAS", length = 255)
  protected String idpAlias;

  @Column(name = "AUTH_TIME")
  protected Long authTime;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "STATUS", length = 16)
  protected String status;

  @Column(name = "IP_ADDRESS", length = 64)
  protected String ipAddress;

  @Column(name = "USER_AGENT", length = 512)
  protected String userAgent;

  /** When the session was last refreshed (null: never), for the inactivity timeout. */
  @Column(name = "LAST_REFRESHED_AT")
  protected Long lastRefreshedAt;

  /** Impersonation (P2): JSON {@code {email, reason}} of the team member, or null. */
  @Column(name = "IMPERSONATOR", length = 1024)
  protected String impersonator;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosSessionEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
