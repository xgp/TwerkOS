package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import io.phasetwo.keycloak.workos.support.WorkOSStub;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Directory Sync plan §7.3, mapping the SCIM ids (D-121): once TwerkOS holds a migrated directory's
 * WorkOS token in clear, the imported users and groups take the {@code scim_user_…}/{@code
 * scim_group_…} ids WorkOS gave the IdP, read from WorkOS's SCIM endpoint, so the IdP's next
 * requests name rows TwerkOS has.
 */
class ScimIdMappingTest extends AbstractMigrationTest {
  static final String PATCH_OP = "urn:ietf:params:scim:api:messages:2.0:PatchOp";

  io.restassured.specification.RequestSpecification scim(
      Env env, Object key, String token, String path) {
    return workos(env.host(), null, "scim/v2.0/" + key + "/" + path)
        .header("Authorization", "Bearer " + token)
        .contentType("application/scim+json");
  }

  @SuppressWarnings("unchecked")
  Map<String, Object> dashboardUser(Env env, String dir, Object directoryUserId) {
    return admin(env.realm(), "dashboard", "directories", dir, "users", (String) directoryUserId)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .as(Map.class);
  }

  long reads(WorkOSStub.Env src, String prefix) {
    return src.requests.stream().filter(r -> r.startsWith(prefix)).count();
  }

  @Test
  @SuppressWarnings("unchecked")
  void anEnteredTokenMapsEveryImportedUserAndGroup() {
    WorkOSStub.Env src = source();
    var acme = src.addOrganization("Acme", null, List.of());
    var okta = src.addDirectory(acme, "okta scim v2.0", "Acme Okta");
    var alice =
        src.addDirectoryUser(
            okta, "alice@acme.example", "Alice", "Ng", "00uALICE000000000001", "active", null);
    var bob =
        src.addDirectoryUser(
            okta, "bob@acme.example", "Bob", "Ng", "00uBOB00000000000001", "active", null);
    var carol =
        src.addDirectoryUser(
            okta, "carol@acme.example", "Carol", "Ng", "00uCAROL000000000001", "active", null);
    // Okta's group push sends no externalId: WorkOS's idp_id is the name
    var eng = src.addDirectoryGroup(okta, "Engineering", "Engineering");
    var sales = src.addDirectoryGroup(okta, "Sales", "grp-sales");
    src.addGroupMember(eng, alice);
    src.addGroupMember(eng, bob);
    src.addGroupMember(sales, carol);
    String token = src.scimToken(okta);
    Object key = okta.get("external_key");
    String dir = String.valueOf(okta.get("id"));

    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));

    // imported with placeholder SCIM ids, not WorkOS's
    Map<String, Object> before = dashboardUser(env, dir, alice.get("id"));
    assertThat(before.get("scim_id"), is(not(src.scimId(alice))));
    assertThat(
        (List<String>) ((Map<String, Object>) before.get("raw")).get("schemas"),
        not(hasItem("urn:ietf:params:scim:schemas:extension:enterprise:2.0:User")));

    // the operator enters the IdP's token: checked, stored, and the job reads WorkOS's SCIM ids
    admin(env.realm(), "dashboard", "directories", dir, "tokens")
        .body(Map.of("value", token))
        .post()
        .then()
        .statusCode(201);
    for (var u : List.of(alice, bob, carol))
      await(
          "directory user " + u.get("email") + " mapped",
          Duration.ofSeconds(30),
          () ->
              src.scimId(u).equals(dashboardUser(env, dir, u.get("id")).get("scim_id")) ? 1 : null);
    // RAW is WorkOS's SCIM record now (its enterprise schema), without its id and meta
    Map<String, Object> raw =
        (Map<String, Object>) dashboardUser(env, dir, alice.get("id")).get("raw");
    assertThat(
        (List<String>) raw.get("schemas"),
        hasItem("urn:ietf:params:scim:schemas:extension:enterprise:2.0:User"));
    assertThat(raw.containsKey("id"), is(false));
    assertThat(raw.containsKey("meta"), is(false));
    // one page each: the stub answered everything at once
    assertThat(reads(src, "GET /scim/v2.0/" + key + "/Users?startIndex=1&count=100"), is(1L));
    await(
        "groups read",
        Duration.ofSeconds(30),
        () ->
            reads(src, "GET /scim/v2.0/" + key + "/Groups?startIndex=1&count=100") == 1 ? 1 : null);

    // the IdP's own ids now name TwerkOS's rows: a user, a group with its members, a write
    scim(env, key, token, "Users/" + src.scimId(bob))
        .get()
        .then()
        .statusCode(200)
        .body("id", is(src.scimId(bob)))
        .body("userName", is("bob@acme.example"));
    await(
        "group mapped",
        Duration.ofSeconds(30),
        () ->
            scim(env, key, token, "Groups/" + src.scimId(eng)).get().statusCode() == 200
                ? 1
                : null);
    List<String> members =
        scim(env, key, token, "Groups/" + src.scimId(eng))
            .get()
            .then()
            .statusCode(200)
            .body("displayName", is("Engineering"))
            .extract()
            .jsonPath()
            .getList("members.value");
    assertThat(members, containsInAnyOrder(src.scimId(alice), src.scimId(bob)));
    scim(env, key, token, "Groups/" + src.scimId(sales))
        .get()
        .then()
        .statusCode(200)
        .body("externalId", is("grp-sales"));
    scim(env, key, token, "Users/" + src.scimId(carol))
        .body(
            Map.of(
                "schemas",
                List.of(PATCH_OP),
                "Operations",
                List.of(Map.of("op", "replace", "path", "title", "value", "Lead"))))
        .patch()
        .then()
        .statusCode(200)
        .body("id", is(src.scimId(carol)));
    // nothing was read one id at a time: the job had mapped them all
    assertThat(reads(src, "GET /scim/v2.0/" + key + "/Users/"), is(0L));
    assertThat(reads(src, "GET /scim/v2.0/" + key + "/Groups/"), is(0L));
  }

  @Test
  void anUnmappedIdIsReadFromWorkOSOnTheIdPsRequest() {
    WorkOSStub.Env src = source();
    var acme = src.addOrganization("Acme", null, List.of());
    var dir = src.addDirectory(acme, "generic scim v2.0", "Acme SCIM");
    var alice =
        src.addDirectoryUser(dir, "alice@acme.example", "Alice", "Ng", "ext-alice", "active", null);
    var bob = src.addDirectoryUser(dir, "bob@acme.example", "Bob", "Ng", "ext-bob", "active", null);
    var dave =
        src.addDirectoryUser(dir, "dave@acme.example", "Dave", "Ng", "ext-dave", "active", null);
    var eng = src.addDirectoryGroup(dir, "Engineering", "grp-eng");
    src.addGroupMember(eng, alice);
    String token = src.scimToken(dir);
    Object key = dir.get("external_key");
    String dirId = String.valueOf(dir.get("id"));

    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));

    // WorkOS's lists fail, so the job maps nothing; the token check and single reads still work
    src.failWhen = "startIndex";
    // the IdP's first request names WorkOS's id for Bob: the token is learned (method 3), then the
    // id read from WorkOS and mapped, and the request served
    scim(env, key, token, "Users/" + src.scimId(bob))
        .get()
        .then()
        .statusCode(200)
        .body("id", is(src.scimId(bob)));
    assertThat(reads(src, "GET /scim/v2.0/" + key + "/Users/" + src.scimId(bob)), is(1L));
    // served from the row from now on
    scim(env, key, token, "Users/" + src.scimId(bob)).get().then().statusCode(200);
    assertThat(reads(src, "GET /scim/v2.0/" + key + "/Users/" + src.scimId(bob)), is(1L));

    // a group PATCH naming WorkOS's group id and a member's: both read, the member added
    scim(env, key, token, "Groups/" + src.scimId(eng))
        .body(
            Map.of(
                "schemas",
                List.of(PATCH_OP),
                "Operations",
                List.of(
                    Map.of(
                        "op",
                        "add",
                        "path",
                        "members",
                        "value",
                        List.of(Map.of("value", src.scimId(bob)))))))
        .patch()
        .then()
        .statusCode(204);
    Response group = scim(env, key, token, "Groups/" + src.scimId(eng)).get();
    group.then().statusCode(200);
    // Alice is still a member under her placeholder id (not named by the IdP yet), Bob under
    // WorkOS's
    assertThat(group.jsonPath().getList("members.value"), hasItem(src.scimId(bob)));
    assertThat(group.jsonPath().getList("members.value").size(), is(2));
    assertThat(reads(src, "GET /scim/v2.0/" + key + "/Groups/" + src.scimId(eng)), is(1L));

    // an id WorkOS does not know: 404, asked once, then not again for a while
    String unknown = "scim_user_01AAAAAAAAAAAAAAAAAAAAAAAA";
    scim(env, key, token, "Users/" + unknown).get().then().statusCode(404);
    scim(env, key, token, "Users/" + unknown).get().then().statusCode(404);
    assertThat(reads(src, "GET /scim/v2.0/" + key + "/Users/" + unknown), is(1L));

    // a token TwerkOS generated is not WorkOS's: Dave's WorkOS id is not read with it
    String generated =
        admin(env.realm(), "dashboard", "directories", dirId, "tokens")
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getString("value");
    scim(env, key, generated, "Users/" + src.scimId(dave)).get().then().statusCode(404);
    assertThat(reads(src, "GET /scim/v2.0/" + key + "/Users/" + src.scimId(dave)), is(0L));
    // the IdP's token reads it
    scim(env, key, token, "Users/" + src.scimId(dave))
        .get()
        .then()
        .statusCode(200)
        .body("id", is(src.scimId(dave)));
    src.failWhen = null;
  }
}
