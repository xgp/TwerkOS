package io.phasetwo.keycloak.workos.resource.dashboard;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.RealmRepresentation;

/**
 * Admin UI step 8: the branding API (uploads, validation, the derived Phase Two keys, Reset), and
 * the sign-in theme's view of the realm: only {@code _providerConfig.branding.login} reaches the
 * page (the Keycloakify patch copied from Auth.it).
 */
class DashboardBrandingTest extends AbstractDashboardTest {

  private static String png(int w, int h) throws Exception {
    BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(img, "png", out);
    return Base64.getEncoder().encodeToString(out.toByteArray());
  }

  private io.restassured.response.Response upload(
      String token, Env env, String kind, String type, String data) {
    return dashboard(token, env.realm(), "branding/assets")
        .body(Map.of("kind", kind, "variant", "light", "content_type", type, "data", data))
        .post();
  }

  @Test
  void uploadsAreCheckedAndServedFromTheAssetStore() throws Exception {
    Env env = environment();
    String admin = getAdminAccessToken();
    upload(admin, env, "logo", "image/png", png(100, 100))
        .then()
        .statusCode(422)
        .body("errors[0].field", is("file"))
        .body("errors[0].message", is("At least 160 pixels high"));
    upload(admin, env, "logo_icon", "image/png", png(320, 160))
        .then()
        .statusCode(422)
        .body("errors[0].message", is("A logo icon is square (1:1)"));
    upload(admin, env, "logo", "image/gif", png(200, 200)).then().statusCode(422);
    upload(
            admin,
            env,
            "favicon",
            "image/png",
            Base64.getEncoder().encodeToString(new byte[101 * 1024]))
        .then()
        .statusCode(422)
        .body("errors[0].message", is("Must be under 100 KB"));
    // an SVG loses its script
    String svg =
        "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><script>alert(1)</script>"
            + "<rect width=\"10\" height=\"10\" onload=\"alert(2)\"/></svg>";
    String url =
        upload(
                admin,
                env,
                "logo",
                "image/svg+xml",
                Base64.getEncoder().encodeToString(svg.getBytes()))
            .then()
            .statusCode(201)
            .extract()
            .path("url");
    assertThat(url, startsWith("/realms/" + env.realm() + "/workos/assets/"));
    String served =
        given()
            .baseUri(getAuthUrl())
            .get(url)
            .then()
            .statusCode(200)
            .header("Content-Security-Policy", containsString("sandbox"))
            .extract()
            .asString();
    assertThat(served, not(containsString("script")));
    assertThat(served, not(containsString("onload")));
    // a Support viewer may read the branding but not change it
    String viewer = supportViewer(env.realm());
    dashboard(viewer, env.realm(), "branding").get().then().statusCode(200);
    upload(viewer, env, "logo", "image/png", png(200, 200)).then().statusCode(403);
    dashboard(viewer, env.realm(), "branding")
        .body(Map.of("display_name", "x", "login", Map.of()))
        .put()
        .then()
        .statusCode(403);
  }

  @Test
  void saveValidatesDerivesThePhaseTwoKeysAndResets() {
    Env env = environment();
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "branding")
        .body(Map.of("display_name", "Acme", "login", Map.of("buttonBackgroundLight", "red")))
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("buttonBackgroundLight"));
    dashboard(admin, env.realm(), "branding")
        .body(Map.of("display_name", " ", "login", Map.of()))
        .put()
        .then()
        .statusCode(422)
        .body("errors[0].field", is("display_name"));
    dashboard(admin, env.realm(), "branding")
        .body(
            Map.of(
                "display_name",
                "Acme",
                "login",
                Map.of(
                    "buttonBackgroundLight", "e11d48",
                    "pageBackgroundDark", "111827",
                    "borderRadius", "8px",
                    "textFont", "Inter",
                    "unknownKey", "dropped")))
        .put()
        .then()
        .statusCode(200)
        .body("display_name", is("Acme"))
        .body("login.buttonBackgroundLight", is("e11d48"))
        .body("login.unknownKey", nullValue());
    Map<String, String> attrs = keycloak.realm(env.realm()).toRepresentation().getAttributes();
    assertThat(attrs.get("_providerConfig.assets.theme.v2.primary"), is("#e11d48"));
    assertThat(attrs.get("_providerConfig.assets.theme.v2.darkBackground"), is("#111827"));
    assertThat(attrs.get("_providerConfig.assets.theme.v2.radius"), is("8px"));
    assertThat(attrs.get("_providerConfig.assets.theme.v2.fontFamily"), is("Inter"));
    assertThat(attrs.get("_providerConfig.wizard.appName"), is("Acme"));
    // the email preview renders the draft
    String html =
        dashboard(admin, env.realm(), "branding/preview/email")
            .body(
                Map.of(
                    "template",
                    "workos-invitation.ftl",
                    "draft",
                    Map.of("buttonBackgroundLight", "0ea5e9")))
            .post()
            .then()
            .statusCode(200)
            .extract()
            .path("html");
    assertThat(html.toLowerCase(), containsString("#0ea5e9"));
    assertThat(html, containsString("Acme"));
    dashboard(admin, env.realm(), "branding")
        .delete()
        .then()
        .statusCode(200)
        .body("login.buttonBackgroundLight", nullValue());
    attrs = keycloak.realm(env.realm()).toRepresentation().getAttributes();
    assertThat(attrs.get("_providerConfig.assets.theme.v2.primary"), nullValue());
    assertThat(attrs.get("_providerConfig.branding.login"), nullValue());
  }

  @Test
  void theSignInPageSeesOnlyTheBrandingAttribute() {
    assumeTrue(LOGIN_THEME.isFile(), "the login theme is not built (login-theme/)");
    Env env = environment();
    String admin = getAdminAccessToken();
    dashboard(admin, env.realm(), "branding")
        .body(Map.of("display_name", "Acme", "login", Map.of("buttonBackgroundLight", "e11d48")))
        .put()
        .then()
        .statusCode(200)
        .body("theme_active", is(true));
    RealmRepresentation rep = keycloak.realm(env.realm()).toRepresentation();
    rep.getAttributes().put("probeSecretAttribute", "probe-value-7f3a");
    keycloak.realm(env.realm()).update(rep);
    // the hosted sign-in, as an application reaches it through the WorkOS authorize endpoint
    String clientId = application(env);
    dashboard(admin, env.realm(), "applications/" + clientId + "/redirects")
        .body(
            Map.of(
                "redirect_uris",
                java.util.List.of(
                    Map.of("uri", "http://localhost:3000/callback", "default", true))))
        .put()
        .then()
        .statusCode(200);
    String location =
        workos(env, "user_management/authorize")
            .redirects()
            .follow(false)
            .queryParam("client_id", clientId)
            .queryParam("redirect_uri", "http://localhost:3000/callback")
            .queryParam("response_type", "code")
            .queryParam("provider", "authkit")
            .get()
            .then()
            .statusCode(302)
            .extract()
            .header("Location");
    java.net.URI login = java.net.URI.create(location);
    String page =
        given()
            .baseUri(getAuthUrl())
            .header("Host", env.host())
            .urlEncodingEnabled(false)
            .redirects()
            .follow(false)
            .get(login.getRawPath() + "?" + login.getRawQuery())
            .then()
            .log()
            .ifValidationFails()
            .statusCode(200)
            .extract()
            .asString();
    assertThat(page, containsString("kcContext"));
    assertThat(page, containsString("_providerConfig.branding.login"));
    assertThat(page, containsString("e11d48"));
    assertThat(page, not(containsString("probeSecretAttribute")));
    assertThat(page, not(containsString("probe-value-7f3a")));
    assertThat(page, not(containsString("_providerConfig.workos.")));
  }
}
