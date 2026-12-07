package io.phasetwo.keycloak.workos.migration;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.support.SamlIdp;
import io.phasetwo.keycloak.workos.support.WorkOSStub;
import io.restassured.response.Response;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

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
    return setup(Map.of());
  }

  Setup setup(Map<String, Object> extra) throws Exception {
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
    Map<String, Object> entry = new HashMap<>();
    entry.putAll(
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
                        SamlIdp.pem(Path.of("src/test/resources/migration/test-spenc.crt.pem"))))));
    entry.putAll(extra);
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

  static final Path SP_SIG_KEY = Path.of("src/test/resources/migration/test-spsig.key.pem");
  static final Path SP_SIG_CERT = Path.of("src/test/resources/migration/test-spsig.crt.pem");

  /**
   * D-79: an imported SP signing key pair signs the connection's AuthnRequests (Keycloak's own
   * code, with the imported key as its active key), and SP metadata publishes its certificate and
   * not the environment's.
   */
  @Test
  void anImportedSigningKeySignsAuthnRequestsAndIsInMetadata() throws Exception {
    String certPem = SamlIdp.pem(SP_SIG_CERT);
    Setup s =
        setup(
            Map.of(
                "sp_signing_key_pair",
                Map.of("private_key", SamlIdp.pem(SP_SIG_KEY), "certificate", certPem)));
    var idp =
        keycloak
            .realms()
            .realm(s.env().realm())
            .identityProviders()
            .get(s.alias())
            .toRepresentation();
    assertThat(idp.getConfig().get("wantAuthnRequestsSigned"), is("true"));
    String certBody =
        certPem.replaceAll("-----(BEGIN|END) CERTIFICATE-----", "").replaceAll("\\s", "");
    // the imported key is passive: the environment still signs tokens with its own
    var keys = keycloak.realms().realm(s.env().realm()).keys().getKeyMetadata().getKeys();
    assertThat(
        keys.stream()
            .filter(k -> certBody.equals(k.getCertificate()))
            .allMatch(k -> "PASSIVE".equals(k.getStatus())),
        is(true));
    String realmCert =
        keys.stream()
            .filter(
                k ->
                    "SIG".equals(String.valueOf(k.getUse()))
                        && "ACTIVE".equals(k.getStatus())
                        && "RS256".equals(k.getAlgorithm()))
            .findFirst()
            .orElseThrow()
            .getCertificate();

    // SP metadata: the imported certificate, not the environment's
    String md =
        workos(s.env().host(), null, "sso/saml/metadata/" + s.key())
            .get()
            .then()
            .statusCode(200)
            .extract()
            .asString();
    assertThat(md.replaceAll("\\s", ""), containsString(certBody));
    assertThat(md.replaceAll("\\s", ""), not(containsString(realmCert)));

    // the AuthnRequest: start a sign-in with the connection and follow the browser to the IdP
    // the login theme renders the post form from kcContext.samlPost
    String form = followToIdp(s).replace("\\/", "/");
    Matcher url = Pattern.compile("\"url\":\\s*\"(https://idp\\.example[^\"]*)\"").matcher(form);
    assertThat("the IdP's post form", url.find(), is(true));
    assertThat(url.group(1), startsWith("https://idp.example/sso/" + s.key()));
    Matcher req = Pattern.compile("\"SAMLRequest\":\\s*\"([^\"]+)\"").matcher(form);
    assertThat(req.find(), is(true));
    String xml = new String(Base64.getMimeDecoder().decode(req.group(1)), StandardCharsets.UTF_8);
    assertThat(xml, containsString("AssertionConsumerServiceURL=\"" + s.acs() + "\""));
    X509Certificate imported =
        (X509Certificate)
            CertificateFactory.getInstance("X.509")
                .generateCertificate(
                    new ByteArrayInputStream(certPem.getBytes(StandardCharsets.US_ASCII)));
    assertThat(signatureValid(xml, imported), is(true));
    X509Certificate envCert =
        (X509Certificate)
            CertificateFactory.getInstance("X.509")
                .generateCertificate(
                    new ByteArrayInputStream(Base64.getDecoder().decode(realmCert)));
    assertThat(signatureValid(xml, envCert), is(false));
  }

  /** Authorize with the connection, then follow redirects (with cookies) to the IdP's post form. */
  String followToIdp(Setup s) {
    Map<String, String> cookies = new HashMap<>();
    String next =
        "/user_management/authorize?response_type=code&client_id="
            + s.clientId()
            + "&redirect_uri=http%3A%2F%2Flocalhost%3A3000%2Fcallback&connection_id="
            + s.connId();
    for (int i = 0; i < 10; i++) {
      Response r =
          io.restassured.RestAssured.given()
              .baseUri(getAuthUrl())
              .header("Host", s.env().host() + ":8080")
              .cookies(cookies)
              .urlEncodingEnabled(false)
              .redirects()
              .follow(false)
              .get(next);
      cookies.putAll(r.getCookies());
      if (r.statusCode() == 200) return r.asString();
      assertThat("redirect " + i + ": " + r.asString(), r.statusCode() / 100, is(3));
      URI loc = URI.create(r.getHeader("Location"));
      next = loc.getRawPath() + (loc.getRawQuery() == null ? "" : "?" + loc.getRawQuery());
    }
    throw new AssertionError("no IdP form after 10 redirects");
  }

  /** Validates the request's enveloped XML signature with {@code cert}'s key. */
  static boolean signatureValid(String xml, X509Certificate cert) throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware(true);
    Document doc =
        f.newDocumentBuilder()
            .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    Element root = doc.getDocumentElement();
    root.setIdAttribute("ID", true);
    NodeList sigs = doc.getElementsByTagNameNS(XMLSignature.XMLNS, "Signature");
    assertThat("the AuthnRequest is signed", sigs.getLength(), is(1));
    DOMValidateContext ctx = new DOMValidateContext(cert.getPublicKey(), sigs.item(0));
    return XMLSignatureFactory.getInstance("DOM").unmarshalXMLSignature(ctx).validate(ctx);
  }

  /**
   * D-80: a connection whose WorkOS ACS URL is on WorkOS's own host (not served here) names the new
   * URL on the SSO host in its AuthnRequest, and a response addressed to the new URL is accepted.
   */
  @Test
  void aWorkOSHostedAcsUrlIsReplacedByTheNewUrl() throws Exception {
    Setup s = setup(Map.of("acs_url", "https://auth.workos.example/sso/saml/acs/wos" + "key"));
    String key = "woskey";
    String newUrl = "http://" + s.env().host() + ":8080/sso/saml/acs/" + key;
    String xml = authnRequest(s);
    assertThat(xml, containsString("AssertionConsumerServiceURL=\"" + newUrl + "\""));
    assertThat(xml, not(containsString("auth.workos.example/sso/saml/acs")));
    // the SP entity ID is kept, wherever it points
    assertThat(xml, containsString("<saml:Issuer>" + s.spEntityId() + "</saml:Issuer>"));
    // the new URL is a route of this environment, and the broker accepts a response addressed to it
    Setup routed =
        new Setup(
            s.env(), key, newUrl, s.spEntityId(), s.clientId(), s.alias(), s.idp(), s.connId());
    assertThat(
        brokerAnswer(
            routed,
            s.idp()
                .response(
                    newUrl, s.spEntityId(), "a@acme-sso.example", null, s.idp().key, s.idp().cert)),
        containsString("Unexpected error when authenticating with identity provider"));
    // SP metadata names the new URL
    String md =
        workos(s.env().host(), null, "sso/saml/metadata/" + key)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .asString();
    assertThat(md, containsString("Location=\"" + newUrl + "\""));
  }

  /** The AuthnRequest of a sign-in with the connection, as XML. */
  String authnRequest(Setup s) {
    String form = followToIdp(s).replace("\\/", "/");
    Matcher req = Pattern.compile("\"SAMLRequest\":\\s*\"([^\"]+)\"").matcher(form);
    assertThat("the IdP's post form", req.find(), is(true));
    return new String(Base64.getMimeDecoder().decode(req.group(1)), StandardCharsets.UTF_8);
  }
}
