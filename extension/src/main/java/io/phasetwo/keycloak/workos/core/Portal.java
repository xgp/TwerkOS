package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosPortalLinkEntity;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.auth.action.PortalLinkActionToken;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.resource.OrganizationAdminAuth;
import jakarta.persistence.LockModeType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriBuilder;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.common.util.Time;
import org.keycloak.models.ClientModel;
import org.keycloak.models.Constants;
import org.keycloak.models.UserModel;

/**
 * Admin Portal links (NS-12). The link WorkOS-style callers get is this extension's own token:
 * stored as a hash, good once, for five minutes, for one organization. Redeeming it mints a Phase
 * Two portal-link action token (valid for one minute, just long enough to be followed) and sends the
 * browser there, which signs it in as the organization's Phase Two admin user and lands in the
 * idp-wizard's SSO ({@code sso}) or SCIM ({@code dsync}) wizards, or on the admin portal's domains
 * screen ({@code domain_verification}).
 */
public final class Portal {
  public static final long LINK_MS = 5 * 60_000;
  private static final Set<String> SUPPORTED = Set.of("sso", "dsync", "domain_verification");
  private static final Set<String> OTHER_INTENTS =
      Set.of("audit_logs", "log_streams", "certificate_renewal", "bring_your_own_key");
  public static final String WIZARD_CLIENT = "idp-wizard";
  public static final String PORTAL_CLIENT = "admin-portal";

  private final Ctx ctx;
  private final Directory dir;

  public Portal(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
  }

  public Map<String, Object> generate(Map<String, Object> b) {
    if (!(b.get("organization") instanceof String orgId))
      throw WorkOSException.validation("organization", "organization must be a string");
    String intent = b.get("intent") == null ? null : String.valueOf(b.get("intent"));
    if (intent != null && OTHER_INTENTS.contains(intent))
      throw WorkOSException.unsupported(
          "POST", "/portal/generate_link with intent '" + intent + "'");
    if (intent == null || !SUPPORTED.contains(intent))
      throw new WorkOSException(
          400,
          Json.obj()
              .with(
                  "message",
                  "You must provide a valid intent to generate a Portal Link, received '"
                      + (intent == null ? "undefined" : intent)
                      + "'.")
              .with("code", "invalid_portal_link_intent"));
    OrganizationModel o = dir.requireOrg(orgId);
    String token = Ids.secret(32);
    WosPortalLinkEntity e = new WosPortalLinkEntity();
    e.setTokenHash(Ids.sha256(token));
    e.setRealmId(ctx.realm.getId());
    e.setOrgId(o.getId());
    e.setIntent(intent);
    e.setReturnUrl(Params.str(b, "return_url"));
    e.setSuccessUrl(Params.str(b, "success_url"));
    e.setCreatedAt(ctx.now());
    e.setExpiresAt(ctx.now() + LINK_MS);
    ctx.em.persist(e);
    ctx.em.flush();
    return Json.obj().with("link", ctx.origin() + "/portal/launch/" + token);
  }

  public Response launch(String token) {
    return launch(token, null);
  }

  /**
   * Follows a portal link. A one-time link is spent here. A setup link (kind {@code setup}) stays
   * valid until it expires or is revoked; with several intents, the page asks which one, and the
   * choice comes back as {@code intent}.
   */
  public Response launch(String token, String chosenIntent) {
    WosPortalLinkEntity e =
        token == null
            ? null
            : ctx.em.find(
                WosPortalLinkEntity.class, Ids.sha256(token), LockModeType.PESSIMISTIC_WRITE);
    boolean setup = e != null && SETUP.equals(e.getKind());
    if (e == null
        || !ctx.realm.getId().equals(e.getRealmId())
        || (!setup && e.getUsedAt() != null)
        || (setup && e.getRevokedAt() != null)
        || e.getExpiresAt() < ctx.now())
      return Pages.error(
          400,
          "portal_link_invalid",
          "This link has expired or was already used. Ask for a new one.");
    OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, e.getOrgId());
    if (o == null)
      return Pages.error(
          400,
          "portal_link_invalid",
          "This link has expired or was already used. Ask for a new one.");
    String intent = e.getIntent();
    if (setup) {
      List<String> intents = intents(e);
      if (chosenIntent != null && intents.contains(chosenIntent)) intent = chosenIntent;
      else if (intents.size() == 1) intent = intents.get(0);
      else
        return Pages.setupChooser(
            ctx.origin() + "/portal/launch/" + token, dir.orgName(o), intents);
    }
    e.setUsedAt(ctx.now());
    boolean dsync = "dsync".equals(intent);
    boolean sso = "sso".equals(intent) || dsync;
    ClientModel client =
        ctx.session.clients().getClientByClientId(ctx.realm, sso ? WIZARD_CLIENT : PORTAL_CLIENT);
    if (client == null)
      return Pages.error(
          501,
          "portal_not_installed",
          "The "
              + (sso ? "identity provider wizard" : "admin portal")
              + " is not installed in this environment.");
    UserModel admin = portalUser(o);
    // the dashboard's Configure manually names a provider: the wizard opens at it (spec 5.7);
    // org_id
    // is the Phase Two organization, without which the wizard asks to pick one
    String target =
        dsync
            ? scimWizard(o)
            : sso && e.getProvider() != null && e.getProtocol() != null
                ? ctx.realmUrl()
                    + "/wizard/wizard/"
                    + e.getProvider()
                    + "/"
                    + e.getProtocol()
                    + "?org_id="
                    + o.getId()
                : sso
                    ? ctx.realmUrl() + "/wizard/"
                    : ctx.realmUrl() + "/portal/organizations/" + o.getId() + "/domains";
    // keycloak-orgs 0.210: internal class of a sibling extension. This is Phase Two's own
    // portal-link token, for the organization's admin user, valid just long enough to be followed.
    // Building it here keeps the wizard and portal unchanged; the portal acceptance suite fails if
    // its constructor or handler changes.
    PortalLinkActionToken t =
        new PortalLinkActionToken(
            admin.getId(),
            (int) Time.currentTimeSeconds() + 60,
            o.getId(),
            client.getClientId(),
            target);
    URI link =
        UriBuilder.fromUri(ctx.realmUrl() + "/login-actions/action-token")
            .queryParam(
                Constants.KEY,
                t.serialize(ctx.session, ctx.realm, ctx.session.getContext().getUri()))
            .queryParam(Constants.CLIENT_ID, client.getClientId())
            .build();
    return Response.status(302)
        .location(link)
        .header("Cache-Control", "no-store")
        .header("Referrer-Policy", "no-referrer")
        .build();
  }

  /**
   * Where a {@code dsync} link sends the IT admin (Directory Sync plan §8.3, D-107): idp-wizard's
   * SCIM wizard for the directory's type ({@code okta/scim}, {@code entraid/scim}, otherwise the
   * generic {@code scim/scim}; idp-wizard 0.64's routes), or, while the organization has no
   * directory, the wizard's provider list, where they pick the provider. The wizard writes the SCIM
   * configuration; TwerkOS fills its directory keys on first read.
   */
  private String scimWizard(OrganizationModel o) {
    var c = new Directories(ctx).component(o.getId());
    if (c == null) return ctx.realmUrl() + "/wizard/?org_id=" + o.getId();
    String type = c.get(Directories.TYPE);
    String provider =
        Directories.OKTA.equals(type)
            ? "okta"
            : Directories.AZURE.equals(type) ? "entraid" : "scim";
    return ctx.realmUrl() + "/wizard/wizard/" + provider + "/scim?org_id=" + o.getId();
  }

  /**
   * Configure manually (admin UI, spec 5.7): a one-time SSO portal link that opens idp-wizard at the
   * provider and protocol picked in the dashboard. Valid for {@link #LINK_MS}; the team member opens
   * it in a new tab.
   */
  public Map<String, Object> connectionSetup(
      OrganizationModel o, String provider, String protocol) {
    if (!Connections.wizardOffers(provider, protocol))
      throw WorkOSException.validation("provider", "Pick an identity provider and protocol");
    String token = Ids.secret(32);
    WosPortalLinkEntity e = new WosPortalLinkEntity();
    e.setTokenHash(Ids.sha256(token));
    e.setRealmId(ctx.realm.getId());
    e.setOrgId(o.getId());
    e.setIntent("sso");
    e.setProvider(provider);
    e.setProtocol(protocol);
    e.setCreatedAt(ctx.now());
    e.setExpiresAt(ctx.now() + LINK_MS);
    ctx.em.persist(e);
    ctx.em.flush();
    return Json.obj()
        .with("link", ctx.origin() + "/portal/launch/" + token)
        .with("expires_at", Json.iso(e.getExpiresAt()));
  }

  // ------------------------------------------------------------------ setup links (admin UI)

  public static final String SETUP = "setup";
  public static final long SETUP_LINK_MS = 30L * 24 * 3600 * 1000;

  private static List<String> intents(WosPortalLinkEntity e) {
    return e.getIntents() == null
        ? List.of()
        : Arrays.stream(e.getIntents().split(",")).filter(x -> !x.isBlank()).toList();
  }

  private WosPortalLinkEntity activeSetupLink(OrganizationModel o) {
    return ctx.em
        .createQuery(
            "select l from WosPortalLinkEntity l where l.realmId = :r and l.orgId = :o and l.kind = :k and l.revokedAt is null and l.expiresAt > :now order by l.createdAt desc",
            WosPortalLinkEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", o.getId())
        .setParameter("k", SETUP)
        .setParameter("now", ctx.now())
        .setMaxResults(1)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  private Json.Obj setupJson(WosPortalLinkEntity e) {
    return Json.obj()
        .with("object", "setup_link")
        .with("state", e == null ? "none" : "active")
        .with("intents", e == null ? List.of() : intents(e))
        .with("created_at", e == null ? null : Json.iso(e.getCreatedAt()))
        .with("expires_at", e == null ? null : Json.iso(e.getExpiresAt()))
        .with("last_used_at", e == null ? null : Json.iso(e.getUsedAt()));
  }

  /** The organization's setup link as the dashboard shows it after creation: state, intents, expiry; never the link. */
  public Map<String, Object> setupLink(OrganizationModel o) {
    return setupJson(activeSetupLink(o));
  }

  /**
   * Creates the organization's setup link (implementation spec 5.8): 30 days, reusable, for the given
   * intents. One active link per organization: 409 {@code setup_link_exists} until it is revoked. The
   * response is the only place the link appears.
   */
  public Map<String, Object> createSetupLink(OrganizationModel o, List<String> wanted) {
    List<String> intents = new ArrayList<>();
    for (String i : wanted == null ? List.<String>of() : wanted) {
      if (!SUPPORTED.contains(i))
        throw WorkOSException.validation("intents", "Unsupported feature " + i);
      if (!intents.contains(i)) intents.add(i);
    }
    if (intents.isEmpty())
      throw WorkOSException.validation("intents", "Choose at least one feature");
    if (activeSetupLink(o) != null)
      throw WorkOSException.coded(
          409,
          "setup_link_exists",
          "This organization already has a setup link. Revoke it to create a new one.");
    String token = Ids.secret(32);
    WosPortalLinkEntity e = new WosPortalLinkEntity();
    e.setTokenHash(Ids.sha256(token));
    e.setRealmId(ctx.realm.getId());
    e.setOrgId(o.getId());
    e.setKind(SETUP);
    e.setIntent(intents.get(0));
    e.setIntents(String.join(",", intents));
    e.setTokenEnc(Crypto.encrypt(ctx.session, ctx.realm, token));
    e.setCreatedAt(ctx.now());
    e.setExpiresAt(ctx.now() + SETUP_LINK_MS);
    ctx.em.persist(e);
    ctx.em.flush();
    return setupJson(e).with("link", ctx.origin() + "/portal/launch/" + token);
  }

  /**
   * Revokes the active setup link and ends the portal and wizard sessions of the organization's
   * portal user, which sessions started from the link run as.
   */
  public boolean revokeSetupLink(OrganizationModel o) {
    WosPortalLinkEntity e = activeSetupLink(o);
    if (e == null) return false;
    e.setRevokedAt(ctx.now());
    e.setTokenEnc(null);
    UserModel admin = existingPortalUser(o);
    if (admin != null)
      ctx.session
          .sessions()
          .getUserSessionsStream(ctx.realm, admin)
          .toList()
          .forEach(us -> ctx.session.sessions().removeUserSession(ctx.realm, us));
    return true;
  }

  /** Emails the active setup link to an IT contact (template workos-portal-setup-link). */
  public void inviteContact(OrganizationModel o, String email) {
    WosPortalLinkEntity e = activeSetupLink(o);
    if (e == null || e.getTokenEnc() == null)
      throw WorkOSException.coded(
          400, "setup_link_missing", "Create a setup link before inviting a contact.");
    String token = Crypto.decrypt(ctx.session, ctx.realm, e.getTokenEnc());
    Map<String, Object> attrs = new HashMap<>();
    attrs.put("link", ctx.origin() + "/portal/launch/" + token);
    attrs.put("target", dir.orgName(o));
    attrs.put(
        "expires",
        DateTimeFormatter.ofPattern("d MMMM uuuu")
            .withZone(ZoneOffset.UTC)
            .format(Instant.ofEpochMilli(e.getExpiresAt())));
    UserModel to = dir.userByEmail(email);
    Emails.send(
        ctx,
        to == null ? null : to.getId(),
        email,
        "workos-portal-setup-link.ftl",
        "workosPortalSetupSubject",
        List.of(dir.orgName(o)),
        attrs);
  }

  private UserModel existingPortalUser(OrganizationModel o) {
    String name = Directory.P2_ADMIN_PREFIX + o.getId();
    UserModel u = ctx.session.users().getUserByUsername(ctx.realm, name);
    return u != null
        ? u
        : ctx.session.users().getUserByEmail(ctx.realm, name + "@noreply.phasetwo.io");
  }

  /**
   * The Phase Two user a portal session runs as: the organization's synthetic admin, a member of that
   * organization only, holding Phase Two's administrative roles. Made here if Phase Two was configured
   * not to create it.
   */
  private UserModel portalUser(OrganizationModel o) {
    String name = Directory.P2_ADMIN_PREFIX + o.getId();
    UserModel u = ctx.session.users().getUserByUsername(ctx.realm, name);
    if (u == null) u = ctx.session.users().getUserByEmail(ctx.realm, name + "@noreply.phasetwo.io");
    if (u == null) {
      u = ctx.session.users().addUser(ctx.realm, name);
      u.setEnabled(true);
      u.setEmail(name + "@noreply.phasetwo.io");
      u.setEmailVerified(true);
      u.setFirstName(dir.orgName(o));
      u.setLastName("Org Admin User");
    }
    if (!o.hasMembership(u)) o.grantMembership(u);
    for (String role : OrganizationAdminAuth.DEFAULT_ORG_ROLES) {
      var r = o.getRoleByName(role);
      if (r != null && !r.hasRole(u)) r.grantRole(u);
    }
    return u;
  }

  /**
   * idp-wizard's SCIM wizards start by reading {@code GET /realms/{realm}/orgs/config} and go on only
   * when it says {@code scimEnabled}; keycloak-orgs answers that route to a realm manager only, so
   * the IT admin, signed in as the organization's admin user, could not pass the wizard's first step
   * (D-130). On the environment's hostname the wizard's request comes here
   * ({@code routing/WorkOSRootPathFilter}): a realm manager gets keycloak-orgs' answer, a holder of
   * {@code manage-organization} in one of the realm's organizations gets {@code scimEnabled} alone.
   */
  public Map<String, Object> wizardOrgsConfig() {
    var auth =
        new org.keycloak.services.managers.AppAuthManager.BearerTokenAuthenticator(ctx.session)
            .authenticate();
    if (auth == null) throw WorkOSException.unauthorized();
    UserModel u = auth.user();
    var realm = ctx.realm;
    boolean scim = realm.getAttribute(ORGS_CONFIG + "scimEnabled", false);
    ClientModel rm = realm.getClientByClientId(Constants.REALM_MANAGEMENT_CLIENT_ID);
    var manageRealm = rm == null ? null : rm.getRole(org.keycloak.models.AdminRoles.MANAGE_REALM);
    if (manageRealm != null && u.hasRole(manageRealm)) {
      // keycloak-orgs 0.210: OrganizationsResource.getOrganizationConfig's fields and defaults
      Map<String, Object> m = new java.util.LinkedHashMap<>();
      m.put("createAdminUserEnabled", realm.getAttribute(ORGS_CONFIG + "createAdminUser", true));
      m.put("sharedIdpsEnabled", realm.getAttribute(ORGS_CONFIG + "sharedIdps", false));
      m.put("multipleIdpsEnabled", realm.getAttribute(ORGS_CONFIG + "multipleIdps", false));
      m.put("validateIdpEnabled", realm.getAttribute(ORGS_CONFIG + "validateIdp", false));
      m.put(
          "expirationInSecs",
          realm.getAttribute("_providerConfig.orgs.portalLink.expirationInSecs", 86400));
      m.put("scimEnabled", scim);
      m.put(
          "switchOrganizationTokensEnabled",
          realm.getAttribute(ORGS_CONFIG + "switchOrganizationTokens", true));
      return m;
    }
    boolean orgAdmin =
        ctx.session
            .getProvider(io.phasetwo.service.model.OrganizationProvider.class)
            .getUserOrganizationsStream(realm, u)
            .anyMatch(
                o -> {
                  var r = o.getRoleByName(OrganizationAdminAuth.ORG_ROLE_MANAGE_ORGANIZATION);
                  return r != null && r.hasRole(u);
                });
    if (!orgAdmin) throw WorkOSException.unauthorized();
    Map<String, Object> m = new java.util.LinkedHashMap<>();
    m.put("scimEnabled", scim);
    return m;
  }

  private static final String ORGS_CONFIG = "_providerConfig.orgs.config.";
}
