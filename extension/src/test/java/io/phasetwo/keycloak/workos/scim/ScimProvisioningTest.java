package io.phasetwo.keycloak.workos.scim;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.resource.dashboard.AbstractDashboardTest;
import io.phasetwo.keycloak.workos.util.Json;
import io.restassured.common.mapper.TypeRef;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.UserRepresentation;

/**
 * SCIM user writes (Directory Sync plan §5.3.3, D-93): what the IdPs send, replayed from {@code
 * .dev/captures/dsync/}, is answered as WorkOS answered it. Only what Metatavu stores reaches the
 * Keycloak user, and never {@code active} (D-3); {@code externalId} is TwerkOS's: filtered from the
 * directory user, unique per directory, a GUID for an {@code azure scim v2.0} directory.
 */
class ScimProvisioningTest extends AbstractDashboardTest {
  static final String ENTRA_OBJECT_ID = "7e044acb-b0fb-4f2d-9e96-87170dbe1bb9";

  record Dir(Env env, String orgId, String key, String token) {}

  @Test
  void entraIdsCapturedRequestsAreAnsweredAsWorkOSAnswered() throws Exception {
    Dir d = directory("azure scim v2.0");

    // Entra ID's default mapping (externalId <- mailNickname): WorkOS's 400
    Response refused = scim(d, "Users").body(entra("provision on demand with Entra")).post();
    assertThat(refused.asString(), refused.statusCode(), is(400));
    assertThat(refused.path("scimType"), is("invalidValue"));
    assertThat(refused.path("detail"), is(ScimUsers.AZURE_GUID_DETAIL));
    assertThat(users(d).searchByUsername("alice@example.com", true), is(empty()));

    // remapped to the object ID: created
    Response created = scim(d, "Users").body(entra("same, after remapping")).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    String id = created.path("id");
    assertThat(id, startsWith("scim_user_"));
    String userId = userId(d, "alice@example.com");

    // title and the enterprise extension's department: Metatavu alone answers 400
    Response patched = scim(d, "Users/" + id).body(entra("set jobTitle and department")).patch();
    assertThat(patched.asString(), patched.statusCode(), is(200));
    assertThat(patched.path("id"), is(id));

    // Okta and Entra ID look the user up by externalId before writing (Metatavu answers 500)
    Response filtered = byExternalId(d, ENTRA_OBJECT_ID);
    assertThat(filtered.asString(), filtered.statusCode(), is(200));
    assertThat(filtered.path("totalResults"), is(1));
    assertThat(filtered.path("Resources[0].id"), is(id));
    assertThat(byExternalId(d, "alice").path("totalResults"), is(0));

    // one capitalised operation per attribute: the name reaches the Keycloak user
    Response renamed =
        scim(d, "Users/" + id).body(patch(op("Replace", "name.givenName", "Alicia"))).patch();
    assertThat(renamed.asString(), renamed.statusCode(), is(200));
    assertThat(users(d).get(userId).toRepresentation().getFirstName(), is("Alicia"));

    // externalId changed by PATCH: the filter follows the IdP's view
    String newObjectId = "0b5f7e8a-3c1d-4e2f-9a6b-7c8d9e0f1a2b";
    scim(d, "Users/" + id)
        .body(patch(op("Replace", "externalId", newObjectId)))
        .patch()
        .then()
        .statusCode(200);
    assertThat(byExternalId(d, newObjectId).path("Resources[0].id"), is(id));
    assertThat(byExternalId(d, ENTRA_OBJECT_ID).path("totalResults"), is(0));
    // ... and must stay a GUID
    Response notGuid =
        scim(d, "Users/" + id).body(patch(op("Replace", "externalId", "alice"))).patch();
    assertThat(notGuid.statusCode(), is(400));
    assertThat(notGuid.path("detail"), is(ScimUsers.AZURE_GUID_DETAIL));

    // the app assignment removed ("False" as a string): the Keycloak user stays enabled (D-3)
    Response deactivated =
        scim(d, "Users/" + id).body(entra("remove the user's app assignment")).patch();
    assertThat(deactivated.asString(), deactivated.statusCode(), is(200));
    assertThat(users(d).get(userId).toRepresentation().isEnabled(), is(true));
  }

  @Test
  void externalIdIsUniqueAndPutKeepsTheKeycloakUsersEnabledFlag() {
    Dir d = directory("generic scim v2.0");
    Response a = scim(d, "Users").body(user("a@example.com", "ext-1")).post();
    assertThat(a.asString(), a.statusCode(), is(201));

    // a second user with the same externalId: refused before Phase Two creates anything
    Response dup = scim(d, "Users").body(user("b@example.com", "ext-1")).post();
    assertThat(dup.asString(), dup.statusCode(), is(409));
    assertThat(dup.path("scimType"), is("uniqueness"));
    assertThat(dup.path("schemas"), hasItem("urn:ietf:params:scim:api:messages:2.0:Error"));
    assertThat(users(d).searchByUsername("b@example.com", true), is(empty()));

    Response b = scim(d, "Users").body(user("b@example.com", "ext-2")).post();
    assertThat(b.statusCode(), is(201));
    String bId = b.path("id");
    String bUserId = userId(d, "b@example.com");
    scim(d, "Users/" + bId).body(user("b@example.com", "ext-1")).put().then().statusCode(409);
    // the same externalId on the user that has it is no conflict
    scim(d, "Users/" + bId).body(user("b@example.com", "ext-2")).put().then().statusCode(200);

    // Okta's full PUT echoes id, meta and groups; active false leaves the Keycloak user enabled
    Map<String, Object> put = new LinkedHashMap<>(user("b@example.com", "ext-3"));
    put.put("id", bId);
    put.put("meta", Map.of("resourceType", "User"));
    put.put("groups", List.of());
    put.put("active", false);
    put.put("title", "Engineer");
    Response replaced = scim(d, "Users/" + bId).body(put).put();
    assertThat(replaced.asString(), replaced.statusCode(), is(200));
    assertThat(users(d).get(bUserId).toRepresentation().isEnabled(), is(true));
    assertThat(byExternalId(d, "ext-3").path("Resources[0].id"), is(bId));
    assertThat(byExternalId(d, "ext-2").path("totalResults"), is(0));

    // an operator's disable is not undone by the IdP's next PUT
    UserRepresentation rep = users(d).get(bUserId).toRepresentation();
    rep.setEnabled(false);
    users(d).get(bUserId).update(rep);
    scim(d, "Users/" + bId).body(user("b@example.com", "ext-3")).put().then().statusCode(200);
    assertThat(users(d).get(bUserId).toRepresentation().isEnabled(), is(false));
    rep.setEnabled(true);
    users(d).get(bUserId).update(rep);

    // Okta's pathless replace: the name reaches Keycloak, active does not
    Response pathless =
        scim(d, "Users/" + bId)
            .body(
                patch(
                    op(
                        "replace",
                        null,
                        Map.of("name", Map.of("givenName", "Bea"), "active", false))))
            .patch();
    assertThat(pathless.asString(), pathless.statusCode(), is(200));
    UserRepresentation after = users(d).get(bUserId).toRepresentation();
    assertThat(after.getFirstName(), is("Bea"));
    assertThat(after.isEnabled(), is(true));

    // a PATCH Metatavu would refuse whole: only RAW changes, and the answer is the user
    Response rawOnly =
        scim(d, "Users/" + bId)
            .body(
                patch(
                    op("add", "displayName", "Bea B"),
                    op("add", "phoneNumbers[type eq \"work\"].value", "+1 555 0100")))
            .patch();
    assertThat(rawOnly.asString(), rawOnly.statusCode(), is(200));
    assertThat(rawOnly.path("id"), is(bId));
    // a PATCH that does not parse: SCIM's 400
    Response bad =
        scim(d, "Users/" + bId).body(patch(op("replace", "emails[type eq]", "x"))).patch();
    assertThat(bad.statusCode(), is(400));
    assertThat(bad.path("schemas"), hasItem("urn:ietf:params:scim:api:messages:2.0:Error"));
  }

  // helpers

  private Dir directory(String type) {
    Env env = environment();
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Provisioning " + tag(), null).getString("id");
    Map<String, Object> d =
        read(
            dashboard(admin, env.realm(), "organizations/" + orgId + "/directory")
                .body(Map.of("name", "Provisioning", "type", type))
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

  private Response byExternalId(Dir d, String externalId) {
    return scim(d, "Users").queryParam("filter", "externalId eq \"" + externalId + "\"").get();
  }

  private org.keycloak.admin.client.resource.UsersResource users(Dir d) {
    return keycloak.realm(d.env().realm()).users();
  }

  private String userId(Dir d, String username) {
    return users(d).searchByUsername(username, true).get(0).getId();
  }

  /** The body of the captured Entra ID request whose step starts with {@code step}. */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> entra(String step) throws Exception {
    Map<String, Object> capture =
        Json.read(
            Files.readString(Path.of("..", ".dev", "captures", "dsync", "entra-to-workos.json")));
    for (Object r : (List<Object>) capture.get("requests")) {
      Map<String, Object> req = (Map<String, Object>) r;
      if (((String) req.get("step")).startsWith(step)) {
        return (Map<String, Object>) req.get("body");
      }
    }
    throw new IllegalArgumentException("No captured step " + step);
  }

  private static Map<String, Object> user(String email, String externalId) {
    return Map.of(
        "schemas",
        List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
        "userName",
        email,
        "externalId",
        externalId,
        "name",
        Map.of("givenName", "Pro", "familyName", "Visioned"),
        "emails",
        List.of(Map.of("value", email, "primary", true)),
        "active",
        true);
  }

  private static Map<String, Object> patch(Map<?, ?>... ops) {
    return Map.of(
        "schemas", List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
        "Operations", List.of(ops));
  }

  private static Map<String, Object> op(String op, String path, Object value) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("op", op);
    if (path != null) m.put("path", path);
    m.put("value", value);
    return m;
  }

  private static Map<String, Object> read(Response r, int status) {
    assertThat(r.asString(), r.statusCode(), is(status));
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }
}
