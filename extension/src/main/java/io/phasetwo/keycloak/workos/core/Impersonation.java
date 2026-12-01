package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosImpersonationEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.persistence.LockModeType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.Map;
import org.keycloak.models.ClientModel;
import org.keycloak.models.UserModel;

/**
 * User impersonation (admin UI P2, implementation spec §4.6). A team member asks for it in the
 * dashboard with a reason; the dashboard opens a one-time launch URL on the environment's host,
 * which leaves a short-lived cookie and sends the browser to the default application's Initiate
 * login URI. The application's next authorize request then gets a code for the user at once, whose
 * session carries the impersonator: the access token's {@code act} claim, {@code impersonator} in
 * the authenticate response, and a 60-minute session.
 */
public final class Impersonation {
  public static final String SETTING =
      io.phasetwo.keycloak.workos.WorkOS.CONFIG_PREFIX + ".impersonation.enabled";
  public static final String COOKIE = "workos_impersonation";
  public static final long TICKET_MS = 5 * 60_000;
  public static final long SESSION_MS = 60 * 60_000;
  public static final String METHOD = "Impersonation";

  private final Ctx ctx;

  public Impersonation(Ctx ctx) {
    this.ctx = ctx;
  }

  public boolean enabled() {
    return "true".equalsIgnoreCase(ctx.realm.getAttribute(SETTING));
  }

  /** Makes the ticket; returns the launch URL. The caller checked the permissions. */
  public Map<String, Object> start(
      UserModel user, OrganizationModel org, String reason, UserModel teamMember) {
    if (!enabled())
      throw new WorkOSException(
          400,
          Json.obj()
              .with("code", "impersonation_disabled")
              .with(
                  "message",
                  "User impersonation is off in this environment (Authentication → Features)."));
    if (reason == null || reason.isBlank())
      throw WorkOSException.validation("reason", "Enter a reason; it is logged with the session");
    if (reason.trim().length() > 500)
      throw WorkOSException.validation("reason", "At most 500 characters");
    Directory dir = new Directory(ctx);
    if (org != null && !dir.isActiveMember(org, user))
      throw WorkOSException.validation(
          "organization_id", "The user is not an active member of this organization");
    var app = new Invitations(ctx).defaultApplication();
    ClientModel client = app == null ? null : new Clients(ctx).find(app.getClientId());
    String initiate = client == null ? null : client.getAttribute(Clients.INITIATE_LOGIN_ATTR);
    if (client == null || initiate == null || initiate.isBlank())
      throw new WorkOSException(
          400,
          Json.obj()
              .with("code", "initiate_login_uri_missing")
              .with(
                  "message",
                  "Set the default application's Initiate login URI (Applications → Redirects) to impersonate."));
    String token = Ids.secret(32);
    WosImpersonationEntity e = new WosImpersonationEntity();
    e.setTokenHash(Ids.sha256(token));
    e.setRealmId(ctx.realm.getId());
    e.setUserId(user.getId());
    e.setOrgId(org == null ? null : org.getId());
    e.setClientId(client.getClientId());
    e.setImpersonator(
        Json.write(
            Json.obj()
                .with("email", teamMember == null ? null : teamMember.getEmail())
                .with("reason", reason.trim())));
    e.setCreatedAt(ctx.now());
    e.setExpiresAt(ctx.now() + TICKET_MS);
    ctx.em.persist(e);
    ctx.em.flush();
    return Json.obj()
        .with("object", "impersonation")
        .with("url", ctx.origin() + "/user_management/impersonate/" + token)
        .with("expires_at", Json.iso(e.getExpiresAt()));
  }

  private WosImpersonationEntity ticket(String token, boolean lock) {
    if (token == null || token.isBlank()) return null;
    WosImpersonationEntity e =
        lock
            ? ctx.em.find(
                WosImpersonationEntity.class, Ids.sha256(token), LockModeType.PESSIMISTIC_WRITE)
            : ctx.em.find(WosImpersonationEntity.class, Ids.sha256(token));
    if (e == null
        || !ctx.realm.getId().equals(e.getRealmId())
        || e.getUsedAt() != null
        || e.getExpiresAt() < ctx.now()) return null;
    return e;
  }

  /** GET /user_management/impersonate/{token}: leaves the cookie, goes to the Initiate login URI. */
  public Response launch(String token) {
    WosImpersonationEntity e = ticket(token, false);
    ClientModel client = e == null ? null : new Clients(ctx).find(e.getClientId());
    String initiate = client == null ? null : client.getAttribute(Clients.INITIATE_LOGIN_ATTR);
    if (e == null || initiate == null)
      return Pages.error(
          400, "impersonation_invalid", "This impersonation link has expired or was already used.");
    boolean https = ctx.origin().startsWith("https:");
    NewCookie cookie =
        new NewCookie.Builder(COOKIE)
            .value(token)
            .path("/")
            .maxAge((int) (TICKET_MS / 1000))
            .httpOnly(true)
            .secure(https)
            .sameSite(NewCookie.SameSite.LAX)
            .build();
    return Response.status(302)
        .location(URI.create(initiate))
        .cookie(cookie)
        .header("Cache-Control", "no-store")
        .header("Referrer-Policy", "no-referrer")
        .build();
  }

  /** The ticket of an authorize request for this application, spent; null when there is none. */
  public WosImpersonationEntity consume(String token, String clientId) {
    WosImpersonationEntity e = ticket(token, true);
    if (e == null || !e.getClientId().equals(clientId)) return null;
    e.setUsedAt(ctx.now());
    return e;
  }

  /** A cookie that removes the ticket's cookie. */
  public static NewCookie clear(boolean https) {
    return new NewCookie.Builder(COOKIE)
        .value("")
        .path("/")
        .maxAge(0)
        .httpOnly(true)
        .secure(https)
        .sameSite(NewCookie.SameSite.LAX)
        .build();
  }
}
