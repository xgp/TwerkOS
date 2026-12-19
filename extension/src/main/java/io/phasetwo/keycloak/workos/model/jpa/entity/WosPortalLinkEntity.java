package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_PORTAL_LINK. Admin Portal link (NS-12): single use, 5 minutes, bound to one organization. */
@Getter
@Setter
@Entity
@Table(name = "WOS_PORTAL_LINK")
public class WosPortalLinkEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  @Access(AccessType.PROPERTY)
  protected String tokenHash;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "ORG_ID", length = 36)
  protected String orgId;

  @Column(name = "INTENT", length = 32)
  protected String intent;

  @Column(name = "RETURN_URL", length = 1024)
  protected String returnUrl;

  @Column(name = "SUCCESS_URL", length = 1024)
  protected String successUrl;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "USED_AT")
  protected Long usedAt;

  /** null for a one-time portal link; "setup" for an Admin Portal setup link (30 days, reusable). */
  @Column(name = "KIND", length = 16)
  protected String kind;

  /** Setup links: comma-separated intents (sso, dsync, domain_verification). */
  @Column(name = "INTENTS", length = 255)
  protected String intents;

  /** Setup links: the token, encrypted, so that the IT contact email can carry it. */
  @Column(name = "TOKEN_ENC", length = 1024)
  protected String tokenEnc;

  @Column(name = "REVOKED_AT")
  protected Long revokedAt;

  /** The idp-wizard provider picked in the dashboard (e.g. {@code okta}); the wizard opens at it. */
  @Column(name = "PROVIDER", length = 64)
  protected String provider;

  /** {@code saml} or {@code oidc}, with {@link #provider}. */
  @Column(name = "PROTOCOL", length = 16)
  protected String protocol;

  @Override
  public boolean equals(Object o) {
    return this == o
        || (o instanceof WosPortalLinkEntity e
            && tokenHash != null
            && tokenHash.equals(e.tokenHash));
  }

  @Override
  public int hashCode() {
    return tokenHash == null ? 0 : tokenHash.hashCode();
  }
}
