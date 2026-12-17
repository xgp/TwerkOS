package io.phasetwo.keycloak.workos.scim;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import io.phasetwo.keycloak.workos.AbstractTestBase;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;

/**
 * Directory Sync's realm setup (plan §5.5): an environment has keycloak-orgs' SCIM flag on and the
 * realm role {@code scim-managed}, whether it is bound now or was bound before Directory Sync (the
 * start-up back-fill and binding share {@code Environment.ensureScim}).
 */
class ScimRealmSetupTest extends AbstractTestBase {
  private static final String FLAG = "_providerConfig.orgs.config.scimEnabled";
  private static final String ROLE = "scim-managed";

  private RoleRepresentation role(String realm) {
    return keycloak.realms().realm(realm).roles().list().stream()
        .filter(r -> ROLE.equals(r.getName()))
        .findFirst()
        .orElse(null);
  }

  private boolean orgsConfigScimEnabled(String realm) {
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/orgs/config")
        .auth()
        .oauth2(getAdminAccessToken())
        .get()
        .then()
        .statusCode(200)
        .extract()
        .path("scimEnabled");
  }

  /** keycloak-orgs' org SCIM API: 404 for every organization while the realm flag is off. */
  private int createScimConfig(String realm) {
    String org =
        given()
            .baseUri(getAuthUrl())
            .basePath("realms/" + realm + "/orgs")
            .contentType("application/json")
            .auth()
            .oauth2(getAdminAccessToken())
            .body(Map.of("name", "scim-" + System.nanoTime()))
            .post()
            .then()
            .statusCode(201)
            .extract()
            .header("Location");
    String orgId = org.substring(org.lastIndexOf('/') + 1);
    return given()
        .baseUri(getAuthUrl())
        .basePath("realms/" + realm + "/orgs/" + orgId + "/scim")
        .contentType("application/json")
        .auth()
        .oauth2(getAdminAccessToken())
        .body(Map.of("enabled", true))
        .post()
        .then()
        .extract()
        .statusCode();
  }

  @Test
  void aRealmThatIsNotAnEnvironmentIsLeftAlone() {
    String realm = createRealm();
    assertThat(orgsConfigScimEnabled(realm), is(false));
    assertThat(role(realm), nullValue());
    assertThat(createScimConfig(realm), is(404));
  }

  @Test
  void aNewEnvironmentHasScimOnAndTheScimManagedRole() {
    Env env = createEnvironment();
    assertThat(
        keycloak.realms().realm(env.realm()).toRepresentation().getAttributes().get(FLAG),
        is("true"));
    assertThat(orgsConfigScimEnabled(env.realm()), is(true));
    assertThat(role(env.realm()), notNullValue());
    // the org SCIM API idp-wizard's SCIM wizards call now answers
    assertThat(createScimConfig(env.realm()), is(201));
  }

  @Test
  void anEnvironmentBoundBeforeDirectorySyncIsBackFilled() {
    Env env = createEnvironment();
    RealmResource r = keycloak.realms().realm(env.realm());
    // as it was before Directory Sync: no flag, no role
    RealmRepresentation full = r.toRepresentation();
    Map<String, String> attrs = new HashMap<>(full.getAttributes());
    attrs.remove(FLAG);
    full.setAttributes(attrs);
    r.update(full);
    r.roles().deleteRole(ROLE);
    assertThat(r.toRepresentation().getAttributes().containsKey(FLAG), is(false));
    assertThat(orgsConfigScimEnabled(env.realm()), is(false));
    assertThat(role(env.realm()), nullValue());

    // binding again runs the same ensureScim the start-up back-fill runs
    admin(env.realm(), "environment")
        .body(Map.of("hostname", env.host(), "origin", "http://" + env.host() + ":8080"))
        .put()
        .then()
        .statusCode(204);
    assertThat(orgsConfigScimEnabled(env.realm()), is(true));
    RoleRepresentation first = role(env.realm());
    assertThat(first, notNullValue());

    // idempotent: the role is kept, not made again
    admin(env.realm(), "environment")
        .body(Map.of("hostname", env.host(), "origin", "http://" + env.host() + ":8080"))
        .put()
        .then()
        .statusCode(204);
    assertThat(role(env.realm()).getId(), is(first.getId()));
    assertThat(orgsConfigScimEnabled(env.realm()), is(true));
  }
}
