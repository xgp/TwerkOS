package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import io.restassured.path.json.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Admin UI step 5: roles, permissions, priority, the default role, role deletion and the
 * multiple-roles setting through the dashboard API (D-59).
 */
class DashboardAuthorizationTest extends AbstractDashboardTest {

  private JsonPath roles(Env env) {
    return dashboard(getAdminAccessToken(), env.realm(), "roles")
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath();
  }

  private void createRole(Env env, String slug, List<String> permissions) {
    dashboard(getAdminAccessToken(), env.realm(), "roles")
        .body(Map.of("name", slug.toUpperCase(), "slug", slug, "permissions", permissions))
        .post()
        .then()
        .statusCode(201);
  }

  private String member(Env env, String org, String email, List<String> roles) {
    String u = apiUser(env, email);
    String mid =
        dashboard(getAdminAccessToken(), env.realm(), "organizations/" + org + "/members")
            .body(Map.of("user_ids", List.of(u)))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("data[0].id");
    dashboard(getAdminAccessToken(), env.realm(), "organizations/" + org + "/members/" + mid)
        .body(Map.of("role_slugs", roles))
        .put()
        .then()
        .statusCode(200);
    return mid;
  }

  private JsonPath membership(Env env, String mid) {
    return workos(env, "user_management/organization_memberships/" + mid)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath();
  }

  @Test
  void permissionsAndRolesCrud() {
    Env env = environment();
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "permissions")
        .body(Map.of("name", "Read billing", "slug", "billing:read"))
        .post()
        .then()
        .statusCode(201)
        .body("slug", is("billing:read"));
    dashboard(admin, env.realm(), "permissions")
        .body(Map.of("name", "Bad", "slug", "Bad Slug"))
        .post()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("slug"));
    createRole(env, "billing", List.of("billing:read"));
    JsonPath r = roles(env);
    assertThat(r.getList("data.slug"), hasItems("member", "billing"));
    assertThat(r.getBoolean("data.find { it.slug == 'member' }.default"), is(true));
    dashboard(admin, env.realm(), "roles/billing")
        .body(Map.of("name", "Billing", "description", "Pays", "permissions", List.of()))
        .put()
        .then()
        .statusCode(200)
        .body("name", is("Billing"))
        .body("permissions.size()", is(0));
    dashboard(admin, env.realm(), "permissions/billing:read")
        .body(Map.of("name", "Read the bills"))
        .put()
        .then()
        .statusCode(200);
    dashboard(admin, env.realm(), "permissions/billing:read").delete().then().statusCode(204);
    assertThat(
        dashboard(admin, env.realm(), "permissions")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.slug"),
        not(hasItem("billing:read")));
    // the default role cannot be deleted; another can become the default
    dashboard(admin, env.realm(), "roles/member")
        .delete()
        .then()
        .statusCode(400)
        .body("code", is("default_role"));
    dashboard(admin, env.realm(), "roles/billing/default").put().then().statusCode(200);
    assertThat(roles(env).getBoolean("data.find { it.slug == 'billing' }.default"), is(true));
    dashboard(admin, env.realm(), "roles/member/default").put().then().statusCode(200);
    // a viewer reads, cannot write
    String viewer = supportViewer(env.realm());
    dashboard(viewer, env.realm(), "roles").get().then().statusCode(200);
    dashboard(viewer, env.realm(), "roles")
        .body(Map.of("name", "X", "slug", "x"))
        .post()
        .then()
        .statusCode(403);
    dashboard(viewer, env.realm(), "settings/roles")
        .body(Map.of("multiple_roles", false))
        .put()
        .then()
        .statusCode(403);
  }

  @Test
  void deletingARoleMovesItsHoldersToTheDefault() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    createRole(env, "temp", List.of());
    createRole(env, "keep", List.of());
    String org = createOrg(admin, env, "Org " + t, null).getString("id");
    String only = member(env, org, "only-" + t + "@example.com", List.of("temp"));
    String both = member(env, org, "both-" + t + "@example.com", List.of("temp", "keep"));
    dashboard(admin, env.realm(), "roles/temp").delete().then().statusCode(204);
    assertThat(membership(env, only).getList("roles.slug"), contains("member"));
    assertThat(membership(env, both).getList("roles.slug"), contains("keep"));
    assertThat(roles(env).getList("data.slug"), not(hasItem("temp")));
    List<String> events =
        workos(env, "events")
            .queryParam("events", "role.deleted,organization_membership.updated")
            .queryParam("limit", 100)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.event");
    assertThat(events, hasItems("role.deleted", "organization_membership.updated"));
  }

  @Test
  void priorityDecidesTheRoleAndMultipleRolesOffKeepsTheHighest() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    createRole(env, "lead", List.of());
    createRole(env, "staff", List.of());
    String org = createOrg(admin, env, "Org " + t, null).getString("id");
    String mid = member(env, org, "p-" + t + "@example.com", List.of("lead", "staff"));
    assertThat(membership(env, mid).getString("role.slug"), is("lead")); // oldest first (D-34)
    dashboard(admin, env.realm(), "roles-priority")
        .body(Map.of("slugs", List.of("staff", "lead", "member")))
        .put()
        .then()
        .statusCode(200)
        .body("data.slug", contains("staff", "lead", "member"));
    assertThat(membership(env, mid).getString("role.slug"), is("staff"));
    dashboard(admin, env.realm(), "roles-priority")
        .body(Map.of("slugs", List.of("staff", "lead")))
        .put()
        .then()
        .statusCode(422);

    // the organization's own list overrides the environment's
    dashboard(admin, env.realm(), "organizations/" + org + "/roles")
        .body(Map.of("name", "Org owner", "slug", "org-owner"))
        .post()
        .then()
        .statusCode(201);
    dashboard(admin, env.realm(), "organizations/" + org + "/roles")
        .body(Map.of("name", "No prefix", "slug", "owner"))
        .post()
        .then()
        .statusCode(422);
    dashboard(admin, env.realm(), "organizations/" + org + "/roles-priority")
        .body(Map.of("slugs", List.of("lead", "org-owner", "staff", "member")))
        .put()
        .then()
        .statusCode(200)
        .body("own_priority", is(true))
        .body("data.slug", contains("lead", "org-owner", "staff", "member"));
    assertThat(membership(env, mid).getString("role.slug"), is("lead"));

    // custom role: holders move to the default when it is deleted
    String m2 = member(env, org, "o-" + t + "@example.com", List.of("org-owner"));
    dashboard(admin, env.realm(), "organizations/" + org + "/roles/org-owner")
        .body(Map.of("name", "Owner", "description", "Owns it"))
        .put()
        .then()
        .statusCode(200)
        .body("name", is("Owner"));
    dashboard(admin, env.realm(), "organizations/" + org + "/roles/org-owner")
        .delete()
        .then()
        .statusCode(204);
    assertThat(membership(env, m2).getList("roles.slug"), contains("member"));

    // multiple roles off: each membership keeps its highest-priority role
    dashboard(admin, env.realm(), "settings/roles")
        .body(Map.of("multiple_roles", false))
        .put()
        .then()
        .statusCode(200)
        .body("memberships_updated", is(1));
    assertThat(membership(env, mid).getList("roles.slug"), contains("lead"));
    dashboard(admin, env.realm(), "settings/roles")
        .get()
        .then()
        .statusCode(200)
        .body("multiple_roles", is(false));
  }
}
