package io.phasetwo.keycloak.workos.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class JsonTest {
  @Test
  void timesAlwaysCarryMilliseconds() {
    assertEquals("2026-11-26T15:16:49.000Z", Json.iso(1795706209000L));
    assertEquals("2026-11-26T15:16:49.103Z", Json.iso(1795706209103L));
    assertEquals(24, Json.now().length());
  }
}
