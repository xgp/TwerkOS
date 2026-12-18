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
 * Each case also makes a group with the user as its member (P3.2), so the group queries run on real
 * rows; the removed user's case reads the group back through SCIM and finds no member.
 *
 * <p>The listener catches and logs a failed cleanup, so a query on an unmapped entity or a wrong
 * field would not fail the deletion: each case checks the server log for the listener's warning.
 * Each case's SCIM create writes a directory user row (P2.5), so the cleanup query runs on a real
 * row. The removed user's and organization's rows are read back through the WorkOS API's deprecated
 * {@code /directory_users/{id}} and {@code /directory_groups/{id}} (P4.2), which read the rows
 * whatever their directory; a removed environment has no API left to ask, so that case relies on the
 * log check alone.
 */
class DirectoryCleanupTest extends AbstractTestBase {
  static final String SECRET = "a-shared-secret-for-the-cleanup-test-0123456789";
  static final String FAILED = "WorkOS cleanup after a model event failed";

  @Test
  void aRemovedUserTakesItsDirectoryUsers() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    String userId = scimUser(env, orgId, "removed-user@example.com");
    String groupId = scimGroup(env, orgId, "removed-user@example.com");
    assertThat(scim(env, orgId, "Groups/" + groupId).get().path("members.size()"), is(1));
    String directoryUser = directoryUser(env);

    int mark = container.getLogs().length();
    assertThat(keycloak.realm(env.realm()).users().delete(userId).getStatus(), is(204));
    assertThat(container.getLogs().substring(mark), not(containsString(FAILED)));
    var group = scim(env, orgId, "Groups/" + groupId).get();
    assertThat(group.asString(), group.statusCode(), is(200));
    assertThat(group.path("members.size()"), is(0));
    // the directory user's row is gone (P4.2); the directory keeps no user
    workos(env, "directory_users/" + directoryUser).get().then().statusCode(404);
    String directoryId = workos(env, "directories").get().path("data[0].id");
    assertThat(
        workos(env, "directories/" + directoryId + "/users").get().path("data.size()"), is(0));
  }

  /** The id of the environment's one directory user, read through the WorkOS API (P4.2). */
  private String directoryUser(Env env) {
    String directoryId = workos(env, "directories").get().path("data[0].id");
    var users = workos(env, "directories/" + directoryId + "/users").get();
    assertThat(users.asString(), users.path("data.size()"), is(1));
    String id = users.path("data[0].id");
    workos(env, "directory_users/" + id).get().then().statusCode(200);
    return id;
  }

  @Test
  void aRemovedOrganizationTakesItsDirectoryUsers() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    scimUser(env, orgId, "removed-org@example.com");
    scimGroup(env, orgId, "removed-org@example.com");
    String directoryId =
        workos(env, "directories").get().then().statusCode(200).extract().path("data[0].id");
    String directoryUser = directoryUser(env);
    String directoryGroup =
        workos(env, "directories/" + directoryId + "/groups").get().path("data[0].id");
    workos(env, "directory_groups/" + directoryGroup).get().then().statusCode(200);

    int mark = container.getLogs().length();
    orgs(env.realm(), orgId).delete().then().statusCode(204);
    assertThat(container.getLogs().substring(mark), not(containsString(FAILED)));
    // the directory goes with it (P4.1), and its user and group rows (P4.2)
    workos(env, "directories/" + directoryId).get().then().statusCode(404);
    assertThat(workos(env, "directories").get().path("data.size()"), is(0));
    workos(env, "directory_users/" + directoryUser).get().then().statusCode(404);
    workos(env, "directory_groups/" + directoryGroup).get().then().statusCode(404);
  }

  @Test
  void aRemovedEnvironmentTakesItsDirectoryUsers() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    scimUser(env, orgId, "removed-env@example.com");
    scimGroup(env, orgId, "removed-env@example.com");

    int mark = container.getLogs().length();
    keycloak.realm(env.realm()).remove();
    assertThat(container.getLogs().substring(mark), not(containsString(FAILED)));
  }

  /** A group whose one member is the SCIM user with this userName; returns its SCIM id. */
  private String scimGroup(Env env, String orgId, String email) {
    String member =
        scim(env, orgId, "Users")
            .queryParam("filter", "userName eq \"" + email + "\"")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("Resources[0].id");
    var created =
        scim(env, orgId, "Groups")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                    "externalId",
                    "cleanup-" + System.nanoTime(),
                    "displayName",
                    "Cleanup",
                    "members",
                    List.of(Map.of("value", member))))
            .post();
    assertThat(created.asString(), created.statusCode(), is(201));
    return created.path("id");
  }

  private RequestSpecification scim(Env env, String orgId, String path) {
    return workos(env.host(), null, "scim/v2.0/" + orgId + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + SECRET);
  }

  private String scimUser(Env env, String orgId, String email) {
    var created =
        scim(env, orgId, "Users")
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
