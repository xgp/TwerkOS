package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.scim.ScimPatch;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A directory user's WorkOS fields, read from {@code RAW}, the IdP's SCIM view of the user
 * (Directory Sync plan §5.3.2). Pure functions, following what WorkOS answered in Phase 0.2 and 0.8
 * ({@code .dev/captures/dsync/}):
 *
 * <ul>
 *   <li>{@code email}: the primary {@code emails} value, else the first {@code work}, else the
 *       first {@code home}, null when that is not an address; {@code userName} when it is an email
 *       address and no entry has a value (Entra ID sends no {@code emails} by default). D-108.
 *   <li>{@code first_name}/{@code last_name}: {@code name.givenName}/{@code name.familyName}.
 *   <li>{@code name}: {@code displayName}, else {@code name.formatted}; null when the IdP sends
 *       neither, never built from the parts.
 *   <li>{@code idp_id}: {@code externalId}.
 *   <li>The deprecated fields are empty, as WorkOS answers them today: {@code job_title} and {@code
 *       username} null, {@code emails} {@code []}, even when the IdP sends {@code title} and {@code
 *       userName}.
 *   <li>{@code custom_attributes}: one key per mapping, the value at its SCIM path or null; {@code
 *       {}} without mappings, as WorkOS answers when none is configured, even for a user with the
 *       enterprise extension (D-92).
 * </ul>
 */
public final class DirectoryUserFields {
  private DirectoryUserFields() {}

  private static final String ENTERPRISE = ScimPatch.ENTERPRISE_USER + ":";

  /**
   * WorkOS's predefined custom attributes and the SCIM path each is read from when a mapping names
   * it without a path (D-92). An environment maps any other name by giving its path.
   */
  public static final Map<String, String> PREDEFINED = predefined();

  private static Map<String, String> predefined() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("department_name", ENTERPRISE + "department");
    m.put("division_name", ENTERPRISE + "division");
    m.put("cost_center_name", ENTERPRISE + "costCenter");
    m.put("employee_number", ENTERPRISE + "employeeNumber");
    m.put("manager_id", ENTERPRISE + "manager.value");
    m.put("job_title", "title");
    m.put("employment_type", "userType");
    m.put("username", "userName");
    return Collections.unmodifiableMap(m);
  }

  /** A custom attribute: its name in {@code custom_attributes} and the SCIM path it is read from. */
  public record Mapping(String name, String path) {}

  /**
   * The mappings of a setting, JSON {@code [{name, path}]}: the environment's {@code
   * dsync-custom-attributes}, or a directory's overrides. A predefined name may leave out its path.
   * In a directory's overrides, an explicit {@code "path": null} removes the name there.
   *
   * @param overrides true for a directory's overrides, where an explicit null path means "not here"
   * @throws IllegalArgumentException for JSON that is not such a list, a blank or repeated name, an
   *     unknown name without a path, or a path that does not parse
   */
  public static List<Mapping> parse(String json, boolean overrides) {
    List<Mapping> out = new ArrayList<>();
    if (json == null || json.isBlank()) return out;
    Object v;
    try {
      v = Json.MAPPER.readValue(json, Object.class);
    } catch (Exception e) {
      throw new IllegalArgumentException("Custom attribute mappings must be JSON");
    }
    if (!(v instanceof List<?> list)) {
      throw new IllegalArgumentException("Custom attribute mappings must be a JSON array");
    }
    for (Object o : list) {
      if (!(o instanceof Map<?, ?> m)
          || !(m.get("name") instanceof String name)
          || name.isBlank()) {
        throw new IllegalArgumentException("Each custom attribute mapping needs a name");
      }
      String n = name.trim();
      if (out.stream().anyMatch(x -> x.name().equals(n))) {
        throw new IllegalArgumentException("Custom attribute " + n + " is mapped twice");
      }
      Object p = m.get("path");
      if (p != null && !(p instanceof String)) {
        throw new IllegalArgumentException("The path of custom attribute " + n + " must be text");
      }
      String path = p == null || ((String) p).isBlank() ? null : ((String) p).trim();
      // an override's explicit "path": null removes the name; a left-out path is the default
      boolean removes = overrides && m.containsKey("path") && path == null;
      if (path == null && !removes) path = PREDEFINED.get(n);
      if (path == null && !removes) {
        throw new IllegalArgumentException(
            "Custom attribute " + n + " needs a path: it is not one of " + PREDEFINED.keySet());
      }
      if (path != null) {
        try {
          ScimPatch.read(Map.of(), path);
        } catch (ScimPatch.Invalid e) {
          throw new IllegalArgumentException(
              "The path of custom attribute " + n + " is not a SCIM path: " + path);
        }
      }
      out.add(new Mapping(n, path));
    }
    return out;
  }

  /**
   * The environment's mappings with a directory's overrides applied: an override replaces the path
   * of the name it names, a null path removes it, a new name is added at the end. An override with
   * a null path for a name the environment does not map is ignored.
   */
  public static List<Mapping> merge(List<Mapping> environment, List<Mapping> directory) {
    List<Mapping> out = new ArrayList<>(environment);
    for (Mapping d : directory) {
      int i = -1;
      for (int j = 0; j < out.size(); j++) if (out.get(j).name().equals(d.name())) i = j;
      if (d.path() == null) {
        if (i >= 0) out.remove(i);
      } else if (i >= 0) {
        out.set(i, d);
      } else {
        out.add(d);
      }
    }
    return out;
  }

  /** {@code custom_attributes}: every mapped name, with the value at its path or null. */
  public static Map<String, Object> customAttributes(
      Map<String, Object> raw, List<Mapping> mappings) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (Mapping m : mappings) {
      Object v;
      try {
        v = ScimPatch.read(raw, m.path());
      } catch (ScimPatch.Invalid e) {
        v = null; // checked when the mapping was set; a stored one that no longer parses reads null
      }
      out.put(m.name(), v);
    }
    return out;
  }

  /**
   * WorkOS's choice of the directory user's email ({@code workos-scim-requirements.json}, D-108):
   * among the {@code emails} entries with a value, the one marked {@code primary}, else the first of
   * {@code type} {@code work}, else the first of {@code type} {@code home}; null when none is, or
   * when the chosen value is not an email address (WorkOS accepts the user without an email). A
   * user with no entry with a value has {@code userName} when it is an email address, as WorkOS
   * fills {@code emails} from it. Lowercased, as WorkOS shows it (D-109).
   */
  public static String email(Map<String, Object> raw) {
    if (raw == null) return null;
    String primary = null;
    String work = null;
    String home = null;
    boolean any = false;
    if (get(raw, "emails") instanceof List<?> emails) {
      for (Object e : emails) {
        if (!(e instanceof Map<?, ?> m) || !(get(m, "value") instanceof String value)) continue;
        if (value.isBlank()) continue;
        any = true;
        String type = get(m, "type") instanceof String t ? t.trim() : "";
        if (primary == null && Boolean.TRUE.equals(ScimPatch.bool(get(m, "primary")))) {
          primary = value;
        } else if (work == null && type.equalsIgnoreCase("work")) work = value;
        else if (home == null && type.equalsIgnoreCase("home")) home = value;
      }
    }
    if (!any) return get(raw, "userName") instanceof String u && isEmail(u) ? lower(u) : null;
    String chosen = primary != null ? primary : work != null ? work : home;
    return chosen != null && isEmail(chosen.trim()) ? lower(chosen) : null;
  }

  /** WorkOS's REST API shows the email lowercased ({@code workos-scim-uniqueness.json}, D-109). */
  private static String lower(String email) {
    return email.trim().toLowerCase(Locale.ROOT);
  }

  /**
   * True when WorkOS takes the user's email from the body: an {@code emails} entry with a value, or
   * a {@code userName} that is an email address. A create without one is refused (D-108).
   */
  public static boolean hasUsableEmail(Map<String, Object> raw) {
    if (raw == null) return false;
    if (get(raw, "emails") instanceof List<?> emails) {
      for (Object e : emails) {
        if (e instanceof Map<?, ?> m && get(m, "value") instanceof String value && !value.isBlank())
          return true;
      }
    }
    return get(raw, "userName") instanceof String u && isEmail(u);
  }

  public static String firstName(Map<String, Object> raw) {
    return text(nameField(raw, "givenName"));
  }

  public static String lastName(Map<String, Object> raw) {
    return text(nameField(raw, "familyName"));
  }

  public static String name(Map<String, Object> raw) {
    if (raw == null) return null;
    String display = text(get(raw, "displayName"));
    return display != null ? display : text(nameField(raw, "formatted"));
  }

  public static String idpId(Map<String, Object> raw) {
    Object v = raw == null ? null : get(raw, "externalId");
    if (v instanceof Number n) return n.toString();
    return text(v);
  }

  /**
   * The directory user's fields from {@code idp_id} to {@code custom_attributes}, in WorkOS's order
   * (plan §6): {@code idp_id, email, first_name, last_name, name, job_title, username, emails}, then
   * {@code custom_attributes}. The REST API and the events put {@code state} and {@code
   * raw_attributes} between {@code emails} and {@code custom_attributes}.
   */
  public static Map<String, Object> fields(
      Map<String, Object> raw, Map<String, Object> customAttributes) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("idp_id", idpId(raw));
    out.put("email", email(raw));
    out.put("first_name", firstName(raw));
    out.put("last_name", lastName(raw));
    out.put("name", name(raw));
    out.put("job_title", null);
    out.put("username", null);
    out.put("emails", List.of());
    out.put("custom_attributes", customAttributes == null ? Map.of() : customAttributes);
    return out;
  }

  private static Object nameField(Map<String, Object> raw, String sub) {
    return raw != null && get(raw, "name") instanceof Map<?, ?> n ? get(n, sub) : null;
  }

  private static String text(Object v) {
    return v instanceof String s && !s.isBlank() ? s : null;
  }

  private static boolean isEmail(String s) {
    int at = s.indexOf('@');
    return at > 0 && at == s.lastIndexOf('@') && at < s.length() - 1 && !s.contains(" ");
  }

  /** SCIM attribute names are case-insensitive (RFC 7643 §2.1). */
  private static Object get(Map<?, ?> m, String name) {
    if (m.containsKey(name)) return m.get(name);
    String lower = name.toLowerCase(Locale.ROOT);
    for (Map.Entry<?, ?> e : m.entrySet()) {
      if (String.valueOf(e.getKey()).toLowerCase(Locale.ROOT).equals(lower)) return e.getValue();
    }
    return null;
  }
}
