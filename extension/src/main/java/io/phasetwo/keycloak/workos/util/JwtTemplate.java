package io.phasetwo.keycloak.workos.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The JWT template of an environment (implementation spec §4.6, P2): a JSON object whose string
 * values may hold Liquid-style expressions, {@code {{ user.first_name || 'Someone' }}}. An expression
 * is one or more alternatives separated by {@code ||}: a variable path under {@code user},
 * {@code organization}, {@code organization_membership} or {@code application}, or a quoted string,
 * a number, {@code true}, {@code false} or {@code null}. The first alternative that is not null or
 * empty wins. A string that is exactly one expression keeps the value's type; expressions inside a
 * longer string are written as text. Nothing else of Liquid (filters, tags) is accepted.
 *
 * <p>The rendered object is merged into the access token; reserved claims cannot be set.
 */
public final class JwtTemplate {
  private JwtTemplate() {}

  /** The realm attribute that holds the template (implementation spec §4.6). */
  public static final String ATTR = "_providerConfig.workos.jwt-template";

  /** Claims the template cannot set: the token's own and WorkOS's. */
  public static final Set<String> RESERVED =
      Set.of(
          "iss",
          "sub",
          "sid",
          "jti",
          "aud",
          "exp",
          "iat",
          "nbf",
          "auth_time",
          "client_id",
          "org_id",
          "role",
          "roles",
          "permissions",
          "act",
          "entitlements",
          "feature_flags");

  public static final Set<String> ROOTS =
      Set.of("user", "organization", "organization_membership", "application");

  /** At most this many characters of template. */
  public static final int MAX_LENGTH = 8192;

  private static final Pattern EXPR = Pattern.compile("\\{\\{(.*?)}}", Pattern.DOTALL);
  private static final Pattern WHOLE = Pattern.compile("^\\s*\\{\\{(.*?)}}\\s*$", Pattern.DOTALL);
  private static final Pattern PATH = Pattern.compile("^[a-z_]+(\\.[a-zA-Z0-9_]+)*$");
  private static final Pattern NUMBER = Pattern.compile("^-?\\d+(\\.\\d+)?$");

  /** A template problem, with a sentence for the editor. */
  public static final class Invalid extends IllegalArgumentException {
    public Invalid(String message) {
      super(message);
    }
  }

  /** Parses and checks a template; returns the JSON object. */
  public static Map<String, Object> parse(String template) {
    if (template == null || template.isBlank()) return Map.of();
    if (template.length() > MAX_LENGTH)
      throw new Invalid("The template is longer than " + MAX_LENGTH + " characters");
    Map<String, Object> t;
    try {
      t = Json.read(template);
    } catch (RuntimeException e) {
      throw new Invalid("The template is not a JSON object");
    }
    for (String k : t.keySet())
      if (RESERVED.contains(k)) throw new Invalid("\"" + k + "\" is a reserved claim");
    check(t);
    return t;
  }

  @SuppressWarnings("unchecked")
  private static void check(Object o) {
    if (o instanceof Map<?, ?> m) ((Map<String, Object>) m).values().forEach(JwtTemplate::check);
    else if (o instanceof List<?> l) l.forEach(JwtTemplate::check);
    else if (o instanceof String s) {
      Matcher m = EXPR.matcher(s);
      while (m.find()) for (String alt : alternatives(m.group(1))) literalOrPath(alt);
      if (s.contains("{{") && !EXPR.matcher(s).find())
        throw new Invalid("An expression is not closed: " + s);
      if (s.contains("{%")) throw new Invalid("Liquid tags are not supported: " + s);
    }
  }

  private static List<String> alternatives(String expr) {
    List<String> out = new ArrayList<>();
    for (String a : expr.split("\\|\\|")) {
      String x = a.trim();
      if (x.isEmpty()) throw new Invalid("An expression is empty: {{" + expr + "}}");
      if (x.contains("|")) throw new Invalid("Filters are not supported: {{" + expr + "}}");
      out.add(x);
    }
    return out;
  }

  /** Validates one alternative; returns its literal value, or null for a path. */
  private static Object literalOrPath(String x) {
    if ((x.startsWith("'") && x.endsWith("'") && x.length() >= 2)
        || (x.startsWith("\"") && x.endsWith("\"") && x.length() >= 2))
      return x.substring(1, x.length() - 1);
    if (NUMBER.matcher(x).matches()) {
      // not a ternary: it would promote the Long to a double
      if (x.contains(".")) return Double.valueOf(x);
      return Long.valueOf(x);
    }
    if (x.equals("true") || x.equals("false")) return Boolean.valueOf(x);
    if (x.equals("null")) return null;
    if (!PATH.matcher(x).matches()) throw new Invalid("Not a variable or a literal: " + x);
    String root = x.contains(".") ? x.substring(0, x.indexOf('.')) : x;
    if (!ROOTS.contains(root))
      throw new Invalid(
          "Unknown variable "
              + root
              + ": use user, organization, organization_membership or application");
    return null;
  }

  /** Renders a parsed template with the variables (root → object). */
  public static Map<String, Object> render(Map<String, Object> template, Map<String, Object> vars) {
    @SuppressWarnings("unchecked")
    Map<String, Object> out = (Map<String, Object>) value(template, vars);
    return out;
  }

  @SuppressWarnings("unchecked")
  private static Object value(Object o, Map<String, Object> vars) {
    if (o instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      ((Map<String, Object>) m).forEach((k, v) -> out.put(k, value(v, vars)));
      return out;
    }
    if (o instanceof List<?> l) return l.stream().map(x -> value(x, vars)).toList();
    if (o instanceof String s) {
      Matcher whole = WHOLE.matcher(s);
      if (whole.matches() && !whole.group(1).contains("}}")) return eval(whole.group(1), vars);
      Matcher m = EXPR.matcher(s);
      StringBuilder sb = new StringBuilder();
      while (m.find()) {
        Object v = eval(m.group(1), vars);
        m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? "" : String.valueOf(v)));
      }
      m.appendTail(sb);
      return sb.toString();
    }
    return o;
  }

  private static Object eval(String expr, Map<String, Object> vars) {
    Object last = null;
    for (String alt : alternatives(expr)) {
      Object v = literalOrPath(alt);
      if (v == null && PATH.matcher(alt).matches()) v = lookup(alt, vars);
      last = v;
      if (v != null && !(v instanceof String str && str.isEmpty())) return v;
    }
    return last;
  }

  @SuppressWarnings("unchecked")
  private static Object lookup(String path, Map<String, Object> vars) {
    Object cur = vars;
    for (String part : path.split("\\.")) {
      if (!(cur instanceof Map<?, ?> m)) return null;
      cur = ((Map<String, Object>) m).get(part);
    }
    return cur;
  }

  /** Merges rendered claims into a token's claims, never over a reserved one. */
  public static void merge(Map<String, Object> claims, Map<String, Object> rendered) {
    rendered.forEach(
        (k, v) -> {
          if (!RESERVED.contains(k) && !claims.containsKey(k)) claims.put(k, v);
        });
  }
}
