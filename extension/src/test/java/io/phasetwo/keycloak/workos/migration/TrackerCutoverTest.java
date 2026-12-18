package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import io.phasetwo.keycloak.workos.support.SamlIdp;
import io.phasetwo.keycloak.workos.support.SmtpStub;
import io.phasetwo.keycloak.workos.support.WorkOSStub;
import io.restassured.path.json.JsonPath;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.RealmRepresentation;
import org.testcontainers.Testcontainers;

/** Migration Phases 6 and 8: the SSO tracker, the applications inventory, and cutover. */
class TrackerCutoverTest extends AbstractMigrationTest {
  static SmtpStub smtp;

  @BeforeAll
  static void smtp() throws Exception {
    smtp = new SmtpStub();
    Testcontainers.exposeHostPorts(smtp.port());
  }

  @AfterAll
  static void stopSmtp() throws Exception {
    smtp.close();
  }

  Map<String, Object> samlEntry(String acs, String spEntity) throws Exception {
    Map<String, Object> e = new HashMap<>();
    e.put("type", "saml");
    e.put("acs_url", acs);
    e.put("sp_entity_id", spEntity);
    e.put("idp_entity_id", "https://idp.example/x");
    e.put("idp_sso_url", "https://idp.example/sso");
    e.put("idp_certificate", SamlIdp.pem(Path.of("src/test/resources/migration/test-idp.crt.pem")));
    return e;
  }

  Map<String, Object> connection(Env env, String id) {
    return admin(env.realm(), "migration", "connections", id)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getMap("");
  }

  Map<String, Object> directory(Env env, Object id) {
    return admin(env.realm(), "migration", "directories", String.valueOf(id))
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getMap("");
  }

  Map<String, Object> checklistItem(Env env, String id) {
    List<Map<String, Object>> items =
        admin(env.realm(), "migration", "cutover").get().jsonPath().getList("items");
    return items.stream().filter(i -> id.equals(i.get("id"))).findFirst().orElseThrow();
  }

  /**
   * Directory Sync plan §7.4, §7.5 (D-122): the directory tracker, its token and mapping columns,
   * the IT admin message, verification by the IdP's first request, and the checklist's warnings.
   */
  @Test
  void directoryTracker() throws Exception {
    WorkOSStub.Env src = source();
    var acme = src.addOrganization("Acme Dir", null, List.of());
    src.itContacts.put(String.valueOf(acme.get("id")), List.of("it@acme-d.example"));
    var beta = src.addOrganization("Beta Dir", null, List.of());
    var okta = src.addDirectory(acme, "okta scim v2.0", "Acme Okta");
    var alice =
        src.addDirectoryUser(
            okta, "alice@acme-d.example", "Alice", "D", "00uALICE0000000000011", "active", null);
    src.addDirectoryUser(
        okta, "bob@acme-d.example", "Bob", "D", "00uBOB000000000000011", "active", null);
    var eng = src.addDirectoryGroup(okta, "Engineering", "00gENG00000000000011");
    src.addGroupMember(eng, alice);
    String token = src.scimToken(okta);
    var entra = src.addDirectory(beta, "azure scim v2.0", "Beta Entra");
    var gsuite = src.addDirectory(beta, "gsuite directory", "Beta Google");
    Object key = okta.get("external_key");
    String oktaId = String.valueOf(okta.get("id"));
    String entraId = String.valueOf(entra.get("id"));

    Env env = createEnvironment();
    RealmRepresentation rr = keycloak.realms().realm(env.realm()).toRepresentation();
    rr.setSmtpServer(
        Map.of(
            "host",
            "host.testcontainers.internal",
            "port",
            String.valueOf(smtp.port()),
            "from",
            "noreply@twerkos.test"));
    keycloak.realms().realm(env.realm()).update(rr);
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));

    // the list: the two SCIM directories, and the Google one skipped (not SCIM)
    JsonPath list =
        admin(env.realm(), "migration", "directories")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(list.getList("data.id").size(), is(2));
    assertThat(list.getList("skipped.id"), is(List.of(gsuite.get("id"))));
    assertThat(list.getString("skipped[0].message"), containsString("not supported"));

    // before the token: WorkOS's URL and the new one, the base URL to change, the token to be
    // checked on first use, nothing mapped yet, the organization's IT contact
    Map<String, Object> d = directory(env, oktaId);
    assertThat(d.get("status"), is("not_started"));
    assertThat(d.get("organization_name"), is("Acme Dir"));
    assertThat(String.valueOf(d.get("workos_url")), endsWith("/scim/v2.0/" + key));
    assertThat(String.valueOf(d.get("new_url")), endsWith("/scim/v2.0/" + key));
    assertThat(String.valueOf(d.get("new_url")), not(is(d.get("workos_url"))));
    assertThat(d.get("idp_change"), is("base_url"));
    assertThat(d.get("token_status"), is("checked_on_first_use"));
    assertThat(d.get("users_total"), is(2));
    assertThat(d.get("users_mapped"), is(0));
    assertThat(d.get("groups_total"), is(1));
    assertThat(d.get("groups_mapped"), is(0));
    assertThat(d.get("contact_email"), is("it@acme-d.example"));
    // the message: the new URL, the token unchanged, Okta's screen, nothing secret
    String message = String.valueOf(d.get("message"));
    assertThat(message, containsString(String.valueOf(d.get("new_url"))));
    assertThat(message, containsString("Keep the bearer token"));
    assertThat(message, containsString("Okta"));
    assertThat(message, not(containsString(token)));
    assertThat(message, not(containsString(src.key)));

    // the checklist warns (does not block) for both directories
    assertThat(checklistItem(env, "directories").get("status"), is("warning"));
    assertThat(checklistItem(env, "directories").get("detail"), is("2 not verified yet"));
    assertThat(checklistItem(env, "directory_tokens").get("status"), is("warning"));

    // the operator's statuses; verified is not theirs to set
    admin(env.realm(), "migration", "directories", oktaId)
        .body(Map.of("status", "verified"))
        .patch()
        .then()
        .statusCode(400)
        .body("code", is("invalid_status"));
    admin(env.realm(), "migration", "directories", oktaId)
        .body(Map.of("status", "url_changed", "note", "Okta admin on it"))
        .patch()
        .then()
        .statusCode(200)
        .body("status", is("url_changed"))
        .body("note", is("Okta admin on it"));
    admin(env.realm(), "migration", "directories", "directory_unknown")
        .get()
        .then()
        .statusCode(400)
        .body("code", is("not_found"));

    // the IdP's token entered through the tracker: WorkOS refuses a wrong one; the right one is
    // stored (never echoed) and maps every imported user and group to WorkOS's SCIM ids
    admin(env.realm(), "migration", "directories", oktaId, "token")
        .body(Map.of("value", "se_WRONGwrongWRONGwrong00009"))
        .post()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("value"));
    String entered =
        admin(env.realm(), "migration", "directories", oktaId, "token")
            .body(Map.of("value", token))
            .post()
            .then()
            .statusCode(201)
            .body("token_status", is("known"))
            .body("token_sources", is(List.of("entered")))
            .extract()
            .asString();
    assertThat(entered, not(containsString(token)));
    await(
        "users and groups mapped",
        Duration.ofSeconds(30),
        () -> {
          Map<String, Object> x = directory(env, oktaId);
          return Integer.valueOf(2).equals(x.get("users_mapped"))
                  && Integer.valueOf(1).equals(x.get("groups_mapped"))
              ? true
              : null;
        });
    assertThat(
        String.valueOf(checklistItem(env, "directory_tokens").get("detail")),
        containsString("1 without"));

    // Beta's directory: no IT contact to send to, then one added and the message sent
    admin(env.realm(), "migration", "directories", entraId, "send")
        .post()
        .then()
        .statusCode(400)
        .body("code", is("no_contact"));
    admin(env.realm(), "migration", "directories", entraId)
        .body(Map.of("contact_email", "it@beta-d.example"))
        .patch()
        .then()
        .statusCode(200);
    admin(env.realm(), "migration", "directories", entraId, "send")
        .post()
        .then()
        .statusCode(200)
        .body("status", is("sent"))
        .body("sent_at", notNullValue());
    await(
        "the directory's IT admin message",
        Duration.ofSeconds(20),
        () -> smtp.mails().stream().anyMatch(m -> m.isTo("it@beta-d.example")) ? true : null);

    // the IdP's first SCIM request here: verified, with its time; the checklist counts one left
    workos(env.host(), null, "scim/v2.0/" + key + "/Users")
        .header("Authorization", "Bearer " + token)
        .get()
        .then()
        .statusCode(200);
    Map<String, Object> v = directory(env, oktaId);
    assertThat(v.get("status"), is("verified"));
    assertThat(v.get("verified_at"), notNullValue());
    assertThat(checklistItem(env, "directories").get("detail"), is("1 not verified yet"));
    // the operator's status no longer hides it
    admin(env.realm(), "migration", "directories", oktaId)
        .body(Map.of("status", "not_started"))
        .patch()
        .then()
        .statusCode(200)
        .body("status", is("verified"));
  }

  /**
   * Directory Sync plan §7.1 (D-123): WorkOS has no API for a directory's group-to-role mappings,
   * so the tracker infers them from the imported memberships, says how many memberships confirming
   * them would change, and the operator confirms them.
   */
  @Test
  void directoryRolesInferred() throws Exception {
    WorkOSStub.Env src = source();
    src.addRole("admin", "Admin");
    src.addRole("viewer", "Viewer");
    var acme = src.addOrganization("Acme Roles", null, List.of());
    var dirx = src.addDirectory(acme, "okta scim v2.0", "Acme Roles Okta");
    String[][] people = {
      {"ann", "admin"}, {"ben", "admin"}, {"cat", "viewer"},
      {"dan", "member"}, {"eve", "admin"}, {"fay", "admin"}
    };
    Map<String, Map<String, Object>> du = new java.util.LinkedHashMap<>();
    Map<String, Object> membership = new java.util.HashMap<>();
    int n = 0;
    for (String[] p : people) {
      String email = p[0] + "@acme-r.example";
      var u = src.addUser(email, p[0], "R", true);
      membership.put(p[0], src.addMembership(acme, u, "active", p[1]).get("id"));
      du.put(
          p[0],
          src.addDirectoryUser(
              dirx, email, p[0], "R", String.format("00uROLE%013d", ++n), "active", null));
    }
    var admins = src.addDirectoryGroup(dirx, "Admins", "00gADMINS00000000001");
    for (String p : List.of("ann", "ben", "eve")) src.addGroupMember(admins, du.get(p));
    // all admins because they are also in Admins: says nothing about Leads
    var leads = src.addDirectoryGroup(dirx, "Leads", "00gLEADS000000000001");
    for (String p : List.of("ann", "ben")) src.addGroupMember(leads, du.get(p));
    var viewers = src.addDirectoryGroup(dirx, "Viewers", "00gVIEWERS0000000001");
    src.addGroupMember(viewers, du.get("cat"));
    // mixed roles, and everyone: no single role
    var mixed = src.addDirectoryGroup(dirx, "Mixed", "00gMIXED000000000001");
    for (String p : List.of("ann", "dan")) src.addGroupMember(mixed, du.get(p));
    var everyone = src.addDirectoryGroup(dirx, "Everyone", "00gEVERYONE000000001");
    for (String p : du.keySet()) src.addGroupMember(everyone, du.get(p));
    // fay is an admin in no group: the mappings would make her a member
    String dirId = String.valueOf(dirx.get("id"));

    Env env = createEnvironment();
    connect(env, src, false);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(120));

    Map<String, Object> d = directory(env, dirId);
    @SuppressWarnings("unchecked")
    Map<String, Object> inferred = (Map<String, Object>) d.get("inferred_roles");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> mappings = (List<Map<String, Object>>) inferred.get("mappings");
    assertThat(
        mappings.stream().map(m -> m.get("name") + "=" + m.get("role_slug")).toList(),
        is(List.of("Admins=admin", "Viewers=viewer")));
    assertThat(mappings.get(0).get("group_id"), is(admins.get("id")));
    assertThat(mappings.get(0).get("members"), is(3));
    assertThat(inferred.get("memberships_changed"), is(1));
    // the list does not compute them
    JsonPath list =
        admin(env.realm(), "migration", "directories")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(list.getString("data[0].id"), is(dirId));
    assertThat(list.get("data[0].inferred_roles"), is((Object) null));

    // only inferred groups, as a non-empty list
    admin(env.realm(), "migration", "directories", dirId, "role-mappings")
        .body(Map.of("group_ids", List.of(leads.get("id"))))
        .post()
        .then()
        .statusCode(400)
        .body("code", is("not_inferred"));
    admin(env.realm(), "migration", "directories", dirId, "role-mappings")
        .body(Map.of("group_ids", List.of()))
        .post()
        .then()
        .statusCode(400)
        .body("code", is("invalid_group_ids"));

    // confirmed together: only fay's membership changes, and nothing is inferred any more
    admin(env.realm(), "migration", "directories", dirId, "role-mappings")
        .body(Map.of("group_ids", List.of(admins.get("id"), viewers.get("id"))))
        .post()
        .then()
        .statusCode(200)
        .body("memberships_updated", is(1))
        .body("inferred_roles.mappings", is(List.of()))
        .body("inferred_roles.memberships_changed", is(0));
    // fay, in no mapped group, now has the default role; the others keep theirs
    Map<String, String> expected =
        Map.of(
            "ann", "admin", "ben", "admin", "cat", "viewer", "dan", "member", "eve", "admin", "fay",
            "member");
    for (var e : expected.entrySet())
      workos(env, "user_management/organization_memberships/" + membership.get(e.getKey()))
          .get()
          .then()
          .statusCode(200)
          .body("role.slug", is(e.getValue()));
  }

  @Test
  void trackerAppsAndCutover() throws Exception {
    WorkOSStub.Env src = source();
    var acme =
        src.addOrganization(
            "Acme", null, List.<String[]>of(new String[] {"acme-t.example", "verified"}));
    src.itContacts.put(String.valueOf(acme.get("id")), List.of("it@acme-t.example"));
    var onWorkOS = src.addConnection(acme, "OktaSAML", "On WorkOS host");
    var onOwnHost = src.addConnection(acme, "AzureSAML", "On the customer's host");
    var noFile = src.addConnection(acme, "GenericSAML", "No file entry");
    src.addWebhookEndpoint("https://hooks.example/t", "user.created");
    var someone = src.addUser("someone@acme-t.example", null, null, true);

    Env env = createEnvironment();
    String sso = "sso." + env.realm() + ".example";
    admin(env.realm(), "hostnames")
        .body(Map.of("aliases", List.of(sso)))
        .put()
        .then()
        .statusCode(200);
    // SMTP for the IT admin message
    RealmRepresentation rr = keycloak.realms().realm(env.realm()).toRepresentation();
    rr.setSmtpServer(
        Map.of(
            "host",
            "host.testcontainers.internal",
            "port",
            String.valueOf(smtp.port()),
            "from",
            "noreply@twerkos.test"));
    keycloak.realms().realm(env.realm()).update(rr);
    admin(env.realm(), "applications")
        .body(
            Map.of(
                "client_id",
                "client_TRK" + env.realm().substring(2).toUpperCase() + "XXXXXXXXXXXXXXXX",
                "name",
                "Web app",
                "redirect_uris",
                List.of("https://app.example/callback")))
        .post()
        .then()
        .statusCode(201);

    Map<String, Object> b = new HashMap<>();
    b.put("key", src.key);
    b.put("client_id", src.clientId);
    b.put("accept_key", true);
    b.put("sso_host", sso);
    admin(env.realm(), "migration", "source").body(b).put().then().statusCode(200);
    admin(env.realm(), "migration", "connections-file")
        .body(
            Map.of(
                String.valueOf(onWorkOS.get("id")),
                    samlEntry(
                        "https://auth.workos.example/sso/saml/acs/keyA",
                        "https://auth.workos.example/keyA"),
                String.valueOf(onOwnHost.get("id")),
                    samlEntry(
                        "http://" + sso + "/sso/saml/acs/keyB",
                        "https://auth.workos.example/keyB")))
        .post()
        .then()
        .statusCode(200);
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(60));

    // statuses: not started (on WorkOS's host), no change (already on this environment's host),
    // blocked (no IdP details)
    Map<String, Object> a = connection(env, String.valueOf(onWorkOS.get("id")));
    assertThat(a.get("status"), is("not_started"));
    // the SSO host is served on the environment's port (8080 here)
    assertThat(a.get("new_url"), is("http://" + sso + ":8080/sso/saml/acs/keyA"));
    assertThat(a.get("contact_email"), is("it@acme-t.example"));
    assertThat(connection(env, String.valueOf(onOwnHost.get("id"))).get("status"), is("no_change"));
    assertThat(connection(env, String.valueOf(noFile.get("id"))).get("status"), is("blocked"));
    // the message names the new URL and the unchanged SP entity ID, and nothing secret
    String message = String.valueOf(a.get("message"));
    assertThat(message, containsString("http://" + sso + ":8080/sso/saml/acs/keyA"));
    assertThat(message, containsString("https://auth.workos.example/keyA"));
    assertThat(message, containsString("Okta"));
    assertThat(message, not(containsString("PRIVATE KEY")));
    assertThat(message, not(containsString(src.key)));
    // sending goes to the IT contact after the request commits
    admin(env.realm(), "migration", "connections", String.valueOf(onWorkOS.get("id")), "send")
        .post()
        .then()
        .statusCode(200)
        .body("status", is("sent"));
    await(
        "the IT admin message",
        Duration.ofSeconds(20),
        () -> smtp.mails().stream().anyMatch(m -> m.isTo("it@acme-t.example")) ? true : null);
    admin(env.realm(), "migration", "connections", String.valueOf(onWorkOS.get("id")))
        .body(Map.of("status", "url_added"))
        .patch()
        .then()
        .statusCode(200)
        .body("status", is("url_added"));

    // applications: the app, the webhook receiver, the Events API consumers; a Connect app blocks
    List<Map<String, Object>> apps =
        admin(env.realm(), "migration", "apps").get().jsonPath().getList("data");
    assertThat(apps.size(), is(3));
    Map<String, Object> web =
        apps.stream().filter(x -> "Web app".equals(x.get("name"))).findFirst().orElseThrow();
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> checks = (List<Map<String, Object>>) web.get("checks");
    assertThat(
        checks.stream().filter(c -> "api_key".equals(c.get("id"))).findFirst().get().get("status"),
        is("ok"));
    assertThat(
        checks.stream()
            .filter(c -> "redirect_uris".equals(c.get("id")))
            .findFirst()
            .get()
            .get("status"),
        is("ok"));
    String connect =
        admin(env.realm(), "migration", "apps")
            .body(Map.of("name", "MCP server", "kind", "workos_connect"))
            .post()
            .then()
            .statusCode(201)
            .body("status", is("blocking"))
            .extract()
            .path("id");
    // the imported key is accepted here (O-5)
    workos(env.host(), src.key, "organizations").get().then().statusCode(200);

    // cutover: blocked by the Connect app, the blocked connection, the freeze and DNS
    JsonPath c =
        admin(env.realm(), "migration", "cutover")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(c.getBoolean("ready"), is(false));
    List<String> blockers = c.getList("blockers.id");
    assertThat(blockers.containsAll(List.of("freeze", "dns", "apps", "sso")), is(true));
    admin(env.realm(), "migration", "cutover", "start")
        .post()
        .then()
        .statusCode(400)
        .body("code", is("cutover_blocked"));
    admin(env.realm(), "migration", "apps", connect)
        .body(Map.of("kind", "custom_api"))
        .patch()
        .then()
        .statusCode(200);
    admin(env.realm(), "migration", "connections-file")
        .body(
            Map.of(
                String.valueOf(noFile.get("id")),
                samlEntry(
                    "https://auth.workos.example/sso/saml/acs/keyC",
                    "https://auth.workos.example/keyC")))
        .post()
        .then()
        .statusCode(200)
        .body("applied", is(1));
    admin(env.realm(), "migration", "cutover")
        .body(
            Map.of(
                "freeze_acknowledged",
                true,
                "dns_ready",
                true,
                "tail_seconds",
                60,
                "fallback_days",
                0))
        .put()
        .then()
        .statusCode(200);
    // the last answer is kept so that a timeout says which item still blocks
    String[] lastCutover = {null};
    try {
      await(
          "ready",
          Duration.ofSeconds(30),
          () -> {
            String body = admin(env.realm(), "migration", "cutover").get().asString();
            lastCutover[0] = body;
            return JsonPath.from(body).getBoolean("ready") ? true : null;
          });
    } catch (AssertionError e) {
      throw new AssertionError(e.getMessage() + "; last cutover view: " + lastCutover[0], e);
    }
    JsonPath started =
        admin(env.realm(), "migration", "cutover", "start")
            .post()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(started.getString("state"), is("cutover"));
    assertThat(started.getString("tail_until"), notNullValue());
    // imported webhook endpoints are enabled at cutover (O-2)
    workos(env, "webhook_endpoints")
        .get()
        .then()
        .statusCode(200)
        .body("data[0].status", is("enabled"));
    // finish waits for the tail
    admin(env.realm(), "migration", "finish")
        .post()
        .then()
        .statusCode(400)
        .body("code", is("tail_running"));
    // during the tail, the sync still follows WorkOS
    src.updateUser(someone, "first_name", "InTail");
    await(
        "change during the tail",
        Duration.ofSeconds(30),
        () ->
            "InTail"
                    .equals(
                        workos(env, "user_management/users/" + someone.get("id"))
                            .get()
                            .jsonPath()
                            .getString("first_name"))
                ? true
                : null);
    // after it, the sync stops on its own
    await(
        "tail end",
        Duration.ofSeconds(90),
        () ->
            admin(env.realm(), "migration", "cutover").get().jsonPath().getBoolean("can_finish")
                ? true
                : null);
    src.updateUser(someone, "first_name", "AfterTail");
    admin(env.realm(), "migration", "finish")
        .post()
        .then()
        .statusCode(200)
        .body("state", is("finished"));
    // the stored key is gone (the fallback ended with the cutover: 0 days), and no secret is staged
    JsonPath src2 =
        admin(env.realm(), "migration", "source").get().then().statusCode(200).extract().jsonPath();
    assertThat(src2.getBoolean("key_stored"), is(false));
    assertThat(src2.getInt("staged_passwords"), is(0));
    assertThat(src2.getInt("staged_connections"), is(0));
    // the change after the tail never arrived
    Thread.sleep(2000); // the sync's tick is 500 ms: nothing may arrive in four ticks
    assertThat(
        workos(env, "user_management/users/" + someone.get("id"))
            .get()
            .jsonPath()
            .getString("first_name"),
        is("InTail"));
  }
}
