package io.phasetwo.keycloak.workos.resource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CORS on {@code POST /user_management/authenticate} for browser SDKs (authkit-js in devMode), and
 * the operator API's {@code cors_origins} (D-136).
 */
class BrowserCorsTest extends AbstractTestBase {
  static final String APP = "http://localhost:29200";
  static final String OTHER = "http://evil.localhost:29200";

  private void awaitRouting(Env env) {
    await(
        "routing of " + env.host(),
        Duration.ofSeconds(20),
        () -> workos(env, "organizations").get().statusCode() == 200 ? Boolean.TRUE : null);
  }

  private String application(Env env, List<String> origins) {
    String clientId = "client_CORS" + env.realm().replace("-", "").toUpperCase();
    admin(env.realm(), "applications")
        .body(
            Map.of(
                "client_id",
                clientId,
                "name",
                "SPA",
                "redirect_uris",
                List.of(APP + "/"),
                "cors_origins",
                origins))
        .post()
        .then()
        .statusCode(201);
    return clientId;
  }

  private Response preflight(Env env, String origin) {
    return workos(env.host(), null, "user_management/authenticate")
        .header("Origin", origin)
        .header("Access-Control-Request-Method", "POST")
        .header("Access-Control-Request-Headers", "content-type")
        .options();
  }

  private Response authenticate(Env env, String origin, Map<String, Object> body) {
    return workos(env.host(), null, "user_management/authenticate")
        .header("Origin", origin)
        .body(body)
        .post();
  }

  private static void allowed(Response r, String origin) {
    assertThat(r.getHeader("Access-Control-Allow-Origin"), equalTo(origin));
    assertThat(r.getHeader("Access-Control-Allow-Credentials"), equalTo("true"));
    assertThat(r.getHeader("Vary"), containsString("Origin"));
  }

  private static void refused(Response r) {
    assertThat(r.getHeader("Access-Control-Allow-Origin"), nullValue());
    assertThat(r.getHeader("Access-Control-Allow-Credentials"), nullValue());
    assertThat(r.getHeader("Vary"), containsString("Origin"));
  }

  @Test
  void preflightAllowsAnOriginOfAnyApplication() {
    Env env = createEnvironment();
    awaitRouting(env);
    application(env, List.of(APP));

    Response ok = preflight(env, APP);
    assertThat(ok.statusCode(), is(200));
    allowed(ok, APP);
    assertThat(ok.getHeader("Access-Control-Allow-Methods"), containsString("POST"));
    assertThat(
        ok.getHeader("Access-Control-Allow-Headers").toLowerCase(), containsString("content-type"));
    assertThat(ok.getHeader("Access-Control-Max-Age"), org.hamcrest.Matchers.notNullValue());

    Response no = preflight(env, OTHER);
    assertThat(no.statusCode(), is(200));
    refused(no);
    assertThat(no.getHeader("Access-Control-Allow-Methods"), nullValue());
  }

  @Test
  void anotherEnvironmentsOriginIsRefused() {
    Env a = createEnvironment();
    Env b = createEnvironment();
    awaitRouting(a);
    awaitRouting(b);
    application(a, List.of(APP));
    refused(preflight(b, APP));
  }

  @Test
  void postSuccessCarriesTheHeaders() {
    Env env = createEnvironment();
    awaitRouting(env);
    String clientId = application(env, List.of(APP));
    String email = "cors@" + env.realm() + ".test";
    String password = "Correct-Horse-Battery-9";
    workos(env, "user_management/users")
        .body(Map.of("email", email, "password", password, "email_verified", true))
        .post()
        .then()
        .statusCode(201);

    Response r =
        authenticate(
            env,
            APP,
            Map.of(
                "client_id", clientId,
                "client_secret", env.apiKey(),
                "grant_type", "password",
                "email", email,
                "password", password));
    assertThat(r.asString(), r.statusCode(), is(200));
    allowed(r, APP);
    assertThat(r.path("user.email"), equalTo(email));
  }

  @Test
  void postErrorsCarryTheHeaders() {
    Env env = createEnvironment();
    awaitRouting(env);
    String clientId = application(env, List.of(APP));

    // a dead refresh token: authkit-js must read the 400 to end the session
    Response dead =
        authenticate(
            env,
            APP,
            Map.of(
                "client_id",
                clientId,
                "grant_type",
                "refresh_token",
                "refresh_token",
                "not-a-refresh-token"));
    assertThat(dead.statusCode(), is(400));
    allowed(dead, APP);

    // a client ID the environment does not have: checked against all its applications
    Response unknown =
        authenticate(
            env,
            APP,
            Map.of(
                "client_id", "client_NOPE", "grant_type", "refresh_token", "refresh_token", "x"));
    assertThat(unknown.statusCode(), is(400));
    assertThat(unknown.path("error"), equalTo("invalid_client"));
    allowed(unknown, APP);
  }

  @Test
  void postFromAnOriginTheApplicationDoesNotListGetsNoHeaders() {
    Env env = createEnvironment();
    awaitRouting(env);
    String clientId = application(env, List.of(APP));
    // a second application lists the other origin: the named one decides
    admin(env.realm(), "applications")
        .body(Map.of("client_id", "client_SECOND", "name", "Other", "cors_origins", List.of(OTHER)))
        .post()
        .then()
        .statusCode(201);
    allowed(preflight(env, OTHER), OTHER);

    Response r =
        authenticate(
            env,
            OTHER,
            Map.of("client_id", clientId, "grant_type", "refresh_token", "refresh_token", "x"));
    assertThat(r.statusCode(), is(400));
    refused(r);
  }

  @Test
  void operatorApiSetsKeepsAndClearsCorsOrigins() {
    Env env = createEnvironment();
    String clientId = "client_ROUNDTRIP";
    Response created =
        admin(env.realm(), "applications")
            .body(
                Map.of(
                    "client_id",
                    clientId,
                    "name",
                    "SPA",
                    "cors_origins",
                    List.of("http://localhost:5173/", "https://app.example.com")))
            .post();
    assertThat(created.statusCode(), is(201));
    assertThat(
        created.jsonPath().getList("cors_origins"),
        org.hamcrest.Matchers.containsInAnyOrder(
            "http://localhost:5173", "https://app.example.com"));

    // a re-apply without the field keeps them (it used to wipe them)
    Response again =
        admin(env.realm(), "applications")
            .body(Map.of("client_id", clientId, "name", "SPA renamed"))
            .post();
    assertThat(again.statusCode(), is(201));
    assertThat(
        keycloak
            .realms()
            .realm(env.realm())
            .clients()
            .findByClientId(clientId)
            .get(0)
            .getWebOrigins(),
        org.hamcrest.Matchers.containsInAnyOrder(
            "http://localhost:5173", "https://app.example.com"));

    // a path, a wildcard or another scheme is refused, and nothing changes
    for (String bad : List.of("https://app.example.com/path", "https://*.example.com", "x"))
      admin(env.realm(), "applications")
          .body(Map.of("client_id", clientId, "cors_origins", List.of(bad)))
          .post()
          .then()
          .statusCode(400);
    assertThat(
        keycloak
            .realms()
            .realm(env.realm())
            .clients()
            .findByClientId(clientId)
            .get(0)
            .getWebOrigins()
            .size(),
        is(2));

    // an empty list clears them
    Response cleared =
        admin(env.realm(), "applications")
            .body(Map.of("client_id", clientId, "cors_origins", List.of()))
            .post();
    assertThat(cleared.statusCode(), is(201));
    assertThat(cleared.jsonPath().getList("cors_origins"), empty());
  }
}
