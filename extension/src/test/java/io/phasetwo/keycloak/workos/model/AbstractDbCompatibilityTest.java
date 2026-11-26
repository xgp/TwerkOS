package io.phasetwo.keycloak.workos.model;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.RealmRepresentation;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.Network;

/**
 * Starts Keycloak on one database vendor and exercises the changelog and a write, a keyset list and
 * a delete through the WorkOS API. One subclass per vendor.
 *
 * <p>Runs only with {@code -Dinclude.integration=true} (the {@code integration-tests} profile).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfSystemProperty(named = "include.integration", matches = "true")
abstract class AbstractDbCompatibilityTest {
  /** Its own realm: binding a realm changes its frontend URL, which would invalidate master's tokens. */
  static final String REALM = "dbtest";

  Network network;
  JdbcDatabaseContainer<?> db;
  KeycloakContainer keycloakContainer;
  Keycloak adminClient;

  /** A database container on {@code network}, with the alias {@link #getDbInternalUrl()} uses. */
  protected abstract JdbcDatabaseContainer<?> createDbContainer(Network network);

  /** Value of {@code KC_DB}. */
  protected abstract String getDbVendor();

  /** JDBC URL Keycloak uses to reach the database on the shared network. */
  protected abstract String getDbInternalUrl();

  @BeforeAll
  void setUp() {
    network = Network.newNetwork();
    db = createDbContainer(network);
    db.start();
    keycloakContainer =
        AbstractTestBase.configure(new KeycloakContainer(AbstractTestBase.KEYCLOAK_IMAGE))
            .withNetwork(network)
            .withEnv("KC_DB", getDbVendor())
            .withEnv("KC_DB_URL", getDbInternalUrl())
            .withEnv("KC_DB_USERNAME", db.getUsername())
            .withEnv("KC_DB_PASSWORD", db.getPassword());
    keycloakContainer.start();
    adminClient =
        Keycloak.getInstance(
            url(),
            "master",
            keycloakContainer.getAdminUsername(),
            keycloakContainer.getAdminPassword(),
            "admin-cli");
    RealmRepresentation realm = new RealmRepresentation();
    realm.setRealm(REALM);
    realm.setEnabled(true);
    adminClient.realms().create(realm);
  }

  @AfterAll
  void tearDown() throws IOException {
    if (keycloakContainer != null) AbstractTestBase.stop(keycloakContainer);
    if (db != null) db.stop();
    if (network != null) network.close();
  }

  private String url() {
    String u = keycloakContainer.getAuthServerUrl();
    return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
  }

  private RequestSpecification admin(String path) {
    return given()
        .baseUri(url())
        .basePath("admin/realms/" + REALM + "/workos/" + path)
        .contentType("application/json")
        .auth()
        .oauth2(adminClient.tokenManager().getAccessTokenString());
  }

  private RequestSpecification workos(String key, String path) {
    return given()
        .baseUri(url())
        .basePath("realms/" + REALM + "/workos/" + path)
        .header("Host", "db.test:8080")
        .contentType("application/json")
        .auth()
        .oauth2(key);
  }

  @Test
  void schemaAppliesAndTheApiWritesListsAndDeletes() {
    admin("environment")
        .body(Map.of("hostname", "db.test", "origin", "http://db.test:8080"))
        .put()
        .then()
        .statusCode(204);
    String key =
        admin("api-keys")
            .body(Map.of("name", "db"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("value");

    Response first = workos(key, "organizations").body(Map.of("name", "One")).post();
    assertThat(first.statusCode(), is(201));
    String id = first.path("id");
    assertThat(id, startsWith("org_"));
    workos(key, "organizations").body(Map.of("name", "Two")).post().then().statusCode(201);

    // keyset pagination: one row per page, then the cursor
    Response page = workos(key, "organizations").queryParam("limit", 1).get();
    assertThat(page.statusCode(), is(200));
    assertThat(page.jsonPath().getList("data"), hasSize(1));
    String after = page.path("list_metadata.after");
    workos(key, "organizations")
        .queryParam("limit", 1)
        .queryParam("after", after)
        .get()
        .then()
        .statusCode(200)
        .body("data", hasSize(1));

    // an event was logged for each write
    workos(key, "events")
        .queryParam("events", "organization.created")
        .get()
        .then()
        .statusCode(200)
        .body("data", hasSize(2));

    assertThat(workos(key, "organizations/" + id).delete().statusCode() / 100, is(2));
    workos(key, "organizations/" + id).get().then().statusCode(404);
    admin("purge").post().then().statusCode(200);
  }
}
