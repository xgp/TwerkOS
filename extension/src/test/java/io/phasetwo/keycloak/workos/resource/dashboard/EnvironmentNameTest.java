package io.phasetwo.keycloak.workos.resource.dashboard;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.RealmRepresentation;

/**
 * An environment's own name (needs-owner §10): written when it is created or renamed, back-filled
 * from the realm display name, and independent of the branding display name.
 */
class EnvironmentNameTest extends AbstractDashboardTest {
  private static final String ATTR = "_providerConfig.workos.environment-name";

  private String nameInList(String realm) {
    return environments(getAdminAccessToken(), REALM)
        .get()
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getString("data.find { it.realm == '" + realm + "' }.name");
  }

  private void bind(String realm, String name) {
    Map<String, Object> body = new HashMap<>();
    body.put("hostname", realm + ".test");
    body.put("origin", "http://" + realm + ".test:8080");
    if (name != null) body.put("name", name);
    admin(realm, "environment").body(body).put().then().statusCode(204);
  }

  @Test
  void aNewEnvironmentIsNamedAfterTheRealmAndCanBeRenamed() {
    Env env = createEnvironment();
    assertThat(nameInList(env.realm()), is(env.realm()));
    assertThat(
        admin(env.realm(), "environment").get().then().extract().path("name"), is(env.realm()));
    assertThat(
        keycloak.realms().realm(env.realm()).toRepresentation().getAttributes().get(ATTR),
        is(env.realm()));

    bind(env.realm(), "  Production  ");
    assertThat(nameInList(env.realm()), is("Production"));
    // binding again without a name keeps it
    bind(env.realm(), null);
    assertThat(nameInList(env.realm()), is("Production"));
    // a blank name is refused
    admin(env.realm(), "environment")
        .body(
            Map.of("hostname", env.host(), "origin", "http://" + env.host() + ":8080", "name", " "))
        .put()
        .then()
        .statusCode(400);
    assertThat(nameInList(env.realm()), is("Production"));
  }

  @Test
  void theBrandingDisplayNameNoLongerRenamesTheEnvironment() {
    Env env = createEnvironment();
    bind(env.realm(), "Staging");
    dashboard(getAdminAccessToken(), env.realm(), "branding")
        .body(Map.of("display_name", "Acme", "login", Map.of()))
        .put()
        .then()
        .statusCode(200);
    assertThat(
        keycloak.realms().realm(env.realm()).toRepresentation().getDisplayName(), is("Acme"));
    assertThat(nameInList(env.realm()), is("Staging"));
    assertThat(
        dashboard(getAdminAccessToken(), env.realm(), "ping")
            .get()
            .then()
            .statusCode(200)
            .extract()
            .path("environment.name"),
        is("Staging"));
  }

  @Test
  void anEnvironmentWithoutANameTakesTheRealmDisplayName() {
    String realm = createRealm();
    RealmResource r = keycloak.realms().realm(realm);
    RealmRepresentation rep = new RealmRepresentation();
    rep.setDisplayName("Acme Staging");
    r.update(rep);
    // binding a realm as an environment for the first time names it after the display name
    bind(realm, null);
    assertThat(nameInList(realm), is("Acme Staging"));

    // an environment bound before names existed: the attribute is absent. The start-up back-fill
    // and binding share Environment.ensureName, which fills it once from the display name.
    RealmRepresentation full = r.toRepresentation();
    Map<String, String> attrs = new HashMap<>(full.getAttributes());
    attrs.remove(ATTR);
    full.setAttributes(attrs);
    full.setDisplayName("Acme Old");
    r.update(full);
    assertThat(r.toRepresentation().getAttributes().containsKey(ATTR), is(false));
    // without the attribute, the list falls back to the realm name, not the display name
    assertThat(nameInList(realm), is(realm));
    bind(realm, null);
    assertThat(nameInList(realm), is("Acme Old"));
    // idempotent: a later display-name change does not rename it
    rep = new RealmRepresentation();
    rep.setDisplayName("Something else");
    r.update(rep);
    bind(realm, null);
    assertThat(nameInList(realm), is("Acme Old"));
  }
}
