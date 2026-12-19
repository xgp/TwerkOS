package io.phasetwo.keycloak.workos.scim;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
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
 * Keycloak user, and never {@code active}, which acts on the directory user and its membership
 * (D-3); {@code externalId} is TwerkOS's: filtered from the directory user, not unique (D-94), a
 * GUID for an {@code azure scim v2.0} directory.
 */
class ScimProvisioningTest extends AbstractDashboardTest {
  static final String ENTRA_OBJECT_ID = "7e044acb-b0fb-4f2d-9e96-87170dbe1bb9";

  record Dir(Env env, String orgId, String key, String token, String id) {}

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

    // the app assignment removed ("False" as a string): the Keycloak user stays enabled, the
    // membership is inactive, SCIM shows active false (D-3)
    Response deactivated =
        scim(d, "Users/" + id).body(entra("remove the user's app assignment")).patch();
    assertThat(deactivated.asString(), deactivated.statusCode(), is(200));
    assertThat(deactivated.path("active"), is(false));
    assertThat(users(d).get(userId).toRepresentation().isEnabled(), is(true));
    assertThat(membershipStatus(d, "alice@example.com"), is("inactive"));

    // back in scope ("True", same SCIM id): reactivated (WorkOS: a new directory user)
    Response back = scim(d, "Users/" + id).body(entra("group on demand: Alice back")).patch();
    assertThat(back.asString(), back.statusCode(), is(200));
    assertThat(back.path("id"), is(id));
    assertThat(back.path("active"), is(true));
    assertThat(membershipStatus(d, "alice@example.com"), is("active"));
  }

  /**
   * D-3 and what WorkOS does across a user's life ({@code workos-user-lifecycle.json}, D-94):
   * deactivation keeps the SCIM resource with {@code active: false} and answers a create for the
   * same user with 409; {@code DELETE} makes the resource 404 and a create after it a new resource.
   * The membership follows, the Keycloak user stays. A generic directory's rules: an Okta
   * directory's deactivation is a removal ({@link #anOktaDirectorysDeactivationRemovesTheScimUser}).
   */
  @Test
  void deactivationAndDeleteActOnTheDirectoryUserAndMembership() {
    Dir d = directory("generic scim v2.0");
    Response a = scim(d, "Users").body(user("life@example.com", "00ulifecycleUSER0001")).post();
    assertThat(a.asString(), a.statusCode(), is(201));
    String id = a.path("id");
    String userId = userId(d, "life@example.com");
    assertThat(a.path("active"), is(true));
    assertThat(membershipStatus(d, "life@example.com"), is("active"));

    // Okta's deactivation: a pathless replace of {active: false}
    Response off =
        scim(d, "Users/" + id).body(patch(op("replace", null, Map.of("active", false)))).patch();
    assertThat(off.asString(), off.statusCode(), is(200));
    assertThat(off.path("active"), is(false));
    Response found = scim(d, "Users/" + id).get();
    assertThat(found.statusCode(), is(200));
    assertThat(found.path("active"), is(false));
    Response byName =
        scim(d, "Users").queryParam("filter", "userName eq \"life@example.com\"").get();
    assertThat(byName.path("Resources[0].id"), is(id));
    assertThat(byName.path("Resources[0].active"), is(false));
    assertThat(membershipStatus(d, "life@example.com"), is("inactive"));
    assertThat(users(d).get(userId).toRepresentation().isEnabled(), is(true));
    // a create for the same user is a 409, as on WorkOS
    scim(d, "Users")
        .body(user("life@example.com", "00ulifecycleUSER0001"))
        .post()
        .then()
        .statusCode(409);

    Response on = scim(d, "Users/" + id).body(patch(op("replace", "active", true))).patch();
    assertThat(on.asString(), on.statusCode(), is(200));
    assertThat(on.path("active"), is(true));
    assertThat(membershipStatus(d, "life@example.com"), is("active"));

    // DELETE: 404 after, gone from lists and filters; the membership stays, inactive
    scim(d, "Users/" + id).delete().then().statusCode(204);
    scim(d, "Users/" + id).get().then().statusCode(404);
    scim(d, "Users/" + userId).get().then().statusCode(404);
    scim(d, "Users/" + id)
        .body(patch(op("replace", "active", true)))
        .patch()
        .then()
        .statusCode(404);
    scim(d, "Users/" + id).delete().then().statusCode(404);
    assertThat(scim(d, "Users").get().path("Resources.id"), not(hasItem(id)));
    assertThat(byExternalId(d, "00ulifecycleUSER0001").path("totalResults"), is(0));
    assertThat(membershipStatus(d, "life@example.com"), is("inactive"));
    assertThat(users(d).get(userId).toRepresentation().isEnabled(), is(true));

    // a create after DELETE: a new SCIM resource for the same Keycloak user, membership active
    Map<String, Object> again =
        new LinkedHashMap<>(user("life@example.com", "00ulifecycleUSER0001"));
    again.put("name", Map.of("givenName", "Re", "familyName", "Created"));
    Response recreated = scim(d, "Users").body(again).post();
    assertThat(recreated.asString(), recreated.statusCode(), is(201));
    String newId = recreated.path("id");
    assertThat(newId, startsWith("scim_user_"));
    assertThat(newId, not(is(id)));
    assertThat(recreated.header("Location"), endsWith("/Users/" + newId));
    assertThat(recreated.path("active"), is(true));
    assertThat(userId(d, "life@example.com"), is(userId));
    assertThat(users(d).get(userId).toRepresentation().getFirstName(), is("Re"));
    assertThat(membershipStatus(d, "life@example.com"), is("active"));
    scim(d, "Users/" + newId).get().then().statusCode(200);
    scim(d, "Users/" + id).get().then().statusCode(404);
    assertThat(byExternalId(d, "00ulifecycleUSER0001").path("Resources.id"), is(List.of(newId)));
  }

  /**
   * An Okta directory's deactivation removes the SCIM user as {@code DELETE} does ({@code
   * workos-deactivated-reads.json}, {@code workos-okta-deactivation.json}, D-114, D-115), by a
   * pathless PATCH, a PATCH of {@code active} or a PUT, and with {@code dsync-inactive-users = keep}
   * too: 200 with {@code active: false}, then 404, filters empty, a reactivation 404, out of its
   * groups, the directory user gone from the API, the membership inactive and the Keycloak user
   * enabled. A create after it is a new SCIM user and directory user, in no group.
   */
  @Test
  void anOktaDirectorysDeactivationRemovesTheScimUser() {
    Dir d = directory("okta scim v2.0");
    admin(d.env().realm(), "config")
        .body(Map.of("config", Map.of("dsync-inactive-users", "keep")))
        .put()
        .then()
        .statusCode(204);
    int n = 0;
    for (String way : List.of("pathless PATCH", "PATCH active", "PUT")) {
      String email = "okta-off-" + (++n) + "@example.com";
      String ext = String.format("00uoktaoff%010d", n);
      Response c = scim(d, "Users").body(user(email, ext)).post();
      assertThat(c.asString(), c.statusCode(), is(201));
      String id = c.path("id");
      String userId = userId(d, email);
      String directoryUserId = (String) directoryUser(d, ext).get("id");
      Response g =
          scim(d, "Groups")
              .body(
                  Map.of(
                      "schemas",
                      List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                      "displayName",
                      "Okta off " + n,
                      "members",
                      List.of(Map.of("value", id))))
              .post();
      assertThat(g.asString(), g.statusCode(), is(201));
      String groupId = g.path("id");

      Response off =
          switch (way) {
            case "pathless PATCH" ->
                scim(d, "Users/" + id)
                    .body(patch(op("replace", null, Map.of("active", false))))
                    .patch();
            case "PATCH active" ->
                scim(d, "Users/" + id).body(patch(op("replace", "active", false))).patch();
            default -> scim(d, "Users/" + id).body(with(user(email, ext), "active", false)).put();
          };
      assertThat(way + ": " + off.asString(), off.statusCode(), is(200));
      assertThat(way, off.path("id"), is(id));
      assertThat(way, off.path("active"), is(false));
      assertThat(way, scim(d, "Users/" + id).get().statusCode(), is(404));
      assertThat(
          way,
          scim(d, "Users")
              .queryParam("filter", "userName eq \"" + email + "\"")
              .get()
              .path("totalResults"),
          is(0));
      assertThat(way, byExternalId(d, ext).path("totalResults"), is(0));
      assertThat(
          way,
          scim(d, "Users/" + id).body(patch(op("replace", "active", true))).patch().statusCode(),
          is(404));
      assertThat(way, scim(d, "Groups/" + groupId).get().path("members"), is(empty()));
      assertThat(
          way, workos(d.env(), "directory_users/" + directoryUserId).get().statusCode(), is(404));
      assertThat(way, membershipStatus(d, email), is("inactive"));
      assertThat(way, users(d).get(userId).toRepresentation().isEnabled(), is(true));

      // Okta's reassignment: a new SCIM user and directory user for the same Keycloak user
      Response again = scim(d, "Users").body(user(email, ext)).post();
      assertThat(way + ": " + again.asString(), again.statusCode(), is(201));
      assertThat(way, again.path("id"), not(is(id)));
      assertThat(way, again.path("active"), is(true));
      assertThat(way, userId(d, email), is(userId));
      assertThat(way, directoryUser(d, ext).get("id"), not(is(directoryUserId)));
      assertThat(way, membershipStatus(d, email), is("active"));
      assertThat(way, scim(d, "Groups/" + groupId).get().path("members"), is(empty()));
    }
  }

  /**
   * An Azure directory's create naming an existing SCIM user by {@code externalId} is a PUT to that
   * user ({@code workos-azure-reactivation.json}, D-116): 201 with the same SCIM id and the create's
   * body. A deactivated user is reactivated, as a new directory user back in its groups; an active
   * one updated. A create with a new {@code externalId} still meets the {@code userName} rule's 409.
   */
  @Test
  void anAzureCreateNamingAUsersExternalIdReplacesThatUser() {
    Dir d = directory("azure scim v2.0");
    String guidA = "1a2b3c4d-0000-4000-a000-00000000000a";
    String guidB = "1a2b3c4d-0000-4000-a000-00000000000b";
    Response a = scim(d, "Users").body(user("azure-a@example.com", guidA)).post();
    assertThat(a.asString(), a.statusCode(), is(201));
    String id = a.path("id");
    String userId = userId(d, "azure-a@example.com");
    Response b = scim(d, "Users").body(user("azure-b@example.com", guidB)).post();
    assertThat(b.asString(), b.statusCode(), is(201));
    Response g =
        scim(d, "Groups")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                    "displayName",
                    "Azure group",
                    "externalId",
                    "1a2b3c4d-0000-4000-a000-0000000000ff",
                    "members",
                    List.of(Map.of("value", id), Map.of("value", (String) b.path("id")))))
            .post();
    assertThat(g.asString(), g.statusCode(), is(201));
    String groupId = g.path("id");
    String first = (String) directoryUser(d, guidA).get("id");

    // Entra ID's deactivation
    Response off = scim(d, "Users/" + id).body(patch(op("Replace", "active", "False"))).patch();
    assertThat(off.asString(), off.statusCode(), is(200));
    assertThat(membershipStatus(d, "azure-a@example.com"), is("inactive"));

    // another externalId: the deactivated user's userName is taken, as on a generic directory
    refused(
        scim(d, "Users")
            .body(user("azure-a@example.com", "1a2b3c4d-0000-4000-a000-0000000000aa"))
            .post(),
        409,
        "uniqueness",
        "Another user already exists with this username 'azure-a@example.com'");

    // the same externalId, userName in another case, a new name: the user, reactivated
    Map<String, Object> again =
        with(user("AZURE-A@EXAMPLE.COM", guidA), "name", Map.of("givenName", "Second"));
    Response back = scim(d, "Users").body(again).post();
    assertThat(back.asString(), back.statusCode(), is(201));
    assertThat(back.path("id"), is(id));
    assertThat(back.header("Location"), endsWith("/Users/" + id));
    assertThat(back.path("active"), is(true));
    assertThat(back.path("userName"), is("AZURE-A@EXAMPLE.COM"));
    assertThat(back.path("name.givenName"), is("Second"));
    assertThat(userId(d, "azure-a@example.com"), is(userId));
    assertThat(membershipStatus(d, "azure-a@example.com"), is("active"));
    Map<String, Object> second = directoryUser(d, guidA);
    assertThat(second.get("id"), not(is(first)));
    assertThat(second.get("first_name"), is("Second"));
    assertThat(scim(d, "Groups/" + groupId).get().path("members.value"), hasItem(id));
    assertThat(byExternalId(d, guidA).path("Resources.id"), is(List.of(id)));

    // while active, a create with its externalId and another userName: updated in place
    Response renamed = scim(d, "Users").body(user("azure-c@example.com", guidA)).post();
    assertThat(renamed.asString(), renamed.statusCode(), is(201));
    assertThat(renamed.path("id"), is(id));
    assertThat(renamed.path("userName"), is("azure-c@example.com"));
    Map<String, Object> third = directoryUser(d, guidA);
    assertThat(third.get("id"), is(second.get("id")));
    assertThat(third.get("email"), is("azure-c@example.com"));
    assertThat(scim(d, "Users").get().path("totalResults"), is(2));

    // a create with active false for the deactivated user: it stays deactivated
    scim(d, "Users/" + id)
        .body(patch(op("Replace", "active", "False")))
        .patch()
        .then()
        .statusCode(200);
    Response stillOff =
        scim(d, "Users").body(with(user("azure-c@example.com", guidA), "active", false)).post();
    assertThat(stillOff.asString(), stillOff.statusCode(), is(201));
    assertThat(stillOff.path("id"), is(id));
    assertThat(stillOff.path("active"), is(false));
    assertThat(membershipStatus(d, "azure-c@example.com"), is("inactive"));
  }

  /**
   * The IdP's own user ID as {@code externalId} ({@code workos-okta-external-id.json}, D-113): an
   * Okta directory takes only {@code 00u} and 17 letters or digits, an Azure one only a GUID, and
   * both refuse a write without one, on create, PUT and PATCH, with WorkOS's 400. A generic
   * directory takes anything, or nothing.
   */
  @Test
  void oktaAndAzureDirectoriesRequireTheirIdpsUserId() {
    Dir okta = directory("okta scim v2.0");
    String valid = "00uAbc123def456GHI78";
    Map<String, Object> body = user("okta-id@example.com", valid);
    Map<String, Object> absent = new LinkedHashMap<>(body);
    absent.remove("externalId");
    for (Map<String, Object> bad :
        List.of(
            absent,
            with(body, "externalId", ""),
            with(body, "externalId", "00uAbc123def456GHI7"), // 19 characters
            with(body, "externalId", "00uAbc123def456GHI789"), // 21
            with(body, "externalId", "00UAbc123def456GHI78"), // upper-case prefix
            with(body, "externalId", "0oaAbc123def456GHI78"), // an app's ID
            with(body, "externalId", "00uAbc123def456GHI7-"),
            with(body, "externalId", "okta-id@example.com"))) {
      refused(
          scim(okta, "Users").body(bad).post(), 400, "invalidValue", ScimUsers.OKTA_USER_ID_DETAIL);
    }
    assertThat(users(okta).searchByUsername("okta-id@example.com", true), is(empty()));

    Response created = scim(okta, "Users").body(body).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    String id = created.path("id");
    assertThat(directoryUser(okta, valid).get("email"), is("okta-id@example.com"));
    refused(
        scim(okta, "Users/" + id).body(with(body, "externalId", "not-okta")).put(),
        400,
        "invalidValue",
        ScimUsers.OKTA_USER_ID_DETAIL);
    refused(
        scim(okta, "Users/" + id).body(absent).put(),
        400,
        "invalidValue",
        ScimUsers.OKTA_USER_ID_DETAIL);
    refused(
        scim(okta, "Users/" + id).body(patch(op("replace", "externalId", "not-okta"))).patch(),
        400,
        "invalidValue",
        ScimUsers.OKTA_USER_ID_DETAIL);
    refused(
        scim(okta, "Users/" + id)
            .body(patch(op("replace", null, Map.of("externalId", "not-okta"))))
            .patch(),
        400,
        "invalidValue",
        ScimUsers.OKTA_USER_ID_DETAIL);
    assertThat(byExternalId(okta, valid).path("Resources.id"), is(List.of(id)));
    // a write that leaves the stored ID alone goes through
    Response off = scim(okta, "Users/" + id).body(patch(op("replace", "active", false))).patch();
    assertThat(off.asString(), off.statusCode(), is(200));

    Dir azure = directory("azure scim v2.0");
    Map<String, Object> entra = new LinkedHashMap<>(user("entra-id@example.com", "x"));
    entra.remove("externalId");
    refused(
        scim(azure, "Users").body(entra).post(), 400, "invalidValue", ScimUsers.AZURE_GUID_DETAIL);
    refused(
        scim(azure, "Users").body(with(entra, "externalId", "")).post(),
        400,
        "invalidValue",
        ScimUsers.AZURE_GUID_DETAIL);
    Response upper =
        scim(azure, "Users")
            .body(with(entra, "externalId", "8F6C2E5A-3B1D-4C7E-9A2F-1D3E5B7C9A0B"))
            .post();
    assertThat(upper.asString(), upper.statusCode(), is(201));

    Dir generic = directory("generic scim v2.0");
    Map<String, Object> plain = new LinkedHashMap<>(user("plain-id@example.com", "x"));
    plain.remove("externalId");
    Response none = scim(generic, "Users").body(plain).post();
    assertThat(none.asString(), none.statusCode(), is(201));
  }

  /** {@code dsync-inactive-users}: checked; {@code keep} deactivates the same way for SCIM. */
  @Test
  void keepIsASettingAndDeactivatesTheSameWay() {
    Dir d = directory("generic scim v2.0");
    admin(d.env().realm(), "config")
        .body(Map.of("config", Map.of("dsync-inactive-users", "archive")))
        .put()
        .then()
        .statusCode(400);
    admin(d.env().realm(), "config")
        .body(Map.of("config", Map.of("dsync-inactive-users", "keep")))
        .put()
        .then()
        .statusCode(204);

    // a create with active false: created, deactivated at once
    Map<String, Object> body = new LinkedHashMap<>(user("kept@example.com", "ext-kept"));
    body.put("active", false);
    Response created = scim(d, "Users").body(body).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    String id = created.path("id");
    assertThat(created.path("active"), is(false));
    assertThat(membershipStatus(d, "kept@example.com"), is("inactive"));
    assertThat(
        users(d).get(userId(d, "kept@example.com")).toRepresentation().isEnabled(), is(true));

    // Okta's full PUT with active true
    Map<String, Object> put = new LinkedHashMap<>(user("kept@example.com", "ext-kept"));
    put.put("id", id);
    Response on = scim(d, "Users/" + id).body(put).put();
    assertThat(on.asString(), on.statusCode(), is(200));
    assertThat(on.path("active"), is(true));
    assertThat(membershipStatus(d, "kept@example.com"), is("active"));
  }

  @Test
  void externalIdIsNotUniqueAndPutKeepsTheKeycloakUsersEnabledFlag() {
    Dir d = directory("generic scim v2.0");
    Response a = scim(d, "Users").body(user("a@example.com", "ext-1")).post();
    assertThat(a.asString(), a.statusCode(), is(201));

    // a second user with the same externalId: WorkOS accepts it (workos-user-lifecycle.json, D-94)
    Response b = scim(d, "Users").body(user("b@example.com", "ext-1")).post();
    assertThat(b.asString(), b.statusCode(), is(201));
    assertThat(byExternalId(d, "ext-1").path("totalResults"), is(2));
    String bId = b.path("id");
    String bUserId = userId(d, "b@example.com");
    scim(d, "Users/" + bId).body(user("b@example.com", "ext-2")).put().then().statusCode(200);
    String aId = a.path("id");
    assertThat(byExternalId(d, "ext-1").path("Resources.id"), is(List.of(aId)));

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

  /**
   * scim-bridge's {@code docs/workos-scim-requirements.md}, users' required attributes and types, as
   * WorkOS answered them ({@code workos-scim-requirements.json}, D-108).
   */
  @Test
  void usersNeedAUserNameAndAnEmailWithTheRightTypes() {
    Dir d = directory("generic scim v2.0");

    // userName: missing, then blank
    Map<String, Object> noUserName = new LinkedHashMap<>(user("nu@example.com", "ext-nu"));
    noUserName.remove("userName");
    refused(
        scim(d, "Users").body(noUserName).post(), 400, "invalidValue", "'userName' is required");
    refused(
        scim(d, "Users").body(with(user("bu@example.com", "ext-bu"), "userName", "  ")).post(),
        400,
        "invalidValue",
        "Required attributes missing: username");

    // no email WorkOS can take: no emails, or only a blank one, and a userName that is not one
    Map<String, Object> noEmails = with(user("x@example.com", "ext-ne"), "userName", "no-email");
    noEmails.remove("emails");
    refused(
        scim(d, "Users").body(noEmails).post(),
        400,
        "invalidValue",
        "Required attributes missing: emails");
    refused(
        scim(d, "Users")
            .body(with(noEmails, "emails", List.of(Map.of("primary", true, "value", "  "))))
            .post(),
        400,
        "invalidValue",
        "Required attributes missing: emails");
    // the refused create left nothing behind: the corrected one is a plain create
    Response held =
        scim(d, "Users")
            .body(
                with(
                    noEmails, "emails", List.of(Map.of("primary", true, "value", "h@example.com"))))
            .post();
    assertThat(held.asString(), held.statusCode(), is(201));

    // no emails and a userName that is an address: accepted, the email taken from the userName
    Map<String, Object> fromUserName = new LinkedHashMap<>(user("un@example.com", "ext-un"));
    fromUserName.remove("emails");
    Response un = scim(d, "Users").body(fromUserName).post();
    assertThat(un.asString(), un.statusCode(), is(201));
    assertThat(directoryUser(d, "ext-un").get("email"), is("un@example.com"));

    // JSON types, before anything else
    refused(
        scim(d, "Users").body(with(user("t1@example.com", "ext-t1"), "active", "true")).post(),
        400,
        "invalidSyntax",
        "'active' is expected boolean, received string");
    refused(
        scim(d, "Users")
            .body(
                with(user("t2@example.com", "ext-t2"), "emails", Map.of("value", "t2@example.com")))
            .post(),
        400,
        "invalidSyntax",
        "'emails' is expected array, received object");
    refused(
        scim(d, "Users")
            .body(
                with(
                    user("t3@example.com", "ext-t3"),
                    "name",
                    Map.of("givenName", 7, "familyName", "x")))
            .post(),
        400,
        "invalidSyntax",
        "'name.givenName' is expected string, received number");

    // a name is not required
    Map<String, Object> noName = new LinkedHashMap<>(user("nn@example.com", "ext-nn"));
    noName.remove("name");
    Response nn = scim(d, "Users").body(noName).post();
    assertThat(nn.asString(), nn.statusCode(), is(201));
    assertThat(directoryUser(d, "ext-nn").get("first_name"), is((Object) null));

    // PUT: active a string, no userName, and no email: WorkOS answers the last as not found
    Response p = scim(d, "Users").body(user("put@example.com", "ext-put")).post();
    assertThat(p.asString(), p.statusCode(), is(201));
    String id = p.path("id");
    refused(
        scim(d, "Users/" + id)
            .body(with(user("put@example.com", "ext-put"), "active", "false"))
            .put(),
        400,
        "invalidSyntax",
        "'active' is expected boolean, received string");
    Map<String, Object> putNoUserName = new LinkedHashMap<>(user("put@example.com", "ext-put"));
    putNoUserName.remove("userName");
    refused(
        scim(d, "Users/" + id).body(putNoUserName).put(),
        400,
        "invalidValue",
        "'userName' is required");
    Response notFound =
        scim(d, "Users/" + id)
            .body(
                with(
                    with(user("put@example.com", "ext-put"), "userName", "put"),
                    "emails",
                    List.of()))
            .put();
    assertThat(notFound.asString(), notFound.statusCode(), is(404));
    assertThat(notFound.path("detail"), is("User '" + id + "' not found"));
    assertThat(scim(d, "Users/" + id).get().path("userName"), is("put@example.com"));
    // the same userName with its email: accepted
    Response renamed =
        scim(d, "Users/" + id)
            .body(with(user("put@example.com", "ext-put"), "userName", "put"))
            .put();
    assertThat(renamed.asString(), renamed.statusCode(), is(200));

    // PATCH: a null value, and emails cleared on a user whose userName is not an address
    refused(
        scim(d, "Users/" + id).body(patch(op("replace", "name.givenName", null))).patch(),
        400,
        "invalidValue",
        "'Operations.0.value' is invalid input");
    refused(
        scim(d, "Users/" + id).body(patch(op("replace", "emails", List.of()))).patch(),
        400,
        "invalidValue",
        "Required attributes missing");
    assertThat(directoryUser(d, "ext-put").get("email"), is("put@example.com"));
  }

  /** WorkOS's choice of the directory user's email (D-108), through SCIM and the WorkOS API. */
  @Test
  void directoryUsersEmailIsWorkOSsChoice() {
    Dir d = directory("generic scim v2.0");
    scim(d, "Users")
        .body(
            with(
                user("bad@example.com", "ext-bad"),
                "emails",
                List.of(Map.of("primary", true, "type", "work", "value", "not-an-address"))))
        .post()
        .then()
        .statusCode(201);
    scim(d, "Users")
        .body(
            with(
                user("nt@example.com", "ext-nt"),
                "emails",
                List.of(Map.of("value", "nt@example.com"))))
        .post()
        .then()
        .statusCode(201);
    scim(d, "Users")
        .body(
            with(
                user("home@example.com", "ext-home"),
                "emails",
                List.of(
                    Map.of("type", "other", "value", "other@example.com"),
                    Map.of("type", "home", "value", "home@example.com"))))
        .post()
        .then()
        .statusCode(201);
    assertThat(directoryUser(d, "ext-bad").get("email"), is((Object) null));
    assertThat(directoryUser(d, "ext-nt").get("email"), is((Object) null));
    assertThat(directoryUser(d, "ext-home").get("email"), is("home@example.com"));
    // lowercased, as WorkOS shows it (D-109)
    scim(d, "Users")
        .body(
            with(
                user("case@example.com", "ext-case"),
                "emails",
                List.of(Map.of("primary", true, "value", "Case.Mixed@Example.COM"))))
        .post()
        .then()
        .statusCode(201);
    assertThat(directoryUser(d, "ext-case").get("email"), is("case.mixed@example.com"));
  }

  /**
   * {@code userName} is unique in the directory case-insensitively, on create, PUT and PATCH;
   * deactivated users keep theirs, deleted ones free it ({@code workos-scim-requirements.json},
   * {@code workos-scim-uniqueness.json}, D-109).
   */
  @Test
  void userNameIsUniqueCaseInsensitively() {
    Dir d = directory("generic scim v2.0");
    String u1 =
        read(
                scim(d, "Users")
                    .body(with(user("u1@example.com", "ext-u1"), "userName", "ACME\\jdoe"))
                    .post(),
                201)
            .get("id")
            .toString();
    refused(
        scim(d, "Users")
            .body(with(user("u2@example.com", "ext-u2"), "userName", "acme\\JDOE"))
            .post(),
        409,
        "uniqueness",
        "Another user already exists with this username 'acme\\JDOE'");
    String u2 =
        read(
                scim(d, "Users")
                    .body(with(user("u2@example.com", "ext-u2"), "userName", "ACME\\other"))
                    .post(),
                201)
            .get("id")
            .toString();
    // PUT and PATCH onto another user's userName
    refused(
        scim(d, "Users/" + u2)
            .body(with(user("u2@example.com", "ext-u2"), "userName", "acme\\JDOE"))
            .put(),
        409,
        "uniqueness",
        "Another user already exists with this username 'acme\\JDOE'");
    refused(
        scim(d, "Users/" + u2).body(patch(op("replace", "userName", "Acme\\Jdoe"))).patch(),
        409,
        "uniqueness",
        "Another user already exists with this username 'Acme\\Jdoe'");
    assertThat(scim(d, "Users/" + u2).get().path("userName"), is("ACME\\other"));
    // the user's own userName in another case is no clash
    Response own =
        scim(d, "Users/" + u2)
            .body(with(user("u2@example.com", "ext-u2"), "userName", "acme\\OTHER"))
            .put();
    assertThat(own.asString(), own.statusCode(), is(200));

    // userName eq finds the IdP's userName in any case, never the email Metatavu stores for a
    // userName that is not an address, as WorkOS answers (workos-username-filter.json, D-126)
    String u5 =
        read(
                scim(d, "Users")
                    .body(with(user("u5@example.com", "ext-u5"), "userName", "JDoe.Filter"))
                    .post(),
                201)
            .get("id")
            .toString();
    for (String v : List.of("JDoe.Filter", "jdoe.filter")) {
      Response byName = byUserName(d, v);
      assertThat(byName.asString(), byName.statusCode(), is(200));
      assertThat(byName.path("totalResults"), is(1));
      assertThat(byName.path("Resources[0].id"), is(u5));
      assertThat(byName.path("Resources[0].userName"), is("JDoe.Filter"));
    }
    assertThat(byUserName(d, "u5@example.com").path("totalResults"), is(0));
    assertThat(byUserName(d, "nobody.filter").path("totalResults"), is(0));

    // a deactivated user keeps its userName
    scim(d, "Users/" + u1)
        .body(patch(op("replace", "active", false)))
        .patch()
        .then()
        .statusCode(200);
    refused(
        scim(d, "Users")
            .body(with(user("u3@example.com", "ext-u3"), "userName", "acme\\jdoe"))
            .post(),
        409,
        "uniqueness",
        "Another user already exists with this username 'acme\\jdoe'");
    // a deactivated user is still found by its userName, inactive, as WorkOS's generic directory
    // answers (workos-deactivated-reads.json); a deleted one is not
    scim(d, "Users/" + u5)
        .body(patch(op("replace", "active", false)))
        .patch()
        .then()
        .statusCode(200);
    assertThat(byUserName(d, "jdoe.filter").path("Resources[0].active"), is(false));
    scim(d, "Users/" + u5).delete().then().statusCode(204);
    assertThat(byUserName(d, "jdoe.filter").path("totalResults"), is(0));
    // a deleted one frees it
    scim(d, "Users/" + u1).delete().then().statusCode(204);
    Response again =
        scim(d, "Users")
            .body(with(user("u4@example.com", "ext-u4"), "userName", "ACME\\jdoe"))
            .post();
    assertThat(again.asString(), again.statusCode(), is(201));
    assertThat(directoryUser(d, "ext-u4").get("email"), is("u4@example.com"));
  }

  /**
   * No two active users of the directory share their email, case-insensitively: WorkOS's chosen
   * email only, on create, PUT, PATCH and reactivation; a deactivated user's email is free ({@code
   * workos-scim-uniqueness.json}, D-109).
   */
  @Test
  void emailIsUniqueAmongActiveUsers() {
    Dir d = directory("generic scim v2.0");
    List<Map<String, Object>> shared =
        List.of(Map.of("primary", true, "value", "shared@example.com"));
    String a =
        read(
                scim(d, "Users")
                    .body(with(user("ma@example.com", "ext-ma"), "emails", shared))
                    .post(),
                201)
            .get("id")
            .toString();
    String taken = "Another user already exists with this email 'shared@example.com'";
    refused(
        scim(d, "Users")
            .body(
                with(
                    user("mb@example.com", "ext-mb"),
                    "emails",
                    List.of(Map.of("primary", true, "value", "Shared@Example.COM"))))
            .post(),
        409,
        "uniqueness",
        taken);
    // the address as userName, with no emails, is the user's email
    Map<String, Object> fromUserName = new LinkedHashMap<>(user("shared@example.com", "ext-mf"));
    fromUserName.remove("emails");
    refused(scim(d, "Users").body(fromUserName).post(), 409, "uniqueness", taken);
    // an email WorkOS does not choose does not count, nor a userName beside another email
    Response second =
        scim(d, "Users")
            .body(
                with(
                    user("me@example.com", "ext-me"),
                    "emails",
                    List.of(
                        Map.of("primary", true, "value", "me@example.com"),
                        Map.of("type", "home", "value", "shared@example.com"))))
            .post();
    assertThat(second.asString(), second.statusCode(), is(201));
    Response asUserName =
        scim(d, "Users")
            .body(with(user("mg@example.com", "ext-mg"), "userName", "shared@example.com"))
            .post();
    assertThat(asUserName.asString(), asUserName.statusCode(), is(201));
    assertThat(directoryUser(d, "ext-mg").get("email"), is("mg@example.com"));

    // PUT and PATCH onto the email
    String dUser =
        read(scim(d, "Users").body(user("md@example.com", "ext-md")).post(), 201)
            .get("id")
            .toString();
    refused(
        scim(d, "Users/" + dUser)
            .body(with(user("md@example.com", "ext-md"), "emails", shared))
            .put(),
        409,
        "uniqueness",
        taken);
    refused(
        scim(d, "Users/" + dUser).body(patch(op("replace", "emails", shared))).patch(),
        409,
        "uniqueness",
        taken);
    assertThat(directoryUser(d, "ext-md").get("email"), is("md@example.com"));

    // deactivated, its email is free; reactivated while another active user has it, refused
    scim(d, "Users/" + a)
        .body(patch(op("replace", "active", false)))
        .patch()
        .then()
        .statusCode(200);
    String c =
        read(
                scim(d, "Users")
                    .body(with(user("mc@example.com", "ext-mc"), "emails", shared))
                    .post(),
                201)
            .get("id")
            .toString();
    assertThat(directoryUser(d, "ext-mc").get("email"), is("shared@example.com"));
    refused(
        scim(d, "Users/" + a).body(patch(op("replace", "active", true))).patch(),
        409,
        "uniqueness",
        taken);
    refused(
        scim(d, "Users/" + a).body(with(user("ma@example.com", "ext-ma"), "emails", shared)).put(),
        409,
        "uniqueness",
        taken);
    assertThat(scim(d, "Users/" + a).get().path("active"), is(false));
    assertThat(membershipStatus(d, "ma@example.com"), is("inactive"));
    // the holder's own write is no clash
    Response self =
        scim(d, "Users/" + c).body(with(user("mc@example.com", "ext-mc"), "emails", shared)).put();
    assertThat(self.asString(), self.statusCode(), is(200));
  }

  /**
   * A create for an address the environment already has (D-112, after WorkOS's Directory
   * Provisioning, which links the directory user to the AuthKit user with that email): taken when
   * the organization already has the user as a member (also a deleted directory's user) or the
   * email is on one of its verified domains; refused otherwise. An adopted user's profile stays
   * theirs: the adopting directory's writes reach only the directory user, unless a directory of the
   * same organization made the user.
   */
  @Test
  void existingUsersAreTakenOnlyByTheirOrganizationOrItsDomain() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    String domain = "b-" + t + ".com";
    String orgA = createOrg(admin, env, "A " + t, null).getString("id");
    String orgB = createOrg(admin, env, "B " + t, domain).getString("id");
    Dir a = directory(env, orgA, "generic scim v2.0");
    Dir b = directory(env, orgB, "generic scim v2.0");

    // a user who signed up, in no organization: refused by A's directory
    String outsider = "own-" + t + "@elsewhere.test";
    String outsiderId = signUp(env, outsider);
    Response refused = scim(a, "Users").body(user(outsider, "ext-own")).post();
    assertThat(refused.asString(), refused.statusCode(), is(409));
    assertThat(keycloakUser(a, outsider).getFirstName(), is("Own"));
    assertThat(memberships(env, outsiderId), is(0));

    // once a member of A, taken: a directory user, directory-managed, the profile untouched
    workos(env, "user_management/organization_memberships")
        .body(Map.of("user_id", outsiderId, "organization_id", orgA))
        .post()
        .then()
        .statusCode(201);
    Map<String, Object> taken = read(scim(a, "Users").body(user(outsider, "ext-own")).post(), 201);
    String scimId = taken.get("id").toString();
    assertThat(scimId, startsWith("scim_user_"));
    assertThat(directoryUser(a, "ext-own").get("first_name"), is("Pro"));
    assertThat(keycloakUser(a, outsider).getFirstName(), is("Own"));
    assertThat(membership(a, outsiderId).path("directory_managed"), is(true));
    read(scim(a, "Users/" + scimId).get(), 200);
    // its writes reach the directory user only
    Map<String, Object> renamed =
        with(user(outsider, "ext-own"), "name", Map.of("givenName", "Idp", "familyName", "Name"));
    read(scim(a, "Users/" + scimId).body(renamed).put(), 200);
    scim(a, "Users/" + scimId)
        .body(patch(op("replace", "name.givenName", "Patched")))
        .patch()
        .then()
        .statusCode(200);
    assertThat(directoryUser(a, "ext-own").get("first_name"), is("Patched"));
    assertThat(keycloakUser(a, outsider).getFirstName(), is("Own"));
    assertThat(keycloakUser(a, outsider).getEmail(), is(outsider));

    // a user on B's verified domain who signed up: taken by B, an active member
    String onDomain = "dom-" + t + "@" + domain;
    String onDomainId = signUp(env, onDomain);
    read(scim(b, "Users").body(user(onDomain, "ext-dom")).post(), 201);
    assertThat(membershipStatus(b, onDomain), is("active"));
    assertThat(membership(b, onDomainId).path("directory_managed"), is(true));
    assertThat(keycloakUser(b, onDomain).getFirstName(), is("Own"));

    // another directory's user on B's domain: B takes it; A, which made it, still owns the profile
    String shared = "both-" + t + "@" + domain;
    String sharedScimA =
        read(scim(a, "Users").body(user(shared, "ext-a")).post(), 201).get("id").toString();
    String sharedScimB =
        read(scim(b, "Users").body(user(shared, "ext-b")).post(), 201).get("id").toString();
    assertThat(sharedScimB, not(is(sharedScimA)));
    assertThat(directoryUser(b, "ext-b").get("email"), is(shared));
    scim(b, "Users/" + sharedScimB)
        .body(patch(op("replace", "name.givenName", "FromB")))
        .patch()
        .then()
        .statusCode(200);
    assertThat(keycloakUser(a, shared).getFirstName(), is("Pro"));
    scim(a, "Users/" + sharedScimA)
        .body(patch(op("replace", "name.givenName", "FromA")))
        .patch()
        .then()
        .statusCode(200);
    assertThat(keycloakUser(a, shared).getFirstName(), is("FromA"));

    // another directory's user outside B's domains: refused by B
    String elsewhere = "else-" + t + "@elsewhere.test";
    String elsewhereScim =
        read(scim(a, "Users").body(user(elsewhere, "ext-else")).post(), 201).get("id").toString();
    Response notB = scim(b, "Users").body(user(elsewhere, "ext-else-b")).post();
    assertThat(notB.asString(), notB.statusCode(), is(409));

    // A's directory deactivates it, is deleted and made again: the new directory takes the user
    // back and owns the profile its organization's directory made
    scim(a, "Users/" + elsewhereScim)
        .body(patch(op("replace", "active", false)))
        .patch()
        .then()
        .statusCode(200);
    // it was pending (made off A's domains), so the deactivation deleted its membership (D-129)
    assertThat(memberships(env, userIdByEmail(env, elsewhere)), is(0));
    assertThat(workos(env, "directories/" + a.id()).delete().statusCode(), is(202));
    Dir again = directory(env, orgA, "generic scim v2.0");
    String back =
        read(scim(again, "Users").body(user(elsewhere, "ext-else")).post(), 201)
            .get("id")
            .toString();
    assertThat(back, not(is(elsewhereScim)));
    // A's directory made it: taken back, pending with an invitation off A's domains (D-128, D-129)
    assertThat(membershipStatus(again, elsewhere), is("pending"));
    scim(again, "Users/" + back)
        .body(patch(op("replace", "name.givenName", "Again")))
        .patch()
        .then()
        .statusCode(200);
    assertThat(keycloakUser(again, elsewhere).getFirstName(), is("Again"));
    // the member A adopted before is taken again, still not owned
    read(scim(again, "Users").body(user(outsider, "ext-own")).post(), 201);
    assertThat(keycloakUser(again, outsider).getFirstName(), is("Own"));
  }

  /**
   * D-128: a new directory user off the organization's verified domains is a pending member with an
   * invitation, as WorkOS's Directory Provisioning does; one on a verified domain an active member.
   * Deactivation and {@code DELETE} revoke the invitation; reactivation and a create after the
   * {@code DELETE} invite again; accepting makes the membership active; a domain verified later
   * activates the member on the next write. The membership API cannot reactivate a pending member.
   */
  @Test
  void usersOffTheVerifiedDomainsArePendingMembersWithAnInvitation() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String t = tag();
    String domain = "v-" + t + ".com";
    String orgId = createOrg(admin, env, "Invited " + t, domain).getString("id");
    Dir d = directory(env, orgId, "generic scim v2.0");

    // on the verified domain: active, no invitation
    String onDomain = "on-" + t + "@" + domain;
    read(scim(d, "Users").body(user(onDomain, "ext-on")).post(), 201);
    assertThat(membershipStatus(d, onDomain), is("active"));
    assertThat(openInvitations(d, onDomain), is(List.of()));

    // off it: the directory user as always, a pending directory-managed membership, an invitation
    String off = "off-" + t + "@elsewhere.test";
    String scimId =
        read(scim(d, "Users").body(user(off, "ext-off")).post(), 201).get("id").toString();
    assertThat(directoryUser(d, "ext-off").get("state"), is("active"));
    assertThat(membershipStatus(d, off), is("pending"));
    String userId = userIdByEmail(env, off);
    Response m = membership(d, userId);
    assertThat(m.path("directory_managed"), is(true));
    String membershipId = m.path("id");
    List<Map<String, Object>> invited = openInvitations(d, off);
    assertThat(invited.size(), is(1));
    assertThat(invited.get(0).get("role_slug"), is("member"));
    assertThat(invited.get(0).get("inviter_user_id"), is((Object) null));
    // not a member for the organization's users, and the membership API cannot reactivate it
    Response orgUsers =
        workos(env, "user_management/users").queryParam("organization_id", orgId).get();
    assertThat(orgUsers.asString(), orgUsers.path("data.email"), not(hasItem(off)));
    Response reactivate =
        workos(env, "user_management/organization_memberships/" + membershipId + "/reactivate")
            .put();
    assertThat(reactivate.asString(), reactivate.statusCode(), is(400));
    assertThat(reactivate.path("code"), is("cannot_reactivate_pending_organization_membership"));

    // deactivated: the membership deleted, its invitation revoked (D-129); reactivated: a new
    // pending membership with a new invitation
    scim(d, "Users/" + scimId)
        .body(patch(op("replace", "active", false)))
        .patch()
        .then()
        .statusCode(200);
    assertThat(memberships(env, userId), is(0));
    assertThat(openInvitations(d, off), is(List.of()));
    assertThat(invitationStates(d, off), is(List.of("revoked")));
    scim(d, "Users/" + scimId)
        .body(patch(op("replace", "active", true)))
        .patch()
        .then()
        .statusCode(200);
    assertThat(membershipStatus(d, off), is("pending"));
    assertThat(membership(d, userId).path("directory_managed"), is(true));
    assertThat(membership(d, userId).path("id"), not(is(membershipId)));
    assertThat(openInvitations(d, off).size(), is(1));

    // DELETE, then a create for the same user: no membership, then pending with a new invitation
    scim(d, "Users/" + scimId).delete().then().statusCode(204);
    assertThat(memberships(env, userId), is(0));
    assertThat(openInvitations(d, off), is(List.of()));
    read(scim(d, "Users").body(user(off, "ext-off")).post(), 201);
    assertThat(membershipStatus(d, off), is("pending"));
    String pendingId = membership(d, userId).path("id");
    List<Map<String, Object>> again = openInvitations(d, off);
    assertThat(again.size(), is(1));

    // accepted: the same membership, active
    Response accepted =
        workos(env, "user_management/invitations/" + again.get(0).get("id") + "/accept").post();
    assertThat(accepted.asString(), accepted.statusCode(), is(200));
    assertThat(membershipStatus(d, off), is("active"));
    assertThat(membership(d, userId).path("id"), is(pendingId));
    // a deactivation now keeps the membership, inactive with the default role, and a reactivation
    // makes it active with the role it had (D-129)
    dashboard(admin, env.realm(), "roles")
        .body(Map.of("name", "admin", "slug", "admin"))
        .post()
        .then()
        .statusCode(201);
    workos(env, "user_management/organization_memberships/" + pendingId)
        .body(Map.of("role_slug", "admin"))
        .put()
        .then()
        .statusCode(200);
    String current = byUserName(d, off).path("Resources[0].id");
    scim(d, "Users/" + current)
        .body(patch(op("replace", "active", false)))
        .patch()
        .then()
        .statusCode(200);
    assertThat(membershipStatus(d, off), is("inactive"));
    assertThat(membership(d, userId).path("role.slug"), is("member"));
    scim(d, "Users/" + current)
        .body(patch(op("replace", "active", true)))
        .patch()
        .then()
        .statusCode(200);
    assertThat(membershipStatus(d, off), is("active"));
    assertThat(membership(d, userId).path("role.slug"), is("admin"));

    // a domain verified later: the pending member becomes active on the next write
    String late = "late-" + t + "@later-" + t + ".com";
    String lateScim =
        read(scim(d, "Users").body(user(late, "ext-late")).post(), 201).get("id").toString();
    assertThat(membershipStatus(d, late), is("pending"));
    workos(env, "organizations/" + orgId)
        .body(
            Map.of(
                "domain_data",
                List.of(
                    Map.of("domain", domain, "state", "verified"),
                    Map.of("domain", "later-" + t + ".com", "state", "verified"))))
        .put()
        .then()
        .statusCode(200);
    scim(d, "Users/" + lateScim)
        .body(patch(op("replace", "name.givenName", "Later")))
        .patch()
        .then()
        .statusCode(200);
    assertThat(membershipStatus(d, late), is("active"));
    assertThat(openInvitations(d, late), is(List.of()));
  }

  // helpers

  /** The WorkOS id of the user with this email. */
  private String userIdByEmail(Env env, String email) {
    return workos(env, "user_management/users")
        .queryParam("email", email)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .path("data[0].id");
  }

  /** The organization's invitations of this email, through the WorkOS API. */
  private List<Map<String, Object>> invitations(Dir d, String email) {
    Response r =
        workos(d.env(), "user_management/invitations")
            .queryParam("organization_id", d.orgId())
            .queryParam("email", email)
            .queryParam("limit", 100)
            .get();
    assertThat(r.asString(), r.statusCode(), is(200));
    return r.path("data");
  }

  private List<Map<String, Object>> openInvitations(Dir d, String email) {
    return invitations(d, email).stream().filter(i -> "pending".equals(i.get("state"))).toList();
  }

  private List<Object> invitationStates(Dir d, String email) {
    return invitations(d, email).stream().map(i -> i.get("state")).toList();
  }

  /** A user made through the WorkOS API (signed up), named Own Name; returns its WorkOS id. */
  private String signUp(Env env, String email) {
    return workos(env, "user_management/users")
        .body(Map.of("email", email, "first_name", "Own", "last_name", "Name"))
        .post()
        .then()
        .statusCode(201)
        .extract()
        .path("id");
  }

  private UserRepresentation keycloakUser(Dir d, String email) {
    return users(d).get(userId(d, email)).toRepresentation();
  }

  /** The number of organization memberships the WorkOS API shows for a user. */
  private int memberships(Env env, String userId) {
    Response r =
        workos(env, "user_management/organization_memberships")
            .queryParam("user_id", userId)
            .queryParam("statuses", "active,inactive,pending")
            .get();
    assertThat(r.asString(), r.statusCode(), is(200));
    return r.path("data.size()");
  }

  /** The user's membership in the directory's organization, through the WorkOS API. */
  private Response membership(Dir d, String userId) {
    Response r =
        workos(d.env(), "user_management/organization_memberships")
            .queryParam("user_id", userId)
            .queryParam("organization_id", d.orgId())
            .queryParam("statuses", "active,inactive,pending")
            .get();
    assertThat(r.asString(), r.path("data.size()"), is(1));
    return workos(d.env(), "user_management/organization_memberships/" + r.path("data[0].id"))
        .get();
  }

  private static void refused(Response r, int status, String scimType, String detail) {
    assertThat(r.asString(), r.statusCode(), is(status));
    assertThat(r.asString(), r.path("scimType"), is(scimType));
    assertThat(r.asString(), r.path("detail"), is(detail));
    assertThat(r.path("schemas"), hasItem("urn:ietf:params:scim:api:messages:2.0:Error"));
  }

  private static Map<String, Object> with(Map<String, Object> body, String key, Object value) {
    Map<String, Object> out = new LinkedHashMap<>(body);
    out.put(key, value);
    return out;
  }

  /** The directory user whose {@code idp_id} is given, through the WorkOS API. */
  private Map<String, Object> directoryUser(Dir d, String idpId) {
    Response r = workos(d.env(), "directories/" + d.id() + "/users").queryParam("limit", 100).get();
    assertThat(r.asString(), r.statusCode(), is(200));
    List<Map<String, Object>> data = r.path("data");
    return data.stream()
        .filter(u -> idpId.equals(u.get("idp_id")))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No directory user " + idpId + ": " + r.asString()));
  }

  /**
   * A directory of a new organization that owns {@code example.com}, verified, so its users are
   * active members (D-128).
   */
  private Dir directory(String type) {
    Env env = environment();
    String orgId =
        createOrg(getAdminAccessToken(), env, "Provisioning " + tag(), "example.com")
            .getString("id");
    return directory(env, orgId, type);
  }

  /** A new directory, with a token, for an organization of the environment. */
  private Dir directory(Env env, String orgId, String type) {
    String admin = getAdminAccessToken();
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
    return new Dir(env, orgId, (String) d.get("external_key"), token, (String) d.get("id"));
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

  private Response byUserName(Dir d, String userName) {
    return scim(d, "Users").queryParam("filter", "userName eq \"" + userName + "\"").get();
  }

  /** The organization membership's WorkOS status, through the WorkOS API. */
  private String membershipStatus(Dir d, String email) {
    String user =
        workos(d.env(), "user_management/users")
            .queryParam("email", email)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("data[0].id");
    Response r =
        workos(d.env(), "user_management/organization_memberships")
            .queryParam("user_id", user)
            .queryParam("organization_id", d.orgId())
            .queryParam("statuses", "active,inactive,pending")
            .get();
    assertThat(r.asString(), r.statusCode(), is(200));
    assertThat(r.asString(), r.path("data.size()"), is(1));
    return r.path("data[0].status");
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
