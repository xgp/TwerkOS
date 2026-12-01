package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthRequestEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosRefreshTokenEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosSessionEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.services.managers.AuthenticationManager;

/**
 * Compatible sessions: one row per WorkOS session ({@code sid}), bound to one organization and,
 * for hosted sign-in, to the Keycloak user session that authenticated it. Refresh tokens are
 * opaque, rotate on every use, and keep a 30-second replay grace measured from the first use of
 * their successor (WorkOS "session resilience"; emulator behavior.md).
 */
@JBossLog
public final class Sessions {
  public static final long REPLAY_GRACE_MS = 30_000;
  public static final long DEFAULT_MAX_SESSION_MS = 30L * 24 * 3600 * 1000;

  private final Ctx ctx;
  private final Directory dir;

  public Sessions(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
  }

  /** The outcome of a successful sign-in, before a session exists. */
  public record Principal(
      UserModel user,
      OrganizationModel org,
      String authMethod,
      long authTime,
      String kcUserSessionId,
      String idpAlias) {}

  /** Creates a session and returns the WorkOS authenticate response body. */
  public Map<String, Object> start(String clientId, Principal p, String ip, String userAgent) {
    return start(clientId, p, ip, userAgent, null);
  }

  /**
   * As {@link #start(String, Principal, String, String)}; {@code impersonator} (JSON {@code {email,
   * reason}}) marks an impersonation session (admin UI P2), which lasts at most 60 minutes.
   */
  public Map<String, Object> start(
      String clientId, Principal p, String ip, String userAgent, String impersonator) {
    long now = ctx.now();
    WosSessionEntity s = new WosSessionEntity();
    s.setId(Ids.id("session"));
    s.setRealmId(ctx.realm.getId());
    s.setUserId(p.user().getId());
    s.setClientId(clientId);
    s.setKcUserSessionId(p.kcUserSessionId());
    s.setOrganizationId(p.org() != null ? p.org().getId() : null);
    s.setAuthMethod(p.authMethod());
    s.setIdpAlias(p.idpAlias());
    s.setAuthTime(p.authTime());
    s.setCreatedAt(now);
    s.setUpdatedAt(now);
    s.setExpiresAt(
        impersonator == null
            ? now + maxSessionMs(clientId)
            : now + Math.min(maxSessionMs(clientId), Impersonation.SESSION_MS));
    s.setImpersonator(impersonator);
    s.setStatus("active");
    s.setIpAddress(ip);
    s.setUserAgent(
        userAgent == null ? null : userAgent.substring(0, Math.min(512, userAgent.length())));
    ctx.em.persist(s);
    ctx.em.flush();
    p.user()
        .setSingleAttribute(
            Directory.LAST_SIGN_IN_ATTR, io.phasetwo.keycloak.workos.util.Json.iso(now));
    UserViews.countSignIn(p.user());
    String refresh = newRefreshToken(s);
    new Events(ctx)
        .emit("session.created", sessionEvent(s, p.user()), s.getOrganizationId(), clientId);
    return response(s, p.user(), refresh);
  }

  /** The application's maximum session (client.session.max.lifespan), else the environment's. */
  long maxSessionMs(String clientId) {
    Long own = Clients.seconds(new Clients(ctx).find(clientId), Clients.SESSION_MAX_LIFESPAN);
    return own != null ? own * 1000 : maxSessionMs();
  }

  private long maxSessionMs() {
    String v = ctx.realm.getAttribute(WorkOS.CONFIG_SESSION_MAX_SECONDS);
    return v != null ? Long.parseLong(v) * 1000 : DEFAULT_MAX_SESSION_MS;
  }

  private String newRefreshToken(WosSessionEntity s) {
    String value = Ids.secret(32);
    WosRefreshTokenEntity t = new WosRefreshTokenEntity();
    t.setTokenHash(Ids.sha256(value));
    t.setRealmId(ctx.realm.getId());
    t.setSessionId(s.getId());
    t.setCreatedAt(ctx.now());
    t.setRevoked(false);
    ctx.em.persist(t);
    ctx.em.flush();
    return value;
  }

  Map<String, Object> response(WosSessionEntity s, UserModel user, String refresh) {
    OrganizationModel org =
        s.getOrganizationId() == null
            ? null
            : dir.orgs().getOrganizationById(ctx.realm, s.getOrganizationId());
    String orgPublic = null;
    List<String> roles = null, perms = null;
    if (org != null) {
      orgPublic = dir.orgId(org);
      roles = dir.roles(org, user);
      perms = dir.permissions(org, roles);
    }
    String access =
        new Tokens(ctx)
            .mint(s.getClientId(), Tokens.claimsFor(s, dir.userId(user), orgPublic, roles, perms));
    Json.Obj out =
        Json.obj()
            .with("user", dir.userJson(user))
            .with("organization_id", orgPublic)
            .with("access_token", access)
            .with("refresh_token", refresh)
            .with("authentication_method", s.getAuthMethod());
    // only an impersonation session carries it, as in WorkOS's authenticate response
    if (s.getImpersonator() != null) out.with("impersonator", Json.read(s.getImpersonator()));
    return out;
  }

  /** The refresh_token grant, including organization switch. */
  public Map<String, Object> refresh(String clientId, String token, String requestedOrgPublicId) {
    if (token == null || token.isBlank())
      throw WorkOSException.invalidRequest("Missing refresh_token.");
    WosRefreshTokenEntity rt = ctx.em.find(WosRefreshTokenEntity.class, Ids.sha256(token));
    if (rt == null || !rt.getRealmId().equals(ctx.realm.getId()))
      throw invalidGrant("Invalid refresh token.");
    // Serialize every refresh of one session: concurrent requests converge on one successor.
    WosSessionEntity s =
        ctx.em.find(WosSessionEntity.class, rt.getSessionId(), LockModeType.PESSIMISTIC_WRITE);
    ctx.em.refresh(rt);
    if (s == null || !ctx.realm.getId().equals(s.getRealmId()) || !clientId.equals(s.getClientId()))
      throw invalidGrant("Invalid refresh token.");
    if (!"active".equals(s.getStatus()) || Boolean.TRUE.equals(rt.getRevoked()))
      throw invalidGrant("Session has already ended.");
    if (s.getExpiresAt() != null && s.getExpiresAt() < ctx.now()) {
      s.setStatus("expired");
      throw invalidGrant("Session has expired.");
    }
    // the application's inactivity timeout (client.session.idle.timeout), measured from the last
    // refresh or the start
    Long idle = Clients.seconds(new Clients(ctx).find(clientId), Clients.SESSION_IDLE_TIMEOUT);
    long last = s.getLastRefreshedAt() != null ? s.getLastRefreshedAt() : s.getCreatedAt();
    if (idle != null && ctx.now() - last > idle * 1000) {
      s.setStatus("expired");
      s.setUpdatedAt(ctx.now());
      throw invalidGrant("Session has expired.");
    }
    s.setLastRefreshedAt(ctx.now());
    UserModel user = ctx.session.users().getUserById(ctx.realm, s.getUserId());
    if (user == null || !user.isEnabled()) throw invalidGrant("Invalid refresh token.");

    // A session never keeps an organization the user has left. A refresh that names it
    // (authkit-nextjs
    // sends the current org_id every time) fails below with organization_membership_not_found, as
    // the
    // emulator documents for production; one that names no organization continues without it.
    if (s.getOrganizationId() != null
        && (requestedOrgPublicId == null || requestedOrgPublicId.isBlank())) {
      OrganizationModel current = dir.orgs().getOrganizationById(ctx.realm, s.getOrganizationId());
      if (current == null || !dir.isActiveMember(current, user)) s.setOrganizationId(null);
    }

    // Organization switch (checked before anything rotates).
    if (requestedOrgPublicId != null && !requestedOrgPublicId.isBlank()) {
      OrganizationModel target = dir.orgByPublicId(requestedOrgPublicId);
      if (target == null)
        throw WorkOSException.oauth(400, "organization_not_found", "Organization not found.");
      if (!dir.isActiveMember(target, user))
        throw WorkOSException.oauth(
            400, "organization_membership_not_found", "User is not a member of the organization.");
      if (!target.getId().equals(s.getOrganizationId())) {
        requireSsoSatisfied(s, target);
        s.setOrganizationId(target.getId());
      }
    }

    String value;
    if (rt.getSuccessorHash() == null) {
      value = Ids.secret(32);
      WosRefreshTokenEntity next = new WosRefreshTokenEntity();
      next.setTokenHash(Ids.sha256(value));
      next.setRealmId(ctx.realm.getId());
      next.setSessionId(s.getId());
      next.setCreatedAt(ctx.now());
      next.setRevoked(false);
      ctx.em.persist(next);
      ctx.em.flush();
      rt.setUsedAt(ctx.now());
      rt.setSuccessorHash(next.getTokenHash());
      rt.setSuccessorValue(value);
    } else {
      WosRefreshTokenEntity succ = ctx.em.find(WosRefreshTokenEntity.class, rt.getSuccessorHash());
      if (succ == null
          || (succ.getUsedAt() != null && ctx.now() - succ.getUsedAt() > REPLAY_GRACE_MS)) {
        rt.setSuccessorValue(null);
        throw invalidGrant("Refresh token already exchanged.");
      }
      // Replay inside the grace period: answer with the newest token of the chain.
      value = rt.getSuccessorValue();
      WosRefreshTokenEntity cur = succ;
      while (cur.getSuccessorHash() != null) {
        value = cur.getSuccessorValue();
        cur = ctx.em.find(WosRefreshTokenEntity.class, cur.getSuccessorHash());
        if (cur == null) throw invalidGrant("Invalid refresh token.");
      }
      if (value == null) throw invalidGrant("Refresh token already exchanged.");
    }
    s.setUpdatedAt(ctx.now());
    return response(s, user, value);
  }

  /**
   * A session may enter an organization that requires SSO only if it was authenticated through one
   * of that organization's connections. Otherwise the caller gets an error whose
   * {@code authkit_redirect_url} restarts sign-in for that organization in the browser (the only
   * field authkit-nextjs 4.6.3 acts on with node 12; Appendix A §6.8).
   */
  private void requireSsoSatisfied(WosSessionEntity s, OrganizationModel target) {
    UserModel user = ctx.session.users().getUserById(ctx.realm, s.getUserId());
    if (!dir.requiresSso(target, user)) return;
    List<IdentityProviderModel> conns = dir.enterpriseConnections(target).toList();
    if ("SSO".equals(s.getAuthMethod())
        && s.getIdpAlias() != null
        && conns.stream().anyMatch(i -> i.getAlias().equals(s.getIdpAlias()))) return;
    WosAuthRequestEntity intent = new WosAuthRequestEntity();
    intent.setId(Ids.secret(24));
    intent.setRealmId(ctx.realm.getId());
    intent.setClientId(s.getClientId());
    intent.setOrganizationId(dir.orgId(target));
    intent.setUserId(s.getUserId());
    intent.setStatus("intent");
    intent.setCreatedAt(ctx.now());
    intent.setExpiresAt(ctx.now() + 300_000);
    ctx.em.persist(intent);
    ctx.em.flush();
    // 400 like the captured sign-in sso_required; the refresh-time response itself is not captured
    // (D-27)
    throw new WorkOSException(
        400,
        Json.obj()
            .with("error", "sso_required")
            .with(
                "error_description",
                "The organization requires SSO; sign in again through its identity provider.")
            .with("connection_ids", conns.stream().map(dir::connectionId).toList())
            .with(
                "authkit_redirect_url",
                ctx.origin() + "/user_management/organization_intent/" + intent.getId()));
  }

  public WosSessionEntity find(String sessionId) {
    WosSessionEntity s = sessionId == null ? null : ctx.em.find(WosSessionEntity.class, sessionId);
    return s != null && s.getRealmId().equals(ctx.realm.getId()) ? s : null;
  }

  /** What is left of a session that was ended: the application it belonged to. */
  public record Ended(String clientId) {}

  /** Ends the session with this ID; null when this environment has no such session. */
  public Ended revokeById(String sessionId) {
    WosSessionEntity s = find(sessionId);
    if (s == null) return null;
    revoke(s);
    return new Ended(s.getClientId());
  }

  /** Ends a session, its refresh family, and the Keycloak user session behind it. */
  public void revoke(WosSessionEntity s) {
    if (s == null) return;
    boolean wasActive = "active".equals(s.getStatus());
    s.setStatus("revoked");
    s.setUpdatedAt(ctx.now());
    ctx.em
        .createQuery(
            "update WosRefreshTokenEntity t set t.revoked = true, t.successorValue = null where t.sessionId = :s")
        .setParameter("s", s.getId())
        .executeUpdate();
    if (s.getKcUserSessionId() != null) {
      UserSessionModel us =
          ctx.session.sessions().getUserSession(ctx.realm, s.getKcUserSessionId());
      if (us != null) {
        try {
          // KC 26.8: internal API (keycloak-services). Ends the Keycloak user session the way
          // Keycloak's own logout does, so clients of that session are notified.
          AuthenticationManager.backchannelLogout(
              ctx.session,
              ctx.realm,
              us,
              ctx.session.getContext().getUri(),
              ctx.session.getContext().getConnection(),
              ctx.session.getContext().getHttpRequest().getHttpHeaders(),
              true);
        } catch (Exception e) {
          log.warn("Backchannel logout failed; removing the user session directly", e);
          ctx.session.sessions().removeUserSession(ctx.realm, us);
        }
      }
    }
    if (wasActive) {
      UserModel user = ctx.session.users().getUserById(ctx.realm, s.getUserId());
      if (user != null)
        new Events(ctx)
            .emit("session.revoked", sessionEvent(s, user), s.getOrganizationId(), s.getClientId());
    }
  }

  private Map<String, Object> sessionEvent(WosSessionEntity s, UserModel user) {
    Map<String, Object> j = sessionJson(s, user);
    if (j.get("organization_id") == null) j.remove("organization_id");
    return j;
  }

  /** Sessions of a user by creation time (active ones), for listSessions. */
  public io.phasetwo.keycloak.workos.core.Keyset.Source<WosSessionEntity> source(UserModel user) {
    return new io.phasetwo.keycloak.workos.core.Keyset.Source<>() {
      @Override
      public io.phasetwo.keycloak.workos.core.Keyset.Key cursor(String publicId) {
        WosSessionEntity s = find(publicId);
        return s == null
            ? null
            : new io.phasetwo.keycloak.workos.core.Keyset.Key(s.getCreatedAt(), s.getId());
      }

      @Override
      public List<io.phasetwo.keycloak.workos.core.Keyset.Row<WosSessionEntity>> fetch(
          io.phasetwo.keycloak.workos.core.Keyset.Key bound, boolean asc, int n) {
        java.util.Map<String, Object> p = new java.util.HashMap<>();
        p.put("r", ctx.realm.getId());
        p.put("u", user.getId());
        List<io.phasetwo.keycloak.workos.core.Keyset.Row<WosSessionEntity>> out =
            new java.util.ArrayList<>();
        for (Object[] r :
            io.phasetwo.keycloak.workos.core.Keyset.query(
                ctx.em,
                "select s from WosSessionEntity s",
                "s.realmId = :r and s.userId = :u and s.status = 'active'",
                "s.createdAt",
                "s.id",
                p,
                bound == null ? null : bound.t(),
                bound == null ? null : bound.id(),
                asc,
                n)) {
          WosSessionEntity s = (WosSessionEntity) r[0];
          out.add(
              new io.phasetwo.keycloak.workos.core.Keyset.Row<>(
                  s, new io.phasetwo.keycloak.workos.core.Keyset.Key(s.getCreatedAt(), s.getId())));
        }
        return out;
      }
    };
  }

  /** Ends every active session of a user (password reset). */
  public void revokeAllForUser(UserModel user) {
    ctx.em
        .createQuery(
            "select s from WosSessionEntity s where s.realmId = :r and s.userId = :u and s.status = 'active'",
            WosSessionEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("u", user.getId())
        .getResultList()
        .forEach(this::revoke);
    ctx.session
        .sessions()
        .getUserSessionsStream(ctx.realm, user)
        .toList()
        .forEach(us -> ctx.session.sessions().removeUserSession(ctx.realm, us));
  }

  public List<WosSessionEntity> activeForUser(UserModel user) {
    return ctx.em
        .createQuery(
            "select s from WosSessionEntity s where s.realmId = :r and s.userId = :u and s.status = 'active' order by s.createdAt desc",
            WosSessionEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("u", user.getId())
        .getResultList();
  }

  public Map<String, Object> sessionJson(WosSessionEntity s, UserModel user) {
    OrganizationModel org =
        s.getOrganizationId() == null
            ? null
            : dir.orgs().getOrganizationById(ctx.realm, s.getOrganizationId());
    return Json.obj()
        .with("object", "session")
        .with("id", s.getId())
        .with("user_id", dir.userId(user))
        .with("organization_id", org != null ? dir.orgId(org) : null)
        .with("status", s.getStatus())
        .with("auth_method", sessionAuthMethod(s.getAuthMethod()))
        .with("ip_address", s.getIpAddress())
        .with("user_agent", s.getUserAgent())
        .with("expires_at", Json.iso(s.getExpiresAt()))
        .with("ended_at", "active".equals(s.getStatus()) ? null : Json.iso(s.getUpdatedAt()))
        .with("created_at", Json.iso(s.getCreatedAt()))
        .with("updated_at", Json.iso(s.getUpdatedAt()))
        .withIf(s.getImpersonator() != null, "impersonator", () -> Json.read(s.getImpersonator()));
  }

  /** A session's auth_method in WorkOS's spelling: password, magic_auth, sso, passkey, oauth. */
  private static String sessionAuthMethod(String method) {
    if (method == null) return null;
    return switch (method) {
      case "Password" -> "password";
      case "MagicAuth" -> "magic_auth";
      case "SSO" -> "sso";
      case "Passkey" -> "passkey";
      default -> method.endsWith("OAuth") ? "oauth" : method.toLowerCase();
    };
  }

  private static WorkOSException invalidGrant(String d) {
    return WorkOSException.oauth(400, "invalid_grant", d);
  }
}
