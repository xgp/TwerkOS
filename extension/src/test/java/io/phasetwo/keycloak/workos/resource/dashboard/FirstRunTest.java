package io.phasetwo.keycloak.workos.resource.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.phasetwo.keycloak.workos.core.TeamRoles;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;

/**
 * An empty production server (D-68), on a server of its own: the bootstrap admin is not a team
 * member, sees that they may create an environment, and becomes the team's first Admin by creating
 * it. A second creator does not become a member.
 */
class FirstRunTest {
  static final KeycloakContainer container =
      AbstractTestBase.configure(new KeycloakContainer(AbstractTestBase.KEYCLOAK_IMAGE));
  static Keycloak keycloak;

  @BeforeAll
  static void start() {
    container.start();
    keycloak =
        Keycloak.getInstance(
            container.getAuthServerUrl(),
            "master",
            container.getAdminUsername(),
            container.getAdminPassword(),
            "admin-cli");
  }

  @AfterAll
  static void stop() throws Exception {
    AbstractTestBase.stop(container);
  }

  private static RequestSpecification master(String token, String path) {
    return given()
        .baseUri(container.getAuthServerUrl())
        .basePath("admin/realms/master/workos/" + path)
        .contentType("application/json")
        .auth()
        .oauth2(token);
  }

  @Test
  void theFirstEnvironmentMakesItsCreatorTheFirstAdmin() {
    String token = keycloak.tokenManager().getAccessTokenString();
    master(token, "team")
        .get()
        .then()
        .statusCode(200)
        .body("role", nullValue())
        .body("member_count", equalTo(0))
        .body("can_manage", equalTo(false))
        .body("can_create_environments", equalTo(true));
    // the team's own pages stay members-only
    master(token, "team/members").get().then().statusCode(403);

    master(token, "environments")
        .body(Map.of("name", "First", "type", "staging", "hostname", "first.test"))
        .post()
        .then()
        .statusCode(201);
    master(token, "team")
        .get()
        .then()
        .statusCode(200)
        .body("role", equalTo(TeamRoles.ADMIN))
        .body("member_count", equalTo(1));

    // once the team has a member, creating an environment grants nothing
    String other = createMasterAdmin("second-admin");
    master(other, "environments")
        .body(Map.of("name", "Second", "type", "staging", "hostname", "second.test"))
        .post()
        .then()
        .statusCode(201);
    master(other, "team").get().then().statusCode(200).body("role", nullValue());
    master(token, "team").get().then().body("member_count", equalTo(1));
  }

  /** A master user with the master realm's admin role, and their token. */
  private static String createMasterAdmin(String username) {
    var user = new org.keycloak.representations.idm.UserRepresentation();
    user.setUsername(username);
    user.setEnabled(true);
    var cred = new org.keycloak.representations.idm.CredentialRepresentation();
    cred.setType("password");
    cred.setValue("A-long-enough-password-1");
    cred.setTemporary(false);
    user.setCredentials(java.util.List.of(cred));
    var users = keycloak.realm("master").users();
    try (var r = users.create(user)) {
      String id = r.getLocation().getPath().replaceAll(".*/", "");
      users
          .get(id)
          .roles()
          .realmLevel()
          .add(java.util.List.of(keycloak.realm("master").roles().get("admin").toRepresentation()));
    }
    return Keycloak.getInstance(
            container.getAuthServerUrl(),
            "master",
            username,
            "A-long-enough-password-1",
            "admin-cli")
        .tokenManager()
        .getAccessTokenString();
  }
}
