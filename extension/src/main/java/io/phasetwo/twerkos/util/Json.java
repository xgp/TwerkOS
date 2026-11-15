package io.phasetwo.twerkos.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Small JSON helpers. Maps keep insertion order and keep explicit nulls (WorkOS sends them). */
public final class Json {
  public static final ObjectMapper MAPPER = new ObjectMapper();

  private Json() {}

  public static Obj obj() { return new Obj(); }

  public static String iso(Long epochMillis) {
    return epochMillis == null ? null : Instant.ofEpochMilli(epochMillis).toString();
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
      return s == null || s.isBlank() ? new LinkedHashMap<>() : MAPPER.readValue(s, LinkedHashMap.class);
    } catch (Exception e) {
      throw new IllegalArgumentException("Malformed JSON", e);
    }
  }

  public static class Obj extends LinkedHashMap<String, Object> {
    public Obj with(String k, Object v) { put(k, v); return this; }
  }
}
