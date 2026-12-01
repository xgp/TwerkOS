package io.phasetwo.keycloak.workos.resource.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import com.sun.net.httpserver.HttpServer;
import io.phasetwo.keycloak.workos.support.SmtpStub;
import io.restassured.path.json.JsonPath;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.IdentityProviderRepresentation;
import org.testcontainers.Testcontainers;

/**
 * Admin UI step 9: Emails, Events, Webhooks, Admin Portal settings, Domains and the SSO connection
 * page (dashboard spec §11–§14, §4.11; implementation spec §8, §9, §5.7).
 */
class DashboardDeveloperTest extends AbstractDashboardTest {
  private static SmtpStub smtp;
  private static HttpServer receiver;
  private static final AtomicInteger received = new AtomicInteger();

  @BeforeAll
  static void start() throws Exception {
    smtp = new SmtpStub();
    receiver = HttpServer.create(new InetSocketAddress(0), 0);
    receiver.createContext(
        "/hook",
        x -> {
          x.getRequestBody().readAllBytes();
          received.incrementAndGet();
          byte[] b = "nope: this receiver only says no".getBytes(StandardCharsets.UTF_8);
          x.sendResponseHeaders(405, b.length);
          x.getResponseBody().write(b);
          x.close();
        });
    receiver.start();
    Testcontainers.exposeHostPorts(smtp.port(), receiver.getAddress().getPort());
  }

  @AfterAll
  static void stop() throws Exception {
    if (smtp != null) smtp.close();
    if (receiver != null) receiver.stop(0);
  }

  private void useStubSmtp(String token, Env env) {
    dashboard(token, env.realm(), "emails/smtp")
        .body(
            Map.of(
                "host", "host.testcontainers.internal",
                "port", smtp.port(),
                "from", "noreply@" + env.host(),
                "from_display_name", "Tests",
                "auth", true,
                "user", "u",
                "password", "p4ss"))
        .put()
        .then()
        .statusCode(200);
  }

  private List<String> eventNames(Env env, String name) {
    return dashboard(getAdminAccessToken(), env.realm(), "events")
        .queryParam("events", name)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList("data.event");
  }

  // ------------------------------------------------------------------ emails

  @Test
  void anEmailSwitchedOffIsNotSentAndItsEventIsStillEmitted() {
    Env env = environment();
    String admin = getAdminAccessToken();
    useStubSmtp(admin, env);
    // the SMTP password is write-only, and the mask keeps it
    JsonPath s =
        dashboard(admin, env.realm(), "emails/smtp")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(s.getString("password"), is("********"));
    assertThat(s.getBoolean("configured"), is(true));
    Map<String, Object> keep = new HashMap<>(s.getMap(""));
    keep.remove("object");
    keep.remove("configured");
    dashboard(admin, env.realm(), "emails/smtp").body(keep).put().then().statusCode(200);
    assertThat(
        keycloak.realms().realm(env.realm()).toRepresentation().getSmtpServer().get("password"),
        is("**********"));

    JsonPath conf =
        dashboard(admin, env.realm(), "emails/configuration")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(conf.getBoolean("emails.invitation"), is(true));
    dashboard(admin, env.realm(), "emails/configuration")
        .body(Map.of("emails", Map.of("invitation", false)))
        .put()
        .then()
        .statusCode(200)
        .body("emails.invitation", is(false))
        .body("emails.magic_auth", is(true));
    dashboard(admin, env.realm(), "emails/configuration")
        .body(Map.of("emails", Map.of("waitlist", false)))
        .put()
        .then()
        .statusCode(422);

    String t = tag();
    String org = createOrg(admin, env, "Mail " + t, null).getString("id");
    String off = "off-" + t + "@example.com";
    dashboard(admin, env.realm(), "organizations/" + org + "/invitations")
        .body(Map.of("email", off))
        .post()
        .then()
        .statusCode(201);
    // the WorkOS event is emitted although no email is sent
    assertThat(eventNames(env, "invitation.created").size(), is(1));

    dashboard(admin, env.realm(), "emails/configuration")
        .body(Map.of("emails", Map.of("invitation", true)))
        .put()
        .then()
        .statusCode(200);
    String on = "on-" + t + "@example.com";
    dashboard(admin, env.realm(), "organizations/" + org + "/invitations")
        .body(Map.of("email", on))
        .post()
        .then()
        .statusCode(201);
    await(
        "the invitation email to " + on,
        Duration.ofSeconds(20),
        () -> smtp.mails().stream().anyMatch(m -> m.isTo(on)) ? Boolean.TRUE : null);
    // the email switched off was never queued: the decision is taken when the email is asked for
    assertThat(smtp.mails().stream().anyMatch(m -> m.isTo(off)), is(false));
    assertThat(eventNames(env, "invitation.created").size(), is(2));
  }

  @Test
  void theTestEmailGoesToTheSignedInTeamMember() {
    Env env = createEnvironment();
    String member = teamMemberWithRole("dashboard-admin");
    useStubSmtp(getAdminAccessToken(), env);
    String to =
        dashboard(member, env.realm(), "emails/test")
            .post()
            .then()
            .statusCode(200)
            .extract()
            .path("sent_to");
    assertThat(to, startsWith("t-"));
    await(
        "the test email",
        Duration.ofSeconds(10),
        () -> smtp.mails().stream().anyMatch(m -> m.isTo(to)) ? Boolean.TRUE : null);
    // without SMTP there is nothing to test
    dashboard(member, env.realm(), "emails/smtp").delete().then().statusCode(200);
    dashboard(member, env.realm(), "emails/test")
        .post()
        .then()
        .statusCode(400)
        .body("code", is("smtp_not_configured"));
    // field errors come back under their fields
    dashboard(member, env.realm(), "emails/smtp")
        .body(Map.of("host", "", "port", 70000, "from", "nobody"))
        .put()
        .then()
        .statusCode(422)
        .body("errors.field", hasItem("host"))
        .body("errors.field", hasItem("port"))
        .body("errors.field", hasItem("from"));
  }

  // ------------------------------------------------------------------ webhooks

  private String hookUrl() {
    return "http://host.testcontainers.internal:" + receiver.getAddress().getPort() + "/hook";
  }

  @Test
  void testEventsAreMarkedTestResendMakesANewDeliveryAndTheSecretRevealIsAudited() {
    Env env = environment();
    String admin = getAdminAccessToken();
    admin(env.realm(), "config")
        .body(
            Map.of("config", Map.of("webhooks.allow-http", "true", "webhooks.retry-seconds", "60")))
        .put()
        .then()
        .statusCode(204);
    JsonPath ep =
        dashboard(admin, env.realm(), "webhooks")
            .body(Map.of("endpoint_url", hookUrl(), "events", List.of("organization.created")))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    String id = ep.getString("id");
    assertThat(ep.getString("secret"), nullValue());
    assertThat(ep.getString("secret_last4").length(), is(4));

    // the endpoint dialog's tree and the test event's sample
    assertThat(
        dashboard(admin, env.realm(), "webhooks/event-types")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("groups.organization"),
        hasItem("organization.created"));
    JsonPath sample =
        dashboard(admin, env.realm(), "webhooks/samples/user.created")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(sample.getString("data.id"), startsWith("user_01"));
    assertThat(sample.getString("data.id"), not(containsString("EXAMPLE")));

    JsonPath test =
        dashboard(admin, env.realm(), "webhooks/" + id + "/test")
            .body(Map.of("event", "user.created"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    assertThat(test.getBoolean("test"), is(true));
    String deliveryId = test.getString("id");
    JsonPath done =
        await(
            "the test delivery",
            Duration.ofSeconds(20),
            () -> {
              JsonPath d =
                  dashboard(admin, env.realm(), "webhooks/" + id + "/deliveries/" + deliveryId)
                      .get()
                      .then()
                      .statusCode(200)
                      .extract()
                      .jsonPath();
              return d.getInt("attempt") >= 1 ? d : null;
            });
    assertThat(done.getInt("response_status"), is(405));
    assertThat(done.getString("response_body"), containsString("only says no"));
    assertThat(done.getString("request_body.event"), is("user.created"));
    assertThat(done.getString("state"), is("in_progress")); // a retry is scheduled

    // live deliveries are separate from test ones
    createOrg(admin, env, "Hook " + tag(), null);
    await(
        "a live delivery",
        Duration.ofSeconds(20),
        () ->
            dashboard(admin, env.realm(), "webhooks/" + id + "/deliveries")
                        .queryParam("mode", "live")
                        .get()
                        .then()
                        .extract()
                        .jsonPath()
                        .getList("data")
                        .size()
                    == 1
                ? Boolean.TRUE
                : null);
    JsonPath tests =
        dashboard(admin, env.realm(), "webhooks/" + id + "/deliveries")
            .queryParam("mode", "test")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(tests.getList("data.id"), is(List.of(deliveryId)));

    // resend makes a new delivery of the same event
    String again =
        dashboard(admin, env.realm(), "webhooks/" + id + "/deliveries/" + deliveryId + "/resend")
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    assertThat(again, not(equalTo(deliveryId)));
    assertThat(
        dashboard(admin, env.realm(), "webhooks/" + id + "/deliveries")
            .queryParam("mode", "test")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.id")
            .size(),
        is(2));

    // the reveal is audited, and the admin event does not hold the secret
    String secret =
        dashboard(admin, env.realm(), "webhooks/" + id + "/secret/reveal")
            .post()
            .then()
            .statusCode(200)
            .extract()
            .path("secret");
    assertThat(secret.endsWith(ep.getString("secret_last4")), is(true));
    String events = getAdminEvents(env.realm()).then().extract().asString();
    assertThat(events, containsString("webhooks/" + id + "/secret/reveal"));
    assertThat(events, not(containsString(secret)));

    // a disabled endpoint receives nothing, and refuses test events
    dashboard(admin, env.realm(), "webhooks/" + id)
        .body(Map.of("status", "disabled"))
        .put()
        .then()
        .statusCode(200)
        .body("status", is("disabled"));
    dashboard(admin, env.realm(), "webhooks/" + id + "/test")
        .body(Map.of("event", "user.created"))
        .post()
        .then()
        .statusCode(409)
        .body("code", is("endpoint_disabled"));

    // delete needs the phrase
    dashboard(admin, env.realm(), "webhooks/" + id).body(Map.of()).delete().then().statusCode(400);
    dashboard(admin, env.realm(), "webhooks/" + id)
        .body(Map.of("confirm", "DELETE ENDPOINT"))
        .delete()
        .then()
        .statusCode(204);
    dashboard(admin, env.realm(), "webhooks/" + id).get().then().statusCode(404);
  }

  // ------------------------------------------------------------------ events

  @Test
  void eventsFilterByNameOrganizationAndSearchAndExport() {
    Env env = createEnvironment();
    String admin = getAdminAccessToken();
    String a = createOrg(admin, env, "Ev A " + tag(), null).getString("id");
    String b = createOrg(admin, env, "Ev B " + tag(), null).getString("id");
    dashboard(admin, env.realm(), "organizations/" + a)
        .body(Map.of("name", "Ev A renamed"))
        .put()
        .then()
        .statusCode(200);

    JsonPath all =
        dashboard(admin, env.realm(), "events").get().then().statusCode(200).extract().jsonPath();
    // newest first
    assertThat(all.getString("data[0].event"), is("organization.updated"));
    assertThat(all.getString("data[0].organization_id"), is(a));

    List<String> ofA =
        dashboard(admin, env.realm(), "events")
            .queryParam("organization_id", a)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.event");
    assertThat(ofA, is(List.of("organization.updated", "organization.created")));
    assertThat(eventNames(env, "organization.created").size(), is(2));
    assertThat(
        dashboard(admin, env.realm(), "events")
            .queryParam("organization_id", "org_unknown")
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data")
            .size(),
        is(0));
    String id = all.getString("data[0].id");
    assertThat(
        dashboard(admin, env.realm(), "events")
            .queryParam("q", id)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getList("data.id"),
        is(List.of(id)));
    dashboard(admin, env.realm(), "events/" + id).get().then().statusCode(200).body("id", is(id));
    dashboard(admin, env.realm(), "events")
        .queryParam("range_start", "yesterday")
        .get()
        .then()
        .statusCode(422);
    // paging
    JsonPath first =
        dashboard(admin, env.realm(), "events")
            .queryParam("limit", 1)
            .get()
            .then()
            .extract()
            .jsonPath();
    assertThat(first.getString("list_metadata.after"), is(id));
    assertThat(
        dashboard(admin, env.realm(), "events")
            .queryParam("limit", 1)
            .queryParam("after", id)
            .get()
            .then()
            .extract()
            .jsonPath()
            .getString("data[0].event"),
        is("organization.created"));

    String csv =
        dashboard(admin, env.realm(), "events/export")
            .queryParam("format", "csv")
            .queryParam("organization_id", b)
            .get()
            .then()
            .statusCode(200)
            .header("Content-Disposition", containsString("attachment"))
            .extract()
            .asString();
    assertThat(csv, startsWith("id,event,created_at,organization_id,user_id,data\n"));
    assertThat(csv.lines().count(), is(2L));
    String jsonl =
        dashboard(admin, env.realm(), "events/export")
            .queryParam("format", "jsonl")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .asString();
    assertThat(jsonl.lines().count(), is(3L));
  }

  // ------------------------------------------------------------------ connections

  private String orgWithConnection(
      Env env, String alias, String providerId, Map<String, String> c) {
    String admin = getAdminAccessToken();
    String name = "Conn " + tag();
    String org = createOrg(admin, env, name, null).getString("id");
    String p2Id =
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
            .path("[0].id");
    IdentityProviderRepresentation idp = new IdentityProviderRepresentation();
    idp.setAlias(alias);
    idp.setDisplayName(alias);
    idp.setProviderId(providerId);
    idp.setEnabled(true);
    idp.setHideOnLogin(true);
    Map<String, String> config = new HashMap<>(c);
    config.put("home.idp.discovery.org", p2Id);
    idp.setConfig(config);
    keycloak.realms().realm(env.realm()).identityProviders().create(idp).close();
    return org;
  }

  private String connectionOf(Env env, String org) {
    return dashboard(getAdminAccessToken(), env.realm(), "organizations/" + org)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .path("connections[0].id");
  }

  @Test
  void theConnectionPageRenamesDisablesConfiguresAndDeletes() {
    Env env = createEnvironment();
    String admin = getAdminAccessToken();
    String org = orgWithConnection(env, "oidc-" + tag(), "oidc", Map.of("clientId", "x"));
    String id = connectionOf(env, org);

    JsonPath c =
        dashboard(admin, env.realm(), "connections/" + id)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(c.getString("protocol"), is("oidc"));
    // no issuer yet: not configured, so Inactive although enabled
    assertThat(c.getBoolean("configuration_complete"), is(false));
    assertThat(c.getString("state"), is("inactive"));
    assertThat(c.getString("service_provider.redirect_uri"), containsString("/broker/"));
    assertThat(c.getString("attribute_mapping[1].idp_field"), is("email"));

    // Edit configuration reads the discovery document with Keycloak's own importer
    String discovery =
        "http://localhost:8080/realms/" + env.realm() + "/.well-known/openid-configuration";
    dashboard(admin, env.realm(), "connections/" + id + "/configuration")
        .body(
            Map.of(
                "discovery_endpoint", discovery,
                "client_id", "acme",
                "client_secret", "s3cret",
                "auth_method", "private_key_jwt",
                "signing_algorithm", "HS256"))
        .put()
        .then()
        .statusCode(422)
        .body("errors.field", hasItem("signing_algorithm"));
    JsonPath configured =
        dashboard(admin, env.realm(), "connections/" + id + "/configuration")
            .body(
                Map.of(
                    "discovery_endpoint", discovery,
                    "client_id", "acme",
                    "client_secret", "s3cret",
                    "auth_method", "client_secret_post",
                    "signing_algorithm", "RS256",
                    "use_userinfo", false,
                    "require_pkce", true))
            .put()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(configured.getString("state"), is("active"));
    assertThat(configured.getString("identity_provider.client_secret"), is("********"));
    assertThat(configured.getBoolean("identity_provider.require_pkce"), is(true));
    // the discovery document names the environment's own origin (its frontend URL)
    assertThat(
        configured.getString("identity_provider.issuer"),
        is("http://" + env.host() + ":8080/realms/" + env.realm()));
    var stored =
        keycloak.realms().realm(env.realm()).identityProviders().findAll().stream()
            .filter(i -> i.getProviderId().equals("oidc"))
            .findFirst()
            .orElseThrow();
    assertThat(stored.getConfig().get("clientSecret"), is(notNullValue()));
    assertThat(stored.getConfig().get("pkceMethod"), is("S256"));
    assertThat(
        stored.getConfig().get("tokenUrl"), containsString("/protocol/openid-connect/token"));
    // an unreadable discovery document is a field error; production wants https
    dashboard(admin, env.realm(), "connections/" + id + "/configuration")
        .body(
            Map.of(
                "discovery_endpoint", "http://localhost:8080/nothing-here",
                "client_id", "acme",
                "client_secret", "********"))
        .put()
        .then()
        .statusCode(422)
        .body("errors.field", hasItem("discovery_endpoint"));

    // rename and disable
    dashboard(admin, env.realm(), "connections/" + id)
        .body(Map.of("name", "Acme SSO"))
        .put()
        .then()
        .statusCode(200)
        .body("name", is("Acme SSO"));
    dashboard(admin, env.realm(), "connections/" + id)
        .body(Map.of("enabled", false))
        .put()
        .then()
        .statusCode(200)
        .body("state", is("inactive"));
    assertThat(eventNames(env, "connection.deactivated").size(), is(1));
    // a disabled connection still shows on the organization page
    assertThat(connectionOf(env, org), is(id));
    dashboard(admin, env.realm(), "connections/" + id)
        .body(Map.of("enabled", true))
        .put()
        .then()
        .statusCode(200)
        .body("state", is("active"));
    assertThat(eventNames(env, "connection.activated").size(), is(1));

    dashboard(admin, env.realm(), "connections/" + id)
        .body(Map.of("confirm", "DELETE"))
        .delete()
        .then()
        .statusCode(400);
    dashboard(admin, env.realm(), "connections/" + id)
        .body(Map.of("confirm", "DELETE CONNECTION"))
        .delete()
        .then()
        .statusCode(204);
    dashboard(admin, env.realm(), "connections/" + id).get().then().statusCode(404);
    assertThat(eventNames(env, "connection.deleted").size(), is(1));
  }

  @Test
  void aSamlConnectionIsConfiguredByHandWithTheCertificateExpiry() {
    Env env = createEnvironment();
    String admin = getAdminAccessToken();
    String org = orgWithConnection(env, "saml-" + tag(), "saml", Map.of());
    String id = connectionOf(env, org);
    String cert =
        keycloak.realms().realm(env.realm()).keys().getKeyMetadata().getKeys().stream()
            .filter(k -> k.getCertificate() != null)
            .findFirst()
            .orElseThrow()
            .getCertificate();

    dashboard(admin, env.realm(), "connections/" + id + "/configuration")
        .body(
            Map.of(
                "mode",
                "manual",
                "saml_entity_id",
                "urn:acme",
                "saml_idp_url",
                "ftp://x",
                "certificate",
                "junk"))
        .put()
        .then()
        .statusCode(422)
        .body("errors.field", hasItem("saml_idp_url"))
        .body("errors.field", hasItem("certificate"));
    JsonPath c =
        dashboard(admin, env.realm(), "connections/" + id + "/configuration")
            .body(
                Map.of(
                    "mode", "manual",
                    "saml_entity_id", "urn:acme",
                    "saml_idp_url", "https://idp.acme.test/sso",
                    "certificate",
                        "-----BEGIN CERTIFICATE-----\n" + cert + "\n-----END CERTIFICATE-----"))
            .put()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(c.getString("state"), is("active"));
    assertThat(c.getString("identity_provider.entity_id"), is("urn:acme"));
    assertThat(c.getString("identity_provider.certificates[0].expires_at"), is(notNullValue()));
    assertThat(c.getString("service_provider.acs_url"), containsString("/broker/saml-"));
    assertThat(
        c.getString("service_provider.metadata_url"), containsString("/endpoint/descriptor"));
    assertThat(c.getString("attribute_mapping[0].idp_field"), is("NameID"));
  }

  @Test
  void configureManuallyOpensTheWizardAtTheProvider() {
    Env env = environment();
    String admin = getAdminAccessToken();
    String name = "Wiz " + tag();
    String org = createOrg(admin, env, name, null).getString("id");
    String p2Id =
        given()
            .baseUri(getAuthUrl())
            .basePath("realms/" + env.realm() + "/orgs")
            .queryParam("search", name)
            .auth()
            .oauth2(admin)
            .get()
            .then()
            .extract()
            .path("[0].id");
    // the wizard's client, as idp-wizard installs it
    ClientRepresentation wizard = new ClientRepresentation();
    wizard.setClientId("idp-wizard");
    wizard.setPublicClient(true);
    wizard.setRedirectUris(List.of("/*"));
    keycloak.realms().realm(env.realm()).clients().create(wizard).close();

    assertThat(
        dashboard(admin, env.realm(), "connections/providers")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("data.id"),
        hasItem("okta"));
    dashboard(admin, env.realm(), "organizations/" + org + "/connections/setup")
        .body(Map.of("provider", "okta", "protocol", "ldap"))
        .post()
        .then()
        .statusCode(422);
    String link =
        dashboard(admin, env.realm(), "organizations/" + org + "/connections/setup")
            .body(Map.of("provider", "okta", "protocol", "saml"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("link");
    String token = link.substring(link.lastIndexOf('/') + 1);
    String location =
        workos(env, "portal/launch/" + token)
            .redirects()
            .follow(false)
            .get()
            .then()
            .statusCode(302)
            .extract()
            .header("Location");
    String key = location.replaceAll(".*[?&]key=([^&]+).*", "$1");
    String payload =
        new String(Base64.getUrlDecoder().decode(key.split("\\.")[1]), StandardCharsets.UTF_8);
    assertThat(payload, containsString("/wizard/wizard/okta/saml?org_id=" + p2Id));
    // the link is single-use
    workos(env, "portal/launch/" + token).redirects().follow(false).get().then().statusCode(400);
  }

  // ------------------------------------------------------------------ portal, domains, permissions

  @Test
  void adminPortalSettingsAreStoredAndDomainsAreRead() {
    Env env = createEnvironment();
    String admin = getAdminAccessToken();
    JsonPath p =
        dashboard(admin, env.realm(), "admin-portal")
            .body(
                Map.of(
                    "logo_redirect_url", "http://localhost:3000",
                    "success_url_sso", "https://app.example.com/sso-done"))
            .put()
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    assertThat(p.getString("logo_redirect_url"), is("http://localhost:3000"));
    assertThat(p.getBoolean("urls_applied"), is(false));
    withType(env, "production");
    dashboard(admin, env.realm(), "admin-portal")
        .body(Map.of("success_url_domain_verification", "http://app.example.com"))
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("success_url_domain_verification"));

    JsonPath d =
        dashboard(admin, env.realm(), "domains").get().then().statusCode(200).extract().jsonPath();
    assertThat(d.getString("environment_type"), is("production"));
    assertThat(d.getString("data.find { it.id == 'authkit' }.value"), is(env.host()));
    assertThat(
        d.getString("data.find { it.id == 'admin_portal' }.value"),
        is("http://" + env.host() + ":8080/realms/" + env.realm() + "/portal"));
  }

  @Test
  void aSupportViewerReadsAndCannotWrite() {
    Env env = createEnvironment();
    String viewer = supportViewer(env.realm());
    String org = orgWithConnection(env, "ro-" + tag(), "oidc", Map.of("clientId", "x"));
    String conn = connectionOf(env, org);
    for (String path : List.of("events", "webhooks", "webhooks/event-types"))
      dashboard(viewer, env.realm(), path).get().then().statusCode(200);
    for (String path : List.of("emails/configuration", "emails/smtp", "admin-portal", "domains"))
      dashboard(viewer, env.realm(), path).get().then().statusCode(200);
    // the Support Viewer has no identity-provider role
    dashboard(viewer, env.realm(), "connections/" + conn).get().then().statusCode(403);

    Map<String, Object> any = Map.of("x", 1);
    dashboard(viewer, env.realm(), "webhooks").body(any).post().then().statusCode(403);
    dashboard(viewer, env.realm(), "webhooks/we_x").body(any).put().then().statusCode(403);
    dashboard(viewer, env.realm(), "webhooks/we_x").body(any).delete().then().statusCode(403);
    dashboard(viewer, env.realm(), "webhooks/we_x/secret/reveal").post().then().statusCode(403);
    dashboard(viewer, env.realm(), "webhooks/we_x/test").body(any).post().then().statusCode(403);
    dashboard(viewer, env.realm(), "webhooks/we_x/deliveries/whd_x/resend")
        .post()
        .then()
        .statusCode(403);
    dashboard(viewer, env.realm(), "emails/configuration").body(any).put().then().statusCode(403);
    dashboard(viewer, env.realm(), "emails/smtp").body(any).put().then().statusCode(403);
    dashboard(viewer, env.realm(), "emails/smtp").delete().then().statusCode(403);
    dashboard(viewer, env.realm(), "emails/test").post().then().statusCode(403);
    dashboard(viewer, env.realm(), "admin-portal").body(any).put().then().statusCode(403);
    dashboard(viewer, env.realm(), "connections/" + conn).body(any).put().then().statusCode(403);
    dashboard(viewer, env.realm(), "connections/" + conn + "/configuration")
        .body(any)
        .put()
        .then()
        .statusCode(403);
    dashboard(viewer, env.realm(), "connections/" + conn).body(any).delete().then().statusCode(403);
    dashboard(viewer, env.realm(), "organizations/" + org + "/connections/setup")
        .body(any)
        .post()
        .then()
        .statusCode(403);
  }
}
