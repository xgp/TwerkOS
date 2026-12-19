package io.phasetwo.keycloak.workos.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cursor semantics of list pages, as WorkOS pages them. */
class KeysetTest {
  private static Keyset.Source<Map<String, Object>> five() {
    List<Keyset.Row<Map<String, Object>>> rows = new ArrayList<>();
    for (int i = 1; i <= 5; i++)
      rows.add(new Keyset.Row<>(Json.obj().with("id", "O" + i), new Keyset.Key(i, "O" + i)));
    return Keyset.of(rows);
  }

  @SuppressWarnings("unchecked")
  private static String page(String limit, String before, String after, String order) {
    Map<String, Object> p = Keyset.page(five(), m -> m, limit, before, after, order);
    Map<String, Object> meta = (Map<String, Object>) p.get("list_metadata");
    return ((List<Map<String, Object>>) p.get("data"))
            .stream().map(m -> (String) m.get("id")).toList()
        + " before="
        + meta.get("before")
        + " after="
        + meta.get("after");
  }

  /**
   * WorkOS's directory list (D-101): every case is one WorkOS answered in a live probe, {@code
   * .dev/captures/dsync/workos-directories.json}, with its directories 1 (oldest), 3 and 5.
   */
  @SuppressWarnings("unchecked")
  private static String absolute(String limit, String before, String after, String order) {
    List<Keyset.Row<Map<String, Object>>> rows = new ArrayList<>();
    long t = 1_797_000_000_000L; // December 2026
    for (int i : new int[] {5, 1, 3})
      rows.add(new Keyset.Row<>(Json.obj().with("id", "D" + i), new Keyset.Key(t + i, "D" + i)));
    Map<String, Object> p = Keyset.absolutePage(rows, m -> m, limit, before, after, order);
    Map<String, Object> meta = (Map<String, Object>) p.get("list_metadata");
    return ((List<Map<String, Object>>) p.get("data"))
            .stream().map(m -> (String) m.get("id")).toList()
        + " before="
        + meta.get("before")
        + " after="
        + meta.get("after");
  }

  @Test
  void directoryCursorsAreAbsolute() {
    assertEquals("[D5, D3, D1] before=null after=null", absolute(null, null, null, null));
    assertEquals("[D5, D3, D1] before=null after=null", absolute(null, null, null, "normal"));
    assertEquals("[D1, D3, D5] before=null after=null", absolute("100", null, null, "asc"));
    assertEquals("[D5] before=D5 after=null", absolute("1", null, null, null));
    assertEquals("[D1] before=null after=D1", absolute("1", null, null, "asc"));
    assertEquals("[D5, D3] before=D3 after=null", absolute("2", null, null, null));
    // after: newer than the cursor, before: older, in either order
    assertEquals("[D5] before=D5 after=null", absolute("10", null, "D3", null));
    assertEquals("[D1] before=null after=D1", absolute("10", "D3", null, null));
    assertEquals("[D5] before=D5 after=null", absolute("10", null, "D3", "asc"));
    assertEquals("[D1] before=null after=D1", absolute("10", "D3", null, "asc"));
    assertEquals("[D5, D3] before=D3 after=null", absolute("10", null, "D1", null));
    assertEquals("[D3, D1] before=null after=D3", absolute("10", "D5", null, null));
    // an unknown cursor is read as its ULID's time; one that is not a ULID is an empty page
    String unknown = "directory_01AAAAAAAAAAAAAAAAAAAAAAAA";
    assertEquals("[D5, D3, D1] before=null after=null", absolute(null, null, unknown, null));
    assertEquals("[] before=null after=null", absolute(null, unknown, null, null));
    assertEquals("[] before=null after=null", absolute(null, null, "x", null));
    // limits above 100 are read as 100
    assertEquals("[D5, D3, D1] before=null after=null", absolute("101", null, null, null));
    assertEquals("[D5, D3, D1] before=null after=null", absolute("1000", null, null, null));
  }

  @Test
  void directoryListValidation() {
    for (String bad : new String[] {"0", "-1", "abc"}) {
      WorkOSException e =
          assertThrows(WorkOSException.class, () -> absolute(bad, null, null, null));
      assertEquals(422, e.status());
      assertEquals(
          "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"limit\",\"code\":\"limit must not be less than 1\"}]}",
          Json.write(e.body()));
    }
    WorkOSException both =
        assertThrows(WorkOSException.class, () -> absolute(null, "x", "y", null));
    assertEquals(
        "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"before\",\"code\":\"Please provide either \\\"after\\\" or \\\"before\\\" parameters.\"},{\"field\":\"after\",\"code\":\"Please provide either \\\"after\\\" or \\\"before\\\" parameters.\"}]}",
        Json.write(both.body()));
    assertEquals(
        422,
        assertThrows(WorkOSException.class, () -> absolute(null, null, null, "sideways")).status());
  }

  /**
   * WorkOS's directory user and group lists (D-102): every case is one WorkOS answered in a live
   * probe, {@code .dev/captures/dsync/workos-directory-users.json}, with its users 1 (oldest), 2
   * and 3. Absolute cursors as on the directory list, but the cursor's side always counts as having
   * rows, and the limit is strict.
   */
  @SuppressWarnings("unchecked")
  private static String member(String limit, String before, String after, String order) {
    List<Keyset.Row<Map<String, Object>>> rows = new ArrayList<>();
    long t = 1_797_000_000_000L;
    for (int i : new int[] {2, 3, 1})
      rows.add(new Keyset.Row<>(Json.obj().with("id", "U" + i), new Keyset.Key(t + i, "U" + i)));
    Map<String, Object> p =
        Keyset.absolutePage(Keyset.of(rows), m -> m, limit, before, after, order);
    Map<String, Object> meta = (Map<String, Object>) p.get("list_metadata");
    return ((List<Map<String, Object>>) p.get("data"))
            .stream().map(m -> (String) m.get("id")).toList()
        + " before="
        + meta.get("before")
        + " after="
        + meta.get("after");
  }

  @Test
  void directoryUserCursorsAreAbsolute() {
    assertEquals("[U3, U2, U1] before=null after=null", member(null, null, null, null));
    assertEquals("[U3] before=U3 after=null", member("1", null, null, null));
    assertEquals("[U1] before=null after=U1", member("1", null, null, "asc"));
    for (String order : new String[] {null, "asc", "normal"}) {
      assertEquals("[U3] before=U3 after=null", member("10", null, "U2", order));
      assertEquals("[U1] before=null after=U1", member("10", "U2", null, order));
    }
    // a cursor that names no row: its ULID's time, and its side still counts
    String unknown = "directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA";
    assertEquals("[U3, U2, U1] before=U1 after=null", member(null, null, unknown, null));
    assertEquals("[] before=null after=null", member(null, null, "x", null));
    // past the newest (the group list's case)
    assertEquals("[] before=null after=null", member("10", null, "U3", null));
    assertEquals("[U2, U3] before=U2 after=null", member("10", null, "U1", "asc"));
  }

  @Test
  void directoryUserListValidation() {
    assertEquals(
        "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"limit\",\"code\":\"limit must not be greater than 100\"}]}",
        Json.write(
            assertThrows(WorkOSException.class, () -> member("101", null, null, null)).body()));
    assertEquals(
        "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"limit\",\"code\":\"limit must not be less than 1\"}]}",
        Json.write(
            assertThrows(WorkOSException.class, () -> member("0", null, null, null)).body()));
    assertEquals(
        "{\"message\":\"Validation failed\",\"errors\":[{\"field\":\"before\",\"code\":\"Provide either \\\"before\\\" or \\\"after\\\" parameters.\"},{\"field\":\"after\",\"code\":\"Provide either \\\"after\\\" or \\\"before\\\" parameters.\"}]}",
        Json.write(assertThrows(WorkOSException.class, () -> member(null, "x", "y", null)).body()));
  }

  @Test
  void firstPageDefaultsToNewestFirst() {
    assertEquals("[O5, O4] before=null after=O4", page("2", null, null, null));
    assertEquals("[O5, O4] before=null after=O4", page("2", null, null, "desc"));
    assertEquals("[O1, O2] before=null after=O2", page("2", null, null, "asc"));
    assertEquals("[O5, O4, O3, O2, O1] before=null after=null", page("100", null, null, null));
  }

  @Test
  void afterAndBeforeFollowTheListOrder() {
    assertEquals("[O2, O1] before=O2 after=null", page("2", null, "O3", "desc"));
    assertEquals("[O5, O4] before=null after=O4", page("2", "O3", null, "desc"));
    assertEquals("[O4, O5] before=O4 after=null", page("2", null, "O3", "asc"));
    assertEquals("[O1, O2] before=null after=O2", page("2", "O3", null, "asc"));
    assertEquals("[O3] before=O3 after=O3", page("1", "O4", null, "asc"));
  }

  @Test
  void pastTheEndAndUnknownCursorsAreEmpty() {
    assertEquals("[] before=null after=null", page("2", "O5", null, "desc"));
    assertEquals("[] before=null after=null", page("2", null, "O5", "asc"));
    assertEquals("[] before=null after=null", page("2", null, "nope", null));
  }

  @Test
  void badParametersAreValidationErrors() {
    for (String[] bad :
        new String[][] {
          {"0", null, null, null},
          {"101", null, null, null},
          {"abc", null, null, null},
          {"1", null, null, "sideways"},
          {"1", "O1", "O2", null}
        }) {
      WorkOSException e =
          assertThrows(WorkOSException.class, () -> page(bad[0], bad[1], bad[2], bad[3]));
      assertEquals(422, e.status());
      assertEquals("Validation failed", e.body().get("message"));
    }
  }
}
