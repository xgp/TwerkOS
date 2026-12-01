package io.phasetwo.keycloak.workos.resource.dashboard;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * A dashboard list in WorkOS style (implementation spec §2.1): {@code {"data": [...],
 * "list_metadata": {"before", "after"}}}, cursor-paginated with {@code limit} (default 25, max 100).
 *
 * @param <T> the item representation
 */
public record DashboardList<T>(
    @JsonProperty("object") String object,
    @JsonProperty("data") List<T> data,
    @JsonProperty("list_metadata") Metadata listMetadata) {

  public static final int DEFAULT_LIMIT = 25;
  public static final int MAX_LIMIT = 100;

  /** Cursors of the neighbouring pages; null at either end. */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Metadata(
      @JsonProperty("before") String before, @JsonProperty("after") String after) {}

  public static <T> DashboardList<T> of(List<T> data, String before, String after) {
    return new DashboardList<>("list", data, new Metadata(before, after));
  }

  /** The page size to use: the default when absent, at most {@link #MAX_LIMIT}, at least 1. */
  public static int limit(Integer requested) {
    if (requested == null) return DEFAULT_LIMIT;
    return Math.max(1, Math.min(MAX_LIMIT, requested));
  }
}
