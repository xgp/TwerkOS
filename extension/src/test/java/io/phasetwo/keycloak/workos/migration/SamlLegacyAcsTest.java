package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;

import io.phasetwo.keycloak.workos.support.SamlIdp;
import io.phasetwo.keycloak.workos.support.WorkOSStub;
import io.restassured.response.Response;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Migration Phase 5 (D-72, D-75): a migrated SAML connection answers on its WorkOS ACS URL. The
 * test IdP signs responses with the JDK; Keycloak's own checks decide, and its error pages say which
 * check refused a response. The AuthnRequest naming the WorkOS ACS URL is checked end to end in the
 * rehearsal, where the IdP refuses any other URL.
 */
class SamlLegacyAcsTest extends AbstractMigrationTest {

  record Setup(
      Env env,
      String key,
      String acs,
      String spEntityId,
      String clientId,
      String alias,
      SamlIdp idp,
      String connId) {}

  Setup setup() throws Exception {
    WorkOSStub.Env src = source();
    var org =
        src.addOrganization(
            "Acme", null, List.<String[]>of(new String[] {"acme-sso.example", "verified"}));
    var conn = src.addConnection(org, "OktaSAML", "Acme Okta");
    Env env = createEnvironment();
    String clientId = "client_SAML" + env.realm().substring(2).toUpperCase() + "XXXXXXXXXXXXXXX";
    admin(env.realm(), "applications")
        .body(
            Map.of(
                "client_id",
                clientId,
                "name",
                "App",
                "redirect_uris",
                List.of("http://localhost:3000/callback")))
        .post()
        .then()
        .statusCode(201);
    String key = "legacy" + env.realm().substring(2);
    String acs = "http://" + env.host() + ":8080/sso/saml/acs/" + key;
    String spEntityId = "https://auth.workos.example/" + key;
    SamlIdp idp = new SamlIdp("https://idp.example/" + key, "idp");
    connect(env, src, false);
    Map<String, Object> entry =
        Map.of(
            "type",
            "saml",
            "acs_url",
            acs,
            "sp_entity_id",
            spEntityId,
            "idp_entity_id",
            idp.entityId,
            "idp_sso_url",
            "https://idp.example/sso/" + key,
            "idp_certificate",
            SamlIdp.pem(Path.of("src/test/resources/migration/test-idp.crt.pem")),
            "sp_encryption_key_pairs",
            List.of(
                Map.of(
                    "private_key",
                        SamlIdp.pem(Path.of("src/test/resources/migration/test-spenc.key.pem")),
                    "certificate",
                        SamlIdp.pem(Path.of("src/test/resources/migration/test-spenc.crt.pem")))));
    admin(env.realm(), "migration", "connections-file")
        .body(Map.of(String.valueOf(conn.get("id")), entry))
        .post()
        .then()
        .statusCode(200)
        .body("staged", is(1));
    startImport(env);
    awaitState(env, "syncing", Duration.ofSeconds(60));
    String alias = String.valueOf(conn.get("id")).toLowerCase().replace('_', '-');
    return new Setup(
        env, key, acs, spEntityId, clientId, alias, idp, String.valueOf(conn.get("id")));
  }

  /** The broker's answer: its status and the error page's summary. */
  String brokerAnswer(Setup s, String samlResponse) {
    Response r = postToLegacyAcs(s, samlResponse, null);
    Matcher msg = Pattern.compile("\"summary\":\\s*\"([^\"]*)\"").matcher(r.asString());
    return r.statusCode() + " " + (msg.find() ? msg.group(1) : "");
  }

  /** POSTs to the legacy ACS and follows its re-post form to the broker endpoint. */
  Response postToLegacyAcs(Setup s, String samlResponse, String relayState) {
    Response form =
        workos(s.env().host(), null, "sso/saml/acs/" + s.key())
            .contentType("application/x-www-form-urlencoded")
            .formParam("SAMLResponse", samlResponse)
            .formParam("RelayState", relayState == null ? "" : relayState)
            .post();
    assertThat(form.statusCode(), is(200));
    String html = form.asString();
    Matcher action = Pattern.compile("action=\"([^\"]+)\"").matcher(html);
    assertThat(action.find(), is(true));
    String brokerUrl = action.group(1).replace("&amp;", "&");
    assertThat(
        brokerUrl,
        is(
            "http://"
                + s.env().host()
                + ":8080/realms/"
                + s.env().realm()
                + "/broker/"
                + s.alias()
                + "/endpoint"));
    String path = brokerUrl.substring(brokerUrl.indexOf("/realms/") + 1);
    return workos(s.env().host(), null, path)
        .contentType("application/x-www-form-urlencoded")
        .formParam("SAMLResponse", samlResponse)
        .formParam("RelayState", relayState == null ? "" : relayState)
        .redirects()
        .follow(false)
        .post();
  }

  @Test
  void theLegacyAcsAcceptsItsDestinationAndRefusesOthers() throws Exception {
    Setup s = setup();
    // the provider: workos-saml, enabled, with the WorkOS SP entity ID and ACS URL
    var idp =
        keycloak
            .realms()
            .realm(s.env().realm())
            .identityProviders()
            .get(s.alias())
            .toRepresentation();
    assertThat(idp.getProviderId(), is("workos-saml"));
    assertThat(idp.isEnabled(), is(true));
    assertThat(idp.getConfig().get("entityId"), is(s.spEntityId()));
    assertThat(idp.getConfig().get("legacyAcsUrl"), is(s.acs()));

    // Keycloak's error pages say which check refused a response (an unsolicited response stops
    // after both checks, with its generic broker error)
    String accepted =
        brokerAnswer(
            s,
            s.idp()
                .response(
                    s.acs(),
                    s.spEntityId(),
                    "a@acme-sso.example",
                    null,
                    s.idp().key,
                    s.idp().cert));
    assertThat(
        accepted, containsString("Unexpected error when authenticating with identity provider"));
    String refused =
        brokerAnswer(
            s,
            s.idp()
                .response(
                    "https://elsewhere.example/acs",
                    s.spEntityId(),
                    "a@acme-sso.example",
                    null,
                    s.idp().key,
                    s.idp().cert));
    assertThat(refused, containsString("Invalid Request"));
    SamlIdp other = new SamlIdp(s.idp().entityId, "other");
    String forged =
        brokerAnswer(
            s,
            s.idp()
                .response(
                    s.acs(), s.spEntityId(), "a@acme-sso.example", null, other.key, other.cert));
    assertThat(forged, containsString("Invalid signature"));
    // the broker URL itself still accepts it: the change only adds the legacy URL
    String broker =
        "http://"
            + s.env().host()
            + ":8080/realms/"
            + s.env().realm()
            + "/broker/"
            + s.alias()
            + "/endpoint";
    assertThat(
        brokerAnswer(
            s,
            s.idp()
                .response(
                    broker, s.spEntityId(), "a@acme-sso.example", null, s.idp().key, s.idp().cert)),
        containsString("Unexpected error when authenticating with identity provider"));

    // an unknown key: WorkOS's not-found envelope
    workos(s.env().host(), null, "sso/saml/acs/nosuchkey")
        .contentType("application/x-www-form-urlencoded")
        .formParam("SAMLResponse", "x")
        .post()
        .then()
        .statusCode(404)
        .body("code", is("entity_not_found"));

    // SP metadata names the legacy ACS URL; the SP encryption key is a passive realm key
    String md =
        workos(s.env().host(), null, "sso/saml/metadata/" + s.key())
            .get()
            .then()
            .statusCode(200)
            .extract()
            .asString();
    assertThat(md, containsString("Location=\"" + s.acs() + "\""));
    var keys = keycloak.realms().realm(s.env().realm()).keys().getKeyMetadata().getKeys();
    assertThat(
        keys.stream()
            .anyMatch(
                k ->
                    "ENC".equals(String.valueOf(k.getUse()))
                        && "PASSIVE".equals(k.getStatus())
                        && k.getCertificate() != null),
        is(true));
  }
}
