package io.phasetwo.keycloak.workos.resource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The WorkOS API as an environment serves it: reached by hostname and root path, guarded by the
 * environment's API key. The acceptance suite in ../conformance exercises the API through the WorkOS
 * SDKs; these tests hold the guard rails.
 */
class WorkOSApiTest extends AbstractTestBase {

  /** The root-path filter learns of a new binding on a timer; wait until the environment answers. */
  private void awaitRouting(Env env) {
    await(
        "routing of " + env.host(),
        Duration.ofSeconds(20),
        () -> workos(env, "organizations").get().statusCode() == 200 ? Boolean.TRUE : null);
  }

  @Test
  void createGetListDeleteOrganization() {
    Env env = createEnvironment();
    awaitRouting(env);
    Response created = workos(env, "organizations").body(Map.of("name", "Acme")).post();
    assertThat(created.statusCode(), is(201));
    String id = created.path("id");
    assertThat(id, startsWith("org_"));
    assertThat(created.path("object"), equalTo("organization"));
    assertThat(created.path("name"), equalTo("Acme"));

    workos(env, "organizations/" + id).get().then().statusCode(200).body("id", equalTo(id));
    workos(env, "organizations")
        .queryParam("limit", 1)
        .get()
        .then()
        .statusCode(200)
        .body("object", equalTo("list"))
        .body("data", hasSize(1));

    assertThat(workos(env, "organizations/" + id).delete().statusCode() / 100, is(2));
    workos(env, "organizations/" + id).get().then().statusCode(404);
  }

  @Test
  void requiresTheEnvironmentsOwnApiKey() {
    Env a = createEnvironment();
    Env b = createEnvironment();
    awaitRouting(a);
    awaitRouting(b);
    // no key, a wrong key, and the key of another environment
    workos(a.host(), null, "organizations").get().then().statusCode(401);
    workos(a.host(), "sk_test_wrong", "organizations").get().then().statusCode(401);
    workos(a.host(), b.apiKey(), "organizations").get().then().statusCode(401);
    workos(a.host(), b.apiKey(), "organizations")
        .body(Map.of("name", "Nope"))
        .post()
        .then()
        .statusCode(401);
  }

  @Test
  void environmentsDoNotSeeEachOthersData() {
    Env a = createEnvironment();
    Env b = createEnvironment();
    awaitRouting(a);
    awaitRouting(b);
    String id =
        workos(a, "organizations")
            .body(Map.of("name", "Only in A"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    workos(b, "organizations/" + id).get().then().statusCode(404);
    workos(b, "organizations").get().then().statusCode(200).body("data", hasSize(0));
    assertThat(workos(b, "organizations/" + id).delete().statusCode(), is(404));
    workos(a, "organizations/" + id).get().then().statusCode(200);
  }

  @Test
  void anEnvironmentIsReachedOnlyOnItsOwnHost() {
    Env a = createEnvironment();
    Env b = createEnvironment();
    awaitRouting(a);
    awaitRouting(b);
    // realm A's resource by its realm path, on B's host, with A's key
    workos(b.host(), a.apiKey(), "realms/" + a.realm() + "/workos/organizations")
        .get()
        .then()
        .statusCode(404);
    // and on a host bound to nothing
    workos("unbound.test", a.apiKey(), "realms/" + a.realm() + "/workos/organizations")
        .get()
        .then()
        .statusCode(404);
  }

  @Test
  void unsupportedOperationsSaySo() {
    Env env = createEnvironment();
    awaitRouting(env);
    // Google Workspace's sync: never served (Directory Sync plan §6)
    workos(env, "directories/directory_01AAAAAAAAAAAAAAAAAAAAAAAA/sync")
        .post()
        .then()
        .statusCode(501)
        .body("code", equalTo("unsupported_operation"));
    // an area this server does not serve
    workos(env, "audit_logs/events")
        .get()
        .then()
        .statusCode(501)
        .body("code", equalTo("unsupported_operation"));
  }

  @Test
  void removingTheRealmRemovesItsRows() {
    Env env = createEnvironment();
    awaitRouting(env);
    workos(env, "organizations").body(Map.of("name", "Gone")).post().then().statusCode(201);
    keycloak.realms().realm(env.realm()).remove();
    // the binding goes with the realm: the host no longer answers as an environment
    await(
        "unbinding of " + env.host(),
        Duration.ofSeconds(20),
        () -> workos(env, "organizations").get().statusCode() == 404 ? Boolean.TRUE : null);
  }
}
