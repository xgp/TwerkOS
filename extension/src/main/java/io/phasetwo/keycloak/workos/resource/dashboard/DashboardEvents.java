package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Events;
import io.phasetwo.keycloak.workos.core.Keyset;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * The Events page (dashboard spec §12.1, implementation spec 9.1): the environment's event log with
 * filters (event names, date range, organization, user, search), the detail pane, and export as CSV
 * or JSON lines. The Events area of §2.2: view-events.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardEvents {
  /** At most this many events in one export. */
  static final int EXPORT_MAX = 10_000;

  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardEvents(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  private Keyset.Source<Map<String, Object>> source(
      List<String> events, String from, String to, String orgId, String userId, String q) {
    String org = null;
    if (orgId != null && !orgId.isBlank()) {
      var o = new Directory(call.ctx).orgByPublicId(orgId.trim());
      // an unknown organization matches nothing, rather than everything
      org = o == null ? "-" : o.getId();
    }
    List<String> names = new ArrayList<>();
    if (events != null)
      for (String e : events) for (String n : e.split(",")) if (!n.isBlank()) names.add(n.trim());
    return new Events(call.ctx)
        .search(
            names,
            time("range_start", from),
            time("range_end", to),
            org,
            userId == null || userId.isBlank() ? null : userId.trim(),
            q);
  }

  private static Long time(String field, String iso) {
    if (iso == null || iso.isBlank()) return null;
    try {
      return Instant.parse(iso.trim()).toEpochMilli();
    } catch (Exception e) {
      throw WorkOSException.validation(field, field + " must be an ISO 8601 date and time");
    }
  }

  @GET
  public Response list(
      @QueryParam("events") List<String> events,
      @QueryParam("range_start") String from,
      @QueryParam("range_end") String to,
      @QueryParam("organization_id") String orgId,
      @QueryParam("user_id") String userId,
      @QueryParam("q") String q,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after) {
    perms.requireViewEvents();
    return call.read(
        () ->
            call.page(
                source(events, from, to, orgId, userId, q),
                java.util.function.Function.identity(),
                limit,
                before,
                after,
                "desc"));
  }

  /** The event names the server produces, for the Event type filter. */
  @GET
  @Path("types")
  public Response types() {
    perms.requireViewEvents();
    return call.read(
        () -> Json.obj().with("object", "list").with("data", new TreeSet<>(Events.TYPES)));
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    perms.requireViewEvents();
    return call.read(
        () -> {
          Map<String, Object> e = new Events(call.ctx).find(id);
          if (e == null) throw WorkOSException.notFound("Event", id);
          return e;
        });
  }

  /**
   * The filtered events, newest first, as a download: {@code format=csv} (id, event, created_at,
   * organization_id, user_id, data) or {@code jsonl} (one event object per line). At most 10,000.
   */
  @GET
  @Path("export")
  @Produces({"text/csv", "application/x-ndjson", MediaType.APPLICATION_JSON})
  public Response export(
      @QueryParam("format") String format,
      @QueryParam("events") List<String> events,
      @QueryParam("range_start") String from,
      @QueryParam("range_end") String to,
      @QueryParam("organization_id") String orgId,
      @QueryParam("user_id") String userId,
      @QueryParam("q") String q) {
    perms.requireViewEvents();
    String f = format == null ? "csv" : format;
    if (!"csv".equals(f) && !"jsonl".equals(f))
      return DashboardError.badRequest("invalid_format", "format must be csv or jsonl")
          .getResponse();
    return call.read(
        () -> {
          var rows = source(events, from, to, orgId, userId, q).fetch(null, false, EXPORT_MAX);
          StringBuilder out = new StringBuilder();
          if ("csv".equals(f)) out.append("id,event,created_at,organization_id,user_id,data\n");
          for (var r : rows) {
            Map<String, Object> j = r.item();
            if ("jsonl".equals(f)) out.append(Json.write(j)).append('\n');
            else
              out.append(csv(j.get("id")))
                  .append(',')
                  .append(csv(j.get("event")))
                  .append(',')
                  .append(csv(j.get("created_at")))
                  .append(',')
                  .append(csv(j.get("organization_id")))
                  .append(',')
                  .append(csv(j.get("user_id")))
                  .append(',')
                  .append(csv(Json.write(j.get("data"))))
                  .append('\n');
          }
          String name = "events-" + call.realm.getName() + "." + f;
          return Response.ok(out.toString())
              .type("csv".equals(f) ? "text/csv; charset=utf-8" : "application/x-ndjson")
              .header("Content-Disposition", "attachment; filename=\"" + name + "\"")
              .header("Cache-Control", "no-store")
              .build();
        });
  }

  /** A CSV field: quoted, quotes doubled; a leading formula character is neutralised. */
  static String csv(Object o) {
    if (o == null) return "";
    String s = String.valueOf(o);
    if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) s = "'" + s;
    return "\"" + s.replace("\"", "\"\"") + "\"";
  }
}
