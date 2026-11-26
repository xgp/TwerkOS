package io.phasetwo.twerkos.store;

import jakarta.persistence.*;

/** table WOS_PORTAL_LINK. Admin Portal link (NS-12): single use, 5 minutes, bound to one organization. */
@Entity
@Table(name = "WOS_PORTAL_LINK")
public class WosPortalLinkEntity {
  @Id
  @Column(name = "TOKEN_HASH", length = 64)
  public String tokenHash;
  @Column(name = "REALM_ID", length = 36)
  public String realmId;
  @Column(name = "ORG_ID", length = 36)
  public String orgId;
  @Column(name = "INTENT", length = 32)
  public String intent;
  @Column(name = "RETURN_URL", length = 1024)
  public String returnUrl;
  @Column(name = "SUCCESS_URL", length = 1024)
  public String successUrl;
  @Column(name = "CREATED_AT")
  public Long createdAt;
  @Column(name = "EXPIRES_AT")
  public Long expiresAt;
  @Column(name = "USED_AT")
  public Long usedAt;
}
