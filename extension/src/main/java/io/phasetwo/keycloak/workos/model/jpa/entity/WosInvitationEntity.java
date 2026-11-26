package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_INVITATION. Invitation (NS-09). The token is stored as a hash for lookup and encrypted for display. */
@Getter
@Setter
@Entity
@Table(name = "WOS_INVITATION")
public class WosInvitationEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "EMAIL", length = 255)
  protected String email;

  @Column(name = "ORG_ID", length = 36)
  protected String orgId;

  @Column(name = "STATE", length = 16)
  protected String state;

  @Column(name = "TOKEN_HASH", length = 64)
  protected String tokenHash;

  @Column(name = "TOKEN_ENC", length = 512)
  protected String tokenEnc;

  @Column(name = "EXPIRES_AT")
  protected Long expiresAt;

  @Column(name = "INVITER_USER_ID", length = 36)
  protected String inviterUserId;

  @Column(name = "ROLE_SLUGS", length = 1000000)
  protected String roleSlugs;

  @Column(name = "ACCEPTED_USER_ID", length = 36)
  protected String acceptedUserId;

  @Column(name = "ACCEPTED_AT")
  protected Long acceptedAt;

  @Column(name = "REVOKED_AT")
  protected Long revokedAt;

  @Column(name = "P2_INVITATION_ID", length = 36)
  protected String p2InvitationId;

  @Column(name = "MEMBERSHIP_ID", length = 64)
  protected String membershipId;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosInvitationEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
