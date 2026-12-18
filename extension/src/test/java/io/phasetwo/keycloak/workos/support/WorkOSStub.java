package io.phasetwo.keycloak.workos.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * A stand-in for the WorkOS API in container tests (migration plan §9), reached by the Keycloak
 * container at {@code host.testcontainers.internal:<port>}. Each API key is its own WorkOS
 * environment, so tests are isolated by key.
 *
 * <p>It follows what the live API was observed to do (D-70, D-71, {@code .dev/captures/migration/}):
 * lists newest first by default, {@code order=asc}, {@code list_metadata.after} the last ID, {@code
 * limit} over 100 a 422; memberships listed only by organization or user, active only unless {@code
 * statuses} says otherwise; {@code /authorization/roles} not paginated; webhook endpoints with their
 * secret; the Events API with {@code events} required, {@code after} and {@code range_start}
 * exclusive, oldest first; the password grant's answers. Faults: 429 with {@code Retry-After}, and a
 * request that answers 500.
 */
public final class WorkOSStub implements AutoCloseable {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final AtomicLong SEQ = new AtomicLong(1_000_000);

  /** One fake WorkOS environment. */
  public static final class Env {
    public final String key;
    public final String clientId;
    public final List<Map<String, Object>> organizations = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> users = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> memberships = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> invitations = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> roles = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> permissions = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> connections = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> webhookEndpoints = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> directories = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> directoryUsers = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> directoryGroups = new CopyOnWriteArrayList<>();

    /** directory group id -> its members' directory user ids, in the order they joined. */
    public final Map<String, List<String>> groupMembers = new ConcurrentHashMap<>();

    /** Directory Sync: each directory's bearer token on its SCIM URL, by {@code external_key}. */
    public final Map<String, String> scimTokens = new ConcurrentHashMap<>();

    /**
     * Directory Sync: the {@code scim_user_…}/{@code scim_group_…} id the IdP holds for each
     * directory user and group, by its REST id; only the SCIM endpoint shows it (plan §7.1).
     */
    public final Map<String, String> scimIds = new ConcurrentHashMap<>();

    /** The SCIM id of a directory user or group (its REST map). */
    public String scimId(Map<String, Object> o) {
      return scimIds.get(String.valueOf(o.get("id")));
    }

    public final List<Map<String, Object>> events = new CopyOnWriteArrayList<>();
    public final Map<String, List<Map<String, Object>>> orgRoles = new ConcurrentHashMap<>();
    public final Map<String, List<String>> itContacts = new ConcurrentHashMap<>();
    public final Map<String, List<Map<String, Object>>> identities = new ConcurrentHashMap<>();

    /** email -> password; and email -> the answer code after a right password (null: 200). */
    public final Map<String, String> passwords = new ConcurrentHashMap<>();

    public final Map<String, String> outcomes = new ConcurrentHashMap<>();

    /** Requests seen, by path and query, for assertions. */
    public final List<String> requests = new CopyOnWriteArrayList<>();

    /** The next N requests answer 429 with Retry-After: 1. */
    public final AtomicInteger throttleNext = new AtomicInteger();

    /** A request whose path and query contain this answers 500 (cleared by setting null). */
    public volatile String failWhen;

    /** Runs once, before answering, the first request whose path and query contain {@link #hookWhen}. */
    public volatile Runnable hook;

    public volatile String hookWhen;

    Env(String key, String clientId) {
      this.key = key;
      this.clientId = clientId;
      roles.add(role("member", "Member", "EnvironmentRole", null));
    }

    // ------------------------------------------------------------------ fixtures

    public Map<String, Object> addOrganization(
        String name, String externalId, List<String[]> domains) {
      String id = id("org");
      Map<String, Object> o = obj("organization", id);
      o.put("name", name);
      o.put("allow_profiles_outside_organization", false);
      List<Object> ds = new ArrayList<>();
      for (String[] d : domains == null ? List.<String[]>of() : domains) {
        Map<String, Object> dm = obj("organization_domain", id("org_domain"));
        dm.put("organization_id", id);
        dm.put("domain", d[0]);
        dm.put("state", d[1]);
        dm.put("verification_strategy", "verified".equals(d[1]) ? "manual" : "dns");
        ds.add(dm);
      }
      o.put("domains", ds);
      o.put("metadata", new LinkedHashMap<>(Map.of("tier", "gold")));
      o.put("external_id", externalId);
      organizations.add(o);
      event("organization.created", o);
      return o;
    }

    public Map<String, Object> addUser(String email, String first, String last, boolean verified) {
      Map<String, Object> u = obj("user", id("user"));
      u.put("email", email);
      u.put("email_verified", verified);
      u.put("first_name", first);
      u.put("last_name", last);
      u.put("name", null);
      u.put("profile_picture_url", null);
      u.put("metadata", new LinkedHashMap<>());
      u.put("last_sign_in_at", null);
      u.put("locale", null);
      u.put("external_id", null);
      users.add(u);
      event("user.created", u);
      return u;
    }

    public void updateUser(Map<String, Object> u, String key, Object value) {
      u.put(key, value);
      u.put("updated_at", now());
      event("user.updated", u);
    }

    public void deleteUser(Map<String, Object> u) {
      users.remove(u);
      for (Map<String, Object> m : List.copyOf(memberships))
        if (u.get("id").equals(m.get("user_id"))) {
          memberships.remove(m);
          event("organization_membership.deleted", m);
        }
      event("user.deleted", u);
    }

    public void deleteOrganization(Map<String, Object> o) {
      organizations.remove(o);
      for (Map<String, Object> m : List.copyOf(memberships))
        if (o.get("id").equals(m.get("organization_id"))) {
          memberships.remove(m);
          event("organization_membership.deleted", m);
        }
      event("organization.deleted", o);
    }

    public Map<String, Object> addMembership(
        Map<String, Object> org, Map<String, Object> user, String status, String... roleSlugs) {
      Map<String, Object> m = obj("organization_membership", id("om"));
      m.put("organization_id", org.get("id"));
      m.put("organization_name", org.get("name"));
      m.put("user_id", user.get("id"));
      m.put("status", status);
      m.put("directory_managed", false);
      String[] slugs = roleSlugs.length == 0 ? new String[] {"member"} : roleSlugs;
      m.put("role", Map.of("slug", slugs[0]));
      List<Object> rs = new ArrayList<>();
      for (String s : slugs) rs.add(Map.of("slug", s));
      m.put("roles", rs);
      m.put("custom_attributes", Map.of());
      memberships.add(m);
      event("organization_membership.created", m);
      return m;
    }

    public Map<String, Object> addInvitation(String email, Map<String, Object> org, String state) {
      Map<String, Object> i = obj("invitation", id("invitation"));
      i.put("email", email);
      i.put("state", state);
      i.put("accepted_at", null);
      i.put("revoked_at", null);
      i.put("expires_at", Instant.now().plusSeconds(7 * 86400).toString());
      i.put("organization_id", org == null ? null : org.get("id"));
      i.put("inviter_user_id", null);
      i.put("accepted_user_id", null);
      i.put("role_slug", "member");
      i.put("token", "tok" + SEQ.incrementAndGet() + "abcdefghijklmnop");
      i.put("accept_invitation_url", "https://auth.example.test/invite?invitation_token=x");
      invitations.add(i);
      event("invitation.created", i);
      return i;
    }

    public Map<String, Object> addRole(String slug, String name, String... permissionSlugs) {
      Map<String, Object> r = role(slug, name, "EnvironmentRole", null);
      r.put("permissions", List.of(permissionSlugs));
      roles.add(r);
      event("role.created", r);
      return r;
    }

    public Map<String, Object> addOrgRole(Map<String, Object> org, String slug, String name) {
      Map<String, Object> r = role(slug, name, "OrganizationRole", String.valueOf(org.get("id")));
      orgRoles
          .computeIfAbsent(String.valueOf(org.get("id")), k -> new CopyOnWriteArrayList<>())
          .add(r);
      event("organization_role.created", r);
      return r;
    }

    public Map<String, Object> addPermission(String slug, String name) {
      Map<String, Object> p = obj("permission", id("permission"));
      p.put("slug", slug);
      p.put("name", name);
      p.put("description", null);
      p.put("system", false);
      p.put("resource_type_slug", "organization");
      permissions.add(p);
      event("permission.created", p);
      return p;
    }

    public Map<String, Object> addConnection(Map<String, Object> org, String type, String name) {
      Map<String, Object> c = obj("connection", id("conn"));
      c.put("organization_id", org.get("id"));
      c.put("connection_type", type);
      c.put("name", name);
      c.put("state", "active");
      c.put("status", "linked");
      c.put("domains", List.of());
      connections.add(c);
      return c;
    }

    public Map<String, Object> addWebhookEndpoint(String url, String... eventNames) {
      Map<String, Object> w = obj("webhook_endpoint", id("we"));
      w.put("endpoint_url", url);
      w.put("secret", "whsec" + SEQ.incrementAndGet() + "ABCDEFGHIJKLMNOPQRSTUV");
      w.put("status", "enabled");
      w.put("events", List.of(eventNames));
      webhookEndpoints.add(w);
      return w;
    }

    // Directory Sync, with the fields and order of captures/dsync/ (workos-directories.json,
    // workos-directory-users.json)

    /** A directory of the organization: {@code type} e.g. {@code okta scim v2.0}, state linked. */
    public Map<String, Object> addDirectory(Map<String, Object> org, String type, String name) {
      Map<String, Object> d = new LinkedHashMap<>();
      d.put("object", "directory");
      d.put("id", id("directory"));
      d.put("organization_id", org.get("id"));
      d.put("name", name);
      d.put("external_key", "ext" + SEQ.incrementAndGet() + "ABCDEFGH");
      d.put("type", type);
      d.put("state", "linked");
      d.put("created_at", now());
      d.put("updated_at", now());
      directories.add(d);
      event("dsync.activated", d);
      return d;
    }

    /**
     * Gives the directory a bearer token for its SCIM URL ({@code se_} and 25 letters or digits,
     * as WorkOS mints them) and returns it.
     */
    public String scimToken(Map<String, Object> directory) {
      String t = "se_" + String.format("STUB%021d", SEQ.incrementAndGet());
      scimTokens.put(String.valueOf(directory.get("external_key")), t);
      return t;
    }

    /** A directory user, {@code state} active or inactive, with the organization's roles. */
    public Map<String, Object> addDirectoryUser(
        Map<String, Object> directory,
        String email,
        String first,
        String last,
        String idpId,
        String state,
        Map<String, Object> customAttributes) {
      Map<String, Object> u = new LinkedHashMap<>();
      u.put("object", "directory_user");
      u.put("id", id("directory_user"));
      u.put("directory_id", directory.get("id"));
      u.put("organization_id", directory.get("organization_id"));
      u.put("idp_id", idpId);
      u.put("email", email);
      u.put("first_name", first);
      u.put("last_name", last);
      u.put("name", null);
      u.put("job_title", null);
      u.put("username", null);
      u.put("emails", List.of());
      u.put("state", state);
      u.put("raw_attributes", Map.of());
      u.put("custom_attributes", customAttributes == null ? Map.of() : customAttributes);
      u.put("created_at", now());
      u.put("updated_at", now());
      u.put("roles", List.of(Map.of("slug", "member")));
      u.put("role", Map.of("slug", "member"));
      scimIds.put(String.valueOf(u.get("id")), id("scim_user"));
      directoryUsers.add(u);
      event("dsync.user.created", u);
      return u;
    }

    public Map<String, Object> addDirectoryGroup(
        Map<String, Object> directory, String name, String idpId) {
      Map<String, Object> g = new LinkedHashMap<>();
      g.put("object", "directory_group");
      g.put("id", id("directory_group"));
      g.put("idp_id", idpId);
      g.put("directory_id", directory.get("id"));
      g.put("organization_id", directory.get("organization_id"));
      g.put("name", name);
      g.put("created_at", now());
      g.put("updated_at", now());
      g.put("raw_attributes", Map.of());
      scimIds.put(String.valueOf(g.get("id")), id("scim_group"));
      directoryGroups.add(g);
      event("dsync.group.created", g);
      return g;
    }

    public void addGroupMember(Map<String, Object> group, Map<String, Object> user) {
      groupMembers
          .computeIfAbsent(String.valueOf(group.get("id")), k -> new CopyOnWriteArrayList<>())
          .add(String.valueOf(user.get("id")));
      Map<String, Object> data = new LinkedHashMap<>();
      data.put("directory_id", group.get("directory_id"));
      data.put("user", user);
      data.put("group", group);
      event("dsync.group.user_added", data);
    }

    public void removeGroupMember(Map<String, Object> group, Map<String, Object> user) {
      groupMembers.getOrDefault(String.valueOf(group.get("id")), List.of()).remove(user.get("id"));
      Map<String, Object> data = new LinkedHashMap<>();
      data.put("directory_id", group.get("directory_id"));
      data.put("user", user);
      data.put("group", group);
      event("dsync.group.user_removed", data);
    }

    public void updateDirectoryUser(Map<String, Object> u, String key, Object value) {
      u.put(key, value);
      u.put("updated_at", now());
      event("dsync.user.updated", u);
    }

    /** WorkOS forgets a deleted directory user and its group memberships, without removals (D-100). */
    public void deleteDirectoryUser(Map<String, Object> u) {
      directoryUsers.remove(u);
      for (List<String> members : groupMembers.values()) members.remove(u.get("id"));
      event("dsync.user.deleted", u);
    }

    public void deleteDirectoryGroup(Map<String, Object> g) {
      directoryGroups.remove(g);
      groupMembers.remove(String.valueOf(g.get("id")));
      event("dsync.group.deleted", g);
    }

    /** The directory and its users and groups go, with {@code dsync.deleted} only (D-101). */
    public void deleteDirectory(Map<String, Object> d) {
      directories.remove(d);
      directoryUsers.removeIf(u -> d.get("id").equals(u.get("directory_id")));
      for (Map<String, Object> g : List.copyOf(directoryGroups))
        if (d.get("id").equals(g.get("directory_id"))) {
          directoryGroups.remove(g);
          groupMembers.remove(String.valueOf(g.get("id")));
        }
      Map<String, Object> data = new LinkedHashMap<>(d);
      data.put("state", "deleting");
      event("dsync.deleted", data);
    }

    /** Appends an event for an object, as WorkOS's Events API would list it. */
    public Map<String, Object> event(String name, Map<String, Object> data) {
      Map<String, Object> e = new LinkedHashMap<>();
      e.put("object", "event");
      e.put("id", id("event"));
      e.put("event", name);
      e.put("data", new LinkedHashMap<>(data));
      e.put("created_at", now());
      e.put("context", Map.of("client_id", clientId));
      events.add(e);
      return e;
    }

    private static Map<String, Object> role(String slug, String name, String type, String orgId) {
      Map<String, Object> r = obj("role", id("role"));
      r.put("slug", slug);
      r.put("name", name);
      r.put("description", null);
      r.put("type", type);
      r.put("resource_type_slug", "organization");
      r.put("permissions", List.of());
      if (orgId != null) r.put("organization_id", orgId);
      return r;
    }
  }

  /** A WorkOS-format ID whose order follows creation: prefix_ and 26 digits or capitals. */
  public static String id(String prefix) {
    return prefix + "_" + String.format("01%024d", SEQ.incrementAndGet());
  }

  static String now() {
    return Instant.ofEpochMilli(System.currentTimeMillis()).toString();
  }

  static Map<String, Object> obj(String object, String id) {
    Map<String, Object> o = new LinkedHashMap<>();
    o.put("object", object);
    o.put("id", id);
    o.put("created_at", now());
    o.put("updated_at", now());
    return o;
  }

  private final HttpServer server;
  private final Map<String, Env> envs = new ConcurrentHashMap<>();

  public WorkOSStub() throws IOException {
    server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext("/", this::handle);
    server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
    server.start();
  }

  public int port() {
    return server.getAddress().getPort();
  }

  /** A new, empty WorkOS environment with its own key and client ID. */
  public Env environment() {
    String key = "sk_test_" + "stub" + SEQ.incrementAndGet() + "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    Env e = new Env(key, "client_" + String.format("01%024d", SEQ.incrementAndGet()));
    envs.put(key, e);
    return e;
  }

  @Override
  public void close() {
    server.stop(0);
  }

  // ------------------------------------------------------------------ HTTP

  private void handle(HttpExchange x) throws IOException {
    try {
      String path = x.getRequestURI().getRawPath();
      String rawQuery = x.getRequestURI().getRawQuery();
      Map<String, List<String>> q = query(rawQuery);
      if ("POST".equals(x.getRequestMethod()) && "/user_management/authenticate".equals(path)) {
        authenticate(x);
        return;
      }
      if (path.startsWith("/scim/v2.0/")) {
        scim(x, path, rawQuery);
        return;
      }
      String auth = x.getRequestHeaders().getFirst("Authorization");
      Env env = auth != null && auth.startsWith("Bearer ") ? envs.get(auth.substring(7)) : null;
      if (env == null) {
        send(x, 401, Map.of("message", "Unauthorized"));
        return;
      }
      if (!"GET".equals(x.getRequestMethod())) {
        send(x, 405, Map.of("message", "the stub only reads"));
        return;
      }
      String pq = path + (rawQuery == null ? "" : "?" + rawQuery);
      env.requests.add(pq);
      if (env.throttleNext.get() > 0 && env.throttleNext.getAndDecrement() > 0) {
        x.getResponseHeaders().add("Retry-After", "1");
        send(x, 429, Map.of("message", "Too Many Requests"));
        return;
      }
      Runnable h = env.hook;
      if (h != null && env.hookWhen != null && pq.contains(env.hookWhen)) {
        env.hook = null;
        h.run();
      }
      String fail = env.failWhen;
      if (fail != null && pq.contains(fail)) {
        send(x, 500, Map.of("message", "Internal Server Error"));
        return;
      }
      route(x, env, path, q);
    } catch (Exception e) {
      send(x, 500, Map.of("message", String.valueOf(e)));
    }
  }

  private void route(HttpExchange x, Env env, String path, Map<String, List<String>> q)
      throws IOException {
    String[] p = path.substring(1).split("/");
    switch (p[0]) {
      case "organizations" -> {
        if (p.length == 1) list(x, env.organizations, q, o -> true);
        else if (p.length == 2) one(x, env.organizations, p[1], "Organization");
        else if ("it_contacts".equals(p[2])) {
          List<Map<String, Object>> cs = new ArrayList<>();
          for (String e : env.itContacts.getOrDefault(p[1], List.of())) {
            Map<String, Object> c = obj("it_contact", id("itc"));
            c.put("email", e);
            cs.add(c);
          }
          send(x, 200, page(cs, null));
        } else if ("roles".equals(p[2])) orgRoles(x, env, p[1]);
        else send(x, 404, Map.of("message", "Not Found"));
      }
      case "user_management" -> {
        switch (p[1]) {
          case "users" -> {
            if (p.length == 2) {
              String email = first(q, "email");
              list(
                  x,
                  env.users,
                  q,
                  u -> email == null || email.equalsIgnoreCase(String.valueOf(u.get("email"))));
            } else if (p.length == 3) one(x, env.users, p[2], "User");
            else send(x, 200, env.identities.getOrDefault(p[2], List.of()));
          }
          case "organization_memberships" -> {
            if (p.length == 3) {
              one(x, env.memberships, p[2], "Organization Membership");
              return;
            }
            String org = first(q, "organization_id"), user = first(q, "user_id");
            if (org == null && user == null) {
              send(
                  x,
                  400,
                  Map.of(
                      "message",
                      "At least one of organization_id or user_id must be provided.",
                      "code",
                      "missing_user_id_or_organization_id"));
              return;
            }
            List<String> statuses = q.getOrDefault("statuses", List.of("active"));
            List<String> st = new ArrayList<>();
            for (String s : statuses) st.addAll(List.of(s.split(",")));
            list(
                x,
                env.memberships,
                q,
                m ->
                    (org == null || org.equals(m.get("organization_id")))
                        && (user == null || user.equals(m.get("user_id")))
                        && st.contains(String.valueOf(m.get("status"))));
          }
          case "invitations" -> {
            if (p.length == 2) list(x, env.invitations, q, i -> true);
            else one(x, env.invitations, p[2], "Invitation");
          }
          default -> send(x, 404, Map.of("message", "Not Found"));
        }
      }
      case "authorization" -> {
        if ("roles".equals(p[1])) send(x, 200, Map.of("object", "list", "data", env.roles));
        else if ("permissions".equals(p[1])) list(x, env.permissions, q, r -> true);
        else if ("organizations".equals(p[1]) && p.length == 4 && "roles".equals(p[3]))
          orgRoles(x, env, p[2]);
        else send(x, 404, Map.of("message", "Not Found"));
      }
      case "connections" -> {
        if (p.length == 1) list(x, env.connections, q, c -> true);
        else if (p.length == 2) one(x, env.connections, p[1], "Connection");
        else
          send(
              x,
              404,
              Map.of(
                  "message",
                  "This endpoint is part of the Connections API migration capabilities, which are not enabled for your environment. Contact support@workos.com to enable them."));
      }
      case "webhook_endpoints" -> list(x, env.webhookEndpoints, q, w -> true);
      case "directories" -> directories(x, env, p, q);
      case "directory_users" -> {
        if (p.length == 2) {
          one(x, env.directoryUsers, p[1], "Directory User");
          return;
        }
        String dir = first(q, "directory"), group = first(q, "group");
        if (dir == null && group == null) {
          send(x, 422, Map.of("message", "Validation failed", "code", "invalid_request"));
          return;
        }
        list(
            x,
            env.directoryUsers,
            q,
            u -> (dir == null || dir.equals(u.get("directory_id"))) && inGroup(env, group, u));
      }
      case "directory_groups" -> {
        if (p.length == 2) {
          for (Map<String, Object> g : env.directoryGroups)
            if (p[1].equals(g.get("id"))) {
              send(x, 200, g);
              return;
            }
          send(x, 404, Map.of("message", "Not Found"));
          return;
        }
        String dir = first(q, "directory"), user = first(q, "user");
        if (dir == null && user == null) {
          send(x, 422, Map.of("message", "Validation failed", "code", "invalid_request"));
          return;
        }
        list(
            x,
            env.directoryGroups,
            q,
            g -> (dir == null || dir.equals(g.get("directory_id"))) && hasMember(env, user, g));
      }
      case "events" -> events(x, env, q);
      default -> send(x, 404, Map.of("message", "Not Found"));
    }
  }

  /**
   * {@code /directories[/{id}[/users|groups[/{id}]]]}. The stub's cursors are relative; WorkOS's
   * are absolute (D-101, D-102), which agree for {@code order=asc}, the import's order.
   */
  private void directories(HttpExchange x, Env env, String[] p, Map<String, List<String>> q)
      throws IOException {
    if (p.length == 1) {
      list(x, env.directories, q, d -> true);
      return;
    }
    String dir = p[1];
    if (env.directories.stream().noneMatch(d -> dir.equals(d.get("id")))) {
      send(
          x,
          404,
          Map.of("message", "Directory not found: '" + dir + "'.", "code", "entity_not_found"));
      return;
    }
    if (p.length == 2) one(x, env.directories, dir, "Directory");
    else if ("users".equals(p[2]) && p.length == 3) {
      String group = first(q, "group"), idp = first(q, "idp_id"), email = first(q, "email");
      list(
          x,
          env.directoryUsers,
          q,
          u ->
              dir.equals(u.get("directory_id"))
                  && inGroup(env, group, u)
                  && (idp == null || idp.equals(u.get("idp_id")))
                  && (email == null || email.equalsIgnoreCase(String.valueOf(u.get("email")))));
    } else if ("users".equals(p[2]))
      one(
          x,
          env.directoryUsers.stream().filter(u -> dir.equals(u.get("directory_id"))).toList(),
          p[3],
          "Directory User");
    else if ("groups".equals(p[2]) && p.length == 3) {
      String user = first(q, "user");
      list(
          x,
          env.directoryGroups,
          q,
          g -> dir.equals(g.get("directory_id")) && hasMember(env, user, g));
    } else if ("groups".equals(p[2]))
      one(
          x,
          env.directoryGroups.stream().filter(g -> dir.equals(g.get("directory_id"))).toList(),
          p[3],
          "Directory Group");
    else send(x, 404, Map.of("message", "Not Found"));
  }

  private static boolean inGroup(Env env, String group, Map<String, Object> u) {
    return group == null || env.groupMembers.getOrDefault(group, List.of()).contains(u.get("id"));
  }

  private static boolean hasMember(Env env, String user, Map<String, Object> g) {
    return user == null
        || env.groupMembers.getOrDefault(String.valueOf(g.get("id")), List.of()).contains(user);
  }

  private void orgRoles(HttpExchange x, Env env, String orgId) throws IOException {
    if (env.organizations.stream().noneMatch(o -> orgId.equals(o.get("id")))) {
      send(
          x,
          404,
          Map.of(
              "message", "Organization not found: '" + orgId + "'.", "code", "entity_not_found"));
      return;
    }
    List<Map<String, Object>> out = new ArrayList<>(env.roles);
    out.addAll(env.orgRoles.getOrDefault(orgId, List.of()));
    send(x, 200, Map.of("object", "list", "data", out));
  }

  private void one(HttpExchange x, List<Map<String, Object>> l, String id, String what)
      throws IOException {
    for (Map<String, Object> o : l)
      if (id.equals(o.get("id"))) {
        send(x, 200, o);
        return;
      }
    send(
        x,
        404,
        Map.of(
            "message",
            what + " not found: '" + id + "'.",
            "code",
            "entity_not_found",
            "entity_id",
            id));
  }

  private void list(
      HttpExchange x,
      List<Map<String, Object>> all,
      Map<String, List<String>> q,
      Predicate<Map<String, Object>> keep)
      throws IOException {
    int limit = q.containsKey("limit") ? Integer.parseInt(first(q, "limit")) : 10;
    if (limit > 100) {
      send(
          x,
          422,
          Map.of(
              "message",
              "Validation failed",
              "errors",
              List.of(Map.of("field", "limit", "code", "limit must not be greater than 100"))));
      return;
    }
    boolean asc = "asc".equals(first(q, "order"));
    List<Map<String, Object>> sorted = new ArrayList<>(all.stream().filter(keep).toList());
    sorted.sort(Comparator.comparing(o -> String.valueOf(o.get("id"))));
    if (!asc) java.util.Collections.reverse(sorted);
    String after = first(q, "after");
    int start = 0;
    if (after != null) {
      start = sorted.size();
      for (int i = 0; i < sorted.size(); i++) {
        String id = String.valueOf(sorted.get(i).get("id"));
        if (asc ? id.compareTo(after) > 0 : id.compareTo(after) < 0) {
          start = i;
          break;
        }
      }
    }
    List<Map<String, Object>> pageData =
        sorted.subList(start, Math.min(sorted.size(), start + limit));
    String next =
        start + limit < sorted.size()
            ? String.valueOf(pageData.get(pageData.size() - 1).get("id"))
            : null;
    send(x, 200, page(pageData, next));
  }

  private static Map<String, Object> page(List<Map<String, Object>> data, String after) {
    Map<String, Object> lm = new LinkedHashMap<>();
    lm.put("before", null);
    lm.put("after", after);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("object", "list");
    out.put("data", data);
    out.put("list_metadata", lm);
    return out;
  }

  private void events(HttpExchange x, Env env, Map<String, List<String>> q) throws IOException {
    String names = first(q, "events");
    if (names == null) {
      send(
          x,
          400,
          Map.of(
              "message",
              "One or more event names (e.g. dsync.user.created) must be provided using the events parameter.",
              "code",
              "invalid_events_request"));
      return;
    }
    String after = first(q, "after"), rangeStart = first(q, "range_start");
    if (after != null && rangeStart != null) {
      send(
          x,
          400,
          Map.of(
              "message",
              "Only one of range_start and after may be provided.",
              "code",
              "invalid_events_request"));
      return;
    }
    if (rangeStart != null
        && Instant.parse(rangeStart).isBefore(Instant.now().minusSeconds(90L * 86400))) {
      send(
          x,
          400,
          Map.of(
              "message",
              "Invalid range. Date ranges cannot be older than 90 days.",
              "code",
              "invalid_date_range_exception"));
      return;
    }
    List<String> wanted = new ArrayList<>();
    for (String n : q.get("events")) wanted.addAll(List.of(n.split(",")));
    int limit = q.containsKey("limit") ? Integer.parseInt(first(q, "limit")) : 10;
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> e : env.events) {
      if (!wanted.contains(String.valueOf(e.get("event")))) continue;
      String id = String.valueOf(e.get("id"));
      if (after != null && id.compareTo(after) <= 0) continue;
      if (rangeStart != null
          && Instant.parse(String.valueOf(e.get("created_at"))).isBefore(Instant.parse(rangeStart)))
        continue;
      out.add(e);
      if (out.size() >= limit) break;
    }
    Map<String, Object> lm = new LinkedHashMap<>();
    lm.put("after", out.isEmpty() ? null : out.get(out.size() - 1).get("id"));
    send(x, 200, Map.of("object", "list", "data", out, "list_metadata", lm));
  }

  @SuppressWarnings("unchecked")
  private void authenticate(HttpExchange x) throws IOException {
    Map<String, Object> b = JSON.readValue(x.getRequestBody(), Map.class);
    Env env = envs.get(String.valueOf(b.get("client_secret")));
    if (env == null || !env.clientId.equals(b.get("client_id"))) {
      send(
          x, 400, Map.of("error", "invalid_client", "error_description", "Invalid client secret."));
      return;
    }
    env.requests.add("POST /user_management/authenticate");
    String email = String.valueOf(b.get("email")).toLowerCase();
    String pw = env.passwords.get(email);
    if (pw == null || !pw.equals(b.get("password"))) {
      send(
          x,
          400,
          Map.of(
              "code",
              "invalid_credentials",
              "message",
              "Invalid credentials for '" + email + "'."));
      return;
    }
    String outcome = env.outcomes.get(email);
    if (outcome == null) {
      send(
          x,
          200,
          Map.of(
              "user",
              Map.of("email", email),
              "authentication_method",
              "Password",
              "access_token",
              "x",
              "refresh_token",
              "y"));
      return;
    }
    int status = "sso_required".equals(outcome) ? 400 : 403;
    send(
        x,
        status,
        Map.of("code", outcome, "message", outcome, "pending_authentication_token", "p"));
  }

  /**
   * A directory's SCIM endpoint, {@code /scim/v2.0/{external_key}/…} (Phase 0.1), with the bearer
   * token of {@link Env#scimToken}: {@code GET /Users} answers 200 with a {@code ListResponse}, a
   * wrong or missing token WorkOS's SCIM 401 ({@code workos-okta-scim-files.json}), an unknown key
   * 404. Each request is recorded in the environment's {@code requests} without its token; {@code
   * failWhen} answers 500 here too.
   */
  private void scim(HttpExchange x, String path, String rawQuery) throws IOException {
    String[] p = path.substring("/scim/v2.0/".length()).split("/");
    Env env = null;
    for (Env e : envs.values())
      if (e.directories.stream().anyMatch(d -> p[0].equals(d.get("external_key")))) env = e;
    if (env == null) {
      send(x, 404, Map.of("message", "Not Found"));
      return;
    }
    String pq = x.getRequestMethod() + " " + path + (rawQuery == null ? "" : "?" + rawQuery);
    env.requests.add(pq);
    String fail = env.failWhen;
    if (fail != null && pq.contains(fail)) {
      send(x, 500, Map.of("message", "Internal Server Error"));
      return;
    }
    String auth = x.getRequestHeaders().getFirst("Authorization");
    String token = env.scimTokens.get(p[0]);
    if (token == null || auth == null || !auth.equals("Bearer " + token)) {
      Map<String, Object> err = new LinkedHashMap<>();
      err.put("schemas", List.of("urn:ietf:params:scim:api:messages:2.0:Error"));
      err.put("detail", "Unauthorized");
      err.put("status", "401");
      send(x, 401, err);
      return;
    }
    if (!"GET".equals(x.getRequestMethod()) || p.length < 2 || p.length > 3) {
      send(x, 404, Map.of("message", "Not Found"));
      return;
    }
    Map<String, Object> directory =
        env.directories.stream().filter(d -> p[0].equals(d.get("external_key"))).findFirst().get();
    boolean users = "Users".equals(p[1]);
    if (!users && !"Groups".equals(p[1])) {
      send(x, 404, Map.of("message", "Not Found"));
      return;
    }
    List<Map<String, Object>> all = new ArrayList<>();
    for (Map<String, Object> o : users ? env.directoryUsers : env.directoryGroups)
      if (directory.get("id").equals(o.get("directory_id")))
        all.add(users ? scimUser(env, o) : scimGroup(env, o));
    if (p.length == 3) {
      Map<String, Object> one =
          all.stream().filter(r -> p[2].equals(r.get("id"))).findFirst().orElse(null);
      if (one != null) {
        send(x, 200, one);
        return;
      }
      Map<String, Object> err = new LinkedHashMap<>();
      err.put("detail", (users ? "User '" : "Group '") + p[2] + "' not found");
      err.put("schemas", List.of("urn:ietf:params:scim:api:messages:2.0:Error"));
      err.put("status", "404");
      send(x, 404, err);
      return;
    }
    // WorkOS's paging (workos-scim-reads.json): 1-based startIndex, 0 read as 1; any count
    Map<String, List<String>> q = query(rawQuery);
    int start =
        Math.max(1, Integer.parseInt(Objects.requireNonNullElse(first(q, "startIndex"), "1")));
    int count = Integer.parseInt(Objects.requireNonNullElse(first(q, "count"), "100"));
    List<Map<String, Object>> page =
        all.subList(Math.min(all.size(), start - 1), Math.min(all.size(), start - 1 + count));
    Map<String, Object> list = new LinkedHashMap<>();
    list.put("schemas", List.of("urn:ietf:params:scim:api:messages:2.0:ListResponse"));
    list.put("totalResults", all.size());
    list.put("Resources", page);
    list.put("startIndex", start);
    list.put("itemsPerPage", page.size());
    send(x, 200, list);
  }

  /**
   * WorkOS's SCIM record of a directory user, as the IdP sent it (keys in WorkOS's order,
   * workos-scim-reads.json): the IdP's {@code userName} is the email here.
   */
  private static Map<String, Object> scimUser(Env env, Map<String, Object> u) {
    Map<String, Object> r = new LinkedHashMap<>();
    Map<String, Object> name = new LinkedHashMap<>();
    if (u.get("first_name") != null) name.put("givenName", u.get("first_name"));
    if (u.get("last_name") != null) name.put("familyName", u.get("last_name"));
    r.put("name", name);
    if (u.get("job_title") != null) r.put("title", u.get("job_title"));
    r.put("active", "active".equals(u.get("state")));
    r.put("emails", List.of(Map.of("type", "work", "value", u.get("email"), "primary", true)));
    r.put(
        "schemas",
        List.of(
            "urn:ietf:params:scim:schemas:core:2.0:User",
            "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User"));
    r.put("userName", u.get("username") != null ? u.get("username") : u.get("email"));
    if (u.get("idp_id") != null) r.put("externalId", u.get("idp_id"));
    r.put("id", env.scimId(u));
    r.put("meta", meta("User", u));
    return r;
  }

  /** WorkOS's SCIM record of a directory group: {@code externalId} unless it is the name. */
  private static Map<String, Object> scimGroup(Env env, Map<String, Object> g) {
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:Group"));
    if (g.get("idp_id") != null && !g.get("idp_id").equals(g.get("name")))
      r.put("externalId", g.get("idp_id"));
    r.put("displayName", g.get("name"));
    List<Object> members = new ArrayList<>();
    for (String m : env.groupMembers.getOrDefault(String.valueOf(g.get("id")), List.of())) {
      Map<String, Object> u =
          env.directoryUsers.stream().filter(d -> m.equals(d.get("id"))).findFirst().orElse(null);
      if (u != null) members.add(Map.of("value", env.scimIds.get(m), "display", u.get("email")));
    }
    r.put("members", members);
    r.put("id", env.scimId(g));
    r.put("meta", meta("Group", g));
    return r;
  }

  private static Map<String, Object> meta(String type, Map<String, Object> o) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("resourceType", type);
    m.put("created", o.get("created_at"));
    m.put("lastModified", o.get("updated_at"));
    return m;
  }

  private static String first(Map<String, List<String>> q, String k) {
    List<String> v = q.get(k);
    return v == null || v.isEmpty() ? null : v.get(0);
  }

  private static Map<String, List<String>> query(String raw) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    if (raw == null || raw.isEmpty()) return out;
    for (String part : raw.split("&")) {
      int i = part.indexOf('=');
      String k = URLDecoder.decode(i < 0 ? part : part.substring(0, i), StandardCharsets.UTF_8);
      String v = i < 0 ? "" : URLDecoder.decode(part.substring(i + 1), StandardCharsets.UTF_8);
      out.computeIfAbsent(k, z -> new ArrayList<>()).add(v);
    }
    return out;
  }

  private static void send(HttpExchange x, int status, Object body) throws IOException {
    byte[] b = JSON.writeValueAsBytes(body);
    x.getResponseHeaders().add("Content-Type", "application/json");
    x.sendResponseHeaders(status, b.length);
    x.getResponseBody().write(b);
    x.close();
  }
}
