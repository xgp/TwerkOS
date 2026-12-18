package io.phasetwo.keycloak.workos.scim;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * RFC 7644 §3.5.2 PATCH applied to a SCIM resource held as JSON: the IdP's view of a directory
 * user (`RAW`, plan §5.3.2), and later of a group. Pure functions on maps; the resource given is
 * never changed, so a PATCH that fails part-way changes nothing.
 *
 * <p>It accepts what Okta and Entra ID send (Phase 0.8, {@code .dev/captures/dsync/}, D-90): {@code
 * op} in any case ({@code Add}, {@code Replace}); pathless operations whose value is an object, each
 * key applied as a path (Okta's {@code {active: false}} and {@code {id, displayName}}); {@code
 * active} and {@code primary} as the strings {@code "True"}/{@code "False"}; the enterprise
 * extension by URN path; value filters such as {@code emails[type eq "work"].value}, which create
 * the element when none matches and the filter is made of {@code eq} tests; and Entra ID's {@code
 * manager} sent as a bare id. Read-only attributes ({@code id}, {@code meta}, {@code groups}) in a
 * pathless value or a {@code PUT} are ignored; a path naming one is refused ({@code mutability}).
 * Attribute names and schema URNs match without regard to case, and an existing key keeps its
 * spelling.
 */
public final class ScimPatch {
  public static final String PATCH_OP = "urn:ietf:params:scim:api:messages:2.0:PatchOp";
  public static final String CORE_USER = "urn:ietf:params:scim:schemas:core:2.0:User";
  public static final String CORE_GROUP = "urn:ietf:params:scim:schemas:core:2.0:Group";
  public static final String ENTERPRISE_USER =
      "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";

  private static final List<String> SCHEMAS = List.of(ENTERPRISE_USER, CORE_USER, CORE_GROUP);
  private static final Set<String> CORE =
      Set.of(CORE_USER.toLowerCase(Locale.ROOT), CORE_GROUP.toLowerCase(Locale.ROOT));
  private static final Set<String> READ_ONLY = Set.of("id", "meta", "groups");
  private static final Set<String> BOOLEANS = Set.of("active", "primary");

  private ScimPatch() {}

  public enum Op {
    ADD,
    REMOVE,
    REPLACE
  }

  /** One operation of a PatchOp request, its {@code op} read without regard to case. */
  public record Operation(Op op, String path, Object value) {}

  /** A request SCIM refuses with 400 and an RFC 7644 §3.12 {@code scimType}. */
  public static final class Invalid extends RuntimeException {
    private final String scimType;

    public Invalid(String scimType, String detail) {
      super(detail);
      this.scimType = scimType;
    }

    public String scimType() {
      return scimType;
    }
  }

  /** The operations of a PatchOp body. */
  public static List<Operation> operations(Map<String, Object> body) {
    Object ops = body == null ? null : get(body, "Operations");
    if (!(ops instanceof List<?> list)) {
      throw new Invalid("invalidSyntax", "A PATCH request needs an Operations array");
    }
    List<Operation> out = new ArrayList<>();
    for (Object o : list) {
      if (!(o instanceof Map<?, ?> m)) {
        throw new Invalid("invalidSyntax", "Each operation must be an object");
      }
      @SuppressWarnings("unchecked")
      Map<String, Object> op = (Map<String, Object>) m;
      Object name = get(op, "op");
      Op kind = null;
      if (name instanceof String s) {
        for (Op k : Op.values()) if (k.name().equalsIgnoreCase(s.trim())) kind = k;
      }
      if (kind == null) {
        throw new Invalid("invalidSyntax", "Unknown operation: " + name);
      }
      Object path = get(op, "path");
      if (path != null && !(path instanceof String)) {
        throw new Invalid("invalidPath", "path must be a string");
      }
      String p = path == null || ((String) path).isBlank() ? null : ((String) path).trim();
      // an add or replace without a value, or with null: WorkOS's 400 names the operation
      // (workos-scim-requirements.json, D-108); a removal is how a value is cleared
      if (kind != Op.REMOVE && get(op, "value") == null) {
        throw new Invalid("invalidValue", "'Operations." + out.size() + ".value' is invalid input");
      }
      out.add(new Operation(kind, p, get(op, "value")));
    }
    return out;
  }

  /** The resource after the PatchOp body, as a new map. */
  public static Map<String, Object> apply(Map<String, Object> resource, Map<String, Object> body) {
    return apply(resource, operations(body));
  }

  /** The resource after the operations, as a new map; nothing is changed when one fails. */
  public static Map<String, Object> apply(Map<String, Object> resource, List<Operation> ops) {
    Map<String, Object> out = copyMap(resource == null ? Map.of() : resource);
    for (Operation op : ops) {
      if (op.path() == null) {
        if (op.op() == Op.REMOVE) {
          throw new Invalid("noTarget", "A remove operation needs a path");
        }
        if (!(op.value() instanceof Map<?, ?> value)) {
          throw new Invalid("invalidValue", "An operation without a path needs an object value");
        }
        for (Map.Entry<?, ?> e : value.entrySet()) {
          String k = String.valueOf(e.getKey());
          if (readOnly(k) || k.equalsIgnoreCase("schemas")) continue;
          applyAt(out, op.op(), Path.parse(k), e.getValue());
        }
      } else {
        Path p = Path.parse(op.path());
        if (p.schema == null && readOnly(p.attr)) {
          throw new Invalid("mutability", "Attribute " + p.attr + " is read-only");
        }
        applyAt(out, op.op(), p, op.value());
      }
    }
    return out;
  }

  /**
   * A {@code POST} or {@code PUT} body as the resource to keep: read-only attributes dropped (Okta
   * echoes {@code id}, {@code meta} and {@code groups} from the last response), booleans read.
   */
  public static Map<String, Object> replacement(Map<String, Object> body) {
    Map<String, Object> out = new LinkedHashMap<>();
    if (body == null) return out;
    for (Map.Entry<String, Object> e : body.entrySet()) {
      if (readOnly(e.getKey())) continue;
      out.put(e.getKey(), normalise(e.getKey(), e.getValue()));
    }
    return out;
  }

  /** The resource's {@code active}, {@code null} when it has none. */
  public static Boolean active(Map<String, Object> resource) {
    Object v = resource == null ? null : get(resource, "active");
    v = bool(v);
    return v instanceof Boolean b ? b : null;
  }

  /**
   * The value at an RFC 7644 attribute path in the resource, or null when it has none: {@code
   * title}, {@code name.givenName}, {@code emails[type eq "work"].value} (the first match), the
   * enterprise extension by URN path ({@code urn:…:enterprise:2.0:User:manager.value}, or with a
   * dot after the URN). A sub-attribute of a multi-valued attribute without a filter is the primary
   * value's, else the first's. Used for custom attribute mappings (plan §5.3.2).
   *
   * @throws Invalid for a path that does not parse
   */
  @SuppressWarnings("unchecked")
  public static Object read(Map<String, Object> resource, String path) {
    if (resource == null || path == null || path.isBlank()) return null;
    String text = path.trim();
    for (String s : SCHEMAS) {
      // "urn:…:User.department", as some mapping screens write it
      if (text.length() > s.length()
          && text.regionMatches(true, 0, s, 0, s.length())
          && text.charAt(s.length()) == '.') {
        text = text.substring(0, s.length()) + ":" + text.substring(s.length() + 1);
      }
    }
    Path p = Path.parse(text);
    Map<String, Object> container = resource;
    if (p.schema != null) {
      if (!(get(resource, p.schema) instanceof Map<?, ?> ext)) return null;
      container = (Map<String, Object>) ext;
      if (p.attr == null) return container;
    }
    Object v = get(container, p.attr);
    if (p.filter != null) {
      if (!(v instanceof List<?> list)) return null;
      v = null;
      for (Object el : list) {
        if (el instanceof Map<?, ?> m && p.filter.test((Map<String, Object>) m)) {
          v = el;
          break;
        }
      }
    } else if (p.sub != null && v instanceof List<?> list) {
      Object chosen = null;
      for (Object el : list) {
        if (!(el instanceof Map<?, ?> m)) continue;
        if (chosen == null) chosen = el;
        if (Boolean.TRUE.equals(bool(get(m, "primary")))) {
          chosen = el;
          break;
        }
      }
      v = chosen;
    }
    if (p.sub == null) return v;
    return v instanceof Map<?, ?> m ? get(m, p.sub) : null;
  }

  /** {@code "True"}/{@code "False"} (Entra ID) as booleans; anything else unchanged. */
  public static Object bool(Object v) {
    if (v instanceof String s) {
      if (s.trim().equalsIgnoreCase("true")) return Boolean.TRUE;
      if (s.trim().equalsIgnoreCase("false")) return Boolean.FALSE;
    }
    return v;
  }

  // ---- applying

  @SuppressWarnings("unchecked")
  private static void applyAt(Map<String, Object> resource, Op op, Path p, Object value) {
    Map<String, Object> container = resource;
    if (p.schema != null) {
      String sk = key(resource, p.schema);
      Object ext = resource.get(sk);
      if (!(ext instanceof Map)) {
        if (op == Op.REMOVE) return;
        ext = new LinkedHashMap<String, Object>();
        resource.put(sk, ext);
        Object schemas = get(resource, "schemas");
        if (schemas instanceof List<?> l
            && l.stream().noneMatch(s -> p.schema.equalsIgnoreCase(String.valueOf(s)))) {
          ((List<Object>) l).add(p.schema);
        }
      }
      container = (Map<String, Object>) ext;
      if (p.attr == null) {
        if (op == Op.REMOVE) {
          resource.remove(sk);
          return;
        }
        if (!(value instanceof Map<?, ?> m)) {
          throw new Invalid("invalidValue", "The value for " + p.schema + " must be an object");
        }
        for (Map.Entry<?, ?> e : m.entrySet()) {
          applyAt(
              resource,
              op,
              new Path(p.schema, String.valueOf(e.getKey()), null, null),
              e.getValue());
        }
        return;
      }
      // Entra ID sends the manager as a bare id; the schema has it as {value}
      if (p.schema.equalsIgnoreCase(ENTERPRISE_USER)
          && p.attr.equalsIgnoreCase("manager")
          && p.filter == null
          && p.sub == null
          && value instanceof String s) {
        Map<String, Object> manager = new LinkedHashMap<>();
        manager.put("value", s);
        value = manager;
      }
      applyAttr(container, op, p, value);
      if (op == Op.REMOVE) dropEmpty(resource, sk);
      return;
    }
    applyAttr(container, op, p, value);
  }

  @SuppressWarnings("unchecked")
  private static void applyAttr(Map<String, Object> container, Op op, Path p, Object value) {
    String k = key(container, p.attr);
    if (p.filter == null) {
      if (p.sub == null) {
        switch (op) {
          case ADD -> add(container, k, value);
          case REPLACE -> replace(container, k, value);
          case REMOVE -> remove(container, k, value);
        }
      } else {
        Object existing = container.get(k);
        if (existing instanceof List<?> list) {
          // a sub-attribute of a multi-valued attribute without a filter: every element
          for (Object el : list) {
            if (el instanceof Map<?, ?> m) setSub((Map<String, Object>) m, op, p.sub, value);
          }
          if (op == Op.REMOVE) dropEmpty(container, k);
          return;
        }
        if (!(existing instanceof Map)) {
          if (op == Op.REMOVE) return;
          existing = new LinkedHashMap<String, Object>();
          container.put(k, existing);
        }
        setSub((Map<String, Object>) existing, op, p.sub, value);
        if (op == Op.REMOVE) dropEmpty(container, k);
      }
    } else {
      Object existing = container.get(k);
      List<Object> list = existing instanceof List<?> l ? (List<Object>) l : new ArrayList<>();
      List<Map<String, Object>> matches = new ArrayList<>();
      for (Object el : list) {
        if (el instanceof Map<?, ?> m && p.filter.test((Map<String, Object>) m)) {
          matches.add((Map<String, Object>) m);
        }
      }
      if (op == Op.REMOVE) {
        if (p.sub == null) {
          list.removeIf(el -> matches.stream().anyMatch(m -> m == el));
        } else {
          for (Map<String, Object> m : matches) setSub(m, op, p.sub, value);
        }
        if (existing != null) dropEmpty(container, k);
        return;
      }
      if (matches.isEmpty()) {
        Map<String, Object> eqs = p.filter.equalities();
        if (eqs == null) {
          throw new Invalid("noTarget", "No value of " + p.attr + " matches the filter");
        }
        Map<String, Object> el = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : eqs.entrySet()) {
          el.put(e.getKey(), normalise(e.getKey(), e.getValue()));
        }
        if (p.sub != null) {
          el.put(key(el, p.sub), normalise(p.sub, value));
        } else if (value instanceof Map<?, ?> v) {
          mergeInto(el, (Map<String, Object>) v);
        } else {
          throw new Invalid("invalidValue", "The value for " + p.attr + " must be an object");
        }
        list.add(el);
        if (existing == null) container.put(k, list);
        if (Boolean.TRUE.equals(bool(get(el, "primary")))) onlyPrimary(list, el);
        return;
      }
      for (Map<String, Object> m : matches) {
        if (p.sub != null) {
          setSub(m, op, p.sub, value);
          if (p.sub.equalsIgnoreCase("primary") && Boolean.TRUE.equals(bool(value))) {
            onlyPrimary(list, m);
          }
        } else if (value instanceof Map<?, ?> v) {
          if (op == Op.REPLACE) m.clear();
          mergeInto(m, (Map<String, Object>) v);
        } else {
          throw new Invalid("invalidValue", "The value for " + p.attr + " must be an object");
        }
      }
    }
  }

  @SuppressWarnings("unchecked")
  private static void add(Map<String, Object> container, String k, Object value) {
    Object existing = container.get(k);
    Object v = normalise(k, value);
    if (v instanceof List<?> items) {
      List<Object> list = existing instanceof List<?> l ? (List<Object>) l : new ArrayList<>();
      if (!(existing instanceof List)) container.put(k, list);
      for (Object item : items) addItem(list, item);
    } else if (existing instanceof List<?> l) {
      addItem((List<Object>) l, v);
    } else if (v instanceof Map<?, ?> m && existing instanceof Map<?, ?> e) {
      mergeInto((Map<String, Object>) e, (Map<String, Object>) m);
    } else {
      container.put(k, v);
    }
  }

  @SuppressWarnings("unchecked")
  private static void replace(Map<String, Object> container, String k, Object value) {
    Object existing = container.get(k);
    Object v = normalise(k, value);
    if (v instanceof Map<?, ?> m && existing instanceof Map<?, ?> e) {
      // RFC 7644 §3.5.2.3: a complex attribute's unnamed sub-attributes are left as they are
      mergeInto((Map<String, Object>) e, (Map<String, Object>) m);
    } else {
      container.put(k, v);
    }
  }

  @SuppressWarnings("unchecked")
  private static void remove(Map<String, Object> container, String k, Object value) {
    Object existing = container.get(k);
    if (value != null && existing instanceof List<?> l) {
      // Entra ID removes group members as {path: members, value: [{value: id}]}
      List<Object> items = value instanceof List<?> vl ? (List<Object>) vl : List.of(value);
      ((List<Object>) l).removeIf(el -> items.stream().anyMatch(i -> same(el, normalise(k, i))));
      dropEmpty(container, k);
    } else {
      container.remove(k);
    }
  }

  private static void setSub(Map<String, Object> m, Op op, String sub, Object value) {
    String sk = key(m, sub);
    if (op == Op.REMOVE) {
      m.remove(sk);
    } else {
      m.put(sk, normalise(sub, value));
    }
  }

  private static void addItem(List<Object> list, Object item) {
    Object v = normalise(null, item);
    for (int i = 0; i < list.size(); i++) {
      if (same(list.get(i), v)) {
        list.set(i, v);
        if (v instanceof Map<?, ?> m && Boolean.TRUE.equals(bool(get(m, "primary")))) {
          onlyPrimary(list, v);
        }
        return;
      }
    }
    list.add(v);
    if (v instanceof Map<?, ?> m && Boolean.TRUE.equals(bool(get(m, "primary")))) {
      onlyPrimary(list, v);
    }
  }

  /** RFC 7643 §2.4: at most one value of a multi-valued attribute is primary. */
  @SuppressWarnings("unchecked")
  private static void onlyPrimary(List<Object> list, Object primary) {
    for (Object el : list) {
      if (el != primary && el instanceof Map<?, ?> m) {
        String pk = key((Map<String, Object>) m, "primary");
        if (Boolean.TRUE.equals(bool(m.get(pk)))) ((Map<String, Object>) m).put(pk, false);
      }
    }
  }

  /** The same value of a multi-valued attribute: the same {@code value} (and type, when both have one). */
  private static boolean same(Object a, Object b) {
    if (a instanceof Map<?, ?> ma && b instanceof Map<?, ?> mb) {
      Object va = get(ma, "value");
      Object vb = get(mb, "value");
      if (va != null && vb != null) {
        Object ta = get(ma, "type");
        Object tb = get(mb, "type");
        return equalValues(va, vb) && (ta == null || tb == null || equalValues(ta, tb));
      }
    }
    return Objects.equals(a, b);
  }

  private static boolean equalValues(Object a, Object b) {
    if (a instanceof String sa && b instanceof String sb) return sa.equalsIgnoreCase(sb);
    return Objects.equals(a, b);
  }

  @SuppressWarnings("unchecked")
  private static void mergeInto(Map<String, Object> target, Map<String, Object> source) {
    for (Map.Entry<String, Object> e : source.entrySet()) {
      target.put(key(target, e.getKey()), normalise(e.getKey(), e.getValue()));
    }
  }

  private static void dropEmpty(Map<String, Object> container, String k) {
    Object v = container.get(k);
    if (v instanceof List<?> l && l.isEmpty() || v instanceof Map<?, ?> m && m.isEmpty()) {
      container.remove(k);
    }
  }

  /** A copy of the value with {@code active}/{@code primary} strings read as booleans. */
  @SuppressWarnings("unchecked")
  private static Object normalise(String name, Object v) {
    if (v instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      for (Map.Entry<?, ?> e : m.entrySet()) {
        String k = String.valueOf(e.getKey());
        out.put(k, normalise(k, e.getValue()));
      }
      return out;
    }
    if (v instanceof List<?> l) {
      List<Object> out = new ArrayList<>();
      for (Object el : l) out.add(normalise(name, el));
      return out;
    }
    if (name != null && BOOLEANS.contains(name.toLowerCase(Locale.ROOT))) return bool(v);
    return v;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> copyMap(Map<String, Object> m) {
    return (Map<String, Object>) normalise(null, m);
  }

  private static boolean readOnly(String name) {
    return name != null && READ_ONLY.contains(name.toLowerCase(Locale.ROOT));
  }

  /** The map's key for the name without regard to case, else the name. */
  private static String key(Map<String, ?> m, String name) {
    if (m.containsKey(name)) return name;
    for (String k : m.keySet()) if (k.equalsIgnoreCase(name)) return k;
    return name;
  }

  private static Object get(Map<?, ?> m, String name) {
    if (m.containsKey(name)) return m.get(name);
    for (Map.Entry<?, ?> e : m.entrySet()) {
      if (String.valueOf(e.getKey()).equalsIgnoreCase(name)) return e.getValue();
    }
    return null;
  }

  // ---- paths: [schema URN ":"] attr ["[" filter "]"] ["." sub]

  record Path(String schema, String attr, Filter filter, String sub) {
    static Path parse(String text) {
      String rest = text.trim();
      String schema = null;
      if (rest.regionMatches(true, 0, "urn:", 0, 4)) {
        String known = null;
        for (String s : SCHEMAS) {
          if (rest.regionMatches(true, 0, s, 0, s.length())
              && (rest.length() == s.length() || rest.charAt(s.length()) == ':')) {
            known = s;
            break;
          }
        }
        if (known == null) {
          int bracket = rest.indexOf('[');
          int colon = rest.lastIndexOf(':', bracket < 0 ? rest.length() - 1 : bracket);
          if (colon < 4) throw new Invalid("invalidPath", "Invalid path: " + text);
          known = rest.substring(0, colon);
        }
        rest = rest.length() == known.length() ? "" : rest.substring(known.length() + 1);
        schema = CORE.contains(known.toLowerCase(Locale.ROOT)) ? null : known;
        if (rest.isEmpty()) {
          if (schema == null) throw new Invalid("invalidPath", "Invalid path: " + text);
          return new Path(schema, null, null, null);
        }
      }
      int i = 0;
      while (i < rest.length() && nameChar(rest.charAt(i))) i++;
      String attr = rest.substring(0, i);
      if (attr.isEmpty()) throw new Invalid("invalidPath", "Invalid path: " + text);
      Filter filter = null;
      if (i < rest.length() && rest.charAt(i) == '[') {
        int close = closing(rest, i);
        if (close < 0) throw new Invalid("invalidPath", "Invalid path: " + text);
        filter = Filter.parse(rest.substring(i + 1, close), text);
        i = close + 1;
      }
      String sub = null;
      if (i < rest.length()) {
        if (rest.charAt(i) != '.') throw new Invalid("invalidPath", "Invalid path: " + text);
        sub = rest.substring(i + 1);
        if (sub.isEmpty() || !sub.chars().allMatch(c -> nameChar((char) c))) {
          throw new Invalid("invalidPath", "Invalid path: " + text);
        }
      }
      return new Path(schema, attr, filter, sub);
    }

    private static int closing(String s, int open) {
      boolean quoted = false;
      for (int i = open + 1; i < s.length(); i++) {
        char c = s.charAt(i);
        if (quoted) {
          if (c == '\\') i++;
          else if (c == '"') quoted = false;
        } else if (c == '"') {
          quoted = true;
        } else if (c == ']') {
          return i;
        }
      }
      return -1;
    }
  }

  private static boolean nameChar(char c) {
    return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '$';
  }

  // ---- value filters (RFC 7644 §3.4.2.2) on one element of a multi-valued attribute

  interface Filter {
    boolean test(Map<String, Object> element);

    /** The {@code attr eq value} tests of a filter made only of them, joined by {@code and}. */
    default Map<String, Object> equalities() {
      return null;
    }

    static Filter parse(String text, String path) {
      FilterParser p = new FilterParser(text, path);
      Filter f = p.or();
      if (p.peek() != null) throw p.invalid();
      return f;
    }
  }

  private record Compare(String attr, String op, Object value) implements Filter {
    @Override
    public boolean test(Map<String, Object> element) {
      Object actual = bool(get(element, attr));
      if (op.equals("pr")) {
        return actual != null
            && !(actual instanceof String s && s.isEmpty())
            && !(actual instanceof List<?> l && l.isEmpty());
      }
      Object expected = value;
      if (expected == null) {
        return switch (op) {
          case "eq" -> actual == null;
          case "ne" -> actual != null;
          default -> false;
        };
      }
      if (actual == null) return op.equals("ne");
      if (expected instanceof Boolean || actual instanceof Boolean) {
        boolean eq = Objects.equals(actual, bool(expected));
        return switch (op) {
          case "eq" -> eq;
          case "ne" -> !eq;
          default -> false;
        };
      }
      if (expected instanceof Number n && actual instanceof Number a) {
        int c = new BigDecimal(a.toString()).compareTo(new BigDecimal(n.toString()));
        return compare(c);
      }
      String as = String.valueOf(actual).toLowerCase(Locale.ROOT);
      String es = String.valueOf(expected).toLowerCase(Locale.ROOT);
      return switch (op) {
        case "co" -> as.contains(es);
        case "sw" -> as.startsWith(es);
        case "ew" -> as.endsWith(es);
        default -> compare(as.compareTo(es));
      };
    }

    private boolean compare(int c) {
      return switch (op) {
        case "eq" -> c == 0;
        case "ne" -> c != 0;
        case "gt" -> c > 0;
        case "ge" -> c >= 0;
        case "lt" -> c < 0;
        case "le" -> c <= 0;
        default -> false;
      };
    }

    @Override
    public Map<String, Object> equalities() {
      if (!op.equals("eq") || value == null) return null;
      Map<String, Object> m = new LinkedHashMap<>();
      m.put(attr, value);
      return m;
    }
  }

  private record And(Filter left, Filter right) implements Filter {
    @Override
    public boolean test(Map<String, Object> element) {
      return left.test(element) && right.test(element);
    }

    @Override
    public Map<String, Object> equalities() {
      Map<String, Object> l = left.equalities();
      Map<String, Object> r = right.equalities();
      if (l == null || r == null) return null;
      l.putAll(r);
      return l;
    }
  }

  private record Or(Filter left, Filter right) implements Filter {
    @Override
    public boolean test(Map<String, Object> element) {
      return left.test(element) || right.test(element);
    }
  }

  private record Not(Filter inner) implements Filter {
    @Override
    public boolean test(Map<String, Object> element) {
      return !inner.test(element);
    }
  }

  private static final class FilterParser {
    private static final Set<String> OPS =
        Set.of("eq", "ne", "co", "sw", "ew", "gt", "ge", "lt", "le");
    private final List<Object> tokens = new ArrayList<>();
    private final String path;
    private int pos;

    /** A quoted string in the filter, kept apart from the words. */
    private record Str(String value) {}

    FilterParser(String text, String path) {
      this.path = path;
      int i = 0;
      while (i < text.length()) {
        char c = text.charAt(i);
        if (Character.isWhitespace(c)) {
          i++;
        } else if (c == '(' || c == ')') {
          tokens.add(String.valueOf(c));
          i++;
        } else if (c == '"') {
          StringBuilder sb = new StringBuilder();
          i++;
          boolean closed = false;
          while (i < text.length()) {
            char d = text.charAt(i++);
            if (d == '\\' && i < text.length()) {
              char e = text.charAt(i++);
              switch (e) {
                case 'n' -> sb.append('\n');
                case 't' -> sb.append('\t');
                case 'r' -> sb.append('\r');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'u' -> {
                  if (i + 4 > text.length()) throw invalid();
                  sb.append((char) Integer.parseInt(text.substring(i, i + 4), 16));
                  i += 4;
                }
                default -> sb.append(e);
              }
            } else if (d == '"') {
              closed = true;
              break;
            } else {
              sb.append(d);
            }
          }
          if (!closed) throw invalid();
          tokens.add(new Str(sb.toString()));
        } else {
          int start = i;
          while (i < text.length()
              && !Character.isWhitespace(text.charAt(i))
              && "()\"".indexOf(text.charAt(i)) < 0) {
            i++;
          }
          tokens.add(text.substring(start, i));
        }
      }
    }

    Invalid invalid() {
      return new Invalid("invalidPath", "Invalid filter in path: " + path);
    }

    Object peek() {
      return pos < tokens.size() ? tokens.get(pos) : null;
    }

    private boolean word(String w) {
      return peek() instanceof String s && s.equalsIgnoreCase(w);
    }

    Filter or() {
      Filter f = and();
      while (word("or")) {
        pos++;
        f = new Or(f, and());
      }
      return f;
    }

    Filter and() {
      Filter f = unary();
      while (word("and")) {
        pos++;
        f = new And(f, unary());
      }
      return f;
    }

    Filter unary() {
      if (word("not")) {
        pos++;
        return new Not(group());
      }
      if (word("(")) return group();
      if (!(peek() instanceof String attr)
          || attr.isEmpty()
          || !attr.chars().allMatch(c -> nameChar((char) c))) {
        throw invalid();
      }
      pos++;
      if (!(peek() instanceof String op)) throw invalid();
      String o = op.toLowerCase(Locale.ROOT);
      pos++;
      if (o.equals("pr")) return new Compare(attr, o, null);
      if (!OPS.contains(o)) throw invalid();
      Object t = peek();
      if (t == null) throw invalid();
      pos++;
      Object value;
      if (t instanceof Str s) {
        value = s.value();
      } else {
        String w = (String) t;
        if (w.equalsIgnoreCase("true")) value = Boolean.TRUE;
        else if (w.equalsIgnoreCase("false")) value = Boolean.FALSE;
        else if (w.equalsIgnoreCase("null")) value = null;
        else {
          try {
            value = new BigDecimal(w);
          } catch (NumberFormatException e) {
            throw invalid();
          }
        }
      }
      return new Compare(attr, o, value);
    }

    private Filter group() {
      if (!word("(")) throw invalid();
      pos++;
      Filter f = or();
      if (!word(")")) throw invalid();
      pos++;
      return f;
    }
  }
}
