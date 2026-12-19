package io.phasetwo.keycloak.workos.core;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code previous_attributes} of {@code dsync.user.updated} (plan §5.7, D-96): the earlier value of
 * each root field that changed, {@code null} for one the earlier snapshot lacked, and the changed
 * custom attributes under {@code custom_attributes}; {@code updated_at} and {@code raw_attributes}
 * never count.
 */
class PreviousAttributesTest {
  private static Map<String, Object> user(String lastName, Map<String, Object> custom) {
    Map<String, Object> u = new LinkedHashMap<>();
    u.put("object", "directory_user");
    u.put("id", "directory_user_1");
    u.put("email", "ada@example.com");
    u.put("first_name", "Ada");
    u.put("last_name", lastName);
    u.put("name", null);
    u.put("state", "active");
    u.put("raw_attributes", Map.of());
    u.put("custom_attributes", custom);
    u.put("updated_at", "2026-12-18T00:00:00.000Z");
    u.put("roles", List.of(Map.of("slug", "member")));
    return u;
  }

  @Test
  void nothingChangedIsEmpty() {
    Map<String, Object> before = user("Lovelace", Map.of());
    Map<String, Object> after = user("Lovelace", Map.of());
    after.put("updated_at", "2026-12-18T01:00:00.000Z");
    assertThat(Dsync.previousAttributes(before, after), is(Map.of()));
  }

  @Test
  void aChangedRootFieldGivesItsEarlierValue() {
    Map<String, Object> after = user("Byron", Map.of());
    after.put("state", "inactive");
    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("last_name", "Lovelace");
    expected.put("state", "active");
    assertThat(Dsync.previousAttributes(user("Lovelace", Map.of()), after), is(expected));
  }

  @Test
  void aFieldTheEarlierSnapshotLackedIsNull() {
    Map<String, Object> before = user("Lovelace", Map.of());
    before.remove("name");
    Map<String, Object> after = user("Lovelace", Map.of());
    after.put("name", "Ada Lovelace");
    Map<String, Object> expected = new HashMap<>();
    expected.put("name", null);
    assertThat(Dsync.previousAttributes(before, after), is(expected));
  }

  @Test
  void customAttributesAreComparedOneByOne() {
    Map<String, Object> was = new LinkedHashMap<>();
    was.put("department_name", "R&D");
    was.put("employee_number", "7");
    Map<String, Object> now = new LinkedHashMap<>();
    now.put("department_name", "Sales");
    now.put("employee_number", "7");
    now.put("cost_center_name", "CC1");
    Map<String, Object> diff = new HashMap<>();
    diff.put("department_name", "R&D");
    diff.put("cost_center_name", null);
    assertThat(
        Dsync.previousAttributes(user("Lovelace", was), user("Lovelace", now)),
        is(Map.of("custom_attributes", diff)));
  }

  @Test
  void aRemovedCustomAttributeGivesItsEarlierValue() {
    assertThat(
        Dsync.previousAttributes(
            user("Lovelace", Map.of("department_name", "R&D")), user("Lovelace", Map.of())),
        is(Map.of("custom_attributes", Map.of("department_name", "R&D"))));
  }
}
