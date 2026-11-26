package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Events;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosEventEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** GET /events: the environment's event log, oldest first, with an `after` cursor (NS-13). */
public class EventsResource {
  private final Api api;

  EventsResource(Api api) {
    this.api = api;
  }

  private static WorkOSException invalid(String message) {
    return new WorkOSException(
        400, Json.obj().with("message", message).with("code", "invalid_events_request"));
  }

  private Long date(String field, String v) {
    if (v == null) return null;
    long t;
    try {
      t = Instant.parse(v).toEpochMilli();
    } catch (Exception e) {
      throw Api.validation(field, field + " must be an ISO 8601 date string");
    }
    if ("range_start".equals(field) && t > api.ctx.now())
      throw new WorkOSException(
          400,
          Json.obj()
              .with("message", "Invalid range. Date ranges cannot be in the future.")
              .with("code", "invalid_date_range_exception"));
    return t;
  }

  @GET
  @Path("")
  public Response list(
      @QueryParam("events") List<String> events,
      @QueryParam("organization_id") String orgId,
      @QueryParam("range_start") String rangeStart,
      @QueryParam("range_end") String rangeEnd,
      @QueryParam("limit") String limitStr,
      @QueryParam("after") String after) {
    return api.read(
        () -> {
          List<String> names = new ArrayList<>();
          if (events != null)
            for (String e : events)
              for (String x : e.split(",")) if (!x.isBlank()) names.add(x.trim());
          names.addAll(api.uri.getQueryParameters().getOrDefault("events[]", List.of()));
          if (names.isEmpty())
            throw invalid(
                "One or more event names (e.g. dsync.user.created) must be provided using the events parameter.");
          for (String n : names)
            if (!Events.known(n))
              throw invalid(
                  "Invalid name parameter, received: '"
                      + n
                      + "'. You must pass in valid event names");
          if (rangeStart != null && after != null)
            throw invalid("Only one of range_start and after may be provided.");
          Long from = date("range_start", rangeStart), to = date("range_end", rangeEnd);
          int limit = limitStr == null ? 50 : Keyset.limit(limitStr);

          Map<String, Object> p = new HashMap<>();
          p.put("r", api.ctx.realm.getId());
          p.put("names", names);
          String where = "e.realmId = :r and e.event in :names";
          if (orgId != null) {
            OrganizationModel o = new Directory(api.ctx).orgByPublicId(orgId);
            where += " and e.orgId = :o";
            p.put("o", o == null ? "-no-such-organization-" : o.getId());
          }
          if (from != null) {
            where += " and e.createdAt >= :from";
            p.put("from", from);
          }
          if (to != null) {
            where += " and e.createdAt <= :to";
            p.put("to", to);
          }
          Long bt = null;
          String bid = null;
          if (after != null) {
            WosEventEntity c = api.ctx.em.find(WosEventEntity.class, after);
            if (c == null || !api.ctx.realm.getId().equals(c.realmId))
              return envelope(List.of(), null);
            bt = c.createdAt;
            bid = c.id;
          }
          List<Object[]> rows =
              Keyset.query(
                  api.ctx.em,
                  "select e from WosEventEntity e",
                  where,
                  "e.createdAt",
                  "e.id",
                  p,
                  bt,
                  bid,
                  true,
                  limit + 1);
          boolean more = rows.size() > limit;
          List<Map<String, Object>> data = new ArrayList<>();
          for (Object[] r : more ? rows.subList(0, limit) : rows)
            data.add(Events.eventJson((WosEventEntity) r[0]));
          return envelope(data, more ? (String) data.get(data.size() - 1).get("id") : null);
        });
  }

  private static Map<String, Object> envelope(List<Map<String, Object>> data, String after) {
    return Json.obj()
        .with("object", "list")
        .with("data", data)
        .with("list_metadata", Json.obj().with("after", after));
  }

  @GET
  @Path("{any:.+}")
  public Response g(@PathParam("any") String p) {
    return api.unsupported("GET", "/events/" + p);
  }

  @POST
  @Path("{any:.*}")
  public Response po(@PathParam("any") String p) {
    return api.unsupported("POST", "/events/" + p);
  }
}
