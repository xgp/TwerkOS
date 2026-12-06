package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import io.phasetwo.keycloak.workos.support.WorkOSStub;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Migration Phases 2 and 4: imported hashes, and the WorkOS password fallback. */
class FallbackTest extends AbstractMigrationTest {
  static final String WORKOS_PASSWORD = "Workos-Passw0rd!";
  // keycloak-bcrypt, D-69 (the same hash as BcryptImportTest)
  static final String BCRYPT_PASSWORD = "Imported-Passw0rd!";
  static final String BCRYPT = "$2b$10$sIewuOVzf8J/cDlVLSwluOUS/DRNXUSJNespveUtil/WjfC1x5CTS";

  String application(Env env) {
    String clientId = "client_FB" + env.realm().substring(2).toUpperCase() + "XXXXXXXXXXXXXXXX";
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

  Response signIn(Env env, String clientId, String email, String password) {
    return workos(env, "user_management/authenticate")
        .body(
            Map.of(
                "client_id", clientId,
                "client_secret", env.apiKey(),
                "grant_type", "password",
                "email", email,
                "password", password))
        .post();
  }

  long workosChecks(WorkOSStub.Env src) {
    return src.requests.stream()
        .filter(r -> r.equals("POST /user_management/authenticate"))
        .count();
  }

  @Test
  void importedHashesAndTheWorkOSFallback() {
    WorkOSStub.Env src = source();
    src.addUser("hashed@fb.example", null, null, true);
    src.addUser("mfa@fb.example", null, null, true);
    src.addUser("late@fb.example", null, null, true);
    src.passwords.put("mfa@fb.example", WORKOS_PASSWORD);
    src.outcomes.put("mfa@fb.example", "mfa_challenge");
    src.passwords.put("late@fb.example", WORKOS_PASSWORD);
    src.passwords.put("hashed@fb.example", "changed-on-workos-after-the-export");

    Env env = createEnvironment();
    String clientId = application(env);
    connect(env, src, false);
    // the password CSV before the import: staged, applied when the user arrives
    String csv =
        "email,password_hash,first_name,last_name\n"
            + "hashed@fb.example,"
            + BCRYPT
            + ",,\n"
            + "nobody@fb.example,$scrypt$whatever,,\n";
    admin(env.realm(), "migration", "passwords")
        .contentType("text/csv")
        .body(csv)
        .post()
        .then()
        .statusCode(200)
        .body("rows", is(2))
        .body("staged", is(2))
        .body("unsupported_format", is(1));
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(60));

    // the imported bcrypt hash signs in here, without asking WorkOS
    long before = workosChecks(src);
    signIn(env, clientId, "hashed@fb.example", BCRYPT_PASSWORD).then().statusCode(200);
    assertThat(workosChecks(src), is(before));

    // no hash: the WorkOS password is checked once (mfa_challenge means it was right), then local
    signIn(env, clientId, "mfa@fb.example", WORKOS_PASSWORD).then().statusCode(200);
    assertThat(workosChecks(src), is(before + 1));
    signIn(env, clientId, "mfa@fb.example", WORKOS_PASSWORD).then().statusCode(200);
    assertThat(workosChecks(src), is(before + 1));

    // a wrong password fails, after WorkOS says so
    signIn(env, clientId, "late@fb.example", "wrong-password")
        .then()
        .statusCode(400)
        .body("code", is("invalid_credentials"));

    // a password changed on WorkOS after the export: the stale hash fails locally, WorkOS accepts
    // it
    signIn(env, clientId, "hashed@fb.example", "changed-on-workos-after-the-export")
        .then()
        .statusCode(200);

    // after the fallback's end (cutover with 0 days), the WorkOS password no longer works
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
    before = workosChecks(src);
    signIn(env, clientId, "late@fb.example", WORKOS_PASSWORD).then().statusCode(400);
    assertThat(workosChecks(src), is(before));
  }
}
