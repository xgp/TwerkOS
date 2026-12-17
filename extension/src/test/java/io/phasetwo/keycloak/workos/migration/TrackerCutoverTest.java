package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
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
