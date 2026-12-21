package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Clients;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Factors;
import io.phasetwo.keycloak.workos.core.Headless;
import io.phasetwo.keycloak.workos.core.Hosted;
import io.phasetwo.keycloak.workos.core.Keyset;
import io.phasetwo.keycloak.workos.core.Members;
import io.phasetwo.keycloak.workos.core.OneTimeCodes;
import io.phasetwo.keycloak.workos.core.Orgs;
import io.phasetwo.keycloak.workos.core.Pages;
import io.phasetwo.keycloak.workos.core.PasswordResets;
import io.phasetwo.keycloak.workos.core.Roles;
import io.phasetwo.keycloak.workos.core.Sessions;
import io.phasetwo.keycloak.workos.core.SsoApi;
import io.phasetwo.keycloak.workos.core.Tokens;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.keycloak.workos.routing.WorkOSRootPathFilter;
import io.phasetwo.keycloak.workos.scim.WorkOSScimResource;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.OPTIONS;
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
import org.keycloak.models.UserModel;
import org.keycloak.policy.PolicyError;

/**
 * The WorkOS API of one environment, served at {@code /realms/{realm}/workos/...} and reached
 * from root paths through {@link WorkOSRootPathFilter}. The supported operations are listed in
 * docs/supported-operations.md; any other path under a WorkOS root answers 501 unsupported_operation.
 *
 * <p><b>Authorization.</b> Every operation first checks that the request arrived on the
 * environment's own hostname ({@link #requireHost}), which is what keeps one realm's API from being
 * reached through another's. Management operations then require the environment's API key as a
 * bearer token ({@code api(...)} here, {@link Api#read} and {@link Api#write} in the sub-resources).
 *
 * <p><b>Public operations.</b> A few operations are unauthenticated because the WorkOS protocol
 * makes them so; each relies on something other than the API key:
 *
 * <ul>
 *   <li>{@code GET /user_management/authorize}, {@code GET /sso/authorize}, the bridge callback and
 *       the hosted pages are browser redirects. They rely on a registered client ID, an
 *       exact-match registered redirect URI, PKCE, and single-use, short-lived state rows.
 *   <li>{@code POST /user_management/authenticate} accepts a public client for the authorization
 *       code and refresh grants only, where the code verifier or the refresh token is the proof;
 *       every other grant requires the API key.
 *   <li>{@code GET /sso/jwks/{clientId}} returns public keys.
 *   <li>{@code GET /user_management/sessions/logout} ends the session named by an unguessable
 *       session ID and redirects only to a registered logout URI.
 * </ul>
 *
 * <p><b>Where this API departs from the Phase Two REST conventions, and why.</b> The wire contract
 * is WorkOS's, so that unchanged WorkOS SDKs work:
 *
 * <ul>
 *   <li>lists page by cursor ({@code before}, {@code after}, {@code limit} up to 100), not by
 *       {@code first} and {@code max};
 *   <li>status codes and bodies follow WorkOS (for example 201 with the object and no {@code
 *       Location}; errors in WorkOS's {@code code}/{@code message} envelopes);
 *   <li>responses are built as ordered maps rather than representation classes, because field
 *       order, explicit nulls and fields that appear only in some states are part of the
 *       contract;
 *   <li>a write is recorded in the WorkOS event log (WOS_EVENT) and delivered to webhooks, not as a
 *       Keycloak admin event: the caller is an API key, not an admin user.
 * </ul>
 *
 * The operator API ({@link WorkOSAdminResource}) follows the Phase Two conventions in full.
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
    this.headers = session.getContext().getHttpRequest().getHttpHeaders();
    this.uriInfo = session.getContext().getUri();
  }

  // ------------------------------------------------------------------ guards

  /** Requests must arrive on the environment's own hostname: no cross-environment access by path. */
  private void requireHost() {
    String host = session.getContext().getUri().getRequestUri().getHost();
    // the primary hostname or one of its aliases (core/Hostnames)
    if (!io.phasetwo.keycloak.workos.core.Hostnames.serves(ctx.realm, host))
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
      @CookieParam(Hosted.INVITATION_COOKIE) String invitation,
      @CookieParam(io.phasetwo.keycloak.workos.core.Impersonation.COOKIE) String impersonation) {
    return Respond.ok(
        () -> {
          requireHost();
          return new Hosted(ctx)
              .authorize(uriInfo.getQueryParameters(), intent, invitation, null, impersonation);
        });
  }

  /**
   * Impersonation (admin UI P2): the dashboard's one-time link. Leaves a short-lived cookie and
   * sends the browser to the default application's Initiate login URI.
   */
  @GET
  @Path("user_management/impersonate/{token}")
  public Response impersonate(@PathParam("token") String token) {
    return Respond.ok(
        () -> {
          requireHost();
          return new io.phasetwo.keycloak.workos.core.Impersonation(ctx).launch(token);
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

  /**
   * A branding image (admin UI §6.1). Public, on any host: the sign-in pages show it on the
   * environment's host, and the admin UI previews it on the admin host. Immutable, so cached for a
   * year; an SVG is served sanitised and may not run anything.
   */
  @GET
  @Path("assets/{id}")
  public Response asset(@PathParam("id") String id) {
    var a = new io.phasetwo.keycloak.workos.core.Assets(ctx).find(id);
    if (a == null) return Response.status(404).build();
    return Response.ok(a.getBytes(), a.getContentType())
        .header("Cache-Control", "public, max-age=31536000, immutable")
        .header("X-Content-Type-Options", "nosniff")
        .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox")
        .build();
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

  /** 200 with an empty body, as WorkOS answers deletes of users and memberships. Keycloak wants a media type on it. */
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
          Sessions.Ended ended = sessions.revokeById(sessionId);
          if (ended == null) return Response.ok("", MediaType.TEXT_PLAIN_TYPE).build();
          ClientModel client = new Clients(ctx).find(ended.clientId());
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

  /** The browser's preflight for authkit-js's fetch of authenticate (D-136). */
  @OPTIONS
  @Path("user_management/authenticate")
  public Response authenticatePreflight() {
    return BrowserCors.preflight(session, ctx);
  }

  @POST
  @Path("user_management/authenticate")
  @Consumes(MediaType.WILDCARD)
  public Response authenticate(String raw) {
    String[] named = {null};
    Response r = authenticate(raw, named);
    // CORS on success and error alike: without it a browser reads a 400 as a network error (D-136)
    BrowserCors.response(session, ctx, named[0]);
    return r;
  }

  private Response authenticate(String raw, String[] named) {
    return Respond.ok(
        () -> {
          requireHost();
          Map<String, Object> b = body(raw);
          String grant = str(b, "grant_type");
          String clientId = str(b, "client_id");
          named[0] = clientId;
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
          if (sessions.revokeById(id) == null) throw WorkOSException.notFound("Session", id);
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
    return api(201, () -> new Users(ctx).create(body(raw)));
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
          return new OneTimeCodes(ctx).magicAuthJson(id);
        });
  }

  @GET
  @Path("user_management/email_verification/{id}")
  public Response getEmailVerification(@PathParam("id") String id) {
    return api(
        200,
        () -> {
          return new OneTimeCodes(ctx).emailVerificationJson(id);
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
          return new PasswordResets(ctx).create(str(body(raw), "email"));
        });
  }

  @GET
  @Path("user_management/password_reset/{id}")
  public Response getPasswordReset(@PathParam("id") String id) {
    return api(
        200,
        () -> {
          return new PasswordResets(ctx).get(id);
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
          return new PasswordResets(ctx).confirm(token, pw);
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
          return new Factors(ctx).verifyChallenge(id, str(body(raw), "code"));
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
              page.get("list_metadata")); // WorkOS sends both spellings on this list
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
              .build(); // as WorkOS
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
          new io.phasetwo.keycloak.workos.core.Connections(ctx).delete(id);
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

  // ------------------------------------------------------------------ WorkOS's SSO URLs
  // (migration)

  /**
   * WorkOS's SAML ACS URL of a migrated connection (migration plan Phase 5, D-72, D-75): the
   * response is re-posted to the provider's broker endpoint, where the browser's session cookie
   * applies; that endpoint accepts the WorkOS URL as the destination.
   */
  @POST
  @Path("sso/saml/acs/{key}")
  @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
  public Response legacySamlAcs(
      @PathParam("key") String key,
      @jakarta.ws.rs.FormParam("SAMLRequest") String samlRequest,
      @jakarta.ws.rs.FormParam("SAMLResponse") String samlResponse,
      @jakarta.ws.rs.FormParam("RelayState") String relayState) {
    requireHost();
    org.keycloak.models.IdentityProviderModel idp =
        io.phasetwo.keycloak.workos.broker.LegacySso.byKey(
            ctx, key, io.phasetwo.keycloak.workos.WorkOS.SAML_PROVIDER_ID);
    if (idp == null) return io.phasetwo.keycloak.workos.broker.LegacySso.notFound(key);
    java.util.Map<String, String> fields = new java.util.LinkedHashMap<>();
    fields.put("SAMLRequest", samlRequest);
    fields.put("SAMLResponse", samlResponse);
    fields.put("RelayState", relayState);
    return io.phasetwo.keycloak.workos.broker.LegacySso.samlRepost(ctx, idp, fields);
  }

  /** WorkOS's SP metadata URL of a migrated SAML connection: the metadata naming the WorkOS ACS URL. */
  @GET
  @Path("sso/saml/metadata/{key}")
  public Response legacySamlMetadata(@PathParam("key") String key) {
    requireHost();
    org.keycloak.models.IdentityProviderModel idp =
        io.phasetwo.keycloak.workos.broker.LegacySso.byKey(
            ctx, key, io.phasetwo.keycloak.workos.WorkOS.SAML_PROVIDER_ID);
    if (idp == null) return io.phasetwo.keycloak.workos.broker.LegacySso.notFound(key);
    return io.phasetwo.keycloak.workos.broker.LegacySso.metadata(session, idp);
  }

  /** WorkOS's OIDC redirect URI of a migrated connection: redirected to its broker endpoint. */
  @GET
  @Path("sso/oidc/callback/{key}")
  public Response legacyOidcCallback(@PathParam("key") String key) {
    requireHost();
    org.keycloak.models.IdentityProviderModel idp =
        io.phasetwo.keycloak.workos.broker.LegacySso.byKey(
            ctx, key, io.phasetwo.keycloak.workos.WorkOS.OIDC_PROVIDER_ID);
    if (idp == null) return io.phasetwo.keycloak.workos.broker.LegacySso.notFound(key);
    return io.phasetwo.keycloak.workos.broker.LegacySso.oidcRedirect(
        ctx, idp, uriInfo.getQueryParameters());
  }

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

  @Path("directories")
  public DirectoriesResource directories() {
    return new DirectoriesResource(api);
  }

  @Path("directory_users")
  public DeprecatedDsyncResource directoryUsers() {
    return new DeprecatedDsyncResource(api, true);
  }

  @Path("directory_groups")
  public DeprecatedDsyncResource directoryGroups() {
    return new DeprecatedDsyncResource(api, false);
  }

  /**
   * Directory Sync's SCIM endpoint on WorkOS's URL (plan §5.2). SCIM answers errors in its own
   * format, so a request off the environment's hostname gets JAX-RS's 404, as an unknown segment
   * does.
   */
  @Path("scim/v2.0/{segment}")
  public WorkOSScimResource scim(@PathParam("segment") String segment) {
    String host = session.getContext().getUri().getRequestUri().getHost();
    if (!io.phasetwo.keycloak.workos.core.Hostnames.serves(ctx.realm, host))
      throw new NotFoundException();
    return new WorkOSScimResource(session, segment);
  }

  /**
   * idp-wizard's {@code GET /realms/{realm}/orgs/config}, sent here by the pre-matching filter on the
   * environment's hostname (D-130): the remainder {@code /orgs/config} is a suffix of the original
   * path, as D-84 needs.
   */
  @GET
  @Path("orgs/config")
  public Response wizardOrgsConfig() {
    return pub(() -> new io.phasetwo.keycloak.workos.core.Portal(ctx).wizardOrgsConfig());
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
}
