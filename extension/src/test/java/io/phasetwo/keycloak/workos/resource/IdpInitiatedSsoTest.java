package io.phasetwo.keycloak.workos.resource;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import io.phasetwo.keycloak.workos.support.SamlIdp;
import io.restassured.response.Response;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.IdentityProviderRepresentation;

/**
 * D-135: a sign-in started at the identity provider. The IdP posts an unsolicited signed response
 * (no InResponseTo, no RelayState) to a connection's ACS URL; the browser lands on the default
 * application's default redirect URI with a code and no state, which {@code POST /sso/token}
 * redeems once for the profile. Keycloak's checks still refuse a forged or misaddressed response.
 */
class IdpInitiatedSsoTest extends AbstractTestBase {
  static final String CB = "http://localhost:3000/callback";
  static final String CB2 = "http://localhost:3000/other";
  static final String START = "http://localhost:3001/login";

  record Setup(
      Env env,
      String alias,
      String acs,
      String spEntityId,
      SamlIdp idp,
      String connId,
      String orgId,
      String appA,
      String appB) {}

  /**
   * An environment with an organization owning {@code example-<tag>.com}, a {@code saml}
   * connection (Keycloak's provider id, as idp-wizard makes them), the default application A (two
   * redirect URIs) and application B (with a sign-in endpoint).
   */
  Setup setup() throws Exception {
    Env env = createEnvironment();
    String tag = env.realm().substring(2).toUpperCase();
    String appA = "client_A" + tag;
    String appB = "client_B" + tag;
    admin(env.realm(), "applications")
        .body(Map.of("client_id", appA, "name", "A", "redirect_uris", List.of(CB, CB2)))
        .post()
        .then()
        .statusCode(201);
    admin(env.realm(), "applications")
        .body(
            Map.of(
                "client_id",
                appB,
                "name",
                "B",
                "redirect_uris",
                List.of("http://localhost:3001/callback"),
                "initiate_login_uri",
                START))
        .post()
        .then()
        .statusCode(201);
    String domain = "example-" + tag.toLowerCase() + ".com";
    String orgId =
        workos(env, "organizations")
            .body(
                Map.of(
                    "name",
                    "Acme " + tag,
                    "domain_data",
                    List.of(Map.of("domain", domain, "state", "verified"))))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    String p2Id =
        given()
            .baseUri(getAuthUrl())
            .basePath("realms/" + env.realm() + "/orgs")
            .queryParam("search", "Acme " + tag)
            .auth()
            .oauth2(getAdminAccessToken())
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("[0].id");
    String alias = "acme-saml";
    String spEntityId = "http://" + env.host() + ":8080/realms/" + env.realm();
    SamlIdp idp = new SamlIdp("https://idp.example/" + tag, "idp");
    IdentityProviderRepresentation rep = new IdentityProviderRepresentation();
    rep.setAlias(alias);
    rep.setDisplayName("Acme SSO");
    rep.setProviderId("saml");
    rep.setEnabled(true);
    rep.setTrustEmail(true);
    rep.setHideOnLogin(true);
    rep.setFirstBrokerLoginFlowAlias("first broker login");
    Map<String, String> c = new HashMap<>();
    c.put("entityId", spEntityId);
    c.put("idpEntityId", idp.entityId);
    c.put("singleSignOnServiceUrl", "https://idp.example/sso");
    c.put("postBindingResponse", "true");
    c.put("postBindingAuthnRequest", "true");
    c.put("validateSignature", "true");
    c.put("signingCertificate", idp.certificateBase64());
    c.put("nameIDPolicyFormat", "urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress");
    c.put("principalType", "SUBJECT");
    c.put("syncMode", "FORCE");
    c.put("home.idp.discovery.org", p2Id);
    rep.setConfig(c);
    keycloak.realms().realm(env.realm()).identityProviders().create(rep).close();
    String acs =
        "http://" + env.host() + ":8080/realms/" + env.realm() + "/broker/" + alias + "/endpoint";
    String connId =
        workos(env, "connections")
            .queryParam("organization_id", orgId)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("data[0].id");
    return new Setup(env, alias, acs, spEntityId, idp, connId, orgId, appA, appB);
  }

  String email(Setup s) {
    return "u" + UUID.randomUUID().toString().substring(0, 8) + "@" + domain(s);
  }

  String domain(Setup s) {
    return "example-" + s.env().realm().substring(2).toLowerCase() + ".com";
  }

  String signed(Setup s, String destination, String email) throws Exception {
    return s.idp().response(destination, s.spEntityId(), email, null, s.idp().key, s.idp().cert);
  }

  /** POSTs a SAML response to the ACS URL as the IdP's page would, with the browser's cookies. */
  Response post(Setup s, String samlResponse, String relayState, Map<String, String> cookies) {
    var spec =
        given()
            .baseUri(getAuthUrl())
            .header("Host", s.env().host() + ":8080")
            .cookies(cookies)
            .contentType("application/x-www-form-urlencoded")
            .formParam("SAMLResponse", samlResponse)
            .redirects()
            .follow(false);
    if (relayState != null) spec = spec.formParam("RelayState", relayState);
    Response r = spec.post("/realms/" + s.env().realm() + "/broker/" + s.alias() + "/endpoint");
    cookies.putAll(r.getCookies());
    return r;
  }

  /** Follows the browser's redirects on the environment's host until one leaves it. */
  URI follow(Setup s, Response first, Map<String, String> cookies) {
    Response r = first;
    for (int i = 0; i < 15; i++) {
      assertThat("step " + i + ": " + r.asString(), r.statusCode() / 100, is(3));
      URI loc = URI.create(r.getHeader("Location"));
      if (loc.getHost() != null && !loc.getHost().equals(s.env().host())) return loc;
      r =
          given()
              .baseUri(getAuthUrl())
              .header("Host", s.env().host() + ":8080")
              .cookies(cookies)
              .urlEncodingEnabled(false)
              .redirects()
              .follow(false)
              .get(loc.getRawPath() + (loc.getRawQuery() == null ? "" : "?" + loc.getRawQuery()));
      cookies.putAll(r.getCookies());
    }
    throw new AssertionError("no redirect off the environment's host after 15 steps");
  }

  static Map<String, String> query(URI u) {
    Map<String, String> q = new HashMap<>();
    if (u.getRawQuery() == null) return q;
    for (String p : u.getRawQuery().split("&")) {
      int i = p.indexOf('=');
      q.put(
          p.substring(0, i),
          java.net.URLDecoder.decode(p.substring(i + 1), java.nio.charset.StandardCharsets.UTF_8));
    }
    return q;
  }

  Response token(Setup s, String clientId, String code) {
    return workos(s.env().host(), null, "sso/token")
        .contentType("application/x-www-form-urlencoded")
        .formParam("client_id", clientId)
        .formParam("client_secret", s.env().apiKey())
        .formParam("code", code)
        .formParam("grant_type", "authorization_code")
        .post();
  }

  /** The error page's summary (Keycloak's) or WorkOS error code (the bridge's). */
  static String errorOf(Response r) {
    String code = r.getHeader("X-WorkOS-Error");
    if (code != null) return code;
    Matcher m = Pattern.compile("\"summary\":\\s*\"([^\"]*)\"").matcher(r.asString());
    return m.find() ? m.group(1) : r.asString();
  }

  @Test
  void anUnsolicitedResponseSignsInToTheDefaultRedirectUri() throws Exception {
    Setup s = setup();
    String email = email(s);
    String saml = signed(s, s.acs(), email);
    Map<String, String> cookies = new HashMap<>();
    URI landed = follow(s, post(s, saml, null, cookies), cookies);
    // the default application's default redirect URI (its first), a code and no state
    assertThat(landed.toString(), startsWith(CB + "?"));
    Map<String, String> q = query(landed);
    assertThat(q.get("code"), not(nullValue()));
    assertThat(q.containsKey("state"), is(false));

    // the standalone SSO API redeems it for the profile the connection presented
    Response t = token(s, s.appA(), q.get("code"));
    assertThat(t.asString(), t.statusCode(), is(200));
    assertThat(t.path("profile.email"), is(email));
    assertThat(t.path("profile.connection_id"), is(s.connId()));
    assertThat(t.path("profile.connection_type"), is("GenericSAML"));
    assertThat(t.path("profile.organization_id"), is(s.orgId()));
    // once
    Response again = token(s, s.appA(), q.get("code"));
    assertThat(again.statusCode(), is(400));
    assertThat(again.path("error"), is("invalid_grant"));
    // an AuthKit code exchange does not take an SSO code
    workos(s.env().host(), s.env().apiKey(), "user_management/authenticate")
        .body(
            Map.of(
                "client_id",
                s.appA(),
                "client_secret",
                s.env().apiKey(),
                "grant_type",
                "authorization_code",
                "code",
                q.get("code")))
        .post()
        .then()
        .statusCode(400);

    // the same response again (a replay of the assertion): refused
    Response replay = post(s, saml, null, new HashMap<>());
    assertThat(errorOf(replay), replay.statusCode(), is(400));

    // a second sign-in of the same user (now linked) goes straight through
    Map<String, String> c2 = new HashMap<>();
    URI second = follow(s, post(s, signed(s, s.acs(), email), "", c2), c2);
    assertThat(second.toString(), startsWith(CB + "?"));
    assertThat(token(s, s.appA(), query(second).get("code")).statusCode(), is(200));
  }

  @Test
  void keycloaksChecksStillRefuseABadResponse() throws Exception {
    Setup s = setup();
    String email = email(s);
    // signed by another key
    SamlIdp other = new SamlIdp(s.idp().entityId, "other");
    Response forged =
        post(
            s,
            s.idp().response(s.acs(), s.spEntityId(), email, null, other.key, other.cert),
            null,
            new HashMap<>());
    assertThat(forged.statusCode(), is(400));
    assertThat(errorOf(forged), containsString("Invalid signature"));
    // addressed elsewhere
    Response misaddressed =
        post(s, signed(s, "https://elsewhere.example/acs", email), null, new HashMap<>());
    assertThat(misaddressed.statusCode(), is(400));
    assertThat(errorOf(misaddressed), containsString("Invalid Request"));
    // for another audience
    Response audience =
        post(
            s,
            s.idp()
                .response(
                    s.acs(), "https://other-sp.example", email, null, s.idp().key, s.idp().cert),
            null,
            new HashMap<>());
    assertThat(audience.statusCode(), is(400));
    // a response that answers a request this browser did not make: Keycloak's broker state only
    Response solicited =
        post(
            s,
            s.idp().response(s.acs(), s.spEntityId(), email, "_req1", s.idp().key, s.idp().cert),
            null,
            new HashMap<>());
    assertThat(solicited.statusCode(), is(400));
  }

  @Test
  void relayStateAndTheSwitchRouteIt() throws Exception {
    Setup s = setup();
    // RelayState redirect_uri: another registered URI of the default application
    Map<String, String> c1 = new HashMap<>();
    URI alt = follow(s, post(s, signed(s, s.acs(), email(s)), "redirect_uri=" + CB2, c1), c1);
    assertThat(alt.toString(), startsWith(CB2 + "?code="));
    assertThat(token(s, s.appA(), query(alt).get("code")).statusCode(), is(200));
    // one not registered: refused
    Response unregistered =
        post(
            s,
            signed(s, s.acs(), email(s)),
            "redirect_uri=https://evil.example/cb",
            new HashMap<>());
    assertThat(unregistered.statusCode(), is(400));
    assertThat(errorOf(unregistered), is("redirect_uri_invalid"));

    // RelayState client_id: application B, which has a sign-in endpoint: the browser goes there
    // with
    // the connection, and the application starts an SP-initiated sign-in
    Response toStart =
        post(s, signed(s, s.acs(), email(s)), "client_id=" + s.appB(), new HashMap<>());
    assertThat(toStart.statusCode(), is(302));
    assertThat(toStart.getHeader("Location"), is(START + "?connection_id=" + s.connId()));
    // an unknown client_id: refused
    Response unknown =
        post(s, signed(s, s.acs(), email(s)), "client_id=client_nope", new HashMap<>());
    assertThat(unknown.statusCode(), is(400));
    assertThat(errorOf(unknown), is("client_id_invalid"));

    // the connection's switch off: refused
    var res = keycloak.realms().realm(s.env().realm()).identityProviders().get(s.alias());
    IdentityProviderRepresentation rep = res.toRepresentation();
    rep.getConfig().put("workos.idp_initiated_sso", "false");
    res.update(rep);
    Response off = post(s, signed(s, s.acs(), email(s)), null, new HashMap<>());
    assertThat(off.statusCode(), is(400));
    assertThat(errorOf(off), is("idp_initiated_sso_disabled"));
  }
}
