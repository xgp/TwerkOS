package io.phasetwo.keycloak.workos.core;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;

import io.phasetwo.keycloak.workos.core.PasswordPolicies.Settings;
import org.junit.jupiter.api.Test;

/** Password settings ↔ Keycloak policy string, for every preset and custom combination. */
class PasswordPoliciesTest {
  private static final String STACK =
      "length(10) and notEmail(undefined) and notUsername(undefined) and maxLength(72)";

  @Test
  void strongPreset() {
    String p = PasswordPolicies.write(Settings.strong(), STACK);
    assertThat(
        p,
        is(
            "length(10) and workos-zxcvbn(3) and workos-pwned and notEmail(undefined) and notUsername(undefined) and maxLength(72)"));
    assertThat(PasswordPolicies.read(p), is(Settings.strong()));
  }

  @Test
  void theStacksPolicyReadsAsCustomWithoutComplexity() {
    Settings s = PasswordPolicies.read(STACK);
    assertThat(s.preset(), is("custom"));
    assertThat(s.minLength(), is(10));
    assertThat(s.minComplexity(), is(0));
    assertThat(s.rejectBreached(), is(false));
  }

  @Test
  void everyCustomCombinationRoundTrips() {
    for (int bits = 0; bits < 64; bits++) {
      for (int complexity = 0; complexity <= 4; complexity++) {
        Settings s =
            new Settings(
                "custom",
                8 + (bits % 5),
                (bits & 1) != 0,
                (bits & 2) != 0,
                (bits & 4) != 0,
                (bits & 8) != 0,
                complexity,
                (bits & 16) != 0,
                (bits & 32) != 0,
                (bits & 32) != 0 ? 1 + (bits % 10) : 5);
        Settings back = PasswordPolicies.read(PasswordPolicies.write(s, STACK));
        // a custom choice equal to the Strong preset reads as Strong; the rules are the same
        if (back.preset().equals("strong"))
          assertThat(PasswordPolicies.write(back, STACK), is(PasswordPolicies.write(s, STACK)));
        else assertThat(back, is(s));
      }
    }
  }

  @Test
  void unmanagedRulesAreKeptAndTheBaseIsAddedWhenAbsent() {
    String p =
        PasswordPolicies.write(
            Settings.strong(), "length(8) and hashIterations(27500) and notEmail(undefined)");
    assertThat(
        p,
        is(
            "length(10) and workos-zxcvbn(3) and workos-pwned and hashIterations(27500) and notEmail(undefined)"));
    assertThat(
        PasswordPolicies.write(Settings.strong(), ""),
        is(
            "length(10) and workos-zxcvbn(3) and workos-pwned and notEmail(undefined) and notUsername(undefined) and maxLength(72)"));
  }

  @Test
  void historyIsCappedAtTen() {
    Settings bad = new Settings("custom", 10, false, false, false, false, 3, true, true, 11);
    assertThat(PasswordPolicies.problems(bad), hasKey("history_size"));
    assertThat(PasswordPolicies.problems(Settings.strong()), is(anEmptyMap()));
  }
}
