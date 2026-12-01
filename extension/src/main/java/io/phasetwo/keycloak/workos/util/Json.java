package io.phasetwo.keycloak.workos.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Small JSON helpers. Maps keep insertion order and keep explicit nulls (WorkOS sends them). */
public final class Json {
  public static final ObjectMapper MAPPER = new ObjectMapper();

  private static final java.time.format.DateTimeFormatter ISO_MILLIS =
      java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'")
          .withZone(java.time.ZoneOffset.UTC);

  private Json() {}

  /** Now, in WorkOS's timestamp form. */
  public static String now() {
    return iso(System.currentTimeMillis());
  }

  public static Obj obj() {
    return new Obj();
  }

  public static String iso(Long epochMillis) {
    // always three fraction digits, as WorkOS writes times (Instant.toString drops ".000" and would
    // print nanoseconds)
    return epochMillis == null ? null : ISO_MILLIS.format(Instant.ofEpochMilli(epochMillis));
  }

  public static String write(Object o) {
    try {
      return MAPPER.writeValueAsString(o);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @SuppressWarnings("unchecked")
  public static Map<String, Object> read(String s) {
    try {
      return s == null || s.isBlank()
          ? new LinkedHashMap<>()
          : MAPPER.readValue(s, LinkedHashMap.class);
    } catch (Exception e) {
      throw new IllegalArgumentException("Malformed JSON", e);
    }
  }

  public static class Obj extends LinkedHashMap<String, Object> {
    /** Puts the key only when {@code cond} holds (an optional field). */
    public Obj withIf(boolean cond, String k, java.util.function.Supplier<Object> v) {
      if (cond) put(k, v.get());
      return this;
    }

    public Obj with(String k, Object v) {
      put(k, v);
      return this;
    }
  }
}
