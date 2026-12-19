package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.DirectoryGroups;
import io.phasetwo.keycloak.workos.core.DirectoryUsers;
import io.phasetwo.keycloak.workos.core.Invitations;
import io.phasetwo.keycloak.workos.core.Members;
import io.phasetwo.keycloak.workos.core.Orgs;
import io.phasetwo.keycloak.workos.core.Roles;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEventEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.utils.KeycloakModelUtils;

/**
 * The live sync (plan Phase 3): follows the WorkOS Events API from {@code EVENT_RANGE_START}, oldest
 * first, with the {@code after} cursor. Each event is applied in a transaction of its own, with its
 * {@code WOS_MIGRATION_EVENT} row and the cursor committed alongside, so a restart neither loses nor
 * repeats one. Handlers re-read the object from WorkOS rather than trusting the payload; a 404 on
 * the re-read means the object is gone.
 *
 * <p>WorkOS creates events asynchronously, a few seconds after the write and not always in write
 * order (D-70): once a minute the sync also reads the last two minutes with {@code range_start} and
 * applies any event it has not recorded. A handler failure holds the cursor at that event; after
 * five attempts the migration goes to {@code failed} with the event named.
 */
@JBossLog
public final class EventSync {
  public static final List<String> EVENTS =
      List.of(
          "user.created",
          "user.updated",
          "user.deleted",
          "organization.created",
          "organization.updated",
          "organization.deleted",
          "organization_domain.created",
          "organization_domain.updated",
          "organization_domain.deleted",
          "organization_domain.verified",
          "organization_domain.verification_failed",
          "organization_membership.created",
          "organization_membership.updated",
          "organization_membership.deleted",
          "role.created",
          "role.updated",
          "role.deleted",
          "organization_role.created",
          "organization_role.updated",
          "organization_role.deleted",
          "permission.created",
          "permission.updated",
          "permission.deleted",
          "invitation.created",
          "invitation.accepted",
          "invitation.revoked",
          "invitation.resent",
          "connection.activated",
          "connection.deactivated",
          "connection.deleted",
          // Directory Sync (plan §7.2); WorkOS takes all of these names in one filter (D-118)
          "dsync.activated",
          "dsync.deleted",
          "dsync.user.created",
          "dsync.user.updated",
          "dsync.user.deleted",
          "dsync.group.created",
          "dsync.group.updated",
          "dsync.group.deleted",
          "dsync.group.user_added",
          "dsync.group.user_removed");

  public static final int MAX_ATTEMPTS = 5;
  static final long RESCAN_EVERY_MS = 60_000;
  static final long RESCAN_WINDOW_MS = 120_000;

  private EventSync() {}

  /** One poll (and, when due, the rescan) for one environment. */
  public static void poll(KeycloakSessionFactory factory, String realmId) {
    String[] cursor = new String[1];
    Long[] rangeStart = new Long[1];
    boolean[] rescan = {false};
    boolean[] go = {false};
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          Ctx ctx = new Ctx(s, s.realms().getRealm(realmId));
          WosMigrationEntity m = ctx.em.find(WosMigrationEntity.class, realmId);
          if (m == null
              || !(Migration.SYNCING.equals(m.getState())
                  || Migration.CUTOVER.equals(m.getState()))) return;
          // the tail is over: the sync stops on its own (plan Phase 8)
          if (Migration.CUTOVER.equals(m.getState())
              && m.getTailUntil() != null
              && ctx.now() >= m.getTailUntil()) return;
          cursor[0] = m.getEventCursor();
          rangeStart[0] = m.getEventRangeStart();
          rescan[0] =
              m.getEventCursor() != null
                  && (m.getLastRescanAt() == null
                      || ctx.now() - m.getLastRescanAt() > RESCAN_EVERY_MS);
          go[0] = true;
        });
    if (!go[0]) return;
    List<Map<String, Object>> events = new ArrayList<>();
    try {
      events.addAll(read(factory, realmId, cursor[0], rangeStart[0]));
      if (rescan[0]) {
        long from = System.currentTimeMillis() - RESCAN_WINDOW_MS;
        List<Map<String, Object>> late = read(factory, realmId, null, from);
        for (Map<String, Object> e : late)
          if (events.stream().noneMatch(x -> x.get("id").equals(e.get("id")))) events.add(e);
      }
    } catch (WorkOSClient.ApiError e) {
      log.warnf("Migration of realm %s: the Events API answered %d", realmId, e.status);
      return;
    }
    boolean advance = true; // the cursor moves only past events applied in order
    for (Map<String, Object> e : events) {
      String id = String.valueOf(e.get("id"));
      boolean inOrder = cursor[0] == null || id.compareTo(cursor[0]) > 0;
      String r = applyEvent(factory, realmId, e, inOrder && advance);
      if ("failed".equals(r) && inOrder) advance = false;
    }
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          Ctx ctx = new Ctx(s, s.realms().getRealm(realmId));
          WosMigrationEntity m = ctx.em.find(WosMigrationEntity.class, realmId);
          if (m == null) return;
          m.setLastPollAt(ctx.now());
          if (rescan[0]) m.setLastRescanAt(ctx.now());
        });
  }

  /** Every page of events after the cursor (or from {@code rangeStart} when there is none). */
  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> read(
      KeycloakSessionFactory factory, String realmId, String after, Long rangeStart) {
    List<Map<String, Object>> out = new ArrayList<>();
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          RealmModel realm = s.realms().getRealm(realmId);
          Ctx ctx = new Ctx(s, realm);
          Migration mig = new Migration(ctx);
          WorkOSClient c = mig.client(mig.require());
          String a = after;
          for (int i = 0; i < 20; i++) {
            Map<String, Object> q = new java.util.LinkedHashMap<>();
            q.put("events", String.join(",", EVENTS));
            q.put("limit", 100);
            if (a != null) q.put("after", a);
            else if (rangeStart != null) {
              // WorkOS refuses a range older than 90 days
              long floor = System.currentTimeMillis() - 89L * 86_400_000L;
              q.put("range_start", Instant.ofEpochMilli(Math.max(rangeStart, floor)).toString());
            }
            Map<String, Object> r = c.get("/events", q);
            List<Map<String, Object>> data =
                r.get("data") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
            out.addAll(data);
            if (data.isEmpty()) break;
            String next =
                r.get("list_metadata") instanceof Map<?, ?> lm
                        && lm.get("after") instanceof String n
                    ? n
                    : String.valueOf(data.get(data.size() - 1).get("id"));
            if (data.size() < 100) break;
            a = next;
          }
        });
    return out;
  }

  /**
   * Applies one event once: skipped when already recorded as applied. Returns applied, ignored,
   * duplicate or failed. With {@code moveCursor}, a successful event advances the cursor.
   */
  static String applyEvent(
      KeycloakSessionFactory factory, String realmId, Map<String, Object> e, boolean moveCursor) {
    String eventId = String.valueOf(e.get("id"));
    String name = String.valueOf(e.get("event"));
    String rowId = realmId + "|" + eventId;
    String[] out = {"failed"};
    String[] error = {null};
    try {
      KeycloakModelUtils.runJobInTransaction(
          factory,
          s -> {
            RealmModel realm = s.realms().getRealm(realmId);
            s.getContext().setRealm(realm);
            s.setAttribute(WorkOS.IMPORT_ATTR, Boolean.TRUE);
            Ctx ctx = new Ctx(s, realm);
            WosMigrationEventEntity row = ctx.em.find(WosMigrationEventEntity.class, rowId);
            WosMigrationEntity m = ctx.em.find(WosMigrationEntity.class, realmId);
            if (row != null
                && ("applied".equals(row.getResult())
                    || "ignored".equals(row.getResult())
                    || "skipped".equals(row.getResult()))) {
              if (moveCursor
                  && (m.getEventCursor() == null || eventId.compareTo(m.getEventCursor()) > 0))
                m.setEventCursor(eventId);
              out[0] = "duplicate";
              return;
            }
            Migration mig = new Migration(ctx);
            String result = handle(ctx, mig.client(m), name, dataOf(e));
            // "ignored: why" records the reason with the event
            String message = null;
            int colon = result.indexOf(':');
            if (colon > 0) {
              message = result.substring(colon + 1).trim();
              result = result.substring(0, colon);
            }
            if (row == null) {
              row = new WosMigrationEventEntity();
              row.setId(rowId);
              row.setRealmId(realmId);
              row.setEventId(eventId);
              row.setEvent(name);
              row.setAttempts(0);
              ctx.em.persist(row);
            }
            row.setResult(result);
            row.setMessage(
                message == null || message.length() <= 1000 ? message : message.substring(0, 1000));
            row.setAttempts(row.getAttempts() + 1);
            row.setEventCreatedAt(epoch(e.get("created_at")));
            row.setCreatedAt(ctx.now());
            if (moveCursor
                && (m.getEventCursor() == null || eventId.compareTo(m.getEventCursor()) > 0))
              m.setEventCursor(eventId);
            Long t = epoch(e.get("created_at"));
            if (t != null && (m.getLastEventAt() == null || t > m.getLastEventAt()))
              m.setLastEventAt(t);
            if (eventId.equals(m.getFailedEvent())) {
              m.setFailedEvent(null);
              m.setFailedAttempts(0);
            }
            out[0] = result;
          });
    } catch (RuntimeException ex) {
      error[0] =
          ex.getClass().getSimpleName() + (ex.getMessage() == null ? "" : ": " + ex.getMessage());
      log.debugf(ex, "Migration of realm %s: event %s (%s) failed", realmId, eventId, name);
    }
    if (error[0] != null) recordFailure(factory, realmId, eventId, name, e, error[0], moveCursor);
    return error[0] == null ? out[0] : "failed";
  }

  private static void recordFailure(
      KeycloakSessionFactory factory,
      String realmId,
      String eventId,
      String name,
      Map<String, Object> e,
      String msg,
      boolean inOrder) {
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          Ctx ctx = new Ctx(s, s.realms().getRealm(realmId));
          String rowId = realmId + "|" + eventId;
          WosMigrationEventEntity row = ctx.em.find(WosMigrationEventEntity.class, rowId);
          if (row == null) {
            row = new WosMigrationEventEntity();
            row.setId(rowId);
            row.setRealmId(realmId);
            row.setEventId(eventId);
            row.setEvent(name);
            row.setAttempts(0);
            ctx.em.persist(row);
          }
          row.setResult("failed");
          row.setMessage(msg.length() > 1000 ? msg.substring(0, 1000) : msg);
          row.setAttempts(row.getAttempts() + 1);
          row.setEventCreatedAt(epoch(e.get("created_at")));
          row.setCreatedAt(ctx.now());
          if (!inOrder) return;
          WosMigrationEntity m = ctx.em.find(WosMigrationEntity.class, realmId);
          m.setFailedEvent(eventId);
          m.setFailedAttempts(row.getAttempts());
          if (row.getAttempts() >= MAX_ATTEMPTS && !Migration.FAILED.equals(m.getState())) {
            m.setPausedFrom(m.getState());
            m.setState(Migration.FAILED);
            m.setError(
                "event "
                    + eventId
                    + " ("
                    + name
                    + ") failed "
                    + row.getAttempts()
                    + " times: "
                    + row.getMessage());
          }
        });
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> dataOf(Map<String, Object> e) {
    return e.get("data") instanceof Map<?, ?> d ? (Map<String, Object>) d : Map.of();
  }

  private static Long epoch(Object iso) {
    if (!(iso instanceof String s)) return null;
    try {
      return Instant.parse(s).toEpochMilli();
    } catch (Exception x) {
      return null;
    }
  }

  /** Re-reads an object; null when WorkOS answers 404 (the object is gone). */
  private static Map<String, Object> reread(WorkOSClient c, String path) {
    try {
      return c.get(path);
    } catch (WorkOSClient.ApiError e) {
      if (e.status == 404) return null;
      throw e;
    }
  }

  /** Applies one event; returns applied or ignored. */
  static String handle(Ctx ctx, WorkOSClient c, String name, Map<String, Object> d) {
    String family = name.substring(0, name.lastIndexOf('.'));
    Directory dir = new Directory(ctx);
    switch (family) {
      case "user" -> {
        String id = String.valueOf(d.get("id"));
        Map<String, Object> u = reread(c, "/user_management/users/" + id);
        UserModel local = dir.userByPublicId(id);
        if (u == null) {
          if (local != null) new Users(ctx).importDelete(local);
          return "applied";
        }
        new Users(ctx)
            .importUser(u, new PasswordImport(ctx).takeStaged(String.valueOf(u.get("email"))));
        return "applied";
      }
      case "organization" -> {
        String id = String.valueOf(d.get("id"));
        Map<String, Object> o = reread(c, "/organizations/" + id);
        if (o == null) {
          OrganizationModel local = dir.orgByPublicId(id);
          if (local != null) new Orgs(ctx).importDelete(local);
          return "applied";
        }
        new Orgs(ctx).importOrg(o);
        return "applied";
      }
      case "organization_domain" -> {
        Object orgId = d.get("organization_id");
        if (orgId == null) return "ignored";
        Map<String, Object> o = reread(c, "/organizations/" + orgId);
        if (o == null) return "ignored";
        new Orgs(ctx).importOrg(o);
        return "applied";
      }
      case "organization_membership" -> {
        String id = String.valueOf(d.get("id"));
        Map<String, Object> mm = reread(c, "/user_management/organization_memberships/" + id);
        if (mm == null) {
          String internal = dir.membershipInternal(id);
          if (internal != null) {
            String[] p = internal.split(":", 2);
            OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, p[0]);
            UserModel u = o == null ? null : ctx.session.users().getUserById(ctx.realm, p[1]);
            if (o != null && u != null && o.hasMembership(u)) new Members(ctx).importDelete(o, u);
          }
          return "applied";
        }
        if (dir.orgByPublicId(String.valueOf(mm.get("organization_id"))) == null
            || dir.userByPublicId(String.valueOf(mm.get("user_id"))) == null)
          throw new IllegalStateException("its organization or user is not here yet");
        new Members(ctx).importMembership(mm);
        return "applied";
      }
      case "permission" -> {
        Roles roles = new Roles(ctx);
        WorkOSClient.Page all;
        List<String> seen = new ArrayList<>();
        for (Map<String, Object> p : c.all("/authorization/permissions", Map.of())) {
          roles.importPermission(p);
          seen.add(String.valueOf(p.get("slug")));
        }
        if (name.endsWith(".deleted")
            && d.get("slug") != null
            && !seen.contains(String.valueOf(d.get("slug")))
            && roles.permission(String.valueOf(d.get("slug"))) != null)
          roles.deletePermission(String.valueOf(d.get("slug")));
        return "applied";
      }
      case "role" -> {
        Roles roles = new Roles(ctx);
        Map<String, Object> r = c.get("/authorization/roles");
        List<String> seen = new ArrayList<>();
        if (r.get("data") instanceof List<?> l)
          for (Object x : l)
            if (x instanceof Map<?, ?> rm && !"OrganizationRole".equals(rm.get("type"))) {
              @SuppressWarnings("unchecked")
              Map<String, Object> role = (Map<String, Object>) rm;
              roles.importEnvRole(role);
              seen.add(String.valueOf(rm.get("slug")));
            }
        String slug = d.get("slug") == null ? null : String.valueOf(d.get("slug"));
        if (name.endsWith(".deleted") && slug != null && !seen.contains(slug)) {
          RoleModel local = roles.envRole(slug);
          if (local != null && !slug.equals(roles.defaultRole())) roles.deleteEnvRole(slug);
        }
        return "applied";
      }
      case "organization_role" -> {
        Object orgId = d.get("organization_id");
        OrganizationModel o = orgId == null ? null : dir.orgByPublicId(String.valueOf(orgId));
        if (o == null) return "ignored";
        Roles roles = new Roles(ctx);
        List<String> seen = new ArrayList<>();
        try {
          for (Map<String, Object> r :
              c.all("/authorization/organizations/" + orgId + "/roles", Map.of()))
            if ("OrganizationRole".equals(r.get("type"))) {
              roles.importOrgRole(o, r);
              seen.add(String.valueOf(r.get("slug")));
            }
        } catch (WorkOSClient.ApiError e) {
          if (e.status != 404) throw e;
        }
        String slug = d.get("slug") == null ? null : String.valueOf(d.get("slug"));
        if (name.endsWith(".deleted")
            && slug != null
            && !seen.contains(slug)
            && roles.isOrgRole(o, slug)) roles.deleteOrgRole(o, slug);
        return "applied";
      }
      case "invitation" -> {
        String id = String.valueOf(d.get("id"));
        Map<String, Object> inv = reread(c, "/user_management/invitations/" + id);
        Invitations invitations = new Invitations(ctx);
        WosInvitationEntity local = invitations.find(id);
        if (inv == null || !"pending".equals(inv.get("state"))) {
          if (local != null && "pending".equals(local.getState()))
            invitations.importClose(
                local, inv == null ? "revoked" : String.valueOf(inv.get("state")));
          return "applied";
        }
        invitations.importInvitation(inv, local == null ? null : local.getMembershipId());
        return "applied";
      }
      case "connection" -> {
        String id = String.valueOf(d.get("id"));
        IdentityProviderModel idp = dir.idpByConnectionId(id);
        Map<String, Object> conn = reread(c, "/connections/" + id);
        if (conn == null || name.endsWith(".deleted")) {
          if (idp != null) {
            idp.setEnabled(false);
            ctx.session.identityProviders().update(idp);
          }
          return "applied";
        }
        if (idp == null) {
          new ConnectionImport(ctx).importConnection(conn);
          return "applied";
        }
        boolean ready = !"true".equals(idp.getConfig().get(ConnectionImport.NEEDS_DETAILS));
        idp.setEnabled("active".equals(conn.get("state")) && ready);
        ctx.session.identityProviders().update(idp);
        return "applied";
      }
      case "dsync" -> {
        return dsyncDirectory(ctx, c, String.valueOf(d.get("id")));
      }
      case "dsync.user" -> {
        return dsyncUser(
            ctx, c, String.valueOf(d.get("directory_id")), String.valueOf(d.get("id")));
      }
      case "dsync.group" -> {
        // user_added and user_removed carry the group and the user; the others are the group
        Object group = d.get("group") instanceof Map<?, ?> g ? g.get("id") : d.get("id");
        return dsyncGroup(ctx, c, String.valueOf(d.get("directory_id")), String.valueOf(group));
      }
      default -> {
        return "ignored";
      }
    }
  }

  // ------------------------------------------------------------------ Directory Sync (plan §7.2)

  static final String VERIFIED =
      "ignored: verified: the IdP talks to TwerkOS, which is this directory's source (D-118)";

  /** The organization a {@code dsync} event's directory belongs to here, or why it is ignored. */
  private record Target(String orgId, String ignored) {}

  private static String notScim(Object type) {
    return "ignored: not supported: a " + type + " directory stays on WorkOS (not SCIM)";
  }

  /**
   * {@code dsync.activated} and {@code dsync.deleted}: the directory re-read, imported again, or
   * deleted here when WorkOS no longer has it, unless verified: then a deletion on WorkOS (the
   * customer cleaning up) leaves TwerkOS's directory alone.
   */
  private static String dsyncDirectory(Ctx ctx, WorkOSClient c, String id) {
    Directories dirs = new Directories(ctx);
    String orgId = dirs.orgIdForId(id);
    if (orgId != null && Directories.verified(dirs.component(orgId))) return VERIFIED;
    Map<String, Object> w = reread(c, "/directories/" + id);
    if (w == null) {
      if (orgId != null) dirs.delete(id);
      return "applied";
    }
    if (!Directories.scimType(String.valueOf(w.get("type")))) return notScim(w.get("type"));
    OrganizationModel o =
        new Directory(ctx).orgByPublicId(String.valueOf(w.get("organization_id")));
    if (o == null) throw new IllegalStateException("its organization is not here yet");
    dirs.importDirectory(o, w);
    return "applied";
  }

  /**
   * The directory a user or group event is about: imported now when WorkOS has it and its own
   * event has not been applied yet; ignored when it is not SCIM, gone from WorkOS, or verified.
   */
  private static Target target(Ctx ctx, WorkOSClient c, String directoryId) {
    Directories dirs = new Directories(ctx);
    String orgId = dirs.orgIdForId(directoryId);
    if (orgId != null)
      return Directories.verified(dirs.component(orgId))
          ? new Target(null, VERIFIED)
          : new Target(orgId, null);
    String r = dsyncDirectory(ctx, c, directoryId);
    orgId = dirs.orgIdForId(directoryId);
    if (orgId != null) return new Target(orgId, null);
    return new Target(
        null, r.startsWith("ignored") ? r : "ignored: directory " + directoryId + " is not here");
  }

  /**
   * {@code dsync.user.*}: the directory user re-read and imported (D-117's rule for existing users;
   * a conflict is recorded with the event, as the import records it with the item), or removed
   * here when WorkOS no longer has it.
   */
  private static String dsyncUser(Ctx ctx, WorkOSClient c, String directoryId, String id) {
    Target t = target(ctx, c, directoryId);
    if (t.orgId() == null) return t.ignored();
    Map<String, Object> w = reread(c, "/directories/" + directoryId + "/users/" + id);
    DirectoryUsers users = new DirectoryUsers(ctx);
    if (w == null) {
      users.importRemove(t.orgId(), id);
      return "applied";
    }
    try {
      users.importUser(w);
    } catch (ImportConflict x) {
      return "ignored: conflict: " + x.getMessage();
    }
    return "applied";
  }

  /**
   * {@code dsync.group.*}: the group re-read with its members ({@code ?group=}) and imported, a
   * member whose own event has not arrived yet imported first; or deleted here when WorkOS no longer
   * has it.
   */
  private static String dsyncGroup(Ctx ctx, WorkOSClient c, String directoryId, String id) {
    Target t = target(ctx, c, directoryId);
    if (t.orgId() == null) return t.ignored();
    Map<String, Object> g = reread(c, "/directories/" + directoryId + "/groups/" + id);
    DirectoryGroups groups = new DirectoryGroups(ctx);
    if (g == null) {
      groups.importDelete(t.orgId(), id);
      return "applied";
    }
    DirectoryUsers users = new DirectoryUsers(ctx);
    List<Object> members = new ArrayList<>();
    for (Map<String, Object> u :
        c.all("/directories/" + directoryId + "/users", Map.of("group", id))) {
      String uid = String.valueOf(u.get("id"));
      members.add(uid);
      if (ctx.em.find(WosDirectoryUserEntity.class, uid) == null)
        try {
          users.importUser(u);
        } catch (ImportConflict x) {
          // left out of the group: importGroup names it, as the import does
        }
    }
    Map<String, Object> gw = new LinkedHashMap<>(g);
    gw.put("member_ids", members);
    groups.importGroup(gw);
    return "applied";
  }

  static String json(Object o) {
    return Json.write(o);
  }
}
