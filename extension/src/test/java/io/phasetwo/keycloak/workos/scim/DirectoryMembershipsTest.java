package io.phasetwo.keycloak.workos.scim;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.resource.dashboard.AbstractDashboardTest;
import io.restassured.common.mapper.TypeRef;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Directory-managed memberships (Directory Sync plan §5.3.3, D-95): a member a directory provisions
 * has {@code directory_managed: true} and its directory user's {@code custom_attributes}, its {@code
 * organization_membership.created} event says so once, and the WorkOS API refuses to delete it with
 * {@code organization_membership_directory_managed}. Other memberships are unchanged.
 */
class DirectoryMembershipsTest extends AbstractDashboardTest {
  record Dir(Env env, String orgId, String key, String token) {}

  @Test
  void aProvisionedMemberIsDirectoryManagedAndCannotBeDeleted() {
    Dir d = directory();
    admin(d.env().realm(), "config")
        .body(
            Map.of("config", Map.of("dsync-custom-attributes", "[{\"name\":\"department_name\"}]")))
        .put()
        .then()
        .statusCode(204);

    Map<String, Object> body = new LinkedHashMap<>(user("managed@example.com"));
    body.put(
        "schemas",
        List.of(
            "urn:ietf:params:scim:schemas:core:2.0:User",
            "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User"));
    body.put(
        "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User", Map.of("department", "R&D"));
    Response created = scim(d, "Users").body(body).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    String scimId = created.path("id");

    String userId = workosUserId(d, "managed@example.com");
    Map<String, Object> m = membership(d, userId);
    assertThat((String) m.get("id"), startsWith("om_"));
    assertThat(m.get("directory_managed"), is(true));
    assertThat(m.get("custom_attributes"), is(Map.of("department_name", "R&D")));
    assertThat(m.get("status"), is("active"));

    // one created event, directory-managed with the custom attributes (the listener leaves
    // Phase Two's SCIM admin event alone)
    List<Map<String, Object>> createdEvents = events(d, "organization_membership.created", userId);
    assertThat(createdEvents, hasSize(1));
    assertThat(createdEvents.get(0).get("directory_managed"), is(true));
    assertThat(createdEvents.get(0).get("custom_attributes"), is(Map.of("department_name", "R&D")));
    assertThat(
        events(d, "user.created", null).stream().filter(u -> userId.equals(u.get("id"))).count(),
        is(1L));

    // the WorkOS API refuses to delete it
    Response refused =
        workos(d.env(), "user_management/organization_memberships/" + m.get("id")).delete();
    assertThat(refused.asString(), refused.statusCode(), is(422));
    assertThat(refused.path("code"), is("organization_membership_directory_managed"));
    assertThat(membership(d, userId).get("id"), is(m.get("id")));

    // a PATCH changes the custom attributes the membership shows
    scim(d, "Users/" + scimId)
        .body(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                "Operations",
                List.of(
                    Map.of(
                        "op",
                        "replace",
                        "path",
                        "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:department",
                        "value",
                        "Sales"))))
        .patch()
        .then()
        .statusCode(200);
    assertThat(
        membership(d, userId).get("custom_attributes"), is(Map.of("department_name", "Sales")));

    // deactivated: still directory-managed, still refused, one updated event for the status
    scim(d, "Users/" + scimId)
        .body(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                "Operations",
                List.of(Map.of("op", "replace", "path", "active", "value", false))))
        .patch()
        .then()
        .statusCode(200);
    Map<String, Object> off = membership(d, userId);
    assertThat(off.get("status"), is("inactive"));
    assertThat(off.get("directory_managed"), is(true));
    List<Map<String, Object>> updated = events(d, "organization_membership.updated", userId);
    assertThat(updated, hasSize(1));
    assertThat(updated.get(0).get("status"), is("inactive"));
    assertThat(updated.get(0).get("directory_managed"), is(true));
    workos(d.env(), "user_management/organization_memberships/" + m.get("id"))
        .delete()
        .then()
        .statusCode(422);

    // off the organization's verified domains: created pending, then its invitation (D-128)
    String outside = "outside-" + tag() + "@elsewhere.test";
    scim(d, "Users").body(user(outside)).post().then().statusCode(201);
    String outsideId = workosUserId(d, outside);
    assertThat(membership(d, outsideId).get("status"), is("pending"));
    assertThat(membership(d, outsideId).get("directory_managed"), is(true));
    List<Map<String, Object>> pending = events(d, "organization_membership.created", outsideId);
    assertThat(pending, hasSize(1));
    assertThat(pending.get(0).get("status"), is("pending"));
    assertThat(
        events(d, "invitation.created", null).stream()
            .filter(i -> outside.equals(i.get("email")))
            .count(),
        is(1L));
  }

  @Test
  void aMembershipMadeThroughTheApiIsNotDirectoryManaged() {
    Dir d = directory();
    String orgWorkosId =
        workos(d.env(), "organizations")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .<Map<String, Object>>getList("data")
            .stream()
            .filter(o -> ((String) o.get("name")).startsWith("Memberships "))
            .map(o -> (String) o.get("id"))
            .findFirst()
            .orElseThrow();
    String userId =
        workos(d.env(), "user_management/users")
            .body(Map.of("email", "plain-" + tag() + "@example.com"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    Response m =
        workos(d.env(), "user_management/organization_memberships")
            .body(Map.of("user_id", userId, "organization_id", orgWorkosId))
            .post();
    assertThat(m.asString(), m.statusCode(), is(201));
    assertThat(m.path("directory_managed"), is(false));
    assertThat(m.path("custom_attributes"), is(Map.of()));
    workos(d.env(), "user_management/organization_memberships/" + m.path("id"))
        .delete()
        .then()
        .statusCode(200);
  }

  // helpers

  private Dir directory() {
    Env env = environment();
    String admin = getAdminAccessToken();
    // the organization owns example.com, verified: its users are active members (D-128)
    String orgId = createOrg(admin, env, "Memberships " + tag(), "example.com").getString("id");
    Map<String, Object> d =
        read(
            dashboard(admin, env.realm(), "organizations/" + orgId + "/directory")
                .body(Map.of("name", "Memberships", "type", "generic scim v2.0"))
                .post(),
            201);
    String token =
        (String)
            read(
                    dashboard(admin, env.realm(), "directories/" + d.get("id") + "/tokens").post(),
                    201)
                .get("value");
    return new Dir(env, orgId, (String) d.get("external_key"), token);
  }

  private RequestSpecification scim(Dir d, String path) {
    return workos(d.env().host(), null, "scim/v2.0/" + d.key() + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + d.token());
  }

  private String workosUserId(Dir d, String email) {
    return workos(d.env(), "user_management/users")
        .queryParam("email", email)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .path("data[0].id");
  }

  /** The user's only membership in the directory's organization, whatever its status. */
  private Map<String, Object> membership(Dir d, String userId) {
    Response r =
        workos(d.env(), "user_management/organization_memberships")
            .queryParam("user_id", userId)
            .queryParam("statuses", "active,inactive,pending")
            .get();
    assertThat(r.asString(), r.statusCode(), is(200));
    List<Map<String, Object>> data = r.jsonPath().getList("data");
    assertThat(r.asString(), data, hasSize(1));
    return data.get(0);
  }

  /** The {@code data} of the environment's events with this name, of this user when given. */
  private List<Map<String, Object>> events(Dir d, String name, String userId) {
    List<Map<String, Object>> data =
        workos(d.env(), "events")
            .queryParam("events", name)
            .queryParam("limit", 100)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("data.data");
    return data.stream().filter(e -> userId == null || userId.equals(e.get("user_id"))).toList();
  }

  private static Map<String, Object> user(String email) {
    return Map.of(
        "schemas",
        List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
        "userName",
        email,
        "externalId",
        "ext-" + email,
        "name",
        Map.of("givenName", "Dir", "familyName", "Managed"),
        "emails",
        List.of(Map.of("value", email, "primary", true)),
        "active",
        true);
  }

  private static Map<String, Object> read(Response r, int status) {
    assertThat(r.asString(), r.statusCode(), is(status));
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }
}
