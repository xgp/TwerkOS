package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;

import io.phasetwo.keycloak.workos.support.WorkOSStub;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Migration Phase 3: the live sync from the Events API. */
class SyncTest extends AbstractMigrationTest {

  @Test
  void changesOnWorkOSArriveAndEventsApplyOnce() {
    WorkOSStub.Env src = source();
    var acme = src.addOrganization("Acme", null, List.of());
    var gone = src.addOrganization("Gone", null, List.of());
    List<Map<String, Object>> users = new ArrayList<>();
    for (int i = 0; i < 120; i++)
      users.add(src.addUser("s" + i + "@sync.example", "S", "N" + i, true));
    // changed while the bulk import reads page 2: only its event can carry it
    src.hookWhen = "/user_management/users?order=asc&limit=100&after=";
    src.hook = () -> src.updateUser(users.get(0), "first_name", "DuringImport");

    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));
    await(
        "change made during the import",
        Duration.ofSeconds(60),
        () ->
            "DuringImport"
                    .equals(
                        workos(env, "user_management/users/" + users.get(0).get("id"))
                            .get()
                            .jsonPath()
                            .getString("first_name"))
                ? true
                : null);

    // while syncing: change a user, add a membership, delete an organization, add and delete users
    src.updateUser(users.get(5), "last_name", "Renamed");
    var m = src.addMembership(acme, users.get(6), "active");
    src.deleteOrganization(gone);
    var added = src.addUser("new@sync.example", "New", null, true);
    src.deleteUser(users.get(7));
    await(
        "user change",
        Duration.ofSeconds(60),
        () ->
            "Renamed"
                    .equals(
                        workos(env, "user_management/users/" + users.get(5).get("id"))
                            .get()
                            .jsonPath()
                            .getString("last_name"))
                ? true
                : null);
    await(
        "membership",
        Duration.ofSeconds(60),
        () ->
            workos(env, "user_management/organization_memberships/" + m.get("id"))
                        .get()
                        .statusCode()
                    == 200
                ? true
                : null);
    await(
        "organization deleted",
        Duration.ofSeconds(60),
        () ->
            workos(env, "organizations/" + gone.get("id")).get().statusCode() == 404 ? true : null);
    await(
        "user added",
        Duration.ofSeconds(60),
        () ->
            workos(env, "user_management/users/" + added.get("id")).get().statusCode() == 200
                ? true
                : null);
    await(
        "user deleted",
        Duration.ofSeconds(60),
        () ->
            workos(env, "user_management/users/" + users.get(7).get("id")).get().statusCode() == 404
                ? true
                : null);

    // an event delivered twice (the same ID) is applied once
    Map<String, Object> e = src.event("user.updated", users.get(8));
    src.events.add(new LinkedHashMap<>(e));
    await(
        "duplicate event recorded",
        Duration.ofSeconds(60),
        () -> {
          List<Map<String, Object>> evs =
              admin(env.realm(), "migration", "events")
                  .queryParam("limit", 500)
                  .get()
                  .jsonPath()
                  .getList("data");
          long n = evs.stream().filter(x -> e.get("id").equals(x.get("id"))).count();
          return n >= 1 ? n : null;
        });
    List<Map<String, Object>> evs =
        admin(env.realm(), "migration", "events")
            .queryParam("limit", 500)
            .get()
            .jsonPath()
            .getList("data");
    assertThat(evs.stream().filter(x -> e.get("id").equals(x.get("id"))).count(), is(1L));
    assertThat(
        evs.stream().filter(x -> e.get("id").equals(x.get("id"))).findFirst().get().get("attempts"),
        is(1));
    // the sync reports a lag
    await(
        "lag",
        Duration.ofSeconds(30),
        () -> status(env).get("sync_lag_seconds") != null ? true : null);
  }

  /**
   * Directory Sync plan §7.2, D-118: {@code dsync.*} events re-read WorkOS and change the imported
   * directories, directory users and groups, until the directory is verified (the IdP's first
   * authenticated request to TwerkOS); from then on TwerkOS is its source and WorkOS's events,
   * its deletion included, change nothing.
   */
  @Test
  void directoryEventsFollowWorkOSUntilVerified() {
    WorkOSStub.Env src = source();
    var acme =
        src.addOrganization(
            "Acme", null, List.<String[]>of(new String[] {"acme.example", "verified"}));
    var globex = src.addOrganization("Globex", null, List.of());
    var okta = src.addDirectory(acme, "okta scim v2.0", "Acme Okta");
    var alice =
        src.addDirectoryUser(
            okta,
            "alice@acme.example",
            "Alice",
            "Directory",
            "00uALICE0000000000001",
            "active",
            null);
    var eng = src.addDirectoryGroup(okta, "Engineering", "00gENG000000000000001");
    src.addGroupMember(eng, alice);
    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));
    String dir = String.valueOf(okta.get("id"));
    String base = "directories/" + dir;

    // while syncing: a user changed, a user and a group added, the members changed, a directory
    // made on WorkOS after the import
    src.updateDirectoryUser(alice, "last_name", "Renamed");
    var bob =
        src.addDirectoryUser(
            okta, "bob@acme.example", "Bob", "New", "00uBOB000000000000001", "active", null);
    src.addGroupMember(eng, bob);
    src.removeGroupMember(eng, alice);
    var ops = src.addDirectoryGroup(okta, "Ops", "00gOPS000000000000001");
    var entra = src.addDirectory(globex, "azure scim v2.0", "Globex Entra");
    awaitField(env, base + "/users/" + alice.get("id"), "last_name", "Renamed");
    awaitStatus(env, base + "/groups/" + ops.get("id"), 200);
    awaitStatus(env, "directories/" + entra.get("id"), 200);
    await(
        "group members",
        Duration.ofSeconds(60),
        () -> members(env, base, eng).equals(List.of(bob.get("id"))) ? true : null);

    // deletions: a group, a user (made again by WorkOS with a new id), a directory
    src.deleteDirectoryGroup(ops);
    src.deleteDirectoryUser(bob);
    var bobAgain =
        src.addDirectoryUser(
            okta, "bob@acme.example", "Bob", "Again", "00uBOB000000000000001", "active", null);
    src.deleteDirectory(entra);
    awaitStatus(env, base + "/groups/" + ops.get("id"), 404);
    awaitStatus(env, "directories/" + entra.get("id"), 404);
    awaitField(env, base + "/users/" + bobAgain.get("id"), "last_name", "Again");
    workos(env, base + "/users/" + bob.get("id")).get().then().statusCode(404);
    assertThat(members(env, base, eng), is(List.of()));
    // the same Keycloak user, still in the organization
    workos(env, "user_management/users")
        .queryParam("email", "bob@acme.example")
        .get()
        .then()
        .statusCode(200)
        .body("data.size()", is(1));

    // verified: the IdP's first authenticated request arrives at TwerkOS
    String token =
        admin(env.realm(), "dashboard", "directories", dir, "tokens")
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("value");
    workos(env.host(), null, "scim/v2.0/" + okta.get("external_key") + "/Users")
        .header("Authorization", "Bearer " + token)
        .get()
        .then()
        .statusCode(200);
    src.updateDirectoryUser(alice, "first_name", "FromWorkOS");
    var late = src.addDirectoryGroup(okta, "Late", "00gLATE00000000000001");
    src.deleteDirectory(okta);
    Map<String, Object> deleted = src.events.get(src.events.size() - 1);
    Map<String, Object> recorded = awaitEvent(env, String.valueOf(deleted.get("id")));
    assertThat(recorded.get("event"), is("dsync.deleted"));
    assertThat(recorded.get("result"), is("ignored"));
    assertThat(String.valueOf(recorded.get("message")), containsString("verified"));
    workos(env, base).get().then().statusCode(200).body("name", is("Acme Okta"));
    workos(env, base + "/users/" + alice.get("id"))
        .get()
        .then()
        .statusCode(200)
        .body("first_name", is("Alice"));
    workos(env, base + "/groups/" + late.get("id")).get().then().statusCode(404);
    workos(env.host(), null, "scim/v2.0/" + okta.get("external_key") + "/Users")
        .header("Authorization", "Bearer " + token)
        .get()
        .then()
        .statusCode(200);
  }

  private void awaitStatus(Env env, String path, int status) {
    await(
        path + " " + status,
        Duration.ofSeconds(60),
        () -> workos(env, path).get().statusCode() == status ? true : null);
  }

  private void awaitField(Env env, String path, String field, String value) {
    await(
        path + " " + field,
        Duration.ofSeconds(60),
        () -> {
          var r = workos(env, path).get();
          return r.statusCode() == 200 && value.equals(r.jsonPath().getString(field)) ? true : null;
        });
  }

  private List<Object> members(Env env, String base, Map<String, Object> group) {
    return workos(env, base + "/users")
        .queryParam("group", group.get("id"))
        .queryParam("order", "asc")
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList("data.id");
  }

  /** The migration's record of one event, once the sync has handled it. */
  private Map<String, Object> awaitEvent(Env env, String id) {
    return await(
        "event " + id,
        Duration.ofSeconds(60),
        () -> {
          List<Map<String, Object>> evs =
              admin(env.realm(), "migration", "events")
                  .queryParam("limit", 500)
                  .get()
                  .jsonPath()
                  .getList("data");
          return evs.stream().filter(x -> id.equals(x.get("id"))).findFirst().orElse(null);
        });
  }

  @Test
  void aFailingEventHoldsTheCursorAndCanBeSkipped() {
    WorkOSStub.Env src = source();
    var acme = src.addOrganization("Acme", null, List.of());
    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(60));
    // a membership whose user WorkOS has but this server never imported: the handler fails
    var stray = new LinkedHashMap<String, Object>();
    stray.put("object", "user");
    stray.put("id", WorkOSStub.id("user"));
    var m = src.addMembership(acme, stray, "active");
    var later = src.addUser("later@sync.example", null, null, true);
    var failed = awaitState(env, "failed", Duration.ofSeconds(90));
    assertThat(failed.getString("failed_event") != null, is(true));
    // events after it were applied, but the cursor stayed at the failed one
    workos(env, "user_management/users/" + later.get("id")).get().then().statusCode(200);
    admin(env.realm(), "migration", "events", "skip").post().then().statusCode(200);
    awaitState(env, "syncing", Duration.ofSeconds(30));
    workos(env, "user_management/organization_memberships/" + m.get("id"))
        .get()
        .then()
        .statusCode(404);
  }
}
