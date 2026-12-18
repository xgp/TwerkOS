package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Directory Sync routing (plan §5.2): WorkOS's SCIM URL {@code /scim/v2.0/{segment}/...} on an
 * environment hostname reaches the same organization SCIM server as Phase Two's URL, with
 * locations on the URL the request came in on.
 */
class ScimRoutingTest extends AbstractTestBase {
  static final String SECRET = "a-shared-secret-for-the-routing-test-0123456789";

  @Test
  void aUserIsCreatedAndDeletedThroughWorkOSsUrl() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    String base = "http://" + env.host() + ":8080/scim/v2.0/" + orgId + "/";

    Response created = workosScim(env, orgId, "Users").body(user("routed@example.com")).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    String id = created.path("id");
    assertThat(created.path("meta.location"), startsWith(base));
    assertThat(created.header("Location"), startsWith(base));
    String userId = userId(env, "routed@example.com");
    orgs(env.realm(), orgId + "/members/" + userId).get().then().statusCode(204);

    // the same user through both URLs
    workosScim(env, orgId, "Users/" + id).get().then().statusCode(200);
    assertThat(
        phasetwoScim(env.realm(), orgId, "Users/" + id).get().then().extract().path("userName"),
        is("routed@example.com"));
    // a query string survives the rewrite
    assertThat(
        workosScim(env, orgId, "Users")
            .queryParam("filter", "userName eq \"routed@example.com\"")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("totalResults"),
        is(1));
    // a list as WorkOS answers it: RFC 7644's schemas, which Okta's SPEC test requires, in
    // WorkOS's key order, also when empty (D-114)
    for (String filter :
        List.of("userName eq \"routed@example.com\"", "userName eq \"none@x.y\"")) {
      Response list = workosScim(env, orgId, "Users").queryParam("filter", filter).get();
      assertThat(
          list.asString(),
          list.jsonPath().getList("schemas"),
          is(List.of("urn:ietf:params:scim:api:messages:2.0:ListResponse")));
      assertThat(
          list.asString(),
          new ArrayList<>(list.jsonPath().getMap("$").keySet()),
          is(List.of("schemas", "totalResults", "Resources", "startIndex", "itemsPerPage")));
    }
    workosScim(env, orgId, "ServiceProviderConfig").get().then().statusCode(200);
    workosScim(env, orgId, "Schemas").get().then().statusCode(200);
    workosScim(env, orgId, "ResourceTypes").get().then().statusCode(200);
    // a PATCH, and a group (TwerkOS's directory group, D-1)
    workosScim(env, orgId, "Users/" + id)
        .body(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                "Operations",
                List.of(Map.of("op", "replace", "path", "name.givenName", "value", "Patched"))))
        .patch()
        .then()
        .statusCode(200);
    String groupId =
        workosScim(env, orgId, "Groups")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                    "displayName",
                    "routed-group"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    workosScim(env, orgId, "Groups/" + groupId).get().then().statusCode(200);
    workosScim(env, orgId, "Groups/" + groupId).delete().then().statusCode(204);

    // plain JSON, as Okta's SCIM 2.0 SPEC test file sends its creates and WorkOS takes them (D-114)
    Response json =
        workosScim(env, orgId, "Users")
            .contentType("application/json")
            .accept("application/scim+json; charset=utf-8")
            .body(user("routed-json@example.com"))
            .post();
    assertThat(json.asString(), json.statusCode(), is(201));
    workosScim(env, orgId, "Users/" + json.path("id"))
        .contentType("application/json; charset=utf-8")
        .body(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                "Operations",
                List.of(Map.of("op", "replace", "path", "name.givenName", "value", "Json"))))
        .patch()
        .then()
        .statusCode(200);

    // delete: the resource goes, the membership stays (inactive, plan §5.3.3)
    workosScim(env, orgId, "Users/" + id).delete().then().statusCode(204);
    workosScim(env, orgId, "Users/" + id).get().then().statusCode(404);
    orgs(env.realm(), orgId + "/members/" + userId).get().then().statusCode(204);
  }

  @Test
  void aUserIsCreatedAndDeletedThroughPhaseTwosUrl() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());

    Response created =
        phasetwoScim(env.realm(), orgId, "Users").body(user("phasetwo@example.com")).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    String id = created.path("id");
    // Phase Two's location, on the environment's frontend URL
    String phasetwoBase =
        "http://" + env.host() + ":8080/realms/" + env.realm() + "/scim/v2/organizations/" + orgId;
    assertThat(created.path("meta.location"), startsWith(phasetwoBase));
    workosScim(env, orgId, "Users/" + id).get().then().statusCode(200);
    // the WorkOS URL's base is not left behind for a later request on Phase Two's
    assertThat(
        phasetwoScim(env.realm(), orgId, "Users/" + id)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("meta.location"),
        startsWith(phasetwoBase));

    String userId = userId(env, "phasetwo@example.com");
    orgs(env.realm(), orgId + "/members/" + userId).get().then().statusCode(204);
    phasetwoScim(env.realm(), orgId, "Users/" + id).delete().then().statusCode(204);
    phasetwoScim(env.realm(), orgId, "Users/" + id).get().then().statusCode(404);
    orgs(env.realm(), orgId + "/members/" + userId).get().then().statusCode(204);
  }

  /** The Keycloak user ID: SCIM responses name the directory user's SCIM id (plan §5.3.1). */
  private String userId(Env env, String username) {
    return keycloak.realm(env.realm()).users().searchByUsername(username, true).get(0).getId();
  }

  @Test
  void otherSegmentsAndPathsAreNotFound() {
    Env env = createEnvironment();
    Env other = createEnvironment();
    String orgId = scimOrganization(env.realm());
    String otherOrgId = scimOrganization(other.realm());

    // an unknown segment, and another environment's organization on this hostname
    workosScim(env, "no-such-directory", "Users").get().then().statusCode(404);
    workosScim(env, otherOrgId, "Users").get().then().statusCode(404);
    workosScim(other, otherOrgId, "Users").get().then().statusCode(200);
    // WorkOS's URL only on an environment hostname
    given()
        .baseUri(getAuthUrl())
        .basePath("scim/v2.0/" + orgId + "/Users")
        .header("Authorization", "Bearer " + SECRET)
        .get()
        .then()
        .statusCode(404);
    given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + env.realm() + "/workos/scim/v2.0/" + orgId + "/Users")
        .header("Authorization", "Bearer " + SECRET)
        .get()
        .then()
        .statusCode(404);
    // v2.0 only, a segment is required, and only SCIM's resources are under it
    workosScim(env, orgId, "Bulk").get().then().statusCode(404);
    workos(env.host(), null, "scim/v2/" + orgId + "/Users")
        .header("Authorization", "Bearer " + SECRET)
        .get()
        .then()
        .statusCode(404);
    workos(env.host(), null, "scim/v2.0/").get().then().statusCode(404);
    // a dot segment is refused before the filter (Vert.x: 400), or not routed by it
    workos(env.host(), null, "scim/v2.0/../" + orgId + "/Users")
        .get()
        .then()
        .statusCode(anyOf(is(400), is(404)));
    // the token is checked as on Phase Two's URL
    workos(env.host(), null, "scim/v2.0/" + orgId + "/Users")
        .header("Authorization", "Bearer not-the-secret")
        .get()
        .then()
        .statusCode(401);
  }

  private static Map<String, Object> user(String email) {
    return Map.of(
        "schemas",
        List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
        "userName",
        email,
        "name",
        Map.of("givenName", "Routed", "familyName", "User"),
        "emails",
        List.of(Map.of("value", email, "primary", true)),
        "active",
        true);
  }

  private String scimOrganization(String realm) {
    String location =
        orgs(realm, "")
            .body(Map.of("name", "routing-" + System.nanoTime()))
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

  private RequestSpecification workosScim(Env env, String segment, String path) {
    return workos(env.host(), null, "scim/v2.0/" + segment + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + SECRET);
  }

  private RequestSpecification phasetwoScim(String realm, String orgId, String path) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/scim/v2/organizations/" + orgId + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + SECRET);
  }
}
