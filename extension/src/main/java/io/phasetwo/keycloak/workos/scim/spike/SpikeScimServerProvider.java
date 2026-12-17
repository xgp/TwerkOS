package io.phasetwo.keycloak.workos.scim.spike;

import fi.metatavu.keycloak.scim.server.attributes.AttributeSelection;
import fi.metatavu.keycloak.scim.server.filter.ScimFilter;
import fi.metatavu.keycloak.scim.server.model.Group;
import fi.metatavu.keycloak.scim.server.model.PatchRequest;
import fi.metatavu.keycloak.scim.server.model.User;
import fi.metatavu.keycloak.scim.server.model.UsersList;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimContext;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServer;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import io.phasetwo.service.scim.PhasetwoOrganizationScimServerProvider;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * Directory Sync plan Phase 0.4–0.5 spike. Delegates to Phase Two's server and checks that
 * TwerkOS can (a) resolve a URL segment that is not an organization id, (b) replace the
 * authentication check, (c) translate user ids both ways in every user response. Not for main.
 */
public class SpikeScimServerProvider extends PhasetwoOrganizationScimServerProvider {

  /** Organization attribute holding the segment the spike resolves (a directory's external_key). */
  public static final String SEGMENT_ATTRIBUTE = "workos.directory.external_key";

  /** A bearer token the spike accepts without the configured secret. */
  public static final String SPIKE_TOKEN = "spike-token";

  static final String PREFIX = "directory_user_";

  public SpikeScimServerProvider(KeycloakSession session) {
    super(session);
  }

  @Override
  public OrganizationScimServer getScimServer(KeycloakSession session) {
    final OrganizationScimServer phasetwo = super.getScimServer(session);
    return new OrganizationScimServer() {

      @Override
      public OrganizationScimContext getScimContext(KeycloakSession s, String segment) {
        return phasetwo.getScimContext(s, resolveSegment(s, segment));
      }

      @Override
      public void verifyPermissions(OrganizationScimContext ctx) {
        String auth =
            ctx.getSession()
                .getContext()
                .getRequestHeaders()
                .getHeaderString(HttpHeaders.AUTHORIZATION);
        if (("Bearer " + SPIKE_TOKEN).equals(auth)) return;
        super.verifyPermissions(ctx);
      }

      @Override
      public Response createUser(OrganizationScimContext ctx, User req) {
        return outbound(ctx, super.createUser(ctx, req));
      }

      @Override
      public Response updateUser(OrganizationScimContext ctx, String id, User req) {
        return outbound(ctx, super.updateUser(ctx, inbound(id), req));
      }

      @Override
      public Response patchUser(OrganizationScimContext ctx, String id, PatchRequest req) {
        return outbound(ctx, super.patchUser(ctx, inbound(id), req));
      }

      @Override
      public Response listUsers(
          OrganizationScimContext ctx, ScimFilter filter, Integer first, Integer max) {
        return outbound(ctx, super.listUsers(ctx, filter, first, max));
      }

      @Override
      public Response findUser(OrganizationScimContext ctx, String id) {
        return outbound(ctx, super.findUser(ctx, inbound(id)));
      }

      @Override
      public Response deleteUser(OrganizationScimContext ctx, String id) {
        return super.deleteUser(ctx, inbound(id));
      }

      @Override
      public Response createGroup(OrganizationScimContext ctx, Group req) {
        return phasetwo.createGroup(ctx, req);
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
      public Response findGroup(
          OrganizationScimContext ctx, String id, AttributeSelection selection) {
        return phasetwo.findGroup(ctx, id, selection);
      }

      @Override
      public Response updateGroup(OrganizationScimContext ctx, String id, Group req) {
        return phasetwo.updateGroup(ctx, id, req);
      }

      @Override
      public Response patchGroup(
          OrganizationScimContext ctx, String id, PatchRequest req, AttributeSelection selection) {
        return phasetwo.patchGroup(ctx, id, req, selection);
      }

      @Override
      public Response deleteGroup(OrganizationScimContext ctx, String id) {
        return phasetwo.deleteGroup(ctx, id);
      }
    };
  }

  static String resolveSegment(KeycloakSession s, String segment) {
    RealmModel realm = s.getContext().getRealm();
    OrganizationProvider orgs = s.getProvider(OrganizationProvider.class);
    if (orgs.getOrganizationById(realm, segment) != null) return segment;
    return orgs.searchForOrganizationStream(
            realm, Map.of(SEGMENT_ATTRIBUTE, segment), 0, 2, Optional.empty(), true)
        .map(OrganizationModel::getId)
        .findFirst()
        .orElse(segment);
  }

  static String inbound(String id) {
    return id != null && id.startsWith(PREFIX) ? id.substring(PREFIX.length()) : id;
  }

  static Response outbound(OrganizationScimContext ctx, Response r) {
    Object e = r.getEntity();
    if (e instanceof User u) {
      rewrite(u);
      Response.ResponseBuilder b = Response.fromResponse(r).entity(u);
      if (r.getLocation() != null) {
        b.location(ctx.getServerBaseUri().resolve("v2/Users/" + u.getId()));
      }
      return b.build();
    }
    if (e instanceof UsersList list && list.getResources() != null) {
      list.getResources().forEach(SpikeScimServerProvider::rewrite);
      return Response.fromResponse(r).entity(list).build();
    }
    return r;
  }

  static void rewrite(User u) {
    if (u.getId() == null || u.getId().startsWith(PREFIX)) return;
    String kc = u.getId();
    u.setId(PREFIX + kc);
    if (u.getMeta() != null && u.getMeta().getLocation() != null) {
      String loc = u.getMeta().getLocation().toString();
      u.getMeta().setLocation(URI.create(loc.replace(kc, u.getId())));
    }
  }
}
