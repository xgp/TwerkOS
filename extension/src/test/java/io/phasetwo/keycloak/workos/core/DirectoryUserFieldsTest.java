package io.phasetwo.keycloak.workos.core;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.phasetwo.keycloak.workos.core.DirectoryUserFields.Mapping;
import io.phasetwo.keycloak.workos.scim.ScimPatch;
import io.phasetwo.keycloak.workos.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@link DirectoryUserFields}: {@code RAW} → the directory user's fields and {@code
 * custom_attributes}, checked against what WorkOS answered for the same SCIM requests (Phase 0.2 and
 * 0.8, read from {@code .dev/captures/dsync/}).
 */
class DirectoryUserFieldsTest {
  static final String ENTERPRISE = ScimPatch.ENTERPRISE_USER;

  @SuppressWarnings("unchecked")
  static Map<String, Object> capture(String file) throws Exception {
    return Json.read(Files.readString(Path.of("..", ".dev", "captures", "dsync", file)));
  }

  /** The body of the first captured request whose step starts with {@code step}. */
  @SuppressWarnings("unchecked")
  static Map<String, Object> request(String file, String step) throws Exception {
    for (Object r : (List<Object>) capture(file).get("requests")) {
      Map<String, Object> req = (Map<String, Object>) r;
      if (((String) req.get("step")).startsWith(step)) return (Map<String, Object>) req.get("body");
    }
    throw new AssertionError("No captured request: " + step);
  }

  /** WorkOS's directory user with this email in a captured REST list, or in an event's data. */
  @SuppressWarnings("unchecked")
  static Map<String, Object> workosUser(Object node, String email) {
    if (node instanceof Map<?, ?> m) {
      if ("directory_user".equals(m.get("object")) && email.equals(m.get("email"))) {
        return (Map<String, Object>) m;
      }
      for (Object v : m.values()) {
        Map<String, Object> found = workosUser(v, email);
        if (found != null) return found;
      }
    } else if (node instanceof List<?> l) {
      for (Object v : l) {
        Map<String, Object> found = workosUser(v, email);
        if (found != null) return found;
      }
    }
    return null;
  }

  /**
   * TwerkOS's fields for {@code raw} equal WorkOS's, key for key, and in WorkOS's order when {@code
   * rest} (an event's {@code data} comes back from the Events API in alphabetical order, plan §6).
   */
  static void assertSameAsWorkOS(
      Map<String, Object> raw, Map<String, Object> workos, boolean rest) {
    assertThat("WorkOS's user is in the capture", workos != null);
    Map<String, Object> ours = DirectoryUserFields.fields(raw, Map.of());
    for (String k : ours.keySet()) {
      assertThat(k, workos.containsKey(k));
      assertThat(k, ours.get(k), is(workos.get(k)));
    }
    if (!rest) return;
    // WorkOS's order, with state and raw_attributes between emails and custom_attributes
    List<String> order = new ArrayList<>(workos.keySet());
    order.retainAll(ours.keySet());
    assertThat(new ArrayList<>(ours.keySet()), is(order));
  }

  @Test
  void genericCreateGivesWorkOSFields() throws Exception {
    Map<String, Object> c = capture("workos-generic-scim.json");
    @SuppressWarnings("unchecked")
    Map<String, Object> raw =
        ScimPatch.replacement((Map<String, Object>) c.get("scim_create_user_response"));
    // the enterprise extension and title are there, and WorkOS still answers {} and null
    assertSameAsWorkOS(
        raw, workosUser(c.get("rest_directory_users"), "ada@scim-test.example"), true);
  }

  @Test
  void oktaCreateGivesWorkOSFields() throws Exception {
    Map<String, Object> raw = ScimPatch.replacement(request("okta-to-workos.json", "assign user"));
    Map<String, Object> workos =
        workosUser(capture("okta-to-workos.json").get("events"), "kc-wizard-test@acme.test");
    assertSameAsWorkOS(raw, workos, false);
    assertThat(DirectoryUserFields.idpId(raw), is("00u19icxvnnwuc1GY698"));
  }

  @Test
  void entraCreateTakesTheEmailFromUserName() throws Exception {
    Map<String, Object> raw =
        ScimPatch.replacement(request("entra-to-workos.json", "same, after remapping"));
    assertThat(raw.get("emails"), nullValue());
    Map<String, Object> workos =
        workosUser(capture("entra-to-workos.json").get("events"), "alice@example.com");
    assertSameAsWorkOS(raw, workos, false);
  }

  @Test
  void entraTitleAndDepartmentChangeNoMappedField() throws Exception {
    Map<String, Object> created =
        ScimPatch.replacement(request("entra-to-workos.json", "same, after remapping"));
    Map<String, Object> patched =
        ScimPatch.apply(created, request("entra-to-workos.json", "set jobTitle"));
    // previous_attributes {} on WorkOS: nothing it maps moved
    assertThat(
        DirectoryUserFields.fields(patched, Map.of()),
        is(DirectoryUserFields.fields(created, Map.of())));
    assertThat(DirectoryUserFields.fields(patched, Map.of()).get("job_title"), nullValue());
  }

  @Test
  void emailRules() {
    Map<String, Object> primarySecond =
        Json.read(
            "{\"userName\":\"u@x.test\",\"emails\":[{\"value\":\"a@x.test\"},"
                + "{\"value\":\"b@x.test\",\"primary\":\"True\"}]}");
    assertThat(DirectoryUserFields.email(primarySecond), is("b@x.test"));
    // WorkOS's choice (workos-scim-requirements.json, D-108): no primary, no type: no email, even
    // with an email userName; an entry without a value does not count
    Map<String, Object> noPrimary =
        Json.read(
            "{\"userName\":\"u@x.test\",\"emails\":[{\"type\":\"home\"},{\"value\":\"a@x.test\"}]}");
    assertThat(DirectoryUserFields.email(noPrimary), nullValue());
    // another type, then home: the home address
    assertThat(
        DirectoryUserFields.email(
            Json.read(
                "{\"emails\":[{\"type\":\"other\",\"value\":\"o@x.test\"},"
                    + "{\"type\":\"home\",\"value\":\"h@x.test\"}]}")),
        is("h@x.test"));
    // work before home, whatever the order
    assertThat(
        DirectoryUserFields.email(
            Json.read(
                "{\"emails\":[{\"type\":\"home\",\"value\":\"h@x.test\"},"
                    + "{\"type\":\"Work\",\"value\":\"w@x.test\"}]}")),
        is("w@x.test"));
    // a malformed primary: accepted, no email
    assertThat(
        DirectoryUserFields.email(
            Json.read(
                "{\"userName\":\"u@x.test\",\"emails\":[{\"primary\":true,\"type\":\"work\","
                    + "\"value\":\"not-an-address\"}]}")),
        nullValue());
    // no entry with a value: the userName when it is an address
    assertThat(DirectoryUserFields.email(Json.read("{\"userName\":\"u@x.test\"}")), is("u@x.test"));
    assertThat(
        DirectoryUserFields.email(
            Json.read("{\"userName\":\"u@x.test\",\"emails\":[{\"value\":\" \"}]}")),
        is("u@x.test"));
    assertThat(DirectoryUserFields.email(Json.read("{\"userName\":\"alice\"}")), nullValue());
    assertThat(DirectoryUserFields.email(Map.of()), nullValue());
  }

  @Test
  void usableEmailIsAValueOrAnEmailUserName() {
    assertThat(
        DirectoryUserFields.hasUsableEmail(
            Json.read("{\"userName\":\"alice\",\"emails\":[{\"value\":\"not-an-address\"}]}")),
        is(true));
    assertThat(
        DirectoryUserFields.hasUsableEmail(Json.read("{\"userName\":\"a@x.test\"}")), is(true));
    assertThat(
        DirectoryUserFields.hasUsableEmail(
            Json.read(
                "{\"userName\":\"alice\",\"emails\":[{\"value\":\"  \"},{\"type\":\"work\"}]}")),
        is(false));
    assertThat(
        DirectoryUserFields.hasUsableEmail(Json.read("{\"userName\":\"alice\"}")), is(false));
  }

  @Test
  void nameIsNeverBuiltFromTheParts() {
    Map<String, Object> parts =
        Json.read("{\"name\":{\"givenName\":\"Bob\",\"familyName\":\"Babbage\"}}");
    Map<String, Object> f = DirectoryUserFields.fields(parts, null);
    assertThat(f, hasEntry("first_name", "Bob"));
    assertThat(f, hasEntry("last_name", "Babbage"));
    assertThat(f.get("name"), nullValue());
    assertThat(f.get("idp_id"), nullValue());
    assertThat((Map<?, ?>) f.get("custom_attributes"), anEmptyMap());
    assertThat((List<?>) f.get("emails"), empty());
    assertThat(
        DirectoryUserFields.name(Json.read("{\"name\":{\"formatted\":\"Bob B\"}}")), is("Bob B"));
    assertThat(
        DirectoryUserFields.name(
            Json.read("{\"displayName\":\"Bobby\",\"name\":{\"formatted\":\"Bob B\"}}")),
        is("Bobby"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void customAttributesFollowTheMappings() throws Exception {
    Map<String, Object> raw =
        ScimPatch.replacement(
            (Map<String, Object>)
                capture("workos-generic-scim.json").get("scim_create_user_response"));
    List<Mapping> env =
        DirectoryUserFields.parse(
            "[{\"name\":\"department_name\"},{\"name\":\"manager_id\"},"
                + "{\"name\":\"cost_center_name\"},"
                + "{\"name\":\"work_phone\",\"path\":\"phoneNumbers[type eq \\\"work\\\"].value\"},"
                + "{\"name\":\"title\",\"path\":\"title\"}]",
            false);
    Map<String, Object> custom = DirectoryUserFields.customAttributes(raw, env);
    assertThat(
        new ArrayList<>(custom.keySet()),
        contains("department_name", "manager_id", "cost_center_name", "work_phone", "title"));
    assertThat(custom, hasEntry("department_name", "R&D"));
    assertThat(custom, hasEntry("manager_id", "mgr-1"));
    assertThat(custom.get("cost_center_name"), nullValue()); // mapped, not sent: null
    assertThat(custom, hasEntry("work_phone", "+1 555 0100"));
    assertThat(custom, hasEntry("title", "Engineer"));

    // a directory's overrides: replace one path, remove one name, add one
    List<Mapping> dir =
        DirectoryUserFields.parse(
            "[{\"name\":\"title\",\"path\":\"displayName\"},{\"name\":\"manager_id\",\"path\":null},"
                + "{\"name\":\"employee_number\"},{\"name\":\"unknown\",\"path\":null}]",
            true);
    Map<String, Object> merged =
        DirectoryUserFields.customAttributes(raw, DirectoryUserFields.merge(env, dir));
    assertThat(
        new ArrayList<>(merged.keySet()),
        contains("department_name", "cost_center_name", "work_phone", "title", "employee_number"));
    assertThat(merged, hasEntry("title", "Ada Lovelace"));
    assertThat(merged, hasEntry("employee_number", "42"));
  }

  @Test
  void customAttributePathsAsTheIdPsSendThem() throws Exception {
    Map<String, Object> created =
        ScimPatch.replacement(request("entra-to-workos.json", "same, after remapping"));
    Map<String, Object> raw =
        ScimPatch.apply(created, request("entra-to-workos.json", "set jobTitle"));
    for (String path :
        List.of(
            ENTERPRISE + ":department",
            ENTERPRISE + ".department",
            ENTERPRISE.toLowerCase() + ":Department")) {
      assertThat(path, ScimPatch.read(raw, path), is("Engineering"));
    }
    assertThat(ScimPatch.read(raw, "title"), is("SCIM Capture QA"));
    assertThat(ScimPatch.read(raw, ScimPatch.CORE_USER + ":name.givenName"), is("Alice"));
    assertThat(ScimPatch.read(raw, "emails.value"), nullValue());
    Map<String, Object> okta = ScimPatch.replacement(request("okta-to-workos.json", "assign user"));
    assertThat(ScimPatch.read(okta, "emails.value"), is("kc-wizard-test@acme.test"));
    assertThat(ScimPatch.read(okta, "emails[type eq \"home\"].value"), nullValue());
  }

  @Test
  void badMappingsAreRefused() {
    for (String bad :
        List.of(
            "{}",
            "not json",
            "[{\"path\":\"title\"}]",
            "[{\"name\":\"\"}]",
            "[{\"name\":\"favourite_colour\"}]",
            "[{\"name\":\"a\",\"path\":\"title\"},{\"name\":\"a\",\"path\":\"title\"}]",
            "[{\"name\":\"a\",\"path\":\"emails[type eq]\"}]",
            "[{\"name\":\"a\",\"path\":7}]")) {
      assertThrows(
          IllegalArgumentException.class, () -> DirectoryUserFields.parse(bad, false), bad);
    }
    // an environment cannot remove: a null path on a predefined name is its default
    assertThat(
        DirectoryUserFields.parse("[{\"name\":\"job_title\",\"path\":null}]", false),
        contains(new Mapping("job_title", "title")));
    assertThat(DirectoryUserFields.parse(null, false), empty());
    assertThat(DirectoryUserFields.parse(" ", true), empty());
  }
}
