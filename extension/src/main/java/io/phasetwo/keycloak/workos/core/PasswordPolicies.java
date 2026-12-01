package io.phasetwo.keycloak.workos.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The password settings of the admin UI (implementation spec §4.2) and Keycloak's password policy
 * string, both ways. The policy string is the source of truth; rules this class does not manage
 * ({@code notEmail}, {@code notUsername}, {@code maxLength}, hashing) are kept as they are.
 */
public final class PasswordPolicies {
  private PasswordPolicies() {}

  /** The rules the dashboard manages; any other rule of the string is kept untouched. */
  static final Set<String> MANAGED =
      Set.of(
          "length",
          "upperCase",
          "lowerCase",
          "digits",
          "specialChars",
          "workos-zxcvbn",
          "workos-pwned",
          "passwordHistory");

  /** What every environment keeps: no email or username as the password; 72 bytes for bcrypt imports. */
  static final List<String> BASE =
      List.of("notEmail(undefined)", "notUsername(undefined)", "maxLength(72)");

  public record Settings(
      String preset,
      int minLength,
      boolean requireUpper,
      boolean requireLower,
      boolean requireNumber,
      boolean requireSymbol,
      int minComplexity,
      boolean rejectBreached,
      boolean historyEnabled,
      int historySize) {

    public static Settings strong() {
      return new Settings("strong", 10, false, false, false, false, 3, true, false, 5);
    }
  }

  /** The rules of a policy string, in order: name → config (null when the rule takes none). */
  public static Map<String, String> parse(String policy) {
    Map<String, String> out = new LinkedHashMap<>();
    if (policy == null || policy.isBlank()) return out;
    for (String part : policy.split("\\s+and\\s+")) {
      String p = part.trim();
      if (p.isEmpty()) continue;
      int i = p.indexOf('(');
      if (i < 0) out.put(p, null);
      else out.put(p.substring(0, i).trim(), p.substring(i + 1, p.lastIndexOf(')')).trim());
    }
    return out;
  }

  private static int num(Map<String, String> m, String k, int dflt) {
    String v = m.get(k);
    try {
      return v == null || v.isBlank() || "undefined".equals(v) ? dflt : Integer.parseInt(v);
    } catch (NumberFormatException e) {
      return dflt;
    }
  }

  /** The dashboard's view of a policy string. */
  public static Settings read(String policy) {
    Map<String, String> m = parse(policy);
    int length = m.containsKey("length") ? num(m, "length", 8) : 0;
    boolean upper = num(m, "upperCase", 0) > 0;
    boolean lower = num(m, "lowerCase", 0) > 0;
    boolean digits = num(m, "digits", 0) > 0;
    boolean symbol = num(m, "specialChars", 0) > 0;
    int complexity = m.containsKey("workos-zxcvbn") ? num(m, "workos-zxcvbn", 3) : 0;
    boolean pwned = m.containsKey("workos-pwned");
    boolean history = m.containsKey("passwordHistory");
    int historySize = num(m, "passwordHistory", 5);
    boolean strong =
        length == 10
            && complexity == 3
            && pwned
            && !upper
            && !lower
            && !digits
            && !symbol
            && !history;
    return new Settings(
        strong ? "strong" : "custom",
        length,
        upper,
        lower,
        digits,
        symbol,
        complexity,
        pwned,
        history,
        history ? historySize : 5);
  }

  /** Field problems of settings to save, as field → message; empty when they can be saved. */
  public static Map<String, String> problems(Settings s) {
    Map<String, String> e = new LinkedHashMap<>();
    if (!"strong".equals(s.preset()) && !"custom".equals(s.preset()))
      e.put("preset", "strong or custom");
    if ("custom".equals(s.preset())) {
      if (s.minLength() < 1 || s.minLength() > 72)
        e.put("min_length", "Between 1 and 72 characters");
      if (s.minComplexity() < 0 || s.minComplexity() > 4)
        e.put("min_complexity", "Between 1 and 4");
      if (s.historyEnabled() && (s.historySize() < 1 || s.historySize() > 10))
        e.put("history_size", "Between 1 and 10 passwords");
    }
    return e;
  }

  /**
   * The policy string for these settings: the managed rules from the settings, then every other
   * rule of {@code current} as it was (the {@link #BASE} rules when it had none of them).
   */
  public static String write(Settings s, String current) {
    Settings x = "strong".equals(s.preset()) ? Settings.strong() : s;
    List<String> rules = new ArrayList<>();
    if (x.minLength() > 0) rules.add("length(" + x.minLength() + ")");
    if (x.requireUpper()) rules.add("upperCase(1)");
    if (x.requireLower()) rules.add("lowerCase(1)");
    if (x.requireNumber()) rules.add("digits(1)");
    if (x.requireSymbol()) rules.add("specialChars(1)");
    if (x.minComplexity() > 0) rules.add("workos-zxcvbn(" + x.minComplexity() + ")");
    if (x.rejectBreached()) rules.add("workos-pwned");
    if (x.historyEnabled()) rules.add("passwordHistory(" + x.historySize() + ")");
    Map<String, String> old = parse(current);
    boolean any = false;
    for (Map.Entry<String, String> r : old.entrySet()) {
      if (MANAGED.contains(r.getKey())) continue;
      rules.add(r.getValue() == null ? r.getKey() : r.getKey() + "(" + r.getValue() + ")");
      any = true;
    }
    if (!any) rules.addAll(BASE);
    return String.join(" and ", rules);
  }
}
