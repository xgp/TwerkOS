package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.resource.dashboard.AbstractDashboardTest;
import io.phasetwo.keycloak.workos.util.Json;
import io.restassured.common.mapper.TypeRef;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * SCIM groups served from TwerkOS's directory groups (Directory Sync plan §5.4, D-1, D-98): Okta's
 * and Entra ID's captured group requests answered as WorkOS answered them, and WorkOS's rules from
 * the live probe ({@code .dev/captures/dsync/workos-groups.json}): duplicate names accepted, a
 * duplicate {@code externalId} refused, unknown members dropped, filters, paging, attribute
 * selection, 204 on PATCH, PUT, DELETE; ids and isolation.
 */
class ScimGroupsTest extends AbstractDashboardTest {
  /** {@code orgId} is WorkOS's {@code org_…}; {@code p2OrgId} Phase Two's organization ID. */
  record Dir(Env env, String id, String orgId, String p2OrgId, String key, String token) {}

  @Test
  void oktasAndEntraIdsGroupRequestsAreAnsweredAsWorkOSAnswered() throws Exception {
    Dir d = directory("okta scim v2.0");
    String alice = createUser(d, "alice@example.com", "00ualiceOKTAuser0001");
    String bob = createUser(d, "bob@example.com", "00ubobOKTAuser000001");

    // Okta's group push: a POST with the member, then the same member by PATCH
    Map<String, Object> push = capture("okta-to-workos.json", "push group (Push Groups");
    push.put("members", List.of(Map.of("value", alice, "display", "alice@example.com")));
    Response created = scim(d, "Groups").body(push).post();
    assertThat(created.asString(), created.statusCode(), is(201));
    String id = created.path("id");
    assertThat(id, startsWith("scim_group_"));
    assertThat(created.path("displayName"), is("SCIM Capture Engineering"));
    assertThat(created.path("members.value"), contains(alice));
    assertThat(created.path("members.display"), contains("alice@example.com"));
    // Okta sends no externalId, and none is shown
    assertThat(body(created), not(hasKey("externalId")));
    assertThat(created.path("meta.resourceType"), is("Group"));
    assertThat(created.path("meta.location"), is(created.header("Location")));
    assertThat(created.header("Location"), startsWith(base(d) + "Groups/" + id));
    assertThat((String) created.path("meta.created"), startsWith("20"));
    // not a Phase Two organization role (D-1)
    assertThat(roles(d), not(hasItem("SCIM Capture Engineering")));

    Map<String, Object> again = capture("okta-to-workos.json", "push group membership");
    again.put("Operations", List.of(op("add", "members", List.of(Map.of("value", alice)))));
    assertThat(scim(d, "Groups/" + id).body(again).patch().statusCode(), is(204));
    assertThat(scim(d, "Groups/" + id).get().path("members.value"), contains(alice));

    // Okta's rename: a pathless replace of {id, displayName}, sent twice
    Map<String, Object> rename = capture("okta-to-workos.json", "rename group in Okta");
    rename.put(
        "Operations",
        List.of(op("replace", null, Map.of("id", id, "displayName", "SCIM Capture Platform"))));
    assertThat(scim(d, "Groups/" + id).body(rename).patch().statusCode(), is(204));
    assertThat(scim(d, "Groups/" + id).body(rename).patch().statusCode(), is(204));
    Response renamed = scim(d, "Groups/" + id).get();
    assertThat(renamed.path("displayName"), is("SCIM Capture Platform"));
    assertThat(renamed.path("members.value"), contains(alice));

    // Entra ID: the group first with no members and its object ID, then one member per PATCH
    Response entra =
        scim(d, "Groups").body(capture("entra-to-workos.json", "group on demand (scope")).post();
    assertThat(entra.asString(), entra.statusCode(), is(201));
    String entraId = entra.path("id");
    assertThat(entra.path("externalId"), is("a5fcec1c-9ee3-4851-9173-20c6778f7d46"));
    assertThat(entra.path("members"), is(empty()));
    for (String member : List.of(alice, bob)) {
      Map<String, Object> add = capture("entra-to-workos.json", "group on demand: one member");
      add.put("Operations", List.of(op("Add", "members", List.of(Map.of("value", member)))));
      Response r = scim(d, "Groups/" + entraId).body(add).patch();
      assertThat(r.asString(), r.statusCode(), is(204));
    }
    Response filled = scim(d, "Groups/" + entraId).get();
    assertThat(filled.path("members.value"), contains(alice, bob));
    assertThat(filled.path("members.display"), contains("alice@example.com", "bob@example.com"));
    // Entra ID looks groups up by displayName before creating them
    Response byName =
        scim(d, "Groups")
            .queryParam("filter", "displayName eq \"SCIM Capture Engineering\"")
            .queryParam("excludedAttributes", "members")
            .get();
    assertThat(byName.path("totalResults"), is(1));
    assertThat(byName.path("Resources[0].id"), is(entraId));
    assertThat(byName.<Map<String, Object>>path("Resources[0]"), not(hasKey("members")));

    // Entra ID's removal: {path: members, value: [{value}]}
    Response removed =
        scim(d, "Groups/" + entraId)
            .body(patch(op("Remove", "members", List.of(Map.of("value", alice)))))
            .patch();
    assertThat(removed.statusCode(), is(204));
    assertThat(scim(d, "Groups/" + entraId).get().path("members.value"), contains(bob));
  }

  /** WorkOS's group rules, from the live probe ({@code workos-groups.json}, D-98). */
  @Test
  void groupsFollowWorkOSsRules() {
    Dir d = directory("generic scim v2.0");
    String a = createUser(d, "rules-a@example.com", "rules-a");
    String b = createUser(d, "rules-b@example.com", "rules-b");

    String g1 = createGroup(d, group("Eng", "grp-ext", a), 201).path("id");
    // a duplicate displayName is accepted
    String g2 = createGroup(d, group("Eng", "grp-ext-other"), 201).path("id");
    // a duplicate externalId is refused with WorkOS's 409
    Response dupExt = createGroup(d, group("Ops", "grp-ext"), 409);
    assertThat(dupExt.path("scimType"), is("uniqueness"));
    assertThat(dupExt.path("detail"), is("Another group already exists with this ID 'grp-ext'"));
    // without externalId (Okta), and with a member no user of this directory has
    String g3 = createGroup(d, group("Okta", null), 201).path("id");
    Response unknown =
        createGroup(d, group("Unknown", "grp-unk", "scim_user_01AAAAAAAAAAAAAAAAAAAAAAAA"), 201);
    assertThat(unknown.path("members"), is(empty()));
    // a displayName is required
    createGroup(d, Map.of("schemas", List.of(ScimPatch.CORE_GROUP)), 400);

    // reads: attribute selection; 404 for an id this directory does not have
    Response full = scim(d, "Groups/" + g1).get();
    assertThat(full.path("externalId"), is("grp-ext"));
    assertThat(full.path("members.value"), contains(a));
    Response excluded = scim(d, "Groups/" + g1).queryParam("excludedAttributes", "members").get();
    assertThat(body(excluded), not(hasKey("members")));
    assertThat(excluded.path("externalId"), is("grp-ext"));
    Response only = scim(d, "Groups/" + g1).queryParam("attributes", "displayName").get();
    assertThat(only.path("displayName"), is("Eng"));
    assertThat(body(only), not(hasKey("members")));
    assertThat(body(only), not(hasKey("externalId")));
    assertThat(only.path("id"), is(g1));
    scim(d, "Groups/scim_group_01AAAAAAAAAAAAAAAAAAAAAAAA").get().then().statusCode(404);

    // filters: displayName exact (WorkOS: case-sensitive), externalId, id; paging is 1-based
    assertThat(filter(d, "displayName eq \"Eng\"").path("Resources.id"), contains(g1, g2));
    assertThat(filter(d, "displayName eq \"ENG\"").path("totalResults"), is(0));
    assertThat(filter(d, "externalId eq \"grp-ext\"").path("Resources.id"), contains(g1));
    // an Okta group's idp_id is its name, but it has no externalId to filter on
    assertThat(filter(d, "externalId eq \"Okta\"").path("totalResults"), is(0));
    assertThat(filter(d, "id eq \"" + g3 + "\"").path("Resources.id"), contains(g3));
    assertThat(
        filter(d, "displayName eq \"Eng\" and externalId eq \"grp-ext-other\"")
            .path("Resources.id"),
        contains(g2));
    Response page = scim(d, "Groups").queryParam("startIndex", 2).queryParam("count", 1).get();
    assertThat(page.path("totalResults"), is(4));
    assertThat(page.path("startIndex"), is(2));
    assertThat(page.path("itemsPerPage"), is(1));
    assertThat(page.path("Resources.id"), contains(g2));

    // PATCH: 204; an unknown member is dropped; removing a non-member succeeds
    patchGroup(d, g1, 204, op("Add", "members", List.of(Map.of("value", b))));
    patchGroup(
        d,
        g1,
        204,
        op("add", "members", List.of(Map.of("value", "scim_user_01AAAAAAAAAAAAAAAAAAAAAAAA"))));
    assertThat(scim(d, "Groups/" + g1).get().path("members.value"), contains(a, b));
    patchGroup(d, g1, 204, op("remove", "members[value eq \"" + a + "\"]", null));
    patchGroup(d, g1, 204, op("remove", "members[value eq \"" + a + "\"]", null));
    assertThat(scim(d, "Groups/" + g1).get().path("members.value"), contains(b));
    // a rename onto another group's name is accepted
    patchGroup(d, g3, 204, op("replace", "displayName", "Eng"));
    // a PATCH that cannot apply changes nothing: the rename and the member stay out
    patchGroup(
        d,
        g1,
        400,
        op("replace", "displayName", "Never"),
        op("add", "members", List.of(Map.of("value", a))),
        op("replace", "meta", Map.of()));
    assertThat(scim(d, "Groups/" + g1).get().path("displayName"), is("Eng"));
    assertThat(scim(d, "Groups/" + g1).get().path("members.value"), contains(b));
    // the externalId of another group is refused on PATCH too
    patchGroup(d, g3, 409, op("replace", "externalId", "grp-ext"));
    // with attributes: 200 and the selected attributes
    Response withBody =
        scim(d, "Groups/" + g1)
            .queryParam("attributes", "displayName")
            .body(patch(op("replace", "displayName", "Eng renamed")))
            .patch();
    assertThat(withBody.statusCode(), is(200));
    assertThat(withBody.path("displayName"), is("Eng renamed"));
    assertThat(body(withBody), not(hasKey("members")));

    // PUT replaces the attributes and the members
    Response put = scim(d, "Groups/" + g1).body(group("Eng put", "grp-ext", a)).put();
    assertThat(put.asString(), put.statusCode(), is(200));
    assertThat(put.path("displayName"), is("Eng put"));
    assertThat(put.path("members.value"), contains(a));

    // a member the IdP deactivates stays listed; one it deletes leaves the group
    scim(d, "Users/" + a)
        .body(patch(op("replace", null, Map.of("active", false))))
        .patch()
        .then()
        .statusCode(200);
    assertThat(scim(d, "Groups/" + g1).get().path("members.value"), contains(a));
    scim(d, "Users/" + a).body(patch(op("replace", "active", true))).patch().then().statusCode(200);
    assertThat(scim(d, "Groups/" + g1).get().path("members.value"), contains(a));
    scim(d, "Users/" + a).delete().then().statusCode(204);
    assertThat(scim(d, "Groups/" + g1).get().path("members"), is(empty()));

    // DELETE: 204, then 404
    scim(d, "Groups/" + g1).delete().then().statusCode(204);
    scim(d, "Groups/" + g1).get().then().statusCode(404);
    scim(d, "Groups/" + g1).delete().then().statusCode(404);
    patchGroup(d, g1, 404, op("replace", "displayName", "Gone"));
  }

  /**
   * scim-bridge's group rules as WorkOS answers them ({@code workos-scim-requirements.json}, {@code
   * workos-group-identity.json}, D-110): a non-empty {@code displayName}; a group's identity, its
   * {@code externalId} else its current {@code displayName}, unique on a create; renames unchecked;
   * member values non-empty strings; a body over 2,000 KB refused with 413.
   */
  @Test
  void groupRequirementsAreAnsweredAsWorkOSAnswers() {
    Dir d = directory("generic scim v2.0");
    String a = createUser(d, "req-a@example.com", "req-a");

    // displayName: required, a string, not empty; a blank one is accepted
    error(
        createGroup(d, Map.of("schemas", List.of(ScimPatch.CORE_GROUP), "externalId", "g-no"), 400),
        "invalidValue",
        "'displayName' is required");
    error(
        createGroup(d, group("", "g-empty"), 400),
        "invalidValue",
        "'displayName' is string must contain at least 1 character(s)");
    Map<String, Object> numbered = group(null, "g-num");
    numbered.put("displayName", 7);
    error(
        createGroup(d, numbered, 400),
        "invalidSyntax",
        "'displayName' is expected string, received number");
    assertThat(createGroup(d, group(" ", "g-blank"), 201).path("displayName"), is(" "));

    // identity: the externalId, else the displayName, compared exactly
    String req = createGroup(d, group("Req", null), 201).path("id");
    error(
        createGroup(d, group("Req", null), 409),
        "uniqueness",
        "Another group already exists with this ID 'Req'");
    String lower = createGroup(d, group("req", null), 201).path("id");
    String ext = createGroup(d, group("Req", "g-ext"), 201).path("id");
    error(
        createGroup(d, group("Other", "Req"), 409),
        "uniqueness",
        "Another group already exists with this ID 'Req'");
    error(
        createGroup(d, group("g-ext", null), 409),
        "uniqueness",
        "Another group already exists with this ID 'g-ext'");
    createGroup(d, group("Ext case", "G-EXT"), 201);

    // a rename moves a name-only group's identity, and is not checked itself
    patchGroup(d, req, 204, op("replace", "displayName", "Req new"));
    String again = createGroup(d, group("Req", null), 201).path("id");
    createGroup(d, group("Req new", null), 409);
    patchGroup(d, again, 204, op("replace", "displayName", "Req new"));
    Response put = scim(d, "Groups/" + lower).body(group("Req new", null)).put();
    assertThat(put.asString(), put.statusCode(), is(200));
    // another group's externalId is refused on PATCH and PUT, with WorkOS's other text
    error(
        scim(d, "Groups/" + again).body(patch(op("replace", "externalId", "g-ext"))).patch(),
        "uniqueness",
        "Another group already exists with this external ID 'g-ext'");
    error(
        scim(d, "Groups/" + again).body(group("Req new", "g-ext")).put(),
        "uniqueness",
        "Another group already exists with this external ID 'g-ext'");
    // a changed externalId frees the old one; a deleted group frees its identity
    patchGroup(d, ext, 204, op("replace", "externalId", "g-ext2"));
    createGroup(d, group("Ext reused", "g-ext"), 201);
    createGroup(d, group("Other", "g-ext2"), 409);
    scim(d, "Groups/" + req).delete().then().statusCode(204);
    scim(d, "Groups/" + again).delete().then().statusCode(204);
    scim(d, "Groups/" + lower).delete().then().statusCode(204);
    createGroup(d, group("Req new", null), 201);

    // members: an array of objects whose value is a non-empty string, on a create and a PUT
    error(
        createGroup(d, group("Empty member", null, ""), 400),
        "invalidValue",
        "'members.0.value' is string must contain at least 1 character(s)");
    Map<String, Object> num = group("Number member", null);
    num.put("members", List.of(Map.of("value", a), Map.of("value", 7)));
    error(
        createGroup(d, num, 400),
        "invalidSyntax",
        "'members.1.value' is expected string, received number");
    Map<String, Object> noValue = group("No value", null);
    noValue.put("members", List.of(Map.of("display", "x")));
    error(createGroup(d, noValue, 400), "invalidValue", "'members.0.value' is required");
    Map<String, Object> notList = group("Not a list", null);
    notList.put("members", "x");
    error(
        createGroup(d, notList, 400),
        "invalidSyntax",
        "'members' is expected array, received string");
    error(
        scim(d, "Groups/" + ext).body(group("Req", "g-ext2", "")).put(),
        "invalidValue",
        "'members.0.value' is string must contain at least 1 character(s)");
    assertThat(filter(d, "displayName eq \"Empty member\"").path("totalResults"), is(0));
    assertThat(filter(d, "displayName eq \"Number member\"").path("totalResults"), is(0));

    // a body over 2,000 KB: a bare 413, before the token is looked at, and nothing written
    Map<String, Object> big = group("Big", "g-big");
    big.put("pad", "x".repeat(2_100_000));
    Response tooLarge = scim(d, "Groups").body(big).post();
    assertThat(tooLarge.statusCode(), is(413));
    assertThat(body(tooLarge), is(Map.of("message", "Payload Too Large")));
    workos(d.env().host(), null, "scim/v2.0/" + d.key() + "/Groups")
        .contentType("application/scim+json")
        .header("Authorization", "Bearer wrong")
        .body(big)
        .post()
        .then()
        .statusCode(413);
    scim(d, "Groups/" + ext).body(big).put().then().statusCode(413);
    assertThat(filter(d, "externalId eq \"g-big\"").path("totalResults"), is(0));
    // a large body under the limit is taken
    Map<String, Object> under = group("Under", "g-under");
    under.put("pad", "x".repeat(1_900_000));
    createGroup(d, under, 201);
  }

  private static void error(Response r, String scimType, String detail) {
    assertThat(r.asString(), r.path("scimType"), is(scimType));
    assertThat(r.asString(), r.path("detail"), is(detail));
  }

  /** A directory's groups and members are its own; Phase Two's URL serves the same groups. */
  @Test
  void groupsAreIsolatedAndServedOnBothUrls() {
    Dir d = directory("generic scim v2.0");
    Dir other = directory("generic scim v2.0");
    String mine = createUser(d, "iso-mine@example.com", "iso-mine");
    String theirs = createUser(other, "iso-theirs@example.com", "iso-theirs");

    // a member from another directory is dropped
    Response g = createGroup(d, group("Iso", "iso", mine, theirs), 201);
    String id = g.path("id");
    assertThat(g.path("members.value"), contains(mine));
    // the group is not the other directory's
    scim(other, "Groups/" + id).get().then().statusCode(404);
    scim(other, "Groups/" + id)
        .body(patch(op("replace", "displayName", "Taken")))
        .patch()
        .then()
        .statusCode(404);
    scim(other, "Groups/" + id).delete().then().statusCode(404);
    assertThat(scim(other, "Groups").get().path("totalResults"), is(0));
    // the same externalId in another directory is no conflict
    createGroup(other, group("Iso", "iso"), 201);

    // Phase Two's URL: the same group and ids
    Response p2 = phasetwoScim(d, "Groups/" + id).get();
    assertThat(p2.asString(), p2.statusCode(), is(200));
    assertThat(p2.path("externalId"), is("iso"));
    assertThat(p2.path("members.value"), contains(mine));
    assertThat(
        (String) p2.path("meta.location"),
        startsWith(
            "http://"
                + d.env().host()
                + ":8080/realms/"
                + d.env().realm()
                + "/scim/v2/organizations/"
                + d.p2OrgId()));
    // keycloak-scim-server's Group drops externalId there: a PUT keeps the stored one
    phasetwoScim(d, "Groups/" + id)
        .body(group("Iso put", "ignored", mine))
        .put()
        .then()
        .statusCode(200);
    Response after = scim(d, "Groups/" + id).get();
    assertThat(after.path("displayName"), is("Iso put"));
    assertThat(after.path("externalId"), is("iso"));
    // a create there has no externalId
    Response made = phasetwoScim(d, "Groups").body(group("Made on P2", "lost")).post();
    assertThat(made.asString(), made.statusCode(), is(201));
    assertThat(made.path("id"), startsWith("scim_group_"));
    assertThat(made.path("externalId"), nullValue());
  }

  /**
   * Group-to-role mappings (plan §5.4, D-99): once the directory maps a group, its members hold the
   * highest-priority mapped role, all of them with multiple roles, and members of no mapped group
   * the default role; memberships, their events and the access token follow every change.
   */
  @Test
  void groupRoleMappingsDecideTheMembersRoles() throws Exception {
    Dir d = directory("generic scim v2.0");
    String admin = getAdminAccessToken();
    String realm = d.env().realm();
    for (String slug : List.of("admin", "owner")) {
      dashboard(admin, realm, "roles")
          .body(Map.of("name", slug, "slug", slug))
          .post()
          .then()
          .statusCode(201);
    }
    dashboard(admin, realm, "roles-priority")
        .body(Map.of("slugs", List.of("owner", "admin", "member")))
        .put()
        .then()
        .statusCode(200);
    dashboard(admin, realm, "settings/roles")
        .body(Map.of("multiple_roles", false))
        .put()
        .then()
        .statusCode(200);
    String t = tag();
    String aliceEmail = "alice-" + t + "@example.com";
    String alice = createUser(d, aliceEmail, "alice-" + t);
    String bobEmail = "bob-" + t + "@example.com";
    String bob = createUser(d, bobEmail, "bob-" + t);
    String carolEmail = "carol-" + t + "@example.com";
    createUser(d, carolEmail, "carol-" + t);

    // no group mapped: roles are the API's, and group writes leave them alone
    workos(
            d.env(),
            "user_management/organization_memberships/" + membership(d, carolEmail).get("id"))
        .body(Map.of("role_slug", "admin"))
        .put()
        .then()
        .statusCode(200);
    String eng = createGroup(d, group("Engineers", "eng", alice), 201).path("id");
    String ops = createGroup(d, group("Ops", "ops", alice, bob), 201).path("id");
    assertThat(roleSlugs(d, carolEmail), contains("admin"));
    assertThat(roleSlugs(d, aliceEmail), contains("member"));
    // the directory users show the default role while nothing is mapped, carol's API role
    // included, as WorkOS's role assignment does (D-125)
    assertThat(directoryUserRoles(d, carolEmail), contains("member"));
    assertThat(directoryUserRoles(d, aliceEmail), contains("member"));
    List<Map<String, Object>> groups =
        dashboard(admin, realm, "directories/" + d.id() + "/groups")
            .queryParam("order", "asc")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("data");
    assertThat(groups.stream().map(g -> g.get("name")).toList(), contains("Engineers", "Ops"));
    assertThat(groups.get(1).get("members"), is(2));
    assertThat(groups.get(1).get("role_slug"), nullValue());
    String engId = (String) groups.get(0).get("id");
    String opsId = (String) groups.get(1).get("id");
    assertThat(engId, startsWith("directory_group_"));

    // the first mapping recomputes every directory user: carol, in no mapped group, gets the
    // default role
    Map<String, Object> mapped = mapRole(admin, d, opsId, "admin", 200);
    assertThat(mapped.get("role_slug"), is("admin"));
    assertThat(mapped.get("memberships_updated"), is(3));
    assertThat(roleSlugs(d, aliceEmail), contains("admin"));
    assertThat(roleSlugs(d, bobEmail), contains("admin"));
    assertThat(roleSlugs(d, carolEmail), contains("member"));
    // the change is reported on the membership
    Object bobMembership = membership(d, bobEmail).get("id");
    List<Object> bobRoles = new ArrayList<>();
    for (Map<String, Object> e : membershipEvents(d)) {
      if (bobMembership.equals(e.get("id"))) bobRoles.add(((Map<?, ?>) e.get("role")).get("slug"));
    }
    assertThat(bobRoles, hasItem("admin"));
    // and on the directory users the mapping changed, with the earlier role (D-125); carol, in no
    // mapped group, had the default role on the directory user already
    assertThat(directoryUserRoles(d, bobEmail), contains("admin"));
    assertThat(roleUpdates(d, bobEmail), contains(List.of("member", "admin")));
    assertThat(roleUpdates(d, aliceEmail), contains(List.of("member", "admin")));
    assertThat(roleUpdates(d, carolEmail), is(List.of()));

    // a higher-priority mapping wins for the members of both groups; only they change
    assertThat(mapRole(admin, d, engId, "owner", 200).get("memberships_updated"), is(1));
    assertThat(roleSlugs(d, aliceEmail), contains("owner"));
    assertThat(roleSlugs(d, bobEmail), contains("admin"));
    // the access token carries the mapped role
    String clientId = application(d.env());
    setPassword(d, aliceEmail);
    Map<String, Object> claims = claims(passwordSignIn(d.env(), clientId, aliceEmail));
    assertThat(claims.get("role"), is("owner"));
    assertThat(claims.get("roles"), is(List.of("owner")));

    // with multiple roles, every mapped role, highest first, from the next change on
    dashboard(admin, realm, "settings/roles")
        .body(Map.of("multiple_roles", true))
        .put()
        .then()
        .statusCode(200);
    patchGroup(d, ops, 204, op("remove", "members[value eq \"" + alice + "\"]", null));
    assertThat(roleSlugs(d, aliceEmail), contains("owner"));
    patchGroup(d, ops, 204, op("Add", "members", List.of(Map.of("value", alice))));
    assertThat(roleSlugs(d, aliceEmail), contains("owner", "admin"));
    claims = claims(passwordSignIn(d.env(), clientId, aliceEmail));
    assertThat(claims.get("role"), is("owner"));
    assertThat(claims.get("roles"), is(List.of("owner", "admin")));

    // leaving the only mapped group gives the default role
    patchGroup(d, ops, 204, op("remove", "members[value eq \"" + bob + "\"]", null));
    assertThat(roleSlugs(d, bobEmail), contains("member"));
    // a deleted group's role goes with it
    scim(d, "Groups/" + eng).delete().then().statusCode(204);
    assertThat(roleSlugs(d, aliceEmail), contains("admin"));
    // a role mapping the directory no longer has a group for answers 404; an unknown role 422
    mapRole(admin, d, engId, "owner", 404);
    mapRole(admin, d, opsId, "no-such-role", 422);
    dashboard(admin, realm, "directories/" + d.id() + "/groups/" + opsId + "/role")
        .body(Map.of())
        .put()
        .then()
        .statusCode(422);
    // clearing the last mapping puts the group's members back on the default role, as WorkOS
    // does (D-125), and the API decides again
    assertThat(mapRole(admin, d, opsId, null, 200).get("memberships_updated"), is(1));
    assertThat(roleSlugs(d, aliceEmail), contains("member"));
    assertThat(directoryUserRoles(d, aliceEmail), contains("member"));
    assertThat(
        roleUpdates(d, aliceEmail).get(roleUpdates(d, aliceEmail).size() - 1),
        is(List.of("admin", "member")));
    patchGroup(d, ops, 204, op("remove", "members[value eq \"" + alice + "\"]", null));
    assertThat(roleSlugs(d, aliceEmail), contains("member"));
    // another environment's group is not found
    Dir other = directory("generic scim v2.0");
    mapRole(getAdminAccessToken(), other, opsId, "member", 404);
  }

  // helpers

  private Map<String, Object> mapRole(
      String admin, Dir d, String groupId, String slug, int status) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("role_slug", slug);
    return read(
        dashboard(admin, d.env().realm(), "directories/" + d.id() + "/groups/" + groupId + "/role")
            .body(body)
            .put(),
        status);
  }

  /** The user's active membership in the directory's organization, through the WorkOS API. */
  private Map<String, Object> membership(Dir d, String email) {
    String userId =
        workos(d.env(), "user_management/users")
            .queryParam("email", email)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("data[0].id");
    List<Map<String, Object>> data =
        workos(d.env(), "user_management/organization_memberships")
            .queryParam("organization_id", d.orgId())
            .queryParam("user_id", userId)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("data");
    assertThat(data.size(), is(1));
    return data.get(0);
  }

  @SuppressWarnings("unchecked")
  private List<String> roleSlugs(Dir d, String email) {
    Map<String, Object> m = membership(d, email);
    List<String> slugs =
        ((List<Map<String, Object>>) m.get("roles"))
            .stream().map(r -> (String) r.get("slug")).toList();
    assertThat(((Map<String, Object>) m.get("role")).get("slug"), is(slugs.get(0)));
    return slugs;
  }

  /** The directory user's {@code roles} through the WorkOS API's {@code /directory_users}. */
  @SuppressWarnings("unchecked")
  private List<String> directoryUserRoles(Dir d, String email) {
    List<Map<String, Object>> users =
        workos(d.env(), "directory_users")
            .queryParam("directory", d.id())
            .queryParam("limit", 100)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("data");
    Map<String, Object> u =
        users.stream().filter(x -> email.equals(x.get("email"))).findFirst().orElseThrow();
    List<String> slugs =
        ((List<Map<String, Object>>) u.get("roles"))
            .stream().map(r -> (String) r.get("slug")).toList();
    assertThat(((Map<String, Object>) u.get("role")).get("slug"), is(slugs.get(0)));
    return slugs;
  }

  /**
   * The {@code dsync.user.updated} events of the directory user that changed its role, oldest
   * first, each as [earlier role, role].
   */
  @SuppressWarnings("unchecked")
  private List<List<Object>> roleUpdates(Dir d, String email) {
    List<Map<String, Object>> data =
        workos(d.env(), "events")
            .queryParam("events", "dsync.user.updated")
            .queryParam("organization_id", d.orgId())
            .queryParam("limit", 100)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("data.data");
    List<List<Object>> out = new ArrayList<>();
    for (Map<String, Object> e : data) {
      if (!email.equals(e.get("email"))) continue;
      Map<String, Object> previous = (Map<String, Object>) e.get("previous_attributes");
      if (previous == null || !previous.containsKey("role")) continue;
      out.add(
          List.of(
              ((Map<String, Object>) previous.get("role")).get("slug"),
              ((Map<String, Object>) e.get("role")).get("slug")));
    }
    return out;
  }

  /** The organization's {@code organization_membership.updated} events' data, oldest first. */
  private List<Map<String, Object>> membershipEvents(Dir d) {
    return workos(d.env(), "events")
        .queryParam("events", "organization_membership.updated")
        .queryParam("organization_id", d.orgId())
        .queryParam("limit", 100)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .path("data.data");
  }

  private void setPassword(Dir d, String email) {
    String userId = (String) membership(d, email).get("user_id");
    workos(d.env(), "user_management/users/" + userId)
        .body(Map.of("password", USER_PASSWORD, "email_verified", true))
        .put()
        .then()
        .statusCode(200);
  }

  private static Map<String, Object> claims(Response signIn) {
    assertThat(signIn.asString(), signIn.statusCode(), is(200));
    String jwt = signIn.path("access_token");
    return Json.read(
        new String(
            java.util.Base64.getUrlDecoder().decode(jwt.split("\\.")[1]),
            java.nio.charset.StandardCharsets.UTF_8));
  }

  private Dir directory(String type) {
    Env env = environment();
    String admin = getAdminAccessToken();
    String name = "Groups " + tag();
    String orgId = createOrg(admin, env, name, "example.com").getString("id");
    Map<String, Object> d =
        read(
            dashboard(admin, env.realm(), "organizations/" + orgId + "/directory")
                .body(Map.of("name", "Groups", "type", type))
                .post(),
            201);
    String token =
        (String)
            read(
                    dashboard(admin, env.realm(), "directories/" + d.get("id") + "/tokens").post(),
                    201)
                .get("value");
    List<Map<String, Object>> orgs =
        given()
            .baseUri(getAuthUrl())
            .basePath("realms/" + env.realm() + "/orgs")
            .queryParam("search", name)
            .auth()
            .oauth2(admin)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("");
    List<Map<String, Object>> named =
        orgs.stream().filter(o -> name.equals(o.get("name"))).toList();
    assertThat(named.size(), is(1));
    String p2OrgId = (String) named.get(0).get("id");
    return new Dir(
        env, (String) d.get("id"), orgId, p2OrgId, (String) d.get("external_key"), token);
  }

  private static String base(Dir d) {
    return "http://" + d.env().host() + ":8080/scim/v2.0/" + d.key() + "/";
  }

  private RequestSpecification scim(Dir d, String path) {
    return workos(d.env().host(), null, "scim/v2.0/" + d.key() + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + d.token());
  }

  private RequestSpecification phasetwoScim(Dir d, String path) {
    return given()
        .baseUri(getAuthUrl())
        .basePath(
            "realms/" + d.env().realm() + "/scim/v2/organizations/" + d.p2OrgId() + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + d.token());
  }

  private List<String> roles(Dir d) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + d.env().realm() + "/orgs/" + d.p2OrgId() + "/roles")
        .auth()
        .oauth2(getAdminAccessToken())
        .get()
        .then()
        .statusCode(200)
        .extract()
        .path("name");
  }

  private String createUser(Dir d, String email, String externalId) {
    Response r =
        scim(d, "Users")
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:schemas:core:2.0:User"),
                    "userName",
                    email,
                    "externalId",
                    externalId,
                    "name",
                    Map.of("givenName", "Group", "familyName", "Member"),
                    "emails",
                    List.of(Map.of("value", email, "primary", true)),
                    "active",
                    true))
            .post();
    assertThat(r.asString(), r.statusCode(), is(201));
    return r.path("id");
  }

  private Response createGroup(Dir d, Map<String, Object> body, int status) {
    Response r = scim(d, "Groups").body(body).post();
    assertThat(r.asString(), r.statusCode(), is(status));
    return r;
  }

  private Response filter(Dir d, String filter) {
    Response r = scim(d, "Groups").queryParam("filter", filter).get();
    assertThat(r.asString(), r.statusCode(), is(200));
    return r;
  }

  private void patchGroup(Dir d, String id, int status, Map<?, ?>... ops) {
    Response r = scim(d, "Groups/" + id).body(patch(ops)).patch();
    assertThat(r.asString(), r.statusCode(), is(status));
  }

  private static Map<String, Object> group(String name, String externalId, String... members) {
    Map<String, Object> g = new LinkedHashMap<>();
    g.put("schemas", List.of(ScimPatch.CORE_GROUP));
    if (externalId != null) g.put("externalId", externalId);
    g.put("displayName", name);
    List<Object> list = new ArrayList<>();
    for (String m : members) list.add(Map.of("value", m));
    g.put("members", list);
    return g;
  }

  /** A copy of the body of the captured request whose step starts with {@code step}. */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> capture(String file, String step) throws Exception {
    Map<String, Object> capture =
        Json.read(Files.readString(Path.of("..", ".dev", "captures", "dsync", file)));
    for (Object r : (List<Object>) capture.get("requests")) {
      Map<String, Object> req = (Map<String, Object>) r;
      if (((String) req.get("step")).startsWith(step)) {
        return new LinkedHashMap<>((Map<String, Object>) req.get("body"));
      }
    }
    throw new IllegalArgumentException("No captured step " + step + " in " + file);
  }

  private static Map<String, Object> patch(Map<?, ?>... ops) {
    return Map.of("schemas", List.of(ScimPatch.PATCH_OP), "Operations", List.of(ops));
  }

  private static Map<String, Object> op(String op, String path, Object value) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("op", op);
    if (path != null) m.put("path", path);
    if (value != null) m.put("value", value);
    return m;
  }

  private static Map<String, Object> body(Response r) {
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }

  private static Map<String, Object> read(Response r, int status) {
    assertThat(r.asString(), r.statusCode(), is(status));
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }
}
