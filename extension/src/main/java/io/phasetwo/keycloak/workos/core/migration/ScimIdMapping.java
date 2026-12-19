package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.Background;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.DirectoryGroups;
import io.phasetwo.keycloak.workos.core.DirectoryUsers;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.utils.KeycloakModelUtils;

/**
 * Mapping a migrated directory's SCIM ids (Directory Sync plan §7.3, D-121). The IdP holds WorkOS's
 * {@code scim_user_…}/{@code scim_group_…} ids, which only WorkOS's SCIM endpoint shows, and only to
 * the IdP's bearer token. TwerkOS keeps only that token's hash, so it reads them while it holds the
 * token in clear:
 *
 * <ul>
 *   <li>{@link #start}: when WorkOS has just accepted the token ({@link ScimTokenCheck}, entered or
 *       checked on first use), a job after the commit pages {@code GET {workos_scim_url}/Users} and
 *       {@code /Groups} (1-based {@code startIndex}, {@code count} 100) and maps each record onto its
 *       imported row ({@link DirectoryUsers#mapScim}, {@link DirectoryGroups#mapScim}), one page per
 *       transaction. One job per directory per node; the token lives only in the job's memory and
 *       is dropped with it.
 *   <li>{@link #resolve}: a SCIM request naming an id no row has, while the directory still has
 *       unmapped rows, reads that one resource with the request's own bearer token, when the token
 *       is one WorkOS gave the IdP ({@code workos} or {@code entered}, {@link #TOKEN_ATTR}). So a
 *       restart that cut the job short is caught up request by request.
 * </ul>
 *
 * Reads only: nothing is written to WorkOS. The token is never logged.
 */
@JBossLog
public final class ScimIdMapping {
  public static final int PAGE = 100;
  private static final int MAX_PAGES = 10_000;

  /** Lazy reads per directory per minute; an id over the rate stays unknown for that request. */
  public static final int LOOKUPS_PER_MINUTE = 120;

  /** An id WorkOS does not know is not asked again for this long. */
  public static final long MISSING_MS = 5 * 60_000L;

  private static final int MAX_ENTRIES = 10_000;

  /**
   * Request-scoped session attribute: the request's bearer token when it is the IdP's WorkOS token
   * (learned or entered), for {@link #resolve}. Set by {@code TwerkOSScimServer.verifyPermissions};
   * dies with the request.
   */
  public static final String TOKEN_ATTR = ScimIdMapping.class.getName() + ".token";

  private static final Map<String, Boolean> running = new ConcurrentHashMap<>();
  private static final Map<String, Long> missing = new ConcurrentHashMap<>();
  private static final Map<String, long[]> rates = new ConcurrentHashMap<>();

  private final Ctx ctx;

  public ScimIdMapping(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Whether the organization's directory still has imported users or groups to map. */
  public boolean pending(String orgId) {
    return new DirectoryUsers(ctx).unmappedCount(orgId) > 0
        || new DirectoryGroups(ctx).unmappedCount(orgId) > 0;
  }

  /**
   * Starts the mapping job for the organization's migrated directory after the current transaction
   * commits, when it has rows to map. Nothing happens for a directory made in TwerkOS.
   */
  public void start(String orgId, String token) {
    String url = new Directories(ctx).workosScimUrl(orgId);
    if (url == null || token == null || !pending(orgId)) return;
    String realmId = ctx.realm.getId();
    Background.afterCommit(ctx.session, s -> run(s, realmId, orgId, url, token));
  }

  /** Whether a mapping job is running for the directory on this node (tests, the tracker). */
  public static boolean running(String realmId, String orgId) {
    return running.containsKey(realmId + "\n" + orgId);
  }

  private static void run(
      KeycloakSession s, String realmId, String orgId, String url, String token) {
    String key = realmId + "\n" + orgId;
    if (running.putIfAbsent(key, Boolean.TRUE) != null) return;
    try {
      int users = mapAll(s, realmId, orgId, url, token, true);
      int groups = mapAll(s, realmId, orgId, url, token, false);
      log.infof(
          "Directory of organization %s: %d users and %d groups mapped to WorkOS's SCIM ids",
          orgId, users, groups);
    } finally {
      running.remove(key);
    }
  }

  /** Pages one kind of resource and maps each page in its own transaction; returns the count. */
  private static int mapAll(
      KeycloakSession s, String realmId, String orgId, String url, String token, boolean users) {
    String kind = users ? "Users" : "Groups";
    KeycloakSessionFactory factory = s.getKeycloakSessionFactory();
    int mapped = 0;
    int start = 1;
    for (int i = 0; i < MAX_PAGES; i++) {
      WorkOSClient.ScimAnswer a =
          WorkOSClient.scimGet(
              s, url, token, "/" + kind + "?startIndex=" + start + "&count=" + PAGE);
      if (a.status() != 200) {
        log.warnf(
            "Directory of organization %s: WorkOS answered %s to the SCIM %s read; the rest is"
                + " mapped on the IdP's requests",
            orgId, a.status() == 0 ? "nothing" : String.valueOf(a.status()), kind);
        return mapped;
      }
      List<Map<String, Object>> page = resources(a.body());
      if (page.isEmpty()) break;
      int[] n = {0};
      boolean[] more = {true};
      KeycloakModelUtils.runJobInTransaction(
          factory,
          t -> {
            RealmModel realm = t.realms().getRealm(realmId);
            if (realm == null) {
              more[0] = false;
              return;
            }
            t.getContext().setRealm(realm);
            Ctx c = new Ctx(t, realm);
            for (Map<String, Object> r : page) if (map(c, orgId, r, users)) n[0]++;
            more[0] =
                (users
                        ? new DirectoryUsers(c).unmappedCount(orgId)
                        : new DirectoryGroups(c).unmappedCount(orgId))
                    > 0;
          });
      mapped += n[0];
      start += page.size();
      if (!more[0]) break;
      if (a.body().get("totalResults") instanceof Number total && start > total.intValue()) break;
    }
    return mapped;
  }

  private static boolean map(Ctx c, String orgId, Map<String, Object> r, boolean user) {
    return user
        ? new DirectoryUsers(c).mapScim(orgId, r)
        : new DirectoryGroups(c).mapScim(orgId, r);
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> resources(Map<String, Object> body) {
    if (!(body.get("Resources") instanceof List<?> l)) return List.of();
    return l.stream().filter(Map.class::isInstance).map(x -> (Map<String, Object>) x).toList();
  }

  /**
   * The lazy path: a SCIM request names {@code scimId}, which no row of the directory has. When the
   * request's bearer token is the IdP's WorkOS token and the directory still has unmapped rows of
   * that kind, one {@code GET {workos_scim_url}/Users/{id}} (or {@code /Groups/{id}}) maps it.
   * Returns whether it did; the caller then looks the id up again.
   */
  public boolean resolve(String orgId, String scimId, boolean user) {
    String prefix = (user ? DirectoryUsers.SCIM_PREFIX : DirectoryGroups.SCIM_PREFIX) + "_";
    if (scimId == null || !scimId.startsWith(prefix)) return false;
    if (!(ctx.session.getAttribute(TOKEN_ATTR) instanceof String token)) return false;
    String url = new Directories(ctx).workosScimUrl(orgId);
    if (url == null) return false;
    long left =
        user
            ? new DirectoryUsers(ctx).unmappedCount(orgId)
            : new DirectoryGroups(ctx).unmappedCount(orgId);
    if (left == 0) return false;
    String key = ctx.realm.getId() + "\n" + orgId + "\n" + scimId;
    long now = System.currentTimeMillis();
    Long until = missing.get(key);
    if (until != null && now < until) return false;
    if (!allowed(ctx.realm.getId() + "\n" + orgId, now)) {
      log.debugf("Directory of organization %s: SCIM id lookups over their rate", orgId);
      return false;
    }
    String kind = user ? "Users" : "Groups";
    WorkOSClient.ScimAnswer a =
        WorkOSClient.scimGet(
            ctx.session,
            url,
            token,
            "/" + kind + "/" + URLEncoder.encode(scimId, StandardCharsets.UTF_8));
    if (a.status() == 200 && scimId.equals(a.body().get("id")) && map(ctx, orgId, a.body(), user))
      return true;
    // WorkOS's 404, or a record that matches no row: not asked again for a while
    if (a.status() == 200 || (a.status() >= 400 && a.status() < 500 && a.status() != 429)) {
      if (missing.size() >= MAX_ENTRIES) missing.clear();
      missing.put(key, now + MISSING_MS);
    }
    return false;
  }

  private static boolean allowed(String directory, long now) {
    if (rates.size() >= MAX_ENTRIES) rates.clear();
    long[] b = rates.computeIfAbsent(directory, k -> new long[] {0, 0});
    synchronized (b) {
      long minute = now / 60_000L;
      if (b[0] != minute) {
        b[0] = minute;
        b[1] = 0;
      }
      if (b[1] >= LOOKUPS_PER_MINUTE) return false;
      b[1]++;
      return true;
    }
  }
}
