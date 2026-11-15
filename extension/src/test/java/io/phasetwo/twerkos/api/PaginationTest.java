package io.phasetwo.twerkos.api;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PaginationTest {
  private static List<Map<String, Object>> items(int n) {
    List<Map<String, Object>> l = new ArrayList<>();
    for (int i = 0; i < n; i++) l.add(Map.of("id", "x_" + i, "created_at", String.format("2026-01-%02dT00:00:00Z", i + 1)));
    return l;
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> data(Map<String, Object> page) { return (List<Map<String, Object>>) page.get("data"); }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> meta(Map<String, Object> page) { return (Map<String, Object>) page.get("list_metadata"); }

  @Test
  void walksAllPagesWithAfterCursors() {
    List<String> seen = new ArrayList<>();
    String after = null;
    do {
      Map<String, Object> p = Pagination.page(items(25), "10", null, after, "desc");
      data(p).forEach(m -> seen.add((String) m.get("id")));
      after = (String) meta(p).get("after");
    } while (after != null);
    assertEquals(25, seen.size());
    assertEquals("x_24", seen.get(0));
    assertEquals(25, seen.stream().distinct().count());
  }

  @Test
  void lastPageHasNoAfter() {
    Map<String, Object> p = Pagination.page(items(3), null, null, null, "asc");
    assertEquals(3, data(p).size());
    assertNull(meta(p).get("after"));
    assertNull(meta(p).get("before"));
    assertEquals("list", p.get("object"));
  }
}
