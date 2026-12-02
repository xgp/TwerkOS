package io.phasetwo.keycloak.workos.core;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.keycloak.workos.AbstractTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

/**
 * The first-start seed of the Docker image (D-67), on a server of its own: with {@code
 * seed-environment} set, the first start creates the environment and makes the bootstrap admin an
 * Admin of the team.
 */
class SeedTest {
  static final KeycloakContainer container =
      AbstractTestBase.configure(new KeycloakContainer(AbstractTestBase.KEYCLOAK_IMAGE))
          .withEnv("KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_ENVIRONMENT", "Try It")
          .withEnv("KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_HOSTNAME", "try.test")
          .withEnv("KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_ORIGIN", "http://try.test:8080");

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

  @Test
  void firstStartCreatesTheEnvironmentAndTheTeamAdmin() throws Exception {
    RealmRepresentation realm = awaitRealm("try-it");
    Map<String, String> attrs = realm.getAttributes();
    assertEquals("try.test", attrs.get("_providerConfig.workos.hostname"));
    assertEquals("Try It", attrs.get("_providerConfig.workos.environment-name"));
    assertEquals("staging", attrs.get("_providerConfig.workos.environment-type"));
    assertNotNull(attrs.get("_providerConfig.workos.environment-id"));
    assertEquals("http://try.test:8080", attrs.get("frontendUrl"));
    // the first application, with the default redirect URI
    var apps =
        keycloak.realm("try-it").clients().findAll().stream()
            .filter(c -> c.getClientId().startsWith("client_"))
            .toList();
    assertEquals(1, apps.size());
    assertEquals("Default application", apps.get(0).getName());
    assertTrue(
        apps.get(0).getAttributes().values().stream()
            .anyMatch(v -> v.contains("http://localhost:3000/callback")));

    UserRepresentation admin =
        keycloak
            .realm("master")
            .users()
            .searchByUsername(container.getAdminUsername(), true)
            .get(0);
    await(
        () ->
            keycloak
                .realm("master")
                .users()
                .get(admin.getId())
                .roles()
                .realmLevel()
                .listAll()
                .stream()
                .anyMatch(r -> TeamRoles.ADMIN.equals(r.getName())));
    assertEquals(
        "true", keycloak.realm("master").toRepresentation().getAttributes().get(Seed.DONE));

    // the admin UI's team summary answers the bootstrap admin as an Admin
    String token = keycloak.tokenManager().refreshToken().getToken();
    given()
        .baseUri(container.getAuthServerUrl())
        .basePath("admin/realms/master/workos/team")
        .auth()
        .oauth2(token)
        .get()
        .then()
        .statusCode(200)
        .body("role", equalTo(TeamRoles.ADMIN))
        .body("can_create_environments", equalTo(true));

    // the environment answers the WorkOS API on its hostname (401 without an API key, not 404)
    given()
        .baseUri(container.getAuthServerUrl())
        .header("Host", "try.test")
        .get("/organizations")
        .then()
        .statusCode(401);
  }

  private static RealmRepresentation awaitRealm(String name) throws InterruptedException {
    Instant until = Instant.now().plus(Duration.ofSeconds(60));
    while (true) {
      try {
        RealmRepresentation r = keycloak.realm(name).toRepresentation();
        if (r.getAttributes().get("_providerConfig.workos.hostname") != null) return r;
      } catch (Exception e) {
        if (Instant.now().isAfter(until)) throw e;
      }
      if (Instant.now().isAfter(until)) throw new AssertionError("realm " + name + " not seeded");
      Thread.sleep(500);
    }
  }

  private static void await(java.util.function.BooleanSupplier probe) throws InterruptedException {
    Instant until = Instant.now().plus(Duration.ofSeconds(60));
    while (!probe.getAsBoolean()) {
      assertTrue(Instant.now().isBefore(until), "timed out");
      Thread.sleep(500);
    }
  }
}
