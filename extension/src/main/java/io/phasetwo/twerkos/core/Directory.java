package io.phasetwo.twerkos.core;

import io.phasetwo.service.model.OrganizationMemberModel;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import io.phasetwo.service.model.OrganizationRoleModel;
import io.phasetwo.twerkos.store.WosIdMapEntity;
import io.phasetwo.twerkos.util.Ids;
import io.phasetwo.twerkos.util.Json;
import io.phasetwo.twerkos.util.WorkOSException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.UserModel;

/**
 * Maps Keycloak users, Phase Two organizations, memberships and identity providers to WorkOS
 * objects and public IDs.
 *
 * <p>ID convention (shared with p2-inc/workos-keycloak-migrator): {@code workos.id} on users and
 * organizations, {@code workos.org_membership_id} on memberships, metadata under
 * {@code workos.metadata.<key>}. Entities without one get a generated WorkOS-shaped ID. Memberships
 * and connections are also indexed in WOS_ID_MAP so they can be looked up by public ID.
 */
public final class Directory {
  public static final String ID_ATTR = "workos.id";
  public static final String MEMBERSHIP_ID_ATTR = "workos.org_membership_id";
  public static final String EXTERNAL_ID_ATTR = "workos.external_id";
  public static final String METADATA_PREFIX = "workos.metadata.";
  public static final String CREATED_AT_ATTR = "workos.created_at";
  public static final String UPDATED_AT_ATTR = "workos.updated_at";
  public static final String LAST_SIGN_IN_ATTR = "workos.last_sign_in_at";
  public static final String REQUIRE_SSO_ATTR = "workos.require_sso";
  public static final String CONNECTION_TYPE_KEY = "workos.connection_type";
  public static final String ORG_OWNER_CONFIG_KEY = "home.idp.discovery.org";

  /** The two fixed roles, highest priority first. */
  public static final List<String> ROLES = List.of("admin", "member");

  /** Static role → permission table (PD-07). Overridable per realm with attribute workos.permissions.<role> (CSV). */
  public static final Map<String, List<String>> DEFAULT_PERMISSIONS =
      Map.of(
          "admin", List.of("organization:read", "organization:manage", "members:read", "members:manage", "billing:manage"),
          "member", List.of("organization:read", "members:read"));

  private final Ctx ctx;

  public Directory(Ctx ctx) { this.ctx = ctx; }

  public OrganizationProvider orgs() { return ctx.session.getProvider(OrganizationProvider.class); }

  // ---------- users ----------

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
    return ctx.session.users().searchForUserByUserAttributeStream(ctx.realm, ID_ATTR, id).findFirst().orElse(null);
  }

  public UserModel requireUser(String id) {
    UserModel u = userByPublicId(id);
    if (u == null) throw WorkOSException.notFound("User", id);
    return u;
  }

  public UserModel userByEmail(String email) {
    if (email == null) return null;
    return ctx.session.users().getUserByEmail(ctx.realm, email.trim().toLowerCase());
  }

  public Map<String, Object> userJson(UserModel u) {
    String first = u.getFirstName(), last = u.getLastName();
    String name = (first == null && last == null) ? null : String.join(" ", Stream.of(first, last).filter(Objects::nonNull).toList());
    Long created = u.getCreatedTimestamp();
    String updated = u.getFirstAttribute(UPDATED_AT_ATTR);
    return Json.obj()
        .with("object", "user")
        .with("id", userId(u))
        .with("email", u.getEmail())
        .with("email_verified", u.isEmailVerified())
        .with("name", name)
        .with("first_name", first)
        .with("last_name", last)
        .with("profile_picture_url", u.getFirstAttribute("picture"))
        .with("last_sign_in_at", u.getFirstAttribute(LAST_SIGN_IN_ATTR))
        .with("locale", u.getFirstAttribute("locale"))
        .with("external_id", u.getFirstAttribute(EXTERNAL_ID_ATTR))
        .with("metadata", metadata(u.getAttributes()))
        .with("created_at", Json.iso(created))
        .with("updated_at", updated != null ? updated : Json.iso(created));
  }

  public void touchUser(UserModel u) { u.setSingleAttribute(UPDATED_AT_ATTR, Instant.now().toString()); }

  private static Map<String, Object> metadata(Map<String, List<String>> attrs) {
    Map<String, Object> m = new LinkedHashMap<>();
    attrs.forEach((k, v) -> { if (k.startsWith(METADATA_PREFIX) && !v.isEmpty()) m.put(k.substring(METADATA_PREFIX.length()), v.get(0)); });
    return m;
  }

  // ---------- organizations ----------

  public String orgId(OrganizationModel o) {
    String id = o.getFirstAttribute(ID_ATTR);
    if (id == null) {
      id = Ids.id("org");
      o.setSingleAttribute(ID_ATTR, id);
      if (o.getFirstAttribute(CREATED_AT_ATTR) == null) o.setSingleAttribute(CREATED_AT_ATTR, Instant.now().toString());
    }
    return id;
  }

  public OrganizationModel orgByPublicId(String id) {
    if (id == null) return null;
    return orgs().searchForOrganizationStream(ctx.realm, Map.of(ID_ATTR, id), 0, 2, Optional.empty(), true).findFirst().orElse(null);
  }

  public OrganizationModel requireOrg(String id) {
    OrganizationModel o = orgByPublicId(id);
    if (o == null) throw WorkOSException.notFound("Organization", id);
    return o;
  }

  public Map<String, Object> orgJson(OrganizationModel o) {
    String id = orgId(o);
    String created = o.getFirstAttribute(CREATED_AT_ATTR);
    List<Map<String, Object>> domains = new ArrayList<>();
    for (String d : o.getDomains()) {
      var dm = o.getDomain(d);
      domains.add(Json.obj()
          .with("object", "organization_domain")
          .with("id", "org_domain_" + Ids.sha256(id + d).substring(0, 26).toUpperCase())
          .with("organization_id", id)
          .with("domain", d)
          .with("state", dm != null && dm.isVerified() ? "verified" : "pending")
          .with("verification_strategy", "dns")
          .with("verification_token", null)
          .with("created_at", created)
          .with("updated_at", created));
    }
    return Json.obj()
        .with("object", "organization")
        .with("id", id)
        .with("name", o.getDisplayName() != null && !o.getDisplayName().isBlank() ? o.getDisplayName() : o.getName())
        .with("allow_profiles_outside_organization", false)
        .with("domains", domains)
        .with("external_id", o.getFirstAttribute(EXTERNAL_ID_ATTR))
        .with("metadata", metadata(o.getAttributes()))
        .with("created_at", created)
        .with("updated_at", created);
  }

  public String orgName(OrganizationModel o) {
    return o.getDisplayName() != null && !o.getDisplayName().isBlank() ? o.getDisplayName() : o.getName();
  }

  public boolean requiresSso(OrganizationModel o) {
    return "true".equalsIgnoreCase(o.getFirstAttribute(REQUIRE_SSO_ATTR)) && enterpriseConnections(o).findAny().isPresent();
  }

  // ---------- memberships ----------

  /** Active memberships. Phase Two memberships have no status: present means active (PD-06). */
  public List<OrganizationModel> activeOrgs(UserModel u) {
    return orgs().getUserOrganizationsStream(ctx.realm, u).sorted(Comparator.comparing(OrganizationModel::getName)).collect(Collectors.toList());
  }

  public boolean isActiveMember(OrganizationModel o, UserModel u) { return o != null && u != null && o.hasMembership(u); }

  /** The member's role: admin if they hold the Phase Two organization role "admin", else member. */
  public String role(OrganizationModel o, UserModel u) {
    OrganizationRoleModel admin = o.getRoleByName("admin");
    if (admin != null && admin.hasRole(u)) return "admin";
    return "member";
  }

  public List<String> permissions(String role) {
    String override = ctx.realm.getAttribute("workos.permissions." + role);
    if (override != null) return Arrays.stream(override.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    return DEFAULT_PERMISSIONS.getOrDefault(role, List.of());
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

  public Map<String, Object> membershipJson(OrganizationModel o, UserModel u) {
    String role = role(o, u);
    String created = o.getFirstAttribute(CREATED_AT_ATTR);
    return Json.obj()
        .with("object", "organization_membership")
        .with("id", membershipId(o, u))
        .with("user_id", userId(u))
        .with("organization_id", orgId(o))
        .with("organization_name", orgName(o))
        .with("status", "active")
        .with("role", Json.obj().with("slug", role))
        .with("roles", List.of(Json.obj().with("slug", role)))
        .with("directory_managed", false)
        .with("custom_attributes", Map.of())
        .with("created_at", created)
        .with("updated_at", created);
  }

  /** Resolves a membership public ID to {organization, user}, or throws 404. */
  public Object[] requireMembership(String id) {
    String internal = internalId("membership", id);
    if (internal != null) {
      String[] p = internal.split(":", 2);
      OrganizationModel o = orgs().getOrganizationById(ctx.realm, p[0]);
      UserModel u = o == null ? null : ctx.session.users().getUserById(ctx.realm, p[1]);
      if (o != null && u != null && o.hasMembership(u)) return new Object[] {o, u};
    }
    throw WorkOSException.notFound("OrganizationMembership", id);
  }

  // ---------- connections (identity providers) ----------

  public Stream<IdentityProviderModel> allIdps() {
    return ctx.session.identityProviders().getAllStream();
  }

  public Stream<IdentityProviderModel> enterpriseConnections(OrganizationModel o) {
    String orgId = o.getId();
    return allIdps().filter(idp -> isEnterprise(idp) && idp.isEnabled() && ownerOrgIds(idp).contains(orgId));
  }

  public static boolean isEnterprise(IdentityProviderModel idp) {
    String p = idp.getProviderId();
    return "saml".equals(p) || "oidc".equals(p) || "keycloak-oidc".equals(p);
  }

  public static List<String> ownerOrgIds(IdentityProviderModel idp) {
    String v = idp.getConfig().get(ORG_OWNER_CONFIG_KEY);
    if (v == null || v.isBlank()) return List.of();
    // keycloak-orgs stores several ids joined with Keycloak's "##" config delimiter
    return Arrays.stream(v.split("##")).map(String::trim).filter(x -> !x.isEmpty()).toList();
  }

  public OrganizationModel ownerOrg(IdentityProviderModel idp) {
    return ownerOrgIds(idp).stream().map(id -> orgs().getOrganizationById(ctx.realm, id)).filter(Objects::nonNull).findFirst().orElse(null);
  }

  public String connectionId(IdentityProviderModel idp) {
    String id = idp.getConfig().get(ID_ATTR);
    if (id == null) id = idFor("connection", idp.getAlias(), "conn");
    else indexId("connection", idp.getAlias(), id);
    return id;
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
      case "saml" -> "GenericSAML";
      case "oidc", "keycloak-oidc" -> "GenericOIDC";
      case "google" -> "GoogleOAuth";
      case "microsoft" -> "MicrosoftOAuth";
      default -> idp.getProviderId();
    };
  }

  public Map<String, Object> connectionJson(IdentityProviderModel idp) {
    OrganizationModel o = ownerOrg(idp);
    String created = o != null ? o.getFirstAttribute(CREATED_AT_ATTR) : null;
    List<Map<String, Object>> domains = new ArrayList<>();
    if (o != null) for (String d : o.getDomains()) domains.add(Json.obj().with("object", "connection_domain").with("id", "conn_domain_" + Ids.sha256(d).substring(0, 26).toUpperCase()).with("domain", d));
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
    return switch (idp.getProviderId()) {
      case "google" -> "GoogleOAuth";
      case "microsoft" -> "MicrosoftOAuth";
      case "github" -> "GitHubOAuth";
      case "apple" -> "AppleOAuth";
      default -> "SSO";
    };
  }

  // ---------- id map ----------

  private String idFor(String kind, String internal, String prefix) {
    String existing = publicIdFor(kind, internal);
    if (existing != null) return existing;
    String id = Ids.id(prefix);
    indexId(kind, internal, id);
    return id;
  }

  private void indexId(String kind, String internal, String publicId) {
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
    return ctx.em.createQuery("select e.publicId from WosIdMapEntity e where e.realmId = :r and e.kind = :k and e.internalId = :i", String.class)
        .setParameter("r", ctx.realm.getId()).setParameter("k", kind).setParameter("i", internal)
        .getResultStream().findFirst().orElse(null);
  }

  private String internalId(String kind, String publicId) {
    WosIdMapEntity e = publicId == null ? null : ctx.em.find(WosIdMapEntity.class, publicId);
    return e != null && e.getRealmId().equals(ctx.realm.getId()) && e.getKind().equals(kind) ? e.getInternalId() : null;
  }
}
