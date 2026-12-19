package io.phasetwo.keycloak.workos.scim;

import fi.metatavu.keycloak.scim.server.ScimErrors;
import fi.metatavu.keycloak.scim.server.attributes.AttributeSelection;
import fi.metatavu.keycloak.scim.server.filter.ScimFilter;
import fi.metatavu.keycloak.scim.server.model.Group;
import fi.metatavu.keycloak.scim.server.model.PatchRequest;
import fi.metatavu.keycloak.scim.server.model.User;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimConfig;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimContext;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServer;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.migration.ScimIdMapping;
import io.phasetwo.keycloak.workos.core.migration.ScimTokenCheck;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import io.phasetwo.service.scim.ComponentScimConfig;
import io.phasetwo.service.scim.PhasetwoOrganizationScimContext;
import io.phasetwo.service.scim.spi.ScimConfigurationProvider;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * Directory Sync's organization SCIM server (plan §5.1). keycloak-scim-server 1.10.0.2: every SCIM
 * endpoint is a public method of {@link OrganizationScimServer}, called by {@code ScimResources}.
 *
 * <p>{@link #getScimContext} resolves WorkOS's URL segment, {@link #verifyPermissions} checks
 * TwerkOS's directory tokens before Phase Two's credential, and each authenticated request and
 * successful write is recorded on the directory ({@code core/Directories}), and the user methods
 * translate ids ({@link ScimIds}: {@code scim_user_…} out, the Keycloak user ID in, D-91); the
 * user writes keep the IdP's view and pass on only what Metatavu stores, and {@code active} and
 * {@code DELETE} act on the directory user and its membership, never on the Keycloak user ({@link
 * ScimUsers}, D-3, D-93, D-94); the group methods are served from TwerkOS's directory groups
 * ({@link ScimGroups}, D-1, D-98); the metadata endpoints are still Phase Two's (keycloak-orgs
 * 0.210).
 */
public class TwerkOSScimServer extends OrganizationScimServer {

  private final OrganizationScimServer phasetwo;

  public TwerkOSScimServer(OrganizationScimServer phasetwo) {
    this.phasetwo = phasetwo;
  }

  /**
   * The segment is an organization ID (Phase Two's URL, or WorkOS's URL with one) or a directory's
   * {@code external_key} (plan §5.2); an unknown segment is left to Phase Two's 404. On WorkOS's
   * URL the context's base URI is that URL, so Metatavu's locations name it.
   */
  @Override
  public OrganizationScimContext getScimContext(KeycloakSession session, String segment) {
    String orgId = resolve(session, segment);
    OrganizationScimContext ctx;
    try {
      ctx = phasetwo.getScimContext(session, orgId);
    } catch (InternalServerErrorException e) {
      // keycloak-scim-server 1.10.0.2: EXTERNAL without a secret or JWKS fails validateConfig. A
      // directory made in TwerkOS has none: with TwerkOS tokens the context is built here, and
      // without any credential it answers 401, as WorkOS does (D-88)
      Directories dirs = new Directories(new Ctx(session));
      // a migrated directory in its window may learn its token from WorkOS (plan §7.3, D-119)
      if (dirs.hasTokens(orgId) || new ScimTokenCheck(new Ctx(session)).applies(orgId))
        ctx = context(session, orgId);
      else if (dirs.withoutCredential(orgId))
        throw unauthorized(
            session, new NotAuthorizedException("This directory has no token yet", "Bearer"));
      else throw e;
    }
    // keycloak-orgs 0.210: Phase Two's server returns its own context, whose base URI is the
    // organization ID path; the same context on another base URI
    if (!(session.getAttribute(WorkOSScimResource.BASE_ATTRIBUTE) instanceof String base)
        || !(ctx instanceof PhasetwoOrganizationScimContext p2)) return ctx;
    URI baseUri = session.getContext().getUri().getBaseUri().resolve(base);
    return new PhasetwoOrganizationScimContext(
        baseUri,
        session,
        p2.getRealm(),
        (OrganizationScimConfig) p2.getConfig(),
        p2.getOrganization());
  }

  /**
   * keycloak-orgs 0.210: Phase Two's context as its private {@code createScimContext} makes it, for
   * a directory whose configuration Phase Two's validation refuses (no secret of its own) and which
   * TwerkOS's tokens authenticate. Phase Two's call has already checked the organization, the
   * configuration and {@code ENABLED}, and set its session attribute.
   */
  private static OrganizationScimContext context(KeycloakSession session, String orgId) {
    RealmModel realm = session.getContext().getRealm();
    OrganizationModel o =
        session.getProvider(OrganizationProvider.class).getOrganizationById(realm, orgId);
    ComponentScimConfig config =
        session.getProvider(ScimConfigurationProvider.class).getConfiguration(orgId);
    URI baseUri =
        session
            .getContext()
            .getUri()
            .getBaseUri()
            .resolve(
                String.format("realms/%s/scim/v2/organizations/%s/", realm.getName(), o.getId()));
    return new PhasetwoOrganizationScimContext(baseUri, session, realm, config, o);
  }

  static String resolve(KeycloakSession session, String segment) {
    RealmModel realm = session.getContext().getRealm();
    if (realm == null || segment == null) return segment;
    if (session.getProvider(OrganizationProvider.class).getOrganizationById(realm, segment) != null)
      return segment;
    String orgId = new Directories(new Ctx(session)).orgIdForKey(segment);
    return orgId != null ? orgId : segment;
  }

  /**
   * TwerkOS's tokens, then Phase Two's own check (Metatavu's: shared secret, JWT or Basic) when the
   * configuration has a credential of its own; then the request is recorded on the directory, which
   * fills its keys on the first authenticated request (plan §5.5).
   */
  @Override
  public void verifyPermissions(OrganizationScimContext ctx) {
    KeycloakSession session = ctx.getSession();
    Directories dirs = new Directories(new Ctx(session, ctx.getRealm()));
    String orgId = ctx.getOrganizationId();
    String auth =
        session.getContext().getRequestHeaders().getHeaderString(HttpHeaders.AUTHORIZATION);
    String bearer =
        auth != null && auth.regionMatches(true, 0, BEARER, 0, BEARER.length())
            ? auth.substring(BEARER.length()).trim()
            : null;
    String source = bearer == null ? null : dirs.tokenSource(orgId, bearer);
    boolean token = source != null;
    if (!token && bearer != null) {
      // a migrated directory: the IdP's WorkOS token, checked against WorkOS (plan §7.3, D-119)
      ScimTokenCheck.Result r =
          new ScimTokenCheck(new Ctx(session, ctx.getRealm())).check(orgId, bearer);
      if (r == ScimTokenCheck.Result.ACCEPTED) {
        token = true;
        source = Directories.WORKOS;
      } else if (r == ScimTokenCheck.Result.UNAVAILABLE && !dirs.hasPhaseTwoCredential(orgId))
        throw unavailable(session);
    }
    // the IdP's WorkOS token reads WorkOS's SCIM record of an id no row has yet (plan §7.3, D-121);
    // kept for this request only
    if (Directories.WORKOS.equals(source) || Directories.ENTERED.equals(source))
      session.setAttribute(ScimIdMapping.TOKEN_ATTR, bearer);
    if (!token) {
      if (!dirs.hasPhaseTwoCredential(orgId))
        throw unauthorized(session, new NotAuthorizedException("Invalid bearer token", "Bearer"));
      try {
        phasetwo.verifyPermissions(ctx);
      } catch (NotAuthorizedException e) {
        throw unauthorized(session, e);
      }
    }
    seen(ctx, null);
  }

  /**
   * A refused credential on WorkOS's URL answers as WorkOS does ({@code
   * workos-okta-scim-files.json}): SCIM's error with {@code detail} "Unauthorized" and the status as
   * a string, which Okta's SCIM 2.0 SPEC test requires (D-114). Phase Two's URL keeps Phase Two's
   * answer.
   */
  static NotAuthorizedException unauthorized(KeycloakSession session, NotAuthorizedException e) {
    if (!(session.getAttribute(WorkOSScimResource.BASE_ATTRIBUTE) instanceof String)) return e;
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("schemas", List.of("urn:ietf:params:scim:api:messages:2.0:Error"));
    body.put("detail", "Unauthorized");
    body.put("status", "401");
    return new NotAuthorizedException(
        Response.status(401)
            .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
            .type(WorkOSScimResource.SCIM)
            .entity(body)
            .build());
  }

  /**
   * WorkOS could not check a migrated directory's token (plan §7.3): 503, so the IdP retries later
   * rather than taking the token for a wrong one. SCIM's error body on either URL.
   */
  static ServiceUnavailableException unavailable(KeycloakSession session) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("schemas", List.of("urn:ietf:params:scim:api:messages:2.0:Error"));
    body.put("detail", "The token could not be checked; try again later");
    body.put("status", "503");
    return new ServiceUnavailableException(
        Response.status(503)
            .header(HttpHeaders.RETRY_AFTER, "60")
            .type(WorkOSScimResource.SCIM)
            .entity(body)
            .build());
  }

  private static final String BEARER = "Bearer ";

  /**
   * Records a request on the organization's directory; a successful write ({@code response} 2xx)
   * links it. Returns the response.
   */
  private Response seen(OrganizationScimContext ctx, Response response) {
    boolean write = response != null;
    if (write && response.getStatus() / 100 != 2) return response;
    KeycloakSession session = ctx.getSession();
    String agent = session.getContext().getRequestHeaders().getHeaderString("User-Agent");
    new Directories(new Ctx(session, ctx.getRealm())).seen(ctx.getOrganizationId(), agent, write);
    return response;
  }

  // users: the IdP sees scim_user_… ids only (plan §5.3.1, ScimIds)

  @Override
  public Response createUser(OrganizationScimContext ctx, User request) {
    return seen(ctx, users(ctx).create(ctx, request));
  }

  @Override
  public Response listUsers(
      OrganizationScimContext ctx, ScimFilter filter, Integer first, Integer max) {
    Response byExternalId = users(ctx).listByExternalId(ctx, filter, first, max);
    if (byExternalId != null) return byExternalId;
    return ScimIds.outbound(ctx, phasetwo.listUsers(ctx, filter, first, max));
  }

  @Override
  public Response findUser(OrganizationScimContext ctx, String id) {
    String userId = ScimIds.inbound(ctx, id);
    if (userId == null) return notFound();
    return ScimIds.outbound(ctx, phasetwo.findUser(ctx, userId));
  }

  @Override
  public Response updateUser(OrganizationScimContext ctx, String id, User request) {
    String userId = ScimIds.inbound(ctx, id);
    if (userId == null) return notFound();
    return seen(ctx, users(ctx).update(ctx, userId, request));
  }

  @Override
  public Response patchUser(OrganizationScimContext ctx, String id, PatchRequest request) {
    String userId = ScimIds.inbound(ctx, id);
    if (userId == null) return notFound();
    return seen(ctx, users(ctx).patch(ctx, userId, request));
  }

  /**
   * keycloak-scim-server 1.10.0.2: what Metatavu stores for this context, from its protected
   * {@code metadataController}.
   */
  private ScimUsers users(OrganizationScimContext ctx) {
    return new ScimUsers(phasetwo, metadataController.getUserAttributes(ctx));
  }

  @Override
  public Response deleteUser(OrganizationScimContext ctx, String id) {
    String userId = ScimIds.inbound(ctx, id);
    if (userId == null) return notFound();
    return seen(ctx, users(ctx).delete(ctx, userId));
  }

  /** Metatavu's answer for a user it cannot find, for a SCIM id no directory user has. */
  private static Response notFound() {
    return ScimErrors.notFound("User not found");
  }

  // groups: TwerkOS's directory groups, not Phase Two's organization roles (D-1, ScimGroups).
  // keycloak-orgs 0.210: Phase Two's server would answer them from the roles (PR 544)

  @Override
  public Response createGroup(OrganizationScimContext ctx, Group request) {
    return seen(ctx, new ScimGroups(ctx).create(request));
  }

  @Override
  public Response listGroups(
      OrganizationScimContext ctx,
      ScimFilter filter,
      int first,
      int max,
      AttributeSelection selection) {
    return new ScimGroups(ctx).list(filter, first, max, selection);
  }

  @Override
  public Response findGroup(OrganizationScimContext ctx, String id, AttributeSelection selection) {
    return new ScimGroups(ctx).find(id, selection);
  }

  @Override
  public Response updateGroup(OrganizationScimContext ctx, String id, Group request) {
    return seen(ctx, new ScimGroups(ctx).update(id, request));
  }

  @Override
  public Response patchGroup(
      OrganizationScimContext ctx, String id, PatchRequest request, AttributeSelection selection) {
    return seen(ctx, new ScimGroups(ctx).patch(id, request, selection));
  }

  @Override
  public Response deleteGroup(OrganizationScimContext ctx, String id) {
    return seen(ctx, new ScimGroups(ctx).delete(id));
  }

  // metadata

  @Override
  public Response getServiceProviderConfig(OrganizationScimContext ctx) {
    return phasetwo.getServiceProviderConfig(ctx);
  }

  @Override
  public Response listResourceTypes(OrganizationScimContext ctx) {
    return phasetwo.listResourceTypes(ctx);
  }

  @Override
  public Response findResourceType(OrganizationScimContext ctx, String id) {
    return phasetwo.findResourceType(ctx, id);
  }

  @Override
  public Response listSchemas(OrganizationScimContext ctx) {
    return phasetwo.listSchemas(ctx);
  }

  @Override
  public Response findSchema(OrganizationScimContext ctx, String id) {
    return phasetwo.findSchema(ctx, id);
  }
}
