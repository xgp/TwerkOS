package io.phasetwo.keycloak.workos.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JwtTemplateTest {
  private static final Map<String, Object> VARS =
      Map.of(
          "user",
              Map.of(
                  "id",
                  "user_1",
                  "email",
                  "ada@example.com",
                  "first_name",
                  "",
                  "metadata",
                  Map.of("tier", "gold")),
          "organization", Map.of("id", "org_1", "name", "Acme"),
          "application", Map.of("client_id", "client_1"));

  @Test
  void rendersValuesTypesAndDefaults() {
    var t =
        JwtTemplate.parse(
            "{\"name\": \"{{ user.first_name || 'Someone' }}\", \"org\": \"{{organization.name}}\","
                + " \"tier\": \"{{ user.metadata.tier }}\", \"greeting\": \"Hi {{ user.email }} at {{ organization.name }}\","
                + " \"missing\": \"{{ organization_membership.role.slug }}\", \"n\": \"{{ 3 }}\", \"list\": [\"{{ application.client_id }}\"]}");
    Map<String, Object> out = JwtTemplate.render(t, VARS);
    assertThat(out.get("name"), is("Someone"));
    assertThat(out.get("org"), is("Acme"));
    assertThat(out.get("tier"), is("gold"));
    assertThat(out.get("greeting"), is("Hi ada@example.com at Acme"));
    assertThat(out.get("missing") == null, is(true));
    assertThat(out.get("n"), is(3L));
    assertThat(out.get("list"), is(List.of("client_1")));
  }

  @Test
  void refusesReservedClaimsUnknownVariablesAndLiquidBeyondTheSubset() {
    assertThrows(JwtTemplate.Invalid.class, () -> JwtTemplate.parse("{\"sub\": \"x\"}"));
    assertThrows(
        JwtTemplate.Invalid.class, () -> JwtTemplate.parse("{\"x\": \"{{ session.id }}\"}"));
    assertThrows(
        JwtTemplate.Invalid.class,
        () -> JwtTemplate.parse("{\"x\": \"{{ user.email | upcase }}\"}"));
    assertThrows(JwtTemplate.Invalid.class, () -> JwtTemplate.parse("{\"x\": \"{% if user %}\"}"));
    assertThrows(JwtTemplate.Invalid.class, () -> JwtTemplate.parse("[1]"));
    assertThrows(JwtTemplate.Invalid.class, () -> JwtTemplate.parse("{\"x\": \"{{ user.email \"}"));
    assertThrows(
        JwtTemplate.Invalid.class, () -> JwtTemplate.parse("{\"x\": \"{{ java.lang.Runtime }}\"}"));
  }

  @Test
  void mergeNeverOverwritesTheTokensClaims() {
    Map<String, Object> claims = new LinkedHashMap<>(Map.of("sub", "user_1", "org_id", "org_1"));
    JwtTemplate.merge(claims, Map.of("sub", "evil", "role", "admin", "tier", "gold"));
    assertThat(claims.get("sub"), is("user_1"));
    assertThat(claims.containsKey("role"), is(false));
    assertThat(claims.get("tier"), is("gold"));
  }
}
