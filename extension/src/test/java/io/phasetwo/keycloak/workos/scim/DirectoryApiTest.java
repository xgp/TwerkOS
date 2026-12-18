package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import io.phasetwo.keycloak.workos.resource.dashboard.AbstractDashboardTest;
import io.restassured.common.mapper.TypeRef;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The WorkOS API's directories (Directory Sync plan §6, P4.1) through raw HTTP: {@code GET
 * /directories} with its filters and WorkOS's absolute cursors, {@code GET /directories/{id}} and
 * its 404, as WorkOS answered in a live probe ({@code .dev/captures/dsync/workos-directories.json},
 * D-101); {@code DELETE /directories/{id}} with {@code dsync.deleted}, the directory's rows gone and
 * the memberships kept, no longer directory-managed (§5.5). The directory users' and groups' routes
 * come with P4.2.
 */
class DirectoryApiTest extends AbstractDashboardTest {
  static final List<String> DIRECTORY_KEYS =
      List.of(
          "object",
          "id",
          "organization_id",
          "name",
          "external_key",
          "type",
          "state",
          "created_at",
          "updated_at");

  static final List<String> DELETED_KEYS =
      List.of(
          "object", "id", "organization_id", "name", "type", "state", "created_at", "updated_at");

  static final String UNKNOWN = "directory_01AAAAAAAAAAAAAAAAAAAAAAAA";

  @Test
  void listsAndGetsTheEnvironmentsDirectories() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String domain = "dir-api-" + tag() + ".example.com";
    String org1 = createOrg(admin, env, "Dir API one " + tag(), domain).getString("id");
    String org2 = createOrg(admin, env, "Dir API two " + tag(), null).getString("id");
    Map<String, Object> d1 = directory(admin, env, org1, "Acme Okta", "okta scim v2.0");
    Map<String, Object> d2 = directory(admin, env, org2, "Acme Entra", "azure scim v2.0");
    Object id1 = d1.get("id"), id2 = d2.get("id");
    // another environment's directory is never seen here
    Env other = environment();
    String otherOrg = createOrg(admin, other, "Elsewhere " + tag(), null).getString("id");
    Object elsewhere = directory(admin, other, otherOrg, "Acme Elsewhere", null).get("id");

    Map<String, Object> page = read(workos(env, "directories").get(), 200);
    assertThat(
        List.copyOf(page.keySet()), contains("object", "data", "list_metadata", "listMetadata"));
    List<Map<String, Object>> data = data(page);
    // newest first, in the field order WorkOS answers with
    assertThat(ids(data), contains(id2, id1));
    assertThat(List.copyOf(data.get(0).keySet()), is(DIRECTORY_KEYS));
    assertThat(data.get(0).get("organization_id"), is(org2));
    assertThat(data.get(0).get("name"), is("Acme Entra"));
    assertThat(data.get(0).get("type"), is("azure scim v2.0"));
    assertThat(data.get(0).get("state"), is("unlinked"));
    assertThat(meta(page), is(cursors(null, null)));
    assertThat(page.get("listMetadata"), is(page.get("list_metadata")));

    // get, and WorkOS's 404
    Map<String, Object> one = read(workos(env, "directories/" + id1).get(), 200);
    assertThat(List.copyOf(one.keySet()), is(DIRECTORY_KEYS));
    assertThat(one.get("organization_id"), is(org1));
    assertThat(one.get("external_key"), is(d1.get("external_key")));
    for (Object missing : List.of(UNKNOWN, "nope", elsewhere)) {
      Map<String, Object> nf = read(workos(env, "directories/" + missing).get(), 404);
      assertThat(
          nf,
          is(
              Map.of(
                  "message",
                  "Directory not found: '" + missing + "'.",
                  "code",
                  "entity_not_found",
                  "entity_id",
                  missing)));
    }

    // filters
    assertThat(ids(list(env, "organization_id", org1)), contains(id1));
    assertThat(ids(list(env, "organization_id", "org_01AAAAAAAAAAAAAAAAAAAAAAAA")), is(empty()));
    assertThat(ids(list(env, "organization_id", otherOrg)), is(empty()));
    assertThat(ids(list(env, "search", "okta")), contains(id1));
    assertThat(ids(list(env, "search", "CME ENT")), contains(id2));
    // the type matches too, as on WorkOS ("azure" found a directory named Entra)
    assertThat(ids(list(env, "search", "azure")), contains(id2));
    assertThat(ids(list(env, "search", "acme")), contains(id2, id1));
    assertThat(ids(list(env, "search", "zzzznomatch")), is(empty()));
    assertThat(ids(list(env, "domain", domain.toUpperCase())), contains(id1));
    assertThat(ids(list(env, "domain", "example.com")), is(empty()));

    // WorkOS's absolute cursors: after is newer, before older, whatever the order
    Map<String, Object> first = read(workos(env, "directories").queryParam("limit", 1).get(), 200);
    assertThat(ids(data(first)), contains(id2));
    assertThat(meta(first), is(cursors(id2, null)));
    Map<String, Object> older =
        read(workos(env, "directories").queryParam("before", id2).get(), 200);
    assertThat(ids(data(older)), contains(id1));
    assertThat(meta(older), is(cursors(null, id1)));
    Map<String, Object> newer =
        read(
            workos(env, "directories").queryParam("order", "asc").queryParam("after", id1).get(),
            200);
    assertThat(ids(data(newer)), contains(id2));
    assertThat(meta(newer), is(cursors(id2, null)));
    assertThat(
        ids(data(read(workos(env, "directories").queryParam("order", "asc").get(), 200))),
        contains(id1, id2));
    assertThat(
        ids(data(read(workos(env, "directories").queryParam("after", UNKNOWN).get(), 200))),
        contains(id2, id1));
    assertThat(
        ids(data(read(workos(env, "directories").queryParam("after", "x").get(), 200))),
        is(empty()));
    read(workos(env, "directories").queryParam("limit", 101).get(), 200);
    Map<String, Object> zero = read(workos(env, "directories").queryParam("limit", 0).get(), 422);
    assertThat(zero.get("message"), is("Validation failed"));
    read(workos(env, "directories").queryParam("before", "x").queryParam("after", "y").get(), 422);

    // the API key is required
    workos(env.host(), null, "directories").get().then().statusCode(401);
  }

  @Test
  void aDirectoryMadeElsewhereIsListedWithItsKeys() {
    Env env = environment();
    String name = "Made in Phase Two " + tag();
    String orgId = phaseTwoScim(env.realm(), name);
    List<Map<String, Object>> data = list(env, "search", name);
    assertThat(data.size(), is(1));
    Map<String, Object> d = data.get(0);
    assertThat(List.copyOf(d.keySet()), is(DIRECTORY_KEYS));
    assertThat(d.get("name"), is(name));
    assertThat(d.get("type"), is("generic scim v2.0"));
    // Phase Two's shared secret is a credential: validating, as a directory with a token
    assertThat(d.get("state"), is("validating"));
    assertThat(String.valueOf(d.get("id")).startsWith("directory_"), is(true));
    // the keys were filled once: the same id on the next read, and through the SCIM component
    assertThat(read(workos(env, "directories/" + d.get("id")).get(), 200), is(d));
    assertThat(orgId, not(nullValue()));
  }

  @Test
  void deletingADirectoryKeepsItsMembers() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Dir API delete " + tag(), null).getString("id");
    Map<String, Object> d = directory(admin, env, orgId, "Doomed", "okta scim v2.0");
    String id = (String) d.get("id");
    String token =
        (String)
            read(dashboard(admin, env.realm(), "directories/" + id + "/tokens").post(), 201)
                .get("value");
    String email = "kept-" + tag() + "@example.com";
    String scimUser =
        (String) read(scim(env, d, token, "Users").body(user(email)).post(), 201).get("id");
    read(
        scim(env, d, token, "Groups")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                    "displayName",
                    "Doomed group",
                    "members",
                    List.of(Map.of("value", scimUser))))
            .post(),
        201);
    Map<String, Object> membership = membership(env, orgId);
    assertThat(membership.get("directory_managed"), is(true));
    assertThat(membership.get("status"), is("active"));

    Response deleted = workos(env, "directories/" + id).delete();
    assertThat(deleted.asString(), deleted.statusCode(), is(202));

    // gone from the API and from SCIM
    read(workos(env, "directories/" + id).get(), 404);
    assertThat(ids(list(env, "organization_id", orgId)), is(empty()));
    assertThat(scim(env, d, token, "Users").get().statusCode(), is(404));
    read(workos(env, "directories/" + id).delete(), 404);

    // the member stays, active, no longer directory-managed
    Map<String, Object> after = membership(env, orgId);
    assertThat(after.get("id"), is(membership.get("id")));
    assertThat(after.get("status"), is("active"));
    assertThat(after.get("directory_managed"), is(false));
    assertThat(keycloak.realm(env.realm()).users().searchByUsername(email, true).size(), is(1));

    // dsync.deleted, and no event for the directory's users and groups
    List<Map<String, Object>> events =
        events(env, "dsync.deleted", "dsync.user.deleted", "dsync.group.deleted");
    assertThat(events.size(), is(1));
    Map<String, Object> data = dataOf(events.get(0));
    assertThat(events.get(0).get("event"), is("dsync.deleted"));
    assertThat(List.copyOf(data.keySet()), is(DELETED_KEYS));
    assertThat(data.get("id"), is(id));
    assertThat(data.get("organization_id"), is(orgId));
    assertThat(data.get("name"), is("Doomed"));
    assertThat(data.get("type"), is("okta scim v2.0"));
    assertThat(data.get("state"), is("deleting"));
    List<Map<String, Object>> updates = events(env, "organization_membership.updated");
    assertThat(
        updates.stream().map(e -> dataOf(e).get("directory_managed")).toList(), hasItem(false));

    // the organization can have a directory again, with a new id and key
    Map<String, Object> again = directory(admin, env, orgId, "Again", null);
    assertThat(again.get("id"), not(is(id)));
    assertThat(ids(list(env, "organization_id", orgId)), contains(again.get("id")));
  }

  // helpers

  private List<Map<String, Object>> list(Env env, String param, Object value) {
    return data(read(workos(env, "directories").queryParam(param, value).get(), 200));
  }

  private Map<String, Object> membership(Env env, String orgId) {
    List<Map<String, Object>> data =
        data(
            read(
                workos(env, "user_management/organization_memberships")
                    .queryParam("organization_id", orgId)
                    .get(),
                200));
    assertThat(data.size(), is(1));
    return data.get(0);
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> events(Env env, String... names) {
    return (List<Map<String, Object>>)
        read(
                workos(env, "events")
                    .queryParam("events", (Object[]) names)
                    .queryParam("limit", 100)
                    .get(),
                200)
            .get("data");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> dataOf(Map<String, Object> event) {
    return (Map<String, Object>) event.get("data");
  }

  private RequestSpecification scim(Env env, Map<String, Object> d, String token, String path) {
    return workos(env.host(), null, "scim/v2.0/" + d.get("external_key") + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + token);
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
        Map.of("givenName", "Kept", "familyName", "Member"),
        "emails",
        List.of(Map.of("value", email, "primary", true)),
        "active",
        true);
  }

  private Map<String, Object> directory(
      String admin, Env env, String orgId, String name, String type) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("name", name);
    if (type != null) body.put("type", type);
    return read(
        dashboard(admin, env.realm(), "organizations/" + orgId + "/directory").body(body).post(),
        201);
  }

  /** An organization with a SCIM configuration made through Phase Two's orgs API; its ID. */
  private String phaseTwoScim(String realm, String name) {
    String location =
        orgs(realm, "")
            .body(Map.of("name", name))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .header("Location");
    String orgId = location.substring(location.lastIndexOf('/') + 1);
    orgs(realm, orgId + "/scim")
        .body(
            Map.of(
                "enabled",
                true,
                "email_as_username",
                true,
                "auth",
                Map.of(
                    "type",
                    "EXTERNAL_SECRET",
                    "shared_secret",
                    "a-shared-secret-for-the-directory-api-test")))
        .post()
        .then()
        .statusCode(201);
    return orgId;
  }

  private RequestSpecification orgs(String realm, String path) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/orgs/" + path)
        .contentType("application/json")
        .auth()
        .oauth2(getAdminAccessToken());
  }

  private static Map<String, Object> read(Response r, int status) {
    assertThat(r.asString(), r.statusCode(), is(status));
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> data(Map<String, Object> page) {
    return (List<Map<String, Object>>) page.get("data");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> meta(Map<String, Object> page) {
    return (Map<String, Object>) page.get("list_metadata");
  }

  private static Map<String, Object> cursors(Object before, Object after) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("before", before);
    m.put("after", after);
    return m;
  }

  private static List<Object> ids(List<Map<String, Object>> data) {
    return data.stream().map(m -> m.get("id")).toList();
  }
}
