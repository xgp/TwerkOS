package io.phasetwo.keycloak.workos.scim;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import fi.metatavu.keycloak.scim.server.ScimResources;
import fi.metatavu.keycloak.scim.server.model.Group;
import fi.metatavu.keycloak.scim.server.model.PatchRequest;
import fi.metatavu.keycloak.scim.server.model.User;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.util.LinkedHashMap;
import java.util.Map;
import org.keycloak.models.KeycloakSession;
import org.keycloak.services.resource.RealmResourceProvider;

/**
 * WorkOS's SCIM URL {@code /scim/v2.0/{segment}/...} (Directory Sync plan §5.2), reached through
 * {@code WorkOSRootPathFilter} and {@code WorkOSRoot#scim}. Each endpoint calls the matching
 * organization endpoint of Metatavu's {@link ScimResources} with the segment as its organization
 * ID, so both URLs run the same code: {@link TwerkOSScimServer} resolves the segment and builds the
 * context on this URL ({@link #BASE_ATTRIBUTE}).
 *
 * <p>keycloak-scim-server 1.10.0.2: the paths, parameters and defaults copy {@code ScimResources}'
 * {@code v2/organizations/{organizationId}/...} methods; re-read them on a version bump.
 */
public class WorkOSScimResource {
  /**
   * SCIM's media type. The write endpoints take {@code application/json} too, as WorkOS does: Okta's
   * SCIM 2.0 SPEC test file sends its creates with it (P6.3, D-114).
   */
  static final String SCIM = "application/scim+json";

  /**
   * Session attribute naming the base path {@code scim/v2.0/{segment}/} of a request that came in
   * on WorkOS's URL. A session attribute, so no client can set it.
   */
  public static final String BASE_ATTRIBUTE = "workos.scim-base";

  /** Reads user bodies as the JAX-RS reader did: attributes {@link User} has no field for ignored. */
  private static final ObjectMapper USERS =
      Json.MAPPER.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

  private final KeycloakSession session;
  private final String segment;
  private final ScimResources scim;

  public WorkOSScimResource(KeycloakSession session, String segment) {
    this.session = session;
    this.segment = segment;
    // keycloak-scim-server 1.10.0.2: ScimResources' constructor is package-private; its realm
    // resource provider (id "scim") makes one for this session
    this.scim =
        (ScimResources) session.getProvider(RealmResourceProvider.class, "scim").getResource();
    session.setAttribute(BASE_ATTRIBUTE, "scim/v2.0/" + segment + "/");
  }

  private UriInfo uriInfo() {
    return session.getContext().getUri();
  }

  // users

  @POST
  @Path("Users")
  @Consumes({SCIM, MediaType.APPLICATION_JSON})
  @Produces(SCIM)
  public Response createUser(Map<String, Object> body) {
    Response big = tooLarge();
    if (big != null) return big;
    return scim.createOrganizationUser(session, segment, user(body));
  }

  /**
   * A user body read as JSON and kept for {@link ScimUsers} ({@link ScimUsers#BODY_ATTRIBUTE}), which
   * checks its JSON types as WorkOS does once the request is authenticated (D-108). A body that
   * does not convert to Metatavu's {@link User} (an {@code emails} object, say) passes an empty
   * user on, marked {@link ScimUsers#UNREADABLE_ATTRIBUTE}, for {@link ScimUsers} to refuse.
   */
  private User user(Map<String, Object> body) {
    if (body == null) return null;
    session.setAttribute(ScimUsers.BODY_ATTRIBUTE, body);
    // read-only, and its times would have to parse
    Map<String, Object> copy = new LinkedHashMap<>(body);
    copy.remove("meta");
    try {
      return USERS.convertValue(copy, User.class);
    } catch (IllegalArgumentException e) {
      session.setAttribute(ScimUsers.UNREADABLE_ATTRIBUTE, Boolean.TRUE);
      return new User();
    }
  }

  @GET
  @Path("Users")
  @Produces(SCIM)
  public Response listUsers(
      @QueryParam("filter") String filter,
      @QueryParam("startIndex") @DefaultValue("1") Integer startIndex,
      @QueryParam("count") @DefaultValue("100") Integer count) {
    return scim.listOrganizationUsers(session, segment, filter, startIndex, count);
  }

  @GET
  @Path("Users/{id}")
  @Produces(SCIM)
  public Response findUser(@PathParam("id") String id) {
    return scim.findOrganizationUser(session, id, segment);
  }

  @PUT
  @Path("Users/{id}")
  @Consumes({SCIM, MediaType.APPLICATION_JSON})
  @Produces(SCIM)
  public Response updateUser(@PathParam("id") String id, Map<String, Object> body) {
    Response big = tooLarge();
    if (big != null) return big;
    return scim.updateOrganizationUser(session, id, segment, user(body));
  }

  @PATCH
  @Path("Users/{id}")
  @Consumes({SCIM, MediaType.APPLICATION_JSON})
  @Produces(SCIM)
  public Response patchUser(@PathParam("id") String id, PatchRequest body) {
    Response big = tooLarge();
    if (big != null) return big;
    return scim.patchOrganizationUser(session, id, segment, body);
  }

  @DELETE
  @Path("Users/{id}")
  @Produces(SCIM)
  public Response deleteUser(@PathParam("id") String id) {
    return scim.deleteOrganizationUser(session, segment, id);
  }

  // groups

  @POST
  @Path("Groups")
  @Consumes({SCIM, MediaType.APPLICATION_JSON})
  @Produces(SCIM)
  public Response createGroup(Map<String, Object> body) {
    Response big = tooLarge();
    if (big != null) return big;
    return scim.createOrganizationGroup(session, segment, group(body));
  }

  /**
   * keycloak-scim-server 1.10.0.2: its {@link Group} drops {@code externalId}; the body is read as
   * JSON here and kept for {@link ScimGroups} ({@link ScimGroups#BODY_ATTRIBUTE}, D-98).
   */
  private Group group(Map<String, Object> body) {
    if (body == null) return null;
    session.setAttribute(ScimGroups.BODY_ATTRIBUTE, body);
    // read-only, and its times would have to parse
    Map<String, Object> copy = new LinkedHashMap<>(body);
    copy.remove("meta");
    try {
      return Json.MAPPER.convertValue(copy, Group.class);
    } catch (IllegalArgumentException e) {
      // a members value that is no array of objects: ScimGroups refuses it from the kept body
      return new Group();
    }
  }

  /**
   * WorkOS refuses a request body over 2,000 KB with a bare 413 ({@code
   * workos-scim-requirements.json}, D-110), before it looks at the token. Read from {@code
   * Content-Length}, which the IdPs send; JAX-RS has read the body by then, within Quarkus's own
   * limit.
   */
  static final long MAX_BODY = 2000L * 1024;

  private Response tooLarge() {
    long length = session.getContext().getRequestHeaders().getLength();
    if (length <= MAX_BODY) return null;
    return Response.status(413)
        .type(MediaType.APPLICATION_JSON_TYPE)
        .entity(Map.of("message", "Payload Too Large"))
        .build();
  }

  @GET
  @Path("Groups")
  @Produces(SCIM)
  public Response listGroups(
      @QueryParam("filter") String filter,
      @QueryParam("startIndex") @DefaultValue("1") int startIndex,
      @QueryParam("count") @DefaultValue("100") int count,
      @QueryParam("attributes") String attributes,
      @QueryParam("excludedAttributes") String excludedAttributes) {
    return scim.listOrganizationGroups(
        session, segment, filter, startIndex, count, attributes, excludedAttributes);
  }

  @GET
  @Path("Groups/{id}")
  @Produces(SCIM)
  public Response findGroup(
      @PathParam("id") String id,
      @QueryParam("attributes") String attributes,
      @QueryParam("excludedAttributes") String excludedAttributes) {
    return scim.findOrganizationGroup(session, segment, id, attributes, excludedAttributes);
  }

  @PUT
  @Path("Groups/{id}")
  @Consumes({SCIM, MediaType.APPLICATION_JSON})
  @Produces(SCIM)
  public Response updateGroup(@PathParam("id") String id, Map<String, Object> body) {
    Response big = tooLarge();
    if (big != null) return big;
    return scim.updateOrganizationGroup(session, id, segment, group(body));
  }

  @PATCH
  @Path("Groups/{id}")
  @Consumes({SCIM, MediaType.APPLICATION_JSON})
  @Produces(SCIM)
  public Response patchGroup(
      @PathParam("id") String id, @QueryParam("attributes") String attributes, PatchRequest body) {
    Response big = tooLarge();
    if (big != null) return big;
    return scim.patchOrganizationGroup(session, id, segment, attributes, body);
  }

  @DELETE
  @Path("Groups/{id}")
  public Response deleteGroup(@PathParam("id") String id) {
    return scim.deleteOrganizationGroup(session, segment, id);
  }

  // metadata

  @GET
  @Path("ResourceTypes")
  @Produces(SCIM)
  public Response listResourceTypes() {
    return scim.listOrganizationResourceTypes(session, uriInfo(), segment);
  }

  @GET
  @Path("ResourceTypes/{id}")
  @Produces(SCIM)
  public Response findResourceType(@PathParam("id") String id) {
    return scim.findOrganizationResourceType(session, segment, id);
  }

  @GET
  @Path("Schemas")
  @Produces(SCIM)
  public Response listSchemas() {
    return scim.listOrganizationSchemas(session, segment, uriInfo());
  }

  @GET
  @Path("Schemas/{id}")
  @Produces(SCIM)
  public Response findSchema(@PathParam("id") String id) {
    return scim.findOrganizationSchema(session, segment, id);
  }

  @GET
  @Path("ServiceProviderConfig")
  @Produces(SCIM)
  public Response serviceProviderConfig() {
    return scim.getOrganizationServiceProviderConfig(session, segment, uriInfo());
  }
}
