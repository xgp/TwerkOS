package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosOneTimeCodeEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.List;
import java.util.Map;
import org.keycloak.models.UserModel;

/**
 * Magic Auth and email-verification codes. Rules follow WorkOS (emulator behavior.md "One-time
 * codes"): only the latest code of a kind counts, a redeemed code is reported as previously used,
 * three misses lock the code until a new one is issued, codes expire.
 */
public final class OneTimeCodes {
  public static final String MAGIC_AUTH = "magic_auth";
  public static final String EMAIL_VERIFICATION = "email_verification";
  public static final long LIFETIME_MS = 10 * 60_000;
  public static final int MAX_ATTEMPTS = 3;

  private final Ctx ctx;

  public OneTimeCodes(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Issues a new code, retiring earlier codes of the same kind for the user, and emails it. */
  public WosOneTimeCodeEntity issue(UserModel user, String kind) {
    ctx.em
        .createQuery(
            "update WosOneTimeCodeEntity c set c.superseded = true where c.realmId = :r and c.userId = :u and c.kind = :k")
        .setParameter("r", ctx.realm.getId())
        .setParameter("u", user.getId())
        .setParameter("k", kind)
        .executeUpdate();
    WosOneTimeCodeEntity c = new WosOneTimeCodeEntity();
    c.setId(Ids.id(kind));
    c.setRealmId(ctx.realm.getId());
    c.setUserId(user.getId());
    c.setEmail(user.getEmail());
    c.setKind(kind);
    c.setCode(Ids.digits6());
    c.setCreatedAt(ctx.now());
    c.setExpiresAt(ctx.now() + LIFETIME_MS);
    c.setAttempts(0);
    c.setSuperseded(false);
    ctx.em.persist(c);
    ctx.em.flush();
    boolean magic = MAGIC_AUTH.equals(kind);
    Emails.send(
        ctx,
        user.getId(),
        user.getEmail(),
        "workos-code.ftl",
        magic ? "workosMagicAuthSubject" : "workosEmailVerificationSubject",
        List.of(),
        Map.of(
            "bodyKey",
            magic ? "workosMagicAuthBody" : "workosEmailVerificationBody",
            "code",
            c.getCode(),
            "minutes",
            LIFETIME_MS / 60_000));
    return c;
  }

  public WosOneTimeCodeEntity find(String id, String kind) {
    WosOneTimeCodeEntity c = id == null ? null : ctx.em.find(WosOneTimeCodeEntity.class, id);
    if (c == null
        || !c.getRealmId().equals(ctx.realm.getId())
        || !c.getKind().equals(kind)
        || Boolean.TRUE.equals(c.getSuperseded()))
      throw WorkOSException.notFound(
          MAGIC_AUTH.equals(kind) ? "MagicAuth" : "EmailVerification", id);
    return c;
  }

  /** Verifies a presented code against the user's latest code of this kind; throws a WorkOS error otherwise. */
  public void verify(UserModel user, String kind, String presented) {
    WosOneTimeCodeEntity c =
        ctx.em
            .createQuery(
                "select c from WosOneTimeCodeEntity c where c.realmId = :r and c.userId = :u and c.kind = :k and c.superseded = false order by c.createdAt desc",
                WosOneTimeCodeEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("u", user.getId())
            .setParameter("k", kind)
            .setMaxResults(1)
            .getResultStream()
            .findFirst()
            .orElse(null);
    String email = user.getEmail();
    if (c == null)
      throw WorkOSException.notFound(
          MAGIC_AUTH.equals(kind) ? "MagicAuth" : "EmailVerification", email);
    if (c.getUsedAt() != null)
      throw WorkOSException.coded(
          400,
          "one_time_code_previously_used",
          "One-time code for '"
              + email
              + "' was previously used."); // wording as real WorkOS (captured)
    if (c.getAttempts() >= MAX_ATTEMPTS)
      throw WorkOSException.coded(
          400,
          "one_time_code_too_many_attempts",
          "Too many attempts for the one-time code for '" + email + "'. Request a new code.");
    if (c.getExpiresAt() < ctx.now())
      throw WorkOSException.coded(
          400, "one_time_code_expired", "One-time code for '" + email + "' has expired.");
    if (presented == null || !Ids.safeEquals(presented.trim(), c.getCode())) {
      c.setAttempts(c.getAttempts() + 1);
      throw WorkOSException.coded(
          400,
          "invalid_one_time_code",
          "Invalid one-time code"); // wording as real WorkOS (captured)
    }
    c.setUsedAt(ctx.now());
  }

  public Map<String, Object> magicAuthJson(WosOneTimeCodeEntity c, Directory dir, UserModel user) {
    return Json.obj()
        .with("object", "magic_auth")
        .with("id", c.getId())
        .with("user_id", dir.userId(user))
        .with("email", c.getEmail())
        .with("expires_at", Json.iso(c.getExpiresAt()))
        .with("code", c.getCode())
        .with("created_at", Json.iso(c.getCreatedAt()))
        .with("updated_at", Json.iso(c.getCreatedAt()));
  }

  public Map<String, Object> emailVerificationJson(
      WosOneTimeCodeEntity c, Directory dir, UserModel user) {
    return Json.obj()
        .with("object", "email_verification")
        .with("id", c.getId())
        .with("user_id", dir.userId(user))
        .with("email", c.getEmail())
        .with("expires_at", Json.iso(c.getExpiresAt()))
        .with("code", c.getCode())
        .with("created_at", Json.iso(c.getCreatedAt()))
        .with("updated_at", Json.iso(c.getCreatedAt()));
  }

  public Map<String, Object> magicAuthJson(String id) {
    WosOneTimeCodeEntity e = find(id, MAGIC_AUTH);
    return magicAuthJson(
        e, new Directory(ctx), ctx.session.users().getUserById(ctx.realm, e.getUserId()));
  }

  public Map<String, Object> emailVerificationJson(String id) {
    WosOneTimeCodeEntity e = find(id, EMAIL_VERIFICATION);
    return emailVerificationJson(
        e, new Directory(ctx), ctx.session.users().getUserById(ctx.realm, e.getUserId()));
  }
}
