package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Database-backed list pages with WorkOS cursors (NS-08). The sort key is creation time plus an ID;
 * every page is one bounded query starting at the cursor's key, so pages stay stable while rows are
 * added or removed, and no list is read whole.
 *
 * <p>The WorkOS cursor semantics:
 * {@code after} and {@code before} are relative to the list's order (default {@code desc});
 * {@code list_metadata.after} is the last ID when rows follow, {@code before} the first ID when rows
 * precede; an unknown cursor is an empty page; both cursors together are refused.
 */
public final class Keyset {
  private Keyset() {}

  public record Key(long t, String id) {}

  public record Row<T>(T item, Key key) {}

  public interface Source<T> {
    /** The sort key of the row with this public ID, or null if there is none in this environment. */
    Key cursor(String publicId);

    /** Up to n rows strictly beyond {@code bound} (null: from the start), by ascending or descending key. */
    List<Row<T>> fetch(Key bound, boolean ascending, int n);
  }

  /** A source over rows already in memory (identity providers, a user's factors): same cursor semantics, no database. */
  public static <T> Source<T> of(List<Row<T>> rows) {
    List<Row<T>> sorted = new ArrayList<>(rows);
    sorted.sort(
        java.util.Comparator.<Row<T>>comparingLong(r -> r.key().t())
            .thenComparing(r -> r.key().id()));
    return new Source<>() {
      @Override
      public Key cursor(String publicId) {
        return sorted.stream()
            .filter(r -> r.key().id().equals(publicId))
            .map(Row::key)
            .findFirst()
            .orElse(null);
      }

      @Override
      public List<Row<T>> fetch(Key bound, boolean asc, int n) {
        List<Row<T>> l = new ArrayList<>(sorted);
        if (!asc) Collections.reverse(l);
        List<Row<T>> out = new ArrayList<>();
        for (Row<T> r : l) {
          if (bound != null) {
            int c = Long.compare(r.key().t(), bound.t());
            if (c == 0) c = r.key().id().compareTo(bound.id());
            if (asc ? c <= 0 : c >= 0) continue;
          }
          out.add(r);
          if (out.size() == n) break;
        }
        return out;
      }
    };
  }

  /**
   * Two sources as one list, ordered by the same key. A cursor is looked up in either; a page takes
   * the first {@code n} rows of both pages merged. Keys of the two must not collide.
   */
  public static <T> Source<T> merge(Source<? extends T> a, Source<? extends T> b) {
    return new Source<>() {
      @Override
      public Key cursor(String publicId) {
        Key k = a.cursor(publicId);
        return k != null ? k : b.cursor(publicId);
      }

      @Override
      public List<Row<T>> fetch(Key bound, boolean asc, int n) {
        List<Row<T>> out = new ArrayList<>();
        for (Row<? extends T> r : a.fetch(bound, asc, n)) out.add(new Row<>(r.item(), r.key()));
        for (Row<? extends T> r : b.fetch(bound, asc, n)) out.add(new Row<>(r.item(), r.key()));
        java.util.Comparator<Row<T>> c =
            java.util.Comparator.<Row<T>>comparingLong(r -> r.key().t())
                .thenComparing(r -> r.key().id());
        out.sort(asc ? c : c.reversed());
        return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
      }
    };
  }

  /** The same rows and cursors, each item mapped (e.g. an entity to its JSON, in core). */
  public static <T, R> Source<R> map(Source<T> src, Function<T, R> fn) {
    return new Source<>() {
      @Override
      public Key cursor(String publicId) {
        return src.cursor(publicId);
      }

      @Override
      public List<Row<R>> fetch(Key bound, boolean asc, int n) {
        List<Row<R>> out = new ArrayList<>();
        for (Row<T> r : src.fetch(bound, asc, n)) out.add(new Row<>(fn.apply(r.item()), r.key()));
        return out;
      }
    };
  }

  public static int limit(String s) {
    if (s == null || s.isBlank()) return 10;
    int n;
    try {
      n = Integer.parseInt(s.trim());
    } catch (NumberFormatException e) {
      throw WorkOSException.validation("limit", "limit must not be less than 1");
    }
    if (n < 1) throw WorkOSException.validation("limit", "limit must not be less than 1");
    if (n > 100) throw WorkOSException.validation("limit", "limit must not be greater than 100");
    return n;
  }

  public static boolean ascending(String order) {
    if (order == null || order.isBlank() || "desc".equals(order) || "normal".equals(order))
      return false;
    if ("asc".equals(order)) return true;
    throw WorkOSException.validation(
        "order", "order must be one of the following values: normal, desc, asc");
  }

  public static <T> Map<String, Object> page(
      Source<T> src,
      Function<T, Map<String, Object>> json,
      String limitStr,
      String before,
      String after,
      String order) {
    int limit = limit(limitStr);
    boolean asc = ascending(order);
    if (before != null && after != null) throw bothCursors();
    List<Row<T>> rows;
    boolean moreBefore, moreAfter;
    if (after != null) {
      Key c = src.cursor(after);
      if (c == null) return envelope(List.of(), null, null);
      rows = new ArrayList<>(src.fetch(c, asc, limit + 1));
      moreAfter = rows.size() > limit;
      if (moreAfter) rows = rows.subList(0, limit);
      moreBefore = true; // the cursor row itself precedes this page
    } else if (before != null) {
      Key c = src.cursor(before);
      if (c == null) return envelope(List.of(), null, null);
      rows = new ArrayList<>(src.fetch(c, !asc, limit + 1));
      moreBefore = rows.size() > limit;
      if (moreBefore) rows = new ArrayList<>(rows.subList(0, limit));
      Collections.reverse(rows);
      moreAfter = true; // the cursor row itself follows this page
    } else {
      rows = new ArrayList<>(src.fetch(null, asc, limit + 1));
      moreAfter = rows.size() > limit;
      if (moreAfter) rows = rows.subList(0, limit);
      moreBefore = false;
    }
    List<Map<String, Object>> data = new ArrayList<>();
    for (Row<T> r : rows) data.add(json.apply(r.item()));
    if (data.isEmpty()) return envelope(data, null, null);
    return envelope(
        data,
        moreBefore ? (String) data.get(0).get("id") : null,
        moreAfter ? (String) data.get(data.size() - 1).get("id") : null);
  }

  /**
   * A page with WorkOS's absolute cursors, as its directory list answers (D-101, {@code
   * .dev/captures/dsync/workos-directories.json}), over rows already in memory. {@code after} means
   * newer than the cursor and {@code before} older, whatever the order; the page is the {@code limit}
   * rows nearest the cursor (from the newest or oldest end, by {@code order}, without one), listed in
   * the requested order. {@code list_metadata.before} is the page's oldest id when older rows exist,
   * {@code after} its newest when newer rows exist. A cursor that names no row is read as the time in
   * its ULID; one that is not a ULID gives an empty page. A limit above 100 is read as 100; one below
   * 1, or not a number, is refused.
   */
  public static <T> Map<String, Object> absolutePage(
      List<Row<T>> rows,
      Function<T, Map<String, Object>> json,
      String limitStr,
      String before,
      String after,
      String order) {
    int limit;
    try {
      limit = limitStr == null || limitStr.isBlank() ? 10 : Integer.parseInt(limitStr.trim());
    } catch (NumberFormatException e) {
      limit = 0;
    }
    if (limit < 1) throw WorkOSException.validation("limit", "limit must not be less than 1");
    limit = Math.min(limit, 100);
    boolean asc = ascending(order);
    if (before != null && after != null) {
      String both = "Please provide either \"after\" or \"before\" parameters.";
      throw WorkOSException.validation(
          List.<String[]>of(new String[] {"before", both}, new String[] {"after", both}));
    }
    java.util.Comparator<Row<T>> byKey =
        java.util.Comparator.<Row<T>>comparingLong(r -> r.key().t())
            .thenComparing(r -> r.key().id());
    List<Row<T>> sorted = new ArrayList<>(rows);
    sorted.sort(byKey);
    String cursor = after != null ? after : before;
    List<Row<T>> window;
    if (cursor == null) {
      window = new ArrayList<>(sorted);
      if (!asc) Collections.reverse(window);
    } else {
      Key c =
          sorted.stream()
              .filter(r -> r.key().id().equals(cursor))
              .map(Row::key)
              .findFirst()
              .orElse(null);
      if (c == null) {
        Long t = io.phasetwo.keycloak.workos.util.Ids.ulidTime(cursor);
        if (t == null) return envelope(List.of(), null, null);
        c = new Key(t, cursor);
      }
      Row<T> bound = new Row<>(null, c);
      window = new ArrayList<>();
      for (Row<T> r : sorted) {
        int cmp = byKey.compare(r, bound);
        if (after != null ? cmp > 0 : cmp < 0) window.add(r);
      }
      // nearest the cursor first
      if (before != null) Collections.reverse(window);
    }
    List<Row<T>> page = new ArrayList<>(window.subList(0, Math.min(limit, window.size())));
    if (page.isEmpty()) return envelope(List.of(), null, null);
    page.sort(asc ? byKey : byKey.reversed());
    Row<T> oldest = asc ? page.get(0) : page.get(page.size() - 1);
    Row<T> newest = asc ? page.get(page.size() - 1) : page.get(0);
    boolean older = byKey.compare(sorted.get(0), oldest) < 0;
    boolean newer = byKey.compare(sorted.get(sorted.size() - 1), newest) > 0;
    List<Map<String, Object>> data = new ArrayList<>();
    for (Row<T> r : page) data.add(json.apply(r.item()));
    // a row's key id is its public id
    return envelope(data, older ? oldest.key().id() : null, newer ? newest.key().id() : null);
  }

  /**
   * A page with WorkOS's absolute cursors and its strict validation, as its directory user and group
   * lists answer (D-102, {@code .dev/captures/dsync/workos-directory-users.json}), one bounded query
   * per page. {@code after} means newer than the cursor and {@code before} older, whatever the order;
   * without a cursor the page starts at the newest or oldest end, by {@code order}. The page is
   * listed in the requested order. {@code list_metadata.before} is the page's oldest id when older
   * rows exist, {@code after} its newest when newer rows exist; with a cursor, the cursor's side
   * always counts as having rows, as WorkOS answers. A cursor that names no row is read as the time
   * in its ULID; one that is not a ULID gives an empty page. The limit (1 to 100) and the two
   * cursors together are refused as {@link #page} refuses them.
   */
  public static <T> Map<String, Object> absolutePage(
      Source<T> src,
      Function<T, Map<String, Object>> json,
      String limitStr,
      String before,
      String after,
      String order) {
    int limit = limit(limitStr);
    boolean asc = ascending(order);
    if (before != null && after != null) throw bothCursors();
    String cursor = after != null ? after : before;
    List<Row<T>> rows;
    boolean older, newer;
    if (cursor == null) {
      rows = new ArrayList<>(src.fetch(null, asc, limit + 1));
      boolean more = rows.size() > limit;
      older = !asc && more;
      newer = asc && more;
    } else {
      Key c = src.cursor(cursor);
      if (c == null) {
        Long t = io.phasetwo.keycloak.workos.util.Ids.ulidTime(cursor);
        if (t == null) return envelope(List.of(), null, null);
        c = new Key(t, cursor);
      }
      // nearest the cursor first
      rows = new ArrayList<>(src.fetch(c, after != null, limit + 1));
      boolean more = rows.size() > limit;
      older = after != null || more;
      newer = before != null || more;
    }
    if (rows.size() > limit) rows = new ArrayList<>(rows.subList(0, limit));
    if (rows.isEmpty()) return envelope(List.of(), null, null);
    java.util.Comparator<Row<T>> byKey =
        java.util.Comparator.<Row<T>>comparingLong(r -> r.key().t())
            .thenComparing(r -> r.key().id());
    rows.sort(asc ? byKey : byKey.reversed());
    Row<T> oldest = asc ? rows.get(0) : rows.get(rows.size() - 1);
    Row<T> newest = asc ? rows.get(rows.size() - 1) : rows.get(0);
    List<Map<String, Object>> data = new ArrayList<>();
    for (Row<T> r : rows) data.add(json.apply(r.item()));
    return envelope(data, older ? oldest.key().id() : null, newer ? newest.key().id() : null);
  }

  private static WorkOSException bothCursors() {
    return new WorkOSException(
        422,
        Json.obj()
            .with("message", "Validation failed")
            .with(
                "errors",
                List.of(
                    Json.obj()
                        .with("field", "before")
                        .with("code", "Provide either \"before\" or \"after\" parameters."),
                    Json.obj()
                        .with("field", "after")
                        .with("code", "Provide either \"after\" or \"before\" parameters."))));
  }

  public static Map<String, Object> envelope(
      List<Map<String, Object>> data, String before, String after) {
    return Json.obj()
        .with("object", "list")
        .with("data", data)
        .with("list_metadata", Json.obj().with("before", before).with("after", after));
  }

  /**
   * Runs {@code select ... where <where> and <keyset> order by t, id} with the given named
   * parameters. {@code tExpr} and {@code idExpr} are the JPQL expressions of the sort key.
   */
  public static List<Object[]> query(
      EntityManager em,
      String select,
      String where,
      String tExpr,
      String idExpr,
      Map<String, Object> params,
      Object boundT,
      String boundId,
      boolean asc,
      int n) {
    String op = asc ? ">" : "<", dir = asc ? "asc" : "desc";
    StringBuilder q =
        new StringBuilder(select)
            .append(" where ")
            .append(where == null || where.isBlank() ? "1 = 1" : where);
    if (boundId != null)
      q.append(" and (")
          .append(tExpr)
          .append(' ')
          .append(op)
          .append(" :kt or (")
          .append(tExpr)
          .append(" = :kt and ")
          .append(idExpr)
          .append(' ')
          .append(op)
          .append(" :kid))");
    q.append(" order by ")
        .append(tExpr)
        .append(' ')
        .append(dir)
        .append(", ")
        .append(idExpr)
        .append(' ')
        .append(dir);
    Query query = em.createQuery(q.toString());
    params.forEach(query::setParameter);
    if (boundId != null) {
      query.setParameter("kt", boundT);
      query.setParameter("kid", boundId);
    }
    query.setMaxResults(n);
    List<Object[]> out = new ArrayList<>();
    for (Object o : query.getResultList()) out.add(o instanceof Object[] a ? a : new Object[] {o});
    return out;
  }
}
