package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import io.phasetwo.keycloak.workos.resource.dashboard.AbstractDashboardTest;
import io.restassured.common.mapper.TypeRef;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * SCIM authentication (Directory Sync plan §5.5): TwerkOS's directory tokens first, then Phase Two's
 * own credential. A token works on both SCIM URLs of its own directory and nowhere else: not after
 * it is revoked, not while the directory is disabled, not on another organization's directory, not
 * in another environment.
 */
class ScimAuthTest extends AbstractDashboardTest {
  static final String SECRET = "a-shared-secret-for-the-scim-auth-test-0123456789";

  record Dir(Env env, String orgId, String internalId, String id, String key) {}

  @Test
  void aWrongMissingOrRevokedTokenIsRefused() {
    Env env = environment();
    Dir d = directory(env);
    String token = token(d);

    workosScim(d, token).get().then().statusCode(200);
    phasetwoScim(d, token).get().then().statusCode(200);

    refusedAsWorkOS(workosScim(d, "se_" + "x".repeat(25)).get());
    phasetwoScim(d, "se_" + "x".repeat(25)).get().then().statusCode(401);
    // Okta's SCIM 2.0 SPEC test sends no scheme at all
    refusedAsWorkOS(
        workos(env.host(), null, "scim/v2.0/" + d.key() + "/Users")
            .accept("application/scim+json")
            .header("Authorization", "non-token")
            .get());
    workosScim(d, token.substring(0, token.length() - 1)).get().then().statusCode(401);
    workos(env.host(), null, "scim/v2.0/" + d.key() + "/Users")
        .accept("application/scim+json")
        .get()
        .then()
        .statusCode(401);
    workos(env.host(), null, "scim/v2.0/" + d.key() + "/Users")
        .accept("application/scim+json")
        .header(
            "Authorization",
            "Basic " + java.util.Base64.getEncoder().encodeToString(("u:" + token).getBytes()))
        .get()
        .then()
        .statusCode(401);
    // the scheme is case-insensitive (RFC 7235)
    workos(env.host(), null, "scim/v2.0/" + d.key() + "/Users")
        .accept("application/scim+json")
        .header("Authorization", "bearer " + token)
        .get()
        .then()
        .statusCode(200);

    // revoked: refused from the next request on, on both URLs
    String tokenId = onlyTokenId(d);
    dashboard(getAdminAccessToken(), env.realm(), "directories/" + d.id() + "/tokens/" + tokenId)
        .delete()
        .then()
        .statusCode(204);
    workosScim(d, token).get().then().statusCode(401);
    phasetwoScim(d, token).get().then().statusCode(401);
  }

  @Test
  void aDisabledDirectoryRefusesItsToken() {
    Env env = environment();
    Dir d = directory(env);
    String token = token(d);
    workosScim(d, token).get().then().statusCode(200);

    // Phase Two's switch: its context is refused before any credential is checked
    phasetwoConfig(d).body(Map.of("enabled", false)).put().then().statusCode(200);
    workosScim(d, token).get().then().statusCode(404);
    phasetwoScim(d, token).get().then().statusCode(404);

    phasetwoConfig(d).body(Map.of("enabled", true)).put().then().statusCode(200);
    workosScim(d, token).get().then().statusCode(200);
  }

  @Test
  void aTokenAnswersOnlyForItsOwnOrganizationAndEnvironment() {
    Env env = environment();
    Env otherEnv = environment();
    Dir a = directory(env);
    Dir b = directory(env);
    Dir elsewhere = directory(otherEnv);
    String tokenA = token(a);
    String tokenB = token(b);
    String tokenElsewhere = token(elsewhere);

    // another organization's directory in the same environment
    workosScim(b, tokenA).get().then().statusCode(401);
    phasetwoScim(b, tokenA).get().then().statusCode(401);
    workosScim(b, tokenB).get().then().statusCode(200);

    // another environment: its directory refuses the token, and the key does not resolve here
    workosScim(elsewhere, tokenA).get().then().statusCode(401);
    phasetwoScim(elsewhere, tokenA).get().then().statusCode(401);
    workosScim(new Dir(env, null, null, null, elsewhere.key()), tokenElsewhere)
        .get()
        .then()
        .statusCode(404);
    workosScim(elsewhere, tokenElsewhere).get().then().statusCode(200);
  }

  @Test
  void phaseTwosSecretKeepsWorkingBesideTwerkOSsTokens() {
    Env env = environment();
    Dir d = directory(env);

    // Phase Two's own update sets its secret and keeps TwerkOS's keys (plan §4.2)
    phasetwoConfig(d)
        .body(
            Map.of(
                "enabled",
                true,
                "email_as_username",
                true,
                "auth",
                Map.of("type", "EXTERNAL_SECRET", "shared_secret", SECRET)))
        .put()
        .then()
        .statusCode(200);
    workosScim(d, SECRET).get().then().statusCode(200);

    String token = token(d);
    workosScim(d, token).get().then().statusCode(200);
    phasetwoScim(d, token).get().then().statusCode(200);
    workosScim(d, SECRET).get().then().statusCode(200);
    // refused by Phase Two's check, answered as WorkOS on WorkOS's URL
    refusedAsWorkOS(workosScim(d, "se_" + "y".repeat(25)).get());
  }

  /** WorkOS's 401 on its SCIM URL (`workos-okta-scim-files.json`, D-114). */
  private static void refusedAsWorkOS(io.restassured.response.Response r) {
    Map<String, Object> body = read(r, 401);
    assertThat(
        body,
        is(
            Map.of(
                "schemas",
                java.util.List.of("urn:ietf:params:scim:api:messages:2.0:Error"),
                "detail",
                "Unauthorized",
                "status",
                "401")));
  }

  /** A directory made in TwerkOS for a new organization. */
  private Dir directory(Env env) {
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Auth " + tag(), null).getString("id");
    Map<String, Object> d =
        read(dashboard(admin, env.realm(), "organizations/" + orgId + "/directory").post(), 201);
    String url = (String) d.get("phasetwo_scim_url");
    return new Dir(
        env,
        orgId,
        url.substring(url.lastIndexOf('/') + 1),
        (String) d.get("id"),
        (String) d.get("external_key"));
  }

  /** A new token's value. */
  private String token(Dir d) {
    return (String)
        read(
                dashboard(
                        getAdminAccessToken(), d.env().realm(), "directories/" + d.id() + "/tokens")
                    .post(),
                201)
            .get("value");
  }

  @SuppressWarnings("unchecked")
  private String onlyTokenId(Dir d) {
    Map<String, Object> l =
        read(
            dashboard(getAdminAccessToken(), d.env().realm(), "directories/" + d.id() + "/tokens")
                .get(),
            200);
    var data = (java.util.List<Map<String, Object>>) l.get("data");
    assertThat(data.size(), is(1));
    return (String) data.get(0).get("id");
  }

  private RequestSpecification workosScim(Dir d, String bearer) {
    return workos(d.env().host(), null, "scim/v2.0/" + d.key() + "/Users")
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + bearer);
  }

  private RequestSpecification phasetwoScim(Dir d, String bearer) {
    return given()
        .baseUri(getAuthUrl())
        .basePath(
            "realms/" + d.env().realm() + "/scim/v2/organizations/" + d.internalId() + "/Users")
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + bearer);
  }

  private RequestSpecification phasetwoConfig(Dir d) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + d.env().realm() + "/orgs/" + d.internalId() + "/scim")
        .contentType("application/json")
        .auth()
        .oauth2(getAdminAccessToken());
  }

  private static Map<String, Object> read(io.restassured.response.Response r, int status) {
    assertThat(r.asString(), r.statusCode(), is(status));
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }
}
