package io.phasetwo.keycloak.workos.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;

import dasniko.testcontainers.keycloak.KeycloakContainer;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The admin UI's files at /realms/master/twerkos/, from the packaged theme. */
class DashboardResourceProviderTest {
  static final String IMAGE =
      "quay.io/phasetwo/keycloak-crdb:" + System.getProperty("keycloak-version", "26.8.2");
  static final KeycloakContainer kc =
      new KeycloakContainer(IMAGE).withProviderClassesFrom("target/classes");
  static final String BASE = "realms/master/twerkos/";

  @BeforeAll
  static void start() {
    kc.start();
  }

  @AfterAll
  static void stop() {
    kc.stop();
  }

  static String url() {
    String u = kc.getAuthServerUrl();
    return u.endsWith("/") ? u : u + "/";
  }

  static String adminToken() {
    return given()
        .baseUri(url())
        .basePath("realms/master/protocol/openid-connect/token")
        .formParam("grant_type", "password")
        .formParam("client_id", "admin-cli")
        .formParam("username", kc.getAdminUsername())
        .formParam("password", kc.getAdminPassword())
        .post()
        .then()
        .statusCode(200)
        .extract()
        .path("access_token");
  }

  @Test
  void servesTheShellRoutesAndAssetsWithItsOwnHeaders() {
    Response shell = given().baseUri(url()).get(BASE);
    shell.then().statusCode(200).contentType(containsString("text/html"));
    assertThat(shell.getHeader("Content-Security-Policy"), equalTo(DashboardResourceProvider.CSP));
    assertThat(shell.getHeader("X-Content-Type-Options"), is("nosniff"));
    assertThat(shell.getHeader("Referrer-Policy"), is("no-referrer"));
    assertThat(shell.getHeader("X-Frame-Options"), is("DENY"));
    assertThat(shell.getHeader("Strict-Transport-Security"), notNullValue());
    assertThat(shell.getHeader("X-Robots-Tag"), is("none"));
    assertThat(shell.getHeader("Cache-Control"), is("no-store"));

    // a client-side route gets the same shell
    given()
        .baseUri(url())
        .get(BASE + "environment_01X/organizations/org_123")
        .then()
        .statusCode(200)
        .body(containsString("<div id=\"root\">"));

    // an asset named in the shell
    Matcher m =
        Pattern.compile("src=\"/realms/master/twerkos/(assets/[^\"]+\\.js)\"")
            .matcher(shell.asString());
    assertThat("the shell names its entry script", m.find(), is(true));
    Response js = given().baseUri(url()).get(BASE + m.group(1));
    js.then().statusCode(200).contentType(containsString("text/javascript"));
    assertThat(js.getHeader("Cache-Control"), containsString("immutable"));

    given().baseUri(url()).get(BASE + "assets/missing.js").then().statusCode(404);
    given()
        .baseUri(url())
        .urlEncodingEnabled(false)
        .get(BASE + "assets/..%2f..%2ftheme.properties")
        .then()
        .statusCode(404);
  }

  @Test
  void envJsonDescribesTheSignIn() {
    given()
        .baseUri(url())
        .get(BASE + "env.json")
        .then()
        .statusCode(200)
        .body("realm", is("master"))
        .body("clientId", is("twerkos"))
        .body("teamName", notNullValue())
        .body("authServerUrl", containsString("://"));
  }

  @Test
  void provisionsAPublicPkceClient() {
    List<Map<String, Object>> clients =
        given()
            .baseUri(url())
            .auth()
            .oauth2(adminToken())
            .get("admin/realms/master/clients?clientId=twerkos")
            .then()
            .statusCode(200)
            .extract()
            .path("$");
    assertThat(clients.size(), is(1));
    Map<String, Object> c = clients.get(0);
    assertThat(c.get("publicClient"), is(true));
    assertThat(c.get("directAccessGrantsEnabled"), is(false));
    assertThat(c.get("redirectUris"), is(List.of("/realms/master/twerkos/*")));
    @SuppressWarnings("unchecked")
    Map<String, String> attrs = (Map<String, String>) c.get("attributes");
    assertThat(attrs.get("pkce.code.challenge.method"), is("S256"));
    @SuppressWarnings("unchecked")
    List<String> scopes = (List<String>) c.get("defaultClientScopes");
    assertThat("default scopes come with the client", scopes.contains("profile"), is(true));
    assertThat(
        "the admin API's audience comes with the client",
        scopes.contains("kc-admin-api"),
        is(true));
  }

  @Test
  void notServedOutsideTheAdminRealmOrOnAnEnvironmentHost() {
    String token = adminToken();
    String realm = "t-" + Long.toHexString(System.nanoTime());
    given()
        .baseUri(url())
        .auth()
        .oauth2(token)
        .contentType("application/json")
        .body(
            Map.of(
                "realm",
                realm,
                "enabled",
                true,
                "attributes",
                Map.of(DashboardResourceProvider.HOSTNAME_ATTRIBUTE, "env.test")))
        .post("admin/realms")
        .then()
        .statusCode(201);
    try {
      given().baseUri(url()).get("realms/" + realm + "/twerkos/").then().statusCode(404);
      // the admin realm's UI asked for on an environment's hostname
      given().baseUri(url()).header("Host", "env.test:8080").get(BASE).then().statusCode(404);
      given()
          .baseUri(url())
          .header("Host", "env.test:8080")
          .get(BASE + "env.json")
          .then()
          .statusCode(404);
    } finally {
      given()
          .baseUri(url())
          .auth()
          .oauth2(token)
          .delete("admin/realms/" + realm)
          .then()
          .statusCode(204);
    }
  }
}
