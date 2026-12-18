package io.phasetwo.keycloak.workos.scim;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.core.type.TypeReference;
import fi.metatavu.keycloak.scim.server.model.Meta;
import fi.metatavu.keycloak.scim.server.model.User;
import fi.metatavu.keycloak.scim.server.model.UserEmailsInner;
import fi.metatavu.keycloak.scim.server.model.UsersList;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimContext;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.DirectoryUsers;
import io.phasetwo.keycloak.workos.core.migration.ScimIdMapping;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SCIM user ids (Directory Sync plan §5.3.1). The IdP sees only {@code scim_user_…} ids: every user
 * in a response gets its directory user's SCIM id and a {@code meta} rebuilt from the row, and an
 * incoming {@code /Users/{id}} is translated back to the Keycloak user ID before Phase Two's code
 * runs. keycloak-scim-server 1.10.0.2: the entities of Metatavu's user responses are its {@link
 * User} and {@link UsersList} objects, not yet serialised, so they are rewritten in place.
 */
final class ScimIds {
  private ScimIds() {}

  /**
   * The Keycloak user ID for an incoming id: a {@code scim_user_…} id of this directory, or null
   * when it names none. Any other id is passed on as it is: a client that provisioned through
   * Phase Two's URL before TwerkOS stored Keycloak IDs, and Metatavu scopes them to the
   * organization itself (D-91). A user the IdP deleted is not found by either (D-94). A migrated
   * directory's {@code scim_user_…} id that no row has yet is first read from WorkOS ({@link
   * ScimIdMapping#resolve}, D-121).
   */
  static String inbound(OrganizationScimContext ctx, String id) {
    if (id == null) return null;
    DirectoryUsers users = users(ctx);
    if (!id.startsWith(DirectoryUsers.SCIM_PREFIX + "_")) {
      return removed(users.byUser(ctx.getOrganizationId(), id)) ? null : id;
    }
    WosDirectoryUserEntity e = users.byScimId(ctx.getOrganizationId(), id);
    // a migrated directory's id WorkOS gave the IdP, not mapped yet (plan §7.3, D-121)
    if (e == null
        && new ScimIdMapping(new Ctx(ctx.getSession(), ctx.getRealm()))
            .resolve(ctx.getOrganizationId(), id, true))
      e = users.byScimId(ctx.getOrganizationId(), id);
    return e == null || removed(e) ? null : e.getUserId();
  }

  static boolean removed(WosDirectoryUserEntity e) {
    return e != null && DirectoryUsers.REMOVED.equals(e.getState());
  }

  /**
   * Every user in a response named by its SCIM id, with {@code meta}, {@code active} and the location
   * rebuilt and the IdP's {@code userName} and {@code emails} from {@code RAW} (D-109); a list leaves
   * out the users the IdP deleted (D-94).
   */
  static Response outbound(OrganizationScimContext ctx, Response r) {
    Object entity = r.getEntity();
    if (entity instanceof User u) {
      URI location = rewrite(ctx, u);
      Response.ResponseBuilder b = Response.fromResponse(r).entity(u);
      // keycloak-scim-server 1.10.0.2: the create's Location doubles "v2/"
      if (r.getLocation() != null && location != null) b.location(location);
      return b.build();
    }
    if (entity instanceof UsersList list) {
      DirectoryUsers users = users(ctx);
      List<User> all = list.getResources() == null ? List.of() : list.getResources();
      List<User> kept = new ArrayList<>();
      for (User u : all) {
        if (u != null && removed(users.byUser(ctx.getOrganizationId(), u.getId()))) continue;
        rewrite(ctx, u);
        kept.add(u);
      }
      int dropped = all.size() - kept.size();
      Integer total = list.getTotalResults();
      Integer perPage = list.getItemsPerPage();
      if (dropped > 0) {
        // keycloak-scim-server 1.10.0.2 counts them; the page's own count is exact, the total is
        // short by the deleted users on other pages
        perPage = kept.size();
        if (total != null) total = Math.max(kept.size(), total - dropped);
      }
      return Response.fromResponse(r)
          .entity(listJson(total, kept, list.getStartIndex(), perPage))
          .build();
    }
    return r;
  }

  static final String LIST_RESPONSE = "urn:ietf:params:scim:api:messages:2.0:ListResponse";

  /**
   * A user list as WorkOS answers it ({@code workos-okta-scim-files.json}): RFC 7644's {@code
   * schemas}, which keycloak-scim-server 1.10.0.2's {@link UsersList} has no field for and Okta's
   * SCIM 2.0 SPEC test requires (D-114), and WorkOS's key order.
   */
  private static Map<String, Object> listJson(
      Integer total, List<User> resources, Integer startIndex, Integer itemsPerPage) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("schemas", List.of(LIST_RESPONSE));
    out.put("totalResults", total == null ? resources.size() : total);
    out.put("Resources", resources);
    out.put("startIndex", startIndex == null ? 1 : startIndex);
    out.put("itemsPerPage", itemsPerPage == null ? resources.size() : itemsPerPage);
    return out;
  }

  /** Rewrites one user; returns its location, or null when it has no id. */
  private static URI rewrite(OrganizationScimContext ctx, User u) {
    if (u == null || u.getId() == null) return null;
    WosDirectoryUserEntity e = users(ctx).ensure(ctx.getOrganizationId(), u.getId(), null, null);
    if (e == null) return null;
    u.setId(e.getScimId());
    // D-3: the Keycloak user stays enabled; the IdP sees its own active, as on WorkOS
    u.setActive(DirectoryUsers.ACTIVE.equals(e.getState()));
    // the IdP's own userName and emails, as WorkOS echoes them: Metatavu's copy is named by the
    // email and has no emails of its own (D-108, D-109)
    if (e.getRaw() != null) {
      Map<String, Object> raw = Json.read(e.getRaw());
      if (raw.get("userName") instanceof String name) u.setUserName(name);
      if (raw.get("emails") instanceof List<?> emails) {
        try {
          u.setEmails(Json.MAPPER.convertValue(emails, EMAILS));
        } catch (IllegalArgumentException ex) {
          // an entry Metatavu's model cannot hold: its own emails stay
        }
      }
    }
    URI location = ctx.getServerBaseUri().resolve("Users/" + e.getScimId());
    IsoMeta meta = new IsoMeta();
    meta.setResourceType("User");
    meta.setCreated(e.getCreatedAt() == null ? null : new Date(e.getCreatedAt()));
    meta.setLastModified(e.getUpdatedAt() == null ? null : new Date(e.getUpdatedAt()));
    meta.setLocation(location);
    u.setMeta(meta);
    return location;
  }

  private static final TypeReference<List<UserEmailsInner>> EMAILS = new TypeReference<>() {};

  private static DirectoryUsers users(OrganizationScimContext ctx) {
    return new DirectoryUsers(new Ctx(ctx.getSession(), ctx.getRealm()));
  }

  /**
   * Metatavu's {@link Meta} with its times written as WorkOS writes them, ISO 8601 with
   * milliseconds in UTC ({@code 2026-12-17T17:19:38.681Z}), not epoch numbers.
   */
  static final class IsoMeta extends Meta {
    static final String ISO = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'";

    @Override
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = ISO, timezone = "UTC")
    public Date getCreated() {
      return super.getCreated();
    }

    @Override
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = ISO, timezone = "UTC")
    public Date getLastModified() {
      return super.getLastModified();
    }
  }
}
