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
