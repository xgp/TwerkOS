package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;

import io.restassured.common.mapper.TypeRef;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Directory tokens (Directory Sync plan §5.5, §8.2): generated in the admin UI and shown once,
 * stored as an Argon2id hash with WorkOS's suffix, two at most, revoked by id. The first token turns
 * an {@code unlinked} directory {@code validating}, as on WorkOS (Phase 0.2); a {@code GET} does not
 * link it, a write does.
 */
class DirectoryTokensTest extends AbstractDashboardTest {

  @Test
  void generatedShownOnceTwoAtMostAndRevoked() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Tokens " + tag(), null).getString("id");
    Map<String, Object> d =
        read(dashboard(admin, env.realm(), "organizations/" + orgId + "/directory").post(), 201);
    String id = (String) d.get("id");
    String key = (String) d.get("external_key");
    String tokens = "directories/" + id + "/tokens";
    assertThat(list(admin, env, tokens), is(List.of()));

    // the first token: shown once, WorkOS's format; the directory is now validating
    Map<String, Object> first = read(dashboard(admin, env.realm(), tokens).post(), 201);
    String value = (String) first.get("value");
    assertThat(value, matchesPattern("se_[A-Za-z0-9]{25}"));
    @SuppressWarnings("unchecked")
    Map<String, Object> t = (Map<String, Object>) first.get("token");
    assertThat(
        List.copyOf(t.keySet()),
        is(
            List.of(
                "object",
                "id",
                "directory_id",
                "organization_id",
                "token_suffix",
                "source",
                "created_at")));
    assertThat(t.get("object"), is("directory_token"));
    assertThat((String) t.get("id"), matchesPattern("directory_token_[0-9A-HJKMNP-TV-Z]{26}"));
    assertThat(t.get("directory_id"), is(id));
    assertThat(t.get("organization_id"), is(orgId));
    assertThat(t.get("token_suffix"), is(value.substring(value.length() - 3)));
    assertThat(t.get("source"), is("generated"));
    assertThat(directory(admin, env, id).get("state"), is("validating"));

    // the list never shows the value or the hash
    List<Map<String, Object>> listed = list(admin, env, tokens);
    assertThat(listed, is(List.of(t)));
    assertThat(listed.toString(), not(containsString(value)));
    assertThat(listed.toString().contains("argon2"), is(false));

    // it authenticates; a GET does not link the directory, a write does
    scim(env, key, value, "Users").get().then().statusCode(200);
    assertThat(directory(admin, env, id).get("state"), is("validating"));

    // two at most
    Map<String, Object> second = read(dashboard(admin, env.realm(), tokens).post(), 201);
    String secondValue = (String) second.get("value");
    assertThat(secondValue, not(value));
    var limit =
        dashboard(admin, env.realm(), tokens).post().then().statusCode(409).extract().jsonPath();
    assertThat(limit.getString("code"), is("directory_token_limit"));
    assertThat(list(admin, env, tokens).size(), is(2));

    // revoking the first refuses it from the next request on; the second still works
    dashboard(admin, env.realm(), tokens + "/" + t.get("id")).delete().then().statusCode(204);
    scim(env, key, value, "Users").get().then().statusCode(401);
    scim(env, key, secondValue, "Users").get().then().statusCode(200);
    dashboard(admin, env.realm(), tokens + "/" + t.get("id")).delete().then().statusCode(404);
    assertThat(list(admin, env, tokens).size(), is(1));
    read(dashboard(admin, env.realm(), tokens).post(), 201);

    // a write links it
    String email = "tokens-" + tag() + "@example.com";
    scim(env, key, secondValue, "Users")
        .body(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                "userName",
                email,
                "emails",
                List.of(Map.of("value", email, "primary", true)),
                "name",
                Map.of("givenName", "Token", "familyName", "User"),
                "active",
                true))
        .post()
        .then()
        .statusCode(201);
    assertThat(directory(admin, env, id).get("state"), is("linked"));
  }

  @Test
  void permissionsAndIsolation() {
    Env env = environment();
    Env otherEnv = environment();
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Token perms " + tag(), null).getString("id");
    String id =
        (String)
            read(dashboard(admin, env.realm(), "organizations/" + orgId + "/directory").post(), 201)
                .get("id");
    String tokens = "directories/" + id + "/tokens";

    // reading needs view_identity_providers, generating and revoking manage_identity_providers
    dashboard(supportViewer(env.realm()), env.realm(), tokens).get().then().statusCode(403);
    dashboard(support(env.realm()), env.realm(), tokens).post().then().statusCode(403);
    String viewer = teamMember(env.realm(), "view-realm", "view-users", "view-identity-providers");
    list(viewer, env, tokens);
    dashboard(viewer, env.realm(), tokens).post().then().statusCode(403);
    String connectionsAdmin =
        teamMember(
            env.realm(),
            "view-realm",
            "view-users",
            "view-identity-providers",
            "manage-identity-providers");
    Map<String, Object> made = read(dashboard(connectionsAdmin, env.realm(), tokens).post(), 201);
    @SuppressWarnings("unchecked")
    String tokenId = (String) ((Map<String, Object>) made.get("token")).get("id");
    dashboard(viewer, env.realm(), tokens + "/" + tokenId).delete().then().statusCode(403);

    // a directory answers only in its own environment
    dashboard(admin, otherEnv.realm(), tokens).get().then().statusCode(404);
    dashboard(admin, otherEnv.realm(), tokens).post().then().statusCode(404);
    dashboard(admin, otherEnv.realm(), tokens + "/" + tokenId).delete().then().statusCode(404);
    assertThat(list(admin, env, tokens).size(), is(1));

    // unknown directory and token
    dashboard(admin, env.realm(), "directories/directory_unknown/tokens")
        .get()
        .then()
        .statusCode(404);
    dashboard(admin, env.realm(), tokens + "/directory_token_unknown")
        .delete()
        .then()
        .statusCode(404);
  }

  private List<Map<String, Object>> list(String token, Env env, String path) {
    Map<String, Object> l = read(dashboard(token, env.realm(), path).get(), 200);
    assertThat(l.get("object"), is("list"));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> data = (List<Map<String, Object>>) l.get("data");
    return data;
  }

  private Map<String, Object> directory(String token, Env env, String id) {
    return read(dashboard(token, env.realm(), "directories/" + id).get(), 200);
  }

  private RequestSpecification scim(Env env, String key, String bearer, String path) {
    return workos(env.host(), null, "scim/v2.0/" + key + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + bearer);
  }

  private static Map<String, Object> read(io.restassured.response.Response r, int status) {
    assertThat(r.asString(), r.statusCode(), is(status));
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }
}
