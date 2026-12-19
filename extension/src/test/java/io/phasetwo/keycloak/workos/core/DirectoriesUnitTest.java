package io.phasetwo.keycloak.workos.core;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;

import io.phasetwo.keycloak.workos.util.Json;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.keycloak.component.ComponentModel;

/** The directory rules of plan §5.5 that need no server: state, type, keys and the request time. */
class DirectoriesUnitTest {
  static final long T0 = 1_800_000_000_000L;

  private static ComponentModel filled(String state, String type) {
    ComponentModel c = new ComponentModel();
    c.setProviderId(Directories.PROVIDER_ID);
    c.put(Directories.ID, "directory_01");
    c.put(Directories.STATE, state);
    c.put(Directories.TYPE, type);
    c.put(Directories.UPDATED_AT, Json.iso(T0 - 3_600_000));
    return c;
  }

  @Test
  void theFirstWriteLinksADirectoryAndAReadDoesNot() {
    ComponentModel c = filled(Directories.VALIDATING, Directories.GENERIC);
    assertThat(Directories.observe(c, null, false, T0), is(Directories.Change.TOUCHED));
    assertThat(c.get(Directories.STATE), is(Directories.VALIDATING));
    assertThat(c.get(Directories.LAST_REQUEST_AT), is(Json.iso(T0)));

    assertThat(Directories.observe(c, null, true, T0 + 1000), is(Directories.Change.LINKED));
    assertThat(c.get(Directories.STATE), is(Directories.LINKED));
    assertThat(c.get(Directories.UPDATED_AT), is(Json.iso(T0 + 1000)));
    // the request time is kept for five minutes, then written again
    assertThat(c.get(Directories.LAST_REQUEST_AT), is(Json.iso(T0)));

    // linked once: a later write changes nothing until the request time is stale
    assertThat(Directories.observe(c, null, true, T0 + 2000), is(Directories.Change.NONE));
    assertThat(c.get(Directories.UPDATED_AT), is(Json.iso(T0 + 1000)));
    long later = T0 + Directories.LAST_REQUEST_EVERY_MS;
    assertThat(Directories.observe(c, null, true, later), is(Directories.Change.TOUCHED));
    assertThat(c.get(Directories.LAST_REQUEST_AT), is(Json.iso(later)));
    assertThat(c.get(Directories.UPDATED_AT), is(Json.iso(T0 + 1000)));
  }

  @Test
  void oktasClientMakesAGenericDirectoryOktasUntilItIsLinked() {
    ComponentModel c = filled(Directories.VALIDATING, Directories.GENERIC);
    Directories.observe(c, "Mozilla/5.0", false, T0);
    assertThat(c.get(Directories.TYPE), is(Directories.GENERIC));
    assertThat(
        Directories.observe(c, "Okta SCIM Client 1.0.0", false, T0 + 1),
        is(Directories.Change.TYPED));
    assertThat(c.get(Directories.TYPE), is(Directories.OKTA));

    // another type is the wizard's or the admin's choice (D-6)
    ComponentModel azure = filled(Directories.VALIDATING, Directories.AZURE);
    Directories.observe(azure, "Okta SCIM Client 1.0.0", true, T0);
    assertThat(azure.get(Directories.TYPE), is(Directories.AZURE));
    // and a linked directory keeps its type
    ComponentModel linked = filled(Directories.LINKED, Directories.GENERIC);
    Directories.observe(linked, "Okta SCIM Client 1.0.0", true, T0);
    assertThat(linked.get(Directories.TYPE), is(Directories.GENERIC));
  }

  @Test
  void aDirectoryIsValidatingOnceItHasACredentialAndUnlinkedWhileDisabled() {
    ComponentModel c = new ComponentModel();
    assertThat(Directories.hasCredential(c), is(false));
    assertThat(Directories.state(c), is(Directories.UNLINKED));
    c.put(Directories.P2_AUTH_MODE, "EXTERNAL");
    assertThat(Directories.hasCredential(c), is(false));
    c.put(Directories.P2_SHARED_SECRET, "$argon2id$v=19$m=65536,t=3,p=1$c2FsdA$aGFzaA");
    assertThat(Directories.hasCredential(c), is(true));
    assertThat(Directories.state(c), is(Directories.VALIDATING));

    ComponentModel tokens = new ComponentModel();
    tokens.put(Directories.TOKEN, "{\"id\":\"directory_token_01\"}");
    assertThat(Directories.hasCredential(tokens), is(true));
    ComponentModel keycloak = new ComponentModel();
    keycloak.put(Directories.P2_AUTH_MODE, "KEYCLOAK");
    assertThat(Directories.hasCredential(keycloak), is(true));

    ComponentModel linked = filled(Directories.LINKED, Directories.GENERIC);
    assertThat(Directories.state(linked), is(Directories.LINKED));
    linked.put(Directories.P2_ENABLED, "false");
    assertThat(Directories.state(linked), is(Directories.UNLINKED));
    // the stored state is kept for when it is enabled again
    assertThat(linked.get(Directories.STATE), is(Directories.LINKED));
  }

  @Test
  void externalKeysAreSixteenAlphanumericCharacters() {
    Set<String> keys = new HashSet<>();
    for (int i = 0; i < 1000; i++) {
      String k = Directories.newExternalKey();
      assertThat(k, matchesPattern("[A-Za-z0-9]{16}"));
      keys.add(k);
    }
    assertThat(keys.size(), is(1000));
  }

  @Test
  void anUnreadableRequestTimeIsStale() {
    assertThat(Directories.stale(null, T0), is(true));
    assertThat(Directories.stale("not a time", T0), is(true));
    assertThat(Directories.stale(Json.iso(T0 - 1000), T0), is(false));
    assertThat(Directories.stale(Json.iso(T0 - Directories.LAST_REQUEST_EVERY_MS), T0), is(true));
  }
}
