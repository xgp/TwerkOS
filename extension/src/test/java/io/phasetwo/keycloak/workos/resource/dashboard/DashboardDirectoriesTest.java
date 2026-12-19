package io.phasetwo.keycloak.workos.resource.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import io.restassured.common.mapper.TypeRef;
import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.IdentityProviderRepresentation;

/**
 * Directories made in TwerkOS (Directory Sync plan §5.5, §8.2): {@code POST
 * /dashboard/organizations/{id}/directory} makes the organization's SCIM configuration with Phase
 * Two's settings for a WorkOS directory and TwerkOS's keys; {@code GET /dashboard/directories/{id}}
 * reads it by its id. The SSO connections area (D-5).
 */
class DashboardDirectoriesTest extends AbstractDashboardTest {

  @Test
  void aDirectoryMadeInTwerkOSIsUnlinkedWithPhaseTwosSettings() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String name = "Directory org " + tag();
    String orgId = createOrg(admin, env, name, null).getString("id");

    Map<String, Object> d =
        read(
            dashboard(admin, env.realm(), "organizations/" + orgId + "/directory")
                .body(Map.of("name", "Acme Okta", "type", "okta scim v2.0"))
                .post(),
            201);
    String id = (String) d.get("id");
    String key = (String) d.get("external_key");
    assertThat(
        List.copyOf(d.keySet()).subList(0, 9),
        is(
            List.of(
                "object",
                "id",
                "organization_id",
                "name",
                "external_key",
                "type",
                "state",
                "created_at",
                "updated_at")));
    assertThat(d.get("object"), is("directory"));
    assertThat(id, matchesPattern("directory_[0-9A-HJKMNP-TV-Z]{26}"));
    assertThat(d.get("organization_id"), is(orgId));
    assertThat(d.get("name"), is("Acme Okta"));
    assertThat(key, matchesPattern("[A-Za-z0-9]{16}"));
    assertThat(d.get("type"), is("okta scim v2.0"));
    // no token yet: unlinked, as WorkOS shows a new directory (Phase 0.2)
    assertThat(d.get("state"), is("unlinked"));
    assertThat(d.get("updated_at"), is(d.get("created_at")));
    assertThat(d.get("last_request_at"), nullValue());
    assertThat(d.get("enabled"), is(true));
    assertThat(d.get("scim_url"), is("http://" + env.host() + ":8080/scim/v2.0/" + key));

    // the same directory by its id and through its organization
    Map<String, Object> byId = read(dashboard(admin, env.realm(), "directories/" + id).get(), 200);
    assertThat(byId, is(d));
    assertThat(
        read(dashboard(admin, env.realm(), "organizations/" + orgId + "/directory").get(), 200),
        is(d));

    // Phase Two's settings (plan §5.5), read through Phase Two's own API
    String internalId = internalOrgId(d);
    JsonPath p2 =
        phasetwoOrgs(env.realm(), internalId + "/scim")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(p2.getBoolean("enabled"), is(true));
    assertThat(p2.getBoolean("email_as_username"), is(true));
    assertThat(p2.getBoolean("link_idp"), is(false));
    assertThat(p2.getBoolean("manage_all_users"), is(false));
    assertThat(p2.getBoolean("adopt_federated_users"), is(true));

    // no credential yet: nothing authenticates to it, and a refused request records nothing
    workos(env.host(), null, "scim/v2.0/" + key + "/Users")
        .header("Authorization", "Bearer not-a-token")
        .accept("application/scim+json")
        .get()
        .then()
        .statusCode(401);
    Map<String, Object> after = read(dashboard(admin, env.realm(), "directories/" + id).get(), 200);
    assertThat(after.get("state"), is("unlinked"));
    assertThat(after.get("last_request_at"), nullValue());

    // one directory per organization
    JsonPath conflict =
        dashboard(admin, env.realm(), "organizations/" + orgId + "/directory")
            .body(Map.of())
            .post()
            .then()
            .statusCode(409)
            .extract()
            .jsonPath();
    assertThat(conflict.getString("code"), is("directory_exists"));
    assertThat(read(dashboard(admin, env.realm(), "directories/" + id).get(), 200), is(d));
  }

  @Test
  void defaultsValidationAndTheOrganizationsConnection() {
    Env env = environment();
    String admin = getAdminAccessToken();

    // no body: the organization's name, a generic directory
    String plainName = "Plain " + tag();
    String plain = createOrg(admin, env, plainName, null).getString("id");
    Map<String, Object> d =
        read(dashboard(admin, env.realm(), "organizations/" + plain + "/directory").post(), 201);
    assertThat(d.get("name"), is(plainName));
    assertThat(d.get("type"), is("generic scim v2.0"));

    // a type TwerkOS does not make, or a name that is not a string: 422, nothing made
    String other = createOrg(admin, env, "Other " + tag(), null).getString("id");
    JsonPath invalid =
        dashboard(admin, env.realm(), "organizations/" + other + "/directory")
            .body(Map.of("name", 7, "type", "bamboohr"))
            .post()
            .then()
            .statusCode(422)
            .extract()
            .jsonPath();
    assertThat(invalid.getList("errors.field"), is(List.of("name", "type")));
    dashboard(admin, env.realm(), "organizations/" + other + "/directory")
        .get()
        .then()
        .statusCode(404);

    // an organization with an SSO connection: Phase Two links provisioned users to it
    Map<String, Object> made =
        read(
            dashboard(admin, env.realm(), "organizations/" + other + "/directory")
                .body(Map.of("type", "azure scim v2.0"))
                .post(),
            201);
    assertThat(made.get("type"), is("azure scim v2.0"));
    String withSso = createOrg(admin, env, "SSO " + tag(), null).getString("id");
    String withSsoInternal = phasetwoOrgIdOf(env, withSso);
    IdentityProviderRepresentation idp = new IdentityProviderRepresentation();
    idp.setAlias("dsync-" + tag());
    idp.setProviderId("oidc");
    idp.setEnabled(true);
    idp.setConfig(
        Map.of(
            "home.idp.discovery.org", withSsoInternal,
            "clientId", "c",
            "clientSecret", "s",
            "authorizationUrl", "https://idp.example.com/auth",
            "tokenUrl", "https://idp.example.com/token"));
    keycloak.realms().realm(env.realm()).identityProviders().create(idp).close();
    read(dashboard(admin, env.realm(), "organizations/" + withSso + "/directory").post(), 201);
    assertThat(
        phasetwoOrgs(env.realm(), withSsoInternal + "/scim")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getBoolean("link_idp"),
        is(true));

    // unknown organization and directory
    dashboard(admin, env.realm(), "organizations/org_unknown/directory")
        .post()
        .then()
        .statusCode(404);
    dashboard(admin, env.realm(), "directories/directory_unknown").get().then().statusCode(404);
  }

  @Test
  void permissionsAndIsolation() {
    Env env = environment();
    Env otherEnv = environment();
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Perms " + tag(), null).getString("id");

    // creating needs manage_identity_providers: a Support member (manage-users) is refused
    dashboard(support(env.realm()), env.realm(), "organizations/" + orgId + "/directory")
        .post()
        .then()
        .statusCode(403);
    // the dashboard needs view-realm (every team role has it), organizations view-users
    String connectionsAdmin =
        teamMember(
            env.realm(),
            "view-realm",
            "view-users",
            "view-identity-providers",
            "manage-identity-providers");
    Map<String, Object> d =
        read(
            dashboard(connectionsAdmin, env.realm(), "organizations/" + orgId + "/directory")
                .post(),
            201);
    String id = (String) d.get("id");

    // reading needs view_identity_providers: a Support Viewer has none
    dashboard(supportViewer(env.realm()), env.realm(), "directories/" + id)
        .get()
        .then()
        .statusCode(403);
    read(dashboard(connectionsAdmin, env.realm(), "directories/" + id).get(), 200);

    // a directory id answers only in its own environment
    dashboard(admin, otherEnv.realm(), "directories/" + id).get().then().statusCode(404);
  }

  @Test
  void editsListsAndDeletesADirectory() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Edit dir " + tag(), "example.com").getString("id");
    Map<String, Object> d =
        read(dashboard(admin, env.realm(), "organizations/" + orgId + "/directory").post(), 201);
    String id = (String) d.get("id");
    String base = "directories/" + id;
    assertThat(d.get("email_as_username"), is(true));
    assertThat(d.get("link_idp"), is(false));
    assertThat(d.get("adopt_federated_users"), is(true));
    assertThat(d.get("manage_all_users"), is(false));
    assertThat(d.get("custom_attributes"), is(List.of()));
    assertThat(d.get("user_count"), is(0));
    assertThat(d.get("group_count"), is(0));

    // a switch alone leaves updated_at; name, type, switches and overrides change
    Map<String, Object> same =
        read(dashboard(admin, env.realm(), base).body(Map.of("enabled", true)).patch(), 200);
    assertThat(same.get("updated_at"), is(d.get("updated_at")));
    String enterprise = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";
    Map<String, Object> patch = new LinkedHashMap<>();
    patch.put("name", "Renamed");
    patch.put("type", "okta scim v2.0");
    patch.put("link_idp", true);
    patch.put("adopt_federated_users", false);
    patch.put(
        "custom_attributes",
        List.of(
            Map.of("name", "job_title"),
            Map.of("name", "badge", "path", enterprise + ":employeeNumber")));
    Map<String, Object> edited = read(dashboard(admin, env.realm(), base).body(patch).patch(), 200);
    assertThat(edited.get("name"), is("Renamed"));
    assertThat(edited.get("type"), is("okta scim v2.0"));
    assertThat(edited.get("link_idp"), is(true));
    assertThat(edited.get("adopt_federated_users"), is(false));
    assertThat(edited.get("custom_attributes"), is(patch.get("custom_attributes")));
    JsonPath p2 =
        phasetwoOrgs(env.realm(), internalOrgId(d) + "/scim")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(p2.getBoolean("link_idp"), is(true));
    assertThat(p2.getBoolean("adopt_federated_users"), is(false));
    assertThat(p2.getBoolean("email_as_username"), is(true));

    // invalid fields: 422, each named, nothing changed
    Map<String, Object> bad = new LinkedHashMap<>();
    bad.put("name", " ");
    bad.put("type", "bamboohr");
    bad.put("enabled", "yes");
    bad.put("custom_attributes", "x");
    JsonPath invalid =
        dashboard(admin, env.realm(), base)
            .body(bad)
            .patch()
            .then()
            .statusCode(422)
            .extract()
            .jsonPath();
    assertThat(
        invalid.getList("errors.field"),
        is(List.of("name", "type", "enabled", "custom_attributes")));
    JsonPath noPath =
        dashboard(admin, env.realm(), base)
            .body(Map.of("custom_attributes", List.of(Map.of("name", "not_predefined"))))
            .patch()
            .then()
            .statusCode(422)
            .extract()
            .jsonPath();
    assertThat(noPath.getList("errors.field"), is(List.of("custom_attributes")));
    assertThat(read(dashboard(admin, env.realm(), base).get(), 200), is(edited));

    // two directory users through SCIM, one in a group
    String token =
        (String) read(dashboard(admin, env.realm(), base + "/tokens").post(), 201).get("value");
    String alice = "alice-" + tag() + "@example.com";
    String bob = "bob-" + tag() + "@example.com";
    scim(env, edited, token, "Users")
        .body(scimUser(alice, "Alice", "Engineer", Map.of("employeeNumber", "42")))
        .post()
        .then()
        .statusCode(201);
    scim(env, edited, token, "Users")
        .body(scimUser(bob, "Bob", null, null))
        .post()
        .then()
        .statusCode(201);

    Map<String, Object> page = read(dashboard(admin, env.realm(), base + "/users").get(), 200);
    List<Map<String, Object>> users = data(page);
    assertThat(emails(users), is(List.of(bob, alice)));
    assertThat(page.get("list_metadata"), is(cursors(null, null)));
    String aliceId = (String) users.get(1).get("id");
    String bobId = (String) users.get(0).get("id");
    assertThat(aliceId, matchesPattern("directory_user_[0-9A-HJKMNP-TV-Z]{26}"));
    assertThat(
        users.get(1).get("custom_attributes"), is(Map.of("job_title", "Engineer", "badge", "42")));
    // the dashboard's relative cursors and its filters
    Map<String, Object> first =
        read(
            dashboard(admin, env.realm(), base + "/users")
                .queryParam("limit", 1)
                .queryParam("order", "asc")
                .get(),
            200);
    assertThat(emails(data(first)), is(List.of(alice)));
    assertThat(first.get("list_metadata"), is(cursors(null, aliceId)));
    assertThat(
        emails(
            data(
                read(
                    dashboard(admin, env.realm(), base + "/users")
                        .queryParam("limit", 1)
                        .queryParam("order", "asc")
                        .queryParam("after", aliceId)
                        .get(),
                    200))),
        is(List.of(bob)));
    assertThat(emails(users(admin, env, base, "search", "ALICE-")), is(List.of(alice)));
    assertThat(emails(users(admin, env, base, "search", "bob b")), is(List.of(bob)));
    assertThat(emails(users(admin, env, base, "state", "active")), is(List.of(bob, alice)));
    assertThat(users(admin, env, base, "state", "inactive"), is(List.of()));
    dashboard(admin, env.realm(), base + "/users")
        .queryParam("state", "deleted")
        .get()
        .then()
        .statusCode(422);

    // a group of alice's; groups paged, by member
    scim(env, edited, token, "Groups")
        .body(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                "displayName",
                "Ops",
                "externalId",
                "ops-" + tag(),
                "members",
                List.of(Map.of("value", scimIdOf(env, edited, token, alice)))))
        .post()
        .then()
        .statusCode(201);
    List<Map<String, Object>> groups =
        data(read(dashboard(admin, env.realm(), base + "/groups").get(), 200));
    assertThat(groups.size(), is(1));
    assertThat(groups.get(0).get("name"), is("Ops"));
    assertThat(groups.get(0).get("members"), is(1));
    String opsId = (String) groups.get(0).get("id");
    assertThat(
        data(read(
                dashboard(admin, env.realm(), base + "/groups").queryParam("user", aliceId).get(),
                200))
            .size(),
        is(1));
    assertThat(
        data(
            read(
                dashboard(admin, env.realm(), base + "/groups").queryParam("user", bobId).get(),
                200)),
        is(List.of()));
    assertThat(emails(users(admin, env, base, "group", opsId)), is(List.of(alice)));
    // the Features card's counts
    Map<String, Object> counted = read(dashboard(admin, env.realm(), base).get(), 200);
    assertThat(counted.get("user_count"), is(2));
    assertThat(counted.get("group_count"), is(1));

    // one directory user: the WorkOS fields, its user, SCIM id, groups and the IdP's record
    Map<String, Object> one =
        read(dashboard(admin, env.realm(), base + "/users/" + aliceId).get(), 200);
    assertThat(one.get("object"), is("directory_user"));
    assertThat(one.get("email"), is(alice));
    assertThat((String) one.get("user_id"), matchesPattern("user_[0-9A-HJKMNP-TV-Z]{26}"));
    assertThat((String) one.get("scim_id"), matchesPattern("scim_user_.+"));
    assertThat(
        ((List<?>) one.get("groups")).stream().map(g -> ((Map<?, ?>) g).get("id")).toList(),
        is(List.of(opsId)));
    assertThat(((Map<?, ?>) one.get("raw")).get("userName"), is(alice));
    dashboard(admin, env.realm(), base + "/users/directory_user_unknown")
        .get()
        .then()
        .statusCode(404);

    // the membership rows of the admin UI name the directory; the role is the directory's once it
    // maps a group (D-99); removing a directory-managed member is refused as WorkOS refuses it
    Map<String, Object> managed = member(admin, env, orgId, alice);
    assertThat(managed.get("directory_managed"), is(true));
    assertThat(managed.get("directory_id"), is(id));
    assertThat(managed.get("role_from_directory"), is(false));
    dashboard(admin, env.realm(), base + "/groups/" + opsId + "/role")
        .body(Map.of("role_slug", "member"))
        .put()
        .then()
        .statusCode(200);
    assertThat(member(admin, env, orgId, alice).get("role_from_directory"), is(true));
    List<Map<String, Object>> ofUser =
        data(
            read(
                dashboard(admin, env.realm(), "users/" + one.get("user_id") + "/memberships").get(),
                200));
    assertThat(ofUser.size(), is(1));
    assertThat(ofUser.get(0).get("directory_managed"), is(true));
    assertThat(ofUser.get(0).get("directory_id"), is(id));
    assertThat(ofUser.get(0).get("role_from_directory"), is(true));
    assertThat(
        dashboard(admin, env.realm(), "organizations/" + orgId + "/members/" + managed.get("id"))
            .delete()
            .then()
            .statusCode(422)
            .extract()
            .jsonPath()
            .getString("code"),
        is("organization_membership_directory_managed"));

    // bob deactivated (dsync-inactive-users delete, the default): no longer listed
    scim(env, edited, token, "Users/" + scimIdOf(env, edited, token, bob))
        .body(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                "Operations",
                List.of(Map.of("op", "replace", "value", Map.of("active", false)))))
        .patch()
        .then()
        .statusCode(200);
    assertThat(
        emails(data(read(dashboard(admin, env.realm(), base + "/users").get(), 200))),
        is(List.of(alice)));
    dashboard(admin, env.realm(), base + "/users/" + bobId).get().then().statusCode(404);
    assertThat(read(dashboard(admin, env.realm(), base).get(), 200).get("user_count"), is(1));

    // delete: confirmed only; then the directory, its users and groups are gone, the member stays
    dashboard(admin, env.realm(), base).body(Map.of()).delete().then().statusCode(400);
    dashboard(admin, env.realm(), base)
        .body(Map.of("confirm", DashboardDirectories.DELETE_DIRECTORY))
        .delete()
        .then()
        .statusCode(204);
    dashboard(admin, env.realm(), base).get().then().statusCode(404);
    dashboard(admin, env.realm(), base + "/users").get().then().statusCode(404);
    dashboard(admin, env.realm(), base + "/groups").get().then().statusCode(404);
    dashboard(admin, env.realm(), "organizations/" + orgId + "/directory")
        .get()
        .then()
        .statusCode(404);
    List<Map<String, Object>> members =
        data(
            read(
                workos(env, "user_management/organization_memberships")
                    .queryParam("organization_id", orgId)
                    // bob's membership was deactivated with him
                    .queryParam("statuses", "active,inactive")
                    .get(),
                200));
    assertThat(members.size(), is(2));
    assertThat(
        members.stream().map(m -> m.get("directory_managed")).toList(), is(List.of(false, false)));
    Map<String, Object> unmanaged = member(admin, env, orgId, alice);
    assertThat(unmanaged.get("directory_managed"), is(false));
    assertThat(unmanaged.get("directory_id"), is(nullValue()));
    assertThat(unmanaged.get("role_from_directory"), is(false));
  }

  /** The admin UI's row of this email in the organization's members list. */
  private Map<String, Object> member(String admin, Env env, String orgId, String email) {
    return data(
            read(
                dashboard(admin, env.realm(), "organizations/" + orgId + "/members")
                    .queryParam("search", email)
                    .get(),
                200))
        .stream()
        .filter(m -> email.equals(m.get("email")))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void environmentSettings() {
    Env env = environment();
    String admin = getAdminAccessToken();
    Map<String, Object> s =
        read(dashboard(admin, env.realm(), "directory-sync/settings").get(), 200);
    assertThat(s.get("object"), is("directory_sync_settings"));
    assertThat(s.get("inactive_users"), is("delete"));
    assertThat(s.get("custom_attributes"), is(List.of()));
    assertThat(((Map<?, ?>) s.get("predefined_custom_attributes")).get("job_title"), is("title"));

    Map<String, Object> put = new LinkedHashMap<>();
    put.put("inactive_users", "keep");
    put.put("custom_attributes", List.of(Map.of("name", "department_name")));
    Map<String, Object> set =
        read(dashboard(admin, env.realm(), "directory-sync/settings").body(put).put(), 200);
    assertThat(set.get("inactive_users"), is("keep"));
    assertThat(set.get("custom_attributes"), is(put.get("custom_attributes")));

    // invalid: 422 for each, nothing changed
    Map<String, Object> bad = new LinkedHashMap<>();
    bad.put("inactive_users", "archive");
    bad.put("custom_attributes", List.of(Map.of("name", "not_predefined")));
    JsonPath invalid =
        dashboard(admin, env.realm(), "directory-sync/settings")
            .body(bad)
            .put()
            .then()
            .statusCode(422)
            .extract()
            .jsonPath();
    assertThat(invalid.getList("errors.field"), is(List.of("inactive_users", "custom_attributes")));
    assertThat(read(dashboard(admin, env.realm(), "directory-sync/settings").get(), 200), is(set));

    // the settings at work: the mapping on a new directory user, which stays listed when
    // deactivated
    String orgId = createOrg(admin, env, "Settings " + tag(), "example.com").getString("id");
    Map<String, Object> d =
        read(dashboard(admin, env.realm(), "organizations/" + orgId + "/directory").post(), 201);
    String base = "directories/" + d.get("id");
    String token =
        (String) read(dashboard(admin, env.realm(), base + "/tokens").post(), 201).get("value");
    String carol = "carol-" + tag() + "@example.com";
    scim(env, d, token, "Users")
        .body(scimUser(carol, "Carol", null, Map.of("department", "Sales")))
        .post()
        .then()
        .statusCode(201);
    scim(env, d, token, "Users/" + scimIdOf(env, d, token, carol))
        .body(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                "Operations",
                List.of(Map.of("op", "replace", "path", "active", "value", false))))
        .patch()
        .then()
        .statusCode(200);
    List<Map<String, Object>> inactive = users(admin, env, base, "state", "inactive");
    assertThat(emails(inactive), is(List.of(carol)));
    assertThat(inactive.get(0).get("custom_attributes"), is(Map.of("department_name", "Sales")));

    // null removes the mappings
    Map<String, Object> clear = new LinkedHashMap<>();
    clear.put("custom_attributes", null);
    Map<String, Object> cleared =
        read(dashboard(admin, env.realm(), "directory-sync/settings").body(clear).put(), 200);
    assertThat(cleared.get("custom_attributes"), is(List.of()));
    assertThat(cleared.get("inactive_users"), is("keep"));
  }

  @Test
  void newRoutesPermissionsAndIsolation() {
    Env env = environment();
    Env otherEnv = environment();
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Route perms " + tag(), null).getString("id");
    String id =
        (String)
            read(dashboard(admin, env.realm(), "organizations/" + orgId + "/directory").post(), 201)
                .get("id");
    String base = "directories/" + id;

    // view_identity_providers reads, and cannot change anything
    String viewer = teamMember(env.realm(), "view-realm", "view-users", "view-identity-providers");
    read(dashboard(viewer, env.realm(), base + "/users").get(), 200);
    read(dashboard(viewer, env.realm(), base + "/groups").get(), 200);
    read(dashboard(viewer, env.realm(), "directory-sync/settings").get(), 200);
    dashboard(viewer, env.realm(), base).body(Map.of("name", "x")).patch().then().statusCode(403);
    dashboard(viewer, env.realm(), base)
        .body(Map.of("confirm", DashboardDirectories.DELETE_DIRECTORY))
        .delete()
        .then()
        .statusCode(403);
    dashboard(viewer, env.realm(), "directory-sync/settings")
        .body(Map.of("inactive_users", "keep"))
        .put()
        .then()
        .statusCode(403);
    // a Support Viewer has no view_identity_providers
    for (String path : List.of(base + "/users", base + "/groups", "directory-sync/settings"))
      dashboard(supportViewer(env.realm()), env.realm(), path).get().then().statusCode(403);
    assertThat(
        read(dashboard(admin, env.realm(), "directory-sync/settings").get(), 200)
            .get("inactive_users"),
        is("delete"));

    // a directory answers only in its own environment
    for (String path : List.of(base, base + "/users", base + "/groups"))
      dashboard(admin, otherEnv.realm(), path).get().then().statusCode(404);
    dashboard(admin, otherEnv.realm(), base)
        .body(Map.of("name", "x"))
        .patch()
        .then()
        .statusCode(404);
    dashboard(admin, otherEnv.realm(), base)
        .body(Map.of("confirm", DashboardDirectories.DELETE_DIRECTORY))
        .delete()
        .then()
        .statusCode(404);
    assertThat(read(dashboard(admin, env.realm(), base).get(), 200).get("name"), is(not("x")));
  }

  private List<Map<String, Object>> users(String admin, Env env, String base, String k, Object v) {
    return data(read(dashboard(admin, env.realm(), base + "/users").queryParam(k, v).get(), 200));
  }

  private RequestSpecification scim(Env env, Map<String, Object> d, String token, String path) {
    return workos(env.host(), null, "scim/v2.0/" + d.get("external_key") + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + token);
  }

  /** The SCIM resource id of the directory user with this userName. */
  private String scimIdOf(Env env, Map<String, Object> d, String token, String email) {
    return scim(env, d, token, "Users")
        .queryParam("filter", "userName eq \"" + email + "\"")
        .get()
        .then()
        .statusCode(200)
        .extract()
        .path("Resources[0].id");
  }

  private static Map<String, Object> scimUser(
      String email, String given, String title, Map<String, Object> enterprise) {
    String ext = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";
    Map<String, Object> u = new LinkedHashMap<>();
    u.put(
        "schemas",
        enterprise == null
            ? List.of("urn:ietf:params:scim:schemas:core:2.0:User")
            : List.of("urn:ietf:params:scim:schemas:core:2.0:User", ext));
    u.put("userName", email);
    // an Okta user ID (00u and 17 letters or digits): a test makes its directory an Okta one
    u.put("externalId", String.format("00u%017x", email.hashCode() & 0xffffffffL));
    u.put("name", Map.of("givenName", given, "familyName", given + " B"));
    u.put("emails", List.of(Map.of("value", email, "primary", true)));
    if (title != null) u.put("title", title);
    if (enterprise != null) u.put(ext, enterprise);
    u.put("active", true);
    return u;
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> data(Map<String, Object> page) {
    return (List<Map<String, Object>>) page.get("data");
  }

  private static List<Object> emails(List<Map<String, Object>> users) {
    return users.stream().map(u -> u.get("email")).toList();
  }

  private static Map<String, Object> cursors(Object before, Object after) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("before", before);
    m.put("after", after);
    return m;
  }

  private static Map<String, Object> read(io.restassured.response.Response r, int status) {
    assertThat(r.asString(), r.statusCode(), is(status));
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }

  /** Phase Two's organization ID, the last segment of the directory's Phase Two SCIM URL. */
  private static String internalOrgId(Map<String, Object> d) {
    String url = (String) d.get("phasetwo_scim_url");
    return url.substring(url.lastIndexOf('/') + 1);
  }

  /** Phase Two's organization ID of the organization with this WorkOS id. */
  private String phasetwoOrgIdOf(Env env, String workosId) {
    String externalName =
        dashboard(getAdminAccessToken(), env.realm(), "organizations/" + workosId)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("name");
    List<Map<String, Object>> found =
        phasetwoOrgs(env.realm(), "")
            .queryParam("search", externalName)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .as(new TypeRef<List<Map<String, Object>>>() {});
    return (String) found.get(0).get("id");
  }

  private RequestSpecification phasetwoOrgs(String realm, String path) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/orgs/" + path)
        .contentType("application/json")
        .auth()
        .oauth2(getAdminAccessToken());
  }
}
