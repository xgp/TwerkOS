package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Clients;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Events;
import io.phasetwo.keycloak.workos.core.Factors;
import io.phasetwo.keycloak.workos.core.Headless;
import io.phasetwo.keycloak.workos.core.Hosted;
import io.phasetwo.keycloak.workos.core.Mail;
import io.phasetwo.keycloak.workos.core.Members;
import io.phasetwo.keycloak.workos.core.OneTimeCodes;
import io.phasetwo.keycloak.workos.core.Orgs;
import io.phasetwo.keycloak.workos.core.Pages;
import io.phasetwo.keycloak.workos.core.Roles;
import io.phasetwo.keycloak.workos.core.Sessions;
import io.phasetwo.keycloak.workos.core.SsoApi;
import io.phasetwo.keycloak.workos.core.Tokens;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosChallengeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOneTimeCodeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPasswordResetEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosSessionEntity;
import io.phasetwo.keycloak.workos.routing.WorkOSRootPathFilter;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.ModelException;
import org.keycloak.models.UserCredentialModel;
import org.keycloak.models.UserModel;
import org.keycloak.policy.PasswordPolicyManagerProvider;
import org.keycloak.policy.PolicyError;

/**
 * The WorkOS-shaped API of one environment, served at {@code /realms/{realm}/workos/...} and reached
 * from root paths through {@link WorkOSRootPathFilter}. The supported operations are listed in
 * docs/supported-operations.md; any other path under a WorkOS root answers 501 unsupported_operation.
 */
public class WorkOSRoot {
  private final KeycloakSession session;
  private final Ctx ctx;
  private final HttpHeaders headers;
  private final UriInfo uriInfo;
  private final Api api;

  public WorkOSRoot(KeycloakSession session) {
    this.session = session;
    this.ctx = new Ctx(session);
    this.api = new Api(session, ctx);
    // Sub-resources returned by a realm resource provider get no @Context field injection.
    this.headers = session.getContext().getRequestHeaders();
    this.uriInfo = session.getContext().getUri();
  }

  // ------------------------------------------------------------------ guards

  /** Requests must arrive on the environment's own hostname: no cross-environment access by path. */
  private void requireHost() {
    String bound = ctx.realm.getAttribute(WorkOSRootPathFilter.HOST_ATTRIBUTE);
    String host = session.getContext().getUri().getRequestUri().getHost();
    if (bound == null || host == null || !bound.equalsIgnoreCase(host))
      throw new WorkOSException(404, Json.obj().with("message", "Not Found"));
  }

  private void requireKey() {
    requireHost();
    if (!new ApiKeys(ctx).valid(ApiKeys.bearer(headers.getHeaderString(HttpHeaders.AUTHORIZATION))))
      throw WorkOSException.unauthorized();
  }

  private Response api(int status, java.util.function.Supplier<Object> op) {
    return Respond.json(
        status,
        () -> {
          requireKey();
          return op.get();
        });
  }

  private Response pub(java.util.function.Supplier<Object> op) {
    return Respond.ok(
        () -> {
          requireHost();
          return op.get();
        });
  }

  private static String str(Map<String, Object> m, String k) {
    Object v = m.get(k);
    return v == null ? null : String.valueOf(v);
  }

  private Map<String, Object> body(String raw) {
    String ct = headers.getHeaderString(HttpHeaders.CONTENT_TYPE);
    if (ct != null && ct.toLowerCase().startsWith("application/x-www-form-urlencoded")) {
      Map<String, Object> m = new LinkedHashMap<>();
      for (String pair : raw == null ? new String[0] : raw.split("&")) {
        if (pair.isEmpty()) continue;
        String[] kv = pair.split("=", 2);
        m.put(
            java.net.URLDecoder.decode(kv[0], java.nio.charset.StandardCharsets.UTF_8),
            kv.length > 1
                ? java.net.URLDecoder.decode(kv[1], java.nio.charset.StandardCharsets.UTF_8)
                : "");
      }
      return m;
    }
    return Json.read(raw);
  }

  // ------------------------------------------------------------------ hosted sign-in

  @GET
  @Path("user_management/authorize")
  public Response authorize(
      @CookieParam(Hosted.INTENT_COOKIE) String intent,
      @CookieParam(Hosted.INVITATION_COOKIE) String invitation) {
    return Respond.ok(
        () -> {
          requireHost();
          return new Hosted(ctx).authorize(uriInfo.getQueryParameters(), intent, invitation, null);
        });
  }

  /** Where invitation emails point (accept_invitation_url): remembers the token, then restarts sign-in in the application. */
  @GET
  @Path("user_management/invite")
  public Response invite(
      @QueryParam("invitation_token") String token, @QueryParam("client_id") String clientId) {
    return Respond.ok(
        () -> {
          requireHost();
          return new Hosted(ctx).invite(token, clientId);
        });
  }

  @GET
  @Path("user_management/organization_intent/{id}")
  public Response organizationIntent(@PathParam("id") String id) {
    return Respond.ok(
        () -> {
          requireHost();
          return new Hosted(ctx).organizationIntent(id);
        });
  }

  @GET
  @Path("fresh")
  public Response fresh(@QueryParam("r") String r, @QueryParam("next") String next) {
    return Respond.ok(
        () -> {
          requireHost();
          return new Hosted(ctx).fresh(r, next);
        });
  }

  @GET
  @Path("callback")
  public Response callback() {
    return Respond.ok(
        () -> {
          requireHost();
          return new Hosted(ctx).callback(uriInfo.getQueryParameters());
        });
  }

  @POST
  @Path("callback/organization")
  @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
  public Response chooseOrganization(MultivaluedMap<String, String> form) {
    return Respond.ok(
        () -> {
          requireHost();
          return new Hosted(ctx).chooseOrganization(form);
        });
  }

  @GET
  @Path("sso/jwks/{clientId}")
  public Response jwks(@PathParam("clientId") String clientId) {
    return pub(
        () -> {
          if (new Clients(ctx).find(clientId) == null) throw appNotFound(clientId);
          return new Tokens(ctx).jwks();
        });
  }

  @GET
  @Path("user_management/{clientId}/.well-known/openid-configuration")
  public Response discovery(@PathParam("clientId") String clientId) {
    return pub(
        () -> {
          if (new Clients(ctx).find(clientId) == null) throw appNotFound(clientId);
          return new Tokens(ctx).discovery(clientId);
        });
  }

  /** 200 with an empty body, as real WorkOS answers deletes of users and memberships (captured). Keycloak wants a media type on it. */
  private static Response EMPTY_OK() {
    return Response.ok("", MediaType.TEXT_PLAIN_TYPE).build();
  }

  private static WorkOSException appNotFound(String id) {
    return new WorkOSException(
        404,
        Json.obj()
            .with("message", "Application not found: '" + id + "'.")
            .with("code", "entity_not_found")
            .with("entity_id", id));
  }

  @GET
  @Path("user_management/sessions/logout")
  public Response logout(
      @QueryParam("session_id") String sessionId, @QueryParam("return_to") String returnTo) {
    return Respond.ok(
        () -> {
          requireHost();
          Sessions sessions = new Sessions(ctx);
          WosSessionEntity s = sessions.find(sessionId);
          if (s == null) return Response.ok("", MediaType.TEXT_PLAIN_TYPE).build();
          ClientModel client = new Clients(ctx).find(s.getClientId());
          sessions.revoke(s);
          if (returnTo != null) {
            if (client == null || !new Clients(ctx).logoutAllowed(client, returnTo))
              return Pages.error(
                  400,
                  "return_to_invalid",
                  "The return_to URL is not registered for this application. You have been signed out.");
            return Response.status(302).location(URI.create(returnTo)).build();
          }
          List<String> defaults = client == null ? List.of() : new Clients(ctx).logoutUris(client);
          return defaults.isEmpty()
              ? Pages.signedOut()
              : Response.status(302).location(URI.create(defaults.get(0))).build();
        });
  }

  // ------------------------------------------------------------------ authenticate

  private static final Set<String> PUBLIC_GRANTS = Set.of("authorization_code", "refresh_token");
  private static final Set<String> KNOWN_UNSUPPORTED =
      Set.of(
          "urn:ietf:params:oauth:grant-type:device_code",
          "urn:workos:oauth:grant-type:radar-sms:code",
          "urn:workos:oauth:grant-type:radar-email:code",
          "urn:workos:oauth:grant-type:email-completion");

  @POST
  @Path("user_management/authenticate")
  @Consumes(MediaType.WILDCARD)
  public Response authenticate(String raw) {
    return Respond.ok(
        () -> {
          requireHost();
          Map<String, Object> b = body(raw);
          String grant = str(b, "grant_type");
          String clientId = str(b, "client_id");
          ClientModel client = new Clients(ctx).find(clientId);
          if (client == null)
            throw WorkOSException.oauth(400, "invalid_client", "Invalid client ID.");
          ApiKeys keys = new ApiKeys(ctx);
          String secret = str(b, "client_secret");
          String bearer = ApiKeys.bearer(headers.getHeaderString(HttpHeaders.AUTHORIZATION));
          boolean confidential = false;
          if (secret != null) {
            if (!keys.valid(secret))
              throw WorkOSException.oauth(400, "invalid_client", "Invalid client secret.");
            confidential = true;
          } else if (bearer != null) {
            if (!keys.valid(bearer))
              throw WorkOSException.oauth(400, "invalid_client", "Invalid client secret.");
            confidential = true;
          }
          if (!PUBLIC_GRANTS.contains(grant) && !confidential)
            throw WorkOSException.oauth(400, "invalid_client", "Invalid client secret.");
          String invitation = str(b, "invitation_token");
          String ip = confidential ? str(b, "ip_address") : null;
          String ua =
              confidential ? str(b, "user_agent") : headers.getHeaderString(HttpHeaders.USER_AGENT);
          Headless.Caller caller =
              new Headless.Caller(
                  clientId, ip, ua, new CallerConnection(session.getContext().getConnection(), ip));
          if (grant == null) throw WorkOSException.invalidRequest("Missing grant_type.");
          return switch (grant) {
            case "authorization_code" ->
                new Hosted(ctx)
                    .exchange(
                        clientId,
                        confidential,
                        str(b, "code"),
                        str(b, "code_verifier"),
                        ip,
                        ua,
                        invitation);
            case "refresh_token" ->
                new Sessions(ctx)
                    .refresh(clientId, str(b, "refresh_token"), str(b, "organization_id"));
            case "password" ->
                new Headless(ctx).password(caller, str(b, "email"), str(b, "password"), invitation);
            case "urn:workos:oauth:grant-type:magic-auth:code" ->
                new Headless(ctx).magicAuth(caller, str(b, "email"), str(b, "code"), invitation);
            case "urn:workos:oauth:grant-type:email-verification:code" ->
                new Headless(ctx)
                    .emailVerification(
                        caller, str(b, "pending_authentication_token"), str(b, "code"));
            case "urn:workos:oauth:grant-type:mfa-totp" ->
                new Headless(ctx)
                    .totp(
                        caller,
                        str(b, "pending_authentication_token"),
                        str(b, "authentication_challenge_id"),
                        str(b, "code"));
            case "urn:workos:oauth:grant-type:organization-selection" ->
                new Headless(ctx)
                    .organizationSelection(
                        caller, str(b, "pending_authentication_token"), str(b, "organization_id"));
            default -> {
              if (KNOWN_UNSUPPORTED.contains(grant))
                throw WorkOSException.invalidRequest(
                    "grant_type '" + grant + "' is not supported by this server.");
              throw new WorkOSException(
                  422,
                  Json.obj()
                      .with("message", "Validation failed")
                      .with("code", "invalid_request_parameters")
                      .with(
                          "errors",
                          List.of(
                              Json.obj()
                                  .with("code", "grant_type_required")
                                  .with(
                                      "message",
                                      "grant_type must be one of the supported grant types."))));
            }
          };
        });
  }

  // ------------------------------------------------------------------ sessions

  @POST
  @Path("user_management/sessions/revoke")
  @Consumes(MediaType.WILDCARD)
  public Response revoke(String raw) {
    return api(
        200,
        () -> {
          String id = str(body(raw), "session_id");
          Sessions sessions = new Sessions(ctx);
          WosSessionEntity s = sessions.find(id);
          if (s == null) throw WorkOSException.notFound("Session", id);
          sessions.revoke(s);
          return Json.obj();
        });
  }

  @GET
  @Path("user_management/users/{id}/sessions")
  public Response listSessions(
      @PathParam("id") String id,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api(
        200,
        () -> {
          UserModel u = new Directory(ctx).requireUser(id);
          Sessions sessions = new Sessions(ctx);
          return Keyset.page(
              sessions.source(u), s -> sessions.sessionJson(s, u), limit, before, after, order);
        });
  }

  // ------------------------------------------------------------------ users

  @GET
  @Path("user_management/users/{id}")
  public Response getUser(@PathParam("id") String id) {
    return api(
        200,
        () -> {
          Directory d = new Directory(ctx);
          return d.userJson(d.requireUser(id));
        });
  }

  @GET
  @Path("user_management/users")
  public Response listUsers(
      @QueryParam("email") String email,
      @QueryParam("organization_id") String orgId,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api(
        200,
        () -> {
          Directory d = new Directory(ctx);
          return Keyset.page(
              new Users(ctx).source(email, orgId == null ? null : d.requireOrg(orgId)),
              d::userJson,
              limit,
              before,
              after,
              order);
        });
  }

  @POST
  @Path("user_management/users")
  @Consumes(MediaType.WILDCARD)
  public Response createUser(String raw) {
    return api(
        201,
        () -> {
          Map<String, Object> b = body(raw);
          String email = str(b, "email");
          if (email == null || email.isBlank() || !email.contains("@"))
            throw new WorkOSException(
                422,
                Json.obj()
                    .with("message", "Validation failed")
                    .with("code", "invalid_request_parameters")
                    .with(
                        "errors",
                        List.of(
                            Json.obj().with("field", "email").with("code", "email is required"))));
          email = email.trim().toLowerCase();
          Directory d = new Directory(ctx);
          if (d.userByEmail(email) != null
              || session.users().getUserByUsername(ctx.realm, email) != null)
            // as real WorkOS (captures/workos-real/authenticated/create-user-errors.json): 400,
            // nested email_not_available
            throw new WorkOSException(
                400,
                Json.obj()
                    .with("message", "Could not create user.")
                    .with("code", "user_creation_error")
                    .with(
                        "errors",
                        List.of(
                            Json.obj()
                                .with("code", "email_not_available")
                                .with("message", "This email is not available."))));
          String password = str(b, "password");
          if (password != null) {
            PolicyError pe =
                session.getProvider(PasswordPolicyManagerProvider.class).validate(email, password);
            if (pe != null)
              throw passwordError(
                  "password_strength_error", "Password does not meet strength requirements.", pe);
          }
          Map<String, String> metadata = Directory.metadataIn(b.get("metadata"), true);
          if (str(b, "external_id") != null && d.userByExternalId(str(b, "external_id")) != null)
            throw WorkOSException.coded(
                400,
                "external_id_already_used",
                "The external_id provided has already been assigned to another user.");
          UserModel u = session.users().addUser(ctx.realm, email);
          u.setEmail(email);
          u.setEnabled(true);
          u.setEmailVerified(Boolean.TRUE.equals(b.get("email_verified")));
          if (str(b, "first_name") != null) u.setFirstName(str(b, "first_name"));
          if (str(b, "last_name") != null) u.setLastName(str(b, "last_name"));
          if (str(b, "external_id") != null)
            u.setSingleAttribute(Directory.EXTERNAL_ID_ATTR, str(b, "external_id"));
          if (metadata != null)
            metadata.forEach(
                (k, v) -> {
                  if (v != null) u.setSingleAttribute(Directory.METADATA_PREFIX + k, v);
                });
          if (password != null) {
            try {
              u.credentialManager().updateCredential(UserCredentialModel.password(password, false));
            } catch (ModelException e) {
              throw new WorkOSException(
                  400,
                  Json.obj()
                      .with("code", "password_strength_error")
                      .with("message", "Password does not meet strength requirements.")
                      .with(
                          "errors",
                          List.of(
                              Json.obj()
                                  .with("code", "password_too_weak")
                                  .with("message", e.getMessage()))));
            }
          }
          d.userId(u);
          new Events(ctx).emit("user.created", d.userJson(u));
          return d.userJson(u);
        });
  }

  @PUT
  @Path("user_management/users/{id}")
  @Consumes(MediaType.WILDCARD)
  public Response updateUser(@PathParam("id") String id, String raw) {
    return api.write(
        200, raw, () -> new Users(ctx).update(new Directory(ctx).requireUser(id), api.body(raw)));
  }

  @DELETE
  @Path("user_management/users/{id}")
  public Response deleteUser(@PathParam("id") String id) {
    return api.write(
        200,
        null,
        () -> {
          new Users(ctx).delete(new Directory(ctx).requireUser(id));
          return EMPTY_OK();
        });
  }

  @GET
  @Path("user_management/users/external_id/{externalId}")
  public Response getUserByExternalId(@PathParam("externalId") String externalId) {
    return api.read(
        () -> {
          Directory d = new Directory(ctx);
          UserModel u = d.userByExternalId(externalId);
          if (u == null) throw WorkOSException.notFound("User", externalId);
          return d.userJson(u);
        });
  }

  private static WorkOSException passwordError(String code, String message, PolicyError pe) {
    return Users.passwordError(code, message, pe);
  }

  // ------------------------------------------------------------------ magic auth, email
  // verification, password reset

  @POST
  @Path("user_management/magic_auth")
  @Consumes(MediaType.WILDCARD)
  public Response createMagicAuth(String raw) {
    return api(
        201,
        () -> {
          Map<String, Object> b = body(raw);
          return new Headless(ctx).createMagicAuth(str(b, "email"), str(b, "invitation_token"));
        });
  }

  @GET
  @Path("user_management/magic_auth/{id}")
  public Response getMagicAuth(@PathParam("id") String id) {
    return api(
        200,
        () -> {
          OneTimeCodes c = new OneTimeCodes(ctx);
          WosOneTimeCodeEntity e = c.find(id, OneTimeCodes.MAGIC_AUTH);
          return c.magicAuthJson(
              e, new Directory(ctx), session.users().getUserById(ctx.realm, e.getUserId()));
        });
  }

  @GET
  @Path("user_management/email_verification/{id}")
  public Response getEmailVerification(@PathParam("id") String id) {
    return api(
        200,
        () -> {
          OneTimeCodes c = new OneTimeCodes(ctx);
          WosOneTimeCodeEntity e = c.find(id, OneTimeCodes.EMAIL_VERIFICATION);
          return c.emailVerificationJson(
              e, new Directory(ctx), session.users().getUserById(ctx.realm, e.getUserId()));
        });
  }

  @POST
  @Path("user_management/users/{id}/email_verification/send")
  @Consumes(MediaType.WILDCARD)
  public Response sendVerification(@PathParam("id") String id) {
    return api(
        201,
        () -> {
          Directory d = new Directory(ctx);
          UserModel u = d.requireUser(id);
          if (u.isEmailVerified())
            throw WorkOSException.coded(
                400, "email_already_verified", "The email address is already verified.");
          new OneTimeCodes(ctx).issue(u, OneTimeCodes.EMAIL_VERIFICATION);
          return Json.obj().with("user", d.userJson(u));
        });
  }

  @POST
  @Path("user_management/users/{id}/email_verification/confirm")
  @Consumes(MediaType.WILDCARD)
  public Response confirmVerification(@PathParam("id") String id, String raw) {
    return api(
        200,
        () -> {
          Directory d = new Directory(ctx);
          UserModel u = d.requireUser(id);
          new OneTimeCodes(ctx).verify(u, OneTimeCodes.EMAIL_VERIFICATION, str(body(raw), "code"));
          u.setEmailVerified(true);
          return Json.obj().with("user", d.userJson(u));
        });
  }

  @POST
  @Path("user_management/password_reset")
  @Consumes(MediaType.WILDCARD)
  public Response createPasswordReset(String raw) {
    return api(
        201,
        () -> {
          String email = str(body(raw), "email");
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
          e.setExpiresAt(ctx.now() + 15 * 60_000);
          ctx.em.persist(e);
          String base = ctx.realm.getAttribute("workos.password_reset_url");
          String url =
              base == null ? null : base + (base.contains("?") ? "&" : "?") + "token=" + token;
          new Mail(ctx)
              .send(
                  u,
                  "Reset your password",
                  "Reset your password"
                      + (url != null ? " at " + url : " with this token: " + token)
                      + " (valid for 15 minutes).");
          return passwordResetJson(e, d, u)
              .with("password_reset_token", token)
              .with("password_reset_url", url);
        });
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

  @GET
  @Path("user_management/password_reset/{id}")
  public Response getPasswordReset(@PathParam("id") String id) {
    return api(
        200,
        () -> {
          WosPasswordResetEntity e = ctx.em.find(WosPasswordResetEntity.class, id);
          if (e == null || !e.getRealmId().equals(ctx.realm.getId()))
            throw WorkOSException.notFound("PasswordReset", id);
          return passwordResetJson(
              e, new Directory(ctx), session.users().getUserById(ctx.realm, e.getUserId()));
        });
  }

  @POST
  @Path("user_management/password_reset/confirm")
  @Consumes(MediaType.WILDCARD)
  public Response resetPassword(String raw) {
    return api(
        200,
        () -> {
          Map<String, Object> b = body(raw);
          String token = str(b, "token"), pw = str(b, "new_password");
          if (token == null || pw == null)
            throw WorkOSException.invalidRequest("token and new_password are required.");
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
          UserModel u = session.users().getUserById(ctx.realm, e.getUserId());
          if (u == null) throw WorkOSException.notFound("User", e.getEmail());
          PolicyError pe =
              session.getProvider(PasswordPolicyManagerProvider.class).validate(ctx.realm, u, pw);
          if (pe != null)
            throw passwordError(
                "password_reset_error", "Password does not meet strength requirements.", pe);
          try {
            u.credentialManager().updateCredential(UserCredentialModel.password(pw, false));
          } catch (ModelException ex) {
            throw new WorkOSException(
                400,
                Json.obj().with("code", "password_reset_error").with("message", ex.getMessage()));
          }
          e.setUsedAt(ctx.now());
          u.setEmailVerified(true);
          new Sessions(ctx).revokeAllForUser(u);
          Directory d = new Directory(ctx);
          d.touchUser(u);
          return Json.obj().with("user", d.userJson(u));
        });
  }

  // ------------------------------------------------------------------ MFA

  @POST
  @Path("user_management/users/{id}/auth_factors")
  @Consumes(MediaType.WILDCARD)
  public Response enrollFactor(@PathParam("id") String id, String raw) {
    return api(
        201,
        () -> {
          Map<String, Object> b = body(raw);
          if (!"totp".equals(str(b, "type")))
            throw new WorkOSException(
                422,
                Json.obj()
                    .with("message", "Only type 'totp' is supported by this server.")
                    .with("code", "invalid_request_parameters"));
          UserModel u = new Directory(ctx).requireUser(id);
          return new Factors(ctx).enroll(u, str(b, "totp_issuer"), str(b, "totp_user"));
        });
  }

  @GET
  @Path("user_management/users/{id}/auth_factors")
  public Response listFactors(
      @PathParam("id") String id,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api(
        200,
        () -> {
          UserModel u = new Directory(ctx).requireUser(id);
          Factors f = new Factors(ctx);
          return Keyset.page(
              Keyset.of(
                  f.verified(u).stream()
                      .map(
                          x ->
                              new Keyset.Row<>(
                                  x,
                                  new Keyset.Key(
                                      x.getCreatedAt() == null ? 0 : x.getCreatedAt(), x.getId())))
                      .toList()),
              x -> f.factorJson(x, false),
              limit,
              before,
              after,
              order);
        });
  }

  @GET
  @Path("auth/factors/{id}")
  public Response getFactor(@PathParam("id") String id) {
    return api(
        200,
        () -> {
          Factors f = new Factors(ctx);
          return f.factorJson(f.find(id), false);
        });
  }

  @DELETE
  @Path("auth/factors/{id}")
  public Response deleteFactor(@PathParam("id") String id) {
    return api(
        200,
        () -> {
          Factors f = new Factors(ctx);
          f.delete(f.find(id));
          return Json.obj();
        });
  }

  @POST
  @Path("auth/factors/{id}/challenge")
  @Consumes(MediaType.WILDCARD)
  public Response challengeFactor(@PathParam("id") String id) {
    return api(
        201,
        () -> {
          Factors f = new Factors(ctx);
          return f.challengeJson(f.challenge(f.find(id)));
        });
  }

  @POST
  @Path("auth/challenges/{id}/verify")
  @Consumes(MediaType.WILDCARD)
  public Response verifyChallenge(@PathParam("id") String id, String raw) {
    return api(
        201,
        () -> {
          Factors f = new Factors(ctx);
          WosChallengeEntity c = f.findChallenge(id);
          boolean valid = f.verify(c, str(body(raw), "code"));
          return Json.obj().with("challenge", f.challengeJson(c)).with("valid", valid);
        });
  }

  // ------------------------------------------------------------------ organizations

  @GET
  @Path("organizations/{id}")
  public Response getOrganization(@PathParam("id") String id) {
    return api.read(
        () -> {
          Directory d = new Directory(ctx);
          return d.orgJson(d.requireOrg(id));
        });
  }

  @GET
  @Path("organizations/external_id/{externalId}")
  public Response getOrganizationByExternalId(@PathParam("externalId") String externalId) {
    return api.read(
        () -> {
          Directory d = new Directory(ctx);
          OrganizationModel o = d.orgByExternalId(externalId);
          if (o == null) throw WorkOSException.notFound("Organization", externalId);
          return d.orgJson(o);
        });
  }

  @GET
  @Path("organizations")
  public Response listOrganizations(
      @QueryParam("domains") List<String> domains,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () -> {
          Directory d = new Directory(ctx);
          List<String> wanted = new ArrayList<>();
          if (domains != null)
            for (String x : domains)
              for (String y : x.split(",")) if (!y.isBlank()) wanted.add(y.trim());
          Map<String, Object> page =
              Keyset.page(new Orgs(ctx).source(wanted), d::orgJson, limit, before, after, order);
          page.put(
              "listMetadata",
              page.get(
                  "list_metadata")); // real WorkOS sends both spellings on this list (captured)
          return page;
        });
  }

  @POST
  @Path("organizations")
  @Consumes(MediaType.WILDCARD)
  public Response createOrganization(String raw) {
    return api.write(201, raw, () -> new Orgs(ctx).create(api.body(raw)));
  }

  @PUT
  @Path("organizations/{id}")
  @Consumes(MediaType.WILDCARD)
  public Response updateOrganization(@PathParam("id") String id, String raw) {
    return api.write(
        200, raw, () -> new Orgs(ctx).update(new Directory(ctx).requireOrg(id), api.body(raw)));
  }

  @DELETE
  @Path("organizations/{id}")
  public Response deleteOrganization(@PathParam("id") String id) {
    return api.write(
        202,
        null,
        () -> {
          new Orgs(ctx).delete(new Directory(ctx).requireOrg(id));
          return Response.status(202)
              .type(MediaType.TEXT_PLAIN_TYPE)
              .entity("Accepted")
              .build(); // as real WorkOS (captured)
        });
  }

  /** The older route for an organization's roles; same list as /authorization/organizations/{id}/roles without resource_type_slug. */
  @GET
  @Path("organizations/{id}/roles")
  public Response listOrganizationRolesLegacy(@PathParam("id") String id) {
    return api.read(
        () -> {
          List<Map<String, Object>> roles =
              new Roles(ctx).rolesOf(new Directory(ctx).requireOrg(id));
          roles.forEach(r -> r.remove("resource_type_slug"));
          return Json.obj().with("object", "list").with("data", roles);
        });
  }

  // ------------------------------------------------------------------ memberships

  @GET
  @Path("user_management/organization_memberships/{id}")
  public Response getMembership(@PathParam("id") String id) {
    return api.read(() -> new Members(ctx).get(id));
  }

  @GET
  @Path("user_management/organization_memberships")
  public Response listMemberships(
      @QueryParam("user_id") String userId,
      @QueryParam("organization_id") String orgId,
      @QueryParam("statuses") List<String> statuses,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () -> {
          if (userId == null && orgId == null)
            throw new WorkOSException(
                400,
                Json.obj()
                    .with("message", "At least one of organization_id or user_id must be provided.")
                    .with("code", "missing_user_id_or_organization_id"));
          Directory d = new Directory(ctx);
          Members m = new Members(ctx);
          List<String> all = new ArrayList<>(statuses == null ? List.of() : statuses);
          all.addAll(uriInfo.getQueryParameters().getOrDefault("statuses[]", List.of()));
          return Keyset.page(
              m.source(
                  userId == null ? null : d.requireUser(userId),
                  orgId == null ? null : d.requireOrg(orgId),
                  Members.statuses(all)),
              m::json,
              limit,
              before,
              after,
              order);
        });
  }

  @POST
  @Path("user_management/organization_memberships")
  @Consumes(MediaType.WILDCARD)
  public Response createMembership(String raw) {
    return api.write(201, raw, () -> new Members(ctx).create(api.body(raw)));
  }

  @PUT
  @Path("user_management/organization_memberships/{id}")
  @Consumes(MediaType.WILDCARD)
  public Response updateMembership(@PathParam("id") String id, String raw) {
    return api.write(200, raw, () -> new Members(ctx).update(id, api.body(raw)));
  }

  @DELETE
  @Path("user_management/organization_memberships/{id}")
  public Response deleteMembership(@PathParam("id") String id) {
    return api.write(
        200,
        null,
        () -> {
          new Members(ctx).delete(id);
          return EMPTY_OK();
        });
  }

  @PUT
  @Path("user_management/organization_memberships/{id}/deactivate")
  @Consumes(MediaType.WILDCARD)
  public Response deactivateMembership(@PathParam("id") String id) {
    return api.write(200, null, () -> new Members(ctx).setStatus(id, false));
  }

  @PUT
  @Path("user_management/organization_memberships/{id}/reactivate")
  @Consumes(MediaType.WILDCARD)
  public Response reactivateMembership(@PathParam("id") String id) {
    return api.write(200, null, () -> new Members(ctx).setStatus(id, true));
  }

  // ------------------------------------------------------------------ connections

  @GET
  @Path("connections/{id}")
  public Response getConnection(@PathParam("id") String id) {
    return api.read(
        () -> {
          Directory d = new Directory(ctx);
          var idp = d.idpByConnectionId(id);
          if (idp == null || !Directory.isEnterprise(idp))
            throw WorkOSException.notFound("Connection", id);
          return d.connectionJson(idp);
        });
  }

  @DELETE
  @Path("connections/{id}")
  public Response deleteConnection(@PathParam("id") String id) {
    return api.write(
        200,
        null,
        () -> {
          Directory d = new Directory(ctx);
          var idp = d.idpByConnectionId(id);
          if (idp == null || !Directory.isEnterprise(idp))
            throw WorkOSException.notFound("Connection", id);
          Map<String, Object> json = d.connectionJson(idp);
          OrganizationModel owner = d.ownerOrg(idp);
          // as Keycloak's own admin removal: federated links first, then the provider and its
          // mappers
          session.users().preRemove(ctx.realm, idp);
          session.identityProviders().remove(idp.getAlias());
          d.forgetId("connection", idp.getAlias());
          new Events(ctx)
              .emit("connection.deleted", json, owner == null ? null : owner.getId(), null);
          return EMPTY_OK();
        });
  }

  @GET
  @Path("connections")
  public Response listConnections(
      @QueryParam("organization_id") String orgId,
      @QueryParam("connection_type") String type,
      @QueryParam("domain") String domain,
      @QueryParam("limit") String limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    return api.read(
        () -> {
          Directory d = new Directory(ctx);
          String dom = domain == null ? null : domain.trim().toLowerCase();
          // identity providers come from Keycloak's own (cached) store, which keeps no creation
          // time: paged in memory by first-seen time
          List<Keyset.Row<Map<String, Object>>> rows =
              d.allIdps()
                  .filter(Directory::isEnterprise)
                  .map(
                      idp ->
                          new Keyset.Row<>(
                              d.connectionJson(idp),
                              new Keyset.Key(d.connectionCreated(idp), d.connectionId(idp))))
                  .filter(r -> orgId == null || orgId.equals(r.item().get("organization_id")))
                  .filter(r -> type == null || type.equals(r.item().get("connection_type")))
                  // `domain`: connections whose domains include it (the custom-UI example's
                  // email-first SSO detection)
                  .filter(
                      r ->
                          dom == null
                              || (r.item().get("domains") instanceof List<?> ds
                                  && ds.stream()
                                      .anyMatch(
                                          x ->
                                              x instanceof Map<?, ?> dm
                                                  && dom.equalsIgnoreCase(
                                                      String.valueOf(dm.get("domain"))))))
                  .collect(Collectors.toList());
          return Keyset.page(Keyset.of(rows), m -> m, limit, before, after, order);
        });
  }

  // ------------------------------------------------------------------ standalone SSO API

  @GET
  @Path("sso/authorize")
  public Response ssoAuthorize() {
    return Respond.ok(
        () -> {
          requireHost();
          return new Hosted(ctx).ssoAuthorize(uriInfo.getQueryParameters());
        });
  }

  @POST
  @Path("sso/token")
  @Consumes(MediaType.WILDCARD)
  public Response ssoToken(String raw) {
    return Respond.ok(
        () -> {
          requireHost();
          return new SsoApi(ctx)
              .token(body(raw), ApiKeys.bearer(headers.getHeaderString(HttpHeaders.AUTHORIZATION)));
        });
  }

  @GET
  @Path("sso/profile")
  public Response ssoProfile() {
    return Respond.ok(
        () -> {
          requireHost();
          return new SsoApi(ctx)
              .profile(ApiKeys.bearer(headers.getHeaderString(HttpHeaders.AUTHORIZATION)));
        });
  }

  // ------------------------------------------------------------------ further areas, each in its
  // own resource

  @Path("authorization")
  public AuthorizationResource authorization() {
    return new AuthorizationResource(api);
  }

  @Path("organization_domains")
  public DomainsResource organizationDomains() {
    return new DomainsResource(api);
  }

  @Path("user_management/invitations")
  public InvitationsResource invitations() {
    return new InvitationsResource(api);
  }

  @Path("portal")
  public PortalResource portal() {
    return new PortalResource(api);
  }

  @Path("events")
  public EventsResource events() {
    return new EventsResource(api);
  }

  @Path("webhook_endpoints")
  public WebhookEndpointsResource webhookEndpoints() {
    return new WebhookEndpointsResource(api);
  }

  // ------------------------------------------------------------------ everything else

  @GET
  @Path("{any:.*}")
  public Response unsupportedGet(@PathParam("any") String p) {
    return unsupported("GET", p);
  }

  @POST
  @Path("{any:.*}")
  public Response unsupportedPost(@PathParam("any") String p) {
    return unsupported("POST", p);
  }

  @PUT
  @Path("{any:.*}")
  public Response unsupportedPut(@PathParam("any") String p) {
    return unsupported("PUT", p);
  }

  @PATCH
  @Path("{any:.*}")
  public Response unsupportedPatch(@PathParam("any") String p) {
    return unsupported("PATCH", p);
  }

  @DELETE
  @Path("{any:.*}")
  public Response unsupportedDelete(@PathParam("any") String p) {
    return unsupported("DELETE", p);
  }

  private Response unsupported(String method, String path) {
    return Respond.ok(
        () -> {
          requireHost();
          throw WorkOSException.unsupported(method, "/" + path);
        });
  }

  // ------------------------------------------------------------------ admin (environment setup)

  @Path("admin")
  public AdminResource admin() {
    return new AdminResource(session, ctx);
  }
}
