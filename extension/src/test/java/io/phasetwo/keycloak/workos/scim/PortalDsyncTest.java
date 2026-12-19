package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;

import io.phasetwo.keycloak.workos.resource.dashboard.AbstractDashboardTest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.ClientRepresentation;

/**
 * The Admin Portal's {@code dsync} intent (Directory Sync plan §8.3, P5.4, D-107): {@code POST
 * /portal/generate_link} accepts it, and the link sends the IT admin to idp-wizard's SCIM wizard
 * for the directory's type, or to the wizard's provider list while the organization has no
 * directory; setup links offer it beside the other features.
 */
class PortalDsyncTest extends AbstractDashboardTest {

  @Test
  void dsyncLinksOpenTheScimWizardOfTheDirectorysType() {
    Env env = environment();
    String admin = getAdminAccessToken();
    wizardClient(env);
    String t = tag();

    // no directory yet: the wizard's provider list, for this organization
    String none = createOrg(admin, env, "Portal dsync none " + t, null).getString("id");
    assertThat(
        target(env, link(env, none)), is(wizardUrl(env, "/wizard/?org_id=" + p2(env, none))));

    // a directory made in TwerkOS: the wizard of its type
    Map<String, String> wizards =
        Map.of("okta scim v2.0", "okta", "azure scim v2.0", "entraid", "generic scim v2.0", "scim");
    for (var w : wizards.entrySet()) {
      String org =
          createOrg(admin, env, "Portal dsync " + w.getValue() + " " + t, null).getString("id");
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("name", "Dir " + w.getValue());
      body.put("type", w.getKey());
      dashboard(admin, env.realm(), "organizations/" + org + "/directory")
          .body(body)
          .post()
          .then()
          .statusCode(201);
      assertThat(
          target(env, link(env, org)),
          is(wizardUrl(env, "/wizard/wizard/" + w.getValue() + "/scim?org_id=" + p2(env, org))));
    }

    // the intents WorkOS has and TwerkOS does not stay 501
    String org = createOrg(admin, env, "Portal dsync other " + t, null).getString("id");
    for (String intent : List.of("audit_logs", "log_streams", "certificate_renewal"))
      workos(env, "portal/generate_link")
          .body(Map.of("organization", org, "intent", intent))
          .post()
          .then()
          .statusCode(501)
          .body("code", is("unsupported_operation"));
  }

  @Test
  void setupLinksOfferDirectorySync() {
    Env env = environment();
    String admin = getAdminAccessToken();
    wizardClient(env);
    String org = createOrg(admin, env, "Setup dsync " + tag(), null).getString("id");
    String link =
        dashboard(admin, env.realm(), "organizations/" + org + "/setup-link")
            .body(Map.of("intents", List.of("sso", "dsync")))
            .post()
            .then()
            .statusCode(201)
            .body("intents", is(List.of("sso", "dsync")))
            .extract()
            .path("link");
    String path = link.replaceFirst("^http://[^/]+/", "");
    String page = workos(env.host(), null, path).get().then().statusCode(200).extract().asString();
    assertThat(page, containsString("Directory Sync"));
    assertThat(page, containsString("value=\"dsync\""));
    String location =
        workos(env.host(), null, path)
            .queryParam("intent", "dsync")
            .redirects()
            .follow(false)
            .get()
            .then()
            .statusCode(302)
            .extract()
            .header("Location");
    assertThat(target(location), is(wizardUrl(env, "/wizard/?org_id=" + p2(env, org))));
    // a setup link for Directory Sync alone goes straight there
    dashboard(admin, env.realm(), "organizations/" + org + "/setup-link")
        .delete()
        .then()
        .statusCode(204);
    String only =
        dashboard(admin, env.realm(), "organizations/" + org + "/setup-link")
            .body(Map.of("intents", List.of("dsync")))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("link");
    assertThat(
        target(env, only.substring(only.lastIndexOf('/') + 1)),
        is(wizardUrl(env, "/wizard/?org_id=" + p2(env, org))));
  }

  /** A one-time {@code dsync} link through the WorkOS API; its token. */
  private String link(Env env, String org) {
    String link =
        workos(env, "portal/generate_link")
            .body(Map.of("organization", org, "intent", "dsync"))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .path("link");
    assertThat(link, startsWith("http://" + env.host() + ":8080/portal/launch/"));
    return link.substring(link.lastIndexOf('/') + 1);
  }

  /** Follows a link once and reads where Phase Two's portal-link token sends the browser. */
  private String target(Env env, String token) {
    return target(
        workos(env, "portal/launch/" + token)
            .redirects()
            .follow(false)
            .get()
            .then()
            .statusCode(302)
            .extract()
            .header("Location"));
  }

  private static String target(String location) {
    assertThat(location, containsString("/login-actions/action-token"));
    assertThat(location, containsString("client_id=idp-wizard"));
    String key = location.replaceAll(".*[?&]key=([^&]+).*", "$1");
    String payload =
        new String(Base64.getUrlDecoder().decode(key.split("\\.")[1]), StandardCharsets.UTF_8);
    // keycloak-orgs 0.210: PortalLinkActionToken keeps its redirect URI as "rdu"
    assertThat(payload, containsString("\"rdu\""));
    return payload.replaceAll(".*\"rdu\"\\s*:\\s*\"([^\"]+)\".*", "$1");
  }

  private String wizardUrl(Env env, String path) {
    return "http://" + env.host() + ":8080/realms/" + env.realm() + path;
  }

  /** The Phase Two organization's ID behind a WorkOS organization. */
  private String p2(Env env, String workosOrgId) {
    String name =
        dashboard(getAdminAccessToken(), env.realm(), "organizations/" + workosOrgId)
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("name");
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + env.realm() + "/orgs")
        .queryParam("search", name)
        .auth()
        .oauth2(getAdminAccessToken())
        .get()
        .then()
        .statusCode(200)
        .extract()
        .path("[0].id");
  }

  /** The wizard's client, as idp-wizard installs it. */
  private void wizardClient(Env env) {
    ClientRepresentation wizard = new ClientRepresentation();
    wizard.setClientId("idp-wizard");
    wizard.setPublicClient(true);
    wizard.setRedirectUris(List.of("/*"));
    keycloak.realms().realm(env.realm()).clients().create(wizard).close();
  }
}
