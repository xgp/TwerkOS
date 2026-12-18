package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import io.phasetwo.keycloak.workos.support.WorkOSStub;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Directory Sync plan §7.3, method 3 (D-4, D-119): a migrated directory learns the IdP's WorkOS
 * token by checking it against WorkOS's SCIM endpoint, while the migration's window is open.
 */
class ScimTokenCheckTest extends AbstractMigrationTest {

  Response scim(Env env, Object key, String token) {
    var r = workos(env.host(), null, "scim/v2.0/" + key + "/Users");
    if (token != null) r = r.header("Authorization", "Bearer " + token);
    return r.get();
  }

  /**
   * The token checks sent to WorkOS ({@code GET …/Users?count=1}); the id mapping's reads that
   * follow an accepted token (D-121, {@code ScimIdMappingTest}) are not checks.
   */
  long checks(WorkOSStub.Env src, Object key) {
    return src.requests.stream()
        .filter(r -> r.equals("GET /scim/v2.0/" + key + "/Users?count=1"))
        .count();
  }

  @Test
  void aMigratedDirectoryLearnsItsTokenFromWorkOS() {
    WorkOSStub.Env src = source();
    var acme = src.addOrganization("Acme", null, List.of());
    var okta = src.addDirectory(acme, "okta scim v2.0", "Acme Okta");
    src.addDirectoryUser(
        okta, "alice@acme.example", "Alice", "Directory", "00uALICE0000000000001", "active", null);
    String token = src.scimToken(okta);
    Object key = okta.get("external_key");
    String dir = String.valueOf(okta.get("id"));

    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));

    // a token WorkOS refuses: 401 with WorkOS's body, asked once, then refused from the cache
    scim(env, key, "se_WRONGwrongWRONGwrong00001")
        .then()
        .statusCode(401)
        .body("detail", is("Unauthorized"));
    assertThat(checks(src, key), is(1L));
    scim(env, key, "se_WRONGwrongWRONGwrong00001").then().statusCode(401);
    assertThat(checks(src, key), is(1L));
    // no bearer token: nothing to ask
    scim(env, key, null).then().statusCode(401);
    assertThat(checks(src, key), is(1L));

    // WorkOS unreachable: 503, nothing stored or cached
    src.failWhen = "/scim/v2.0/" + key;
    scim(env, key, token).then().statusCode(503).body("status", is("503"));
    assertThat(checks(src, key), is(2L));
    src.failWhen = null;
    assertThat(tokens(env, dir).size(), is(0));

    // the IdP's token: WorkOS accepts it, it is stored (source workos) and the request goes on
    scim(env, key, token).then().statusCode(200);
    assertThat(checks(src, key), is(3L));
    List<Map<String, Object>> stored = tokens(env, dir);
    assertThat(stored.size(), is(1));
    assertThat(stored.get(0).get("source"), is("workos"));
    assertThat(stored.get(0).get("token_suffix"), is(token.substring(token.length() - 3)));
    // from now on the stored hash answers, without WorkOS
    scim(env, key, token).then().statusCode(200);
    assertThat(checks(src, key), is(3L));

    // checks are rate-limited per directory: once over the rate, refused without asking WorkOS
    boolean limited = false;
    for (int i = 0; i < 25 && !limited; i++) {
      long before = checks(src, key);
      int status = scim(env, key, String.format("se_RATE%020d", i)).statusCode();
      if (status == 503) {
        assertThat(checks(src, key), is(before));
        limited = true;
      } else assertThat(status, is(401));
    }
    assertThat(limited, is(true));

    // the window closes with the fallback (cutover with 0 days): a new WorkOS token is no longer
    // checked, the stored one still works
    String rotated = src.scimToken(okta);
    admin(env.realm(), "migration", "cutover")
        .body(
            Map.of(
                "freeze_acknowledged",
                true,
                "dns_ready",
                true,
                "fallback_days",
                0,
                "tail_seconds",
                60))
        .put()
        .then()
        .statusCode(200);
    await(
        "cutover ready",
        Duration.ofSeconds(30),
        () ->
            Boolean.TRUE.equals(
                    admin(env.realm(), "migration", "cutover").get().jsonPath().get("ready"))
                ? true
                : null);
    admin(env.realm(), "migration", "cutover", "start").post().then().statusCode(200);
    long before = checks(src, key);
    scim(env, key, rotated).then().statusCode(401);
    assertThat(checks(src, key), is(before));
    scim(env, key, token).then().statusCode(200);
    assertThat(tokens(env, dir).size(), is(1));
  }

  Response enter(Env env, String dir, Object value) {
    return admin(env.realm(), "dashboard", "directories", dir, "tokens")
        .body(Map.of("value", value))
        .post();
  }

  @Test
  void anEnteredTokenIsCheckedAgainstWorkOSBeforeItIsStored() {
    WorkOSStub.Env src = source();
    var acme = src.addOrganization("Acme", null, List.of());
    var entra = src.addDirectory(acme, "azure scim v2.0", "Acme Entra");
    String token = src.scimToken(entra);
    Object key = entra.get("external_key");
    String dir = String.valueOf(entra.get("id"));

    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));

    // not a token: refused without asking WorkOS
    enter(env, dir, "  ").then().statusCode(422).body("errors[0].field", is("value"));
    enter(env, dir, "se_has a space").then().statusCode(422).body("errors[0].code", is("invalid"));
    enter(env, dir, 42).then().statusCode(422);
    assertThat(checks(src, key), is(0L));

    // WorkOS refuses it: 422, nothing stored; asked again on a retry (no cache for the operator)
    enter(env, dir, "se_WRONGwrongWRONGwrong00002")
        .then()
        .statusCode(422)
        .body("errors[0].field", is("value"))
        .body("errors[0].code", is("invalid"));
    enter(env, dir, "se_WRONGwrongWRONGwrong00002").then().statusCode(422);
    assertThat(checks(src, key), is(2L));

    // WorkOS unreachable: 503, nothing stored
    src.failWhen = "/scim/v2.0/" + key;
    enter(env, dir, token).then().statusCode(503).body("code", is("workos_unavailable"));
    src.failWhen = null;
    assertThat(checks(src, key), is(3L));
    assertThat(tokens(env, dir).size(), is(0));

    // the IdP's token: stored with source entered, the value never echoed
    @SuppressWarnings("unchecked")
    Map<String, Object> made =
        enter(env, dir, token).then().statusCode(201).extract().as(Map.class);
    assertThat(checks(src, key), is(4L));
    assertThat(made.containsKey("value"), is(false));
    @SuppressWarnings("unchecked")
    Map<String, Object> t = (Map<String, Object>) made.get("token");
    assertThat(t.get("source"), is("entered"));
    assertThat(t.get("directory_id"), is(dir));
    assertThat(t.get("token_suffix"), is(token.substring(token.length() - 3)));
    List<Map<String, Object>> stored = tokens(env, dir);
    assertThat(stored.size(), is(1));
    assertThat(stored.get(0).get("id"), is(t.get("id")));

    // the IdP's SCIM requests now pass on the stored hash, without WorkOS
    scim(env, key, token).then().statusCode(200);
    assertThat(checks(src, key), is(4L));
    // entered twice: 409, WorkOS not asked
    enter(env, dir, token).then().statusCode(409).body("code", is("directory_token_exists"));
    assertThat(checks(src, key), is(4L));

    // a second token (WorkOS rotated it), then the limit: 409 without asking WorkOS
    String second = src.scimToken(entra);
    enter(env, dir, second).then().statusCode(201);
    assertThat(tokens(env, dir).size(), is(2));
    long before = checks(src, key);
    enter(env, dir, "se_THIRDthirdTHIRDthird0003")
        .then()
        .statusCode(409)
        .body("code", is("directory_token_limit"));
    assertThat(checks(src, key), is(before));
  }

  @Test
  void aDirectoryMadeInTwerkOSNeverAsksWorkOS() {
    WorkOSStub.Env src = source();
    var acme = src.addOrganization("Acme", null, List.of());
    var okta = src.addDirectory(acme, "okta scim v2.0", "Acme Okta");
    String token = src.scimToken(okta);
    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));
    // the imported directory deleted, and made again in TwerkOS for the same organization
    String dir = String.valueOf(okta.get("id"));
    workos(env, "directories/" + dir).delete().then().statusCode(202);
    Map<String, Object> made =
        admin(env.realm(), "dashboard", "organizations", (String) acme.get("id"), "directory")
            .body(Map.of("name", "Made here", "type", "okta scim v2.0"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .as(Map.class);
    long before = src.requests.stream().filter(r -> r.startsWith("GET /scim/")).count();
    scim(env, made.get("external_key"), token).then().statusCode(401);
    assertThat(src.requests.stream().filter(r -> r.startsWith("GET /scim/")).count(), is(before));
    // nor does entering the IdP's token: 422 not_migrated, nothing stored
    String here = String.valueOf(made.get("id"));
    enter(env, here, token)
        .then()
        .statusCode(422)
        .body("errors[0].field", is("value"))
        .body("errors[0].code", is("not_migrated"));
    assertThat(src.requests.stream().filter(r -> r.startsWith("GET /scim/")).count(), is(before));
    assertThat(tokens(env, here).size(), is(0));
  }

  List<Map<String, Object>> tokens(Env env, String dir) {
    return admin(env.realm(), "dashboard", "directories", dir, "tokens")
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList("data");
  }
}
