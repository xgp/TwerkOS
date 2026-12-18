package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Hostnames;
import io.phasetwo.keycloak.workos.core.Invitations;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.keycloak.workos.core.Webhooks;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.utils.KeycloakModelUtils;

/**
 * Cutover (plan Phase 8): the checklist, computed from live state; the start (webhook endpoints
 * enabled, the tail and the password fallback's end set); the tail, during which the sync keeps
 * following WorkOS; and the finish, which removes the WorkOS key once the fallback no longer needs
 * it. TwerkOS never changes DNS: rollback before the tail ends is moving DNS back.
 */
@JBossLog
public final class Cutover {
  public static final long DEFAULT_TAIL_SECONDS = 24 * 3600;
  public static final int DEFAULT_FALLBACK_DAYS = 14;
  public static final long MAX_LAG_SECONDS = 30;

  private final Ctx ctx;

  public Cutover(Ctx ctx) {
    this.ctx = ctx;
  }

  private static Map<String, Object> item(
      String id, String label, String status, String page, String detail) {
    return Json.obj()
        .with("id", id)
        .with("label", label)
        .with("status", status)
        .with("page", page)
        .with("detail", detail);
  }

  public Map<String, Object> checklist(WosMigrationEntity m) {
    Map<String, Object> s = Migration.settings(m);
    List<Map<String, Object>> items = new ArrayList<>();
    boolean syncing =
        Migration.SYNCING.equals(m.getState())
            || Migration.CUTOVER.equals(m.getState())
            || Migration.FINISHED.equals(m.getState());
    items.add(
        item(
            "sync",
            "Bulk import done and live sync running",
            syncing ? "ok" : "blocking",
            "data",
            "state: " + m.getState()));
    items.add(
        item(
            "freeze",
            "Configuration freeze acknowledged (WorkOS emits no events for configuration changes)",
            Boolean.TRUE.equals(s.get("freeze_acknowledged")) ? "ok" : "blocking",
            "cutover",
            null));
    boolean recent =
        m.getPasswordsAt() != null && ctx.now() - m.getPasswordsAt() < 7L * 86_400_000L;
    items.add(
        item(
            "passwords",
            "Password export uploaded in the last 7 days",
            recent ? "ok" : "warning",
            "source",
            m.getPasswordsAt() == null
                ? "no password CSV uploaded: every user relies on the WorkOS fallback"
                : null));
    Long lag = new Migration(ctx).lagSeconds(m);
    items.add(
        item(
            "lag",
            "Sync lag under " + MAX_LAG_SECONDS + " seconds",
            lag != null && lag < MAX_LAG_SECONDS ? "ok" : "blocking",
            "data",
            lag == null ? "the sync has not polled yet" : lag + " s"));
    long blockedApps = new AppInventory(ctx).count("blocking");
    items.add(
        item(
            "apps",
            "No blocking items in Applications",
            blockedApps == 0 ? "ok" : "blocking",
            "apps",
            blockedApps == 0 ? null : blockedApps + " application(s) blocked"));
    SsoTracker sso = new SsoTracker(ctx);
    long blocked = 0, pending = 0;
    for (Map<String, Object> c : sso.list()) {
      Object st = c.get("status");
      if ("blocked".equals(st)) blocked++;
      else if (!"verified".equals(st) && !"no_change".equals(st)) pending++;
    }
    items.add(
        item(
            "sso",
            "No blocked SSO connections",
            blocked == 0 ? (pending == 0 ? "ok" : "warning") : "blocking",
            "sso",
            blocked > 0
                ? blocked + " blocked"
                : pending > 0 ? pending + " not verified yet" : null));
    // Directory Sync (plan §7.5): warnings, as SSO connections not verified are
    DirectoryTracker.Pending dirs = new DirectoryTracker(ctx).pending();
    items.add(
        item(
            "directories",
            "Directories on WorkOS's API host verified (their IdP sends SCIM here)",
            dirs.notVerified() == 0 ? "ok" : "warning",
            "directories",
            dirs.notVerified() == 0 ? null : dirs.notVerified() + " not verified yet"));
    items.add(
        item(
            "directory_tokens",
            "Directories not yet verified have their IdP's token",
            dirs.tokenNotStored() == 0 ? "ok" : "warning",
            "directories",
            dirs.tokenNotStored() == 0
                ? null
                : dirs.tokenNotStored()
                    + " without it: checking it against WorkOS stops when WorkOS's directory is"
                    + " deleted or the fallback window ends"));
    items.add(
        item(
            "dns",
            "DNS records ready to move",
            Boolean.TRUE.equals(s.get("dns_ready")) ? "ok" : "blocking",
            "cutover",
            null));
    List<Map<String, Object>> blockers = new ArrayList<>();
    for (Map<String, Object> i : items) if ("blocking".equals(i.get("status"))) blockers.add(i);
    return Json.obj()
        .with("ready", blockers.isEmpty())
        .with("items", items)
        .with("blockers", blockers);
  }

  public Map<String, Object> view() {
    WosMigrationEntity m = new Migration(ctx).require();
    Map<String, Object> s = Migration.settings(m);
    Map<String, Object> c = checklist(m);
    List<Map<String, Object>> dns = new ArrayList<>();
    for (String h : Hostnames.all(ctx.realm))
      dns.add(Json.obj().with("host", h).with("now", "WorkOS").with("at_cutover", "this server"));
    Object ssoHost = s.get("sso_host");
    if (ssoHost != null && dns.stream().noneMatch(d -> ssoHost.equals(d.get("host"))))
      dns.add(
          Json.obj().with("host", ssoHost).with("now", "WorkOS").with("at_cutover", "this server"));
    return Json.obj()
        .with("object", "migration_cutover")
        .with("state", m.getState())
        .with("ready", c.get("ready"))
        .with("items", c.get("items"))
        .with("blockers", c.get("blockers"))
        .with("freeze_acknowledged", Boolean.TRUE.equals(s.get("freeze_acknowledged")))
        .with("dns_ready", Boolean.TRUE.equals(s.get("dns_ready")))
        .with("tail_seconds", tailSeconds(m))
        .with("fallback_days", fallbackDays(m))
        .with("window", s.get("window"))
        .with("dns_records", dns)
        .with("cutover_at", Json.iso(m.getCutoverAt()))
        .with("tail_until", Json.iso(m.getTailUntil()))
        .with("fallback_until", Json.iso(m.getFallbackUntil()))
        .with(
            "can_finish",
            Migration.CUTOVER.equals(m.getState())
                && m.getTailUntil() != null
                && ctx.now() >= m.getTailUntil())
        .with(
            "rollback",
            "Before the tail ends, rolling back is moving DNS back to WorkOS. Writes made on this server meanwhile are not copied to WorkOS.");
  }

  static long tailSeconds(WosMigrationEntity m) {
    Object v = Migration.settings(m).get("tail_seconds");
    return v instanceof Number n && n.longValue() > 0 ? n.longValue() : DEFAULT_TAIL_SECONDS;
  }

  static int fallbackDays(WosMigrationEntity m) {
    Object v = Migration.settings(m).get("fallback_days");
    return v instanceof Number n && n.intValue() >= 0 ? n.intValue() : DEFAULT_FALLBACK_DAYS;
  }

  /** Sets the operator's acknowledgements and the tail and fallback lengths. */
  public Map<String, Object> put(Map<String, Object> b) {
    WosMigrationEntity m = new Migration(ctx).require();
    if (b.get("freeze_acknowledged") instanceof Boolean x)
      Migration.setting(m, "freeze_acknowledged", x);
    if (b.get("dns_ready") instanceof Boolean x) Migration.setting(m, "dns_ready", x);
    if (b.containsKey("tail_seconds")) {
      if (!(b.get("tail_seconds") instanceof Number n)
          || n.longValue() < 60
          || n.longValue() > 30L * 86400)
        throw new Migration.Refused("invalid_tail", "tail_seconds is between 60 and 2592000");
      Migration.setting(m, "tail_seconds", n.longValue());
    }
    if (b.containsKey("fallback_days")) {
      if (!(b.get("fallback_days") instanceof Number n) || n.intValue() < 0 || n.intValue() > 90)
        throw new Migration.Refused("invalid_fallback", "fallback_days is between 0 and 90");
      Migration.setting(m, "fallback_days", n.intValue());
    }
    if (b.containsKey("window"))
      Migration.setting(
          m, "window", b.get("window") == null ? null : String.valueOf(b.get("window")));
    m.setUpdatedAt(ctx.now());
    return view();
  }

  /** Starts cutover: refused while blockers remain. */
  public Map<String, Object> start() {
    WosMigrationEntity m = new Migration(ctx).require();
    if (!Migration.SYNCING.equals(m.getState()))
      throw new Migration.Refused(
          "not_syncing",
          "Cutover starts from a running live sync (the migration is " + m.getState() + ").");
    Map<String, Object> c = checklist(m);
    if (!Boolean.TRUE.equals(c.get("ready")))
      throw new Migration.Refused("cutover_blocked", "Cutover is blocked: " + blockerLabels(c));
    long now = ctx.now();
    m.setCutoverAt(now);
    m.setTailUntil(now + tailSeconds(m) * 1000);
    m.setFallbackUntil(now + fallbackDays(m) * 86_400_000L);
    m.setState(Migration.CUTOVER);
    m.setUpdatedAt(now);
    int enabled = new Webhooks(ctx).enableAll();
    log.infof(
        "Migration of %s: cutover started; %d webhook endpoint(s) enabled",
        ctx.realm.getName(), enabled);
    return view();
  }

  @SuppressWarnings("unchecked")
  private static String blockerLabels(Map<String, Object> c) {
    List<String> l = new ArrayList<>();
    for (Map<String, Object> b : (List<Map<String, Object>>) c.get("blockers"))
      l.add(String.valueOf(b.get("label")));
    return String.join("; ", l);
  }

  /** Re-sends every pending imported invitation (new tokens and links), on the operator's request. */
  public Map<String, Object> resendInvitations() {
    new Migration(ctx).require();
    Invitations inv = new Invitations(ctx);
    int n = 0;
    for (WosInvitationEntity i :
        ctx.em
            .createQuery(
                "select i from WosInvitationEntity i where i.realmId = :r and i.state = 'pending' and i.expiresAt > :t",
                WosInvitationEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("t", ctx.now())
            .getResultList()) {
      inv.resend(i.getId());
      n++;
    }
    return Json.obj().with("object", "invitations_resent").with("count", n);
  }

  /** Finishes the migration once the tail is over. */
  public Map<String, Object> finish() {
    WosMigrationEntity m = new Migration(ctx).require();
    if (!Migration.CUTOVER.equals(m.getState()))
      throw new Migration.Refused(
          "not_in_cutover", "Finish follows cutover (the migration is " + m.getState() + ").");
    if (m.getTailUntil() != null && ctx.now() < m.getTailUntil())
      throw new Migration.Refused(
          "tail_running", "The tail runs until " + Json.iso(m.getTailUntil()) + ".");
    m.setState(Migration.FINISHED);
    endFallbackIfDue(m);
    new PasswordImport(ctx).clearStaged();
    new ConnectionFile(ctx).clearStaged();
    ctx.em
        .createQuery("delete from WosMigrationEventEntity e where e.realmId = :r")
        .setParameter("r", ctx.realm.getId())
        .executeUpdate();
    m.setUpdatedAt(ctx.now());
    return view();
  }

  /** Removes the key and the users' fallback marks once the fallback period is over. */
  boolean endFallbackIfDue(WosMigrationEntity m) {
    if (m.getFallbackUntil() != null && ctx.now() < m.getFallbackUntil()) return false;
    m.setSourceKeyEnc(null);
    m.setFallbackUntil(null);
    int n =
        ctx.em
            .createQuery(
                "delete from UserAttributeEntity a where a.name = :n and a.user.id in (select u.id from UserEntity u where u.realmId = :r)")
            .setParameter("n", Users.PASSWORD_PENDING_ATTR)
            .setParameter("r", ctx.realm.getId())
            .executeUpdate();
    log.infof(
        "Migration of %s: WorkOS key removed; %d fallback marks cleared", ctx.realm.getName(), n);
    return true;
  }

  /** The tail: after it, the sync stops on its own (the state stays cutover until finish). */
  static void tailCheck(KeycloakSessionFactory factory, String realmId) {
    // nothing to do: EventSync.poll checks the tail itself
  }

  static void fallbackCheck(KeycloakSessionFactory factory, String realmId) {
    KeycloakModelUtils.runJobInTransaction(
        factory,
        s -> {
          var realm = s.realms().getRealm(realmId);
          if (realm == null) return;
          Ctx ctx = new Ctx(s, realm);
          WosMigrationEntity m = new Migration(ctx).row();
          if (m == null || !Migration.FINISHED.equals(m.getState()) || m.getSourceKeyEnc() == null)
            return;
          new Cutover(ctx).endFallbackIfDue(m);
        });
  }
}
