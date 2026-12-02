package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosSessionEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.JwtTemplate;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.keycloak.crypto.Algorithm;
import org.keycloak.crypto.KeyStatus;
import org.keycloak.crypto.KeyUse;
import org.keycloak.crypto.KeyWrapper;
import org.keycloak.crypto.SignatureProvider;
import org.keycloak.jose.jwk.JWK;
import org.keycloak.jose.jwk.JWKBuilder;
import org.keycloak.jose.jws.JWSBuilder;

/**
 * Mints access tokens with WorkOS's claims, signed RS256 with the environment realm's active key, and
 * publishes the matching JWKS and discovery document.
 */
@lombok.extern.jbosslog.JBossLog
public final class Tokens {
  public static final int ACCESS_TOKEN_SECONDS = 300;
  private final Ctx ctx;

  public Tokens(Ctx ctx) {
    this.ctx = ctx;
  }

  public record Claims(
      String sub,
      String sid,
      String orgId,
      List<String> roles,
      List<String> permissions,
      long authTime,
      Map<String, Object> act) {}

  public String mint(String clientId, Claims c) {
    long iat = ctx.now() / 1000;
    Json.Obj claims =
        Json.obj()
            .with("iss", ctx.issuer(clientId))
            .with("sub", c.sub())
            .with("sid", c.sid())
            .with("jti", Ids.ulid());
    if (c.orgId() != null) {
      // `role` is the first role by priority, `roles` all of them, `permissions` their union (as
      // WorkOS issues them)
      claims
          .with("org_id", c.orgId())
          .with("role", c.roles().get(0))
          .with("roles", c.roles())
          .with("permissions", c.permissions());
    }
    // impersonation (admin UI P2): the team member acting, as RFC 8693's act claim
    if (c.act() != null) claims.with("act", c.act());
    claims
        .with("client_id", clientId)
        .with("aud", clientId)
        .with("auth_time", c.authTime())
        .with("iat", iat)
        .with("exp", iat + lifetimeSeconds(clientId));
    // the environment's JWT template (P2): extra claims, never over the token's own
    Map<String, Object> extra = templateClaims(clientId, c.sub(), c.orgId());
    if (!extra.isEmpty()) JwtTemplate.merge(claims, extra);
    KeyWrapper key = ctx.session.keys().getActiveKey(ctx.realm, KeyUse.SIG, Algorithm.RS256);
    SignatureProvider sp = ctx.session.getProvider(SignatureProvider.class, Algorithm.RS256);
    return new JWSBuilder().type("JWT").kid(key.getKid()).jsonContent(claims).sign(sp.signer(key));
  }

  /**
   * The JWT template rendered for this user, organization and application; empty when the
   * environment has none. A template that cannot be rendered adds nothing (it was validated when
   * saved).
   */
  public Map<String, Object> templateClaims(
      String clientId, String userPublicId, String orgPublicId) {
    String template = ctx.realm.getAttribute(JwtTemplate.ATTR);
    if (template == null || template.isBlank()) return Map.of();
    try {
      return JwtTemplate.render(
          JwtTemplate.parse(template), variables(clientId, userPublicId, orgPublicId));
    } catch (RuntimeException e) {
      log.warnf("JWT template of %s not applied: %s", ctx.realm.getName(), e.getMessage());
      return Map.of();
    }
  }

  /** The template's variables: the WorkOS objects of the user, organization, membership, application. */
  public Map<String, Object> variables(String clientId, String userPublicId, String orgPublicId) {
    Directory dir = new Directory(ctx);
    Map<String, Object> vars = new java.util.LinkedHashMap<>();
    var user = userPublicId == null ? null : dir.userByPublicId(userPublicId);
    if (user != null) vars.put("user", dir.userJson(user));
    var org = orgPublicId == null ? null : dir.orgByPublicId(orgPublicId);
    if (org != null) {
      vars.put("organization", dir.orgJson(org));
      if (user != null) vars.put("organization_membership", dir.membershipJson(org, user));
    }
    var client = clientId == null ? null : new Clients(ctx).find(clientId);
    vars.put(
        "application",
        Json.obj()
            .with("client_id", clientId)
            .with("name", client == null ? null : client.getName()));
    return vars;
  }

  /**
   * The application's access-token duration (Keycloak client attribute {@code
   * access.token.lifespan}), else the environment's.
   */
  public long lifetimeSeconds(String clientId) {
    Long own = Clients.seconds(new Clients(ctx).find(clientId), Clients.ACCESS_TOKEN_LIFESPAN);
    return own != null ? own : lifetimeSeconds();
  }

  /** The environment's access-token duration (WorkOS dashboard setting); default 300 s. */
  public long lifetimeSeconds() {
    String v = ctx.realm.getAttribute(WorkOS.CONFIG_ACCESS_TOKEN_SECONDS);
    return v == null ? ACCESS_TOKEN_SECONDS : Long.parseLong(v);
  }

  /** RS256 signing keys of this realm that can still verify tokens (active and passive). */
  public Map<String, Object> jwks() {
    List<Map<String, Object>> keys = new ArrayList<>();
    ctx.session
        .keys()
        .getKeysStream(ctx.realm)
        .filter(k -> k.getUse() == KeyUse.SIG && Algorithm.RS256.equals(k.getAlgorithmOrDefault()))
        .filter(k -> k.getStatus() == KeyStatus.ACTIVE || k.getStatus() == KeyStatus.PASSIVE)
        .forEach(
            k -> {
              JWK jwk =
                  JWKBuilder.create()
                      .kid(k.getKid())
                      .algorithm(Algorithm.RS256)
                      .rsa((PublicKey) k.getPublicKey(), KeyUse.SIG);
              @SuppressWarnings("unchecked")
              Map<String, Object> m = Json.MAPPER.convertValue(jwk, Map.class);
              m.values().removeIf(java.util.Objects::isNull);
              m.remove("x5c");
              m.remove("x5t");
              m.remove("x5t#S256");
              keys.add(m);
            });
    return Json.obj().with("keys", keys);
  }

  public Map<String, Object> discovery(String clientId) {
    return Json.obj()
        .with("issuer", ctx.issuer(clientId))
        .with("authorization_endpoint", ctx.origin() + "/user_management/authorize")
        .with("token_endpoint", ctx.origin() + "/user_management/authenticate")
        .with("response_types_supported", List.of("code"))
        .with("jwks_uri", ctx.origin() + "/sso/jwks/" + clientId);
  }

  public static Claims claimsFor(
      WosSessionEntity s,
      String userPublicId,
      String orgPublicId,
      List<String> roles,
      List<String> perms) {
    Map<String, Object> act = null;
    if (s.getImpersonator() != null) {
      Map<String, Object> who = Json.read(s.getImpersonator());
      act = Json.obj().with("sub", who.get("email")).with("reason", who.get("reason"));
    }
    return new Claims(userPublicId, s.getId(), orgPublicId, roles, perms, s.getAuthTime(), act);
  }
}
