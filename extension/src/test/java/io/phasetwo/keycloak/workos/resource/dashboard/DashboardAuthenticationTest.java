package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;

/**
 * Admin UI step 6: the environment's flows (UI-D7), method toggles, the password policy, providers
 * and features through the dashboard API. What these settings do at sign-in is tested in the
 * browser (admin-ui e2e/authentication.spec.ts), which has the hosted pages.
 */
@SuppressWarnings("unchecked")
class DashboardAuthenticationTest extends AbstractDashboardTest {

  /**
   * The flow's executions in order, nested ones included, from a realm export: the test image lacks
   * the Phase Two authenticators the flow names, and Keycloak's executions listing refuses a flow
   * with unknown providers.
   */
  private List<Map<String, Object>> executionList(Env env, String flow) {
    List<Map<String, Object>> flows =
        io.restassured.RestAssured.given()
            .baseUri(getAuthUrl())
            .auth()
            .oauth2(getAdminAccessToken())
            .post("admin/realms/" + env.realm() + "/partial-export")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("authenticationFlows", Map.class)
            .stream()
            .map(m -> (Map<String, Object>) m)
            .toList();
    List<Map<String, Object>> out = new java.util.ArrayList<>();
    collect(flows, flow, 0, out);
    return out;
  }

  private Map<String, String> executions(Env env, String flow) {
    Map<String, String> out = new java.util.HashMap<>();
    for (Map<String, Object> e : executionList(env, flow))
      out.putIfAbsent(
          String.valueOf(e.get("providerId") != null ? e.get("providerId") : e.get("displayName")),
          String.valueOf(e.get("requirement")));
    return out;
  }

  private static void collect(
      List<Map<String, Object>> flows, String alias, int level, List<Map<String, Object>> out) {
    Map<String, Object> f =
        flows.stream().filter(x -> alias.equals(x.get("alias"))).findFirst().orElseThrow();
    List<Map<String, Object>> exs =
        new java.util.ArrayList<>((List<Map<String, Object>>) f.get("authenticationExecutions"));
    exs.sort(java.util.Comparator.comparingInt(e -> ((Number) e.get("priority")).intValue()));
    for (Map<String, Object> e : exs) {
      Map<String, Object> row = new java.util.HashMap<>();
      row.put("level", level);
      row.put("requirement", e.get("requirement"));
      if (e.get("flowAlias") != null) {
        row.put("displayName", e.get("flowAlias"));
        out.add(row);
        collect(flows, (String) e.get("flowAlias"), level + 1, out);
      } else {
        row.put("providerId", e.get("authenticator"));
        out.add(row);
      }
    }
  }

  @Test
  void bindingCreatesTheFlowsAndRepairIsIdempotent() {
    Env env = environment();
    RealmResource realm = keycloak.realms().realm(env.realm());
    assertThat(realm.toRepresentation().getBrowserFlow(), is("workos browser"));
    assertThat(realm.toRepresentation().getRegistrationFlow(), is("workos registration"));
    assertThat(realm.toRepresentation().isRegistrationAllowed(), is(true));
    Map<String, String> browser = executions(env, "workos browser");
    assertThat(
        browser.keySet(),
        hasItems(
            "ext-auth-home-idp-discovery",
            "ext-workos-policy-gate",
            "auth-password-form",
            "webauthn-authenticator-passwordless",
            "ext-email-otp",
            "auth-otp-form",
            "ext-workos-policy-check"));
    List<String> order =
        executionList(env, "workos browser forms").stream()
            .filter(e -> ((Number) e.get("level")).intValue() == 0)
            .map(
                e ->
                    String.valueOf(
                        e.get("providerId") != null ? e.get("providerId") : e.get("displayName")))
            .toList();
    assertThat(order.get(0), is("ext-auth-home-idp-discovery"));
    assertThat(order.get(1), is("ext-workos-policy-gate"));
    assertThat(order.get(order.size() - 1), is("ext-workos-policy-check"));
    assertThat(
        executions(env, "workos registration").keySet(),
        hasItems("ext-workos-signup-gate", "ext-workos-signup-gate-form"));
    int before = executionList(env, "workos browser").size();
    dashboard(getAdminAccessToken(), env.realm(), "settings/flow/repair")
        .post()
        .then()
        .statusCode(200);
    assertThat(executionList(env, "workos browser").size(), is(before));
  }

  @Test
  void methodTogglesKeepAtLeastOne() {
    Env env = environment();
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "settings/magic-auth")
        .body(Map.of("enabled", false))
        .put()
        .then()
        .statusCode(200)
        .body("magic_auth.enabled", is(false));
    assertThat(executions(env, "workos browser").get("ext-email-otp"), is("DISABLED"));
    dashboard(admin, env.realm(), "settings/passkeys")
        .body(Map.of("enabled", false, "progressive_enrollment", true))
        .put()
        .then()
        .statusCode(200)
        .body("passkeys.progressive_enrollment", is(true));
    // the last one cannot go
    dashboard(admin, env.realm(), "settings/password")
        .body(Map.of("enabled", false, "preset", "strong"))
        .put()
        .then()
        .statusCode(422)
        .body("code", is("at_least_one_method"));
    assertThat(executions(env, "workos browser").get("auth-password-form"), is("ALTERNATIVE"));
    dashboard(admin, env.realm(), "settings/magic-auth")
        .body(Map.of("enabled", true))
        .put()
        .then()
        .statusCode(200);
    // password off also takes the password out of registration
    dashboard(admin, env.realm(), "settings/password")
        .body(Map.of("enabled", false, "preset", "strong"))
        .put()
        .then()
        .statusCode(200)
        .body("password.enabled", is(false));
    assertThat(
        executions(env, "workos registration").get("registration-password-action"), is("DISABLED"));
    assertThat(
        keycloak.realms().realm(env.realm()).toRepresentation().getWebAuthnPolicyPasswordlessRpId(),
        is(env.host()));
  }

  @Test
  void passwordPolicyIsKeycloaksPolicyString() {
    Env env = environment();
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "settings/password")
        .body(Map.of("enabled", true, "preset", "strong"))
        .put()
        .then()
        .statusCode(200)
        .body("password.preset", is("strong"))
        .body("password.reject_breached", is(true));
    String policy = keycloak.realms().realm(env.realm()).toRepresentation().getPasswordPolicy();
    assertThat(policy, containsString("length(10)"));
    assertThat(policy, containsString("workos-zxcvbn(3)"));
    assertThat(policy, containsString("workos-pwned"));
    Map<String, Object> custom =
        Map.ofEntries(
            Map.entry("enabled", true),
            Map.entry("preset", "custom"),
            Map.entry("min_length", 12),
            Map.entry("require_upper", true),
            Map.entry("require_lower", false),
            Map.entry("require_number", true),
            Map.entry("require_symbol", false),
            Map.entry("min_complexity", 2),
            Map.entry("reject_breached", false),
            Map.entry("history_enabled", true),
            Map.entry("history_size", 4));
    dashboard(admin, env.realm(), "settings/password")
        .body(custom)
        .put()
        .then()
        .statusCode(200)
        .body("password.preset", is("custom"))
        .body("password.min_length", is(12))
        .body("password.history_size", is(4));
    policy = keycloak.realms().realm(env.realm()).toRepresentation().getPasswordPolicy();
    assertThat(policy, containsString("upperCase(1)"));
    assertThat(policy, containsString("passwordHistory(4)"));
    assertThat(policy, not(containsString("workos-pwned")));
    // a weak password is refused by the zxcvbn policy at user creation
    application(env);
    workos(env, "user_management/users")
        .body(Map.of("email", "weak-" + tag() + "@example.com", "password", "Password1234"))
        .post()
        .then()
        .statusCode(400);
    Map<String, Object> bad = new java.util.HashMap<>(custom);
    bad.put("history_size", 11);
    dashboard(admin, env.realm(), "settings/password")
        .body(bad)
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("history_size"));
  }

  @Test
  void providersKeepSecretsWriteOnly() {
    Env env = environment();
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "providers")
        .get()
        .then()
        .statusCode(200)
        .body(
            "data.slug", hasItems("google", "microsoft", "github", "apple", "gitlab", "linkedin"));
    dashboard(admin, env.realm(), "providers/google")
        .body(Map.of("enabled", true, "client_id", "cid"))
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("client_secret"));
    dashboard(admin, env.realm(), "providers/google")
        .body(
            Map.of(
                "enabled",
                true,
                "client_id",
                "cid",
                "client_secret",
                "s3cret",
                "scopes",
                List.of("openid", "email")))
        .put()
        .then()
        .statusCode(200)
        .body("client_secret", is("********"))
        .body(
            "redirect_uri",
            is("http://" + env.host() + ":8080/realms/" + env.realm() + "/broker/google/endpoint"));
    dashboard(admin, env.realm(), "providers/google")
        .body(Map.of("enabled", false, "client_id", "cid2", "client_secret", "********"))
        .put()
        .then()
        .statusCode(200)
        .body("enabled", is(false));
    var idp =
        keycloak.realms().realm(env.realm()).identityProviders().get("google").toRepresentation();
    assertThat(idp.getConfig().get("clientSecret"), not(is("********")));
    assertThat(idp.getConfig().get("clientId"), is("cid2"));
    assertThat(idp.getConfig().get("syncMode"), is("FORCE"));
    // the secret never appears in the admin events
    String events = getAdminEvents(env.realm()).then().extract().asString();
    assertThat(events.contains("s3cret"), is(false));
    dashboard(supportViewer(env.realm()), env.realm(), "providers/google")
        .body(Map.of("enabled", true))
        .put()
        .then()
        .statusCode(403);
  }

  @Test
  void featuresSignupInvitationsMfaLocalization() {
    Env env = environment();
    application(env);
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "settings/features")
        .get()
        .then()
        .statusCode(200)
        .body("signup.enabled", is(true))
        .body("invitations.expiry_days", is(7))
        .body("mfa.mode", is("off"))
        .body("hosted_ui.enabled", is(true));
    dashboard(admin, env.realm(), "settings/signup")
        .body(Map.of("enabled", false))
        .put()
        .then()
        .statusCode(200)
        .body("signup.enabled", is(false));
    dashboard(admin, env.realm(), "settings/mfa")
        .body(Map.of("mode", "sometimes"))
        .put()
        .then()
        .statusCode(422);
    dashboard(admin, env.realm(), "settings/mfa")
        .body(Map.of("mode", "required"))
        .put()
        .then()
        .statusCode(200)
        .body("mfa.mode", is("required"));
    dashboard(admin, env.realm(), "settings/invitations")
        .body(Map.of("expiry_days", 31))
        .put()
        .then()
        .statusCode(422);
    dashboard(admin, env.realm(), "settings/invitations")
        .body(Map.of("expiry_days", 3))
        .put()
        .then()
        .statusCode(200);
    // the WorkOS API uses the environment's default expiry
    String expires =
        workos(env, "user_management/invitations")
            .body(Map.of("email", "exp-" + tag() + "@example.com"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("expires_at");
    long days =
        java.time.Duration.between(java.time.Instant.now(), java.time.Instant.parse(expires))
                .toHours()
            / 24;
    assertThat(days, is(2L)); // 3 days less a moment
    dashboard(admin, env.realm(), "settings/localization")
        .body(Map.of("enabled", true, "fallback_locale", "de"))
        .put()
        .then()
        .statusCode(200)
        .body("localization.fallback_locale", is("de"))
        .body("localization.locales", hasItem("fr"));
    assertThat(
        keycloak.realms().realm(env.realm()).toRepresentation().getDefaultLocale(), is("de"));
    dashboard(supportViewer(env.realm()), env.realm(), "settings/features")
        .get()
        .then()
        .statusCode(200);
    dashboard(supportViewer(env.realm()), env.realm(), "settings/signup")
        .body(Map.of("enabled", true))
        .put()
        .then()
        .statusCode(403);
  }
}
