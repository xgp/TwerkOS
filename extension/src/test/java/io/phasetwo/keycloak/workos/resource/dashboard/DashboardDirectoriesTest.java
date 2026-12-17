package io.phasetwo.keycloak.workos.resource.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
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
