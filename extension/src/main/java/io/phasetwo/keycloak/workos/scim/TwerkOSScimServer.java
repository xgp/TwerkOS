package io.phasetwo.keycloak.workos.scim;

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
import io.phasetwo.service.model.OrganizationProvider;
import io.phasetwo.service.scim.PhasetwoOrganizationScimContext;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * Directory Sync's organization SCIM server (plan §5.1). keycloak-scim-server 1.10.0.2: every SCIM
 * endpoint is a public method of {@link OrganizationScimServer}, called by {@code ScimResources}.
 *
 * <p>{@link #getScimContext} resolves WorkOS's URL segment, and each authenticated request and
 * successful write is recorded on the directory ({@code core/Directories}); otherwise every method
 * is still Phase Two's (keycloak-orgs 0.211). Later phases replace them one by one: the token check,
 * the user methods (ids, PATCH, directory users) and the group methods (D-1).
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
      // keycloak-scim-server 1.10.0.2: EXTERNAL without a secret or JWKS fails validateConfig; a
      // directory made in TwerkOS has none until its first token, and WorkOS answers 401 (D-88)
      if (new Directories(new Ctx(session)).withoutCredential(orgId))
        throw new NotAuthorizedException("This directory has no token yet", "Bearer");
      throw e;
    }
    // keycloak-orgs 0.211: Phase Two's server returns its own context, whose base URI is the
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

  static String resolve(KeycloakSession session, String segment) {
    RealmModel realm = session.getContext().getRealm();
    if (realm == null || segment == null) return segment;
    if (session.getProvider(OrganizationProvider.class).getOrganizationById(realm, segment) != null)
      return segment;
    String orgId = new Directories(new Ctx(session)).orgIdForKey(segment);
    return orgId != null ? orgId : segment;
  }

  /**
   * Phase Two's check; then the request is recorded on the directory, which fills its keys on the
   * first authenticated request (plan §5.5).
   */
  @Override
  public void verifyPermissions(OrganizationScimContext ctx) {
    phasetwo.verifyPermissions(ctx);
    seen(ctx, null);
  }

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

  // users

  @Override
  public Response createUser(OrganizationScimContext ctx, User request) {
    return seen(ctx, phasetwo.createUser(ctx, request));
  }

  @Override
  public Response listUsers(
      OrganizationScimContext ctx, ScimFilter filter, Integer first, Integer max) {
    return phasetwo.listUsers(ctx, filter, first, max);
  }

  @Override
  public Response findUser(OrganizationScimContext ctx, String id) {
    return phasetwo.findUser(ctx, id);
  }

  @Override
  public Response updateUser(OrganizationScimContext ctx, String id, User request) {
    return seen(ctx, phasetwo.updateUser(ctx, id, request));
  }

  @Override
  public Response patchUser(OrganizationScimContext ctx, String id, PatchRequest request) {
    return seen(ctx, phasetwo.patchUser(ctx, id, request));
  }

  @Override
  public Response deleteUser(OrganizationScimContext ctx, String id) {
    return seen(ctx, phasetwo.deleteUser(ctx, id));
  }

  // groups (Phase Two: the organization's roles)

  @Override
  public Response createGroup(OrganizationScimContext ctx, Group request) {
    return seen(ctx, phasetwo.createGroup(ctx, request));
  }

  @Override
  public Response listGroups(
      OrganizationScimContext ctx,
      ScimFilter filter,
      int first,
      int max,
      AttributeSelection selection) {
    return phasetwo.listGroups(ctx, filter, first, max, selection);
  }

  @Override
  public Response findGroup(OrganizationScimContext ctx, String id, AttributeSelection selection) {
    return phasetwo.findGroup(ctx, id, selection);
  }

  @Override
  public Response updateGroup(OrganizationScimContext ctx, String id, Group request) {
    return seen(ctx, phasetwo.updateGroup(ctx, id, request));
  }

  @Override
  public Response patchGroup(
      OrganizationScimContext ctx, String id, PatchRequest request, AttributeSelection selection) {
    return seen(ctx, phasetwo.patchGroup(ctx, id, request, selection));
  }

  @Override
  public Response deleteGroup(OrganizationScimContext ctx, String id) {
    return seen(ctx, phasetwo.deleteGroup(ctx, id));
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
