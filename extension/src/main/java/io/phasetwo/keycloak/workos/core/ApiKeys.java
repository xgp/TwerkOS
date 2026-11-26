package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosApiKeyEntity;
import io.phasetwo.keycloak.workos.representation.ApiKeyRepresentation;
import io.phasetwo.keycloak.workos.util.Ids;
import java.util.List;

/** Environment API keys. Stored as SHA-256 hashes; the value is shown once, at creation. */
public final class ApiKeys {
  private final Ctx ctx;

  public ApiKeys(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Creates a key. The returned representation is the only place its value appears. */
  public ApiKeyRepresentation create(String name) {
    String value = "sk_test_" + Ids.base62(48);
    WosApiKeyEntity e = new WosApiKeyEntity();
    e.setId(Ids.id("api_key"));
    e.setRealmId(ctx.realm.getId());
    e.setName(name);
    e.setKeyHash(Ids.sha256(value));
    e.setPrefix(value.substring(0, 12));
    e.setCreatedAt(ctx.now());
    ctx.em.persist(e);
    ctx.em.flush();
    return ApiKeyRepresentation.builder().id(e.getId()).name(name).value(value).build();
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
    return !r.isEmpty();
  }

  /** Reads a bearer API key from an Authorization header value. */
  public static String bearer(String authorization) {
    if (authorization == null) return null;
    String a = authorization.trim();
    return a.regionMatches(true, 0, "Bearer ", 0, 7) ? a.substring(7).trim() : null;
  }
}
