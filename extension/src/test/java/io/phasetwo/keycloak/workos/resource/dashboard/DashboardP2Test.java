package io.phasetwo.keycloak.workos.resource.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.support.SmtpStub;
import io.restassured.path.json.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.IdentityProviderRepresentation;
import org.testcontainers.Testcontainers;

/** Admin UI step 11 (P2): the items of the build plan's list, each with its own test. */
class DashboardP2Test extends AbstractDashboardTest {
  private static SmtpStub smtp;

  @BeforeAll
  static void start() throws Exception {
    smtp = new SmtpStub();
    Testcontainers.exposeHostPorts(smtp.port());
  }

  @AfterAll
  static void stop() throws Exception {
    if (smtp != null) smtp.close();
  }

  private static Map<String, Object> claimsOf(String jwt) {
    String json =
        new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
    return new JsonPath(json).getMap("");
  }

  // ------------------------------------------------------------------ JWT template

  @Test
  void theJwtTemplateAddsClaimsAndNeverOverwritesTheTokensOwn() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String clientId = application(env);
    String email = "jwt-" + tag() + "@example.com";
    String userId = apiUser(env, email);
    dashboard(admin, env.realm(), "settings/jwt-template")
        .body(Map.of("template", "{\"sub\": \"x\"}"))
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("template"));
    dashboard(admin, env.realm(), "settings/jwt-template")
        .body(Map.of("template", "{\"x\": \"{{ session.id }}\"}"))
        .put()
        .then()
        .statusCode(422);
    String template =
        "{\"email\": \"{{ user.email }}\", \"nick\": \"{{ user.first_name || 'Someone' }}\", \"app\": \"{{ application.client_id }}\"}";
    dashboard(admin, env.realm(), "settings/jwt-template")
        .body(Map.of("template", template))
        .put()
        .then()
        .statusCode(200);
    JsonPath preview =
        dashboard(admin, env.realm(), "settings/jwt-template/preview")
            .body(Map.of("template", template, "user_id", userId))
            .post()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(preview.getString("claims.email"), is(email));
    assertThat(preview.getString("claims.nick"), is("Someone"));

    String token =
        passwordSignIn(env, clientId, email).then().statusCode(200).extract().path("access_token");
    Map<String, Object> claims = claimsOf(token);
    assertThat(claims.get("email"), is(email));
    assertThat(claims.get("nick"), is("Someone"));
    assertThat(claims.get("app"), is(clientId));
    assertThat(claims.get("sub"), is(userId));
    // removed: no extra claims
    dashboard(admin, env.realm(), "settings/jwt-template")
        .body(Map.of("template", ""))
        .put()
        .then()
        .statusCode(200);
    token =
        passwordSignIn(env, clientId, email).then().statusCode(200).extract().path("access_token");
    assertThat(claimsOf(token).containsKey("nick"), is(false));
  }

  // ------------------------------------------------------------------ other OAuth providers

  @Test
  void slackAndTheOtherNewProvidersAreTemplatesThatRouteToTheProvider() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String clientId = application(env);
    JsonPath list =
        dashboard(admin, env.realm(), "providers")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    for (String slug : List.of("intuit", "salesforce", "slack", "vercel", "xero"))
      assertThat(list.getList("data.slug"), hasItem(slug));
    dashboard(admin, env.realm(), "providers/slack")
        .body(Map.of("enabled", true, "client_id", "slack-client", "client_secret", "s3cret"))
        .put()
        .then()
        .statusCode(200)
        .body("client_secret", is("********"));
    var idp =
        keycloak.realms().realm(env.realm()).identityProviders().get("slack").toRepresentation();
    assertThat(idp.getProviderId(), is("oidc"));
    assertThat(idp.getConfig().get("tokenUrl"), is("https://slack.com/api/openid.connect.token"));
    assertThat(idp.getConfig().get("workos.connection_type"), is("SlackOAuth"));

    // provider=SlackOAuth goes to Slack through Keycloak's broker
    String location =
        workos(env, "user_management/authorize")
            .queryParam("client_id", clientId)
            .queryParam("redirect_uri", "http://localhost:3000/callback")
            .queryParam("response_type", "code")
            .queryParam("provider", "SlackOAuth")
            .redirects()
            .follow(false)
            .get()
            .then()
            .statusCode(302)
            .extract()
            .header("Location");
    String host = env.host();
    // Keycloak's authentication session lives in cookies, as in a browser
    Map<String, String> cookies = new HashMap<>();
    for (int i = 0; i < 6 && !location.startsWith("https://slack.com/"); i++) {
      var r =
          given()
              .baseUri(getAuthUrl())
              .header("Host", host + ":8080")
              .cookies(cookies)
              .urlEncodingEnabled(false)
              .redirects()
              .follow(false)
              .get(location.replaceFirst("^https?://[^/]+", ""));
      cookies.putAll(r.getCookies());
      String next = r.header("Location");
      assertThat(
          "hop "
              + i
              + " to "
              + location
              + " answered "
              + r.statusCode()
              + " "
              + r.asString().substring(0, Math.min(300, r.asString().length())),
          next != null,
          is(true));
      location = next;
    }
    assertThat(location, startsWith("https://slack.com/openid/connect/authorize"));
    assertThat(location, containsString("client_id=slack-client"));
    // not configured: an error back to the application, as before
    String xero =
        workos(env, "user_management/authorize")
            .queryParam("client_id", clientId)
            .queryParam("redirect_uri", "http://localhost:3000/callback")
            .queryParam("response_type", "code")
            .queryParam("provider", "XeroOAuth")
            .redirects()
            .follow(false)
            .get()
            .then()
            .extract()
            .header("Location");
    assertThat(xero, containsString("error="));
  }

  // ------------------------------------------------------------------ emails → events

  @Test
  void theEmailLogRecordsSentAndSwitchedOffEmails() {
    Env env = environment();
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "emails/smtp")
        .body(
            Map.of(
                "host",
                "host.testcontainers.internal",
                "port",
                smtp.port(),
                "from",
                "noreply@" + env.host()))
        .put()
        .then()
        .statusCode(200);
    String org = createOrg(admin, env, "Log " + tag(), null).getString("id");
    String sent = "sent-" + tag() + "@example.com";
    dashboard(admin, env.realm(), "organizations/" + org + "/invitations")
        .body(Map.of("email", sent))
        .post()
        .then()
        .statusCode(201);
    dashboard(admin, env.realm(), "emails/configuration")
        .body(Map.of("emails", Map.of("invitation", false)))
        .put()
        .then()
        .statusCode(200);
    String off = "off-" + tag() + "@example.com";
    dashboard(admin, env.realm(), "organizations/" + org + "/invitations")
        .body(Map.of("email", off))
        .post()
        .then()
        .statusCode(201);
    JsonPath log =
        await(
            "the submitted email",
            Duration.ofSeconds(20),
            () -> {
              JsonPath j =
                  dashboard(admin, env.realm(), "emails/events")
                      .get()
                      .then()
                      .statusCode(200)
                      .extract()
                      .jsonPath();
              return j.getList("data.status").contains("submitted") ? j : null;
            });
    assertThat(
        log.getString("data.find { it.recipient == '" + sent + "' }.status"), is("submitted"));
    assertThat(log.getString("data.find { it.recipient == '" + off + "' }.status"), is("not_sent"));
    assertThat(
        log.getString("data.find { it.recipient == '" + sent + "' }.type"), is("invitation"));
    assertThat(
        dashboard(admin, env.realm(), "emails/events")
            .queryParam("status", "not_sent")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.recipient"),
        is(List.of(off)));
    assertThat(
        dashboard(admin, env.realm(), "emails/events")
            .queryParam("q", "sent-")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.recipient"),
        is(List.of(sent)));
  }

  // ------------------------------------------------------------------ analytics and search

  @Test
  void analyticsCountsActiveNewUsersAndOrganizations() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String clientId = application(env);
    String email = "an-" + tag() + "@example.com";
    String user = apiUser(env, email);
    String org = createOrg(admin, env, "Analytics " + tag(), null).getString("id");
    workos(env, "user_management/organization_memberships")
        .body(Map.of("user_id", user, "organization_id", org))
        .post()
        .then()
        .statusCode(201);
    passwordSignIn(env, clientId, email).then().statusCode(200);
    JsonPath a =
        dashboard(admin, env.realm(), "analytics")
            .queryParam("range", 7)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(a.getInt("totals.active"), greaterThanOrEqualTo(1));
    assertThat(a.getInt("totals.new"), greaterThanOrEqualTo(1));
    assertThat(a.getList("series").size(), is(7));
    assertThat(a.getList("organizations.id"), hasItem(org));
    dashboard(admin, env.realm(), "analytics").queryParam("range", 5).get().then().statusCode(422);
    // the Support Viewer reads users: allowed
    dashboard(supportViewer(env.realm()), env.realm(), "analytics").get().then().statusCode(200);
  }

  @Test
  void searchFindsUsersOrganizationsAndConnectionsByNameEmailOrId() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    String user = apiUser(env, "findme-" + t + "@example.com");
    String org = createOrg(admin, env, "Findable " + t, null).getString("id");
    JsonPath byText =
        dashboard(admin, env.realm(), "search")
            .queryParam("q", t)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(byText.getList("users.id"), hasItem(user));
    assertThat(byText.getList("organizations.id"), hasItem(org));
    assertThat(
        dashboard(admin, env.realm(), "search")
            .queryParam("q", org)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("organizations.id"),
        is(List.of(org)));
    // a Support Viewer cannot read connections: none are returned
    assertThat(
        dashboard(supportViewer(env.realm()), env.realm(), "search")
            .queryParam("q", t)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("connections")
            .size(),
        is(0));
  }

  // ------------------------------------------------------------------ attribute mapping

  @Test
  void attributeMappingIsEditedThroughTheIdentityProvidersMappers() {
    Env env = createEnvironment();
    String admin = getAdminAccessToken();
    String name = "Map " + tag();
    String org = createOrg(admin, env, name, null).getString("id");
    String p2 =
        given()
            .baseUri(getAuthUrl())
            .basePath("realms/" + env.realm() + "/orgs")
            .queryParam("search", name)
            .auth()
            .oauth2(admin)
            .get()
            .then()
            .extract()
            .path("[0].id");
    IdentityProviderRepresentation idp = new IdentityProviderRepresentation();
    idp.setAlias("map-" + tag());
    idp.setProviderId("saml");
    idp.setEnabled(true);
    Map<String, String> c = new HashMap<>();
    c.put("home.idp.discovery.org", p2);
    idp.setConfig(c);
    keycloak.realms().realm(env.realm()).identityProviders().create(idp).close();
    String conn =
        dashboard(admin, env.realm(), "organizations/" + org)
            .get()
            .then()
            .extract()
            .path("connections[0].id");
    JsonPath m =
        dashboard(admin, env.realm(), "connections/" + conn + "/attribute-mapping")
            .body(Map.of("idpId", "uid", "email", "mail", "firstName", "givenName"))
            .put()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(
        m.getString("attribute_mapping.find { it.attribute == 'idpId' }.idp_field"), is("uid"));
    assertThat(
        m.getString("attribute_mapping.find { it.attribute == 'email' }.idp_field"), is("mail"));
    assertThat(
        m.getString("attribute_mapping.find { it.attribute == 'firstName' }.idp_field"),
        is("givenName"));
    // a second edit updates the same mapper
    dashboard(admin, env.realm(), "connections/" + conn + "/attribute-mapping")
        .body(Map.of("email", "emailAddress"))
        .put()
        .then()
        .statusCode(200);
    assertThat(
        keycloak
            .realms()
            .realm(env.realm())
            .identityProviders()
            .get(idp.getAlias())
            .getMappers()
            .stream()
            .filter(x -> "email".equals(x.getConfig().get("user.attribute")))
            .count(),
        is(1L));
    dashboard(admin, env.realm(), "connections/" + conn + "/attribute-mapping")
        .body(Map.of("email", "bad field!"))
        .put()
        .then()
        .statusCode(422);
    dashboard(supportViewer(env.realm()), env.realm(), "connections/" + conn + "/attribute-mapping")
        .body(Map.of("email", "x"))
        .put()
        .then()
        .statusCode(403);
  }

  // ------------------------------------------------------------------ impersonation

  @Test
  void anAdminImpersonatesAUserThroughTheApplicationsInitiateLoginUri() {
    Env env = environment();
    String clientId = "client_" + tag().toUpperCase();
    admin(env.realm(), "applications")
        .body(
            Map.of(
                "client_id",
                clientId,
                "name",
                "App",
                "redirect_uris",
                List.of("http://localhost:3000/callback"),
                "initiate_login_uri",
                "http://localhost:3000/login"))
        .post()
        .then()
        .statusCode(201);
    String email = "imp-" + tag() + "@example.com";
    String userId = apiUser(env, email);
    String team = teamMemberWithRole("dashboard-admin");
    Map<String, Object> body = Map.of("reason", "Ticket 42");
    // off by default
    dashboard(team, env.realm(), "users/" + userId + "/impersonate")
        .body(body)
        .post()
        .then()
        .statusCode(400)
        .body("code", is("impersonation_disabled"));
    dashboard(team, env.realm(), "settings/impersonation")
        .body(Map.of("enabled", true))
        .put()
        .then()
        .statusCode(200)
        .body("impersonation.enabled", is(true));
    dashboard(team, env.realm(), "users/" + userId + "/impersonate")
        .body(Map.of("reason", " "))
        .post()
        .then()
        .statusCode(422);
    // Support manages users but holds no impersonation role
    dashboard(support(env.realm()), env.realm(), "users/" + userId + "/impersonate")
        .body(body)
        .post()
        .then()
        .statusCode(403);

    String url =
        dashboard(team, env.realm(), "users/" + userId + "/impersonate")
            .body(body)
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("url");
    String token = url.substring(url.lastIndexOf('/') + 1);
    var launch =
        workos(env, "user_management/impersonate/" + token).redirects().follow(false).get();
    assertThat(launch.statusCode(), is(302));
    assertThat(launch.header("Location"), is("http://localhost:3000/login"));
    String cookie = launch.getCookie("workos_impersonation");
    assertThat(cookie, is(token));

    // the application's authorize request comes back with a code for the user at once
    String location =
        workos(env, "user_management/authorize")
            .cookie("workos_impersonation", cookie)
            .queryParam("client_id", clientId)
            .queryParam("redirect_uri", "http://localhost:3000/callback")
            .queryParam("response_type", "code")
            .queryParam("provider", "authkit")
            .queryParam("state", "s1")
            .redirects()
            .follow(false)
            .get()
            .then()
            .statusCode(302)
            .extract()
            .header("Location");
    assertThat(location, startsWith("http://localhost:3000/callback?code="));
    String code = location.replaceAll(".*[?&]code=([^&]+).*", "$1");
    JsonPath auth =
        workos(env, "user_management/authenticate")
            .body(
                Map.of(
                    "client_id",
                    clientId,
                    "client_secret",
                    env.apiKey(),
                    "grant_type",
                    "authorization_code",
                    "code",
                    code))
            .post()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(auth.getString("user.id"), is(userId));
    assertThat(auth.getString("authentication_method"), is("Impersonation"));
    assertThat(auth.getString("impersonator.reason"), is("Ticket 42"));
    Map<String, Object> claims = claimsOf(auth.getString("access_token"));
    @SuppressWarnings("unchecked")
    Map<String, Object> act = (Map<String, Object>) claims.get("act");
    assertThat(String.valueOf(act.get("sub")), containsString("@team.test"));
    assertThat(act.get("reason"), is("Ticket 42"));
    // the session lasts at most an hour, and is marked
    JsonPath sessions =
        dashboard(team, env.realm(), "users/" + userId + "/sessions")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(sessions.getString("data[0].impersonator.reason"), is("Ticket 42"));
    long left =
        java.time.Instant.parse(sessions.getString("data[0].expires_at")).toEpochMilli()
            - System.currentTimeMillis();
    assertThat(left <= 3_600_000L, is(true));
    // single use: the link and the cookie are spent
    workos(env, "user_management/impersonate/" + token)
        .redirects()
        .follow(false)
        .get()
        .then()
        .statusCode(400);
    String again =
        workos(env, "user_management/authorize")
            .cookie("workos_impersonation", cookie)
            .queryParam("client_id", clientId)
            .queryParam("redirect_uri", "http://localhost:3000/callback")
            .queryParam("response_type", "code")
            .queryParam("provider", "authkit")
            .redirects()
            .follow(false)
            .get()
            .then()
            .extract()
            .header("Location");
    assertThat(again.startsWith("http://localhost:3000/callback?code="), is(false));
    // an ordinary sign-in has no act claim and no impersonator
    JsonPath normal =
        passwordSignIn(env, clientId, email).then().statusCode(200).extract().jsonPath();
    assertThat(normal.get("impersonator") == null, is(true));
    assertThat(claimsOf(normal.getString("access_token")).containsKey("act"), is(false));
  }
}
