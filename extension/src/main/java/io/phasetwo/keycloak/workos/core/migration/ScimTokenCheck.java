package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directories;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.jbosslog.JBossLog;

/**
 * The third way to learn a migrated directory's bearer token (plan §7.3, D-4, D-119): a token that
 * matches none of the directory's stored hashes is checked with one {@code GET
 * {workos_scim_url}/Users?count=1} while the migration's window is open ({@link
 * Migration#fallbackOpen}, the password fallback's). WorkOS's 200 stores the token's Argon2id hash
 * ({@code source: workos}) and lets the request go on; any other answer refuses it.
 *
 * <p>Refusals are kept for {@link #REFUSED_MS} by a SHA-256 of the realm, organization and token,
 * so a wrong token is not sent to WorkOS again; at most {@link #CHECKS_PER_MINUTE} checks per
 * directory per minute reach WorkOS. A token just accepted is kept as accepted for the same time,
 * so requests that arrive before the stored hash commits neither ask WorkOS again nor store it
 * twice. WorkOS unreachable (network error, 429, 5xx) is {@link Result#UNAVAILABLE}, not cached.
 * The token is never logged; these maps hold only digests. Per node: in a cluster each node asks
 * WorkOS once at most for the same token.
 */
@JBossLog
public final class ScimTokenCheck {
  public static final long REFUSED_MS = 5 * 60_000L;
  public static final int CHECKS_PER_MINUTE = 10;
  private static final int MAX_ENTRIES = 10_000;

  public enum Result {
    /** Not a migrated directory in its window: the check does not apply. */
    NOT_APPLICABLE,
    ACCEPTED,
    REFUSED,
    /** WorkOS could not be asked (unreachable, or the directory's checks are over their rate). */
    UNAVAILABLE
  }

  private static final Map<String, Long> refused = new ConcurrentHashMap<>();
  private static final Map<String, Long> accepted = new ConcurrentHashMap<>();
  private static final Map<String, long[]> rates = new ConcurrentHashMap<>();

  private final Ctx ctx;

  public ScimTokenCheck(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Whether the organization's directory is a migrated one whose token WorkOS may still check. */
  public boolean applies(String orgId) {
    if (new Directories(ctx).workosScimUrl(orgId) == null) return false;
    return Migration.fallbackOpen(new Migration(ctx).row(), ctx.now());
  }

  /**
   * Checks a bearer token that matched no stored hash of the organization's directory. On {@link
   * Result#ACCEPTED} the token is stored (unless it was accepted moments ago and is being stored).
   */
  public Result check(String orgId, String token) {
    if (token == null || token.isBlank() || !applies(orgId)) return Result.NOT_APPLICABLE;
    Directories dirs = new Directories(ctx);
    String key = digest(ctx.realm.getId() + "\n" + orgId + "\n" + token);
    long now = System.currentTimeMillis();
    if (fresh(accepted, key, now)) return Result.ACCEPTED;
    if (fresh(refused, key, now)) return Result.REFUSED;
    // a directory has two tokens at most: a third is not learned (the operator revokes one first)
    if (dirs.tokenCount(orgId) >= Directories.TOKEN_LIMIT) return Result.REFUSED;
    if (!allowed(ctx.realm.getId() + "\n" + orgId, now)) {
      log.warnf(
          "Directory of organization %s in %s: token checks against WorkOS over %d a minute; refused",
          orgId, ctx.realm.getName(), CHECKS_PER_MINUTE);
      return Result.UNAVAILABLE;
    }
    int status = WorkOSClient.scimTokenStatus(ctx.session, dirs.workosScimUrl(orgId), token);
    if (status == 200) {
      remember(accepted, key, now);
      try {
        dirs.addToken(orgId, token, Directories.WORKOS);
      } catch (Directories.TokenLimitException e) {
        // another request stored a token meanwhile: this one is accepted for now, not stored
      }
      log.infof(
          "Directory of organization %s in %s: the IdP's token was checked against WorkOS and stored",
          orgId, ctx.realm.getName());
      // while the token is in memory: WorkOS's SCIM ids for the imported rows (plan §7.3, D-121)
      new ScimIdMapping(ctx).start(orgId, token);
      return Result.ACCEPTED;
    }
    if (status == 0 || status == 429 || status >= 500) {
      log.warnf(
          "Directory of organization %s in %s: WorkOS could not check a token (%s)",
          orgId, ctx.realm.getName(), status == 0 ? "unreachable" : String.valueOf(status));
      return Result.UNAVAILABLE;
    }
    remember(refused, key, now);
    log.debugf(
        "Directory of organization %s in %s: WorkOS refused a token (%d)",
        orgId, ctx.realm.getName(), status);
    return Result.REFUSED;
  }

  /**
   * The first way (plan §7.3, D-120): the operator enters the token the IdP holds. It is checked
   * with the same {@code GET {workos_scim_url}/Users?count=1}, whatever the migration's window, and
   * stored ({@code source: entered}) only on WorkOS's 200. Neither cache answers it (an operator
   * who retries is asked again), but the directory's rate applies. {@link Result#NOT_APPLICABLE}
   * for a directory made in TwerkOS, which has no WorkOS URL to check against.
   *
   * @throws Directories.TokenLimitException when the directory already has two tokens
   */
  public Result enter(String orgId, String token) {
    Directories dirs = new Directories(ctx);
    String url = dirs.workosScimUrl(orgId);
    if (url == null) return Result.NOT_APPLICABLE;
    if (dirs.tokenCount(orgId) >= Directories.TOKEN_LIMIT)
      throw new Directories.TokenLimitException();
    long now = System.currentTimeMillis();
    if (!allowed(ctx.realm.getId() + "\n" + orgId, now)) return Result.UNAVAILABLE;
    int status = WorkOSClient.scimTokenStatus(ctx.session, url, token);
    if (status == 0 || status == 429 || status >= 500) {
      log.warnf(
          "Directory of organization %s in %s: WorkOS could not check an entered token (%s)",
          orgId, ctx.realm.getName(), status == 0 ? "unreachable" : String.valueOf(status));
      return Result.UNAVAILABLE;
    }
    if (status != 200) {
      log.debugf(
          "Directory of organization %s in %s: WorkOS refused an entered token (%d)",
          orgId, ctx.realm.getName(), status);
      return Result.REFUSED;
    }
    String key = digest(ctx.realm.getId() + "\n" + orgId + "\n" + token);
    refused.remove(key);
    remember(accepted, key, now);
    dirs.addToken(orgId, token, Directories.ENTERED);
    log.infof(
        "Directory of organization %s in %s: an entered token was checked against WorkOS and stored",
        orgId, ctx.realm.getName());
    new ScimIdMapping(ctx).start(orgId, token);
    return Result.ACCEPTED;
  }

  private static boolean fresh(Map<String, Long> m, String key, long now) {
    Long until = m.get(key);
    if (until == null) return false;
    if (now < until) return true;
    m.remove(key, until);
    return false;
  }

  private static void remember(Map<String, Long> m, String key, long now) {
    if (m.size() >= MAX_ENTRIES) m.entrySet().removeIf(e -> e.getValue() <= now);
    if (m.size() >= MAX_ENTRIES) m.clear();
    m.put(key, now + REFUSED_MS);
  }

  /** At most {@link #CHECKS_PER_MINUTE} checks per directory in each minute. */
  private static boolean allowed(String directory, long now) {
    if (rates.size() >= MAX_ENTRIES) rates.clear();
    long[] b = rates.computeIfAbsent(directory, k -> new long[] {0, 0});
    synchronized (b) {
      long minute = now / 60_000L;
      if (b[0] != minute) {
        b[0] = minute;
        b[1] = 0;
      }
      if (b[1] >= CHECKS_PER_MINUTE) return false;
      b[1]++;
      return true;
    }
  }

  private static String digest(String s) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
