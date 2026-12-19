package io.phasetwo.keycloak.workos.scim;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.resource.dashboard.AbstractDashboardTest;
import io.restassured.common.mapper.TypeRef;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Directory Sync's events (plan §5.7, D-96), with the payloads WorkOS sent in Phase 0.2 and 0.8
 * ({@code .dev/captures/dsync/}) and the WorkOS API's field order (§6): {@code dsync.token.*} for a
 * token made and revoked, {@code dsync.activated} once, before the first user's event, on the first
 * write; {@code dsync.user.created}, {@code updated} with {@code previous_attributes}, and {@code
 * deleted} with the user as it was, following the directory user's states of D-94. A refused write
 * emits nothing. {@code dsync.group.*} as WorkOS sent them in a live probe ({@code
 * captures/dsync/workos-group-events.json}, D-100): one event per real change, none for members of
 * a group deleted or a user deactivated or deleted, {@code user_added} again after a reactivation.
 */
class DsyncPayloadsTest extends AbstractDashboardTest {
  record Dir(Env env, String orgId, String id, String key, String token, String domain) {}

  static final List<String> DIRECTORY_USER_KEYS =
      List.of(
          "object",
          "id",
          "directory_id",
          "organization_id",
          "idp_id",
          "email",
          "first_name",
          "last_name",
          "name",
          "job_title",
          "username",
          "emails",
          "state",
          "raw_attributes",
          "custom_attributes",
          "created_at",
          "updated_at",
          "roles",
          "role");

  static final List<String> DIRECTORY_GROUP_KEYS =
      List.of(
          "object",
          "id",
          "idp_id",
          "directory_id",
          "organization_id",
          "name",
          "created_at",
          "updated_at",
          "raw_attributes");

  static final String[] GROUP_EVENTS = {
    "dsync.group.created",
    "dsync.group.updated",
    "dsync.group.deleted",
    "dsync.group.user_added",
    "dsync.group.user_removed"
  };

  static final String ENTERPRISE = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";

  @Test
  void tokensAndTheFirstWriteAnnounceTheDirectory() {
    Dir d = directory("generic scim v2.0");
    mapDepartment(d);

    // the token the directory was made with
    List<Map<String, Object>> made = data(d, "dsync.token.created");
    assertThat(made, hasSize(1));
    Map<String, Object> token = made.get(0);
    assertThat(
        new ArrayList<>(token.keySet()),
        is(
            List.of(
                "object", "id", "directory_id", "organization_id", "token_suffix", "created_at")));
    assertThat(token.get("object"), is("directory_token"));
    assertThat((String) token.get("id"), startsWith("directory_token_"));
    assertThat(token.get("directory_id"), is(d.id()));
    assertThat((String) token.get("organization_id"), startsWith("org_"));
    assertThat(token.get("token_suffix"), is(d.token().substring(d.token().length() - 3)));

    // a read does not activate the directory
    scim(d, "Users").get().then().statusCode(200);
    assertThat(data(d, "dsync.activated"), is(empty()));

    // the first write does, before the user's event
    String scimId = create(d, "ada@example.com", "ext-ada");
    List<Map<String, Object>> first = events(d, "dsync.activated", "dsync.user.created");
    assertThat(
        first.stream().map(e -> e.get("event")).toList(),
        contains("dsync.activated", "dsync.user.created"));

    Map<String, Object> activated = dataOf(first.get(0));
    assertThat(
        new ArrayList<>(activated.keySet()),
        is(
            List.of(
                "object",
                "id",
                "organization_id",
                "name",
                "external_key",
                "type",
                "state",
                "domains",
                "created_at",
                "updated_at")));
    assertThat(activated.get("id"), is(d.id()));
    assertThat(activated.get("organization_id"), is(token.get("organization_id")));
    assertThat(activated.get("external_key"), is(d.key()));
    assertThat(activated.get("type"), is("generic scim v2.0"));
    assertThat(activated.get("state"), is("active"));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> domains = (List<Map<String, Object>>) activated.get("domains");
    assertThat(domains, hasSize(1));
    assertThat(new ArrayList<>(domains.get(0).keySet()), is(List.of("object", "id", "domain")));
    assertThat(domains.get(0).get("object"), is("organization_domain"));
    assertThat((String) domains.get(0).get("id"), startsWith("org_domain_"));
    assertThat(domains.get(0).get("domain"), is(d.domain()));

    Map<String, Object> user = dataOf(first.get(1));
    assertThat(new ArrayList<>(user.keySet()), is(DIRECTORY_USER_KEYS));
    assertThat(user.get("object"), is("directory_user"));
    assertThat((String) user.get("id"), startsWith("directory_user_"));
    assertThat(user.get("directory_id"), is(d.id()));
    assertThat(user.get("organization_id"), is(token.get("organization_id")));
    assertThat(user.get("idp_id"), is("ext-ada"));
    assertThat(user.get("email"), is("ada@example.com"));
    assertThat(user.get("first_name"), is("Dir"));
    assertThat(user.get("last_name"), is("Synced"));
    assertThat(user.get("name"), is((Object) null));
    assertThat(user.get("job_title"), is((Object) null));
    assertThat(user.get("username"), is((Object) null));
    assertThat(user.get("emails"), is(List.of()));
    assertThat(user.get("state"), is("active"));
    assertThat(user.get("raw_attributes"), is(Map.of()));
    assertThat(user.get("custom_attributes"), is(Map.of("department_name", "R&D")));
    assertThat(user.get("roles"), is(List.of(Map.of("slug", "member"))));
    assertThat(user.get("role"), is(Map.of("slug", "member")));
    assertThat((String) scimId, startsWith("scim_user_"));

    // once only
    create(d, "bob@example.com", "ext-bob");
    assertThat(data(d, "dsync.activated"), hasSize(1));
    assertThat(data(d, "dsync.user.created"), hasSize(2));

    // a second token, revoked
    Map<?, ?> made2 =
        (Map<?, ?>)
            read(
                    dashboard(
                            getAdminAccessToken(),
                            d.env().realm(),
                            "directories/" + d.id() + "/tokens")
                        .post(),
                    201)
                .get("token");
    String second = (String) made2.get("id");
    assertThat(second, startsWith("directory_token_"));
    dashboard(getAdminAccessToken(), d.env().realm(), "directories/" + d.id() + "/tokens/" + second)
        .delete()
        .then()
        .statusCode(204);
    assertThat(data(d, "dsync.token.created"), hasSize(2));
    List<Map<String, Object>> revoked = data(d, "dsync.token.revoked");
    assertThat(revoked, hasSize(1));
    assertThat(revoked.get(0).get("id"), is(second));
    assertThat(revoked.get(0).get("directory_id"), is(d.id()));
    assertThat(revoked.get(0).keySet(), is(token.keySet()));

    // the token events are the Events API's only: the webhook dialog offers the others
    assertThat(
        dashboard(getAdminAccessToken(), d.env().realm(), "webhooks/event-types")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("groups.dsync"),
        is(
            List.of(
                "dsync.activated",
                "dsync.deleted",
                "dsync.group.created",
                "dsync.group.deleted",
                "dsync.group.updated",
                "dsync.group.user_added",
                "dsync.group.user_removed",
                "dsync.user.created",
                "dsync.user.deleted",
                "dsync.user.updated")));
  }

  @Test
  void aGroupAsTheFirstWriteActivatesTheDirectoryFirst() {
    Dir d = directory("generic scim v2.0");
    createGroup(d, "First", "grp-first", List.of());
    assertThat(
        names(events(d, "dsync.activated", "dsync.group.created")),
        contains("dsync.activated", "dsync.group.created"));
  }

  @Test
  void groupWritesEmitOneEventPerChange() {
    Dir d = directory("generic scim v2.0");
    String a = create(d, "ga@example.com", "ext-ga");
    String b = create(d, "gb@example.com", "ext-gb");
    String c = create(d, "gc@example.com", "ext-gc");
    String aId = userId(d, "ext-ga");

    // created with a member: created, then user_added
    String g = createGroup(d, "Eng", "grp-eng", List.of(a));
    List<Map<String, Object>> first = events(d, GROUP_EVENTS);
    assertThat(names(first), contains("dsync.group.created", "dsync.group.user_added"));
    Map<String, Object> created = dataOf(first.get(0));
    assertThat(new ArrayList<>(created.keySet()), is(DIRECTORY_GROUP_KEYS));
    assertThat(created.get("object"), is("directory_group"));
    assertThat((String) created.get("id"), startsWith("directory_group_"));
    assertThat(created.get("idp_id"), is("grp-eng"));
    assertThat(created.get("directory_id"), is(d.id()));
    assertThat((String) created.get("organization_id"), startsWith("org_"));
    assertThat(created.get("name"), is("Eng"));
    assertThat(
        created.get("raw_attributes"),
        is(
            Map.of(
                "schemas",
                List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
                "externalId",
                "grp-eng",
                "displayName",
                "Eng")));
    String groupId = (String) created.get("id");
    Map<String, Object> added = dataOf(first.get(1));
    assertThat(new ArrayList<>(added.keySet()), is(List.of("user", "group", "directory_id")));
    assertThat(added.get("directory_id"), is(d.id()));
    Map<?, ?> addedUser = (Map<?, ?>) added.get("user");
    assertThat(new ArrayList<>(addedUser.keySet()), is(DIRECTORY_USER_KEYS));
    assertThat(addedUser.get("id"), is(aId));
    Map<?, ?> addedGroup = (Map<?, ?>) added.get("group");
    assertThat(new ArrayList<>(addedGroup.keySet()), is(DIRECTORY_GROUP_KEYS));
    assertThat(addedGroup.get("id"), is(groupId));
    assertThat(addedGroup.get("raw_attributes"), is(Map.of()));

    // a member added, added again, removed, removed again: an event only when it changed
    patchGroup(d, g, op("add", "members", List.of(Map.of("value", b))));
    patchGroup(d, g, op("add", "members", List.of(Map.of("value", b))));
    patchGroup(d, g, op("remove", "members[value eq \"" + b + "\"]", null));
    patchGroup(d, g, op("remove", "members[value eq \"" + b + "\"]", null));
    assertThat(data(d, "dsync.group.user_added"), hasSize(2));
    List<Map<String, Object>> removed = data(d, "dsync.group.user_removed");
    assertThat(removed, hasSize(1));
    assertThat(member(removed.get(0)), is(userId(d, "ext-gb")));

    // renamed, then renamed to the same name: one update, idp_id kept
    patchGroup(d, g, op("replace", "displayName", "Platform"));
    patchGroup(d, g, op("replace", "displayName", "Platform"));
    List<Map<String, Object>> updated = data(d, "dsync.group.updated");
    assertThat(updated, hasSize(1));
    List<String> keys = new ArrayList<>(DIRECTORY_GROUP_KEYS);
    keys.add("previous_attributes");
    assertThat(new ArrayList<>(updated.get(0).keySet()), is(keys));
    assertThat(updated.get(0).get("name"), is("Platform"));
    assertThat(updated.get(0).get("idp_id"), is("grp-eng"));
    assertThat(updated.get(0).get("raw_attributes"), is(Map.of()));
    assertThat(updated.get(0).get("previous_attributes"), is(Map.of("name", "Eng")));

    // a PUT that changes only the members: no update, the member changes
    putGroup(d, g, "Platform", "grp-eng", List.of(a, c));
    putGroup(d, g, "Platform", "grp-eng", List.of(c));
    assertThat(data(d, "dsync.group.updated"), hasSize(1));
    List<Map<String, Object>> addedAll = data(d, "dsync.group.user_added");
    assertThat(addedAll, hasSize(3));
    assertThat(member(addedAll.get(2)), is(userId(d, "ext-gc")));
    removed = data(d, "dsync.group.user_removed");
    assertThat(removed, hasSize(2));
    assertThat(member(removed.get(1)), is(aId));

    // deleted with a member: deleted with its raw_attributes, nothing for the member
    scim(d, "Groups/" + g).delete().then().statusCode(204);
    List<Map<String, Object>> deleted = data(d, "dsync.group.deleted");
    assertThat(deleted, hasSize(1));
    assertThat(new ArrayList<>(deleted.get(0).keySet()), is(DIRECTORY_GROUP_KEYS));
    assertThat(deleted.get(0).get("id"), is(groupId));
    assertThat(deleted.get(0).get("name"), is("Platform"));
    assertThat(
        ((Map<?, ?>) deleted.get(0).get("raw_attributes")).get("displayName"), is("Platform"));
    assertThat(data(d, "dsync.group.user_removed"), hasSize(2));

    // a refused group write emits nothing
    createGroup(d, "Other", "grp-other", List.of());
    Response conflict = scim(d, "Groups").body(group("Conflict", "grp-other", List.of())).post();
    assertThat(conflict.asString(), conflict.statusCode(), is(409));
    assertThat(data(d, "dsync.group.created"), hasSize(2));
  }

  @Test
  void anOktaRenameKeepsTheIdpId() {
    Dir d = directory("okta scim v2.0");
    String g = createGroup(d, "Okta Eng", null, List.of());
    patchGroup(d, g, op("replace", null, Map.of("id", g, "displayName", "Okta Platform")));
    List<Map<String, Object>> updated = data(d, "dsync.group.updated");
    assertThat(updated, hasSize(1));
    assertThat(updated.get(0).get("name"), is("Okta Platform"));
    assertThat(updated.get(0).get("idp_id"), is("Okta Eng"));
    assertThat(updated.get(0).get("previous_attributes"), is(Map.of("name", "Okta Eng")));
  }

  @Test
  void aMembersLifecycleSendsNoRemovals() {
    Dir d = directory("generic scim v2.0");
    String a = create(d, "la@example.com", "ext-la");
    String first = userId(d, "ext-la");
    String g = createGroup(d, "Ops", "grp-ops", List.of(a));
    assertThat(data(d, "dsync.group.user_added"), hasSize(1));

    // deactivated: the user is deleted; it does not leave the group
    patch(d, a, op("replace", null, Map.of("active", false)));
    assertThat(data(d, "dsync.user.deleted"), hasSize(1));
    assertThat(data(d, "dsync.group.user_removed"), is(empty()));

    // reactivated: a new directory user, created, then added to the group again
    patch(d, a, op("replace", "active", true));
    List<Map<String, Object>> after =
        events(d, "dsync.user.created", "dsync.group.user_added").stream()
            .skip(2) // the first create and the first add
            .toList();
    assertThat(names(after), contains("dsync.user.created", "dsync.group.user_added"));
    String second = (String) dataOf(after.get(0)).get("id");
    assertThat(second, not(first));
    assertThat(member(dataOf(after.get(1))), is(second));

    // deleted by the IdP: deleted, no removal; nor when the group goes
    scim(d, "Users/" + a).delete().then().statusCode(204);
    assertThat(data(d, "dsync.user.deleted"), hasSize(2));
    scim(d, "Groups/" + g).delete().then().statusCode(204);
    assertThat(data(d, "dsync.group.deleted"), hasSize(1));
    assertThat(data(d, "dsync.group.user_removed"), is(empty()));
  }

  @Test
  void anUpdateCarriesPreviousAttributes() {
    Dir d = directory("generic scim v2.0");
    mapDepartment(d);
    String scimId = create(d, "upd@example.com", "ext-upd");
    String id = (String) data(d, "dsync.user.created").get(0).get("id");

    patch(d, scimId, op("replace", "name.givenName", "Ada"));
    patch(d, scimId, op("replace", ENTERPRISE + ":department", "Sales"));
    // not a mapped field: WorkOS still sends the event, with nothing previous (Phase 0.8)
    patch(d, scimId, op("replace", "title", "Engineer"));

    List<Map<String, Object>> updated = data(d, "dsync.user.updated");
    assertThat(updated, hasSize(3));
    for (Map<String, Object> u : updated) {
      assertThat(u.get("id"), is(id));
      List<String> keys = new ArrayList<>(DIRECTORY_USER_KEYS);
      keys.add("previous_attributes");
      assertThat(new ArrayList<>(u.keySet()), is(keys));
    }
    assertThat(updated.get(0).get("first_name"), is("Ada"));
    assertThat(updated.get(0).get("previous_attributes"), is(Map.of("first_name", "Dir")));
    assertThat(updated.get(1).get("custom_attributes"), is(Map.of("department_name", "Sales")));
    assertThat(
        updated.get(1).get("previous_attributes"),
        is(Map.of("custom_attributes", Map.of("department_name", "R&D"))));
    assertThat(updated.get(2).get("previous_attributes"), is(Map.of()));
    assertThat(data(d, "dsync.user.deleted"), is(empty()));
  }

  @Test
  void deactivationDeletesAndReactivationMakesANewDirectoryUser() {
    Dir d = directory("generic scim v2.0");
    String scimId = create(d, "gone@example.com", "ext-gone");
    String first = (String) data(d, "dsync.user.created").get(0).get("id");

    // as Okta deactivates: deleted only, with the user as it was
    patch(d, scimId, op("replace", null, Map.of("active", false)));
    List<Map<String, Object>> deleted = data(d, "dsync.user.deleted");
    assertThat(deleted, hasSize(1));
    assertThat(deleted.get(0).get("id"), is(first));
    assertThat(deleted.get(0).get("state"), is("active"));
    assertThat(new ArrayList<>(deleted.get(0).keySet()), is(DIRECTORY_USER_KEYS));
    assertThat(data(d, "dsync.user.updated"), is(empty()));

    // again: the API no longer shows it, so nothing
    patch(d, scimId, op("replace", "active", "False"));
    assertThat(data(d, "dsync.user.deleted"), hasSize(1));
    assertThat(data(d, "dsync.user.updated"), is(empty()));

    // reactivated: a new directory user, created
    patch(d, scimId, op("replace", "active", "True"));
    List<Map<String, Object>> created = data(d, "dsync.user.created");
    assertThat(created, hasSize(2));
    String second = (String) created.get(1).get("id");
    assertThat(second, startsWith("directory_user_"));
    assertThat(second, not(first));
    assertThat(created.get(1).get("state"), is("active"));

    // SCIM DELETE: deleted
    scim(d, "Users/" + scimId).delete().then().statusCode(204);
    deleted = data(d, "dsync.user.deleted");
    assertThat(deleted, hasSize(2));
    assertThat(deleted.get(1).get("id"), is(second));
    assertThat(data(d, "dsync.user.updated"), is(empty()));
  }

  /**
   * An Okta directory's deactivation ({@code workos-okta-deactivation.json}, D-115): {@code
   * dsync.user.deleted} with the user as it was, no group removal; Okta's create after it a new
   * directory user, created and in no group.
   */
  @Test
  void anOktaDeactivationDeletesTheDirectoryUser() {
    Dir d = directory("okta scim v2.0");
    String a = create(d, "okta-gone@example.com", "00uoktagone000000001");
    String first = (String) data(d, "dsync.user.created").get(0).get("id");
    createGroup(d, "Okta Ops", null, List.of(a));
    assertThat(data(d, "dsync.group.user_added"), hasSize(1));

    patch(d, a, op("replace", null, Map.of("active", false)));
    List<Map<String, Object>> deleted = data(d, "dsync.user.deleted");
    assertThat(deleted, hasSize(1));
    assertThat(deleted.get(0).get("id"), is(first));
    assertThat(deleted.get(0).get("state"), is("active"));
    assertThat(new ArrayList<>(deleted.get(0).keySet()), is(DIRECTORY_USER_KEYS));
    assertThat(data(d, "dsync.user.updated"), is(empty()));
    assertThat(data(d, "dsync.group.user_removed"), is(empty()));

    String again = create(d, "okta-gone@example.com", "00uoktagone000000001");
    assertThat(again, not(a));
    List<Map<String, Object>> created = data(d, "dsync.user.created");
    assertThat(created, hasSize(2));
    assertThat(created.get(1).get("id"), not(first));
    assertThat(created.get(1).get("state"), is("active"));
    assertThat(data(d, "dsync.group.user_added"), hasSize(1));
    assertThat(data(d, "dsync.user.deleted"), hasSize(1));
  }

  @Test
  void keepMakesDeactivationAnUpdate() {
    Dir d = directory("generic scim v2.0");
    admin(d.env().realm(), "config")
        .body(Map.of("config", Map.of("dsync-inactive-users", "keep")))
        .put()
        .then()
        .statusCode(204);
    String scimId = create(d, "kept@example.com", "ext-kept");
    String id = (String) data(d, "dsync.user.created").get(0).get("id");

    patch(d, scimId, op("replace", "active", false));
    patch(d, scimId, op("replace", "active", true));
    patch(d, scimId, op("replace", "active", false));
    List<Map<String, Object>> updated = data(d, "dsync.user.updated");
    assertThat(updated, hasSize(3));
    assertThat(updated.get(0).get("state"), is("inactive"));
    assertThat(updated.get(0).get("previous_attributes"), is(Map.of("state", "active")));
    assertThat(updated.get(1).get("state"), is("active"));
    assertThat(updated.get(1).get("previous_attributes"), is(Map.of("state", "inactive")));
    assertThat(updated.get(2).get("id"), is(id));
    assertThat(data(d, "dsync.user.deleted"), is(empty()));

    // an inactive directory user deleted by the IdP: deleted, as it was
    scim(d, "Users/" + scimId).delete().then().statusCode(204);
    List<Map<String, Object>> deleted = data(d, "dsync.user.deleted");
    assertThat(deleted, hasSize(1));
    assertThat(deleted.get(0).get("id"), is(id));
    assertThat(deleted.get(0).get("state"), is("inactive"));
    assertThat(data(d, "dsync.user.created"), hasSize(1));
  }

  @Test
  void aRefusedWriteEmitsNothing() {
    Dir d = directory("azure scim v2.0");
    Response refused = scim(d, "Users").body(user("nope@example.com", "not-a-guid")).post();
    assertThat(refused.asString(), refused.statusCode(), is(400));
    assertThat(events(d, "dsync.activated", "dsync.user.created"), is(empty()));
    // and the directory is not linked
    assertThat(
        read(dashboard(getAdminAccessToken(), d.env().realm(), "directories/" + d.id()).get(), 200)
            .get("state"),
        is("validating"));
  }

  // helpers

  private Dir directory(String type) {
    Env env = environment();
    String admin = getAdminAccessToken();
    String domain = "dsync-" + tag() + ".example.com";
    String orgId = createOrg(admin, env, "Dsync " + tag(), domain).getString("id");
    Map<String, Object> d =
        read(
            dashboard(admin, env.realm(), "organizations/" + orgId + "/directory")
                .body(Map.of("name", "Dsync", "type", type))
                .post(),
            201);
    String token =
        (String)
            read(
                    dashboard(admin, env.realm(), "directories/" + d.get("id") + "/tokens").post(),
                    201)
                .get("value");
    return new Dir(env, orgId, (String) d.get("id"), (String) d.get("external_key"), token, domain);
  }

  private void mapDepartment(Dir d) {
    admin(d.env().realm(), "config")
        .body(
            Map.of("config", Map.of("dsync-custom-attributes", "[{\"name\":\"department_name\"}]")))
        .put()
        .then()
        .statusCode(204);
  }

  private RequestSpecification scim(Dir d, String path) {
    return workos(d.env().host(), null, "scim/v2.0/" + d.key() + "/" + path)
        .contentType("application/scim+json")
        .accept("application/scim+json")
        .header("Authorization", "Bearer " + d.token());
  }

  /** Creates a user with a department in the enterprise extension; returns its SCIM id. */
  private String create(Dir d, String email, String externalId) {
    Map<String, Object> body = new LinkedHashMap<>(user(email, externalId));
    body.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:User", ENTERPRISE));
    body.put(ENTERPRISE, Map.of("department", "R&D"));
    return (String) read(scim(d, "Users").body(body).post(), 201).get("id");
  }

  /** Creates a group; returns its SCIM id. */
  private String createGroup(Dir d, String name, String externalId, List<String> members) {
    return (String)
        read(scim(d, "Groups").body(group(name, externalId, members)).post(), 201).get("id");
  }

  private void putGroup(
      Dir d, String scimId, String name, String externalId, List<String> members) {
    Response r = scim(d, "Groups/" + scimId).body(group(name, externalId, members)).put();
    assertThat(r.asString(), r.statusCode(), is(200));
  }

  private void patchGroup(Dir d, String scimId, Map<String, Object> op) {
    Response r =
        scim(d, "Groups/" + scimId)
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                    "Operations",
                    List.of(op)))
            .patch();
    assertThat(r.asString(), r.statusCode(), is(204));
  }

  private static Map<String, Object> group(String name, String externalId, List<String> members) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:Group"));
    if (externalId != null) body.put("externalId", externalId);
    body.put("displayName", name);
    body.put("members", members.stream().map(m -> Map.of("value", m)).toList());
    return body;
  }

  /** The {@code directory_user_…} id of the newest directory user with this {@code idp_id}. */
  private String userId(Dir d, String idpId) {
    List<Map<String, Object>> created = data(d, "dsync.user.created");
    for (int i = created.size() - 1; i >= 0; i--) {
      if (idpId.equals(created.get(i).get("idp_id"))) return (String) created.get(i).get("id");
    }
    throw new AssertionError("no dsync.user.created for " + idpId);
  }

  /** The user's id in the data of a {@code dsync.group.user_added} or {@code user_removed}. */
  private static Object member(Map<String, Object> data) {
    return ((Map<?, ?>) data.get("user")).get("id");
  }

  private static List<Object> names(List<Map<String, Object>> events) {
    return events.stream().map(e -> e.get("event")).toList();
  }

  private void patch(Dir d, String scimId, Map<String, Object> op) {
    Response r =
        scim(d, "Users/" + scimId)
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                    "Operations",
                    List.of(op)))
            .patch();
    assertThat(r.asString(), r.statusCode(), is(200));
  }

  /** The environment's events with these names, oldest first. */
  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> events(Dir d, String... names) {
    // read with Jackson, which keeps the keys' order
    Map<String, Object> page =
        read(
            workos(d.env(), "events")
                .queryParam("events", (Object[]) names)
                .queryParam("limit", 100)
                .get(),
            200);
    return (List<Map<String, Object>>) page.get("data");
  }

  /** The {@code data} of the environment's events with this name, oldest first. */
  private List<Map<String, Object>> data(Dir d, String name) {
    return events(d, name).stream().map(DsyncPayloadsTest::dataOf).toList();
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> dataOf(Map<String, Object> event) {
    return (Map<String, Object>) event.get("data");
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
        Map.of("givenName", "Dir", "familyName", "Synced"),
        "emails",
        List.of(Map.of("value", email, "primary", true)),
        "active",
        true);
  }

  private static Map<String, Object> op(String op, String path, Object value) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("op", op);
    if (path != null) m.put("path", path);
    if (value != null) m.put("value", value);
    return m;
  }

  private static Map<String, Object> read(Response r, int status) {
    assertThat(r.asString(), r.statusCode(), is(status));
    return r.as(new TypeRef<LinkedHashMap<String, Object>>() {});
  }
}
