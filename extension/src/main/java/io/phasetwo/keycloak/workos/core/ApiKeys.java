package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosApiKeyEntity;
import io.phasetwo.keycloak.workos.representation.ApiKeyRepresentation;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.List;
import java.util.Map;

/** Environment API keys. Stored as SHA-256 hashes; the value is shown once, at creation. */
public final class ApiKeys {
  private final Ctx ctx;

  public ApiKeys(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Creates a key. The returned representation is the only place its value appears. */
  public ApiKeyRepresentation create(String name) {
    return create(name, null, null, null, null).rep();
  }

  /**
   * Creates a key with a given value, for environment templates (D-68): {@code sk_test_} and at
   * least 32 letters or digits. Null: a new value.
   */
  public ApiKeyRepresentation create(String name, String value) {
    if (value != null && !value.matches("sk_test_[A-Za-z0-9]{32,}"))
      throw new IllegalArgumentException(
          "API key " + name + ": a value is sk_test_ and at least 32 letters or digits");
    return create(name, null, null, null, null, value).rep();
  }

  /**
   * Imports a key a migrated WorkOS environment used, so its apps keep it (migration plan O-5):
   * {@code sk_live_} or {@code sk_test_} and at least 32 letters or digits. Only the hash and the
   * masked parts are stored. Importing the same value again returns the existing key.
   *
   * @throws IllegalArgumentException for a malformed value, or a value another environment uses
   */
  public WosApiKeyEntity importKey(String name, String value) {
    if (value == null || !value.matches("sk_(live|test)_[A-Za-z0-9]{32,}"))
      throw new IllegalArgumentException(
          "an imported API key is sk_live_ or sk_test_ and at least 32 letters or digits");
    List<WosApiKeyEntity> same =
        ctx.em
            .createQuery(
                "select k from WosApiKeyEntity k where k.keyHash = :h", WosApiKeyEntity.class)
            .setParameter("h", Ids.sha256(value))
            .getResultList();
    for (WosApiKeyEntity k : same) {
      if (!ctx.realm.getId().equals(k.getRealmId()))
        throw new IllegalArgumentException("this API key is used by another environment");
      return k;
    }
    return create(name, null, null, null, null, value).entity();
  }

  /** The key with this value in this environment, or null. */
  public WosApiKeyEntity findByValue(String value) {
    if (value == null) return null;
    List<WosApiKeyEntity> r =
        ctx.em
            .createQuery(
                "select k from WosApiKeyEntity k where k.keyHash = :h and k.realmId = :r",
                WosApiKeyEntity.class)
            .setParameter("h", Ids.sha256(value))
            .setParameter("r", ctx.realm.getId())
            .getResultList();
    return r.isEmpty() ? null : r.get(0);
  }

  public record Created(ApiKeyRepresentation rep, WosApiKeyEntity entity) {}

  /**
   * Creates a key with an expiry (null: never), its creator (a master user) and an application.
   * The last four characters are kept for the masked display; the hash cannot give them back.
   */
  public Created create(
      String name, Long expiresAt, String createdById, String createdByName, String clientId) {
    return create(name, expiresAt, createdById, createdByName, clientId, null);
  }

  private Created create(
      String name,
      Long expiresAt,
      String createdById,
      String createdByName,
      String clientId,
      String given) {
    String value = given != null ? given : "sk_test_" + Ids.base62(48);
    WosApiKeyEntity e = new WosApiKeyEntity();
    e.setId(Ids.id("api_key"));
    e.setRealmId(ctx.realm.getId());
    e.setName(name);
    e.setKeyHash(Ids.sha256(value));
    e.setPrefix(value.substring(0, 12));
    e.setCreatedAt(ctx.now());
    e.setLast4(value.substring(value.length() - 4));
    e.setExpiresAt(expiresAt);
    e.setCreatedById(createdById);
    e.setCreatedByName(createdByName);
    e.setClientId(clientId);
    ctx.em.persist(e);
    ctx.em.flush();
    return new Created(
        ApiKeyRepresentation.builder().id(e.getId()).name(name).value(value).build(), e);
  }

  /** The environment's keys, newest first; of one application when {@code clientId} is given. */
  public List<WosApiKeyEntity> list(String clientId) {
    var q =
        ctx.em
            .createQuery(
                "select k from WosApiKeyEntity k where k.realmId = :r"
                    + (clientId == null ? "" : " and k.clientId = :c")
                    + " order by k.createdAt desc",
                WosApiKeyEntity.class)
            .setParameter("r", ctx.realm.getId());
    if (clientId != null) q.setParameter("c", clientId);
    return q.getResultList();
  }

  public WosApiKeyEntity find(String id) {
    WosApiKeyEntity k = id == null ? null : ctx.em.find(WosApiKeyEntity.class, id);
    return k != null && ctx.realm.getId().equals(k.getRealmId()) ? k : null;
  }

  /** The key as the admin UI shows it: masked, never the value. */
  public Map<String, Object> json(WosApiKeyEntity k) {
    boolean expired = k.getExpiresAt() != null && k.getExpiresAt() <= ctx.now();
    return Json.obj()
        .with("object", "api_key")
        .with("id", k.getId())
        .with("name", k.getName())
        .with(
            "masked",
            (k.getPrefix() == null
                    ? "sk_"
                    : k.getPrefix().substring(0, Math.min(8, k.getPrefix().length())))
                + "…"
                + (k.getLast4() == null ? "····" : k.getLast4()))
        .with("status", expired ? "expired" : "active")
        .with("created_at", Json.iso(k.getCreatedAt()))
        .with("expires_at", Json.iso(k.getExpiresAt()))
        .with("last_used_at", Json.iso(k.getLastUsedAt()))
        .with(
            "created_by",
            k.getCreatedByName() == null
                ? null
                : Json.obj().with("id", k.getCreatedById()).with("name", k.getCreatedByName()))
        .with("client_id", k.getClientId());
  }

  /** True when the value is a key of this environment. Keys of other environments are not found. */
  public boolean valid(String value) {
    if (value == null || value.isBlank()) return false;
    List<WosApiKeyEntity> r =
        ctx.em
            .createQuery(
                "select k from WosApiKeyEntity k where k.keyHash = :h and k.realmId = :r",
                WosApiKeyEntity.class)
            .setParameter("h", Ids.sha256(value))
            .setParameter("r", ctx.realm.getId())
            .getResultList();
    if (r.isEmpty()) return false;
    WosApiKeyEntity k = r.get(0);
    long now = ctx.now();
    if (k.getExpiresAt() != null && k.getExpiresAt() <= now) return false;
    // last use, written at most once a minute per key
    if (k.getLastUsedAt() == null || now - k.getLastUsedAt() > 60_000) k.setLastUsedAt(now);
    return true;
  }

  /** Reads a bearer API key from an Authorization header value. */
  public static String bearer(String authorization) {
    if (authorization == null) return null;
    String a = authorization.trim();
    return a.regionMatches(true, 0, "Bearer ", 0, 7) ? a.substring(7).trim() : null;
  }

  /** Sets a key's expiry (null: never); the moment of the call revokes it. */
  public Map<String, Object> setExpiry(String id, Long expiresAt) {
    WosApiKeyEntity k = find(id);
    if (k == null) throw io.phasetwo.keycloak.workos.util.WorkOSException.notFound("API key", id);
    k.setExpiresAt(expiresAt);
    return json(k);
  }
}
