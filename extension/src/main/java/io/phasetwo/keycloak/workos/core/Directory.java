package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosIdMapEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgDomainEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.DomainModel;
import io.phasetwo.service.model.OrganizationMemberModel;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.IdentityProviderQuery;
import org.keycloak.models.UserModel;

/**
 * Maps Keycloak users, Phase Two organizations, memberships and identity providers to WorkOS
 * objects and public IDs.
 *
 * <p>ID convention (shared with p2-inc/workos-keycloak-migrator): {@code workos.id} on users and
 * organizations, {@code workos.org_membership_id} on memberships, metadata under
 * {@code workos.metadata.<key>}. Entities without one get a generated ID in WorkOS's format. Memberships
 * and connections are also indexed in WOS_ID_MAP so they can be looked up by public ID; organizations
 * have a shadow row in WOS_ORG that carries the ID and the timestamps Phase Two does not keep.
 */
@JBossLog
public final class Directory {
  public static final String ID_ATTR = "workos.id";
  public static final String MEMBERSHIP_ID_ATTR = "workos.org_membership_id";
  public static final String EXTERNAL_ID_ATTR = "workos.external_id";
  public static final String METADATA_PREFIX = "workos.metadata.";
  public static final String CREATED_AT_ATTR = "workos.created_at";
  public static final String UPDATED_AT_ATTR = "workos.updated_at";
  public static final String LAST_SIGN_IN_ATTR = "workos.last_sign_in_at";
  public static final String NAME_ATTR = "workos.name";
  public static final String REQUIRE_SSO_ATTR = "workos.require_sso";
  public static final String CONNECTION_TYPE_KEY = "workos.connection_type";
  public static final String ORG_OWNER_CONFIG_KEY = "home.idp.discovery.org";

  /**
   * A SAML connection's IdP-initiated sign-in switch (D-135): {@code "false"} refuses unsolicited
   * responses; unset or anything else accepts them, as WorkOS does by default.
   */
  public static final String IDP_INITIATED_KEY = "workos.idp_initiated_sso";

  /** Membership status (NS-11): a Phase Two member attribute; absent means active. */
  public static final String STATUS_ATTR = "workos.status";

  /**
   * Directory Sync (plan §5.3.3): {@code true} on a membership a directory provisioned; WorkOS's
   * {@code directory_managed}. Absent means false.
   */
  public static final String DIRECTORY_MANAGED_ATTR = "workos.directory_managed";

  /** The {@code directory_…} id of the directory that manages the membership. */
  public static final String DIRECTORY_ID_ATTR = "workos.directory_id";

  /**
   * Directory Sync (D-112): {@code true} on a membership whose directory adopted a user it did not
   * create (an existing member, or a user on one of the organization's verified domains). That
   * directory's writes reach the directory user only, never the Keycloak user's profile.
   */
  public static final String DIRECTORY_ADOPTED_ATTR = "workos.directory_adopted";

  /**
   * Directory Sync (D-128): {@code true} on a membership a directory made for a user whose email is
   * not on one of the organization's verified domains, until the user accepts the directory's
   * invitation. Such a membership is {@code pending} ({@link #STATUS_ATTR}) while the directory user
   * is active, and becomes pending again, with a new invitation, when the IdP reactivates it.
   */
  public static final String DIRECTORY_INVITED_ATTR = "workos.directory_invited";

  /**
   * Directory Sync (D-129): the {@link #STATUS_ATTR} of a pending membership the IdP deprovisioned,
   * which WorkOS deletes. For WorkOS it is gone (the API, lists, events and sign-in do not see it,
   * {@link #isMember} is false); the Phase Two membership stays only so that Phase Two's SCIM
   * server, which serves the organization's members, still serves the directory user to the IdP.
   * Provisioned again, it is a new membership with a new ID.
   */
  public static final String REMOVED = "removed";

  /**
   * Directory Sync (D-112): user attribute, the organization whose directory created the Keycloak
   * user. Its directories own the user's profile, also after the directory is made again.
   */
  public static final String DIRECTORY_ORG_ATTR = "workos.directory_org";

  /** The technical user Phase Two needs as "creator" of organizations made through this API. Never listed. */
  public static final String INTERNAL_USER = "workos-api-internal";

  public static final String P2_ADMIN_PREFIX = "org-admin-";

  private final Ctx ctx;

  public Directory(Ctx ctx) {
    this.ctx = ctx;
  }

  public OrganizationProvider orgs() {
    return ctx.session.getProvider(OrganizationProvider.class);
  }

  // ---------- users ----------

  /** Phase Two's synthetic organization admins and this extension's technical user are not WorkOS users. */
  public static boolean isInternal(UserModel u) {
    String n = u.getUsername();
    return u.getServiceAccountClientLink() != null
        || n == null
        || n.startsWith(P2_ADMIN_PREFIX)
        || n.equals(INTERNAL_USER);
  }

  public UserModel internalUser() {
    UserModel u = ctx.session.users().getUserByUsername(ctx.realm, INTERNAL_USER);
    if (u == null) {
      u = ctx.session.users().addUser(ctx.realm, INTERNAL_USER);
      u.setEnabled(false);
    }
    return u;
  }

  public String userId(UserModel u) {
    String id = u.getFirstAttribute(ID_ATTR);
    if (id == null) {
      id = Ids.id("user");
      u.setSingleAttribute(ID_ATTR, id);
    }
    return id;
  }

  public UserModel userByPublicId(String id) {
    if (id == null) return null;
    return ctx.session
        .users()
        .searchForUserByUserAttributeStream(ctx.realm, ID_ATTR, id)
        .filter(u -> !isInternal(u))
        .findFirst()
        .orElse(null);
  }

  public UserModel userByExternalId(String externalId) {
    if (externalId == null) return null;
    return ctx.session
        .users()
        .searchForUserByUserAttributeStream(ctx.realm, EXTERNAL_ID_ATTR, externalId)
        .filter(u -> !isInternal(u))
        .findFirst()
        .orElse(null);
  }

  public UserModel requireUser(String id) {
    UserModel u = userByPublicId(id);
    if (u == null) throw WorkOSException.notFound("User", id);
    return u;
  }

  public UserModel userByEmail(String email) {
    if (email == null) return null;
    UserModel u = ctx.session.users().getUserByEmail(ctx.realm, email.trim().toLowerCase());
    return u == null || isInternal(u) ? null : u;
  }

  public Map<String, Object> userJson(UserModel u) {
    Long created = u.getCreatedTimestamp();
    String updated = u.getFirstAttribute(UPDATED_AT_ATTR);
    return Json.obj()
        .with("object", "user")
        .with("id", userId(u))
        .with("email", u.getEmail())
        .with("email_verified", u.isEmailVerified())
        .with("first_name", u.getFirstName())
        .with("last_name", u.getLastName())
        // `name` is its own field in WorkOS, not first + last (null beside both names)
        .with("name", u.getFirstAttribute(NAME_ATTR))
        .with("profile_picture_url", u.getFirstAttribute("picture"))
        .with("metadata", metadata(u.getAttributes()))
        .with("last_sign_in_at", u.getFirstAttribute(LAST_SIGN_IN_ATTR))
        .with("locale", u.getFirstAttribute("locale"))
        .with("created_at", Json.iso(created))
        .with("updated_at", updated != null ? updated : Json.iso(created))
        .with("external_id", u.getFirstAttribute(EXTERNAL_ID_ATTR));
  }

  public void touchUser(UserModel u) {
    u.setSingleAttribute(UPDATED_AT_ATTR, io.phasetwo.keycloak.workos.util.Json.now());
  }

  static Map<String, Object> metadata(Map<String, List<String>> attrs) {
    Map<String, Object> m = new LinkedHashMap<>();
    attrs.forEach(
        (k, v) -> {
          if (k.startsWith(METADATA_PREFIX) && !v.isEmpty())
            m.put(k.substring(METADATA_PREFIX.length()), v.get(0));
        });
    return m;
  }

  /** Validates a metadata object as WorkOS does: one level, string values, at most 600 characters each. */
  public static Map<String, String> metadataIn(Object o, boolean forUser) {
    if (o == null) return null;
    Map<String, String> out = new LinkedHashMap<>();
    boolean ok = o instanceof Map<?, ?>;
    if (ok)
      for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
        if (e.getValue() == null) out.put(String.valueOf(e.getKey()), null);
        else if (e.getValue() instanceof String s) {
          if (s.length() > 600)
            throw WorkOSException.invalidParameters(
                "metadata_required",
                "metadata must have no values exceeding 600 characters in length.");
          out.put(String.valueOf(e.getKey()), s);
        } else ok = false;
      }
    if (!ok)
      throw WorkOSException.validation(
          "metadata", "metadata must be a single-level object with string values");
    return out;
  }

  // ---------- organizations ----------

  /** The organization's shadow row, created on first sight (organizations made in Phase Two have none yet). */
  public WosOrgEntity shadow(OrganizationModel o) {
    WosOrgEntity w = ctx.em.find(WosOrgEntity.class, o.getId());
    if (w == null) {
      w = new WosOrgEntity();
      w.setOrgId(o.getId());
      w.setRealmId(ctx.realm.getId());
      String id = o.getFirstAttribute(ID_ATTR);
      if (id == null) {
        id = Ids.id("org");
        o.setSingleAttribute(ID_ATTR, id);
      }
      w.setPublicId(id);
      long t = ctx.now();
      String c = o.getFirstAttribute(CREATED_AT_ATTR);
      if (c != null)
        try {
          t = Instant.parse(c).toEpochMilli();
        } catch (Exception ignored) {
        }
      w.setCreatedAt(t);
      w.setUpdatedAt(t);
      OrgPolicies.initFromLegacy(w, o);
      ctx.em.persist(w);
      ctx.em.flush();
    }
    return w;
  }

  /** Gives every organization of the environment a shadow row; cheap when none is missing. */
  public void syncOrgShadows() {
    List<String> missing =
        ctx.em
            .createQuery(
                "select o.id from ExtOrganizationEntity o where o.realmId = :r and not exists (select 1 from WosOrgEntity w where w.orgId = o.id)",
                String.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList();
    for (String id : missing) {
      OrganizationModel o = orgs().getOrganizationById(ctx.realm, id);
      if (o != null) shadow(o);
    }
  }

  public String orgId(OrganizationModel o) {
    return shadow(o).getPublicId();
  }

  public OrganizationModel orgByPublicId(String id) {
    if (id == null) return null;
    String internal =
        ctx.em
            .createQuery(
                "select w.orgId from WosOrgEntity w where w.publicId = :p and w.realmId = :r",
                String.class)
            .setParameter("p", id)
            .setParameter("r", ctx.realm.getId())
            .getResultStream()
            .findFirst()
            .orElse(null);
    if (internal != null) return orgs().getOrganizationById(ctx.realm, internal);
    // not seen before: an organization that carries the ID as an attribute (migrated, or made in
    // Phase Two)
    OrganizationModel o =
        orgs()
            .searchForOrganizationStream(
                ctx.realm, Map.of(ID_ATTR, id), 0, 2, Optional.empty(), true)
            .findFirst()
            .orElse(null);
    if (o != null) shadow(o);
    return o;
  }

  public OrganizationModel orgByExternalId(String externalId) {
    if (externalId == null) return null;
    return orgs()
        .searchForOrganizationStream(
            ctx.realm, Map.of(EXTERNAL_ID_ATTR, externalId), 0, 2, Optional.empty(), true)
        .filter(o -> externalId.equals(o.getFirstAttribute(EXTERNAL_ID_ATTR)))
        .findFirst()
        .orElse(null);
  }

  public OrganizationModel requireOrg(String id) {
    OrganizationModel o = orgByPublicId(id);
    if (o == null) throw WorkOSException.notFound("Organization", id);
    return o;
  }

  public void touchOrg(OrganizationModel o) {
    shadow(o).setUpdatedAt(ctx.now());
  }

  public Map<String, Object> orgJson(OrganizationModel o) {
    WosOrgEntity w = shadow(o);
    List<Map<String, Object>> domains = new ArrayList<>();
    for (String d : new TreeSet<>(o.getDomains())) domains.add(domainJson(o, d));
    return Json.obj()
        .with("object", "organization")
        .with("id", w.getPublicId())
        .with("name", orgName(o))
        .with("allow_profiles_outside_organization", false)
        .with("created_at", Json.iso(w.getCreatedAt()))
        .with("updated_at", Json.iso(w.getUpdatedAt()))
        .with("domains", domains)
        .with("metadata", metadata(o.getAttributes()))
        .with("external_id", o.getFirstAttribute(EXTERNAL_ID_ATTR));
  }

  public String orgName(OrganizationModel o) {
    return o.getDisplayName() != null && !o.getDisplayName().isBlank()
        ? o.getDisplayName()
        : o.getName();
  }

  /** Whether this user must enter the organization through its connection (organization policy, OrgPolicies). */
  public boolean requiresSso(OrganizationModel o, UserModel u) {
    return new OrgPolicies(ctx).requiresSso(o, u == null ? null : u.getEmail());
  }

  public boolean requiresSso(OrganizationModel o, String email) {
    return new OrgPolicies(ctx).requiresSso(o, email);
  }

  /** Whether domain members must use the connection: decides where sign-in for the organization starts. */
  public boolean requiresSsoForDomainMembers(OrganizationModel o) {
    return new OrgPolicies(ctx).requiresSsoForDomainMembers(o);
  }

  // ---------- organization domains ----------

  /** The domain's row: public ID, strategy and timestamps. Made on first sight for domains set in Phase Two. */
  public WosOrgDomainEntity domainRow(OrganizationModel o, String domain) {
    WosOrgDomainEntity e =
        ctx.em
            .createQuery(
                "select d from WosOrgDomainEntity d where d.orgId = :o and d.domain = :d",
                WosOrgDomainEntity.class)
            .setParameter("o", o.getId())
            .setParameter("d", domain)
            .getResultStream()
            .findFirst()
            .orElse(null);
    if (e == null) {
      DomainModel dm = o.getDomain(domain);
      e = new WosOrgDomainEntity();
      e.setId(Ids.id("org_domain"));
      e.setRealmId(ctx.realm.getId());
      e.setOrgId(o.getId());
      e.setDomain(domain);
      e.setStrategy(dm != null && dm.isVerified() ? "manual" : null);
      e.setCreatedAt(ctx.now());
      e.setUpdatedAt(ctx.now());
      ctx.em.persist(e);
      ctx.em.flush();
    }
    return e;
  }

  /** The value Phase Two expects in the domain's DNS TXT record, so its own verify screen and this API agree. */
  public static String dnsValue(String domain, String orgInternalId) {
    return Ids.sha256(domain + " " + orgInternalId);
  }

  public Map<String, Object> domainJson(OrganizationModel o, String domain) {
    WosOrgDomainEntity e = domainRow(o, domain);
    DomainModel dm = o.getDomain(domain);
    boolean verified = dm != null && dm.isVerified();
    Json.Obj j =
        Json.obj()
            .with("object", "organization_domain")
            .with("id", e.getId())
            .with("organization_id", orgId(o))
            .with("domain", domain)
            .with("state", verified ? "verified" : "pending");
    if ("dns".equals(e.getStrategy()))
      j.with("verification_token", dnsValue(domain, o.getId()))
          .with("verification_strategy", "dns");
    else if (verified) j.with("verification_strategy", "manual");
    return j.with("created_at", Json.iso(e.getCreatedAt()))
        .with("updated_at", Json.iso(e.getUpdatedAt()));
  }

  /**
   * The single organization that has verified this domain, or null. When several have (possible only
   * out of band in Phase Two, NS-14), the conflict is logged and none is returned: routing picks neither.
   */
  public OrganizationModel orgForVerifiedDomain(String domain) {
    if (domain == null) return null;
    List<OrganizationModel> l =
        orgs()
            .getOrganizationsStreamForDomain(ctx.realm, domain.toLowerCase(), true)
            .limit(2)
            .toList();
    if (l.size() > 1) {
      log.warnf(
          "Domain %s is verified by more than one organization in %s (%s, %s); domain routing uses neither",
          domain, ctx.realm.getName(), l.get(0).getId(), l.get(1).getId());
      return null;
    }
    return l.isEmpty() ? null : l.get(0);
  }

  // ---------- memberships ----------

  /**
   * "active" or "inactive" for a member (NS-11); "pending" for a directory's member who has not yet
   * accepted its invitation (D-128). An invited user with no membership is pending through the
   * invitation instead (D-31).
   */
  public String status(OrganizationModel o, UserModel u) {
    OrganizationMemberModel m = o.getMembershipDetails(u);
    String s = m == null ? null : m.getFirstAttribute(STATUS_ATTR);
    return "inactive".equals(s) || "pending".equals(s) || REMOVED.equals(s) ? s : "active";
  }

  /** A membership deleted for WorkOS but kept for Phase Two's SCIM scope (D-129). */
  public boolean removed(OrganizationModel o, UserModel u) {
    return o != null && u != null && o.hasMembership(u) && REMOVED.equals(status(o, u));
  }

  /**
   * A removed membership made again (D-129): its old public ID forgotten, a new one given ({@code
   * id}, or a new one when null).
   */
  public void renewMembershipId(OrganizationModel o, UserModel u, String id) {
    OrganizationMemberModel m = o.getMembershipDetails(u);
    if (m == null) return;
    forgetId("membership", o.getId() + ":" + u.getId());
    m.removeAttribute(MEMBERSHIP_ID_ATTR);
    if (id != null) assignMembershipId(o, u, id);
    else membershipId(o, u);
  }

  /** Organizations the user is an active member of. An inactive member is not a member here. */
  public List<OrganizationModel> activeOrgs(UserModel u) {
    return orgs()
        .getUserOrganizationsStream(ctx.realm, u)
        .filter(o -> "active".equals(status(o, u)))
        .sorted(Comparator.comparing(OrganizationModel::getName))
        .collect(Collectors.toList());
  }

  /** Whether a directory manages the membership (WorkOS's {@code directory_managed}). */
  public boolean directoryManaged(OrganizationModel o, UserModel u) {
    OrganizationMemberModel m = o == null || u == null ? null : o.getMembershipDetails(u);
    return m != null && "true".equals(m.getFirstAttribute(DIRECTORY_MANAGED_ATTR));
  }

  /**
   * A directory-managed membership's {@code custom_attributes}: its directory user's (plan §5.3.3).
   * Empty for any other membership.
   */
  private Map<String, Object> membershipCustomAttributes(OrganizationModel o, UserModel u) {
    if (!directoryManaged(o, u)) return Map.of();
    WosDirectoryUserEntity e = new DirectoryUsers(ctx).byUser(o.getId(), u.getId());
    if (e == null || e.getCustomAttributes() == null) return Map.of();
    Map<String, Object> m = Json.read(e.getCustomAttributes());
    return m == null ? Map.of() : m;
  }

  /** A member for WorkOS: a Phase Two membership, unless removed (D-129). */
  public boolean isMember(OrganizationModel o, UserModel u) {
    return o != null && u != null && o.hasMembership(u) && !REMOVED.equals(status(o, u));
  }

  public boolean isActiveMember(OrganizationModel o, UserModel u) {
    return isMember(o, u) && "active".equals(status(o, u));
  }

  public List<String> roles(OrganizationModel o, UserModel u) {
    return new Roles(ctx).rolesOf(o, u);
  }

  /** The member's first role by priority. */
  public String role(OrganizationModel o, UserModel u) {
    return roles(o, u).get(0);
  }

  public List<String> permissions(OrganizationModel o, List<String> roles) {
    return new Roles(ctx).permissions(o, roles);
  }

  public String membershipId(OrganizationModel o, UserModel u) {
    OrganizationMemberModel m = o.getMembershipDetails(u);
    String id = m != null ? m.getFirstAttribute(MEMBERSHIP_ID_ATTR) : null;
    String internal = o.getId() + ":" + u.getId();
    if (id == null) {
      id = idFor("membership", internal, "om");
      if (m != null) m.setSingleAttribute(MEMBERSHIP_ID_ATTR, id);
    } else {
      indexId("membership", internal, id);
    }
    return id;
  }

  /** Gives a new membership a chosen ID (the one its pending invitation showed). */
  public void assignMembershipId(OrganizationModel o, UserModel u, String id) {
    OrganizationMemberModel m = o.getMembershipDetails(u);
    if (m == null || id == null || m.getFirstAttribute(MEMBERSHIP_ID_ATTR) != null) return;
    m.setSingleAttribute(MEMBERSHIP_ID_ATTR, id);
    indexId("membership", o.getId() + ":" + u.getId(), id);
  }

  public void touchMembership(OrganizationModel o, UserModel u) {
    OrganizationMemberModel m = o.getMembershipDetails(u);
    if (m != null)
      m.setSingleAttribute(UPDATED_AT_ATTR, io.phasetwo.keycloak.workos.util.Json.now());
  }

  public Map<String, Object> membershipJson(OrganizationModel o, UserModel u) {
    OrganizationMemberModel m = o.getMembershipDetails(u);
    Date c =
        m == null
            ? null
            : ctx.em
                .createQuery(
                    "select m.createdAt from OrganizationMemberEntity m where m.id = :id",
                    Date.class)
                .setParameter("id", m.getId())
                .getResultStream()
                .findFirst()
                .orElse(null);
    String created = c == null ? null : Json.iso(c.getTime());
    String updated = m == null ? null : m.getFirstAttribute(UPDATED_AT_ATTR);
    return membershipJson(
        membershipId(o, u),
        o,
        u,
        status(o, u),
        roles(o, u),
        created,
        updated != null ? updated : created);
  }

  public Map<String, Object> membershipJson(
      String id,
      OrganizationModel o,
      UserModel u,
      String status,
      List<String> roles,
      String created,
      String updated) {
    Map<String, Object> user = userJson(u);
    user.remove("metadata"); // the embedded user carries none
    return Json.obj()
        .with("object", "organization_membership")
        .with("id", id)
        .with("organization_id", orgId(o))
        .with("organization_name", orgName(o))
        .with("user_id", userId(u))
        .with("status", status)
        .with("directory_managed", directoryManaged(o, u))
        .with("role", Json.obj().with("slug", roles.get(0)))
        .with("roles", roles.stream().map(r -> (Object) Json.obj().with("slug", r)).toList())
        .with("custom_attributes", membershipCustomAttributes(o, u))
        .with("created_at", created)
        .with("updated_at", updated)
        .with("user", user);
  }

  /** Resolves a membership public ID to {organization, user}, or throws 404. Inactive memberships resolve too. */
  public Object[] requireMembership(String id) {
    String internal = internalId("membership", id);
    if (internal != null) {
      String[] p = internal.split(":", 2);
      OrganizationModel o = orgs().getOrganizationById(ctx.realm, p[0]);
      UserModel u = o == null ? null : ctx.session.users().getUserById(ctx.realm, p[1]);
      if (isMember(o, u)) return new Object[] {o, u};
    }
    throw WorkOSException.notFound("UserOrganizationMembership", id);
  }

  public String membershipInternal(String publicId) {
    return internalId("membership", publicId);
  }

  // ---------- connections (identity providers) ----------

  public Stream<IdentityProviderModel> allIdps() {
    return ctx.session.identityProviders().getAllStream(IdentityProviderQuery.any(), null, null);
  }

  public Stream<IdentityProviderModel> enterpriseConnections(OrganizationModel o) {
    String orgId = o.getId();
    return allIdps()
        .filter(idp -> isEnterprise(idp) && idp.isEnabled() && ownerOrgIds(idp).contains(orgId));
  }

  /** An enterprise connection: a SAML or OIDC identity provider, unless it is marked as a social provider (Apple is set up as OIDC). */
  public static boolean isEnterprise(IdentityProviderModel idp) {
    String p = idp.getProviderId();
    String t = idp.getConfig().get(CONNECTION_TYPE_KEY);
    // workos-saml and workos-oidc: migrated connections that also answer on WorkOS's URLs (broker/)
    return ("saml".equals(p)
            || "oidc".equals(p)
            || "keycloak-oidc".equals(p)
            || WorkOS.SAML_PROVIDER_ID.equals(p)
            || WorkOS.OIDC_PROVIDER_ID.equals(p))
        && (t == null || !t.endsWith("OAuth"));
  }

  public static List<String> ownerOrgIds(IdentityProviderModel idp) {
    String v = idp.getConfig().get(ORG_OWNER_CONFIG_KEY);
    if (v == null || v.isBlank()) return List.of();
    // keycloak-orgs stores several ids joined with Keycloak's "##" config delimiter
    return Arrays.stream(v.split("##")).map(String::trim).filter(x -> !x.isEmpty()).toList();
  }

  public OrganizationModel ownerOrg(IdentityProviderModel idp) {
    return ownerOrgIds(idp).stream()
        .map(id -> orgs().getOrganizationById(ctx.realm, id))
        .filter(Objects::nonNull)
        .findFirst()
        .orElse(null);
  }

  public String connectionId(IdentityProviderModel idp) {
    String id = idp.getConfig().get(ID_ATTR);
    if (id == null) id = idFor("connection", idp.getAlias(), "conn");
    else indexId("connection", idp.getAlias(), id);
    return id;
  }

  /** When the connection was first seen here: Keycloak keeps no creation time for identity providers. */
  public long connectionCreated(IdentityProviderModel idp) {
    String id = connectionId(idp);
    WosIdMapEntity e = ctx.em.find(WosIdMapEntity.class, id);
    return e == null || e.getCreatedAt() == null ? 0 : e.getCreatedAt();
  }

  public IdentityProviderModel idpByConnectionId(String id) {
    String alias = internalId("connection", id);
    if (alias == null) {
      // not indexed yet: index everything once and retry
      allIdps().forEach(this::connectionId);
      alias = internalId("connection", id);
    }
    return alias == null ? null : ctx.session.identityProviders().getByAlias(alias);
  }

  public String connectionType(IdentityProviderModel idp) {
    String t = idp.getConfig().get(CONNECTION_TYPE_KEY);
    if (t != null && !t.isBlank()) return t;
    return switch (idp.getProviderId()) {
      case "saml", WorkOS.SAML_PROVIDER_ID -> "GenericSAML";
      case "oidc", "keycloak-oidc", WorkOS.OIDC_PROVIDER_ID -> "GenericOIDC";
      case "google" -> "GoogleOAuth";
      case "microsoft" -> "MicrosoftOAuth";
      default -> idp.getProviderId();
    };
  }

  public Map<String, Object> connectionJson(IdentityProviderModel idp) {
    OrganizationModel o = ownerOrg(idp);
    String created = Json.iso(connectionCreated(idp));
    List<Map<String, Object>> domains = new ArrayList<>();
    if (o != null)
      for (String d : new TreeSet<>(o.getDomains()))
        domains.add(
            Json.obj()
                .with("object", "connection_domain")
                .with("id", "conn_domain_" + Ids.sha256(d).substring(0, 26).toUpperCase())
                .with("domain", d));
    return Json.obj()
        .with("object", "connection")
        .with("id", connectionId(idp))
        .with("organization_id", o != null ? orgId(o) : null)
        .with("connection_type", connectionType(idp))
        .with("name", idp.getDisplayName() != null ? idp.getDisplayName() : idp.getAlias())
        .with("state", idp.isEnabled() ? "active" : "inactive")
        .with("status", idp.isEnabled() ? "linked" : "unlinked")
        .with("domains", domains)
        .with("created_at", created)
        .with("updated_at", created);
  }

  /** WorkOS authentication_method for a sign-in through this identity provider. */
  public String authMethodFor(IdentityProviderModel idp) {
    if (idp == null) return "Password";
    String t = idp.getConfig().get(CONNECTION_TYPE_KEY);
    if (t != null && t.endsWith("OAuth")) return t;
    return switch (idp.getProviderId()) {
      case "google" -> "GoogleOAuth";
      case "microsoft" -> "MicrosoftOAuth";
      case "github" -> "GitHubOAuth";
      case "apple" -> "AppleOAuth";
      default -> "SSO";
    };
  }

  // ---------- directories (core/Directories) ----------

  /** {@code WOS_ID_MAP} kind of a directory's {@code external_key} (the public id). */
  public static final String DIRECTORY_KEY_KIND = "directory_key";

  // ---------- id map ----------

  /** Makes {@code publicId} the only row of this kind for {@code internal}. */
  void reindex(String kind, String internal, String publicId) {
    ctx.em
        .createQuery(
            "delete from WosIdMapEntity e where e.realmId = :r and e.kind = :k and e.internalId = :i and e.publicId <> :p")
        .setParameter("r", ctx.realm.getId())
        .setParameter("k", kind)
        .setParameter("i", internal)
        .setParameter("p", publicId)
        .executeUpdate();
    indexId(kind, internal, publicId);
  }

  String idFor(String kind, String internal, String prefix) {
    String existing = publicIdFor(kind, internal);
    if (existing != null) return existing;
    String id = Ids.id(prefix);
    indexId(kind, internal, id);
    return id;
  }

  void indexId(String kind, String internal, String publicId) {
    if (ctx.em.find(WosIdMapEntity.class, publicId) != null) return;
    WosIdMapEntity e = new WosIdMapEntity();
    e.setPublicId(publicId);
    e.setRealmId(ctx.realm.getId());
    e.setKind(kind);
    e.setInternalId(internal);
    e.setCreatedAt(ctx.now());
    ctx.em.persist(e);
    ctx.em.flush();
  }

  private String publicIdFor(String kind, String internal) {
    return ctx.em
        .createQuery(
            "select e.publicId from WosIdMapEntity e where e.realmId = :r and e.kind = :k and e.internalId = :i",
            String.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("k", kind)
        .setParameter("i", internal)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  String internalId(String kind, String publicId) {
    WosIdMapEntity e = publicId == null ? null : ctx.em.find(WosIdMapEntity.class, publicId);
    return e != null && e.getRealmId().equals(ctx.realm.getId()) && e.getKind().equals(kind)
        ? e.getInternalId()
        : null;
  }

  public void forgetId(String kind, String internal) {
    ctx.em
        .createQuery(
            "delete from WosIdMapEntity e where e.realmId = :r and e.kind = :k and e.internalId = :i")
        .setParameter("r", ctx.realm.getId())
        .setParameter("k", kind)
        .setParameter("i", internal)
        .executeUpdate();
  }
}
