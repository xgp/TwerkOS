package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPasswordResetEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.models.ClientModel;
import org.keycloak.models.ModelException;
import org.keycloak.models.UserCredentialModel;
import org.keycloak.models.UserModel;
import org.keycloak.policy.PasswordPolicyManagerProvider;
import org.keycloak.policy.PolicyError;

/**
 * Password resets. A reset is a WOS_PASSWORD_RESET row holding the hash of a single-use token that
 * is valid for 15 minutes; the token itself exists only in the response that creates the reset and
 * in the email.
 */
public final class PasswordResets {
  public static final long LIFETIME_MS = 15 * 60_000L;

  private final Ctx ctx;

  public PasswordResets(Ctx ctx) {
    this.ctx = ctx;
  }

  public Map<String, Object> create(String email) {
    Directory d = new Directory(ctx);
    UserModel u = d.userByEmail(email);
    if (u == null) throw WorkOSException.notFound("User", email);
    String token = Ids.secret(32);
    WosPasswordResetEntity e = new WosPasswordResetEntity();
    e.setId(Ids.id("password_reset"));
    e.setRealmId(ctx.realm.getId());
    e.setUserId(u.getId());
    e.setEmail(u.getEmail());
    e.setTokenHash(Ids.sha256(token));
    e.setCreatedAt(ctx.now());
    e.setExpiresAt(ctx.now() + LIFETIME_MS);
    ctx.em.persist(e);
    ctx.em.flush();
    ClientModel app = new Invitations(ctx).defaultApplication();
    String own = app == null ? null : app.getAttribute(Clients.PASSWORD_RESET_URL_ATTR);
    String base =
        own != null && !own.isBlank()
            ? own
            : ctx.realm.getAttribute(WorkOS.CONFIG_PASSWORD_RESET_URL);
    String url = base == null ? null : base + (base.contains("?") ? "&" : "?") + "token=" + token;
    Map<String, Object> mail = new HashMap<>();
    mail.put("minutes", LIFETIME_MS / 60_000);
    if (url != null) mail.put("link", url);
    else mail.put("token", token);
    Emails.send(
        ctx,
        u.getId(),
        u.getEmail(),
        "workos-password-reset.ftl",
        "workosPasswordResetSubject",
        List.of(),
        mail);
    return passwordResetJson(e, d, u)
        .with("password_reset_token", token)
        .with("password_reset_url", url);
  }

  private Json.Obj passwordResetJson(WosPasswordResetEntity e, Directory d, UserModel u) {
    return Json.obj()
        .with("object", "password_reset")
        .with("id", e.getId())
        .with("user_id", d.userId(u))
        .with("email", e.getEmail())
        .with("expires_at", Json.iso(e.getExpiresAt()))
        .with("created_at", Json.iso(e.getCreatedAt()));
  }

  public Map<String, Object> get(String id) {
    WosPasswordResetEntity e = id == null ? null : ctx.em.find(WosPasswordResetEntity.class, id);
    if (e == null || !e.getRealmId().equals(ctx.realm.getId()))
      throw WorkOSException.notFound("PasswordReset", id);
    return passwordResetJson(
        e, new Directory(ctx), ctx.session.users().getUserById(ctx.realm, e.getUserId()));
  }

  /** Sets the password a valid token allows, ends the user's sessions and verifies their email. */
  public Map<String, Object> confirm(String token, String pw) {
    List<WosPasswordResetEntity> found =
        ctx.em
            .createQuery(
                "select e from WosPasswordResetEntity e where e.tokenHash = :h and e.realmId = :r",
                WosPasswordResetEntity.class)
            .setParameter("h", Ids.sha256(token))
            .setParameter("r", ctx.realm.getId())
            .getResultList();
    if (found.isEmpty())
      throw new WorkOSException(
          404,
          Json.obj()
              .with("message", "Password reset token not found.")
              .with("code", "password_reset_token_not_found"));
    WosPasswordResetEntity e = found.get(0);
    if (e.getUsedAt() != null || e.getExpiresAt() < ctx.now())
      throw new WorkOSException(
          400,
          Json.obj()
              .with("code", "password_reset_error")
              .with("message", "The password reset token is no longer valid.")
              .with(
                  "errors",
                  List.of(
                      Json.obj()
                          .with("code", "password_reset_token_expired")
                          .with(
                              "message",
                              "The password reset token has expired or was already used."))));
    UserModel u = ctx.session.users().getUserById(ctx.realm, e.getUserId());
    if (u == null) throw WorkOSException.notFound("User", e.getEmail());
    PolicyError pe =
        ctx.session.getProvider(PasswordPolicyManagerProvider.class).validate(ctx.realm, u, pw);
    if (pe != null)
      throw Users.passwordError(
          "password_reset_error", "Password does not meet strength requirements.", pe);
    try {
      u.credentialManager().updateCredential(UserCredentialModel.password(pw, false));
    } catch (ModelException ex) {
      throw new WorkOSException(
          400, Json.obj().with("code", "password_reset_error").with("message", ex.getMessage()));
    }
    e.setUsedAt(ctx.now());
    u.setEmailVerified(true);
    new Sessions(ctx).revokeAllForUser(u);
    Directory d = new Directory(ctx);
    d.touchUser(u);
    return Json.obj().with("user", d.userJson(u));
  }
}
