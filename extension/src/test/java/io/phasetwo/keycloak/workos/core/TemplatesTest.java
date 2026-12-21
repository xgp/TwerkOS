package io.phasetwo.keycloak.workos.core;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.keycloak.workos.AbstractTestBase;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.testcontainers.utility.MountableFile;

/**
 * Environment templates (D-68), on a server of its own that starts with the repository's demo
 * template ({@code ../demo/templates/demo.json}) in the template directory.
 */
class TemplatesTest {
  static final String DEMO_KEY = "sk_test_TwerkOSDemoStagingKeyNotASecret0000";

  static final KeycloakContainer container =
      AbstractTestBase.configure(new KeycloakContainer(AbstractTestBase.KEYCLOAK_IMAGE))
          .withCopyFileToContainer(
              MountableFile.forHostPath(Path.of("../demo/templates/demo.json"), 0644),
              "/opt/keycloak/data/twerkos-import/demo.json")
          .withCopyFileToContainer(
              MountableFile.forHostPath(Path.of("../demo/ci/templates/ci.json"), 0644),
              "/opt/keycloak/data/twerkos-import/ci.json")
          .withEnv("TWERKOS_PORT", "18080");

  static Keycloak keycloak;

  @BeforeAll
  static void start() {
    container.start();
    keycloak = AbstractTestBase.adminClient(container);
  }

  @AfterAll
  static void stop() throws Exception {
    AbstractTestBase.stop(container);
  }

  @Test
  void theDemoTemplateBuildsTwoEnvironmentsAndTheTeam() throws Exception {
    RealmRepresentation staging = awaitRealm("staging");
    Map<String, String> a = staging.getAttributes();
    assertEquals("staging.localhost", a.get("_providerConfig.workos.hostname"));
    assertEquals("Staging", a.get("_providerConfig.workos.environment-name"));
    // ${TWERKOS_PORT:-8080} took the container's variable
    assertEquals("http://staging.localhost:18080", a.get("frontendUrl"));
    RealmRepresentation production = awaitRealm("production");
    assertEquals(
        "production", production.getAttributes().get("_providerConfig.workos.environment-type"));
    // the sign-in pages' name is the environment's until branding sets another
    assertEquals("Production", production.getDisplayName());

    // the plain OIDC client of the standard flow
    ClientRepresentation oidc =
        keycloak.realm("staging").clients().findByClientId("oidc-demo").get(0);
    assertTrue(oidc.isPublicClient());
    assertTrue(oidc.getRedirectUris().contains("http://localhost:3001/callback"));
    assertEquals("S256", oidc.getAttributes().get("pkce.code.challenge.method"));

    // the template's API key answers the WorkOS API on the environment's hostname
    given()
        .baseUri(container.getAuthServerUrl())
        .header("Host", "staging.localhost")
        .auth()
        .oauth2(DEMO_KEY)
        .get("/organizations")
        .then()
        .statusCode(200)
        .body("data.name", hasItems("Acme", "Globex"));
    String dana =
        given()
            .baseUri(container.getAuthServerUrl())
            .header("Host", "staging.localhost")
            .auth()
            .oauth2(DEMO_KEY)
            .queryParam("email", "dana@acme.test")
            .get("/user_management/users")
            .then()
            .statusCode(200)
            .body("data[0].email_verified", equalTo(true))
            .extract()
            .path("data[0].id");
    List<String> roles =
        given()
            .baseUri(container.getAuthServerUrl())
            .header("Host", "staging.localhost")
            .auth()
            .oauth2(DEMO_KEY)
            .queryParam("user_id", dana)
            .get("/user_management/organization_memberships")
            .then()
            .statusCode(200)
            .extract()
            .path("data.role.slug");
    assertTrue(roles.containsAll(List.of("admin", "member")), String.valueOf(roles));
    // the key is the staging environment's only
    given()
        .baseUri(container.getAuthServerUrl())
        .header("Host", "production.localhost")
        .auth()
        .oauth2(DEMO_KEY)
        .get("/organizations")
        .then()
        .statusCode(401);

    // the team: members with their roles, and the team name
    var admin = keycloak.realm("master").users().searchByEmail("admin@demo.test", true).get(0);
    assertTrue(
        keycloak.realm("master").users().get(admin.getId()).roles().realmLevel().listAll().stream()
            .anyMatch(r -> TeamRoles.ADMIN.equals(r.getName())));
    var viewer = keycloak.realm("master").users().searchByEmail("support@demo.test", true).get(0);
    assertTrue(
        keycloak.realm("master").users().get(viewer.getId()).roles().realmLevel().listAll().stream()
            .anyMatch(r -> TeamRoles.SUPPORT_VIEWER.equals(r.getName())));
    RealmRepresentation master = keycloak.realm("master").toRepresentation();
    assertEquals("TwerkOS demo", master.getDisplayName());
    assertNotNull(master.getAttributes().get(Templates.APPLIED + "demo.json"));
  }

  /** The CI example's template (docs/ci-testing.md): permissions, a role with them, fixed keys. */
  @Test
  void theCiTemplateCreatesPermissionsBeforeTheRolesThatNameThem() throws Exception {
    awaitRealm("ci");
    String key = "sk_test_TwerkOSCiKeyNotASecret00000000000";
    given()
        .baseUri(container.getAuthServerUrl())
        .header("Host", "localhost")
        .auth()
        .oauth2(key)
        .get("/authorization/permissions")
        .then()
        .statusCode(200)
        .body("data.slug", hasItems("billing:manage", "members:invite"))
        .body("data.find { it.slug == 'billing:manage' }.name", equalTo("Manage billing"));
    given()
        .baseUri(container.getAuthServerUrl())
        .header("Host", "localhost")
        .auth()
        .oauth2(key)
        .get("/authorization/roles")
        .then()
        .statusCode(200)
        .body(
            "data.find { it.slug == 'admin' }.permissions",
            hasItems("billing:manage", "members:invite"));
    // the application's CORS origins, for a browser SDK (D-136)
    assertEquals(
        List.of("http://localhost:3000"),
        keycloak
            .realm("ci")
            .clients()
            .findByClientId("client_01C1TEST000000000000000000")
            .get(0)
            .getWebOrigins());
    assertNotNull(
        keycloak
            .realm("master")
            .toRepresentation()
            .getAttributes()
            .get(Templates.APPLIED + "ci.json"));
  }

  @Test
  void variablesExpandWithDefaults() {
    Map<String, String> env = Map.of("SET", "x");
    assertEquals("a-x-b", Templates.expand("a-${SET}-b", env::get));
    assertEquals("p=8080", Templates.expand("p=${UNSET:-8080}", env::get));
    assertEquals("", Templates.expand("${UNSET}", env::get));
    assertEquals(
        Map.of("k", List.of("x")), Templates.expand(Map.of("k", List.of("${SET:-y}")), env::get));
  }

  private static RealmRepresentation awaitRealm(String name) throws InterruptedException {
    Instant until = Instant.now().plus(Duration.ofSeconds(60));
    while (true) {
      try {
        return keycloak.realm(name).toRepresentation();
      } catch (Exception e) {
        if (Instant.now().isAfter(until)) throw e;
      }
      Thread.sleep(500);
    }
  }
}
