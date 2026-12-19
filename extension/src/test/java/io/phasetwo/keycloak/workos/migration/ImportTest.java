package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import io.phasetwo.keycloak.workos.support.WorkOSStub;
import io.restassured.path.json.JsonPath;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Migration Phase 2: the bulk import from a WorkOS source (the stub). */
class ImportTest extends AbstractMigrationTest {

  @Test
  void fullImportKeepsEveryIdAndEmitsNoEvents() {
    WorkOSStub.Env src = source();
    var perm = src.addPermission("widgets:read", "Read widgets");
    var editor = src.addRole("editor", "Editor", "widgets:read");
    var acme =
        src.addOrganization(
            "Acme",
            "acme-ext",
            List.of(
                new String[] {"acme.example", "verified"},
                new String[] {"pending.example", "pending"}));
    var globex = src.addOrganization("Globex", null, List.of());
    var orgRole = src.addOrgRole(acme, "org-auditor", "Auditor");
    List<Map<String, Object>> users = new ArrayList<>();
    for (int i = 0; i < 120; i++)
      users.add(src.addUser("user" + i + "@acme.example", "User", "N" + i, true));
    var active = src.addMembership(acme, users.get(0), "active", "editor", "org-auditor");
    var inactive = src.addMembership(acme, users.get(1), "inactive");
    var pending = src.addMembership(globex, users.get(2), "pending");
    src.addMembership(globex, users.get(0), "active");
    var invite = src.addInvitation("user2@acme.example", globex, "pending");
    src.addInvitation("gone@acme.example", acme, "revoked");
    var hook =
        src.addWebhookEndpoint(
            "https://hooks.example/workos", "user.created", "dsync.user.created");
    src.itContacts.put(String.valueOf(acme.get("id")), List.of("it@acme.example"));

    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    JsonPath s = awaitState(env, "syncing", Duration.ofSeconds(120));
    assertThat(s.getString("source.key_last4"), is(src.key.substring(src.key.length() - 4)));
    assertThat(s.getString("source.key"), nullValue());
    assertThat(((Number) step(s, "users").get("ok")).intValue(), is(120));

    // every ID is WorkOS's, through the WorkOS API of TwerkOS
    workos(env, "organizations/" + acme.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("name", is("Acme"))
        .body("external_id", is("acme-ext"))
        .body("metadata.tier", is("gold"));
    JsonPath org = workos(env, "organizations/" + acme.get("id")).get().jsonPath();
    List<Map<String, Object>> domains = org.getList("domains");
    Map<String, Object> verified =
        domains.stream()
            .filter(d -> "acme.example".equals(d.get("domain")))
            .findFirst()
            .orElseThrow();
    assertThat(verified.get("state"), is("verified"));
    assertThat(
        verified.get("id"), is(((Map<?, ?>) ((List<?>) acme.get("domains")).get(0)).get("id")));
    workos(env, "user_management/users/" + users.get(57).get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("email", is("user57@acme.example"))
        .body("last_name", is("N57"));
    workos(env, "user_management/organization_memberships/" + active.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("status", is("active"))
        .body("roles.slug", hasItem("editor"))
        .body("roles.slug", hasItem("org-auditor"));
    workos(env, "user_management/organization_memberships/" + inactive.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("status", is("inactive"));
    // a pending membership is carried by its invitation, which keeps the membership's ID (D-31)
    workos(env, "user_management/invitations/" + invite.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("state", is("pending"))
        .body("organization_id", is(globex.get("id")));
    workos(env, "user_management/organization_memberships/" + pending.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("status", is("pending"));
    workos(env, "authorization/roles/editor")
        .get()
        .then()
        .statusCode(200)
        .body("id", is(editor.get("id")))
        .body("permissions", hasItem("widgets:read"));
    workos(env, "authorization/permissions/widgets:read")
        .get()
        .then()
        .statusCode(200)
        .body("id", is(perm.get("id")));
    workos(env, "authorization/organizations/" + acme.get("id") + "/roles/org-auditor")
        .get()
        .then()
        .statusCode(200)
        .body("id", is(orgRole.get("id")));
    // the webhook endpoint keeps its ID, secret and event types, disabled until cutover
    workos(env, "webhook_endpoints")
        .get()
        .then()
        .statusCode(200)
        .body("data[0].id", is(hook.get("id")))
        .body("data[0].secret", is(hook.get("secret")))
        .body("data[0].status", is("disabled"))
        .body("data[0].events", hasItem("user.created"));

    // no TwerkOS event and no webhook delivery for any of it (plan O-1)
    workos(env, "events")
        .queryParam(
            "events",
            "user.created,organization.created,organization_membership.created,invitation.created,role.created")
        .get()
        .then()
        .statusCode(200)
        .body("data", empty());

    // a re-run changes nothing: every object is skipped as unchanged
    startImport(env);
    JsonPath again = awaitState(env, "syncing", Duration.ofSeconds(120));
    assertThat(((Number) step(again, "users").get("skipped")).intValue(), is(120));
    assertThat(((Number) step(again, "users").get("ok")).intValue(), is(0));
    assertThat(((Number) step(again, "organizations").get("skipped")).intValue(), is(2));
  }

  /**
   * Directory Sync plan §7.2, D-117: a SCIM directory, its users and groups keep WorkOS's ids; a
   * directory user is the AuthKit user with its email when the organization may take it, else a
   * new user; memberships directory-managed; no event; other directory types skipped.
   */
  @Test
  void directoriesUsersAndGroupsKeepWorkOSIds() {
    WorkOSStub.Env src = source();
    var acme =
        src.addOrganization(
            "Acme", null, List.<String[]>of(new String[] {"acme.example", "verified"}));
    var globex = src.addOrganization("Globex", null, List.of());
    var alice = src.addUser("alice@acme.example", "Alice", "Authkit", true);
    var dave = src.addUser("dave@elsewhere.example", "Dave", "Outside", true);
    var aliceMembership = src.addMembership(acme, alice, "active");
    aliceMembership.put("directory_managed", true);
    var okta = src.addDirectory(acme, "okta scim v2.0", "Acme Okta");
    src.addDirectory(globex, "gsuite directory", "Globex Google");
    var dAlice =
        src.addDirectoryUser(
            okta,
            "alice@acme.example",
            "Alice",
            "Directory",
            "00uALICE0000000000001",
            "active",
            Map.of("department", "Engineering"));
    var dBob =
        src.addDirectoryUser(
            okta, "bob@acme.example", "Bob", "New", "00uBOB000000000000001", "active", null);
    var dCarol =
        src.addDirectoryUser(
            okta, "carol@acme.example", "Carol", "Kept", "00uCAROL0000000000001", "inactive", null);
    var dDave =
        src.addDirectoryUser(
            okta,
            "dave@elsewhere.example",
            "Dave",
            "Outside",
            "00uDAVE00000000000001",
            "active",
            null);
    var eng = src.addDirectoryGroup(okta, "Engineering", "Engineering");
    var ops = src.addDirectoryGroup(okta, "Ops", "00gOPS000000000000001");
    src.addGroupMember(eng, dAlice);
    src.addGroupMember(eng, dBob);
    src.addGroupMember(ops, dBob);

    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    JsonPath s = awaitState(env, "syncing", Duration.ofSeconds(120));
    assertThat(((Number) step(s, "directories").get("ok")).intValue(), is(1));
    assertThat(((Number) step(s, "directories").get("skipped")).intValue(), is(1));
    assertThat(((Number) step(s, "directory_users").get("ok")).intValue(), is(3));
    assertThat(((Number) step(s, "directory_users").get("failed")).intValue(), is(1));
    assertThat(((Number) step(s, "directory_groups").get("ok")).intValue(), is(2));
    List<Map<String, Object>> failed = items(env, "failed");
    assertThat(failed.size(), is(1));
    assertThat(failed.get(0).get("workos_id"), is(dDave.get("id")));
    assertThat(String.valueOf(failed.get(0).get("message")), containsString("conflict"));
    List<Map<String, Object>> skipped = items(env, "skipped");
    assertThat(
        skipped.stream().anyMatch(i -> String.valueOf(i.get("message")).contains("not supported")),
        is(true));

    // the directory as WorkOS had it
    String dir = String.valueOf(okta.get("id"));
    workos(env, "directories/" + dir)
        .get()
        .then()
        .statusCode(200)
        .body("organization_id", is(acme.get("id")))
        .body("name", is("Acme Okta"))
        .body("external_key", is(okta.get("external_key")))
        .body("type", is("okta scim v2.0"))
        .body("state", is("linked"))
        .body("created_at", is((String) okta.get("created_at")));
    workos(env, "directories")
        .queryParam("organization_id", globex.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("data", empty());

    // directory users with WorkOS's ids and fields; the inactive one kept as such
    workos(env, "directories/" + dir + "/users/" + dAlice.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("idp_id", is("00uALICE0000000000001"))
        .body("email", is("alice@acme.example"))
        .body("first_name", is("Alice"))
        .body("last_name", is("Directory"))
        .body("state", is("active"))
        .body("custom_attributes.department", is("Engineering"))
        .body("created_at", is((String) dAlice.get("created_at")));
    workos(env, "directories/" + dir + "/users/" + dCarol.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("state", is("inactive"));
    workos(env, "directories/" + dir + "/users/" + dDave.get("id")).get().then().statusCode(404);
    List<String> users =
        workos(env, "directories/" + dir + "/users")
            .queryParam("order", "asc")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("data.id");
    assertThat(users, is(ids(dAlice, dBob, dCarol)));

    // groups and their members
    workos(env, "directories/" + dir + "/groups/" + eng.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("idp_id", is("Engineering"))
        .body("name", is("Engineering"));
    workos(env, "directories/" + dir + "/groups/" + ops.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("idp_id", is("00gOPS000000000000001"));
    List<String> engMembers =
        workos(env, "directories/" + dir + "/users")
            .queryParam("group", eng.get("id"))
            .queryParam("order", "asc")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("data.id");
    assertThat(engMembers, is(ids(dAlice, dBob)));

    // Alice is the AuthKit user, her imported membership now directory-managed; Bob a new user
    workos(env, "user_management/organization_memberships/" + aliceMembership.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("user_id", is(alice.get("id")))
        .body("directory_managed", is(true));
    JsonPath bob =
        workos(env, "user_management/users")
            .queryParam("email", "bob@acme.example")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(bob.getList("data").size(), is(1));
    assertThat(bob.getString("data[0].first_name"), is("Bob"));
    workos(env, "user_management/organization_memberships")
        .queryParam("user_id", bob.getString("data[0].id"))
        .get()
        .then()
        .statusCode(200)
        .body("data[0].organization_id", is(acme.get("id")))
        .body("data[0].directory_managed", is(true))
        .body("data[0].status", is("active"));
    String carolId =
        workos(env, "user_management/users")
            .queryParam("email", "carol@acme.example")
            .get()
            .then()
            .extract()
            .path("data[0].id");
    workos(env, "user_management/organization_memberships")
        .queryParam("user_id", carolId)
        .queryParam("statuses", "inactive")
        .get()
        .then()
        .statusCode(200)
        .body("data[0].status", is("inactive"))
        .body("data[0].directory_managed", is(true));
    // Dave stays the user outside the organization, untouched
    workos(env, "user_management/organization_memberships")
        .queryParam("user_id", dave.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("data", empty());

    // no events (plan O-1), and no token yet: the SCIM URL refuses until one is learned (§7.3)
    workos(env, "events")
        .queryParam(
            "events",
            "dsync.activated,dsync.user.created,dsync.group.created,dsync.group.user_added,organization_membership.created,organization_membership.updated")
        .get()
        .then()
        .statusCode(200)
        .body("data", empty());
    workos(env.host(), null, "scim/v2.0/" + okta.get("external_key") + "/Users")
        .header("Authorization", "Bearer se_notATokenTwerkOSKnows0000")
        .get()
        .then()
        .statusCode(401);

    // a re-run changes nothing; a group's new member arrives on the next run
    startImport(env);
    JsonPath again = awaitState(env, "syncing", Duration.ofSeconds(120));
    assertThat(((Number) step(again, "directory_users").get("skipped")).intValue(), is(3));
    assertThat(((Number) step(again, "directory_groups").get("skipped")).intValue(), is(2));
    src.addGroupMember(ops, dCarol);
    startImport(env);
    JsonPath third = awaitState(env, "syncing", Duration.ofSeconds(120));
    assertThat(((Number) step(third, "directory_groups").get("ok")).intValue(), is(1));
    List<String> opsMembers =
        workos(env, "directories/" + dir + "/users")
            .queryParam("group", ops.get("id"))
            .queryParam("order", "asc")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.id");
    assertThat(opsMembers, is(ids(dBob, dCarol)));
  }

  @SafeVarargs
  private static List<String> ids(Map<String, Object>... objects) {
    List<String> out = new ArrayList<>();
    for (Map<String, Object> o : objects) out.add(String.valueOf(o.get("id")));
    return out;
  }

  @Test
  void aConflictFailsTheItemAndOverwritesNothing() {
    WorkOSStub.Env src = source();
    var u = src.addUser("taken@example.net", "From", "WorkOS", true);
    Env env = createEnvironment();
    // a user made on TwerkOS first, with its own ID
    String local =
        workos(env, "user_management/users")
            .body(Map.of("email", "taken@example.net", "first_name", "Local"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(60));
    List<Map<String, Object>> failed = items(env, "failed");
    assertThat(failed.size(), is(1));
    assertThat(failed.get(0).get("workos_id"), is(u.get("id")));
    assertThat(String.valueOf(failed.get(0).get("message")), containsString("conflict"));
    workos(env, "user_management/users/" + local)
        .get()
        .then()
        .statusCode(200)
        .body("first_name", is("Local"));
    workos(env, "user_management/users/" + u.get("id")).get().then().statusCode(404);
  }

  @Test
  void aWrongKeyIsRefusedAndADifferentSourceNeedsConfirming() {
    Env env = createEnvironment();
    admin(env.realm(), "migration", "source")
        .body(Map.of("key", "sk_test_notAKeyTheStubKnows000000000000"))
        .put()
        .then()
        .statusCode(400)
        .body("code", is("invalid_key"));
    WorkOSStub.Env a = source(), b = source();
    connect(env, a, false);
    admin(env.realm(), "migration", "source")
        .body(Map.of("key", b.key))
        .put()
        .then()
        .statusCode(400)
        .body("code", is("different_source"));
    admin(env.realm(), "migration", "source")
        .body(Map.of("key", b.key, "new_source", true))
        .put()
        .then()
        .statusCode(200);
    // the key is never returned
    String body =
        admin(env.realm(), "migration", "source").get().then().statusCode(200).extract().asString();
    assertThat(body.contains(b.key), is(false));
  }

  @Test
  void aFailedPageResumesWhereItStoppedAndRetryAfterIsHonoured() {
    WorkOSStub.Env src = source();
    List<Map<String, Object>> users = new ArrayList<>();
    for (int i = 0; i < 250; i++)
      users.add(src.addUser("r" + i + "@resume.example", null, null, true));
    String page3 = String.valueOf(users.get(199).get("id")); // the cursor after page 2
    src.failWhen = "/user_management/users?order=asc&limit=100&after=" + page3;
    src.throttleNext.set(2); // the first two requests are 429 with Retry-After: 1
    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    JsonPath failed = awaitState(env, "failed", Duration.ofSeconds(120));
    assertThat(failed.getString("error"), containsString("users"));
    assertThat(((Number) step(failed, "users").get("ok")).intValue(), is(200));
    src.failWhen = null;
    admin(env.realm(), "migration", "resume").post().then().statusCode(200);
    JsonPath done = awaitState(env, "syncing", Duration.ofSeconds(120));
    assertThat(((Number) step(done, "users").get("ok")).intValue(), is(250));
    // pages 1 and 2 were read once: the import resumed from the saved cursor
    long firstPage =
        src.requests.stream()
            .filter(r -> r.equals("/user_management/users?order=asc&limit=100"))
            .count();
    long secondPage =
        src.requests.stream()
            .filter(
                r ->
                    r.equals(
                        "/user_management/users?order=asc&limit=100&after="
                            + users.get(99).get("id")))
            .count();
    assertThat(firstPage, is(1L));
    assertThat(secondPage, is(1L));
    assertThat(src.requests.stream().filter(r -> r.contains(page3)).count(), greaterThan(1L));
  }
}
