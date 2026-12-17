package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.UserRepresentation;

/**
 * SCIM user ids and {@code meta} (Directory Sync plan §5.3.1, D-91): the IdP sees {@code
 * scim_user_…} ids only, on both SCIM URLs and in every user response (create, find, list, PUT,
 * PATCH); its ids are translated back on the way in, within its own directory only; {@code meta} is
 * rebuilt from the directory user, with ISO 8601 times and the location on the URL the request came
 * in on.
 */
class ScimIdsTest extends AbstractTestBase {
  static final String SECRET = "a-shared-secret-for-the-scim-ids-test-0123456789";
  static final String ISO = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z";

  @Test
  void noUserResponseCarriesAKeycloakId() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    String base = "http://" + env.host() + ":8080/scim/v2.0/" + orgId + "/";

    Response created = workosScim(env, orgId, "Users").body(user("ids@example.com")).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    String id = created.path("id");
    String userId = userId(env, "ids@example.com");
    assertThat(id, startsWith("scim_user_"));
    assertThat(created.asString(), not(containsString(userId)));
    // meta rebuilt from the row: no doubled "v2/", WorkOS's times, the resource type
    assertThat(created.header("Location"), is(base + "Users/" + id));
    assertThat(created.path("meta.location"), is(base + "Users/" + id));
    assertThat(created.path("meta.resourceType"), is("User"));
    assertThat(created.path("meta.created"), matchesPattern(ISO));
    assertThat(created.path("meta.lastModified"), matchesPattern(ISO));

    Response found = workosScim(env, orgId, "Users/" + id).get();
    assertThat(found.asString(), found.statusCode(), is(200));
    assertThat(found.path("id"), is(id));
    assertThat(found.path("meta.created"), is((Object) created.path("meta.created")));
    assertThat(found.asString(), not(containsString(userId)));

    Response listed = workosScim(env, orgId, "Users").get();
    assertThat(listed.path("Resources.id"), hasItem(id));
    assertThat(listed.asString(), not(containsString(userId)));
    Response filtered =
        workosScim(env, orgId, "Users")
            .queryParam("filter", "userName eq \"ids@example.com\"")
            .get();
    assertThat(filtered.path("Resources[0].id"), is(id));
    assertThat(filtered.path("Resources[0].meta.location"), is(base + "Users/" + id));

    Response put = workosScim(env, orgId, "Users/" + id).body(user("ids@example.com")).put();
    assertThat(put.asString(), put.statusCode(), is(200));
    assertThat(put.path("id"), is(id));
    assertThat(put.asString(), not(containsString(userId)));

    Response patched =
        workosScim(env, orgId, "Users/" + id)
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                    "Operations",
                    List.of(Map.of("op", "replace", "path", "name.givenName", "value", "Renamed"))))
            .patch();
    assertThat(patched.asString(), patched.statusCode(), is(200));
    assertThat(patched.path("id"), is(id));
    assertThat(patched.asString(), not(containsString(userId)));
    assertThat(
        keycloak.realm(env.realm()).users().get(userId).toRepresentation().getFirstName(),
        is("Renamed"));

    // Phase Two's URL: the same SCIM id, with the location on that URL
    String phasetwoBase =
        "http://"
            + env.host()
            + ":8080/realms/"
            + env.realm()
            + "/scim/v2/organizations/"
            + orgId
            + "/";
    Response viaPhaseTwo = phasetwoScim(env.realm(), orgId, "Users/" + id).get();
    assertThat(viaPhaseTwo.asString(), viaPhaseTwo.statusCode(), is(200));
    assertThat(viaPhaseTwo.path("id"), is(id));
    assertThat(viaPhaseTwo.path("meta.location"), is(phasetwoBase + "Users/" + id));
    Response createdViaPhaseTwo =
        phasetwoScim(env.realm(), orgId, "Users").body(user("ids-p2@example.com")).post();
    assertThat(createdViaPhaseTwo.statusCode(), is(201));
    String id2 = createdViaPhaseTwo.path("id");
    assertThat(id2, startsWith("scim_user_"));
    assertThat(createdViaPhaseTwo.header("Location"), is(phasetwoBase + "Users/" + id2));

    // delete by the SCIM id: the id then names no user, by either id; the membership stays,
    // inactive (plan §5.3.3)
    workosScim(env, orgId, "Users/" + id).delete().then().statusCode(204);
    workosScim(env, orgId, "Users/" + id).get().then().statusCode(404);
    workosScim(env, orgId, "Users/" + userId).get().then().statusCode(404);
    orgs(env.realm(), orgId + "/members/" + userId).get().then().statusCode(204);
  }

  @Test
  void aScimIdWorksOnlyInItsOwnDirectory() {
    Env env = createEnvironment();
    Env other = createEnvironment();
    String orgId = scimOrganization(env.realm());
    String sameEnvOrgId = scimOrganization(env.realm());
    String otherOrgId = scimOrganization(other.realm());
    String id =
        workosScim(env, orgId, "Users")
            .body(user("own@example.com"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");

    // unknown, another organization's directory, another environment: SCIM's 404 body
    Response unknown = workosScim(env, orgId, "Users/scim_user_01NOSUCHUSER0000000000000").get();
    assertThat(unknown.statusCode(), is(404));
    assertThat(unknown.path("schemas"), hasItem("urn:ietf:params:scim:api:messages:2.0:Error"));
    workosScim(env, sameEnvOrgId, "Users/" + id).get().then().statusCode(404);
    workosScim(env, sameEnvOrgId, "Users/" + id).delete().then().statusCode(404);
    workosScim(env, sameEnvOrgId, "Users/" + id)
        .body(user("own@example.com"))
        .put()
        .then()
        .statusCode(404);
    workosScim(other, otherOrgId, "Users/" + id).get().then().statusCode(404);
    // the user is untouched
    workosScim(env, orgId, "Users/" + id).get().then().statusCode(200);
  }

  @Test
  void aUserNoRowDescribesGetsASCIMIdAndAKeycloakIdStillReachesIt() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    // a member SCIM can see that no SCIM create made here: as provisioned through Phase Two's URL
    // before TwerkOS (a Keycloak account with scim-managed, a member of the organization)
    UserRepresentation u = new UserRepresentation();
    u.setUsername("earlier@example.com");
    u.setEmail("earlier@example.com");
    u.setEnabled(true);
    var users = keycloak.realm(env.realm()).users();
    assertThat(users.create(u).getStatus(), is(201));
    String userId = userId(env, "earlier@example.com");
    users
        .get(userId)
        .roles()
        .realmLevel()
        .add(List.of(keycloak.realm(env.realm()).roles().get("scim-managed").toRepresentation()));
    orgs(env.realm(), orgId + "/members/" + userId).put().then().statusCode(201);

    Response listed = workosScim(env, orgId, "Users").get();
    assertThat(listed.asString(), listed.statusCode(), is(200));
    String id = listed.path("Resources[0].id");
    assertThat(id, startsWith("scim_user_"));
    assertThat(listed.asString(), not(containsString(userId)));
    // the id minted on first sight is kept
    assertThat(workosScim(env, orgId, "Users/" + id).get().path("id"), is(id));
    // a client holding the Keycloak ID (provisioned before TwerkOS) still reaches the user, and
    // learns the SCIM id
    Response byKeycloakId = workosScim(env, orgId, "Users/" + userId).get();
    assertThat(byKeycloakId.statusCode(), is(200));
    assertThat(byKeycloakId.path("id"), is(id));
  }

  /**
   * The environment's custom attribute mappings (P2.6, D-92): a setting that does not parse is
   * refused, and a create with mappings set computes the row's {@code custom_attributes} without
   * failing the SCIM request. The stored values are read through the WorkOS API (P4) and the events
   * (P2.9); {@code DirectoryUserFieldsTest} covers the rules.
   */
  @Test
  void customAttributeMappingsAreCheckedAndUsedOnCreate() {
    Env env = createEnvironment();
    String orgId = scimOrganization(env.realm());
    for (String bad :
        List.of(
            "{}",
            "[{\"name\":\"favourite_colour\"}]",
            "[{\"name\":\"a\",\"path\":\"emails[type eq]\"}]")) {
      admin(env.realm(), "config")
          .body(Map.of("config", Map.of("dsync-custom-attributes", bad)))
          .put()
          .then()
          .statusCode(400);
    }
    String mappings =
        "[{\"name\":\"department_name\"},{\"name\":\"manager_id\"},"
            + "{\"name\":\"work_phone\",\"path\":\"phoneNumbers[type eq \\\"work\\\"].value\"}]";
    admin(env.realm(), "config")
        .body(Map.of("config", Map.of("dsync-custom-attributes", mappings)))
        .put()
        .then()
        .statusCode(204);
    admin(env.realm(), "config")
        .get()
        .then()
        .statusCode(200)
        .body("config.dsync-custom-attributes", is(mappings));

    Map<String, Object> body = new LinkedHashMap<>(user("custom@example.com"));
    body.put(
        "schemas",
        List.of(
            "urn:ietf:params:scim:schemas:core:2.0:User",
            "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User"));
    body.put(
        "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User",
        Map.of("department", "R&D", "manager", Map.of("value", "mgr-1")));
    body.put("phoneNumbers", List.of(Map.of("type", "work", "value", "+1 555 0100")));
    Response created = workosScim(env, orgId, "Users").body(body).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    assertThat(created.path("id"), startsWith("scim_user_"));
  }

  private static Map<String, Object> user(String email) {
    return Map.of(
        "schemas",
        List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
        "userName",
        email,
        "externalId",
        "ext-" + email,
        "name",
        Map.of("givenName", "Id", "familyName", "User"),
        "emails",
        List.of(Map.of("value", email, "primary", true)),
        "active",
        true);
  }

  private String userId(Env env, String username) {
    return keycloak.realm(env.realm()).users().searchByUsername(username, true).get(0).getId();
  }

  private String scimOrganization(String realm) {
    String location =
        orgs(realm, "")
            .body(Map.of("name", "ids-" + System.nanoTime()))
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
