package io.phasetwo.keycloak.workos.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class IdsTest {
  @Test
  void idsUseWorkOSFormat() {
    String id = Ids.id("user");
    assertTrue(id.matches("user_[0-9A-HJKMNP-TV-Z]{26}"), id);
    assertNotEquals(Ids.id("user"), Ids.id("user"));
  }

  @Test
  void anIdsTimeIsReadBack() {
    long before = System.currentTimeMillis();
    Long t = Ids.ulidTime(Ids.id("directory"));
    assertTrue(t != null && t >= before && t <= System.currentTimeMillis(), String.valueOf(t));
    org.junit.jupiter.api.Assertions.assertNull(Ids.ulidTime("x"));
    org.junit.jupiter.api.Assertions.assertNull(
        Ids.ulidTime("directory_01AAAAAAAAAAAAAAAAAAAAAAA!"));
    // the largest first character is 7 (48 bits)
    org.junit.jupiter.api.Assertions.assertNull(
        Ids.ulidTime("directory_8ZZZZZZZZZZZZZZZZZZZZZZZZZ"));
  }

  @Test
  void ulidsSortByTime() throws Exception {
    String a = Ids.ulid();
    Thread.sleep(2);
    assertTrue(a.substring(0, 10).compareTo(Ids.ulid().substring(0, 10)) < 0);
  }

  @Test
  void monotonicIdsSortInTheOrderTheyWereMade() {
    String last = Ids.monotonicId("event");
    assertTrue(last.matches("event_[0-9A-HJKMNP-TV-Z]{26}"), last);
    // thousands within a few milliseconds: many share one
    for (int i = 0; i < 5000; i++) {
      String next = Ids.monotonicId("event");
      assertTrue(last.compareTo(next) < 0, last + " then " + next);
      last = next;
    }
  }

  @Test
  void s256MatchesRfc7636Example() {
    assertEquals(
        "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
        Ids.s256("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));
  }

  @Test
  void codesAreSixDigits() {
    for (int i = 0; i < 100; i++) assertTrue(Ids.digits6().matches("\\d{6}"));
  }
}
