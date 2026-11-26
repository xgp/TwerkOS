package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosIdempotencyEntity;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Ids;

/**
 * Idempotency-Key records of an environment (NS-16). A record holds hashes of the key and of the
 * request, and the response encrypted at rest; it lives for 24 hours.
 */
public final class Idempotency {
  public static final long LIFETIME_MS = 24L * 3600 * 1000;

  /** A stored response to send again. */
  public record Replay(int status, String body) {}

  private final Ctx ctx;

  public Idempotency(Ctx ctx) {
    this.ctx = ctx;
  }

  private String keyHash(String key) {
    return Ids.sha256(ctx.realm.getId() + "\n" + key);
  }

  private static String requestHash(String method, String path, String raw) {
    return Ids.sha256(method + "\n" + path + "\n" + raw);
  }

  private WosIdempotencyEntity live(String key) {
    WosIdempotencyEntity e = ctx.em.find(WosIdempotencyEntity.class, keyHash(key));
    if (e != null && !ctx.realm.getId().equals(e.getRealmId())) return null;
    if (e != null && e.getExpiresAt() != null && e.getExpiresAt() < ctx.now()) {
      ctx.em.remove(e);
      ctx.em.flush();
      return null;
    }
    return e;
  }

  /**
   * The response stored for this key and this exact request, or null. The same key with another
   * request is not an error: real WorkOS processes it (captured), so there is nothing to replay.
   */
  public Replay replay(String key, String method, String path, String raw) {
    if (key == null || key.isBlank()) return null;
    WosIdempotencyEntity e = live(key);
    if (e == null || !requestHash(method, path, raw).equals(e.getRequestHash())) return null;
    String body = Crypto.decrypt(ctx.session, ctx.realm, e.getResponseEnc());
    return body == null ? null : new Replay(e.getStatus(), body);
  }

  /** Stores the response for a key that has no record yet. */
  public void record(String key, String method, String path, String raw, int status, String body) {
    if (key == null || key.isBlank() || live(key) != null) return;
    WosIdempotencyEntity e = new WosIdempotencyEntity();
    e.setKeyHash(keyHash(key));
    e.setRealmId(ctx.realm.getId());
    e.setRequestHash(requestHash(method, path, raw));
    e.setStatus(status);
    e.setResponseEnc(Crypto.encrypt(ctx.session, ctx.realm, body));
    e.setCreatedAt(ctx.now());
    e.setExpiresAt(ctx.now() + LIFETIME_MS);
    ctx.em.persist(e);
    ctx.em.flush();
  }
}
