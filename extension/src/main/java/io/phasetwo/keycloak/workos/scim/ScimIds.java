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
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.ArrayList;
import java.util.Date;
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
   * organization itself (D-91). A user the IdP deleted is not found by either (D-94).
   */
  static String inbound(OrganizationScimContext ctx, String id) {
    if (id == null) return null;
    DirectoryUsers users = users(ctx);
    if (!id.startsWith(DirectoryUsers.SCIM_PREFIX + "_")) {
      return removed(users.byUser(ctx.getOrganizationId(), id)) ? null : id;
    }
    WosDirectoryUserEntity e = users.byScimId(ctx.getOrganizationId(), id);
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
    if (entity instanceof UsersList list && list.getResources() != null) {
      DirectoryUsers users = users(ctx);
      List<User> kept = new ArrayList<>();
      for (User u : list.getResources()) {
        if (u != null && removed(users.byUser(ctx.getOrganizationId(), u.getId()))) continue;
        rewrite(ctx, u);
        kept.add(u);
      }
      int dropped = list.getResources().size() - kept.size();
      if (dropped > 0) {
        // keycloak-scim-server 1.10.0.2 counts them; the page's own count is exact, the total is
        // short by the deleted users on other pages
        list.setResources(kept);
        list.setItemsPerPage(kept.size());
        if (list.getTotalResults() != null)
          list.setTotalResults(Math.max(kept.size(), list.getTotalResults() - dropped));
      }
      return Response.fromResponse(r).entity(list).build();
    }
    return r;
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
