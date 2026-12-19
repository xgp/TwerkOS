package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.common.mapper.TypeRef;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Directories on the organization's SCIM component (Directory Sync plan §5.5): a configuration made
 * through Phase Two's API gets TwerkOS's keys on its first authenticated SCIM request (or the admin
 * UI's first read), answers on its {@code external_key}, and turns {@code linked} on its first
 * write. The keys are read through the admin UI's route: Keycloak's component endpoint drops
 * configuration keys its provider does not declare.
 */
class DirectoriesTest extends AbstractTestBase {
  static final String SECRET = "a-shared-secret-for-the-directories-test-0123456789";

  @Test
  void aConfigurationMadeElsewhereGetsItsKeysOnTheFirstAuthenticatedRequest() {
    Env env = createEnvironment();
    String name = "directories-" + System.nanoTime();
    String orgId = scimOrganization(env.realm(), name);

    phasetwoScim(env.realm(), orgId, "Users").get().then().statusCode(200);

    Map<String, Object> d = directory(env, name);
    String id = (String) d.get("id");
    String key = (String) d.get("external_key");
    assertThat(
        List.copyOf(d.keySet()).subList(0, 9),
        is(
            List.of(
                "object",
                "id",
                "organization_id",
                "name",
                "external_key",
                "type",
                "state",
                "created_at",
                "updated_at")));
    assertThat(d.get("object"), is("directory"));
    assertThat(id, matchesPattern("directory_[0-9A-HJKMNP-TV-Z]{26}"));
    assertThat(d.get("organization_id"), is(orgIdOf(env, name)));
    assertThat(key, matchesPattern("[A-Za-z0-9]{16}"));
    assertThat(d.get("name"), is(name));
    assertThat(d.get("type"), is("generic scim v2.0"));
    // a shared secret is a credential: validating until the first write (Phase 0.2)
    assertThat(d.get("state"), is("validating"));
    String created = (String) d.get("created_at");
    assertThat(created, matchesPattern("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z"));
    assertThat(d.get("updated_at"), is(created));
    // filled by the SCIM request, which noted its time in the same instant
    assertThat(d.get("last_request_at"), is(created));
    assertThat(d.get("enabled"), is(true));
    assertThat(d.get("scim_url"), is("http://" + env.host() + ":8080/scim/v2.0/" + key));

    // WorkOS's URL on the key; a read does not link the directory
    workosScim(env, key, "Users").get().then().statusCode(200);
    assertThat(directory(env, name).get("state"), is("validating"));

    Response user =
        workosScim(env, key, "Users")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                    "userName",
                    "keyed@example.com",
                    "emails",
                    List.of(Map.of("value", "keyed@example.com", "primary", true)),
                    "active",
                    true))
            .post();
    assertThat(user.asString(), user.statusCode(), is(201));
    assertThat(
        user.path("meta.location"),
        startsWith("http://" + env.host() + ":8080/scim/v2.0/" + key + "/Users/"));
    d = directory(env, name);
    assertThat(d.get("state"), is("linked"));
    assertThat(((String) d.get("updated_at")).compareTo(created), greaterThan(0));
    assertThat(d.get("id"), is(id));
    assertThat(d.get("external_key"), is(key));

    // Phase Two's own update keeps TwerkOS's keys (keycloak-orgs 0.210, plan §4.2); a disabled
    // directory is unlinked, and linked again once enabled
    orgs(env.realm(), orgId + "/scim").body(scimConfig(false)).put().then().statusCode(200);
    d = directory(env, name);
    assertThat(d.get("enabled"), is(false));
    assertThat(d.get("state"), is("unlinked"));
    assertThat(d.get("id"), is(id));
    assertThat(d.get("external_key"), is(key));
    orgs(env.realm(), orgId + "/scim").body(scimConfig(true)).put().then().statusCode(200);
    assertThat(directory(env, name).get("state"), is("linked"));
  }

  @Test
  void theAdminUiFillsADirectoryNoRequestHasReached() {
    Env env = createEnvironment();
    String name = "unseen-" + System.nanoTime();
    String orgId = scimOrganization(env.realm(), name);
    // a request that fails authentication is not recorded
    phasetwoScimAs("not-the-secret", env.realm(), orgId, "Users").get().then().statusCode(401);
    Map<String, Object> d = directory(env, name);
    assertThat((String) d.get("id"), startsWith("directory_"));
    assertThat(d.get("state"), is("validating"));
    assertThat(d.get("last_request_at"), nullValue());
    // the same keys on the next read and after a SCIM request
    assertThat(directory(env, name).get("id"), is(d.get("id")));
    workosScim(env, (String) d.get("external_key"), "Users").get().then().statusCode(200);
    Map<String, Object> after = directory(env, name);
    assertThat(after.get("last_request_at"), not(nullValue()));
    assertThat(after.get("id"), is(d.get("id")));
    assertThat(after.get("external_key"), is(d.get("external_key")));

    // an organization without a SCIM configuration has no directory
    String plain = "plain-" + System.nanoTime();
    orgs(env.realm(), "").body(Map.of("name", plain)).post().then().statusCode(201);
    dashboard(env, "organizations", orgIdOf(env, plain), "directory").get().then().statusCode(404);
    // the admin UI's route needs an admin token
    given()
        .baseUri(getAuthUrl())
        .basePath(
            "admin/realms/"
                + env.realm()
                + "/workos/dashboard/organizations/"
                + orgIdOf(env, name)
                + "/directory")
        .get()
        .then()
        .statusCode(401);
  }

  @Test
  void oktasClientMakesItAnOktaDirectory() {
    Env env = createEnvironment();
    String name = "okta-" + System.nanoTime();
    String orgId = scimOrganization(env.realm(), name);
    phasetwoScim(env.realm(), orgId, "Users")
        .header("User-Agent", "Okta SCIM Client 1.0.0")
        .queryParam("filter", "userName eq \"nobody@example.com\"")
        .get()
        .then()
        .statusCode(200);
    assertThat(directory(env, name).get("type"), is("okta scim v2.0"));
  }

  @Test
  void aConfigurationMadeAgainAnswersOnlyOnItsNewKey() {
    Env env = createEnvironment();
    String name = "again-" + System.nanoTime();
    String orgId = scimOrganization(env.realm(), name);
    Map<String, Object> before = directory(env, name);
    String oldKey = (String) before.get("external_key");
    workosScim(env, oldKey, "Users").get().then().statusCode(200);

    orgs(env.realm(), orgId + "/scim").delete().then().statusCode(204);
    workosScim(env, oldKey, "Users").get().then().statusCode(404);
    orgs(env.realm(), orgId + "/scim").body(scimConfig(true)).post().then().statusCode(201);
    workosScim(env, oldKey, "Users").get().then().statusCode(404);

    phasetwoScim(env.realm(), orgId, "Users").get().then().statusCode(200);
    Map<String, Object> after = directory(env, name);
    String newKey = (String) after.get("external_key");
    assertThat(newKey, not(is(oldKey)));
    assertThat(after.get("id"), not(is(before.get("id"))));
    workosScim(env, newKey, "Users").get().then().statusCode(200);
    workosScim(env, oldKey, "Users").get().then().statusCode(404);
  }

  @Test
  void aKeyAnswersOnlyInItsOwnEnvironment() {
    Env env = createEnvironment();
    Env other = createEnvironment();
    String name = "other-" + System.nanoTime();
    scimOrganization(other.realm(), name);
    String otherKey = (String) directory(other, name).get("external_key");

    workosScim(other, otherKey, "Users").get().then().statusCode(200);
    workosScim(env, otherKey, "Users").get().then().statusCode(404);
  }

  /** The WorkOS id of the environment's organization with this name. */
  private String orgIdOf(Env env, String name) {
    List<Map<String, Object>> data =
        workos(env, "organizations")
            .queryParam("limit", 100)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("data");
    return data.stream()
        .filter(o -> name.equals(o.get("name")))
        .map(o -> (String) o.get("id"))
        .findFirst()
        .orElseThrow();
  }

  private RequestSpecification dashboard(Env env, String... path) {
    String[] all = new String[path.length + 1];
    all[0] = "dashboard";
    System.arraycopy(path, 0, all, 1, path.length);
    return admin(env.realm(), all);
  }

  /** The organization's directory as the admin UI reads it. */
  private Map<String, Object> directory(Env env, String orgName) {
    return dashboard(env, "organizations", orgIdOf(env, orgName), "directory")
        .get()
        .then()
        .statusCode(200)
        .extract()
        .as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }

  private static Map<String, Object> scimConfig(boolean enabled) {
    return Map.of(
        "enabled",
        enabled,
        "email_as_username",
        true,
        "auth",
        Map.of("type", "EXTERNAL_SECRET", "shared_secret", SECRET));
  }

  private String scimOrganization(String realm, String name) {
    String location =
        orgs(realm, "")
            .body(Map.of("name", name))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .header("Location");
    String orgId = location.substring(location.lastIndexOf('/') + 1);
    orgs(realm, orgId + "/scim").body(scimConfig(true)).post().then().statusCode(201);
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
    return phasetwoScimAs(SECRET, realm, orgId, path);
  }

  private RequestSpecification phasetwoScimAs(
      String token, String realm, String orgId, String path) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/scim/v2/organizations/" + orgId + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + token);
  }
}
