package io.phasetwo.keycloak.workos.util;

import static io.phasetwo.keycloak.workos.util.RedirectRules.matches;
import static io.phasetwo.keycloak.workos.util.RedirectRules.problem;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import org.junit.jupiter.api.Test;

/** UI-D10: WorkOS's documented wildcard examples and the attack cases of implementation spec §7. */
class RedirectRulesTest {
  @Test
  void stagingAndProductionSchemes() {
    assertThat(problem("http://localhost:3000/callback", false, true), nullValue());
    assertThat(problem("http://localhost:3000/callback", true, false), is("https_required"));
    assertThat(problem("http://127.0.0.1:4000/callback", true, false), nullValue());
    assertThat(problem("http://[::1]:4000/callback", true, false), nullValue());
    assertThat(problem("https://app.example.com/callback", true, false), nullValue());
    assertThat(problem("javascript:alert(1)", false, true), is("invalid_uri"));
    assertThat(problem("https://user:pw@app.example.com/cb", false, true), is("invalid_uri"));
    assertThat(problem("not a uri", false, true), is("invalid_uri"));
    assertThat(problem("com.example.app://callback", true, false), nullValue());
  }

  @Test
  void wildcardRules() {
    assertThat(problem("https://*.example.com/callback", false, true), nullValue());
    assertThat(problem("https://preview-*.example.com/callback", false, true), nullValue());
    assertThat(problem("https://*-preview.example.com/callback", false, true), nullValue());
    assertThat(problem("https://*.example.com/callback", true, false), is("wildcard_disabled"));
    assertThat(problem("https://*.*.example.com/callback", false, true), is("invalid_wildcard"));
    assertThat(problem("https://app.*.example.com/callback", false, true), is("invalid_wildcard"));
    assertThat(problem("https://*.com/callback", false, true), is("invalid_wildcard"));
    assertThat(problem("https://*.co.uk/callback", false, true), is("invalid_wildcard"));
    assertThat(problem("https://app.example.com/*", false, true), is("invalid_wildcard"));
    assertThat(problem("http://127.0.0.1:*/callback", false, true), nullValue());
    assertThat(problem("https://app.example.com:*/callback", false, true), is("invalid_wildcard"));
  }

  @Test
  void documentedMatches() {
    assertThat(
        matches("https://*.example.com/callback", "https://app.example.com/callback", true),
        is(true));
    assertThat(
        matches("https://*.example.com/callback", "https://my_app-1.example.com/callback", true),
        is(true));
    assertThat(
        matches("https://preview-*.example.com/cb", "https://preview-42.example.com/cb", true),
        is(true));
    assertThat(
        matches("https://preview-*.example.com/cb", "https://other.example.com/cb", true),
        is(false));
    assertThat(matches("http://127.0.0.1:*/cb", "http://127.0.0.1:53111/cb", true), is(true));
    assertThat(matches("http://127.0.0.1:*/cb", "http://127.0.0.2:53111/cb", true), is(false));
    assertThat(
        matches("https://app.example.com/cb", "https://app.example.com/cb", false), is(true));
  }

  @Test
  void attacks() {
    String p = "https://*.example.com/callback";
    assertThat(matches(p, "https://evil.com/.example.com/callback", true), is(false));
    assertThat(matches(p, "https://evil.com/callback?.example.com", true), is(false));
    assertThat(matches(p, "https://a.b.example.com/callback", true), is(false));
    assertThat(matches(p, "https://example.com/callback", true), is(false));
    assertThat(matches(p, "https://evil.com@app.example.com/callback", true), is(false));
    assertThat(matches(p, "https://app.example.com@evil.com/callback", true), is(false));
    assertThat(matches(p, "https://app%2eevil.example.com/callback", true), is(false));
    assertThat(matches(p, "https://evilexample.com/callback", true), is(false));
    assertThat(matches(p, "http://app.example.com/callback", true), is(false));
    assertThat(matches(p, "https://app.example.com:8443/callback", true), is(false));
    assertThat(matches(p, "https://app.example.com/callback/../other", true), is(false));
    assertThat(matches(p, "https://app.example.com/callbackx", true), is(false));
    assertThat(matches(p, "https://app.example.com/callback", false), is(false)); // wildcards off
  }

  @Test
  void corsOrigins() {
    assertThat(
        RedirectRules.corsOrigin(" http://localhost:5173/ ", false), is("http://localhost:5173"));
    assertThat(
        RedirectRules.corsOrigin("https://app.example.com", true), is("https://app.example.com"));
    assertThat(
        RedirectRules.corsOrigin("http://127.0.0.1:5173", true), is("http://127.0.0.1:5173"));
    assertThat(RedirectRules.corsOrigin("http://app.example.com", true), nullValue());
    assertThat(RedirectRules.corsOrigin("https://app.example.com/path", false), nullValue());
    assertThat(RedirectRules.corsOrigin("https://*.example.com", false), nullValue());
    assertThat(RedirectRules.corsOrigin("app.example.com", false), nullValue());
    assertThat(RedirectRules.corsOrigin(null, false), nullValue());
  }
}
