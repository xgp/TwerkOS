package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_INVITATION. Invitation (NS-09). The token is stored as a hash for lookup and encrypted for display. */
@Entity
@Table(name = "WOS_INVITATION")
public class WosInvitationEntity {
  @Id
  @Column(name = "ID", length = 64)
  public String id;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "EMAIL", length = 255)
  public String email;

  @Column(name = "ORG_ID", length = 36)
  public String orgId;

  @Column(name = "STATE", length = 16)
  public String state;

  @Column(name = "TOKEN_HASH", length = 64)
  public String tokenHash;

  @Column(name = "TOKEN_ENC", length = 512)
  public String tokenEnc;

  @Column(name = "EXPIRES_AT")
  public Long expiresAt;

  @Column(name = "INVITER_USER_ID", length = 36)
  public String inviterUserId;

  @Column(name = "ROLE_SLUGS", length = 1000000)
  public String roleSlugs;

  @Column(name = "ACCEPTED_USER_ID", length = 36)
  public String acceptedUserId;

  @Column(name = "ACCEPTED_AT")
  public Long acceptedAt;

  @Column(name = "REVOKED_AT")
  public Long revokedAt;

  @Column(name = "P2_INVITATION_ID", length = 36)
  public String p2InvitationId;

  @Column(name = "MEMBERSHIP_ID", length = 64)
  public String membershipId;

  @Column(name = "CREATED_AT")
  public Long createdAt;

  @Column(name = "UPDATED_AT")
  public Long updatedAt;
}
