package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;

/**
 * Directory Sync plan Phase 0.4–0.6, on keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2.
 * Prints what it finds; the assertions are the plan's assumptions.
 */
class ScimSpikeTest extends AbstractTestBase {

  static final String SECRET = "a-shared-secret-for-the-spike-0123456789";
  static final String KEY = "SpikeExtKey0001";

  @Test
  void spike() {
    Env env = createEnvironment();
    String realm = env.realm();

    // an organization through the WorkOS API
    String orgId =
        workos(env, "/organizations")
            .body(Map.of("name", "Spike Org"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    List<Map<String, Object>> p2orgs =
        orgsApi(realm, "").get().then().statusCode(200).extract().jsonPath().getList("$");
    System.out.println("[spike] WorkOS org " + orgId + "; Phase Two orgs " + p2orgs);
    String p2Id = (String) p2orgs.get(0).get("id");

    // realm flag, scim-managed role, the organization's SCIM config
    RealmRepresentation rr = keycloak.realm(realm).toRepresentation();
    System.out.println("[spike] realm event listeners " + rr.getEventsListeners());
    Map<String, String> attrs = rr.getAttributes() == null ? new HashMap<>() : rr.getAttributes();
    attrs.put("_providerConfig.orgs.config.scimEnabled", "true");
    rr.setAttributes(attrs);
    keycloak.realm(realm).update(rr);
    RoleRepresentation role = new RoleRepresentation();
    role.setName("scim-managed");
    keycloak.realm(realm).roles().create(role);
    orgsApi(realm, p2Id + "/scim")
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
        .log()
        .ifValidationFails()
        .statusCode(201);

    // the segment the spike resolves: an organization attribute
    Map<String, Object> org =
        orgsApi(realm, p2Id).get().then().statusCode(200).extract().jsonPath().getMap("$");
    @SuppressWarnings("unchecked")
    Map<String, Object> oa =
        org.get("attributes") == null
            ? new HashMap<>()
            : new HashMap<>((Map<String, Object>) org.get("attributes"));
    oa.put("workos.directory.external_key", List.of(KEY));
    org.put("attributes", oa);
    orgsApi(realm, p2Id).body(org).put().then().log().ifValidationFails().statusCode(204);

    // 0.4 and 0.5: create through the segment, with the spike's token
    Response created =
        scim(realm, KEY, "Users", "spike-token")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                    "userName",
                    "spike.user@example.com",
                    "externalId",
                    "ext-1",
                    "name",
                    Map.of("givenName", "Spike", "familyName", "User"),
                    "emails",
                    List.of(Map.of("value", "spike.user@example.com", "primary", true)),
                    "title",
                    "Not stored by Metatavu",
                    "active",
                    true))
            .post();
    System.out.println(
        "[spike] create "
            + created.statusCode()
            + " Location="
            + created.header("Location")
            + " body="
            + created.asString());
    assertEquals(201, created.statusCode());
    String id = created.path("id");
    assertTrue(id.startsWith("directory_user_"), "the twerkos provider (order 200) answered");
    assertTrue(created.header("Location").endsWith("/v2/Users/" + id), "Location rewritten");
    String metaLoc = created.path("meta.location");
    System.out.println("[spike] meta.location " + metaLoc);

    // find and list by the translated id; the configured secret also works (super check)
    Response found = scim(realm, KEY, "Users/" + id, "spike-token").get();
    System.out.println("[spike] find " + found.statusCode() + " " + found.asString());
    assertEquals(200, found.statusCode());
    assertEquals(id, found.path("id"));
    Response listed = scim(realm, p2Id, "Users", SECRET).get();
    System.out.println(
        "[spike] list via org id + secret " + listed.statusCode() + " " + listed.asString());
    assertEquals(200, listed.statusCode());
    assertEquals(id, listed.path("Resources[0].id"));
    Response filtered =
        scim(realm, KEY, "Users", "spike-token")
            .queryParam("filter", "externalId eq \"ext-1\"")
            .get();
    System.out.println(
        "[spike] externalId filter " + filtered.statusCode() + " " + filtered.asString());
    Response wrong = scim(realm, KEY, "Users", "wrong").get();
    System.out.println("[spike] wrong token " + wrong.statusCode());
    assertEquals(401, wrong.statusCode());
    Response groups = scim(realm, KEY, "Groups", "spike-token").get();
    System.out.println(
        "[spike] groups (Phase Two delegate) " + groups.statusCode() + " " + groups.asString());

    // PATCH with a path Metatavu does not store, then active:false
    Response patchTitle =
        scim(realm, KEY, "Users/" + id, "spike-token")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                    "Operations",
                    List.of(Map.of("op", "Add", "path", "title", "value", "QA"))))
            .patch();
    System.out.println(
        "[spike] patch title " + patchTitle.statusCode() + " " + patchTitle.asString());
    Response deactivate =
        scim(realm, KEY, "Users/" + id, "spike-token")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                    "Operations",
                    List.of(Map.of("op", "Replace", "path", "active", "value", "False"))))
            .patch();
    System.out.println(
        "[spike] patch active False " + deactivate.statusCode() + " " + deactivate.asString());
    String kcId = id.substring("directory_user_".length());
    System.out.println(
        "[spike] Keycloak user enabled after active False: "
            + keycloak.realm(realm).users().get(kcId).toRepresentation().isEnabled());

    // 0.6: admin events from SCIM writes, and whether ext-event-workos turned them into events
    List<Map<String, Object>> events =
        await(
            "SCIM admin events",
            Duration.ofSeconds(10),
            () -> {
              List<Map<String, Object>> l =
                  getAdminEvents(realm).then().extract().jsonPath().getList("$");
              return l.stream()
                      .anyMatch(e -> String.valueOf(e.get("resourcePath")).contains("/members"))
                  ? l
                  : null;
            });
    for (Map<String, Object> e : events) {
      System.out.println(
          "[spike] admin event "
              + e.get("operationType")
              + " "
              + e.get("resourceType")
              + " "
              + e.get("resourcePath")
              + " auth="
              + e.get("authDetails")
              + " details="
              + e.get("details"));
    }
    assertTrue(
        events.stream()
            .anyMatch(
                e ->
                    ("organizations/" + p2Id + "/members").equals(e.get("resourcePath"))
                        && "ORGANIZATION_MEMBERSHIP".equals(e.get("resourceType"))));
    Response wosEvents =
        workos(env, "/events")
            .queryParam("events", "organization_membership.created")
            .queryParam("events", "user.created")
            .get();
    System.out.println(
        "[spike] WorkOS events " + wosEvents.statusCode() + " " + wosEvents.asString());

    Response del = scim(realm, KEY, "Users/" + id, "spike-token").delete();
    System.out.println("[spike] delete " + del.statusCode());
    assertFalse(del.statusCode() >= 500);
    assertNotNull(metaLoc);
  }

  RequestSpecification orgsApi(String realm, String path) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/orgs/" + path)
        .contentType("application/json")
        .auth()
        .oauth2(getAdminAccessToken());
  }

  RequestSpecification scim(String realm, String segment, String path, String token) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/scim/v2/organizations/" + segment + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + token);
  }
}
