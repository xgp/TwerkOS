package io.phasetwo.keycloak.workos.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cursor semantics of list pages, as captured from real WorkOS (captures/workos-real/next-scope/followup.json). */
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
