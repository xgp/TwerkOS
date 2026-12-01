package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import io.restassured.path.json.JsonPath;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Admin UI step 7: applications (redirect rules of UI-D10, per-application sessions read by the
 * extension's token issuer, the inactivity timeout) and API keys (expiry, revocation, last use).
 */
class DashboardApplicationsTest extends AbstractDashboardTest {

  private static Map<String, Object> uri(String u, boolean def) {
    return Map.of("uri", u, "default", def);
  }

  private io.restassured.response.Response redirects(
      Env env, String clientId, List<Map<String, Object>> uris) {
    return dashboard(getAdminAccessToken(), env.realm(), "applications/" + clientId + "/redirects")
        .body(Map.of("redirect_uris", uris))
        .put();
  }

  private Map<String, Object> claims(String jwt) throws Exception {
    String payload = new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    return objectMapper.readValue(payload, Map.class);
  }

  @Test
  void redirectRulesInStagingAndProduction() {
    Env env = environment();
    String clientId = application(env);
    // staging: http on localhost, and wildcards
    redirects(env, clientId, List.of(uri("http://localhost:3000/callback", true)))
        .then()
        .statusCode(200)
        .body("redirect_uris[0].default", is(true));
    redirects(env, clientId, List.of(uri("https://*.example.com/callback", true)))
        .then()
        .statusCode(422)
        .body("errors[0].field", is("redirect_uris.0"));
    redirects(
            env,
            clientId,
            List.of(
                uri("http://localhost:3000/callback", true),
                uri("https://*.example.com/callback", false)))
        .then()
        .statusCode(200);
    // the wildcard applies at sign-in: an authorize request to a matching URI is accepted
    workos(env, "user_management/authorize")
        .redirects()
        .follow(false)
        .queryParam("client_id", clientId)
        .queryParam("redirect_uri", "https://preview-1.example.com/callback")
        .queryParam("response_type", "code")
        .queryParam("provider", "authkit")
        .get()
        .then()
        .statusCode(302);
    workos(env, "user_management/authorize")
        .redirects()
        .follow(false)
        .queryParam("client_id", clientId)
        .queryParam("redirect_uri", "https://a.b.example.com/callback")
        .queryParam("response_type", "code")
        .queryParam("provider", "authkit")
        .get()
        .then()
        .statusCode(400);
    // production: https only (loopback excepted), and no wildcards
    withType(env, "production");
    redirects(env, clientId, List.of(uri("http://localhost:3000/callback", true)))
        .then()
        .statusCode(422)
        .body("errors[0].message", startsWith("Production environments accept only https"));
    redirects(env, clientId, List.of(uri("http://127.0.0.1:3000/callback", true)))
        .then()
        .statusCode(200);
    redirects(
            env,
            clientId,
            List.of(
                uri("https://app.example.com/cb", true), uri("https://*.example.com/cb", false)))
        .then()
        .statusCode(422)
        .body("errors[0].message", startsWith("Wildcards are disabled"));
    // the wildcard saved in staging no longer matches in production
    workos(env, "user_management/authorize")
        .redirects()
        .follow(false)
        .queryParam("client_id", clientId)
        .queryParam("redirect_uri", "https://preview-1.example.com/callback")
        .queryParam("response_type", "code")
        .queryParam("provider", "authkit")
        .get()
        .then()
        .statusCode(400);
  }

  @Test
  void applicationsCrudAndTheDefaultIsProtected() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String first = application(env);
    JsonPath created =
        dashboard(admin, env.realm(), "applications")
            .body(Map.of("name", "Second app"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String second = created.getString("client_id");
    assertThat(second, startsWith("client_"));
    assertThat(created.getBoolean("default"), is(false));
    dashboard(admin, env.realm(), "applications/" + second)
        .body(Map.of("name", "Renamed"))
        .put()
        .then()
        .statusCode(200)
        .body("name", is("Renamed"));
    dashboard(admin, env.realm(), "applications/" + first)
        .body(Map.of("confirm", "DELETE APPLICATION"))
        .delete()
        .then()
        .statusCode(400)
        .body("code", is("default_application"));
    dashboard(admin, env.realm(), "applications/" + second)
        .body(Map.of("confirm", "DELETE APPLICATION"))
        .delete()
        .then()
        .statusCode(204);
    dashboard(admin, env.realm(), "applications/" + second).get().then().statusCode(404);
    // a Support team member reads applications but cannot write
    String support = support(env.realm());
    dashboard(support, env.realm(), "applications").get().then().statusCode(200);
    dashboard(support, env.realm(), "applications")
        .body(Map.of("name", "x"))
        .post()
        .then()
        .statusCode(403);
    dashboard(admin, env.realm(), "overview")
        .get()
        .then()
        .statusCode(200)
        .body("default_client_id", is(first));
  }

  @Test
  void perApplicationSessionsReachTheIssuer() throws Exception {
    Env env = environment();
    String clientId = application(env);
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "applications/" + clientId + "/sessions")
        .body(Map.of("max_session_seconds", 60, "access_token_seconds", 120))
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("access_token_seconds"));
    dashboard(admin, env.realm(), "applications/" + clientId + "/sessions")
        .body(Map.of("max_session_seconds", 600, "access_token_seconds", 0))
        .put()
        .then()
        .statusCode(422);
    dashboard(admin, env.realm(), "applications/" + clientId + "/sessions")
        .body(
            Map.of(
                "max_session_seconds", 600,
                "access_token_seconds", 120,
                "idle_timeout_seconds", 2,
                "cors_origins", List.of("http://localhost:3000")))
        .put()
        .then()
        .statusCode(200)
        .body("sessions.access_token_seconds", is(120))
        .body("cors_origins[0]", is("http://localhost:3000"));
    String email = "life-" + tag() + "@example.com";
    String userId = apiUser(env, email);
    JsonPath signedIn =
        passwordSignIn(env, clientId, email).then().statusCode(200).extract().jsonPath();
    Map<String, Object> c = claims(signedIn.getString("access_token"));
    assertThat(((Number) c.get("exp")).longValue() - ((Number) c.get("iat")).longValue(), is(120L));
    // the session ends with the application's maximum
    String expires =
        dashboard(admin, env.realm(), "users/" + userId + "/sessions")
            .get()
            .then()
            .extract()
            .path("data[0].expires_at");
    String createdAt =
        dashboard(admin, env.realm(), "users/" + userId + "/sessions")
            .get()
            .then()
            .extract()
            .path("data[0].created_at");
    long lifetime =
        java.time.Duration.between(
                java.time.Instant.parse(createdAt), java.time.Instant.parse(expires))
            .toSeconds();
    assertThat(lifetime, is(600L));
    // a refresh after the inactivity timeout fails: the timeout is time passing, so the test waits
    Thread.sleep(2_500);
    workos(env, "user_management/authenticate")
        .body(
            Map.of(
                "client_id",
                clientId,
                "client_secret",
                env.apiKey(),
                "grant_type",
                "refresh_token",
                "refresh_token",
                signedIn.getString("refresh_token")))
        .post()
        .then()
        .statusCode(400)
        .body("error", is("invalid_grant"));
  }

  @Test
  void apiKeysExpireAndAreRevokedImmediately() {
    Env env = environment();
    String clientId = application(env);
    String admin = getAdminAccessToken();
    JsonPath created =
        dashboard(admin, env.realm(), "api-keys")
            .body(Map.of("name", "ci", "expires_in", "1h", "client_id", clientId))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String value = created.getString("value");
    String id = created.getString("key.id");
    assertThat(
        created.getString("key.masked"), is("sk_test_…" + value.substring(value.length() - 4)));
    assertThat(created.getString("key.expires_at"), not(nullValue()));
    assertThat(created.getString("key.created_by.name"), not(nullValue()));
    workos(env.host(), value, "organizations").get().then().statusCode(200);
    JsonPath listed =
        dashboard(admin, env.realm(), "applications/" + clientId + "/api-keys")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(listed.getString("data[0].id"), is(id));
    assertThat(listed.getString("data[0].last_used_at"), not(nullValue()));
    assertThat(listed.getString("data[0].value"), nullValue());
    assertThat(
        dashboard(admin, env.realm(), "api-keys")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("data.id"),
        org.hamcrest.Matchers.hasItem(id));
    // Immediately revokes it
    dashboard(admin, env.realm(), "api-keys/" + id + "/expiration")
        .body(Map.of("expires_in", "immediately"))
        .put()
        .then()
        .statusCode(200)
        .body("status", is("expired"));
    workos(env.host(), value, "organizations").get().then().statusCode(401);
    // the value never reaches the admin events
    assertThat(getAdminEvents(env.realm()).then().extract().asString().contains(value), is(false));
    dashboard(supportViewer(env.realm()), env.realm(), "api-keys").get().then().statusCode(403);
  }
}
