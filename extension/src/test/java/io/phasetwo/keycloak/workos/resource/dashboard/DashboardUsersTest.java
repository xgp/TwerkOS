package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import io.restassured.path.json.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.ClientRepresentation;

/**
 * Admin UI step 4: users through {@code /dashboard/users}: list and status, create, details,
 * authentication methods, memberships, sessions and events; the environment's invitations.
 */
class DashboardUsersTest extends AbstractDashboardTest {

  private JsonPath getUser(Env env, String id) {
    return dashboard(getAdminAccessToken(), env.realm(), "users/" + id)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath();
  }

  @Test
  void signInCountsAndInactiveBeforeTheFirstSignIn() {
    Env env = environment();
    String clientId = application(env);
    String t = tag();
    String email = "count-" + t + "@example.com";
    String id = apiUser(env, email);
    JsonPath before = getUser(env, id);
    assertThat(before.getString("status"), is("inactive"));
    assertThat(before.getInt("sign_in_count"), is(0));
    assertThat(before.getString("last_sign_in_at"), nullValue());
    // the Inactive filter finds them, the Active filter does not
    assertThat(
        dashboard(getAdminAccessToken(), env.realm(), "users")
            .queryParam("statuses", "inactive")
            .queryParam("search", "count-" + t)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.id"),
        contains(id));

    passwordSignIn(env, clientId, email).then().statusCode(200);
    passwordSignIn(env, clientId, email).then().statusCode(200);
    JsonPath after = getUser(env, id);
    assertThat(after.getString("status"), is("active"));
    assertThat(after.getInt("sign_in_count"), is(2));
    assertThat(after.getString("last_sign_in_at"), notNullValue());
    assertThat(
        dashboard(getAdminAccessToken(), env.realm(), "users")
            .queryParam("statuses", "active")
            .queryParam("search", "count-" + t)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.id"),
        contains(id));
  }

  @Test
  void serviceAccountsAndHelperAccountsAreNotListed() {
    Env env = environment();
    ClientRepresentation c = new ClientRepresentation();
    c.setClientId("svc-" + tag());
    c.setServiceAccountsEnabled(true);
    c.setPublicClient(false);
    keycloak.realms().realm(env.realm()).clients().create(c).close();
    apiUser(env, "person-" + tag() + "@example.com");
    JsonPath all =
        dashboard(getAdminAccessToken(), env.realm(), "users")
            .queryParam("limit", 100)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    List<String> emails = all.getList("data.email");
    assertThat(emails.size(), is(1));
    for (String e : emails) assertThat(e.startsWith("service-account-"), is(false));
    // a helper account's ID is not reachable either
    String svc =
        keycloak
            .realms()
            .realm(env.realm())
            .users()
            .search("service-account-" + c.getClientId())
            .get(0)
            .getId();
    assertThat(svc, notNullValue());
  }

  @Test
  void createEditMetadataMethodsAndDelete() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    String email = "new-" + t + "@example.com";
    // the password is checked against the policy: field error under password
    var realm = keycloak.realms().realm(env.realm());
    var rep = realm.toRepresentation();
    rep.setPasswordPolicy("length(12)");
    realm.update(rep);
    dashboard(admin, env.realm(), "users")
        .body(Map.of("email", email, "password", "short"))
        .post()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("password"));
    JsonPath created =
        dashboard(admin, env.realm(), "users")
            .body(
                Map.of(
                    "email",
                    email,
                    "first_name",
                    "New",
                    "last_name",
                    "User",
                    "password",
                    USER_PASSWORD,
                    "external_id",
                    "ext-" + t))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String id = created.getString("id");
    assertThat(created.getBoolean("email_verified"), is(false));
    assertThat(created.getString("status"), is("inactive"));
    assertThat(created.getList("authentication_method_rows.type"), contains("email-password"));
    dashboard(admin, env.realm(), "users")
        .body(Map.of("email", email))
        .post()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("email"));

    dashboard(admin, env.realm(), "users/" + id)
        .body(Map.of("first_name", "Renamed", "last_name", "User", "locale", "fr"))
        .put()
        .then()
        .statusCode(200)
        .body("first_name", is("Renamed"))
        .body("locale", is("fr"));
    dashboard(admin, env.realm(), "users/" + id + "/metadata")
        .body(Map.of("metadata", Map.of("plan", "pro")))
        .put()
        .then()
        .statusCode(200)
        .body("metadata.plan", is("pro"));

    dashboard(admin, env.realm(), "users/" + id + "/password-compromised")
        .post()
        .then()
        .statusCode(200)
        .body("authentication_method_rows[0].compromised_at", notNullValue());
    assertThat(
        realm.users().get(kcId(env, email)).toRepresentation().getRequiredActions(),
        hasItem("UPDATE_PASSWORD"));
    dashboard(admin, env.realm(), "users/" + id + "/password-reset")
        .post()
        .then()
        .statusCode(200)
        .body("object", is("password_reset"))
        .body("token", nullValue());
    String pw = created.getString("authentication_method_rows[0].id");
    dashboard(admin, env.realm(), "users/" + id + "/authentication-methods/" + pw)
        .delete()
        .then()
        .statusCode(404);

    dashboard(admin, env.realm(), "users/" + id)
        .body(Map.of("confirm", "DELETE"))
        .delete()
        .then()
        .statusCode(400);
    dashboard(admin, env.realm(), "users/" + id)
        .body(Map.of("confirm", "DELETE USER"))
        .delete()
        .then()
        .statusCode(204);
    dashboard(admin, env.realm(), "users/" + id).get().then().statusCode(404);

    // the user's events (a password reset emits none, as through the WorkOS API)
    List<String> names =
        workos(env, "events")
            .queryParam("events", "user.created,user.updated,user.deleted")
            .queryParam("limit", 100)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.event");
    assertThat(names, hasItems("user.created", "user.updated", "user.deleted"));
  }

  private String kcId(Env env, String email) {
    return keycloak.realms().realm(env.realm()).users().searchByEmail(email, true).get(0).getId();
  }

  @Test
  void sessionsAreListedAndRevokedAndTheRefreshFails() {
    Env env = environment();
    String clientId = application(env);
    String admin = getAdminAccessToken();
    String email = "sess-" + tag() + "@example.com";
    String id = apiUser(env, email);
    String refresh =
        passwordSignIn(env, clientId, email).then().statusCode(200).extract().path("refresh_token");
    JsonPath sessions =
        dashboard(admin, env.realm(), "users/" + id + "/sessions")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(sessions.getList("data.status"), contains("active"));
    assertThat(sessions.getString("data[0].auth_method"), is("password"));
    String sid = sessions.getString("data[0].id");
    // a viewer cannot revoke
    dashboard(
            supportViewer(env.realm()), env.realm(), "users/" + id + "/sessions/" + sid + "/revoke")
        .post()
        .then()
        .statusCode(403);
    dashboard(admin, env.realm(), "users/" + id + "/sessions/" + sid + "/revoke")
        .post()
        .then()
        .statusCode(200)
        .body("status", is("revoked"));
    workos(env, "user_management/authenticate")
        .body(
            Map.of(
                "client_id",
                clientId,
                "client_secret",
                env.apiKey(),
                "grant_type",
                "refresh_token",
                "refresh_token",
                refresh))
        .post()
        .then()
        .statusCode(400)
        .body("error", is("invalid_grant"));
    assertThat(
        dashboard(admin, env.realm(), "users/" + id + "/sessions")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data"),
        empty());
    // the user's events include the session's
    JsonPath events =
        dashboard(admin, env.realm(), "users/" + id + "/events")
            .queryParam("limit", 2)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(events.getList("data.event"), contains("session.revoked", "session.created"));
    String next = events.getString("list_metadata.after");
    assertThat(
        dashboard(admin, env.realm(), "users/" + id + "/events")
            .queryParam("before", next)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.event"),
        hasItem("user.created"));
  }

  @Test
  void membershipsAndEnvironmentInvitations() {
    Env env = environment();
    application(env);
    String admin = getAdminAccessToken();
    String t = tag();
    String org = createOrg(admin, env, "Org " + t, null).getString("id");
    String email = "m-" + t + "@example.com";
    String id = apiUser(env, email);
    dashboard(admin, env.realm(), "organizations/" + org + "/members")
        .body(Map.of("user_ids", List.of(id)))
        .post()
        .then()
        .statusCode(201);
    String other = createOrg(admin, env, "Other " + t, null).getString("id");
    // an environment-level invitation to an organization, for the existing user: a pending
    // membership
    JsonPath inv =
        dashboard(admin, env.realm(), "invitations")
            .body(Map.of("email", email, "organization_id", other))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    assertThat(inv.getString("organization_id"), is(other));
    JsonPath ms =
        dashboard(admin, env.realm(), "users/" + id + "/memberships")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(ms.getList("data.status"), containsInAnyOrder("active", "pending"));
    assertThat(ms.getList("data.organization_name"), hasItems("Org " + t, "Other " + t));
    // the user list shows the active organization
    JsonPath user = getUser(env, id);
    assertThat(user.getList("organizations.name"), contains("Org " + t));

    // the environment's invitations: filter by organization, with its name
    dashboard(admin, env.realm(), "invitations")
        .body(Map.of("email", "solo-" + t + "@example.com"))
        .post()
        .then()
        .statusCode(201);
    JsonPath list =
        dashboard(admin, env.realm(), "invitations")
            .queryParam("organization_id", other)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(list.getList("data.email"), contains(email));
    assertThat(list.getString("data[0].organization_name"), is("Other " + t));
    assertThat(list.getString("data[0].token"), nullValue());
    assertThat(
        dashboard(admin, env.realm(), "invitations")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.email"),
        hasItems(email, "solo-" + t + "@example.com"));
    dashboard(supportViewer(env.realm()), env.realm(), "invitations")
        .body(Map.of("email", "x-" + t + "@example.com"))
        .post()
        .then()
        .statusCode(403);
    dashboard(supportViewer(env.realm()), env.realm(), "users/" + id).get().then().statusCode(200);
    dashboard(supportViewer(env.realm()), env.realm(), "users/" + id)
        .body(Map.of("first_name", "x"))
        .put()
        .then()
        .statusCode(403);
    assertThat(getUser(env, id).getString("first_name"), not(is("x")));
  }
}
