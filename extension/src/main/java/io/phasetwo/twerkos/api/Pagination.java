package io.phasetwo.twerkos.api;

import io.phasetwo.twerkos.util.Json;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * WorkOS list envelope with ID cursors. Lists are materialised then sliced (PoC: fine for the
 * hand-configured data sets in scope; recorded as a limit).
 */
final class Pagination {
  private Pagination() {}

  static Map<String, Object> page(List<Map<String, Object>> all, String limitStr, String before, String after, String order) {
    int limit = 10;
    if (limitStr != null) {
      try { limit = Math.max(1, Math.min(100, Integer.parseInt(limitStr))); } catch (NumberFormatException ignored) {}
    }
    List<Map<String, Object>> sorted = new ArrayList<>(all);
    Comparator<Map<String, Object>> byCreated = Comparator.comparing((Map<String, Object> m) -> Objects.toString(m.get("created_at"), ""))
        .thenComparing(m -> Objects.toString(m.get("id"), ""));
    sorted.sort("asc".equalsIgnoreCase(order) ? byCreated : byCreated.reversed());
    int start = 0, end;
    if (after != null) {
      int i = indexOf(sorted, after);
      start = i < 0 ? sorted.size() : i + 1;
      end = Math.min(sorted.size(), start + limit);
    } else if (before != null) {
      int i = indexOf(sorted, before);
      end = i < 0 ? 0 : i;
      start = Math.max(0, end - limit);
    } else {
      end = Math.min(sorted.size(), limit);
    }
    List<Map<String, Object>> data = sorted.subList(start, end);
    String a = end < sorted.size() && !data.isEmpty() ? (String) data.get(data.size() - 1).get("id") : null;
    String b = start > 0 && !data.isEmpty() ? (String) data.get(0).get("id") : null;
    return Json.obj().with("object", "list").with("data", data).with("list_metadata", Json.obj().with("before", b).with("after", a));
  }

  private static int indexOf(List<Map<String, Object>> l, String id) {
    for (int i = 0; i < l.size(); i++) if (id.equals(l.get(i).get("id"))) return i;
    return -1;
  }
}
