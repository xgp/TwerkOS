package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthRequestEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.service.model.OrganizationModel;
import java.util.List;
import org.keycloak.models.UserModel;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;
import org.keycloak.sessions.AuthenticationSessionModel;

/**
 * What the sign-in authenticators ask about an environment's settings (implementation spec §4.3,
 * §4.4, §4.6): whether sign-up is open, which methods a domain policy allows, and whether MFA is
 * required. The authenticators hold no state of their own.
 */
public final class SignInPolicies {
  private final Ctx ctx;

  public SignInPolicies(Ctx ctx) {
    this.ctx = ctx;
  }

  public boolean signupEnabled() {
    return !"false".equalsIgnoreCase(ctx.realm.getAttribute(WorkOS.CONFIG_SIGNUP_ENABLED));
  }

  /** off, optional or required (default off). */
  public String mfaMode() {
    String m = ctx.realm.getAttribute(WorkOS.CONFIG_MFA_MODE);
    return m == null || m.isBlank() ? "off" : m;
  }

  /**
   * The hosted bridge's authorization request behind this Keycloak sign-in: the bridge sends
   * Keycloak its request ID as {@code state}. Null for a sign-in the bridge did not start.
   */
  public WosAuthRequestEntity bridgeRequest(AuthenticationSessionModel as) {
    String state = as == null ? null : as.getClientNote(OIDCLoginProtocol.STATE_PARAM);
    if (state == null) return null;
    WosAuthRequestEntity r = ctx.em.find(WosAuthRequestEntity.class, state);
    return r != null && ctx.realm.getId().equals(r.getRealmId()) ? r : null;
  }

  /** The pending invitation this sign-in is accepting, or null. */
  public WosInvitationEntity pendingInvitation(AuthenticationSessionModel as) {
    WosAuthRequestEntity r = bridgeRequest(as);
    if (r == null || r.getInvitationId() == null) return null;
    Invitations inv = new Invitations(ctx);
    WosInvitationEntity i = inv.find(r.getInvitationId());
    return i != null && "pending".equals(inv.state(i)) ? i : null;
  }

  /**
   * The organization whose domain policy covers this email (one per domain, D-57), or null.
   */
  public OrganizationModel policyOrganization(String email) {
    String domain = OrgPolicies.domainOf(email);
    if (domain == null) return null;
    Directory dir = new Directory(ctx);
    OrgPolicies policies = new OrgPolicies(ctx);
    return dir.orgs()
        .getOrganizationsStreamForDomain(ctx.realm, domain, true)
        .filter(o -> policies.includedDomains(o).contains(domain))
        .findFirst()
        .orElse(null);
  }

  /** The methods the domain policy allows this email, or null when no policy covers it. */
  public List<String> allowedMethods(String email) {
    OrganizationModel o = policyOrganization(email);
    return o == null ? null : new OrgPolicies(ctx).domainPolicy(o).allowedMethods();
  }

  /**
   * Whether this (non-SSO) sign-in must use MFA: the environment's Required mode, the domain
   * policy of the user's email, or the organization policy of the organization signed in to.
   */
  public boolean mfaRequired(UserModel user, AuthenticationSessionModel as) {
    if ("required".equals(mfaMode())) return true;
    OrgPolicies policies = new OrgPolicies(ctx);
    OrganizationModel byDomain = policyOrganization(user.getEmail());
    if (byDomain != null && policies.domainPolicy(byDomain).mfaRequired()) return true;
    WosAuthRequestEntity r = bridgeRequest(as);
    if (r != null && r.getOrganizationId() != null) {
      OrganizationModel o =
          new Directory(ctx).orgs().getOrganizationById(ctx.realm, r.getOrganizationId());
      if (o != null && policies.orgPolicy(o).mfaRequired()) return true;
    }
    return false;
  }
}
