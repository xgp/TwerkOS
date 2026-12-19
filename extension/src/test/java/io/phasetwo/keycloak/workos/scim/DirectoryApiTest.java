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
import io.phasetwo.keycloak.workos.util.Json;
import io.restassured.common.mapper.TypeRef;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The WorkOS API's directories (Directory Sync plan §6, P4.1) through raw HTTP: {@code GET
 * /directories} with its filters and WorkOS's absolute cursors, {@code GET /directories/{id}} and
 * its 404, as WorkOS answered in a live probe ({@code .dev/captures/dsync/workos-directories.json},
 * D-101); {@code DELETE /directories/{id}} with {@code dsync.deleted}, the directory's rows gone and
 * the memberships kept, no longer directory-managed (§5.5); the directory's users and groups,
 * current and deprecated routes (P4.2, D-102).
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
    // an organization with a domain adds it last, as WorkOS does (workos-directory-domain.json)
    List<String> withDomain = new java.util.ArrayList<>(DIRECTORY_KEYS);
    withDomain.add("domain");
    assertThat(List.copyOf(one.keySet()), is(withDomain));
    assertThat(one.get("domain"), is(domain));
    assertThat(data.get(1).get("domain"), is(domain));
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
    String orgId = createOrg(admin, env, "Dir API delete " + tag(), "example.com").getString("id");
    Map<String, Object> d = directory(admin, env, orgId, "Doomed", "okta scim v2.0");
    String id = (String) d.get("id");
    String token =
        (String)
            read(dashboard(admin, env.realm(), "directories/" + id + "/tokens").post(), 201)
                .get("value");
    String email = "kept-" + tag() + "@example.com";
    String scimUser =
        (String)
            read(scim(env, d, token, "Users").body(user(email, "00udoomedOKTAuser001")).post(), 201)
                .get("id");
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
    Object directoryUser =
        data(read(workos(env, "directories/" + id + "/users").get(), 200)).get(0).get("id");
    Object directoryGroup =
        data(read(workos(env, "directories/" + id + "/groups").get(), 200)).get(0).get("id");
    read(workos(env, "directory_users/" + directoryUser).get(), 200);
    read(workos(env, "directory_groups/" + directoryGroup).get(), 200);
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
    // and so are its users and groups
    read(workos(env, "directories/" + id + "/users").get(), 404);
    read(workos(env, "directories/" + id + "/groups").get(), 404);
    read(workos(env, "directory_users/" + directoryUser).get(), 404);
    read(workos(env, "directory_groups/" + directoryGroup).get(), 404);
    read(workos(env, "directory_users").queryParam("directory", id).get(), 404);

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
    // no organization_membership event for the members it no longer manages, as WorkOS documents
    // (D-129)
    List<Map<String, Object>> updates = events(env, "organization_membership.updated");
    assertThat(
        updates.stream().map(e -> dataOf(e).get("directory_managed")).toList(),
        not(hasItem(false)));

    // the organization can have a directory again, with a new id and key
    Map<String, Object> again = directory(admin, env, orgId, "Again", null);
    assertThat(again.get("id"), not(is(id)));
    assertThat(ids(list(env, "organization_id", orgId)), contains(again.get("id")));
  }

  static final List<String> USER_KEYS =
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

  static final List<String> GROUP_KEYS =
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

  /**
   * The directory's users and groups (P4.2), current and deprecated routes, as WorkOS answered in a
   * live probe ({@code .dev/captures/dsync/workos-directory-users.json}, D-102): field order,
   * filters, absolute cursors with WorkOS's strict limit, {@code groups} and {@code listMetadata}
   * only on the deprecated routes, their 422s and 404s, a deactivated user hidden, isolation.
   */
  @Test
  void listsAndGetsTheDirectorysUsersAndGroups() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String orgId = createOrg(admin, env, "Dir users " + tag(), "example.com").getString("id");
    Map<String, Object> d = directory(admin, env, orgId, "Users dir", null);
    String dir = (String) d.get("id");
    String token =
        (String)
            read(dashboard(admin, env.realm(), "directories/" + dir + "/tokens").post(), 201)
                .get("value");
    String t = tag();
    String ea = "du-a-" + t + "@example.com",
        eb = "du-b-" + t + "@example.com",
        ec = "du-c-" + t + "@example.com";
    Map<String, String> scimIds = new LinkedHashMap<>();
    for (String e : List.of(ea, eb, ec))
      scimIds.put(
          e, (String) read(scim(env, d, token, "Users").body(user(e)).post(), 201).get("id"));
    read(
        scim(env, d, token, "Groups")
            .body(group("One " + t, "g1-" + t, scimIds.get(ea), scimIds.get(eb)))
            .post(),
        201);
    read(
        scim(env, d, token, "Groups").body(group("Two " + t, "g2-" + t, scimIds.get(eb))).post(),
        201);

    String base = "directories/" + dir;
    // newest first; the key is (created_at, id), as the page sorts it
    Map<String, Object> all =
        read(workos(env, base + "/users").queryParam("order", "asc").get(), 200);
    assertThat(List.copyOf(all.keySet()), contains("object", "data", "list_metadata"));
    List<Map<String, Object>> asc = data(all);
    assertThat(asc.size(), is(3));
    List<Map<String, Object>> sorted = new java.util.ArrayList<>(asc);
    sorted.sort(
        java.util.Comparator.<Map<String, Object>, String>comparing(
                m -> (String) m.get("created_at"))
            .thenComparing(m -> (String) m.get("id")));
    assertThat(asc, is(sorted));
    Map<String, Map<String, Object>> byEmail = new LinkedHashMap<>();
    for (Map<String, Object> u : asc) byEmail.put((String) u.get("email"), u);
    Object a = byEmail.get(ea).get("id"),
        b = byEmail.get(eb).get("id"),
        c = byEmail.get(ec).get("id");
    Object oldest = asc.get(0).get("id"), mid = asc.get(1).get("id"), newest = asc.get(2).get("id");
    assertThat(
        ids(data(read(workos(env, base + "/users").get(), 200))), contains(newest, mid, oldest));

    // a user in WorkOS's field order
    Map<String, Object> ua = read(workos(env, base + "/users/" + a).get(), 200);
    assertThat(List.copyOf(ua.keySet()), is(USER_KEYS));
    assertThat(ua.get("object"), is("directory_user"));
    assertThat(ua.get("directory_id"), is(dir));
    assertThat(ua.get("organization_id"), is(orgId));
    assertThat(ua.get("idp_id"), is("ext-" + ea));
    assertThat(ua.get("first_name"), is("Kept"));
    assertThat(ua.get("emails"), is(List.of()));
    assertThat(ua.get("state"), is("active"));
    assertThat(ua.get("raw_attributes"), is(Map.of()));
    assertThat(ua, is(byEmail.get(ea)));

    // filters
    assertThat(
        Set.copyOf(
            ids(
                data(
                    read(
                        workos(env, base + "/users")
                            .queryParam("group", byName(env, base, "One " + t))
                            .get(),
                        200)))),
        is(Set.of(a, b)));
    assertThat(
        ids(data(read(workos(env, base + "/users").queryParam("idp_id", "ext-" + eb).get(), 200))),
        contains(b));
    assertThat(
        ids(
            data(
                read(
                    workos(env, base + "/users").queryParam("email", ec.toUpperCase()).get(),
                    200))),
        contains(c));
    assertThat(
        data(
            read(
                workos(env, base + "/users")
                    .queryParam("group", "directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA")
                    .get(),
                200)),
        is(empty()));

    // absolute cursors, a strict limit
    Map<String, Object> p1 = read(workos(env, base + "/users").queryParam("limit", 1).get(), 200);
    assertThat(ids(data(p1)), contains(newest));
    assertThat(meta(p1), is(cursors(newest, null)));
    Map<String, Object> newer =
        read(workos(env, base + "/users").queryParam("after", mid).get(), 200);
    assertThat(ids(data(newer)), contains(newest));
    assertThat(meta(newer), is(cursors(newest, null)));
    Map<String, Object> older =
        read(
            workos(env, base + "/users").queryParam("order", "asc").queryParam("before", mid).get(),
            200);
    assertThat(ids(data(older)), contains(oldest));
    assertThat(meta(older), is(cursors(null, oldest)));
    Map<String, Object> fromUnknown =
        read(
            workos(env, base + "/users")
                .queryParam("after", "directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA")
                .get(),
            200);
    assertThat(ids(data(fromUnknown)), contains(newest, mid, oldest));
    assertThat(meta(fromUnknown), is(cursors(oldest, null)));
    Map<String, Object> big =
        read(workos(env, base + "/users").queryParam("limit", 101).get(), 422);
    assertThat(
        Json.write(big),
        is(
            "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"limit\",\"code\":\"limit must not be greater than 100\"}]}"));
    Map<String, Object> both =
        read(
            workos(env, base + "/users").queryParam("after", "x").queryParam("before", "y").get(),
            422);
    assertThat(
        Json.write(both),
        is(
            "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"before\",\"code\":\"Provide either \\\"before\\\" or \\\"after\\\" parameters.\"},{\"field\":\"after\",\"code\":\"Provide either \\\"after\\\" or \\\"before\\\" parameters.\"}]}"));

    // 404s: the directory's, then the user's
    Map<String, Object> noDir = read(workos(env, "directories/" + UNKNOWN + "/users").get(), 404);
    assertThat(noDir.get("message"), is("Directory not found: '" + UNKNOWN + "'."));
    read(workos(env, "directories/" + UNKNOWN + "/users/" + a).get(), 404);
    String unknownUser = "directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA";
    assertThat(
        read(workos(env, base + "/users/" + unknownUser).get(), 404),
        is(
            Map.of(
                "message",
                "Directory User not found: '" + unknownUser + "'.",
                "code",
                "entity_not_found",
                "entity_id",
                unknownUser)));

    // groups
    Map<String, Object> groups = read(workos(env, base + "/groups").get(), 200);
    assertThat(List.copyOf(groups.keySet()), contains("object", "data", "list_metadata"));
    List<Map<String, Object>> gs = data(groups);
    assertThat(gs.size(), is(2));
    assertThat(List.copyOf(gs.get(0).keySet()), is(GROUP_KEYS));
    Object g1 = byName(env, base, "One " + t), g2 = byName(env, base, "Two " + t);
    Map<String, Object> gone = read(workos(env, base + "/groups/" + g1).get(), 200);
    assertThat(List.copyOf(gone.keySet()), is(GROUP_KEYS));
    assertThat(gone.get("idp_id"), is("g1-" + t));
    assertThat(gone.get("name"), is("One " + t));
    assertThat(gone.get("raw_attributes"), is(Map.of()));
    assertThat(
        Set.copyOf(ids(data(read(workos(env, base + "/groups").queryParam("user", b).get(), 200)))),
        is(Set.of(g1, g2)));
    assertThat(
        ids(data(read(workos(env, base + "/groups").queryParam("user", a).get(), 200))),
        contains(g1));
    read(workos(env, base + "/groups").queryParam("limit", 0).get(), 422);
    String unknownGroup = "directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA";
    assertThat(
        read(workos(env, base + "/groups/" + unknownGroup).get(), 404).get("message"),
        is("Directory Group not found: '" + unknownGroup + "'."));

    // the deprecated routes: groups on each user, both spellings of the metadata
    Map<String, Object> dep =
        read(workos(env, "directory_users").queryParam("directory", dir).get(), 200);
    assertThat(
        List.copyOf(dep.keySet()), contains("object", "data", "list_metadata", "listMetadata"));
    List<Map<String, Object>> depUsers = data(dep);
    assertThat(ids(depUsers), contains(newest, mid, oldest));
    List<String> withGroups = new java.util.ArrayList<>(USER_KEYS);
    withGroups.add("groups");
    assertThat(List.copyOf(depUsers.get(0).keySet()), is(withGroups));
    Map<String, Object> depB = read(workos(env, "directory_users/" + b).get(), 200);
    assertThat(List.copyOf(depB.keySet()), is(withGroups));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> bGroups = (List<Map<String, Object>>) depB.get("groups");
    assertThat(ids(bGroups), contains(g1, g2));
    assertThat(List.copyOf(bGroups.get(0).keySet()), is(GROUP_KEYS));
    assertThat(
        Set.copyOf(
            ids(data(read(workos(env, "directory_users").queryParam("group", g1).get(), 200)))),
        is(Set.of(a, b)));
    assertThat(
        ids(
            data(
                read(
                    workos(env, "directory_users")
                        .queryParam("directory", dir)
                        .queryParam("group", g2)
                        .get(),
                    200))),
        contains(b));
    assertThat(
        ids(
            data(
                read(
                    workos(env, "directory_users")
                        .queryParam("directory", dir)
                        .queryParam("idp_id", "ext-" + eb)
                        .get(),
                    200))),
        contains(b));
    assertThat(
        Json.write(read(workos(env, "directory_users").queryParam("email", ec).get(), 422)),
        is(
            "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"directory\",\"code\":\"Please provide either \\\"directory\\\" or \\\"group\\\" parameters.\"},{\"field\":\"group\",\"code\":\"Please provide either \\\"directory\\\" or \\\"group\\\" parameters.\"},{\"field\":\"email\",\"code\":\"The \\\"directory\\\" parameter is required when \\\"email\\\" is provided.\"}]}"));
    read(workos(env, "directory_users").get(), 422);
    read(workos(env, "directory_users").queryParam("directory", UNKNOWN).get(), 404);
    read(workos(env, "directory_users/" + unknownUser).get(), 404);
    Map<String, Object> depGroups =
        read(workos(env, "directory_groups").queryParam("user", b).get(), 200);
    assertThat(
        List.copyOf(depGroups.keySet()),
        contains("object", "data", "list_metadata", "listMetadata"));
    assertThat(Set.copyOf(ids(data(depGroups))), is(Set.of(g1, g2)));
    assertThat(
        Set.copyOf(
            ids(
                data(
                    read(
                        workos(env, "directory_groups").queryParam("directory", dir).get(), 200)))),
        is(Set.of(g1, g2)));
    assertThat(read(workos(env, "directory_groups/" + g2).get(), 200).get("name"), is("Two " + t));
    assertThat(
        Json.write(read(workos(env, "directory_groups").get(), 422)),
        is(
            "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"directory\",\"code\":\"Please provide either \\\"directory\\\" or \\\"user\\\" parameters.\"},{\"field\":\"user\",\"code\":\"Please provide either \\\"directory\\\" or \\\"user\\\" parameters.\"}]}"));
    // WorkOS's bare 404 on this one route
    assertThat(
        read(workos(env, "directory_groups/" + unknownGroup).get(), 404),
        is(Map.of("message", "Not Found")));
    // writes stay unsupported
    assertThat(workos(env, "directory_users/" + a).delete().statusCode(), is(501));

    // a user the IdP deactivates is deleted for the API (the default, D-3)
    Response deactivated =
        scim(env, d, token, "Users/" + scimIds.get(ec))
            .body(
                Map.of(
                    "schemas",
                    List.of("urn:ietf:params:scim:api:messages:2.0:PatchOp"),
                    "Operations",
                    List.of(Map.of("op", "replace", "value", Map.of("active", false)))))
            .patch();
    assertThat(deactivated.asString(), deactivated.statusCode(), is(200));
    assertThat(
        Set.copyOf(ids(data(read(workos(env, base + "/users").get(), 200)))), is(Set.of(a, b)));
    read(workos(env, base + "/users/" + c).get(), 404);
    read(workos(env, "directory_users/" + c).get(), 404);
    assertThat(
        data(read(workos(env, base + "/users").queryParam("email", ec).get(), 200)), is(empty()));

    // another environment sees none of it; the API key is required
    Env other = environment();
    read(workos(other, base + "/users").get(), 404);
    read(workos(other, "directory_users/" + a).get(), 404);
    assertThat(
        read(workos(other, "directory_groups/" + g1).get(), 404),
        is(Map.of("message", "Not Found")));
    assertThat(
        data(read(workos(other, "directory_users").queryParam("group", g1).get(), 200)),
        is(empty()));
    assertThat(
        data(read(workos(other, "directory_groups").queryParam("user", a).get(), 200)),
        is(empty()));
    workos(env.host(), null, base + "/users").get().then().statusCode(401);
  }

  // helpers

  /** The id of the directory's group with this name. */
  private Object byName(Env env, String base, String name) {
    return data(read(workos(env, base + "/groups").queryParam("limit", 100).get(), 200)).stream()
        .filter(g -> name.equals(g.get("name")))
        .findFirst()
        .orElseThrow()
        .get("id");
  }

  private static Map<String, Object> group(String name, String externalId, String... members) {
    return Map.of(
        "schemas",
        List.of("urn:ietf:params:scim:schemas:core:2.0:Group"),
        "externalId",
        externalId,
        "displayName",
        name,
        "members",
        java.util.Arrays.stream(members).map(m -> Map.of("value", m)).toList());
  }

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
    return user(email, "ext-" + email);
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
