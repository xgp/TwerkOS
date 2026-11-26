package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthCodeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosSsoTokenEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.persistence.LockModeType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.keycloak.models.FederatedIdentityModel;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.UserModel;

/**
 * The standalone SSO API's token and profile endpoints (NS-15). {@code /sso/authorize} is the hosted
 * bridge with flow "sso" (see {@link Hosted}); its code is redeemed here for a profile and an
 * opaque access token that {@code /sso/profile} answers for ten minutes.
 */
public final class SsoApi {
  public static final long TOKEN_MS = 10 * 60_000;
  private final Ctx ctx;
  private final Directory dir;

  public SsoApi(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
  }

  public Map<String, Object> token(Map<String, Object> b, String bearer) {
    List<String[]> errs = new ArrayList<>();
    boolean pkce = b.get("code_verifier") != null;
    if (!(b.get("client_id") instanceof String))
      errs.add(new String[] {"client_id", "client_id must be a string"});
    if (!pkce && !(b.get("client_secret") instanceof String) && bearer == null)
      errs.add(new String[] {"client_secret", "client_secret must be a string"});
    if (!(b.get("code") instanceof String))
      errs.add(new String[] {"code", "code must be a string"});
    if (!(b.get("grant_type") instanceof String))
      errs.add(new String[] {"grant_type", "grant_type must be a string"});
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    String clientId = (String) b.get("client_id"), code = (String) b.get("code");
    if (new Clients(ctx).find(clientId) == null)
      throw WorkOSException.oauth(400, "invalid_client", "Invalid client ID.");
    String secret = b.get("client_secret") instanceof String s ? s : bearer;
    boolean confidential = secret != null && new ApiKeys(ctx).valid(secret);
    if (secret != null && !confidential)
      throw WorkOSException.oauth(400, "invalid_client", "Invalid client secret.");
    if (!"authorization_code".equals(b.get("grant_type")))
      throw WorkOSException.oauth(
          400, "unsupported_grant_type", "grant_type must be authorization_code.");
    WorkOSException bad =
        WorkOSException.oauth(
            400, "invalid_grant", "The code '" + code + "' has expired or is invalid.");
    WosAuthCodeEntity c =
        ctx.em.find(WosAuthCodeEntity.class, Ids.sha256(code), LockModeType.PESSIMISTIC_WRITE);
    // only a code of the SSO API, of this environment and client; an AuthKit code is not one
    if (c == null
        || !c.getRealmId().equals(ctx.realm.getId())
        || !c.getClientId().equals(clientId)
        || !Hosted.FLOW_SSO.equals(c.getFlow())) throw bad;
    if (c.getUsedAt() != null || c.getExpiresAt() < ctx.now()) throw bad;
    if (c.getCodeChallenge() != null) {
      if (!(b.get("code_verifier") instanceof String v)
          || !Ids.safeEquals(Ids.s256(v), c.getCodeChallenge())) throw bad;
    } else if (!confidential) {
      throw WorkOSException.oauth(400, "invalid_client", "Invalid client secret.");
    }
    UserModel user = ctx.session.users().getUserById(ctx.realm, c.getUserId());
    IdentityProviderModel idp =
        c.getIdpAlias() == null
            ? null
            : ctx.session.identityProviders().getByAlias(c.getIdpAlias());
    if (user == null || !user.isEnabled() || idp == null) throw bad;
    c.setUsedAt(ctx.now());
    Map<String, Object> profile = profile(user, idp);
    String token = Ids.secret(32);
    WosSsoTokenEntity t = new WosSsoTokenEntity();
    t.setTokenHash(Ids.sha256(token));
    t.setRealmId(ctx.realm.getId());
    t.setProfile(Json.write(profile));
    t.setCreatedAt(ctx.now());
    t.setExpiresAt(ctx.now() + TOKEN_MS);
    ctx.em.persist(t);
    ctx.em.flush();
    return Json.obj()
        .with("token_type", "Bearer")
        .with("access_token", token)
        .with("expires_in", TOKEN_MS / 1000)
        .with("profile", profile);
  }

  public Map<String, Object> profile(String accessToken) {
    WosSsoTokenEntity t =
        accessToken == null || accessToken.isBlank()
            ? null
            : ctx.em.find(WosSsoTokenEntity.class, Ids.sha256(accessToken));
    if (t == null || !ctx.realm.getId().equals(t.getRealmId()) || t.getExpiresAt() < ctx.now())
      throw WorkOSException.unauthorized();
    return Json.read(t.getProfile());
  }

  /**
   * The profile of a user as their connection presented them. {@code raw_attributes} are the
   * attributes Keycloak's identity-provider mappers kept from the brokered identity (NS-15): the
   * IdP's subject and username, and the user's mapped attributes other than this extension's own.
   */
  private Map<String, Object> profile(UserModel user, IdentityProviderModel idp) {
    FederatedIdentityModel fed =
        ctx.session.users().getFederatedIdentity(ctx.realm, user, idp.getAlias());
    String idpId = fed == null ? user.getId() : fed.getUserId();
    OrganizationModel o = dir.ownerOrg(idp);
    Map<String, Object> raw = new LinkedHashMap<>();
    raw.put("id", idpId);
    if (fed != null && fed.getUserName() != null) raw.put("username", fed.getUserName());
    raw.put("email", user.getEmail());
    if (user.getFirstName() != null) raw.put("first_name", user.getFirstName());
    if (user.getLastName() != null) raw.put("last_name", user.getLastName());
    user.getAttributes()
        .forEach(
            (k, v) -> {
              if (k.startsWith("workos.")
                  || k.startsWith("org.ro.")
                  || List.of("email", "firstName", "lastName", "username", "locale").contains(k)
                  || v.isEmpty()) return;
              raw.put(k, v.size() == 1 ? v.get(0) : v);
            });
    String first = user.getFirstName(), last = user.getLastName();
    return Json.obj()
        .with("object", "profile")
        .with("id", dir.idFor("profile", idp.getAlias() + ":" + idpId, "prof"))
        .with("connection_id", dir.connectionId(idp))
        .with("connection_type", dir.connectionType(idp))
        .with("organization_id", o == null ? null : dir.orgId(o))
        .with("email", user.getEmail())
        .with("first_name", first)
        .with("last_name", last)
        .with(
            "name",
            first == null && last == null
                ? null
                : String.join(
                    " ", java.util.stream.Stream.of(first, last).filter(Objects::nonNull).toList()))
        .with("idp_id", idpId)
        .with("role", null)
        .with("roles", List.of())
        .with("groups", List.of())
        .with("custom_attributes", Map.of())
        .with("raw_attributes", raw);
  }
}
