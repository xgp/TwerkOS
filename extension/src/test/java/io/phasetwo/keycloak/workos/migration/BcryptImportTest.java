package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import com.fasterxml.jackson.databind.JsonNode;
import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

/**
 * Migration Phase 0.1 and 0.2: a WorkOS bcrypt hash ({@code $2b$10$}), imported as a Keycloak
 * password credential with algorithm {@code bcrypt} (keycloak-bcrypt), signs in on a realm that
 * keeps Keycloak's default algorithm, and is rehashed to that default afterwards.
 */
class BcryptImportTest extends AbstractTestBase {
  // generated for this test (htpasswd -B -C 10, the $2y$ prefix written as $2b$: same algorithm)
  static final String PASSWORD = "Imported-Passw0rd!";
  static final String HASH = "$2b$10$sIewuOVzf8J/cDlVLSwluOUS/DRNXUSJNespveUtil/WjfC1x5CTS";
  static final String LONG_PASSWORD = "L".repeat(79) + "x"; // 80 bytes
  static final String LONG_HASH = "$2b$10$0.heJt2qbf7mbbfhX865auMQQ.MZsHRiEUl4fMl4uNIsdLviLc3Ei";

  String application(Env env) {
    String clientId = "client_BCRYPT" + env.realm().substring(2).toUpperCase();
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

  String importUser(Env env, String email, String hash) {
    CredentialRepresentation c = new CredentialRepresentation();
    c.setType(CredentialRepresentation.PASSWORD);
    c.setSecretData("{\"value\":\"" + hash + "\"}");
    c.setCredentialData("{\"hashIterations\":10,\"algorithm\":\"bcrypt\"}");
    UserRepresentation u = new UserRepresentation();
    u.setUsername(email);
    u.setEmail(email);
    u.setEmailVerified(true);
    u.setEnabled(true);
    u.setCredentials(List.of(c));
    try (var r = keycloak.realms().realm(env.realm()).users().create(u)) {
      assertThat(r.getStatus(), is(201));
      String p = r.getLocation().getPath();
      return p.substring(p.lastIndexOf('/') + 1);
    }
  }

  Response signIn(Env env, String clientId, String email, String password) {
    return workos(env, "user_management/authenticate")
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
                password))
        .post();
  }

  JsonNode passwordCredentialData(Env env, String userId) throws Exception {
    UserResource u = keycloak.realms().realm(env.realm()).users().get(userId);
    CredentialRepresentation c =
        u.credentials().stream().filter(x -> "password".equals(x.getType())).findFirst().get();
    return objectMapper.readTree(c.getCredentialData());
  }

  @Test
  void importedBcryptHashSignsInAndIsRehashedToTheDefault() throws Exception {
    Env env = createEnvironment();
    String clientId = application(env);
    String id = importUser(env, "bcrypt@example.net", HASH);
    assertThat(passwordCredentialData(env, id).get("algorithm").asText(), is("bcrypt"));

    signIn(env, clientId, "bcrypt@example.net", "wrong-password").then().statusCode(400);
    // the realm keeps Keycloak's default algorithm; bcrypt is chosen by the credential's own
    signIn(env, clientId, "bcrypt@example.net", PASSWORD).then().statusCode(200);

    // the rehash runs after the sign-in commits, in its own transaction
    String algorithm =
        await(
            "rehash",
            Duration.ofSeconds(20),
            () -> {
              try {
                String a = passwordCredentialData(env, id).get("algorithm").asText();
                return "bcrypt".equals(a) ? null : a;
              } catch (Exception e) {
                return null;
              }
            });
    assertThat(algorithm, not("bcrypt"));
    System.out.println("[phase0.1] rehashed to " + algorithm);
    // and the password still works, now against the default algorithm
    signIn(env, clientId, "bcrypt@example.net", PASSWORD).then().statusCode(200);
    signIn(env, clientId, "bcrypt@example.net", "wrong-password").then().statusCode(400);
  }

  @Test
  void passwordsOverSeventyTwoBytes() throws Exception {
    Env env = createEnvironment();
    String clientId = application(env);
    // separate users: a successful sign-in rehashes the credential to the realm's algorithm
    importUser(env, "long-a@example.net", LONG_HASH);
    importUser(env, "long-b@example.net", LONG_HASH);
    int full = signIn(env, clientId, "long-a@example.net", LONG_PASSWORD).statusCode();
    int first72 =
        signIn(env, clientId, "long-b@example.net", LONG_PASSWORD.substring(0, 72)).statusCode();
    System.out.println("[phase0.2] 80-byte password: " + full + ", its first 72 bytes: " + first72);
    // the maxLength(72) policy is checked when a password is set, never at sign-in
    assertThat(full, is(200));
    // bcrypt reads 72 bytes: the hash of an 80-byte password also matches its first 72
    assertThat(first72, is(200));
  }
}
