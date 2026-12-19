package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEventEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationItemEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationStepEntity;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One environment's migration from WorkOS (plan §6): its state machine, the source (the WorkOS API
 * key, encrypted, with a fingerprint guard), its settings and its progress. The work itself is done
 * by {@link Importer}, {@link EventSync} and {@link Cutover}, driven by {@link MigrationJobs}.
 *
 * <p>States: {@code draft} → {@code importing} → {@code syncing} → {@code cutover} → {@code
 * finished}; {@code paused} (from importing or syncing), {@code failed} (needs the operator),
 * {@code cancelled}.
 */
public final class Migration {
  public static final String DRAFT = "draft";
  public static final String IMPORTING = "importing";
  public static final String SYNCING = "syncing";
  public static final String PAUSED = "paused";
  public static final String CUTOVER = "cutover";
  public static final String FINISHED = "finished";
  public static final String FAILED = "failed";
  public static final String CANCELLED = "cancelled";

  /** States in which the job runs. */
  public static final Set<String> RUNNING = Set.of(IMPORTING, SYNCING, CUTOVER);

  private final Ctx ctx;

  public Migration(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The bad request of an operator call: a message for the caller. */
  public static class Refused extends IllegalArgumentException {
    public final String code;

    public Refused(String code, String message) {
      super(message);
      this.code = code;
    }
  }

  public WosMigrationEntity row() {
    return ctx.em.find(WosMigrationEntity.class, ctx.realm.getId());
  }

  /**
   * Whether TwerkOS may still ask WorkOS on a user's or an IdP's behalf: from the import until the
   * cutover's fallback period ends (O-9). The password fallback (D-71) and the directory token check
   * (D-4, D-119) share this window.
   */
  public static boolean fallbackOpen(WosMigrationEntity m, long now) {
    if (m == null || m.getState() == null) return false;
    return switch (m.getState()) {
      case IMPORTING, SYNCING, PAUSED, FAILED -> true;
      case CUTOVER, FINISHED -> m.getFallbackUntil() != null && now < m.getFallbackUntil();
      default -> false;
    };
  }

  public WosMigrationEntity require() {
    WosMigrationEntity m = row();
    if (m == null) throw new Refused("no_migration", "Connect a WorkOS environment first.");
    return m;
  }

  /** The migration's row, made in {@code draft} the first time. */
  public WosMigrationEntity rowOrNew() {
    WosMigrationEntity m = row();
    if (m == null) {
      m = new WosMigrationEntity();
      m.setRealmId(ctx.realm.getId());
      m.setState(DRAFT);
      m.setSettings("{}");
      m.setCreatedAt(ctx.now());
      m.setUpdatedAt(ctx.now());
      ctx.em.persist(m);
      ctx.em.flush();
    }
    return m;
  }

  public static Map<String, Object> settings(WosMigrationEntity m) {
    try {
      return m.getSettings() == null
          ? new LinkedHashMap<>()
          : new LinkedHashMap<>(Json.read(m.getSettings()));
    } catch (Exception e) {
      return new LinkedHashMap<>();
    }
  }

  static void setting(WosMigrationEntity m, String k, Object v) {
    Map<String, Object> s = settings(m);
    if (v == null) s.remove(k);
    else s.put(k, v);
    m.setSettings(Json.write(s));
  }

  /** The stored WorkOS key, decrypted, or null once it is removed. Never returned by an API. */
  public String key(WosMigrationEntity m) {
    return m.getSourceKeyEnc() == null
        ? null
        : Crypto.decrypt(ctx.session, ctx.realm, m.getSourceKeyEnc());
  }

  public WorkOSClient client(WosMigrationEntity m) {
    String k = key(m);
    if (k == null) throw new Refused("no_source_key", "The WorkOS API key has been removed.");
    return new WorkOSClient(ctx.session, k, ctx.realm.getId());
  }

  // ------------------------------------------------------------------ source

  /**
   * Saves the source: checks the key against WorkOS ({@code GET /organizations?limit=1} and {@code
   * GET /user_management/users?limit=1}), records its fingerprint, and refuses a different key once
   * one is saved unless {@code newSource} confirms it (the migrator's fingerprint guard). With
   * {@code acceptKey}, the key also becomes an API key of this environment (plan O-5).
   */
  public Map<String, Object> putSource(
      String key, String clientId, Boolean acceptKey, boolean newSource, String ssoHost) {
    WosMigrationEntity m = rowOrNew();
    if (Set.of(FINISHED, CANCELLED).contains(m.getState()))
      throw new Refused("migration_closed", "This migration is " + m.getState() + ".");
    if (key != null && !key.isBlank()) {
      key = key.trim();
      if (!key.matches("sk_(live|test)_[A-Za-z0-9]{8,}"))
        throw new Refused("invalid_key", "A WorkOS API key starts with sk_live_ or sk_test_.");
      String fp = Ids.sha256(key);
      if (m.getSourceFingerprint() != null && !m.getSourceFingerprint().equals(fp) && !newSource)
        throw new Refused(
            "different_source",
            "This key belongs to a different WorkOS source than the one saved. Confirm it is a new source to replace it.");
      WorkOSClient c = new WorkOSClient(ctx.session, key, ctx.realm.getId());
      try {
        c.get("/organizations", Map.of("limit", 1));
        c.get("/user_management/users", Map.of("limit", 1));
      } catch (WorkOSClient.ApiError e) {
        throw new Refused(
            e.status == 401 ? "invalid_key" : "source_unreachable",
            e.status == 401
                ? "WorkOS did not accept this API key."
                : "WorkOS could not be read with this key (" + e.status + ").");
      }
      if (m.getSourceFingerprint() != null && !m.getSourceFingerprint().equals(fp)) {
        // a new source: the old one's progress no longer applies
        clearProgress();
        m.setEventCursor(null);
        m.setEventRangeStart(null);
        m.setState(DRAFT);
      }
      m.setSourceKeyEnc(Crypto.encrypt(ctx.session, ctx.realm, key));
      m.setSourceKeyLast4(key.substring(key.length() - 4));
      m.setSourceFingerprint(fp);
    } else if (m.getSourceKeyEnc() == null)
      throw new Refused("invalid_key", "A WorkOS API key is required.");
    if (clientId != null) m.setSourceClientId(clientId.isBlank() ? null : clientId.trim());
    if (acceptKey != null) setting(m, "accept_key", acceptKey);
    if (ssoHost != null)
      setting(m, "sso_host", ssoHost.isBlank() ? null : ssoHost.trim().toLowerCase());
    if (Boolean.TRUE.equals(settings(m).get("accept_key")) && m.getSourceKeyEnc() != null)
      new ApiKeys(ctx).importKey("WorkOS (migrated)", key(m));
    m.setUpdatedAt(ctx.now());
    return source(m);
  }

  public Map<String, Object> source(WosMigrationEntity m) {
    Map<String, Object> s = settings(m);
    return Json.obj()
        .with("object", "migration_source")
        .with("key_last4", m.getSourceKeyLast4())
        .with(
            "key_fingerprint",
            m.getSourceFingerprint() == null ? null : m.getSourceFingerprint().substring(0, 12))
        .with("key_stored", m.getSourceKeyEnc() != null)
        .with("client_id", m.getSourceClientId())
        .with("accept_key", Boolean.TRUE.equals(s.get("accept_key")))
        .with("sso_host", s.get("sso_host"))
        .with("api_base_url", WorkOSClient.baseUrl())
        .with("passwords_uploaded_at", Json.iso(m.getPasswordsAt()))
        .with("staged_passwords", new PasswordImport(ctx).stagedCount())
        .with("staged_connections", new ConnectionFile(ctx).stagedCount());
  }

  // ------------------------------------------------------------------ import control

  /** Starts the bulk import, or re-runs it (every step, or one), from the start of each step. */
  public void startImport(String onlyStep) {
    WosMigrationEntity m = require();
    if (m.getSourceKeyEnc() == null)
      throw new Refused("no_source_key", "Save the WorkOS API key first.");
    if (Set.of(FINISHED, CANCELLED, CUTOVER).contains(m.getState()))
      throw new Refused(
          "migration_closed", "The import cannot run once the migration is " + m.getState() + ".");
    if (onlyStep != null && !Importer.STEPS.contains(onlyStep))
      throw new Refused(
          "unknown_step",
          "Unknown step: " + onlyStep + ". Steps: " + String.join(", ", Importer.STEPS));
    // the sync replays everything that changed from one minute before the first import began
    if (m.getEventRangeStart() == null) m.setEventRangeStart(ctx.now() - 60_000);
    if (m.getImportStartedAt() == null) m.setImportStartedAt(ctx.now());
    for (int i = 0; i < Importer.STEPS.size(); i++) {
      String name = Importer.STEPS.get(i);
      if (onlyStep != null && !onlyStep.equals(name)) continue;
      WosMigrationStepEntity s = step(name, i);
      s.setState("pending");
      s.setCursorValue(null);
      s.setSourceCount(0);
      s.setOkCount(0);
      s.setNoteCount(0);
      s.setFailedCount(0);
      s.setSkippedCount(0);
      s.setStartedAt(null);
      s.setFinishedAt(null);
    }
    m.setState(IMPORTING);
    m.setError(null);
    m.setUpdatedAt(ctx.now());
  }

  WosMigrationStepEntity step(String name, int position) {
    String id = ctx.realm.getId() + "|" + name;
    WosMigrationStepEntity s = ctx.em.find(WosMigrationStepEntity.class, id);
    if (s == null) {
      s = new WosMigrationStepEntity();
      s.setId(id);
      s.setRealmId(ctx.realm.getId());
      s.setStep(name);
      s.setPosition(position);
      s.setState("pending");
      s.setSourceCount(0);
      s.setOkCount(0);
      s.setNoteCount(0);
      s.setFailedCount(0);
      s.setSkippedCount(0);
      ctx.em.persist(s);
      ctx.em.flush();
    }
    return s;
  }

  public void pause() {
    WosMigrationEntity m = require();
    if (!IMPORTING.equals(m.getState()) && !SYNCING.equals(m.getState()))
      throw new Refused("not_running", "Only an import or a sync can be paused.");
    m.setPausedFrom(m.getState());
    m.setState(PAUSED);
    m.setUpdatedAt(ctx.now());
  }

  public void resume() {
    WosMigrationEntity m = require();
    if (PAUSED.equals(m.getState())) {
      m.setState(m.getPausedFrom() == null ? SYNCING : m.getPausedFrom());
      m.setPausedFrom(null);
    } else if (FAILED.equals(m.getState())) {
      // the operator fixed the cause: carry on where it stopped
      m.setState(m.getPausedFrom() != null ? m.getPausedFrom() : SYNCING);
      m.setFailedAttempts(0);
    } else throw new Refused("not_paused", "The migration is not paused.");
    m.setError(null);
    m.setUpdatedAt(ctx.now());
  }

  /** Skips the event the sync stopped at, and resumes. */
  public void skipFailedEvent() {
    WosMigrationEntity m = require();
    if (m.getFailedEvent() == null)
      throw new Refused("no_failed_event", "No event is holding the sync.");
    WosMigrationEventEntity e =
        ctx.em.find(WosMigrationEventEntity.class, ctx.realm.getId() + "|" + m.getFailedEvent());
    if (e != null) e.setResult("skipped");
    m.setEventCursor(m.getFailedEvent());
    m.setFailedEvent(null);
    m.setFailedAttempts(0);
    if (FAILED.equals(m.getState()))
      m.setState(m.getPausedFrom() != null ? m.getPausedFrom() : SYNCING);
    m.setError(null);
  }

  /** Stops the migration for good: the key and every staged secret are removed. */
  public void cancel() {
    WosMigrationEntity m = require();
    if (FINISHED.equals(m.getState()))
      throw new Refused("migration_closed", "The migration is finished.");
    m.setState(CANCELLED);
    m.setSourceKeyEnc(null);
    m.setFallbackUntil(null);
    new PasswordImport(ctx).clearStaged();
    new ConnectionFile(ctx).clearStaged();
    m.setUpdatedAt(ctx.now());
  }

  /** Deletes the migration and its progress, so the environment can start another one. */
  public void delete() {
    WosMigrationEntity m = require();
    if (RUNNING.contains(m.getState()))
      throw new Refused("migration_running", "Cancel the migration first.");
    clearProgress();
    new PasswordImport(ctx).clearStaged();
    new ConnectionFile(ctx).clearStaged();
    for (String t :
        List.of(
            "WosMigrationEventEntity",
            "WosMigrationConnectionEntity",
            "WosMigrationDirectoryEntity",
            "WosMigrationAppEntity"))
      ctx.em
          .createQuery("delete from " + t + " x where x.realmId = :r")
          .setParameter("r", ctx.realm.getId())
          .executeUpdate();
    ctx.em.remove(m);
  }

  private void clearProgress() {
    for (String t : List.of("WosMigrationStepEntity", "WosMigrationItemEntity"))
      ctx.em
          .createQuery("delete from " + t + " x where x.realmId = :r")
          .setParameter("r", ctx.realm.getId())
          .executeUpdate();
  }

  // ------------------------------------------------------------------ reads

  public List<Map<String, Object>> steps() {
    List<Map<String, Object>> out = new ArrayList<>();
    for (int i = 0; i < Importer.STEPS.size(); i++) {
      String name = Importer.STEPS.get(i);
      WosMigrationStepEntity s =
          ctx.em.find(WosMigrationStepEntity.class, ctx.realm.getId() + "|" + name);
      out.add(
          Json.obj()
              .with("object", "migration_step")
              .with("step", name)
              .with("state", s == null ? "pending" : s.getState())
              .with("source_count", s == null ? 0 : s.getSourceCount())
              .with("ok", s == null ? 0 : s.getOkCount())
              .with("note", s == null ? 0 : s.getNoteCount())
              .with("failed", s == null ? 0 : s.getFailedCount())
              .with("skipped", s == null ? 0 : s.getSkippedCount())
              .with("started_at", s == null ? null : Json.iso(s.getStartedAt()))
              .with("finished_at", s == null ? null : Json.iso(s.getFinishedAt())));
    }
    return out;
  }

  public List<Map<String, Object>> items(String status, String kind, int limit) {
    var q =
        ctx.em
            .createQuery(
                "select i from WosMigrationItemEntity i where i.realmId = :r"
                    + (status == null ? "" : " and i.status = :s")
                    + (kind == null ? "" : " and i.kind = :k")
                    + " order by i.kind, i.workosId",
                WosMigrationItemEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setMaxResults(Math.max(1, Math.min(limit, 10_000)));
    if (status != null) q.setParameter("s", status);
    if (kind != null) q.setParameter("k", kind);
    List<Map<String, Object>> out = new ArrayList<>();
    for (WosMigrationItemEntity i : q.getResultList())
      out.add(
          Json.obj()
              .with("object", "migration_item")
              .with("kind", i.getKind())
              .with("workos_id", i.getWorkosId())
              .with("status", i.getStatus())
              .with("message", i.getMessage())
              .with("updated_at", Json.iso(i.getUpdatedAt())));
    return out;
  }

  public List<Map<String, Object>> events(int limit) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (WosMigrationEventEntity e :
        ctx.em
            .createQuery(
                "select e from WosMigrationEventEntity e where e.realmId = :r order by e.createdAt desc, e.eventId desc",
                WosMigrationEventEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setMaxResults(Math.max(1, Math.min(limit, 500)))
            .getResultList())
      out.add(
          Json.obj()
              .with("object", "migration_event")
              .with("id", e.getEventId())
              .with("event", e.getEvent())
              .with("result", e.getResult())
              .with("message", e.getMessage())
              .with("attempts", e.getAttempts())
              .with("event_created_at", Json.iso(e.getEventCreatedAt()))
              .with("applied_at", Json.iso(e.getCreatedAt())));
    return out;
  }

  /** Seconds the sync is behind WorkOS: now minus the newest applied event, or the last poll. */
  public Long lagSeconds(WosMigrationEntity m) {
    if (!SYNCING.equals(m.getState()) && !CUTOVER.equals(m.getState())) return null;
    Long last = m.getLastPollAt();
    if (last == null) return null;
    return Math.max(0, (ctx.now() - last) / 1000);
  }

  long count(String jpql) {
    return ctx.em
        .createQuery(jpql, Long.class)
        .setParameter("r", ctx.realm.getId())
        .getSingleResult();
  }

  /** The Status page: state, the headline figures and what blocks cutover. */
  public Map<String, Object> status() {
    WosMigrationEntity m = row();
    if (m == null) return Json.obj().with("object", "migration").with("state", "none");
    long dayAgo = ctx.now() - 86_400_000L;
    long mirrored =
        count(
            "select count(i) from WosMigrationItemEntity i where i.realmId = :r and i.status in ('ok','note')");
    long failedItems =
        count(
            "select count(i) from WosMigrationItemEntity i where i.realmId = :r and i.status = 'failed'");
    long applied24 =
        ctx.em
            .createQuery(
                "select count(e) from WosMigrationEventEntity e where e.realmId = :r and e.result = 'applied' and e.createdAt > :t",
                Long.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("t", dayAgo)
            .getSingleResult();
    long failed24 =
        ctx.em
            .createQuery(
                "select count(e) from WosMigrationEventEntity e where e.realmId = :r and e.result = 'failed' and e.createdAt > :t",
                Long.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("t", dayAgo)
            .getSingleResult();
    Map<String, Object> cutover = new Cutover(ctx).checklist(m);
    return Json.obj()
        .with("object", "migration")
        .with("state", m.getState())
        .with("paused_from", m.getPausedFrom())
        .with("error", m.getError())
        .with("source", source(m))
        .with("records_mirrored", mirrored)
        .with("records_failed", failedItems)
        .with("sync_lag_seconds", lagSeconds(m))
        .with("event_cursor", m.getEventCursor())
        .with("event_range_start", Json.iso(m.getEventRangeStart()))
        .with("last_poll_at", Json.iso(m.getLastPollAt()))
        .with("last_event_at", Json.iso(m.getLastEventAt()))
        .with("failed_event", m.getFailedEvent())
        .with("events_applied_24h", applied24)
        .with("events_failed_24h", failed24)
        .with("events_per_hour", eventsPerHour(48))
        .with("steps", steps())
        .with("ready_for_cutover", cutover.get("ready"))
        .with("blockers", cutover.get("blockers"))
        .with("cutover_at", Json.iso(m.getCutoverAt()))
        .with("tail_until", Json.iso(m.getTailUntil()))
        .with("fallback_until", Json.iso(m.getFallbackUntil()))
        .with("created_at", Json.iso(m.getCreatedAt()))
        .with("updated_at", Json.iso(m.getUpdatedAt()));
  }

  /** Applied events per hour, oldest hour first. */
  public List<Map<String, Object>> eventsPerHour(int hours) {
    long now = ctx.now();
    long start = (now / 3_600_000L - hours + 1) * 3_600_000L;
    long[] n = new long[hours];
    for (Long t :
        ctx.em
            .createQuery(
                "select e.createdAt from WosMigrationEventEntity e where e.realmId = :r and e.result = 'applied' and e.createdAt >= :t",
                Long.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("t", start)
            .getResultList()) {
      int i = (int) ((t - start) / 3_600_000L);
      if (i >= 0 && i < hours) n[i]++;
    }
    List<Map<String, Object>> out = new ArrayList<>();
    for (int i = 0; i < hours; i++)
      out.add(Json.obj().with("hour", Json.iso(start + i * 3_600_000L)).with("applied", n[i]));
    return out;
  }
}
