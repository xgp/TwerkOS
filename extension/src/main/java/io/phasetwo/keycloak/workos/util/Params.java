package io.phasetwo.keycloak.workos.util;

import java.util.Map;

/** Reads fields of a parsed request body. */
public final class Params {
  private Params() {}

  public static String str(Map<String, Object> m, String k) {
    Object v = m.get(k);
    return v == null ? null : String.valueOf(v);
  }

  /** A string field that must be a JSON string when present. */
  public static String strict(Map<String, Object> m, String k) {
    Object v = m.get(k);
    if (v == null) return null;
    if (!(v instanceof String s)) throw WorkOSException.validation(k, k + " must be a string");
    return s;
  }
}
