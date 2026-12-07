package io.phasetwo.keycloak.workos.migration;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.phasetwo.keycloak.workos.support.WorkOSStub;
import io.restassured.path.json.JsonPath;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Helpers for the migration tests: a WorkOS source (the stub), the operator migration API. */
abstract class AbstractMigrationTest extends AbstractTestBase {

  WorkOSStub.Env source() {
    return workosStub.environment();
  }

  /** Saves the stub environment as the migration's source. */
  void connect(Env env, WorkOSStub.Env src, boolean acceptKey) {
    Map<String, Object> b = new HashMap<>();
    b.put("key", src.key);
    b.put("client_id", src.clientId);
    b.put("accept_key", acceptKey);
    admin(env.realm(), "migration", "source").body(b).put().then().statusCode(200);
  }

  JsonPath status(Env env) {
    return admin(env.realm(), "migration").get().then().statusCode(200).extract().jsonPath();
  }

  void startImport(Env env) {
    admin(env.realm(), "migration", "import").body(Map.of()).post().then().statusCode(200);
  }

  /** Waits for the migration to reach a state; fails early when it fails. */
  JsonPath awaitState(Env env, String state, Duration within) {
    return await(
        "migration " + state,
        within,
        () -> {
          JsonPath s = status(env);
          String st = s.getString("state");
          if (!state.equals(st) && "failed".equals(st))
            throw new AssertionError("migration failed: " + s.getString("error"));
          return state.equals(st) ? s : null;
        });
  }

  Map<String, Object> step(JsonPath status, String name) {
    List<Map<String, Object>> steps = status.getList("steps");
    return steps.stream().filter(s -> name.equals(s.get("step"))).findFirst().orElseThrow();
  }

  List<Map<String, Object>> items(Env env, String status) {
    return admin(env.realm(), "migration", "items")
        .queryParam("status", status)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList("data");
  }
}
