package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_ORG. Organization shadow: public ID and timestamps, which Phase Two organizations do not have (NS-08). */
@Getter
@Setter
@Entity
@Table(name = "WOS_ORG")
public class WosOrgEntity {
  @Id
  @Column(name = "ORG_ID", length = 36)
  @Access(AccessType.PROPERTY)
  protected String orgId;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "PUBLIC_ID", length = 64)
  protected String publicId;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;

  /** Domain policy: require MFA for non-SSO users of included domains (null: not set, off). */
  @Column(name = "DOMAIN_POLICY_MFA")
  protected Boolean domainPolicyMfa;

  /** Domain policy: add users of included domains as members at sign-in (null: off, D-57). */
  @Column(name = "DOMAIN_POLICY_AUTO_MEMBERSHIP")
  protected Boolean domainPolicyAutoMembership;

  /** Domain policy: comma-separated method slugs (null: every method of the environment). */
  @Column(name = "DOMAIN_POLICY_METHODS", length = 512)
  protected String domainPolicyMethods;

  /** Organization policy: members on a verified domain must sign in through the connection. */
  @Column(name = "DOMAIN_SSO_REQUIRED")
  protected Boolean domainSsoRequired;

  /** Organization policy: guest members must sign in through the connection. */
  @Column(name = "GUEST_SSO_REQUIRED")
  protected Boolean guestSsoRequired;

  /** Organization policy: non-SSO members must be enrolled in MFA. */
  @Column(name = "MFA_REQUIRED")
  protected Boolean mfaRequired;

  /** JIT-provision users of the connection (null: on). */
  @Column(name = "SSO_JIT")
  protected Boolean ssoJit;

  /** The organization's role priority, highest first (comma-separated slugs); null: the environment's. */
  @Column(name = "ROLE_PRIORITY", length = 4000)
  protected String rolePriority;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosOrgEntity e && orgId != null && orgId.equals(e.orgId));
  }

  @Override
  public int hashCode() {
    return orgId == null ? 0 : orgId.hashCode();
  }
}
