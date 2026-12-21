package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.representation.ApplicationRepresentation;
import io.phasetwo.keycloak.workos.util.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserCredentialModel;
import org.keycloak.models.UserModel;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;

/**
 * Environment templates (D-68): JSON files in the template directory that the server applies at
 * start, each once per database. A template creates environments (with their roles, applications,
 * API keys, OIDC clients, organizations and users) and team members. An environment whose realm
 * exists already is left alone. The image ships no template; nothing happens unless a file is
 * mounted. Strings may name environment variables: {@code ${NAME}} or {@code ${NAME:-default}}.
 *
 * <p>The format is described in docs/templates.md; {@code demo/templates/demo.json} is an example.
 */
@JBossLog
public final class Templates {
  /** Master realm attribute prefix: a template file that has been applied. */
  public static final String APPLIED = WorkOS.CONFIG_PREFIX + ".template.";

  private static final Pattern VAR =
      Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)(?::-([^}]*))?}");
  private static final Map<String, String> TEAM_ROLES =
      Map.of(
          "admin", TeamRoles.ADMIN,
          "developer", TeamRoles.DEVELOPER,
          "sandbox-developer", TeamRoles.SANDBOX_DEVELOPER,
          "support", TeamRoles.SUPPORT,
          "support-viewer", TeamRoles.SUPPORT_VIEWER);

  private Templates() {}

  /** The template files of a directory, by name; none when it does not exist. */
  public static List<Path> files(Path dir) {
    if (dir == null || !Files.isDirectory(dir)) return List.of();
    try (Stream<Path> s = Files.list(dir)) {
      return s.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
    } catch (IOException e) {
      log.warnf("Cannot list the template directory %s: %s", dir, e.getMessage());
      return List.of();
    }
  }

  /** Whether the file has been applied on this database. */
  public static boolean applied(KeycloakSession session, Path file) {
    RealmModel master = session.realms().getRealmByName(Config.getAdminRealm());
    return master == null || master.getAttribute(APPLIED + file.getFileName()) != null;
  }

  /**
   * Applies one template file in the caller's transaction and records it as applied.
   *
   * @throws IOException when the file cannot be read
   * @throws IllegalArgumentException for malformed JSON or a value a service refuses
   */
  public static void apply(KeycloakSession session, Path file) throws IOException {
    Map<String, Object> t = expand(Json.read(Files.readString(file)), System::getenv);
    RealmModel master = session.realms().getRealmByName(Config.getAdminRealm());
    for (Map<String, Object> e : list(t.get("environments"))) environment(session, e);
    if (t.get("team") instanceof Map<?, ?> team) {
      // the team members are master users; Keycloak's user cache needs the realm in the context
      RealmModel previous = session.getContext().getRealm();
      session.getContext().setRealm(master);
      try {
        team(session, master, cast(team));
      } finally {
        session.getContext().setRealm(previous);
      }
    }
    master.setAttribute(APPLIED + file.getFileName(), String.valueOf(System.currentTimeMillis()));
    log.infof("Applied the template %s", file.getFileName());
  }

  // ------------------------------------------------------------------ environments

  private static void environment(KeycloakSession session, Map<String, Object> e) {
    String name = str(e, "name");
    String realmName = str(e, "realm") != null ? str(e, "realm") : Environments.slug(name);
    if (session.realms().getRealmByName(realmName) != null) {
      log.infof(
          "Template: the realm %s exists already; environment %s left as it is", realmName, name);
      return;
    }
    Environments.create(
        session, name, realmName, str(e, "type"), str(e, "hostname"), str(e, "origin"));
    RealmModel realm = session.realms().getRealmByName(realmName);
    RealmModel previous = session.getContext().getRealm();
    session.getContext().setRealm(realm);
    try {
      Ctx ctx = new Ctx(session, realm);
      // the environment's permissions, before the roles that name them (D-134)
      for (Map<String, Object> p : list(e.get("permissions"))) {
        Roles roles = new Roles(ctx);
        if (roles.permission(str(p, "slug")) == null)
          roles.createPermission(
              Json.obj()
                  .with("slug", str(p, "slug"))
                  .with("name", str(p, "name") != null ? str(p, "name") : str(p, "slug"))
                  .with("description", str(p, "description")));
      }
      for (Map<String, Object> r : list(e.get("roles"))) {
        Roles roles = new Roles(ctx);
        String slug = str(r, "slug");
        if (roles.envRole(slug) == null)
          roles.createEnvRole(
              Json.obj()
                  .with("slug", slug)
                  .with("name", str(r, "name"))
                  .with("description", str(r, "description")));
        List<String> perms = strings(r.get("permissions"));
        if (!perms.isEmpty()) roles.setEnvRolePermissions(slug, perms, false);
      }
      for (Map<String, Object> a : list(e.get("applications"))) {
        new Environment(ctx)
            .putApplication(
                ApplicationRepresentation.builder()
                    .clientId(str(a, "client_id"))
                    .name(str(a, "name"))
                    .redirectUris(strings(a.get("redirect_uris")))
                    .logoutRedirectUris(strings(a.get("logout_uris")))
                    .initiateLoginUri(str(a, "initiate_login_uri"))
                    .corsOrigins(
                        a.containsKey("cors_origins") ? strings(a.get("cors_origins")) : null)
                    .build());
      }
      for (Map<String, Object> k : list(e.get("api_keys")))
        new ApiKeys(ctx).create(str(k, "name"), str(k, "value"));
      for (Map<String, Object> c : list(e.get("oidc_clients"))) oidcClient(session, realm, c);
      Map<String, String> orgIds = new LinkedHashMap<>();
      for (Map<String, Object> o : list(e.get("organizations"))) {
        List<Map<String, Object>> domains = new ArrayList<>();
        for (String d : strings(o.get("domains")))
          domains.add(Json.obj().with("domain", d).with("state", "verified"));
        Map<String, Object> created =
            new Orgs(ctx)
                .create(Json.obj().with("name", str(o, "name")).with("domain_data", domains));
        orgIds.put(str(o, "name"), (String) created.get("id"));
      }
      for (Map<String, Object> u : list(e.get("users"))) {
        Map<String, Object> body =
            Json.obj()
                .with("email", str(u, "email"))
                .with("password", str(u, "password"))
                .with("first_name", str(u, "first_name"))
                .with("last_name", str(u, "last_name"))
                .with("email_verified", !Boolean.FALSE.equals(u.get("email_verified")));
        String userId = (String) new Users(ctx).create(body).get("id");
        for (Map<String, Object> m : list(u.get("memberships"))) {
          String orgId = orgIds.get(str(m, "organization"));
          if (orgId == null)
            throw new IllegalArgumentException(
                "user " + str(u, "email") + ": no organization named " + str(m, "organization"));
          Map<String, Object> mb =
              Json.obj().with("user_id", userId).with("organization_id", orgId);
          if (str(m, "role") != null) mb.put("role_slug", str(m, "role"));
          new Members(ctx).create(mb);
        }
      }
      log.infof(
          "Template: created the environment %s (realm %s) at %s",
          name, realmName, str(e, "origin"));
    } finally {
      session.getContext().setRealm(previous);
    }
  }

  /** A plain OIDC client of Keycloak's standard flow: public, PKCE S256. */
  private static void oidcClient(KeycloakSession session, RealmModel realm, Map<String, Object> c) {
    String clientId = str(c, "client_id");
    if (session.clients().getClientByClientId(realm, clientId) != null) return;
    ClientModel m = session.clients().addClient(realm, clientId);
    m.setName(str(c, "name") != null ? str(c, "name") : clientId);
    m.setEnabled(true);
    m.setProtocol(OIDCLoginProtocol.LOGIN_PROTOCOL);
    m.setPublicClient(true);
    m.setStandardFlowEnabled(true);
    m.setDirectAccessGrantsEnabled(false);
    m.setImplicitFlowEnabled(false);
    m.setRedirectUris(Set.copyOf(strings(c.get("redirect_uris"))));
    m.setWebOrigins(Set.of("+"));
    m.setAttribute("pkce.code.challenge.method", "S256");
    m.setAttribute(
        "post.logout.redirect.uris",
        String.join("##", strings(c.get("post_logout_redirect_uris"))));
  }

  // ------------------------------------------------------------------ team

  private static void team(KeycloakSession session, RealmModel master, Map<String, Object> team) {
    if (str(team, "name") != null) master.setDisplayName(str(team, "name"));
    for (Map<String, Object> m : list(team.get("members"))) {
      String role = TEAM_ROLES.get(str(m, "role") == null ? "admin" : str(m, "role"));
      if (role == null)
        throw new IllegalArgumentException(
            "team member " + str(m, "email") + ": unknown role " + str(m, "role"));
      RoleModel teamRole = master.getRole(role);
      if (teamRole == null)
        throw new IllegalArgumentException("team roles exist once an environment exists; add one");
      String email = str(m, "email");
      UserModel u = session.users().getUserByEmail(master, email);
      if (u == null) {
        u = session.users().addUser(master, email);
        u.setEmail(email);
        u.setEmailVerified(true);
        u.setEnabled(true);
        u.setFirstName(str(m, "first_name"));
        u.setLastName(str(m, "last_name"));
        if (str(m, "password") != null)
          u.credentialManager()
              .updateCredential(UserCredentialModel.password(str(m, "password"), false));
      }
      if (!TeamRoles.isMember(master, u)) u.grantRole(teamRole);
      log.infof("Template: %s is a team member (%s)", email, role);
    }
  }

  // ------------------------------------------------------------------ helpers

  /** Replaces ${NAME} and ${NAME:-default} in every string. Unset without a default: empty. */
  @SuppressWarnings("unchecked")
  static <T> T expand(T v, Function<String, String> env) {
    if (v instanceof String s) {
      Matcher m = VAR.matcher(s);
      StringBuilder out = new StringBuilder();
      while (m.find()) {
        String val = env.apply(m.group(1));
        if (val == null || val.isEmpty()) val = m.group(2) == null ? "" : m.group(2);
        m.appendReplacement(out, Matcher.quoteReplacement(val));
      }
      m.appendTail(out);
      return (T) out.toString();
    }
    if (v instanceof Map<?, ?> map) {
      Map<String, Object> out = new LinkedHashMap<>();
      map.forEach((k, x) -> out.put(String.valueOf(k), expand(x, env)));
      return (T) out;
    }
    if (v instanceof List<?> l) {
      List<Object> out = new ArrayList<>();
      for (Object x : l) out.add(expand(x, env));
      return (T) out;
    }
    return v;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> cast(Map<?, ?> m) {
    return (Map<String, Object>) m;
  }

  private static List<Map<String, Object>> list(Object o) {
    List<Map<String, Object>> out = new ArrayList<>();
    if (o instanceof List<?> l) for (Object x : l) if (x instanceof Map<?, ?> m) out.add(cast(m));
    return out;
  }

  private static List<String> strings(Object o) {
    List<String> out = new ArrayList<>();
    if (o instanceof List<?> l) for (Object x : l) if (x != null) out.add(String.valueOf(x));
    return out;
  }

  private static String str(Map<String, Object> m, String k) {
    return m.get(k) instanceof String s && !s.isBlank() ? s : null;
  }
}
