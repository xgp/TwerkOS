package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import io.phasetwo.keycloak.workos.support.SmtpStub;
import io.restassured.path.json.JsonPath;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.testcontainers.Testcontainers;

/**
 * Admin UI step 10: team members (invite, resend, change role, reset MFA, revoke, the last Admin),
 * team settings, the Activity Log and environment creation (dashboard spec §15, implementation spec
 * §9.4, §10).
 */
class DashboardTeamTest extends AbstractDashboardTest {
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

  private void masterSmtp() {
    RealmRepresentation rep = new RealmRepresentation();
    rep.setSmtpServer(
        Map.of(
            "host",
            "host.testcontainers.internal",
            "port",
            String.valueOf(smtp.port()),
            "from",
            "team@twerkos.test"));
    keycloak.realms().realm(REALM).update(rep);
  }

  /** Removes the invitation's required actions, as accepting it does. */
  private void accept(String id) {
    var u = keycloak.realms().realm(REALM).users().get(id);
    UserRepresentation rep = u.toRepresentation();
    rep.setRequiredActions(List.of());
    rep.setEmailVerified(true);
    u.update(rep);
  }

  private String idOf(JsonPath members, String email) {
    return members.getString("data.find { it.email == '" + email + "' }.id");
  }

  private JsonPath members(String token) {
    return adminAs(token, REALM, "team", "members")
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath();
  }

  @Test
  void invitationsRolesAndTheLastAdmin() {
    createEnvironment(); // the team roles exist once an environment is bound
    masterSmtp();
    // every dashboard-admin of earlier tests is gone (cleanupMaster); this member is the only Admin
    String admin = teamMemberWithRole("dashboard-admin");
    String adminId = members(admin).getString("data.find { it.role == 'dashboard-admin' }.id");

    // the last Admin cannot step down nor be revoked
    adminAs(admin, REALM, "team", "members", adminId, "role")
        .body(Map.of("role", "dashboard-developer"))
        .put()
        .then()
        .statusCode(409)
        .body("code", is("last_admin"));
    String adminEmail = members(admin).getString("data.find { it.id == '" + adminId + "' }.email");
    adminAs(admin, REALM, "team", "members", adminId)
        .body(Map.of("confirm", adminEmail))
        .delete()
        .then()
        .statusCode(409);

    // invite: at most six, one role, emailed with Keycloak's execute-actions link
    String t = tag();
    String invited = "new-" + t + "@team.test";
    adminAs(admin, REALM, "team", "members")
        .body(
            Map.of(
                "emails",
                List.of(
                    "a@x.test",
                    "b@x.test",
                    "c@x.test",
                    "d@x.test",
                    "e@x.test",
                    "f@x.test",
                    "g@x.test"),
                "role",
                "dashboard-admin"))
        .post()
        .then()
        .statusCode(422);
    JsonPath inv =
        adminAs(admin, REALM, "team", "members")
            .body(Map.of("emails", invited, "role", "dashboard-admin"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    assertThat(inv.getString("data[0].status"), is("invited"));
    String newId = inv.getString("data[0].id");
    SmtpStub.Mail mail =
        await(
            "the invitation to " + invited,
            Duration.ofSeconds(20),
            () -> smtp.mails().stream().filter(m -> m.isTo(invited)).findFirst().orElse(null));
    assertThat(mail.data(), containsString("action-token"));
    adminAs(admin, REALM, "team", "members")
        .body(Map.of("emails", invited, "role", "dashboard-support"))
        .post()
        .then()
        .statusCode(409)
        .body("code", is("already_member"));
    // an Admin who has not accepted does not count
    adminAs(admin, REALM, "team", "members", adminId, "role")
        .body(Map.of("role", "dashboard-developer"))
        .put()
        .then()
        .statusCode(409);
    adminAs(admin, REALM, "team", "members", newId, "resend").post().then().statusCode(200);
    accept(newId);
    adminAs(admin, REALM, "team", "members", newId, "resend").post().then().statusCode(409);

    // now another Admin exists: the first may step down to Developer, and may reset MFA
    adminAs(admin, REALM, "team", "members", adminId, "role")
        .body(Map.of("role", "dashboard-developer"))
        .put()
        .then()
        .statusCode(200)
        .body("role", is("dashboard-developer"));
    adminAs(getAdminAccessToken(), REALM, "team", "members", newId, "reset-mfa")
        .post()
        .then()
        .statusCode(403); // the Keycloak admin is not a team member

    // revoke needs the member's email typed; a member without a role is no longer listed
    String other = teamMemberWithRole("dashboard-support");
    String newAdmin = token(invited, PASSWORD_FOR_INVITED);
    String otherId = members(newAdmin).getString("data.find { it.role == 'dashboard-support' }.id");
    String otherEmail =
        members(newAdmin).getString("data.find { it.id == '" + otherId + "' }.email");
    adminAs(newAdmin, REALM, "team", "members", otherId, "reset-mfa")
        .post()
        .then()
        .statusCode(200)
        .body("mfa", is(false));
    adminAs(newAdmin, REALM, "team", "members", otherId)
        .body(Map.of("confirm", "nope"))
        .delete()
        .then()
        .statusCode(422);
    adminAs(newAdmin, REALM, "team", "members", otherId)
        .body(Map.of("confirm", otherEmail))
        .delete()
        .then()
        .statusCode(204);
    assertThat(members(newAdmin).getList("data.id"), not(hasItem(otherId)));
    // revoking ends their sessions: the token no longer authenticates
    adminAs(other, REALM, "team").get().then().statusCode(401);
    keycloak.realms().realm(REALM).users().get(newId).remove();
  }

  private static final String PASSWORD_FOR_INVITED = "Inv1ted-and-l0ng-enough!";

  /** The password an invited member sets when they accept. */
  private String token(String username, String password) {
    var u = keycloak.realms().realm(REALM).users().searchByUsername(username, true).get(0);
    var cred = new org.keycloak.representations.idm.CredentialRepresentation();
    cred.setType("password");
    cred.setValue(password);
    cred.setTemporary(false);
    keycloak.realms().realm(REALM).users().get(u.getId()).resetPassword(cred);
    return io.restassured.RestAssured.given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + REALM + "/protocol/openid-connect/token")
        .formParam("grant_type", "password")
        .formParam("client_id", ADMIN_CLI)
        .formParam("username", username)
        .formParam("password", password)
        .post()
        .then()
        .statusCode(200)
        .extract()
        .path("access_token");
  }

  @Test
  void aSupportViewerSeesTheTeamButNotItsMembersAndCannotWrite() {
    createEnvironment();
    String viewer = teamMemberWithRole("dashboard-support-viewer");
    JsonPath team =
        adminAs(viewer, REALM, "team").get().then().statusCode(200).extract().jsonPath();
    assertThat(team.getString("role"), is("dashboard-support-viewer"));
    assertThat(team.getBoolean("can_manage"), is(false));
    assertThat(team.getBoolean("can_create_environments"), is(false));
    adminAs(viewer, REALM, "team", "members").get().then().statusCode(403);
    adminAs(viewer, REALM, "team", "members")
        .body(Map.of("emails", "x@x.test", "role", "dashboard-admin"))
        .post()
        .then()
        .statusCode(403);
    adminAs(viewer, REALM, "team", "members", "x", "role")
        .body(Map.of("role", "dashboard-admin"))
        .put()
        .then()
        .statusCode(403);
    adminAs(viewer, REALM, "team", "members", "x", "reset-mfa").post().then().statusCode(403);
    adminAs(viewer, REALM, "team", "members", "x", "resend").post().then().statusCode(403);
    adminAs(viewer, REALM, "team", "members", "x")
        .body(Map.of("confirm", "x"))
        .delete()
        .then()
        .statusCode(403);
    adminAs(viewer, REALM, "team", "settings")
        .body(Map.of("name", "Nope"))
        .put()
        .then()
        .statusCode(403);
    adminAs(viewer, REALM, "environments")
        .body(Map.of("name", "Nope", "hostname", "nope.test"))
        .post()
        .then()
        .statusCode(403);
    adminAs(viewer, REALM, "team", "settings").get().then().statusCode(200);
    adminAs(viewer, REALM, "team", "activity").get().then().statusCode(200);
  }

  @Test
  void theActivityLogListsDashboardWritesWithTheirActorAndEnvironment() {
    Env env = createEnvironment();
    String admin = teamMemberWithRole("dashboard-admin");
    createOrg(admin, env, "Act " + tag(), null);
    JsonPath log =
        await(
            "the admin event",
            Duration.ofSeconds(10),
            () -> {
              JsonPath j =
                  adminAs(admin, REALM, "team", "activity")
                      .queryParam("realm", env.realm())
                      .get()
                      .then()
                      .statusCode(200)
                      .extract()
                      .jsonPath();
              return j.getList("data").isEmpty() ? null : j;
            });
    Map<String, Object> e =
        log.getMap("data.find { it.resource_path == 'workos/dashboard/organizations' }");
    assertThat(e, notNullValue());
    assertThat(e.get("operation"), is("CREATE"));
    assertThat(e.get("realm"), is(env.realm()));
    assertThat(e.get("environment_name"), is(env.realm()));
    assertThat(((Map<?, ?>) e.get("actor")).get("email").toString(), containsString("@team.test"));
    // a team member whose role cannot view events there sees none of them
    String developerOfNothing = teamMember(env.realm(), "view-users", "view-realm");
    adminAs(developerOfNothing, REALM, "team", "activity").get().then().statusCode(403);
  }

  @Test
  void anAdminCreatesAnEnvironment() {
    createEnvironment();
    String admin = teamMemberWithRole("dashboard-admin");
    String name = "Prod " + tag();
    JsonPath created =
        adminAs(admin, REALM, "environments")
            .body(Map.of("name", name, "type", "production", "hostname", "prod-" + tag() + ".test"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String realm = created.getString("realm");
    try {
      assertThat(created.getString("name"), is(name));
      assertThat(created.getString("type"), is("production"));
      assertThat(created.getString("id"), containsString("environment_"));
      // the creator sees it through the team role, and can work in it
      assertThat(
          environments(admin, REALM).get().then().extract().jsonPath().getList("data.realm"),
          hasItem(realm));
      dashboard(admin, realm, "ping")
          .get()
          .then()
          .statusCode(200)
          .body("permissions.manage_realm", is(true));
      RealmResource r = keycloak.realms().realm(realm);
      assertThat(r.toRepresentation().isAdminEventsEnabled(), is(true));
      assertThat(r.toRepresentation().isAdminEventsDetailsEnabled(), is(true));
      // the sign-in settings of the stack's environments, which the WorkOS API assumes (D-132)
      RealmRepresentation rep = r.toRepresentation();
      assertThat(rep.isRegistrationEmailAsUsername(), is(true));
      assertThat(rep.isLoginWithEmailAllowed(), is(true));
      assertThat(rep.isResetPasswordAllowed(), is(true));
      assertThat(rep.isBruteForceProtected(), is(true));
      assertThat(rep.getFailureFactor(), is(5));
      assertThat(rep.getPasswordPolicy(), containsString("length(10)"));
      // the same realm again, and fields that are not valid
      adminAs(admin, REALM, "environments")
          .body(Map.of("name", name, "realm", realm, "hostname", "other-" + tag() + ".test"))
          .post()
          .then()
          .statusCode(409);
      adminAs(admin, REALM, "environments")
          .body(Map.of("name", "", "hostname", "x.test"))
          .post()
          .then()
          .statusCode(422)
          .body("errors.field", hasItem("name"));
      adminAs(admin, REALM, "environments")
          .body(Map.of("name", "X " + tag(), "type", "prod", "hostname", "x.test"))
          .post()
          .then()
          .statusCode(422)
          .body("errors.field", hasItem("type"));
      // not on an environment's realm
      adminAs(admin, realm, "environments").body(Map.of("name", "y")).post().then().statusCode(404);
    } finally {
      keycloak.realms().realm(realm).remove();
    }
  }

  @Test
  void teamSettingsRenameTheTeamAndSetTheSupportEmail() {
    Env env = createEnvironment();
    String admin = teamMemberWithRole("dashboard-admin");
    String before = keycloak.realms().realm(REALM).toRepresentation().getDisplayName();
    try {
      JsonPath s =
          adminAs(admin, REALM, "team", "settings")
              .body(Map.of("name", "Acme team", "support_email", "help@acme.test"))
              .put()
              .then()
              .statusCode(200)
              .extract()
              .jsonPath();
      assertThat(s.getString("name"), is("Acme team"));
      assertThat(s.getString("support_email"), is("help@acme.test"));
      assertThat(
          dashboard(admin, env.realm(), "admin-portal")
              .get()
              .then()
              .extract()
              .path("support_email"),
          is("help@acme.test"));
      adminAs(admin, REALM, "team", "settings")
          .body(Map.of("support_email", "nope"))
          .put()
          .then()
          .statusCode(422);
      assertThat(
          adminAs(admin, REALM, "team").get().then().extract().path("name"), is("Acme team"));
    } finally {
      RealmRepresentation rep = new RealmRepresentation();
      rep.setDisplayName(before == null ? "" : before);
      keycloak.realms().realm(REALM).update(rep);
    }
  }
}
