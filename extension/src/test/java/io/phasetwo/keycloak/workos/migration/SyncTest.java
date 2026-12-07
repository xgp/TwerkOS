package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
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
