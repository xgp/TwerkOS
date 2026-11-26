package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthFactorEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosChallengeEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.keycloak.credential.CredentialModel;
import org.keycloak.models.OTPPolicy;
import org.keycloak.models.UserCredentialModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.OTPCredentialModel;
import org.keycloak.models.utils.Base32;
import org.keycloak.models.utils.TimeBasedOTP;

/**
 * TOTP factors. An enrolled factor is a Keycloak OTP credential; a factor exists in WorkOS terms
 * only once its enrolment challenge is verified (emulator behavior.md "Enrolled means verified").
 * Keycloak OTP credentials created elsewhere (for example on the hosted page) are exposed as
 * factors too.
 */
public final class Factors {
  public static final long CHALLENGE_LIFETIME_MS = 10 * 60_000;
  private final Ctx ctx;
  private final Directory dir;

  public Factors(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
  }

  /** Verified factors, creating factor rows for OTP credentials that have none. */
  public List<WosAuthFactorEntity> verified(UserModel user) {
    List<CredentialModel> creds =
        user.credentialManager().getStoredCredentialsByTypeStream(OTPCredentialModel.TYPE).toList();
    for (CredentialModel c : creds) {
      boolean known =
          !ctx.em
              .createQuery(
                  "select f from WosAuthFactorEntity f where f.credentialId = :c",
                  WosAuthFactorEntity.class)
              .setParameter("c", c.getId())
              .getResultList()
              .isEmpty();
      if (!known) {
        WosAuthFactorEntity f = newFactor(user, null, null, null);
        f.setCredentialId(c.getId());
        f.setVerified(true);
        ctx.em.persist(f);
        ctx.em.flush();
      }
    }
    ctx.em.flush();
    List<String> live = creds.stream().map(CredentialModel::getId).toList();
    return ctx
        .em
        .createQuery(
            "select f from WosAuthFactorEntity f where f.realmId = :r and f.userId = :u and f.verified = true order by f.createdAt",
            WosAuthFactorEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("u", user.getId())
        .getResultList()
        .stream()
        .filter(f -> f.getCredentialId() != null && live.contains(f.getCredentialId()))
        .toList();
  }

  private WosAuthFactorEntity newFactor(
      UserModel user, String secret, String issuer, String label) {
    WosAuthFactorEntity f = new WosAuthFactorEntity();
    f.setId(Ids.id("auth_factor"));
    f.setRealmId(ctx.realm.getId());
    f.setUserId(user.getId());
    f.setType("totp");
    f.setSecret(secret);
    f.setIssuer(issuer);
    f.setUserLabel(label);
    f.setCreatedAt(ctx.now());
    f.setUpdatedAt(ctx.now());
    f.setVerified(false);
    return f;
  }

  /** Starts a TOTP enrolment: returns {authentication_factor, authentication_challenge}. */
  public Map<String, Object> enroll(UserModel user, String issuer, String totpUser) {
    String raw = Ids.base62(20); // Keycloak keys TOTP with the UTF-8 bytes of the stored secret
    String iss =
        issuer != null
            ? issuer
            : ctx.realm.getDisplayName() != null ? ctx.realm.getDisplayName() : ctx.realm.getName();
    String label = totpUser != null ? totpUser : user.getEmail();
    WosAuthFactorEntity f = newFactor(user, raw, iss, label);
    ctx.em.persist(f);
    ctx.em.flush();
    WosChallengeEntity ch = challenge(f);
    return Json.obj()
        .with("authentication_factor", factorJson(f, true))
        .with("authentication_challenge", challengeJson(ch));
  }

  public WosAuthFactorEntity find(String id) {
    WosAuthFactorEntity f = id == null ? null : ctx.em.find(WosAuthFactorEntity.class, id);
    if (f == null || !f.getRealmId().equals(ctx.realm.getId()))
      throw WorkOSException.notFound("AuthenticationFactor", id);
    return f;
  }

  public WosChallengeEntity challenge(WosAuthFactorEntity f) {
    WosChallengeEntity c = new WosChallengeEntity();
    c.setId(Ids.id("auth_challenge"));
    c.setRealmId(ctx.realm.getId());
    c.setFactorId(f.getId());
    c.setUserId(f.getUserId());
    c.setCreatedAt(ctx.now());
    c.setExpiresAt(ctx.now() + CHALLENGE_LIFETIME_MS);
    c.setAttempts(0);
    ctx.em.persist(c);
    ctx.em.flush();
    return c;
  }

  public WosChallengeEntity findChallenge(String id) {
    WosChallengeEntity c = id == null ? null : ctx.em.find(WosChallengeEntity.class, id);
    if (c == null || !c.getRealmId().equals(ctx.realm.getId()))
      throw WorkOSException.notFound("AuthenticationChallenge", id);
    return c;
  }

  /**
   * Checks a code for a challenge. Returns true/false for a right/wrong code; throws for a challenge
   * that cannot be verified (expired, already verified, locked).
   */
  public boolean verify(WosChallengeEntity c, String code) {
    if (c.getVerifiedAt() != null)
      throw WorkOSException.coded(
          422,
          "authentication_challenge_previously_verified",
          "The authentication challenge '" + c.getId() + "' has already been verified.");
    if (c.getAttempts() >= OneTimeCodes.MAX_ATTEMPTS)
      throw WorkOSException.coded(
          400,
          "one_time_code_too_many_attempts",
          "Too many attempts for the authentication challenge '" + c.getId() + "'.");
    if (c.getExpiresAt() < ctx.now())
      throw WorkOSException.coded(
          422,
          "authentication_challenge_expired",
          "The authentication challenge '" + c.getId() + "' has expired.");
    WosAuthFactorEntity f = find(c.getFactorId());
    UserModel user = ctx.session.users().getUserById(ctx.realm, f.getUserId());
    boolean ok = user != null && code != null && check(f, user, code.trim());
    if (!ok) {
      c.setAttempts(c.getAttempts() + 1);
      return false;
    }
    c.setVerifiedAt(ctx.now());
    if (!Boolean.TRUE.equals(f.getVerified())) {
      OTPCredentialModel m =
          OTPCredentialModel.createFromPolicy(ctx.realm, f.getSecret(), f.getIssuer());
      CredentialModel created = user.credentialManager().createStoredCredential(m);
      f.setCredentialId(created.getId());
      f.setVerified(true);
      f.setUpdatedAt(ctx.now());
    }
    return true;
  }

  private boolean check(WosAuthFactorEntity f, UserModel user, String code) {
    if (f.getCredentialId() != null)
      return user.credentialManager()
          .isValid(new UserCredentialModel(f.getCredentialId(), OTPCredentialModel.TYPE, code));
    OTPPolicy p = ctx.realm.getOTPPolicy();
    return new TimeBasedOTP(p.getAlgorithm(), p.getDigits(), p.getPeriod(), p.getLookAheadWindow())
        .validateTOTP(code, f.getSecret().getBytes(StandardCharsets.UTF_8));
  }

  public void delete(WosAuthFactorEntity f) {
    UserModel user = ctx.session.users().getUserById(ctx.realm, f.getUserId());
    if (user != null && f.getCredentialId() != null)
      user.credentialManager().removeStoredCredentialById(f.getCredentialId());
    ctx.em.remove(f);
  }

  public Map<String, Object> factorJson(WosAuthFactorEntity f, boolean withSecret) {
    UserModel user = ctx.session.users().getUserById(ctx.realm, f.getUserId());
    Json.Obj totp = Json.obj().with("issuer", f.getIssuer()).with("user", f.getUserLabel());
    if (withSecret && f.getSecret() != null) {
      String b32 = Base32.encode(f.getSecret().getBytes(StandardCharsets.UTF_8));
      OTPPolicy p = ctx.realm.getOTPPolicy();
      String uri =
          "otpauth://totp/"
              + enc(f.getIssuer())
              + ":"
              + enc(f.getUserLabel())
              + "?secret="
              + b32
              + "&issuer="
              + enc(f.getIssuer())
              + "&algorithm=SHA1&digits="
              + p.getDigits()
              + "&period="
              + p.getPeriod();
      totp.with("secret", b32).with("uri", uri).with("qr_code", null);
    }
    return Json.obj()
        .with("object", "authentication_factor")
        .with("id", f.getId())
        .with("type", "totp")
        .with("user_id", user != null ? dir.userId(user) : null)
        .with("totp", totp)
        .with("created_at", Json.iso(f.getCreatedAt()))
        .with("updated_at", Json.iso(f.getUpdatedAt()));
  }

  public Map<String, Object> challengeJson(WosChallengeEntity c) {
    return Json.obj()
        .with("object", "authentication_challenge")
        .with("id", c.getId())
        .with("authentication_factor_id", c.getFactorId())
        .with("expires_at", Json.iso(c.getExpiresAt()))
        .with("created_at", Json.iso(c.getCreatedAt()))
        .with(
            "updated_at",
            Json.iso(c.getVerifiedAt() != null ? c.getVerifiedAt() : c.getCreatedAt()));
  }

  private static String enc(String s) {
    return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8).replace("+", "%20");
  }

  /** Checks a code for the challenge with this ID and returns the WorkOS verification response. */
  public Map<String, Object> verifyChallenge(String id, String code) {
    WosChallengeEntity c = findChallenge(id);
    boolean valid = verify(c, code);
    return Json.obj().with("challenge", challengeJson(c)).with("valid", valid);
  }
}
