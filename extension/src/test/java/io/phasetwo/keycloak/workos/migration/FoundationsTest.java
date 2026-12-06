package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;

import com.fasterxml.jackson.databind.JsonNode;
import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.phasetwo.keycloak.workos.core.ApiKeys;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Migration Phase 1: imported {@code sk_live_} keys, hostname aliases, the issuer host and the
 * legacy issuer mode.
 */
class FoundationsTest extends AbstractTestBase {
  static final String PASSWORD = "Foundations-Passw0rd!";

  String application(Env env) {
    String clientId = "client_F" + env.realm().substring(2).toUpperCase() + "XXXXXXXXXXXXXXXXX";
    admin(env.realm(), "applications")
        .body(
            Map.of(
                "client_id",
                clientId,
                "name",
                "App",
                "redirect_uris",
                List.of("http://localhost:3000/callback")))
        .post()
        .then()
        .statusCode(201);
    return clientId;
  }

  void user(Env env, String email) {
    workos(env, "user_management/users")
        .body(Map.of("email", email, "password", PASSWORD, "email_verified", true))
        .post()
        .then()
        .statusCode(201);
  }

  JsonNode accessTokenClaims(String host, Env env, String clientId, String email) throws Exception {
    String token =
        workos(host, env.apiKey(), "user_management/authenticate")
            .body(
                Map.of(
                    "client_id",
                    clientId,
                    "client_secret",
                    env.apiKey(),
                    "grant_type",
                    "password",
                    "email",
                    email,
                    "password",
                    PASSWORD))
            .post()
            .then()
            .statusCode(200)
            .extract()
            .path("access_token");
    return objectMapper.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
  }

  void awaitServed(String host, String key) {
    await(
        "host " + host,
        Duration.ofSeconds(10),
        () -> workos(host, key, "organizations").get().statusCode() == 200 ? true : null);
  }

  @Test
  void importedLiveKeyAuthenticatesAndMalformedOnesAreRefused() {
    Env env = createEnvironment();
    String live = "sk_live_" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q7R8";
    admin(env.realm(), "api-keys")
        .body(Map.of("name", "imported", "value", live))
        .post()
        .then()
        .statusCode(201);
    workos(env.host(), live, "organizations").get().then().statusCode(200);
    // importing again keeps the one key
    admin(env.realm(), "api-keys")
        .body(Map.of("name", "imported", "value", live))
        .post()
        .then()
        .statusCode(201);
    for (String bad :
        List.of("sk_live_short", "pk_live_" + "a".repeat(40), "sk_live_" + "a".repeat(31) + "!"))
      admin(env.realm(), "api-keys")
          .body(Map.of("name", "bad", "value", bad))
          .post()
          .then()
          .statusCode(400);
    // another environment cannot import the same key, and does not accept it
    Env other = createEnvironment();
    admin(other.realm(), "api-keys")
        .body(Map.of("name", "imported", "value", live))
        .post()
        .then()
        .statusCode(400);
    workos(other.host(), live, "organizations").get().then().statusCode(401);
  }

  @Test
  void templatePathStillRefusesLiveKeys() {
    // ApiKeys.create(name, value) is the environment template path (D-68): sk_test_ only
    try {
      new ApiKeys(null).create("x", "sk_live_" + "a".repeat(40));
      throw new AssertionError("accepted an sk_live_ key");
    } catch (IllegalArgumentException expected) {
      assertThat(expected.getMessage(), containsString("sk_test_"));
    }
  }

  @Test
  void aliasesServeTheApiAndCannotBeClaimedTwice() throws Exception {
    Env env = createEnvironment();
    String alias = "api." + env.realm() + ".example";
    String sso = "sso." + env.realm() + ".example";
    admin(env.realm(), "hostnames")
        .body(Map.of("aliases", List.of(alias, sso)))
        .put()
        .then()
        .statusCode(200);
    // the binding is reloaded after the commit: no wait needed
    workos(alias, env.apiKey(), "organizations").get().then().statusCode(200);
    workos(sso, env.apiKey(), "organizations").get().then().statusCode(200);
    workos(env, "organizations").get().then().statusCode(200);
    assertThat(
        admin(env.realm(), "hostnames").get().then().statusCode(200).extract().path("aliases"),
        is(List.of(alias, sso)));

    Env other = createEnvironment();
    // another environment's key does not work on the alias
    workos(alias, other.apiKey(), "organizations").get().then().statusCode(401);
    admin(other.realm(), "hostnames")
        .body(Map.of("aliases", List.of(alias)))
        .put()
        .then()
        .statusCode(400);
    // nor can another realm bind the alias as its primary hostname
    String third = createRealm();
    admin(third, "environment")
        .body(Map.of("hostname", alias, "origin", "http://" + alias + ":8080"))
        .put()
        .then()
        .statusCode(400);
    // an alias that is not a hostname
    admin(env.realm(), "hostnames")
        .body(Map.of("aliases", List.of("not a host")))
        .put()
        .then()
        .statusCode(400);

    // removing the aliases stops the API answering on them
    admin(env.realm(), "hostnames").body(Map.of("aliases", List.of())).put().then().statusCode(200);
    await(
        "alias removed",
        Duration.ofSeconds(10),
        () -> workos(alias, env.apiKey(), "organizations").get().statusCode() == 404 ? true : null);
  }

  @Test
  void tokensCarryTheIssuerHostWhicheverAliasServed() throws Exception {
    Env env = createEnvironment();
    String clientId = application(env);
    user(env, "issuer@example.net");
    String alias = "api." + env.realm() + ".example";
    admin(env.realm(), "hostnames")
        .body(Map.of("aliases", List.of(alias), "issuer_host", alias))
        .put()
        .then()
        .statusCode(200);
    String expected = "http://" + alias + "/user_management/" + clientId;
    assertThat(
        accessTokenClaims(env.host(), env, clientId, "issuer@example.net").get("iss").asText(),
        is(expected));
    assertThat(
        accessTokenClaims(alias, env, clientId, "issuer@example.net").get("iss").asText(),
        is(expected));
    // the issuer host must be one of the environment's hostnames
    admin(env.realm(), "hostnames")
        .body(Map.of("aliases", List.of(alias), "issuer_host", "elsewhere.example"))
        .put()
        .then()
        .statusCode(400);
  }

  @Test
  void legacyIssuerMode() throws Exception {
    Env env = createEnvironment();
    String clientId = application(env);
    user(env, "legacy@example.net");
    String discovery = "user_management/" + clientId + "/.well-known/openid-configuration";
    String clientIdIssuer = "http://" + env.host() + ":8080/user_management/" + clientId;
    assertThat(
        accessTokenClaims(env.host(), env, clientId, "legacy@example.net").get("iss").asText(),
        is(clientIdIssuer));
    workos(env.host(), null, discovery)
        .get()
        .then()
        .statusCode(200)
        .body("issuer", is(clientIdIssuer));

    admin(env.realm(), "config")
        .body(Map.of("config", Map.of("issuer-mode", "legacy")))
        .put()
        .then()
        .statusCode(204);
    assertThat(
        accessTokenClaims(env.host(), env, clientId, "legacy@example.net").get("iss").asText(),
        is("https://api.workos.com"));
    workos(env.host(), null, discovery)
        .get()
        .then()
        .statusCode(200)
        .body("issuer", is("https://api.workos.com"));
    admin(env.realm(), "config")
        .body(Map.of("config", Map.of("issuer-mode", "other")))
        .put()
        .then()
        .statusCode(400);
  }
}
