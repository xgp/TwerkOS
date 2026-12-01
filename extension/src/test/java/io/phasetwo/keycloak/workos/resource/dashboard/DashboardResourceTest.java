package io.phasetwo.keycloak.workos.resource.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.path.json.JsonPath;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

/** The admin UI's API: /admin/realms/{realm}/workos/dashboard and the master environment list. */
class DashboardResourceTest extends AbstractTestBase {
  private static final String PASSWORD = "correct horse battery staple";
  private final List<String> masterUsers = new java.util.ArrayList<>();
  private final List<String> masterRoles = new java.util.ArrayList<>();

  @AfterEach
  void cleanupMaster() {
    RealmResource master = keycloak.realms().realm(REALM);
    for (String id : masterUsers) master.users().delete(id);
    for (String r : masterRoles) master.roles().deleteRole(r);
    masterUsers.clear();
    masterRoles.clear();
  }

  @Test
  void pingAsSupportViewerAndWithoutAToken() {
    Env env = createEnvironment();
    String token = teamMember(env.realm(), "view-users", "view-realm", "view-events");

    JsonPath ping =
        dashboard(token, env.realm(), "ping").get().then().statusCode(200).extract().jsonPath();
    assertThat(ping.getString("object"), is("dashboard_ping"));
    assertThat(ping.getString("environment.id"), startsWith("environment_"));
    assertThat(ping.getString("environment.type"), is("staging"));
    assertThat(ping.getString("environment.realm"), is(env.realm()));
    assertThat(ping.getString("environment.hostname"), is(env.host()));
    assertThat(ping.getBoolean("permissions.view_users"), is(true));
    assertThat(ping.getBoolean("permissions.manage_users"), is(false));
    assertThat(ping.getBoolean("permissions.view_events"), is(true));
    assertThat(ping.getBoolean("permissions.manage_realm"), is(false));
    assertThat(ping.getBoolean("permissions.manage_clients"), is(false));

    dashboard(null, env.realm(), "ping").get().then().statusCode(401);
    // the master admin may do everything
    JsonPath admin =
        dashboard(getAdminAccessToken(), env.realm(), "ping")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(admin.getBoolean("permissions.manage_realm"), is(true));
  }

  @Test
  void pingNeedsViewRealmAndAnEnvironment() {
    Env env = createEnvironment();
    // view-users alone does not include view-realm
    String usersOnly = teamMember(env.realm(), "view-users");
    dashboard(usersOnly, env.realm(), "ping").get().then().statusCode(403);
    // a realm that is not an environment
    String plain = createRealm();
    dashboard(getAdminAccessToken(), plain, "ping").get().then().statusCode(404);
  }

  @Test
  void environmentsListsWhatTheCallerCanSeeOnMasterOnly() {
    Env a = withType(createEnvironment(), "production");
    Env b = createEnvironment();
    String viewerOfA = teamMember(a.realm(), "view-users", "view-realm", "view-events");

    JsonPath seen =
        environments(viewerOfA, REALM).get().then().statusCode(200).extract().jsonPath();
    assertThat(seen.getString("object"), is("list"));
    assertThat(seen.getList("data.realm"), hasItem(a.realm()));
    assertThat(seen.getList("data.realm"), not(hasItem(b.realm())));
    Map<String, Object> first =
        seen.getList("data", Map.class).stream()
            .filter(e -> a.realm().equals(e.get("realm")))
            .findFirst()
            .orElseThrow();
    assertThat(first.get("type"), equalTo("production"));
    assertThat((String) first.get("id"), startsWith("environment_"));

    JsonPath all =
        environments(getAdminAccessToken(), REALM)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(all.getList("data.realm"), hasItem(b.realm()));

    environments(null, REALM).get().then().statusCode(401);
    // not served on an environment's realm
    environments(getAdminAccessToken(), a.realm()).get().then().statusCode(404);
  }

  @Test
  void environmentTypeIsValidatedAndTheIdIsStable() {
    Env env = createEnvironment();
    String id = admin(env.realm(), "environment").get().then().statusCode(200).extract().path("id");
    admin(env.realm(), "config")
        .body(Map.of("config", Map.of("environment-type", "prod")))
        .put()
        .then()
        .statusCode(400);
    // binding again keeps the ID
    admin(env.realm(), "environment")
        .body(Map.of("hostname", env.host(), "origin", "http://" + env.host() + ":8080"))
        .put()
        .then()
        .statusCode(204);
    assertThat(admin(env.realm(), "environment").get().then().extract().path("id"), equalTo(id));
  }

  @Test
  void bindingMaintainsTheTeamRoles() {
    Env env = createEnvironment();
    RealmResource master = keycloak.realms().realm(REALM);
    String clientId = master.clients().findByClientId(env.realm() + "-realm").get(0).getId();
    java.util.function.Function<String, List<String>> grants =
        role ->
            master.roles().get(role).getClientRoleComposites(clientId).stream()
                .map(RoleRepresentation::getName)
                .sorted()
                .toList();
    assertThat(
        grants.apply("dashboard-support-viewer"),
        is(List.of("view-events", "view-realm", "view-users")));
    assertThat(grants.apply("dashboard-support").contains("manage-users"), is(true));
    assertThat(grants.apply("dashboard-developer").contains("manage-clients"), is(true));
    assertThat(grants.apply("dashboard-admin").contains("manage-authorization"), is(true));
    assertThat(grants.apply("dashboard-sandbox-developer").contains("manage-realm"), is(true));

    // production: Sandbox Developer may only read
    withType(env, "production");
    assertThat(grants.apply("dashboard-sandbox-developer").contains("manage-realm"), is(false));
    assertThat(grants.apply("dashboard-sandbox-developer").contains("view-realm"), is(true));
    withType(env, "staging");
    assertThat(grants.apply("dashboard-sandbox-developer").contains("manage-realm"), is(true));

    // a team member holding the real team role reads and cannot write
    String token = teamMemberWithRole("dashboard-support-viewer");
    dashboard(token, env.realm(), "ping").get().then().statusCode(200);
    adminAs(token, env.realm(), "config")
        .body(Map.of("config", Map.of("multiple-roles", "true")))
        .put()
        .then()
        .statusCode(403);
  }

  @Test
  void teamIsForTeamMembersOnly() {
    createEnvironment();
    String member = teamMemberWithRole("dashboard-support-viewer");
    JsonPath team =
        adminAs(member, REALM, "team").get().then().statusCode(200).extract().jsonPath();
    assertThat(team.getString("object"), is("team"));
    assertThat(team.getLong("member_count") >= 1, is(true));
    // an admin-realm user without a team role
    String outsider =
        token(
            keycloak
                .realms()
                .realm(REALM)
                .users()
                .get(
                    createMasterUser(
                        "t-" + UUID.randomUUID().toString().substring(0, 8) + "@team.test"))
                .toRepresentation()
                .getUsername());
    adminAs(outsider, REALM, "team").get().then().statusCode(403);
    adminAs(null, REALM, "team").get().then().statusCode(401);
  }

  // ------------------------------------------------------------------ helpers

  private String teamMemberWithRole(String role) {
    RealmResource master = keycloak.realms().realm(REALM);
    String id =
        createMasterUser("t-" + UUID.randomUUID().toString().substring(0, 8) + "@team.test");
    master
        .users()
        .get(id)
        .roles()
        .realmLevel()
        .add(List.of(master.roles().get(role).toRepresentation()));
    return token(master.users().get(id).toRepresentation().getUsername());
  }

  private String createMasterUser(String username) {
    RealmResource master = keycloak.realms().realm(REALM);
    UserRepresentation user = new UserRepresentation();
    user.setUsername(username);
    user.setEmail(username);
    user.setFirstName("Team");
    user.setLastName("Member");
    user.setEmailVerified(true);
    user.setEnabled(true);
    CredentialRepresentation pw = new CredentialRepresentation();
    pw.setType(CredentialRepresentation.PASSWORD);
    pw.setValue(PASSWORD);
    pw.setTemporary(false);
    user.setCredentials(List.of(pw));
    try (var r = master.users().create(user)) {
      assertThat(r.getStatus(), is(201));
    }
    String id = master.users().searchByUsername(username, true).get(0).getId();
    masterUsers.add(id);
    return id;
  }

  private String token(String username) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + REALM + "/protocol/openid-connect/token")
        .formParam("grant_type", "password")
        .formParam("client_id", ADMIN_CLI)
        .formParam("username", username)
        .formParam("password", PASSWORD)
        .post()
        .then()
        .statusCode(200)
        .extract()
        .path("access_token");
  }

  private Env withType(Env env, String type) {
    admin(env.realm(), "config")
        .body(Map.of("config", Map.of("environment-type", type)))
        .put()
        .then()
        .statusCode(204);
    return env;
  }

  /**
   * A master-realm user holding one composite role of the given {@code <realm>-realm} client roles,
   * as the admin UI's team roles are built (UI-D3); returns their access token.
   */
  private String teamMember(String envRealm, String... roles) {
    RealmResource master = keycloak.realms().realm(REALM);
    ClientRepresentation realmClient = master.clients().findByClientId(envRealm + "-realm").get(0);
    String roleName = "t-dashboard-" + UUID.randomUUID().toString().substring(0, 8);
    RoleRepresentation composite = new RoleRepresentation();
    composite.setName(roleName);
    master.roles().create(composite);
    masterRoles.add(roleName);
    List<RoleRepresentation> grants =
        java.util.Arrays.stream(roles)
            .map(r -> master.clients().get(realmClient.getId()).roles().get(r).toRepresentation())
            .toList();
    master.roles().get(roleName).addComposites(grants);

    String id = createMasterUser(roleName + "@team.test");
    master
        .users()
        .get(id)
        .roles()
        .realmLevel()
        .add(List.of(master.roles().get(roleName).toRepresentation()));
    return token(roleName + "@team.test");
  }

  private io.restassured.specification.RequestSpecification dashboard(
      String token, String realm, String path) {
    return adminAs(token, realm, "dashboard", path);
  }

  private io.restassured.specification.RequestSpecification environments(
      String token, String realm) {
    return adminAs(token, realm, "environments");
  }
}
