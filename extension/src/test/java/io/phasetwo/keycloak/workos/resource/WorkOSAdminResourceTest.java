package io.phasetwo.keycloak.workos.resource;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

/** The operator API at /admin/realms/{realm}/workos. */
class WorkOSAdminResourceTest extends AbstractTestBase {

  @Test
  void bindReadAndRebindEnvironment() {
    String realm = createRealm();
    admin(realm, "environment").get().then().statusCode(404);

    admin(realm, "environment")
        .body(Map.of("hostname", "Bind.Test", "origin", "https://bind.test"))
        .put()
        .then()
        .statusCode(204);
    admin(realm, "environment")
        .get()
        .then()
        .statusCode(200)
        .body("realm", equalTo(realm))
        .body("hostname", equalTo("bind.test"))
        .body("origin", equalTo("https://bind.test"));

    // repeating the call is safe
    admin(realm, "environment")
        .body(Map.of("hostname", "bind.test", "origin", "https://bind.test"))
        .put()
        .then()
        .statusCode(204);
    assertThat(
        keycloak.realms().realm(realm).toRepresentation().getEventsListeners(),
        hasItem("ext-event-workos"));
  }

  @Test
  void environmentInputIsValidated() {
    String realm = createRealm();
    admin(realm, "environment")
        .body(Map.of("hostname", "", "origin", "https://x.test"))
        .put()
        .then()
        .statusCode(400);
    admin(realm, "environment")
        .body(Map.of("hostname", "x.test", "origin", "ftp://x.test"))
        .put()
        .then()
        .statusCode(400);
    admin(realm, "environment").get().then().statusCode(404);
  }

  @Test
  void hostnameBelongsToOneRealm() {
    Env first = createEnvironment();
    String second = createRealm();
    admin(second, "environment")
        .body(Map.of("hostname", first.host(), "origin", "http://" + first.host()))
        .put()
        .then()
        .statusCode(400)
        .body("errorMessage", containsString("bound to another realm"));
  }

  @Test
  void configRoundTripAndAdminEvent() {
    Env env = createEnvironment();
    admin(env.realm(), "config").get().then().statusCode(200).body("config.size()", is(0));

    admin(env.realm(), "config")
        .body(Map.of("config", Map.of("default-role", "guest", "multiple-roles", "false")))
        .put()
        .then()
        .statusCode(204);
    admin(env.realm(), "config")
        .get()
        .then()
        .statusCode(200)
        .body("config.default-role", equalTo("guest"))
        .body("config.multiple-roles", equalTo("false"));
    assertThat(
        keycloak.realms().realm(env.realm()).toRepresentation().getAttributes(),
        org.hamcrest.Matchers.hasEntry("_providerConfig.workos.default-role", "guest"));

    // a null value removes one key and leaves the others
    Map<String, String> patch = new HashMap<>();
    patch.put("default-role", null);
    admin(env.realm(), "config").body(Map.of("config", patch)).put().then().statusCode(204);
    Response got = admin(env.realm(), "config").get();
    assertThat(got.path("config.default-role"), is((Object) null));
    assertThat(got.path("config.multiple-roles"), equalTo("false"));

    // an unknown key is refused and nothing is written
    admin(env.realm(), "config")
        .body(Map.of("config", Map.of("no-such-setting", "x", "invitation-url", "http://a.test")))
        .put()
        .then()
        .statusCode(400);
    assertThat(admin(env.realm(), "config").get().path("config.invitation-url"), is((Object) null));

    List<String> types = getAdminEvents(env.realm()).jsonPath().getList("resourceType");
    assertThat(types, hasItem("WORKOS_CONFIG"));
    assertThat(types, hasItem("WORKOS_ENVIRONMENT"));

    admin(env.realm(), "config").delete().then().statusCode(204);
    admin(env.realm(), "config").get().then().statusCode(200).body("config.size()", is(0));
  }

  @Test
  void createApplicationAndApiKey() {
    Env env = createEnvironment();
    Response app =
        admin(env.realm(), "applications")
            .body(
                Map.of(
                    "client_id", "client_TEST",
                    "name", "Test app",
                    "redirect_uris", List.of("http://localhost:3000/callback")))
            .post();
    assertThat(app.statusCode(), is(201));
    assertThat(app.getHeader("Location"), containsString("/workos/applications/client_TEST"));
    assertThat(app.path("client_id"), equalTo("client_TEST"));
    assertThat(
        app.path("issuer"), equalTo("http://" + env.host() + ":8080/user_management/client_TEST"));
    assertThat(
        keycloak.realms().realm(env.realm()).clients().findByClientId("client_TEST").size(), is(1));

    Response key = admin(env.realm(), "api-keys").body(Map.of("name", "second")).post();
    assertThat(key.statusCode(), is(201));
    assertThat(key.path("value"), startsWith("sk_test_"));
    assertThat(key.getHeader("Location"), containsString(key.<String>path("id")));

    // the admin event names the key but never carries its value
    String events = getAdminEvents(env.realm()).asString();
    assertThat(events, containsString("WORKOS_API_KEY"));
    assertThat(events, not(containsString(key.<String>path("value"))));
    assertThat(events, not(containsString(env.apiKey())));
  }

  @Test
  void purgeReturnsCounts() {
    Env env = createEnvironment();
    admin(env.realm(), "purge")
        .post()
        .then()
        .statusCode(200)
        .body("WosAuthCodeEntity", notNullValue());
    admin(env.realm(), "reconcile").post().then().statusCode(204);
  }

  @Test
  void unknownOrganizationDomainIsNotFound() {
    Env env = createEnvironment();
    admin(env.realm(), "organizations", "no-such-org", "domains", "a.test", "verified")
        .put()
        .then()
        .statusCode(404);
  }

  @Test
  void requiresATokenAndTheRealmRole() {
    Env env = createEnvironment();
    // no token
    adminAs(null, env.realm(), "config").get().then().statusCode(401);
    adminAs(null, env.realm(), "api-keys").body(Map.of("name", "x")).post().then().statusCode(401);

    // a user of the realm without realm-management roles
    UserRepresentation user = new UserRepresentation();
    user.setUsername("plain");
    user.setEmail("plain@example.test");
    user.setFirstName("Plain");
    user.setLastName("User");
    user.setEmailVerified(true);
    user.setEnabled(true);
    CredentialRepresentation pw = new CredentialRepresentation();
    pw.setType(CredentialRepresentation.PASSWORD);
    pw.setValue("correct horse battery staple");
    pw.setTemporary(false);
    user.setCredentials(List.of(pw));
    assertThat(keycloak.realms().realm(env.realm()).users().create(user).getStatus(), is(201));
    String token =
        given()
            .baseUri(getAuthUrl())
            .basePath("realms/" + env.realm() + "/protocol/openid-connect/token")
            .header("Host", env.host() + ":8080")
            .formParam("grant_type", "password")
            .formParam("client_id", "admin-cli")
            .formParam("username", "plain")
            .formParam("password", "correct horse battery staple")
            .post()
            .then()
            .statusCode(200)
            .extract()
            .path("access_token");
    given()
        .baseUri(getAuthUrl())
        .basePath("admin/realms/" + env.realm() + "/workos/config")
        .header("Host", env.host() + ":8080")
        .auth()
        .oauth2(token)
        .get()
        .then()
        .statusCode(403);
    given()
        .baseUri(getAuthUrl())
        .basePath("admin/realms/" + env.realm() + "/workos/api-keys")
        .header("Host", env.host() + ":8080")
        .contentType("application/json")
        .auth()
        .oauth2(token)
        .body(Map.of("name", "x"))
        .post()
        .then()
        .statusCode(403);
  }

  @Test
  void anotherRealmsSettingsAreNotVisible() {
    Env a = createEnvironment();
    Env b = createEnvironment();
    admin(a.realm(), "config")
        .body(Map.of("config", Map.of("default-role", "only-a")))
        .put()
        .then()
        .statusCode(204);
    assertThat(admin(b.realm(), "config").get().path("config.default-role"), is((Object) null));
    admin("no-such-realm", "config").get().then().statusCode(404);
  }
}
