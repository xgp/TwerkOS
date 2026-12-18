package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.phasetwo.keycloak.workos.WorkOS;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;

/**
 * Directory Sync's SCIM provider (plan §5.1, Phase 0.4): {@code twerkos} serves organization SCIM
 * over Phase Two's {@code phasetwo} and keycloak-scim-server's {@code default}, by order alone and
 * by the SPI option the images set, and until later phases change it answers as Phase Two does.
 */
class ScimProviderOrderTest extends AbstractTestBase {
  static final String SPI = WorkOS.SCIM_SPI;
  static final String OPTION_ENV = "KC_SPI_ORGANIZATION_SCIM_SERVER_PROVIDER__PROVIDER";
  static final String OPTION = "spi-organization-scim-server-provider--provider=twerkos";
  static final String SECRET = "a-shared-secret-for-the-order-test-0123456789";

  @Test
  void twerkosIsChosenByOrderWithNoConfiguration() {
    assertThat(
        keycloak.serverInfo().getInfo().getProviders().get(SPI).getProviders().keySet(),
        hasItems(WorkOS.SCIM_PROVIDER_ID, "phasetwo", "default"));
    assertThat(container.getLogs(), containsString("Organization SCIM server provider: twerkos"));
  }

  @Test
  void theSpiOptionChoosesTheProviderAndTheImagesSetItToTwerkos() throws Exception {
    // the option overrides order(): naming phasetwo makes it the only provider Keycloak loads
    // for the SPI, so twerkos is not even started
    KeycloakContainer other =
        configure(new KeycloakContainer(KEYCLOAK_IMAGE)).withEnv(OPTION_ENV, "phasetwo");
    try {
      other.start();
      try (Keycloak admin =
          Keycloak.getInstance(
              other.getAuthServerUrl(),
              REALM,
              other.getAdminUsername(),
              other.getAdminPassword(),
              ADMIN_CLI)) {
        assertThat(
            admin.serverInfo().getInfo().getProviders().get(SPI).getProviders().keySet(),
            is(Set.of("phasetwo")));
      }
      assertThat(other.getLogs(), not(containsString("Organization SCIM server provider")));
    } finally {
      stop(other);
    }
    // so the images name twerkos, rather than rest on order() alone
    assertThat(Files.readString(Path.of("../docker/keycloak.conf")), containsString(OPTION));
    assertThat(
        Files.readString(Path.of("../stack/docker-compose.yml")), containsString("--" + OPTION));
  }

  @Test
  void scimAnswersAsPhaseTwosServerDoes() {
    Env env = createEnvironment();
    String realm = env.realm();
    String orgId = createOrganization(realm);
    orgs(realm, orgId + "/scim")
        .body(
            Map.of(
                "enabled",
                true,
                "email_as_username",
                true,
                "auth",
                Map.of("type", "EXTERNAL_SECRET", "shared_secret", SECRET)))
        .post()
        .then()
        .statusCode(201);

    // a user: a Keycloak account with the scim-managed role, a member of the organization
    Response created =
        scim(realm, orgId, "Users", SECRET)
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                    "userName",
                    "order.user@example.com",
                    "name",
                    Map.of("givenName", "Order", "familyName", "User"),
                    "emails",
                    List.of(Map.of("value", "order.user@example.com", "primary", true)),
                    "active",
                    true))
            .post();
    assertThat(created.asString(), created.statusCode(), is(201));
    // the IdP's id is the directory user's SCIM id (plan §5.3.1), not Keycloak's
    String id = created.path("id");
    assertThat(id, startsWith("scim_user_"));
    String userId =
        keycloak
            .realm(realm)
            .users()
            .searchByUsername("order.user@example.com", true)
            .get(0)
            .getId();
    assertThat(
        keycloak.realm(realm).users().get(userId).toRepresentation().getEmail(),
        is("order.user@example.com"));
    assertThat(
        keycloak.realm(realm).users().get(userId).roles().realmLevel().listEffective().stream()
            .map(r -> r.getName())
            .toList(),
        hasItem("scim-managed"));
    orgs(realm, orgId + "/members/" + userId).get().then().statusCode(204);

    scim(realm, orgId, "Users/" + id, SECRET).get().then().statusCode(200);
    assertThat(
        scim(realm, orgId, "Users", SECRET)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("Resources.id"),
        hasItem(id));
    scim(realm, orgId, "Users", "not-the-secret").get().then().statusCode(401);

    // groups are TwerkOS's directory groups, not Phase Two's organization roles (D-1)
    String groupId =
        scim(realm, orgId, "Groups", SECRET)
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                    "displayName",
                    "order-engineers"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    assertThat(groupId, startsWith("scim_group_"));
    assertThat(
        orgs(realm, orgId + "/roles").get().then().statusCode(200).extract().path("name"),
        not(hasItem("order-engineers")));

    // delete: the resource goes; the membership stays, inactive, as on WorkOS (plan §5.3.3), and
    // the account stays
    scim(realm, orgId, "Users/" + id, SECRET).delete().then().statusCode(204);
    scim(realm, orgId, "Users/" + id, SECRET).get().then().statusCode(404);
    orgs(realm, orgId + "/members/" + userId).get().then().statusCode(204);
    assertThat(keycloak.realm(realm).users().get(userId).toRepresentation().getId(), is(userId));
  }

  private String createOrganization(String realm) {
    String location =
        orgs(realm, "")
            .body(Map.of("name", "order-" + System.nanoTime()))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .header("Location");
    return location.substring(location.lastIndexOf('/') + 1);
  }

  private RequestSpecification orgs(String realm, String path) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/orgs/" + path)
        .contentType("application/json")
        .auth()
        .oauth2(getAdminAccessToken());
  }

  private RequestSpecification scim(String realm, String orgId, String path, String token) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/scim/v2/organizations/" + orgId + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + token);
  }
}
