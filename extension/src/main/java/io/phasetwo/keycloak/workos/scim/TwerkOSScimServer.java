package io.phasetwo.keycloak.workos.scim;

import fi.metatavu.keycloak.scim.server.attributes.AttributeSelection;
import fi.metatavu.keycloak.scim.server.filter.ScimFilter;
import fi.metatavu.keycloak.scim.server.model.Group;
import fi.metatavu.keycloak.scim.server.model.PatchRequest;
import fi.metatavu.keycloak.scim.server.model.User;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimContext;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServer;
import jakarta.ws.rs.core.Response;
import org.keycloak.models.KeycloakSession;

/**
 * Directory Sync's organization SCIM server (plan §5.1). keycloak-scim-server 1.10.0.2: every SCIM
 * endpoint is a public method of {@link OrganizationScimServer}, called by {@code ScimResources}.
 *
 * <p>For now every method is Phase Two's (keycloak-orgs 0.211), so a TwerkOS server answers SCIM
 * exactly as Phase Two's does. Later phases replace them one by one: the segment lookup and the
 * token check, the user methods (ids, PATCH, directory users) and the group methods (D-1).
 */
public class TwerkOSScimServer extends OrganizationScimServer {

  private final OrganizationScimServer phasetwo;

  public TwerkOSScimServer(OrganizationScimServer phasetwo) {
    this.phasetwo = phasetwo;
  }

  @Override
  public OrganizationScimContext getScimContext(KeycloakSession session, String segment) {
    return phasetwo.getScimContext(session, segment);
  }

  @Override
  public void verifyPermissions(OrganizationScimContext ctx) {
    phasetwo.verifyPermissions(ctx);
  }

  // users

  @Override
  public Response createUser(OrganizationScimContext ctx, User request) {
    return phasetwo.createUser(ctx, request);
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
    return phasetwo.updateUser(ctx, id, request);
  }

  @Override
  public Response patchUser(OrganizationScimContext ctx, String id, PatchRequest request) {
    return phasetwo.patchUser(ctx, id, request);
  }

  @Override
  public Response deleteUser(OrganizationScimContext ctx, String id) {
    return phasetwo.deleteUser(ctx, id);
  }

  // groups (Phase Two: the organization's roles)

  @Override
  public Response createGroup(OrganizationScimContext ctx, Group request) {
    return phasetwo.createGroup(ctx, request);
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
    return phasetwo.updateGroup(ctx, id, request);
  }

  @Override
  public Response patchGroup(
      OrganizationScimContext ctx, String id, PatchRequest request, AttributeSelection selection) {
    return phasetwo.patchGroup(ctx, id, request, selection);
  }

  @Override
  public Response deleteGroup(OrganizationScimContext ctx, String id) {
    return phasetwo.deleteGroup(ctx, id);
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
