package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Authentication → Analytics (admin UI P2, dashboard spec §6.1): active users per day or week, new
 * and returning, and the active organizations, over the last 7 or 30 days. Counted from the
 * environment's application sessions ({@code WOS_SESSION}: one row per sign-in to an application,
 * hosted or headless), in UTC. A user is new in a period when their account was created in it.
 */
public final class Analytics {
  /** Sign-ins read at most, newest first; a busier environment is sampled to the newest. */
  static final int MAX_ROWS = 100_000;

  private final Ctx ctx;

  public Analytics(Ctx ctx) {
    this.ctx = ctx;
  }

  public Map<String, Object> report(int days, String granularity, String orgSearch) {
    if (days != 7 && days != 30 && days != 90)
      throw WorkOSException.validation("range", "range must be 7, 30 or 90 days");
    boolean weekly = "weekly".equals(granularity);
    if (!weekly && granularity != null && !"daily".equals(granularity))
      throw WorkOSException.validation("granularity", "granularity must be daily or weekly");
    LocalDate today = LocalDate.now(ZoneOffset.UTC);
    LocalDate first = today.minusDays(days - 1L);
    long from = first.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    List<Object[]> rows =
        ctx.em
            .createQuery(
                "select s.userId, s.organizationId, s.createdAt from WosSessionEntity s"
                    + " where s.realmId = :r and s.createdAt >= :from order by s.createdAt desc",
                Object[].class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("from", from)
            .setMaxResults(MAX_ROWS)
            .getResultList();
    Set<String> users = new HashSet<>();
    for (Object[] r : rows) if (r[0] != null) users.add((String) r[0]);
    Map<String, Long> created = new HashMap<>();
    if (!users.isEmpty()) {
      List<String> ids = new ArrayList<>(users);
      for (int i = 0; i < ids.size(); i += 1000)
        for (Object[] u :
            ctx.em
                .createQuery(
                    "select u.id, u.createdTimestamp from UserEntity u where u.realmId = :r and u.id in :ids",
                    Object[].class)
                .setParameter("r", ctx.realm.getId())
                .setParameter("ids", ids.subList(i, Math.min(ids.size(), i + 1000)))
                .getResultList()) created.put((String) u[0], (Long) u[1]);
    }
    // buckets
    Map<LocalDate, Set<String>> active = new LinkedHashMap<>();
    for (LocalDate d = first; !d.isAfter(today); d = d.plusDays(weekly ? 7 : 1))
      active.put(d, new HashSet<>());
    List<LocalDate> starts = new ArrayList<>(active.keySet());
    Map<String, Set<String>> orgUsers = new HashMap<>();
    Map<String, Long> orgLast = new HashMap<>();
    Map<String, Integer> orgSignIns = new HashMap<>();
    for (Object[] r : rows) {
      String user = (String) r[0];
      if (user == null) continue;
      LocalDate day = Instant.ofEpochMilli((Long) r[2]).atZone(ZoneOffset.UTC).toLocalDate();
      LocalDate bucket = bucketOf(starts, day);
      if (bucket != null) active.get(bucket).add(user);
      if (r[1] != null) {
        String org = (String) r[1];
        orgUsers.computeIfAbsent(org, k -> new HashSet<>()).add(user);
        orgSignIns.merge(org, 1, Integer::sum);
        orgLast.merge(org, (Long) r[2], Math::max);
      }
    }
    List<Map<String, Object>> series = new ArrayList<>();
    Set<String> allNew = new HashSet<>();
    for (int i = 0; i < starts.size(); i++) {
      LocalDate s = starts.get(i);
      long lo = s.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
      long hi =
          (i + 1 < starts.size() ? starts.get(i + 1) : today.plusDays(1))
              .atStartOfDay(ZoneOffset.UTC)
              .toInstant()
              .toEpochMilli();
      int fresh = 0;
      for (String u : active.get(s)) {
        Long c = created.get(u);
        if (c != null && c >= lo && c < hi) {
          fresh++;
          allNew.add(u);
        }
      }
      series.add(
          Json.obj()
              .with("start", s.toString())
              .with("active", active.get(s).size())
              .with("new", fresh)
              .with("returning", active.get(s).size() - fresh));
    }
    Directory dir = new Directory(ctx);
    List<Map<String, Object>> orgs = new ArrayList<>();
    for (var e : orgUsers.entrySet()) {
      OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, e.getKey());
      if (o == null) continue;
      String name = dir.orgName(o);
      if (orgSearch != null
          && !orgSearch.isBlank()
          && !name.toLowerCase().contains(orgSearch.trim().toLowerCase())) continue;
      orgs.add(
          Json.obj()
              .with("id", dir.orgId(o))
              .with("name", name)
              .with("active_users", e.getValue().size())
              .with("sign_ins", orgSignIns.get(e.getKey()))
              .with("last_sign_in_at", Json.iso(orgLast.get(e.getKey()))));
    }
    orgs.sort((a, b) -> Integer.compare((int) b.get("active_users"), (int) a.get("active_users")));
    return Json.obj()
        .with("object", "analytics")
        .with("range_days", days)
        .with("granularity", weekly ? "weekly" : "daily")
        .with(
            "totals",
            Json.obj()
                .with("active", users.size())
                .with("new", allNew.size())
                .with("returning", users.size() - allNew.size())
                .with("sign_ins", rows.size()))
        .with("series", series)
        .with("organizations", orgs.size() > 100 ? orgs.subList(0, 100) : orgs)
        .with("sampled", rows.size() >= MAX_ROWS);
  }

  private static LocalDate bucketOf(List<LocalDate> starts, LocalDate day) {
    LocalDate found = null;
    for (LocalDate s : starts) if (!s.isAfter(day)) found = s;
    return found == null || ChronoUnit.DAYS.between(found, day) < 0 ? null : found;
  }
}
