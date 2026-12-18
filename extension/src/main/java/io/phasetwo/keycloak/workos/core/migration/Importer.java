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
import io.phasetwo.keycloak.workos.core.Webhooks;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationItemEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationStepEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.persistence.LockModeType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.FederatedIdentityModel;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.utils.KeycloakModelUtils;

/**
 * The bulk import (plan §6.3, Phase 2): the steps in order, each reading WorkOS page by page with
 * its cursor saved after every page, so a crash resumes at the next page. Each object is written in
 * a transaction of its own through the services' import entry points, with the session marked
 * {@code workos.import} (no events, no email), and its result kept in {@code WOS_MIGRATION_ITEM}
 * with a hash of the source object: a re-run skips objects that have not changed.
 *
 * <p>Lists are read oldest first ({@code order=asc}), so objects made during the import land on
 * later pages (D-70). Memberships are listed per organization with every status (D-70).
 */
@JBossLog
public final class Importer {
  public static final List<String> STEPS =
      List.of(
          "roles",
          "organizations",
          "organization_roles",
          "it_contacts",
          "connections",
          "users",
          "identities",
          "memberships",
          "directories",
          "directory_users",
          "directory_groups",
          "invitations",
          "webhook_endpoints");

  /** Steps that read one list per imported organization. */
  private static final List<String> PER_ORG =
      List.of("organization_roles", "it_contacts", "memberships");

  /** Steps that read one list per imported SCIM directory (Directory Sync plan §7.2). */
  private static final List<String> PER_DIRECTORY = List.of("directory_users", "directory_groups");

  private Importer() {}

  /** One object read from WorkOS, ready to apply: its kind, its ID, the object. */
  record Item(String kind, String id, Map<String, Object> obj) {}

  /** A page of a step: the items, the cursor after it, and whether the step is done after it. */
  record Batch(List<Item> items, String cursor, boolean done) {}

  /** What applying an item gave: ok, note (carried over with a remark), failed, skipped. */
  record Result(String status, String message) {
    static Result ok() {
      return new Result("ok", null);
    }

    static Result note(List<String> notes) {
      return notes == null || notes.isEmpty() ? ok() : new Result("note", String.join("; ", notes));
    }
  }

  /**
   * Runs the import for one environment until {@code deadline} (epoch ms): one page at a time.
   * Returns when the deadline passes, the import is no longer running, or every step is done (then
   * the migration moves to {@code syncing}).
   */
  public static void slice(KeycloakSessionFactory factory, String realmId, long deadline) {
    while (System.currentTimeMillis() < deadline) {
      String[] next = new String[2]; // step, cursor
      boolean[] go = {false};
      KeycloakModelUtils.runJobInTransaction(
          factory,
          s -> {
            RealmModel realm = s.realms().getRealm(realmId);
            if (realm == null) return;
            s.getContext().setRealm(realm);
            Ctx ctx = new Ctx(s, realm);
            WosMigrationEntity m = ctx.em.find(WosMigrationEntity.class, realmId);
            if (m == null || !Migration.IMPORTING.equals(m.getState())) return;
            Migration mig = new Migration(ctx);
            for (int i = 0; i < STEPS.size(); i++) {
              WosMigrationStepEntity st = mig.step(STEPS.get(i), i);
              if ("done".equals(st.getState())) continue;
              if (st.getStartedAt() == null) st.setStartedAt(ctx.now());
              st.setState("running");
              next[0] = st.getStep();
              next[1] = st.getCursorValue();
              go[0] = true;
              return;
            }
            // every step is done: follow WorkOS from here
            m.setState(Migration.SYNCING);
            m.setUpdatedAt(ctx.now());
            log.infof("Migration of %s: bulk import done, live sync starts", realm.getName());
          });
      if (!go[0]) return;
      Batch batch;
      try {
        batch = fetch(factory, realmId, next[0], next[1]);
      } catch (WorkOSClient.ApiError e) {
        fail(factory, realmId, next[0] + ": " + e.getMessage());
        return;
      } catch (RuntimeException e) {
        log.warnf(e, "Migration of realm %s: step %s could not read WorkOS", realmId, next[0]);
        fail(
            factory,
            realmId,
            next[0] + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
        return;
      }
      int[] counts = new int[5]; // source, ok, note, failed, skipped
      for (Item it : batch.items()) {
        counts[0]++;
        String r = applyItem(factory, realmId, it);
        switch (r) {
          case "ok" -> counts[1]++;
          case "note" -> counts[2]++;
          case "failed" -> counts[3]++;
          default -> counts[4]++;
        }
      }
      boolean[] stillRunning = {true};
      KeycloakModelUtils.runJobInTransaction(
          factory,
          s -> {
            Ctx ctx = new Ctx(s, s.realms().getRealm(realmId));
            WosMigrationEntity m =
                ctx.em.find(WosMigrationEntity.class, realmId, LockModeType.PESSIMISTIC_WRITE);
            WosMigrationStepEntity st =
                ctx.em.find(WosMigrationStepEntity.class, realmId + "|" + next[0]);
            if (m == null || st == null || !Migration.IMPORTING.equals(m.getState())) {
              stillRunning[0] = false;
              return;
            }
            st.setCursorValue(batch.cursor());
            st.setSourceCount(st.getSourceCount() + counts[0]);
            st.setOkCount(st.getOkCount() + counts[1]);
            st.setNoteCount(st.getNoteCount() + counts[2]);
            st.setFailedCount(st.getFailedCount() + counts[3]);
            st.setSkippedCount(st.getSkippedCount() + counts[4]);
            if (batch.done()) {
              st.setState("done");
              st.setFinishedAt(ctx.now());
            }
            m.setUpdatedAt(ctx.now());
          });
      if (!stillRunning[0]) return;
    }
  }

  private static void fail(KeycloakSessionFactory factory, String realmId, String error) {
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          Ctx ctx = new Ctx(s, s.realms().getRealm(realmId));
          WosMigrationEntity m = ctx.em.find(WosMigrationEntity.class, realmId);
          if (m == null || !Migration.IMPORTING.equals(m.getState())) return;
          m.setPausedFrom(Migration.IMPORTING);
          m.setState(Migration.FAILED);
          m.setError(error.length() > 1000 ? error.substring(0, 1000) : error);
          m.setUpdatedAt(ctx.now());
        });
  }

  // ------------------------------------------------------------------ reading

  private static Batch fetch(
      KeycloakSessionFactory factory, String realmId, String step, String cursor) {
    Batch[] out = new Batch[1];
    // a session for the HTTP client and the reads of imported IDs; nothing is written here
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          RealmModel realm = s.realms().getRealm(realmId);
          s.getContext().setRealm(realm);
          Ctx ctx = new Ctx(s, realm);
          Migration mig = new Migration(ctx);
          WosMigrationEntity m = mig.require();
          WorkOSClient c = mig.client(m);
          out[0] =
              PER_ORG.contains(step)
                  ? perOrg(ctx, c, step, cursor)
                  : PER_DIRECTORY.contains(step)
                      ? perDirectory(ctx, c, step, cursor)
                      : switch (step) {
                        case "roles" -> roles(c, cursor);
                        case "organizations" ->
                            list(
                                c,
                                "/organizations",
                                Map.of("order", "asc"),
                                "organization",
                                cursor);
                        case "connections" ->
                            list(c, "/connections", Map.of("order", "asc"), "connection", cursor);
                        case "users" ->
                            list(
                                c,
                                "/user_management/users",
                                Map.of("order", "asc"),
                                "user",
                                cursor);
                        case "identities" -> identities(ctx, c, cursor);
                        case "directories" ->
                            list(c, "/directories", Map.of("order", "asc"), "directory", cursor);
                        case "invitations" ->
                            list(
                                c,
                                "/user_management/invitations",
                                Map.of("order", "asc"),
                                "invitation",
                                cursor);
                        case "webhook_endpoints" ->
                            list(
                                c,
                                "/webhook_endpoints",
                                Map.of("order", "asc"),
                                "webhook_endpoint",
                                cursor);
                        default -> throw new IllegalStateException("unknown step " + step);
                      };
        });
    return out[0];
  }

  private static Batch list(
      WorkOSClient c, String path, Map<String, ?> q, String kind, String cursor) {
    WorkOSClient.Page p = c.page(path, q, cursor);
    List<Item> items = new ArrayList<>();
    for (Map<String, Object> o : p.data())
      items.add(new Item(kind, String.valueOf(o.get("id")), o));
    return new Batch(
        items, p.after() != null ? p.after() : cursor, p.after() == null || p.data().isEmpty());
  }

  /** Permissions (paged), then every environment role (one list: not paginated, D-70). */
  private static Batch roles(WorkOSClient c, String cursor) {
    if (cursor == null || cursor.startsWith("p:")) {
      String after = cursor == null ? null : emptyToNull(cursor.substring(2));
      WorkOSClient.Page p = c.page("/authorization/permissions", Map.of("order", "asc"), after);
      List<Item> items = new ArrayList<>();
      for (Map<String, Object> o : p.data())
        items.add(new Item("permission", String.valueOf(o.get("slug")), o));
      boolean last = p.after() == null || p.data().isEmpty();
      return new Batch(items, last ? "r:" : "p:" + p.after(), false);
    }
    List<Item> items = new ArrayList<>();
    Map<String, Object> r = c.get("/authorization/roles");
    if (r.get("data") instanceof List<?> l)
      for (Object o : l)
        if (o instanceof Map<?, ?> m && !"OrganizationRole".equals(m.get("type")))
          items.add(new Item("role", String.valueOf(m.get("slug")), cast(m)));
    return new Batch(items, "r:done", true);
  }

  /** Imported organizations' WorkOS IDs, in order. */
  static List<String> importedIds(Ctx ctx, String kind) {
    return ctx.em
        .createQuery(
            "select i.workosId from WosMigrationItemEntity i where i.realmId = :r and i.kind = :k and i.status in ('ok','note','skipped') order by i.workosId",
            String.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("k", kind)
        .getResultList();
  }

  private static Batch perOrg(Ctx ctx, WorkOSClient c, String step, String cursor) {
    List<String> orgs = importedIds(ctx, "organization");
    String org = null, after = null;
    if (cursor != null) {
      int bar = cursor.indexOf('|');
      org = cursor.substring(0, bar);
      after = emptyToNull(cursor.substring(bar + 1));
    }
    if (org == null) {
      if (orgs.isEmpty()) return new Batch(List.of(), null, true);
      org = orgs.get(0);
    } else if (after == null) {
      // that organization is done: the next one by ID
      String done = org;
      org = orgs.stream().filter(x -> x.compareTo(done) > 0).findFirst().orElse(null);
      if (org == null) return new Batch(List.of(), cursor, true);
    }
    List<Item> items = new ArrayList<>();
    String nextAfter = null;
    switch (step) {
      case "organization_roles" -> {
        for (Map<String, Object> r :
            c.all("/authorization/organizations/" + org + "/roles", Map.of()))
          if ("OrganizationRole".equals(r.get("type"))) {
            Map<String, Object> x = new java.util.LinkedHashMap<>(r);
            x.put("organization_id", org);
            items.add(new Item("organization_role", org + "/" + r.get("slug"), x));
          }
      }
      case "it_contacts" -> {
        List<Map<String, Object>> contacts;
        try {
          contacts = c.all("/organizations/" + org + "/it_contacts", Map.of());
        } catch (WorkOSClient.ApiError e) {
          if (e.status != 404 && e.status != 403) throw e;
          contacts = List.of();
        }
        List<Object> emails = new ArrayList<>();
        for (Map<String, Object> ct : contacts)
          if (ct.get("email") != null) emails.add(ct.get("email"));
        if (!emails.isEmpty())
          items.add(new Item("it_contacts", org, Map.of("organization_id", org, "emails", emails)));
      }
      case "memberships" -> {
        WorkOSClient.Page p =
            c.page(
                "/user_management/organization_memberships",
                Map.of(
                    "organization_id",
                    org,
                    "statuses",
                    List.of("active", "inactive", "pending"),
                    "order",
                    "asc"),
                after);
        for (Map<String, Object> o : p.data())
          items.add(new Item("membership", String.valueOf(o.get("id")), o));
        nextAfter = p.data().isEmpty() ? null : p.after();
      }
      default -> throw new IllegalStateException(step);
    }
    String nextCursor = org + "|" + (nextAfter == null ? "" : nextAfter);
    boolean lastOrg = orgs.isEmpty() || org.equals(orgs.get(orgs.size() - 1));
    return new Batch(items, nextCursor, nextAfter == null && lastOrg);
  }

  /** Imported SCIM directories' WorkOS IDs, in order (skipped ones, not SCIM, left out). */
  static List<String> importedDirectories(Ctx ctx) {
    return ctx.em
        .createQuery(
            "select i.workosId from WosMigrationItemEntity i where i.realmId = :r and i.kind = 'directory' and i.status in ('ok','note') order by i.workosId",
            String.class)
        .setParameter("r", ctx.realm.getId())
        .getResultList();
  }

  /**
   * A page of one imported directory's users or groups (Directory Sync plan §7.2), oldest first;
   * the cursor is {@code directory|after}, as {@link #perOrg}'s. Each group carries {@code
   * member_ids}, its members' {@code directory_user_…} ids read with {@code ?group=}.
   */
  private static Batch perDirectory(Ctx ctx, WorkOSClient c, String step, String cursor) {
    List<String> dirs = importedDirectories(ctx);
    String d = null, after = null;
    if (cursor != null) {
      int bar = cursor.indexOf('|');
      d = cursor.substring(0, bar);
      after = emptyToNull(cursor.substring(bar + 1));
    }
    if (d == null) {
      if (dirs.isEmpty()) return new Batch(List.of(), null, true);
      d = dirs.get(0);
    } else if (after == null) {
      String done = d;
      d = dirs.stream().filter(x -> x.compareTo(done) > 0).findFirst().orElse(null);
      if (d == null) return new Batch(List.of(), cursor, true);
    }
    boolean users = "directory_users".equals(step);
    WorkOSClient.Page p =
        c.page("/directories/" + d + (users ? "/users" : "/groups"), Map.of("order", "asc"), after);
    List<Item> items = new ArrayList<>();
    for (Map<String, Object> o : p.data()) {
      if (users) {
        items.add(new Item("directory_user", String.valueOf(o.get("id")), o));
        continue;
      }
      List<Object> members = new ArrayList<>();
      for (Map<String, Object> u :
          c.all("/directories/" + d + "/users", Map.of("group", String.valueOf(o.get("id")))))
        members.add(String.valueOf(u.get("id")));
      Map<String, Object> g = new java.util.LinkedHashMap<>(o);
      g.put("member_ids", members);
      items.add(new Item("directory_group", String.valueOf(o.get("id")), g));
    }
    String nextAfter = p.data().isEmpty() ? null : p.after();
    String nextCursor = d + "|" + (nextAfter == null ? "" : nextAfter);
    boolean lastDir = d.equals(dirs.get(dirs.size() - 1));
    return new Batch(items, nextCursor, nextAfter == null && lastDir);
  }

  /** Identities of imported users, 20 users a batch; only users that have any are recorded. */
  private static Batch identities(Ctx ctx, WorkOSClient c, String cursor) {
    List<String> users = importedIds(ctx, "user");
    List<Item> items = new ArrayList<>();
    String last = cursor;
    int n = 0;
    for (String u : users) {
      if (cursor != null && u.compareTo(cursor) <= 0) continue;
      Map<String, Object> r = c.get("/user_management/users/" + u + "/identities");
      if (r.get("data") instanceof List<?> l && !l.isEmpty())
        items.add(new Item("identities", u, Map.of("user_id", u, "identities", l)));
      last = u;
      if (++n >= 20) break;
    }
    boolean done = users.isEmpty() || last == null || last.equals(users.get(users.size() - 1));
    return new Batch(items, last, done);
  }

  // ------------------------------------------------------------------ writing

  /** Applies one item in its own transaction and records the result; returns its status. */
  static String applyItem(KeycloakSessionFactory factory, String realmId, Item it) {
    String hash = Ids.sha256(Json.write(new TreeMap<>(it.obj())));
    String itemId = realmId + "|" + it.kind() + "|" + it.id();
    String[] result = {"failed"};
    try {
      KeycloakModelUtils.runJobInTransaction(
          factory,
          s -> {
            RealmModel realm = s.realms().getRealm(realmId);
            s.getContext().setRealm(realm);
            s.setAttribute(WorkOS.IMPORT_ATTR, Boolean.TRUE);
            Ctx ctx = new Ctx(s, realm);
            WosMigrationItemEntity prev = ctx.em.find(WosMigrationItemEntity.class, itemId);
            if (prev != null
                && hash.equals(prev.getSourceHash())
                && !"failed".equals(prev.getStatus())) {
              result[0] = "skipped";
              return;
            }
            Result r = apply(ctx, it);
            record(ctx, itemId, it, hash, r);
            result[0] = r.status();
          });
    } catch (RuntimeException e) {
      String msg =
          e instanceof ImportConflict
              ? "conflict: " + e.getMessage()
              : e instanceof IllegalArgumentException
                  ? e.getMessage()
                  : e.getClass().getSimpleName()
                      + (e.getMessage() == null ? "" : ": " + e.getMessage());
      KeycloakModelUtils.runJobInTransaction(
          factory,
          s ->
              record(
                  new Ctx(s, s.realms().getRealm(realmId)),
                  itemId,
                  it,
                  null,
                  new Result("failed", msg)));
      result[0] = "failed";
    }
    return result[0];
  }

  private static void record(Ctx ctx, String itemId, Item it, String hash, Result r) {
    WosMigrationItemEntity e = ctx.em.find(WosMigrationItemEntity.class, itemId);
    if (e == null) {
      e = new WosMigrationItemEntity();
      e.setId(itemId);
      e.setRealmId(ctx.realm.getId());
      e.setKind(it.kind());
      e.setWorkosId(it.id());
      ctx.em.persist(e);
    }
    e.setSourceHash(hash);
    e.setStatus(r.status());
    String m = r.message();
    e.setMessage(m == null ? null : m.length() > 1000 ? m.substring(0, 1000) : m);
    e.setUpdatedAt(ctx.now());
  }

  /** Applies one WorkOS object through the services' import entry points. */
  static Result apply(Ctx ctx, Item it) {
    Map<String, Object> o = it.obj();
    switch (it.kind()) {
      case "permission" -> {
        new Roles(ctx).importPermission(o);
        return Result.ok();
      }
      case "role" -> {
        new Roles(ctx).importEnvRole(o);
        return Result.ok();
      }
      case "organization" -> {
        return Result.note(new Orgs(ctx).importOrg(o));
      }
      case "organization_role" -> {
        OrganizationModel org =
            new Directory(ctx).orgByPublicId(String.valueOf(o.get("organization_id")));
        if (org == null) throw new IllegalArgumentException("organization not imported");
        new Roles(ctx).importOrgRole(org, o);
        return Result.ok();
      }
      case "it_contacts" -> {
        OrganizationModel org =
            new Directory(ctx).orgByPublicId(String.valueOf(o.get("organization_id")));
        if (org == null) throw new IllegalArgumentException("organization not imported");
        List<String> emails = new ArrayList<>();
        if (o.get("emails") instanceof List<?> l) for (Object e : l) emails.add(String.valueOf(e));
        org.setSingleAttribute(IT_CONTACTS_ATTR, String.join(",", emails));
        return Result.ok();
      }
      case "connection" -> {
        return Result.note(new ConnectionImport(ctx).importConnection(o));
      }
      case "user" -> {
        String email = String.valueOf(o.get("email"));
        String hash = new PasswordImport(ctx).takeStaged(email);
        UserModel u = new Users(ctx).importUser(o, hash);
        List<String> notes = new ArrayList<>();
        if (hash != null && PasswordHashes.UNSUPPORTED.equals(PasswordHashes.format(hash)))
          notes.add("password hash format not supported: the WorkOS fallback covers this user");
        return notes.isEmpty() ? Result.ok() : new Result("note", String.join("; ", notes));
      }
      case "identities" -> {
        return Result.note(identities(ctx, o));
      }
      case "membership" -> {
        List<String> notes = new Members(ctx).importMembership(o);
        if ("pending".equals(o.get("status")))
          // the invitations step finds the membership's ID by this message
          return new Result(
              "note",
              "pending: "
                  + o.get("user_id")
                  + "|"
                  + o.get("organization_id")
                  + ": carried by its invitation");
        return Result.note(notes);
      }
      case "directory" -> {
        String type = String.valueOf(o.get("type"));
        if (!Directories.scimType(type))
          return new Result(
              "skipped", "not supported: a " + type + " directory stays on WorkOS (not SCIM)");
        OrganizationModel org =
            new Directory(ctx).orgByPublicId(String.valueOf(o.get("organization_id")));
        if (org == null) throw new IllegalArgumentException("organization not imported");
        new Directories(ctx).importDirectory(org, o);
        return Result.ok();
      }
      case "directory_user" -> {
        return Result.note(new DirectoryUsers(ctx).importUser(o));
      }
      case "directory_group" -> {
        return Result.note(new DirectoryGroups(ctx).importGroup(o));
      }
      case "invitation" -> {
        if (!"pending".equals(o.get("state")))
          return new Result("skipped", "not pending (" + o.get("state") + ")");
        String om = pendingMembershipId(ctx, o);
        new Invitations(ctx).importInvitation(o, om);
        return Result.ok();
      }
      case "webhook_endpoint" -> {
        WosMigrationEntity m = new Migration(ctx).row();
        boolean enabled =
            m != null && m.getCutoverAt() != null && "enabled".equals(o.get("status"));
        List<String> dropped = new Webhooks(ctx).importEndpoint(o, enabled);
        List<String> notes = new ArrayList<>();
        notes.add("disabled until cutover");
        if (!dropped.isEmpty())
          notes.add("event types TwerkOS does not send: " + String.join(", ", dropped));
        return new Result("note", String.join("; ", notes));
      }
      default -> throw new IllegalStateException("unknown kind " + it.kind());
    }
  }

  /** Organization attribute: the IT contacts WorkOS had for the organization (comma separated). */
  public static final String IT_CONTACTS_ATTR = "workos.it_contacts";

  /**
   * The ID of WorkOS's pending membership for an invitation's organization and email, read from
   * the membership items the memberships step recorded ("pending: carried by ..."), or null.
   */
  private static String pendingMembershipId(Ctx ctx, Map<String, Object> inv) {
    Object org = inv.get("organization_id");
    if (org == null) return null;
    UserModel u = new Directory(ctx).userByEmail(String.valueOf(inv.get("email")));
    if (u == null) return null;
    String userId = u.getFirstAttribute(Directory.ID_ATTR);
    return ctx.em
        .createQuery(
            "select i.workosId from WosMigrationItemEntity i where i.realmId = :r and i.kind = 'membership' and i.message like :m",
            String.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("m", "pending:%" + userId + "|" + org + "%")
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  /** Links WorkOS OAuth identities to the environment's social providers of the same kind. */
  private static List<String> identities(Ctx ctx, Map<String, Object> o) {
    UserModel u = new Directory(ctx).userByPublicId(String.valueOf(o.get("user_id")));
    if (u == null) throw new IllegalArgumentException("user not imported");
    List<String> notes = new ArrayList<>();
    if (!(o.get("identities") instanceof List<?> l)) return notes;
    for (Object x : l) {
      if (!(x instanceof Map<?, ?> idn)) continue;
      String provider = String.valueOf(idn.get("provider"));
      String subject = String.valueOf(idn.get("idp_id"));
      IdentityProviderModel idp = socialProvider(ctx, provider);
      if (idp == null) {
        notes.add(
            provider
                + ": no such provider in this environment, the user links it at the next sign-in");
        continue;
      }
      if (ctx.session.users().getFederatedIdentity(ctx.realm, u, idp.getAlias()) != null) continue;
      ctx.session
          .users()
          .addFederatedIdentity(
              ctx.realm, u, new FederatedIdentityModel(idp.getAlias(), subject, u.getEmail()));
    }
    return notes;
  }

  private static IdentityProviderModel socialProvider(Ctx ctx, String workosProvider) {
    String alias =
        switch (workosProvider) {
          case "GoogleOAuth" -> "google";
          case "MicrosoftOAuth" -> "microsoft";
          case "GitHubOAuth" -> "github";
          case "AppleOAuth" -> "apple";
          default -> workosProvider.toLowerCase().replace("oauth", "");
        };
    IdentityProviderModel idp = ctx.session.identityProviders().getByAlias(alias);
    return idp != null && idp.isEnabled() ? idp : null;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> cast(Map<?, ?> m) {
    return (Map<String, Object>) m;
  }

  private static String emptyToNull(String s) {
    return s == null || s.isEmpty() ? null : s;
  }
}
