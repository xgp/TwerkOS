package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosSessionEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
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
 * Mints WorkOS-shaped access tokens, signed RS256 with the environment realm's active key, and
 * publishes the matching JWKS and discovery document.
 */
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
      long authTime) {}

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
      // captured from real WorkOS)
      claims
          .with("org_id", c.orgId())
          .with("role", c.roles().get(0))
          .with("roles", c.roles())
          .with("permissions", c.permissions());
    }
    claims
        .with("client_id", clientId)
        .with("aud", clientId)
        .with("auth_time", c.authTime())
        .with("iat", iat)
        .with("exp", iat + lifetimeSeconds(clientId));
    KeyWrapper key = ctx.session.keys().getActiveKey(ctx.realm, KeyUse.SIG, Algorithm.RS256);
    SignatureProvider sp = ctx.session.getProvider(SignatureProvider.class, Algorithm.RS256);
    return new JWSBuilder().type("JWT").kid(key.getKid()).jsonContent(claims).sign(sp.signer(key));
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
    return new Claims(userPublicId, s.getId(), orgPublicId, roles, perms, s.getAuthTime());
  }
}
