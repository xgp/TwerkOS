package io.phasetwo.keycloak.workos.resource.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

/** Team members of the master realm and requests to the dashboard API, for the admin UI's tests. */
public abstract class AbstractDashboardTest extends AbstractTestBase {
  protected static final String PASSWORD = "correct horse battery staple";
  private final List<String> masterUsers = new ArrayList<>();
  private final List<String> masterRoles = new ArrayList<>();

  @AfterEach
  void cleanupMaster() {
    RealmResource master = keycloak.realms().realm(REALM);
    for (String id : masterUsers) master.users().delete(id);
    for (String r : masterRoles) master.roles().deleteRole(r);
    masterUsers.clear();
    masterRoles.clear();
  }

  // ------------------------------------------------------------------ helpers

  protected String teamMemberWithRole(String role) {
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

  protected String createMasterUser(String username) {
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

  protected String token(String username) {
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

  protected Env withType(Env env, String type) {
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
  protected String teamMember(String envRealm, String... roles) {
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

  protected RequestSpecification dashboard(String token, String realm, String path) {
    return adminAs(token, realm, "dashboard", path);
  }

  protected RequestSpecification environments(String token, String realm) {
    return adminAs(token, realm, "environments");
  }

  /** A Support Viewer of the environment (reads only). */
  protected String supportViewer(String envRealm) {
    return teamMember(envRealm, "view-users", "view-realm", "view-events");
  }

  /** A Support team member of the environment (manages users). */
  protected String support(String envRealm) {
    return teamMember(
        envRealm, "manage-users", "view-users", "view-realm", "view-events", "view-clients");
  }

  protected static final String USER_PASSWORD = "Str0ng-and-l0ng-enough!";

  /** An environment whose WorkOS API answers (the root-path filter learns bindings on a timer). */
  protected Env environment() {
    Env env = createEnvironment();
    await(
        "routing of " + env.host(),
        java.time.Duration.ofSeconds(20),
        () -> workos(env, "organizations").get().statusCode() == 200 ? Boolean.TRUE : null);
    return env;
  }

  protected static String tag() {
    return UUID.randomUUID().toString().substring(0, 8);
  }

  protected io.restassured.path.json.JsonPath createOrg(
      String token, Env env, String name, String domain) {
    Map<String, Object> body =
        domain == null ? Map.of("name", name) : Map.of("name", name, "domain", domain);
    return dashboard(token, env.realm(), "organizations")
        .body(body)
        .post()
        .then()
        .statusCode(201)
        .extract()
        .jsonPath();
  }

  protected String application(Env env) {
    String clientId = "client_" + tag().toUpperCase();
    admin(env.realm(), "applications")
        .body(
            Map.of(
                "client_id",
                clientId,
                "name",
                "App",
                "redirect_uris",
                List.of("http://localhost:3000/callback")))
        .post()
        .then()
        .statusCode(201);
    return clientId;
  }

  protected String apiUser(Env env, String email) {
    return workos(env, "user_management/users")
        .body(Map.of("email", email, "password", USER_PASSWORD, "email_verified", true))
        .post()
        .then()
        .statusCode(201)
        .extract()
        .path("id");
  }

  protected io.restassured.response.Response passwordSignIn(
      Env env, String clientId, String email) {
    return workos(env, "user_management/authenticate")
        .body(
            Map.of(
                "client_id",
                clientId,
                "client_secret",
                env.apiKey(),
                "grant_type",
                "password",
                "email",
                email,
                "password",
                USER_PASSWORD))
        .post();
  }
}
