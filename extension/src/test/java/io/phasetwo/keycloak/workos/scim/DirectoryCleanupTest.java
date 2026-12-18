package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.specification.RequestSpecification;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code WOS_DIRECTORY_USER} (plan §5.3), {@code WOS_DIRECTORY_GROUP} and {@code
 * WOS_DIRECTORY_GROUP_MEMBER} (§5.4, D-97) are cleaned up with the user, the organization and the
 * environment that their rows point at ({@code core/Cleanup}, {@code WorkOSEventListenerFactory}).
 * Group rows arrive with P3.2; until then the group queries run on empty tables, which still fails
 * the case when a query names an unmapped entity or field.
 *
 * <p>The listener catches and logs a failed cleanup, so a query on an unmapped entity or a wrong
 * field would not fail the deletion: each case checks the server log for the listener's warning.
 * Each case's SCIM create writes a directory user row (P2.5), so the cleanup query runs on a real
 * row; asserting that the row is gone needs a reader of directory users, which P2.7 or the WorkOS
 * API (P4) adds.
 */
class DirectoryCleanupTest extends AbstractTestBase {
  static final String SECRET = "a-shared-secret-for-the-cleanup-test-0123456789";
  static final String FAILED = "WorkOS cleanup after a model event failed";

  @Test
  void aRemovedUserTakesItsDirectoryUsers() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    String userId = scimUser(env, orgId, "removed-user@example.com");

    int mark = container.getLogs().length();
    assertThat(keycloak.realm(env.realm()).users().delete(userId).getStatus(), is(204));
    assertThat(container.getLogs().substring(mark), not(containsString(FAILED)));
  }

  @Test
  void aRemovedOrganizationTakesItsDirectoryUsers() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    scimUser(env, orgId, "removed-org@example.com");

    int mark = container.getLogs().length();
    orgs(env.realm(), orgId).delete().then().statusCode(204);
    assertThat(container.getLogs().substring(mark), not(containsString(FAILED)));
  }

  @Test
  void aRemovedEnvironmentTakesItsDirectoryUsers() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    scimUser(env, orgId, "removed-env@example.com");

    int mark = container.getLogs().length();
    keycloak.realm(env.realm()).remove();
    assertThat(container.getLogs().substring(mark), not(containsString(FAILED)));
  }

  private String scimUser(Env env, String orgId, String email) {
    var created =
        workos(env.host(), null, "scim/v2.0/" + orgId + "/Users")
            .contentType("application/scim+json")
            .accept("application/scim+json")
            .header("Authorization", "Bearer " + SECRET)
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                    "userName",
                    email,
                    "name",
                    Map.of("givenName", "Clean", "familyName", "Up"),
                    "emails",
                    List.of(Map.of("value", email, "primary", true)),
                    "active",
                    true))
            .post();
    assertThat(created.asString(), created.statusCode(), is(201));
    // the response names the SCIM id (plan §5.3.1); the Keycloak user ID by username
    return keycloak.realm(env.realm()).users().searchByUsername(email, true).get(0).getId();
  }

  private String scimOrganization(String realm) {
    String location =
        orgs(realm, "")
            .body(Map.of("name", "cleanup-" + System.nanoTime()))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .header("Location");
    String orgId = location.substring(location.lastIndexOf('/') + 1);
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
    return orgId;
  }

  private RequestSpecification orgs(String realm, String path) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/orgs/" + path)
        .contentType("application/json")
        .auth()
        .oauth2(getAdminAccessToken());
  }
}
