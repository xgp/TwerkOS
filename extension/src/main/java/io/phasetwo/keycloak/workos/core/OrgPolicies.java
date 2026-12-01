package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgDomainEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.DomainModel;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.persistence.LockModeType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.UserModel;

/**
 * An organization's domain policy, organization policy and just-in-time provisioning (admin UI
 * implementation spec §5.3). They are stored in {@code WOS_ORG} and {@code WOS_ORG_DOMAIN}, never in
 * Phase Two organization attributes, which the organization's own admin can rewrite.
 *
 * <p>They replace D-14's fixed rule. With nothing set they behave as D-14 did: SSO users of a
 * verified domain are provisioned, guests are refused, and no other sign-in creates a membership
 * (automatic membership is off by default here, D-57). The SSO requirement starts from the legacy
 * attribute {@code workos.require_sso}, read once ({@link #initFromLegacy}).
 */
@JBossLog
public final class OrgPolicies {
  /** The WorkOS method slugs a domain policy can allow. */
  public static final List<String> METHODS =
      List.of(
          "sso",
          "email-password",
          "magic-auth",
          "passkey",
          "google-oauth",
          "microsoft-oauth",
          "github-oauth",
          "apple-oauth",
          "gitlab-oauth",
          "linkedin-oauth");

  /** Keycloak IdP alias (or provider ID) of each social method. */
  public static final Map<String, String> SOCIAL =
      Map.of(
          "google-oauth", "google",
          "microsoft-oauth", "microsoft",
          "github-oauth", "github",
          "apple-oauth", "apple",
          "gitlab-oauth", "gitlab",
          "linkedin-oauth", "linkedin");

  private final Ctx ctx;
  private final Directory dir;

  public OrgPolicies(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
  }

  public record DomainPolicy(
      List<String> includedDomains,
      boolean mfaRequired,
      boolean autoMembership,
      List<String> allowedMethods) {}

  public record OrgPolicy(
      boolean domainSsoRequired, boolean guestSsoRequired, boolean mfaRequired) {}

  /**
   * Fills the SSO requirement of a shadow row that has none from the legacy organization attribute
   * {@code workos.require_sso} (D-14). Called when the row is made, and by the start-up back-fill for
   * rows made before the columns existed; afterwards the attribute is ignored.
   *
   * @return true when the row changed
   */
  public static boolean initFromLegacy(WosOrgEntity w, OrganizationModel o) {
    if (w.getDomainSsoRequired() != null && w.getGuestSsoRequired() != null) return false;
    boolean legacy = "true".equalsIgnoreCase(o.getFirstAttribute(Directory.REQUIRE_SSO_ATTR));
    if (w.getDomainSsoRequired() == null) w.setDomainSsoRequired(legacy);
    if (w.getGuestSsoRequired() == null) w.setGuestSsoRequired(legacy);
    return true;
  }

  /**
   * The start-up back-fill: organizations of this environment whose shadow row predates the policy
   * columns get their SSO requirement from {@code workos.require_sso}, once.
   *
   * @return how many rows were filled
   */
  public int backfill() {
    int n = 0;
    for (WosOrgEntity w :
        ctx.em
            .createQuery(
                "select w from WosOrgEntity w where w.realmId = :r and (w.domainSsoRequired is null or w.guestSsoRequired is null)",
                WosOrgEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList()) {
      OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, w.getOrgId());
      if (o != null && initFromLegacy(w, o)) n++;
    }
    return n;
  }

  // ------------------------------------------------------------------ reading

  public OrgPolicy orgPolicy(OrganizationModel o) {
    WosOrgEntity w = dir.shadow(o);
    return new OrgPolicy(
        Boolean.TRUE.equals(w.getDomainSsoRequired()),
        Boolean.TRUE.equals(w.getGuestSsoRequired()),
        Boolean.TRUE.equals(w.getMfaRequired()));
  }

  public boolean ssoJit(OrganizationModel o) {
    return !Boolean.FALSE.equals(dir.shadow(o).getSsoJit());
  }

  private List<WosOrgDomainEntity> domainRows(OrganizationModel o) {
    List<WosOrgDomainEntity> out = new ArrayList<>();
    for (String d : new TreeSet<>(o.getDomains())) out.add(dir.domainRow(o, d));
    return out;
  }

  private static boolean verified(OrganizationModel o, String domain) {
    DomainModel dm = o.getDomain(domain);
    return dm != null && dm.isVerified();
  }

  /** Verified domains of the organization that the domain policy covers. */
  public List<String> includedDomains(OrganizationModel o) {
    List<String> out = new ArrayList<>();
    for (WosOrgDomainEntity e : domainRows(o))
      if (verified(o, e.getDomain()) && !Boolean.FALSE.equals(e.getInDomainPolicy()))
        out.add(e.getDomain());
    return out;
  }

  public DomainPolicy domainPolicy(OrganizationModel o) {
    WosOrgEntity w = dir.shadow(o);
    List<String> methods =
        w.getDomainPolicyMethods() == null
            ? defaultMethods(o)
            : Arrays.stream(w.getDomainPolicyMethods().split(","))
                .filter(s -> !s.isBlank())
                .toList();
    return new DomainPolicy(
        includedDomains(o),
        Boolean.TRUE.equals(w.getDomainPolicyMfa()),
        Boolean.TRUE.equals(w.getDomainPolicyAutoMembership()),
        methods);
  }

  /**
   * The methods users of this environment can sign in with, as WorkOS slugs: SSO, the first-factor
   * methods of the hosted sign-in and the enabled social providers. Step 6 narrows the first-factor
   * methods to those switched on in the environment's flow.
   */
  public List<String> environmentMethods() {
    Set<String> out =
        new LinkedHashSet<>(List.of("sso", "email-password", "magic-auth", "passkey"));
    for (Map.Entry<String, String> s : SOCIAL.entrySet()) {
      IdentityProviderModel idp = ctx.session.identityProviders().getByAlias(s.getValue());
      if (idp != null && idp.isEnabled()) out.add(s.getKey());
    }
    return METHODS.stream().filter(out::contains).toList();
  }

  /** Allowed methods when none are set: every method of the environment, SSO only with a connection. */
  private List<String> defaultMethods(OrganizationModel o) {
    boolean sso = dir.enterpriseConnections(o).findAny().isPresent();
    return environmentMethods().stream().filter(m -> sso || !"sso".equals(m)).toList();
  }

  /** The organization's policies and JIT setting, as the dashboard shows them. */
  public Map<String, Object> json(OrganizationModel o) {
    DomainPolicy dp = domainPolicy(o);
    OrgPolicy op = orgPolicy(o);
    return Json.obj()
        .with(
            "domain_policy",
            Json.obj()
                .with("included_domains", dp.includedDomains())
                .with("mfa_required", dp.mfaRequired())
                .with("auto_membership", dp.autoMembership())
                .with("allowed_methods", dp.allowedMethods()))
        .with(
            "organization_policy",
            Json.obj()
                .with("domain_sso_required", op.domainSsoRequired())
                .with("guest_sso_required", op.guestSsoRequired())
                .with("mfa_required", op.mfaRequired()))
        .with("jit", Json.obj().with("sso_jit", ssoJit(o)));
  }

  // ------------------------------------------------------------------ writing

  /**
   * Sets the domain policy. Every included domain must be a verified domain of the organization, and
   * no other organization of the environment may include it (409 {@code domain_policy_conflict}),
   * checked under a lock on the domain rows so two concurrent saves cannot both win.
   */
  public void setDomainPolicy(
      OrganizationModel o,
      List<String> included,
      boolean mfa,
      boolean autoMembership,
      List<String> methods) {
    Set<String> want = new LinkedHashSet<>();
    for (String d : included) want.add(d.trim().toLowerCase());
    for (String d : want)
      if (!o.getDomains().contains(d) || !verified(o, d))
        throw WorkOSException.validation(
            "included_domains",
            "The domain " + d + " is not a verified domain of this organization");
    List<String> allowed = new ArrayList<>();
    for (String m : methods) {
      if (!METHODS.contains(m))
        throw WorkOSException.validation("allowed_methods", "Unknown authentication method " + m);
      if (!allowed.contains(m)) allowed.add(m);
    }
    if (allowed.isEmpty())
      throw WorkOSException.validation(
          "allowed_methods", "Allow at least one authentication method");
    if (allowed.contains("sso") && dir.enterpriseConnections(o).findAny().isEmpty())
      throw WorkOSException.validation(
          "allowed_methods", "Single Sign-On needs an active connection for this organization");
    for (String d : want) requireNotInOtherPolicy(o, d);
    for (WosOrgDomainEntity e : domainRows(o)) e.setInDomainPolicy(want.contains(e.getDomain()));
    WosOrgEntity w = dir.shadow(o);
    w.setDomainPolicyMfa(mfa);
    w.setDomainPolicyAutoMembership(autoMembership);
    w.setDomainPolicyMethods(
        new LinkedHashSet<>(allowed).equals(new LinkedHashSet<>(defaultMethods(o)))
            ? null
            : String.join(",", allowed));
    w.setUpdatedAt(ctx.now());
    ctx.em.flush();
  }

  private void requireNotInOtherPolicy(OrganizationModel self, String domain) {
    List<WosOrgDomainEntity> rows =
        ctx.em
            .createQuery(
                "select d from WosOrgDomainEntity d where d.realmId = :r and d.domain = :d and d.orgId <> :o",
                WosOrgDomainEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("d", domain)
            .setParameter("o", self.getId())
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getResultList();
    for (WosOrgDomainEntity e : rows) {
      if (Boolean.FALSE.equals(e.getInDomainPolicy())) continue;
      OrganizationModel other = dir.orgs().getOrganizationById(ctx.realm, e.getOrgId());
      if (other != null && verified(other, domain))
        throw WorkOSException.coded(
            409,
            "domain_policy_conflict",
            "The domain "
                + domain
                + " is already in the domain policy of the organization "
                + dir.orgName(other)
                + ".");
    }
  }

  public void setOrgPolicy(OrganizationModel o, OrgPolicy p) {
    WosOrgEntity w = dir.shadow(o);
    w.setDomainSsoRequired(p.domainSsoRequired());
    w.setGuestSsoRequired(p.guestSsoRequired());
    w.setMfaRequired(p.mfaRequired());
    w.setUpdatedAt(ctx.now());
  }

  public void setSsoJit(OrganizationModel o, boolean on) {
    WosOrgEntity w = dir.shadow(o);
    w.setSsoJit(on);
    w.setUpdatedAt(ctx.now());
  }

  // ------------------------------------------------------------------ runtime

  static String domainOf(String email) {
    return email != null && email.contains("@")
        ? email.substring(email.indexOf('@') + 1).toLowerCase()
        : null;
  }

  /** Whether the email's domain is a verified domain of the organization (a domain member, not a guest). */
  public boolean isDomainMember(OrganizationModel o, String email) {
    String d = domainOf(email);
    return d != null && o.getDomains().contains(d) && verified(o, d);
  }

  /**
   * Whether a user with this email must enter the organization through its connection: the
   * organization policy's {@code domain_sso_required} for domain members, {@code guest_sso_required}
   * for everyone else, and only while the organization has a connection.
   */
  public boolean requiresSso(OrganizationModel o, String email) {
    if (dir.enterpriseConnections(o).findAny().isEmpty()) return false;
    OrgPolicy p = orgPolicy(o);
    return isDomainMember(o, email) ? p.domainSsoRequired() : p.guestSsoRequired();
  }

  /**
   * Whether sign-in for the organization starts at its connection when nobody is known yet (an
   * authorization request naming the organization): when domain members must use SSO.
   */
  public boolean requiresSsoForDomainMembers(OrganizationModel o) {
    return dir.enterpriseConnections(o).findAny().isPresent() && orgPolicy(o).domainSsoRequired();
  }

  /**
   * Automatic membership (domain policy): a user whose verified email is on a domain an organization's
   * policy includes, with automatic membership on, becomes an active member with the default role.
   * Users with a pending invitation there join by accepting it instead.
   *
   * @return the organizations joined
   */
  public List<OrganizationModel> autoJoin(UserModel u) {
    String domain = domainOf(u.getEmail());
    if (domain == null || !u.isEmailVerified() || Directory.isInternal(u)) return List.of();
    List<OrganizationModel> joined = new ArrayList<>();
    List<String> orgIds =
        ctx.em
            .createQuery(
                "select d.orgId from WosOrgDomainEntity d, WosOrgEntity w where d.realmId = :r and d.domain = :d and w.orgId = d.orgId and w.domainPolicyAutoMembership = true and (d.inDomainPolicy is null or d.inDomainPolicy = true)",
                String.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("d", domain)
            .getResultList();
    Invitations invitations = new Invitations(ctx);
    for (String id : orgIds) {
      OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, id);
      if (o == null || !verified(o, domain) || o.hasMembership(u)) continue;
      if (invitations.pendingFor(o, u.getEmail()) != null) continue;
      new Members(ctx).add(o, u, List.of(new Roles(ctx).defaultRole()), null);
      log.debugf("Automatic membership: %s joined %s", u.getId(), o.getId());
      joined.add(o);
    }
    return joined;
  }
}
