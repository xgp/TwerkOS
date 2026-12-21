package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthCodeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthRequestEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriBuilder;
import java.net.URI;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.events.Details;
import org.keycloak.events.EventBuilder;
import org.keycloak.models.AuthenticatedClientSessionModel;
import org.keycloak.models.ClientModel;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.protocol.oidc.utils.OAuth2CodeParser;

/**
 * Hosted sign-in bridge (plan §5.3).
 *
 * <pre>
 * app ──GET /user_management/authorize──▶ validate client, redirect_uri, PKCE, selectors; store request
 *     ◀─302 Keycloak /protocol/openid-connect/auth (client = the WorkOS client, redirect = bridge callback,
 *            state = request id, own PKCE, kc_idp_hint for connection/organization/provider)
 * Keycloak login (password, OTP, brokered SAML/OIDC/Google, Phase Two home-IdP discovery)
 *     ──302 /realms/{realm}/workos/callback?code&amp;state──▶ redeem Keycloak's code in-process,
 *            resolve organization (picker if several), issue a one-time WorkOS code
 *     ◀─302 {redirect_uri}?code=…&amp;state=(original state)
 * </pre>
 */
@JBossLog
public final class Hosted {
  public static final long REQUEST_LIFETIME_MS = 15 * 60_000;
  public static final long CODE_LIFETIME_MS = 5 * 60_000;
  public static final String INTENT_COOKIE = "workos_org_intent";
  public static final String INVITATION_COOKIE = "workos_invitation";

  /** WOS_AUTH_REQUEST.FLOW / WOS_AUTH_CODE.FLOW: null for AuthKit (User Management), "sso" for the standalone SSO API. */
  public static final String FLOW_SSO = "sso";

  private final Ctx ctx;
  private final Directory dir;
  private final Clients clients;

  public Hosted(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
    this.clients = new Clients(ctx);
  }

  // ------------------------------------------------------------------ authorize

  public Response authorize(MultivaluedMap<String, String> q, String intentCookie) {
    return authorize(q, intentCookie, null, null);
  }

  /** GET /sso/authorize: the standalone SSO API. Same bridge; selectors are `connection`, `organization`, `provider`. */
  public Response ssoAuthorize(MultivaluedMap<String, String> q) {
    return authorize(q, null, null, FLOW_SSO);
  }

  public Response authorize(
      MultivaluedMap<String, String> q, String intentCookie, String invitationCookie, String flow) {
    return authorize(q, intentCookie, invitationCookie, flow, null);
  }

  public Response authorize(
      MultivaluedMap<String, String> q,
      String intentCookie,
      String invitationCookie,
      String flow,
      String impersonationCookie) {
    boolean sso = FLOW_SSO.equals(flow);
    String clientId = q.getFirst("client_id");
    ClientModel client = clients.find(clientId);
    if (client == null)
      return Pages.error(
          400,
          "client_id_invalid",
          "The client_id is not a registered application in this environment.");
    String redirectUri = q.getFirst("redirect_uri");
    if (!clients.redirectAllowed(client, redirectUri))
      return Pages.error(
          400, "redirect_uri_invalid", "The redirect_uri is not registered for this application.");
    String state = q.getFirst("state");

    if (!"code".equals(q.getFirst("response_type")))
      return back(redirectUri, state, "unsupported_response_type", "response_type must be 'code'.");
    String challenge = q.getFirst("code_challenge");
    String method = q.getFirst("code_challenge_method");
    if (method != null && !"S256".equals(method))
      return back(redirectUri, state, "invalid_request", "code_challenge_method must be S256.");
    if (challenge != null && method == null)
      return back(
          redirectUri,
          state,
          "invalid_request",
          "code_challenge_method is required with code_challenge.");
    if ("S256".equals(method) && (challenge == null || challenge.isBlank()))
      return back(redirectUri, state, "invalid_request", "code_challenge is required.");
    // Impersonation (admin UI P2): a ticket left by the dashboard's link for this application gives
    // a code for its user at once; any other ticket cookie is dropped
    if (!sso && impersonationCookie != null && !impersonationCookie.isBlank()) {
      boolean https = ctx.origin().startsWith("https:");
      var ticket = new Impersonation(ctx).consume(impersonationCookie, clientId);
      if (ticket != null) {
        String code = Ids.secret(32);
        WosAuthCodeEntity c = new WosAuthCodeEntity();
        c.setCodeHash(Ids.sha256(code));
        c.setRealmId(ctx.realm.getId());
        c.setClientId(clientId);
        c.setRedirectUri(redirectUri);
        c.setCodeChallenge(challenge);
        c.setUserId(ticket.getUserId());
        c.setOrganizationId(ticket.getOrgId());
        c.setAuthMethod(Impersonation.METHOD);
        c.setAuthTime(ctx.now() / 1000);
        c.setImpersonator(ticket.getImpersonator());
        c.setExpiresAt(ctx.now() + CODE_LIFETIME_MS);
        ctx.em.persist(c);
        ctx.em.flush();
        UriBuilder b = UriBuilder.fromUri(redirectUri).queryParam("code", code);
        if (state != null) b.queryParam("state", state);
        return Response.status(302)
            .location(b.build())
            .cookie(Impersonation.clear(https))
            .header("Cache-Control", "no-store")
            .build();
      }
    }
    // An invitation token from the authorize URL, or left by the invitation link (see invite()).
    String invitationToken =
        sso
            ? null
            : q.getFirst("invitation_token") != null
                ? q.getFirst("invitation_token")
                : invitationCookie;
    WosInvitationEntity invitation = null;
    if (invitationToken != null && !invitationToken.isBlank()) {
      Invitations invitations = new Invitations(ctx);
      invitation = invitations.byToken(invitationToken);
      if (invitation == null || !"pending".equals(invitations.state(invitation)))
        return clearInvitation(
            back(
                redirectUri,
                state,
                "invitation_invalid",
                "The invitation is not found, expired, or has already been used."),
            invitationCookie);
    }

    String provider = q.getFirst("provider");
    String connectionId = q.getFirst(sso ? "connection" : "connection_id");
    String organizationId = q.getFirst(sso ? "organization" : "organization_id");
    if (sso && "authkit".equals(provider))
      return back(
          redirectUri,
          state,
          "invalid_request",
          "provider 'authkit' is not valid for the SSO API.");

    // An organization intent left by a refused switch into an SSO-only organization (see Sessions).
    WosAuthRequestEntity intent = consumeIntent(intentCookie, clientId);
    if (intent != null && organizationId == null && connectionId == null)
      organizationId = intent.getOrganizationId();

    if (provider == null && connectionId == null && organizationId == null)
      return back(
          redirectUri,
          state,
          "invalid_request",
          "One of provider, connection_id or organization_id is required.");

    String idpHint = null;
    OrganizationModel org = null;
    if (connectionId != null) {
      IdentityProviderModel idp = dir.idpByConnectionId(connectionId);
      if (idp == null || !idp.isEnabled() || !Directory.isEnterprise(idp))
        return Pages.error(
            400,
            "connection_invalid",
            "The connection '" + connectionId + "' does not exist in this environment.");
      idpHint = idp.getAlias();
    }
    if (organizationId != null) {
      org = dir.orgByPublicId(organizationId);
      if (org == null)
        return Pages.error(
            400,
            "organization_invalid",
            "The organization '" + organizationId + "' does not exist in this environment.");
      if (idpHint == null
          && (provider == null
              || !"authkit".equals(provider)
              || dir.requiresSsoForDomainMembers(org))) {
        idpHint =
            dir.enterpriseConnections(org)
                .map(IdentityProviderModel::getAlias)
                .findFirst()
                .orElse(null);
      }
    }
    if (provider != null && idpHint == null && !"authkit".equals(provider)) {
      // GoogleOAuth, MicrosoftOAuth, … : the provider table (Providers.KINDS)
      String alias = Providers.slugOf(provider);
      IdentityProviderModel idp =
          alias == null ? null : ctx.session.identityProviders().getByAlias(alias);
      if (idp == null || !idp.isEnabled())
        return back(
            redirectUri,
            state,
            "invalid_request",
            "provider '" + provider + "' is not configured for this environment.");
      idpHint = alias;
    }
    String loginHint = q.getFirst("login_hint");
    if (loginHint == null && invitation != null) loginHint = invitation.getEmail();
    if (idpHint == null && loginHint != null) idpHint = ssoHintForEmail(loginHint);
    if (sso && idpHint == null)
      return back(
          redirectUri,
          state,
          "invalid_request",
          "One of connection, organization or provider is required, and must name a connection of this environment.");

    WosAuthRequestEntity r = new WosAuthRequestEntity();
    r.setId(Ids.secret(24));
    r.setRealmId(ctx.realm.getId());
    r.setClientId(clientId);
    r.setRedirectUri(redirectUri);
    r.setState(state);
    r.setCodeChallenge(challenge);
    r.setOrganizationId(org != null ? org.getId() : null);
    r.setConnectionAlias(idpHint);
    r.setProvider(provider);
    r.setKcVerifier(Ids.secret(48));
    r.setCreatedAt(ctx.now());
    r.setExpiresAt(ctx.now() + REQUEST_LIFETIME_MS);
    r.setStatus("pending");
    r.setCsrf(Ids.secret(24));
    r.setFlow(flow);
    if (invitation != null) r.setInvitationId(invitation.getId());
    ctx.em.persist(r);
    ctx.em.flush();

    UriBuilder kc =
        UriBuilder.fromUri(ctx.realmUrl() + "/protocol/openid-connect/auth")
            .queryParam("client_id", clientId)
            .queryParam("redirect_uri", ctx.bridgeCallback())
            .queryParam("response_type", "code")
            .queryParam("scope", "openid")
            .queryParam("state", r.getId())
            .queryParam("code_challenge", Ids.s256(r.getKcVerifier()))
            .queryParam("code_challenge_method", "S256");
    if (idpHint != null) kc.queryParam("kc_idp_hint", idpHint);
    if (loginHint != null) kc.queryParam("login_hint", loginHint);
    String prompt = q.getFirst("prompt");
    // an invited person without an account lands on sign-up
    // (whoever the page is opened for: the invited address unless the application named another
    // one)
    if ("sign-up".equals(q.getFirst("screen_hint"))
        || (invitation != null && idpHint == null && dir.userByEmail(loginHint) == null))
      prompt = "create";
    else if (idpHint != null && prompt == null)
      prompt = "login"; // an SSO selector must reach the IdP even over an existing session
    if (prompt != null) kc.queryParam("prompt", prompt);
    if (q.getFirst("max_age") != null) kc.queryParam("max_age", q.getFirst("max_age"));
    URI next = kc.build();
    // A forced fresh sign-in first ends the browser's Keycloak session, through a hop under the
    // realm path:
    // Keycloak's session cookies are scoped to /realms/{realm}/ and are not sent to
    // /user_management/authorize.
    if ("login".equals(prompt))
      next =
          UriBuilder.fromUri(ctx.realmUrl() + "/workos/fresh")
              .queryParam("r", r.getId())
              .queryParam("next", next.toString())
              .build();
    Response.ResponseBuilder rb = Response.status(302).location(next);
    if (intent != null)
      rb.header(
          "Set-Cookie",
          INTENT_COOKIE + "=; Path=/user_management; Max-Age=0; HttpOnly; Secure; SameSite=Lax");
    return clearInvitation(rb.build(), invitationCookie);
  }

  // ------------------------------------------------------------------ IdP-initiated SAML (D-135)

  /**
   * The answer to an unsolicited SAML response: a page or redirect to send ({@code response}), or
   * the SSO request the sign-in finishes ({@code request}), whose id is the state of the Keycloak
   * authorization the broker then runs and whose verifier is its PKCE verifier.
   */
  public record Unsolicited(Response response, WosAuthRequestEntity request) {}

  /**
   * Where a sign-in started at the identity provider goes (D-135), as WorkOS routes it: the
   * application named by the RelayState's {@code client_id}, else the environment's default
   * application; its sign-in endpoint (initiate login URI) with {@code connection_id} when it has
   * one and the RelayState names no {@code redirect_uri}; otherwise a standalone SSO code to the
   * RelayState's {@code redirect_uri} if it is registered, else to the application's default
   * redirect URI, with no {@code state}. Called after Keycloak's destination and signature checks;
   * the broker's own checks of the assertion follow.
   */
  public Unsolicited unsolicited(IdentityProviderModel idp, String relayState) {
    if (!idpInitiatedAllowed(idp))
      return new Unsolicited(
          Pages.error(
              400,
              "idp_initiated_sso_disabled",
              "This connection does not accept sign-in started at the identity provider. Start from the application."),
          null);
    Map<String, String> rs = relayParams(relayState);
    String clientId = rs.get("client_id");
    ClientModel client =
        clientId != null ? clients.find(clientId) : new Invitations(ctx).defaultApplication();
    if (client == null)
      return new Unsolicited(
          Pages.error(
              400,
              "client_id_invalid",
              clientId != null
                  ? "The RelayState's client_id is not a registered application in this environment."
                  : "This environment has no application to sign in to."),
          null);
    String redirectUri = rs.get("redirect_uri");
    String start = clients.initiateLoginUri(client);
    if (redirectUri == null && start != null && !start.isBlank())
      return new Unsolicited(
          Response.status(302)
              .location(
                  UriBuilder.fromUri(start)
                      .queryParam("connection_id", dir.connectionId(idp))
                      .build())
              .header("Cache-Control", "no-store")
              .build(),
          null);
    if (redirectUri != null && !clients.redirectAllowed(client, redirectUri))
      return new Unsolicited(
          Pages.error(
              400,
              "redirect_uri_invalid",
              "The RelayState's redirect_uri is not registered for this application."),
          null);
    if (redirectUri == null) redirectUri = clients.defaultRedirect(client);
    if (redirectUri == null || redirectUri.contains("*"))
      return new Unsolicited(
          Pages.error(
              400,
              "redirect_uri_missing",
              "The application has no default redirect URI for a sign-in started at the identity provider."),
          null);
    WosAuthRequestEntity r = new WosAuthRequestEntity();
    r.setId(Ids.secret(24));
    r.setRealmId(ctx.realm.getId());
    r.setClientId(client.getClientId());
    r.setRedirectUri(redirectUri);
    r.setConnectionAlias(idp.getAlias());
    r.setKcVerifier(Ids.secret(48));
    r.setCreatedAt(ctx.now());
    r.setExpiresAt(ctx.now() + REQUEST_LIFETIME_MS);
    r.setStatus("pending");
    r.setCsrf(Ids.secret(24));
    r.setFlow(FLOW_SSO);
    ctx.em.persist(r);
    ctx.em.flush();
    return new Unsolicited(null, r);
  }

  /** Whether a connection accepts IdP-initiated sign-in: yes unless its switch is "false". */
  public static boolean idpInitiatedAllowed(IdentityProviderModel idp) {
    return !"false".equalsIgnoreCase(idp.getConfig().get(Directory.IDP_INITIATED_KEY));
  }

  /**
   * Whether a RelayState is WorkOS's for an IdP-initiated sign-in rather than Keycloak's broker
   * state: empty, or URL parameters ({@code client_id=…&redirect_uri=…}). Keycloak's state has no
   * {@code =}.
   */
  public static boolean isWorkOSRelayState(String relayState) {
    return relayState == null || relayState.isBlank() || relayState.contains("=");
  }

  /** The RelayState's URL parameters; WorkOS reads {@code client_id} and {@code redirect_uri}. */
  static Map<String, String> relayParams(String relayState) {
    Map<String, String> out = new java.util.HashMap<>();
    if (relayState == null || relayState.isBlank()) return out;
    String s = relayState.trim();
    if (s.startsWith("?")) s = s.substring(1);
    for (String pair : s.split("&")) {
      int i = pair.indexOf('=');
      if (i <= 0) continue;
      String k =
          java.net.URLDecoder.decode(pair.substring(0, i), java.nio.charset.StandardCharsets.UTF_8);
      String v =
          java.net.URLDecoder.decode(
              pair.substring(i + 1), java.nio.charset.StandardCharsets.UTF_8);
      if ((k.equals("client_id") || k.equals("redirect_uri")) && !v.isBlank())
        out.putIfAbsent(k, v);
    }
    return out;
  }

  private static Response clearInvitation(Response r, String cookie) {
    if (cookie == null) return r;
    return Response.fromResponse(r)
        .header(
            "Set-Cookie",
            INVITATION_COOKIE
                + "=; Path=/user_management; Max-Age=0; HttpOnly; Secure; SameSite=Lax")
        .build();
  }

  /**
   * Landing point of an invitation email (accept_invitation_url): remembers the token in a short-lived
   * cookie and restarts sign-in in the application, whose authorize request then carries it. A bare
   * authorize URL cannot be used, for the same reason as in organizationIntent: the application's
   * callback needs the state and PKCE cookie only the application creates.
   */
  public Response invite(String token, String clientId) {
    Invitations invitations = new Invitations(ctx);
    WosInvitationEntity i = invitations.byToken(token);
    if (i == null || !"pending".equals(invitations.state(i)))
      return Pages.error(
          400, "invitation_invalid", "This invitation is not valid any more. Ask for a new one.");
    ClientModel client =
        clientId != null ? clients.find(clientId) : invitations.defaultApplication();
    String start = client == null ? null : clients.initiateLoginUri(client);
    if (start == null)
      return Pages.error(
          400,
          "initiate_login_uri_missing",
          "The application has no sign-in endpoint registered; open the application and sign in with the invited address.");
    return Response.status(302)
        .location(URI.create(start))
        .header(
            "Set-Cookie",
            INVITATION_COOKIE
                + "="
                + token
                + "; Path=/user_management; Max-Age=600; HttpOnly; Secure; SameSite=Lax")
        .build();
  }

  /** The alias of the IdP of an organization whose verified domain matches the email and that requires SSO. */
  private String ssoHintForEmail(String email) {
    if (!email.contains("@")) return null;
    String domain = email.substring(email.indexOf('@') + 1).toLowerCase();
    OrganizationModel o =
        dir.orgForVerifiedDomain(domain); // none when several organizations verified it (NS-14)
    if (o == null || !dir.requiresSso(o, email)) return null;
    return dir.enterpriseConnections(o)
        .map(IdentityProviderModel::getAlias)
        .findFirst()
        .orElse(null);
  }

  /**
   * Ends the browser's current Keycloak session in this environment before a forced fresh sign-in.
   * Without this, signing in through a connection as a different user than the one already signed in
   * at Keycloak fails at the broker ("already authenticated as different user"). WorkOS treats a new
   * sign-in as replacing the browser's previous one. WorkOS sessions already issued stay valid: refresh
   * does not depend on the Keycloak browser session.
   */
  /**
   * The hop that ends the browser's Keycloak session before a forced fresh sign-in, then continues to
   * Keycloak. Bound to a pending authorization request of this environment, and {@code next} must be this
   * realm's authorization endpoint carrying that request as its state, so it is neither an open redirect
   * nor a link that signs a browser out on its own.
   */
  public Response fresh(String requestId, String next) {
    WosAuthRequestEntity r =
        requestId == null ? null : ctx.em.find(WosAuthRequestEntity.class, requestId);
    if (r == null
        || !r.getRealmId().equals(ctx.realm.getId())
        || !"pending".equals(r.getStatus())
        || r.getExpiresAt() < ctx.now())
      return Pages.error(
          400,
          "authorization_request_invalid",
          "This sign-in attempt has expired or was already used. Start again from the application.");
    URI u = next == null ? null : URI.create(next);
    String prefix = ctx.realmUrl() + "/protocol/openid-connect/auth";
    if (u == null
        || !(u.getScheme() + "://" + u.getRawAuthority() + u.getRawPath()).equals(prefix)
        || !List.of(u.getRawQuery().split("&")).contains("state=" + r.getId()))
      return Pages.error(
          400,
          "authorization_request_invalid",
          "This sign-in link is not valid. Start again from the application.");
    endBrowserSession();
    return Response.status(302).location(u).build();
  }

  /**
   * An accepted IdP-initiated sign-in replaces the browser's previous one, as an SSO selector does
   * in authorize (D-25, D-135).
   */
  public void replaceBrowserSession() {
    endBrowserSession();
  }

  private void endBrowserSession() {
    var auth =
        org.keycloak.services.managers.AuthenticationManager.authenticateIdentityCookie(
            ctx.session, ctx.realm, true);
    if (auth == null || auth.session() == null) return;
    var c = ctx.session.getContext();
    org.keycloak.services.managers.AuthenticationManager.backchannelLogout(
        ctx.session,
        ctx.realm,
        auth.session(),
        c.getUri(),
        c.getConnection(),
        c.getHttpRequest().getHttpHeaders(),
        true);
  }

  private WosAuthRequestEntity consumeIntent(String cookie, String clientId) {
    if (cookie == null || cookie.isBlank()) return null;
    WosAuthRequestEntity i = ctx.em.find(WosAuthRequestEntity.class, cookie);
    if (i == null
        || !"intent".equals(i.getStatus())
        || !i.getRealmId().equals(ctx.realm.getId())
        || !clientId.equals(i.getClientId())
        || i.getExpiresAt() < ctx.now()) return null;
    i.setStatus("used");
    return i;
  }

  /** Landing point of authkit_redirect_url: remember the organization, then restart sign-in in the app. */
  public Response organizationIntent(String id) {
    WosAuthRequestEntity i = id == null ? null : ctx.em.find(WosAuthRequestEntity.class, id);
    if (i == null
        || !"intent".equals(i.getStatus())
        || !i.getRealmId().equals(ctx.realm.getId())
        || i.getExpiresAt() < ctx.now())
      return Pages.error(
          400,
          "intent_invalid",
          "This sign-in link has expired. Sign in again from the application.");
    ClientModel client = clients.find(i.getClientId());
    String start = client == null ? null : clients.initiateLoginUri(client);
    if (start == null)
      return Pages.error(
          400,
          "initiate_login_uri_missing",
          "The application has no sign-in endpoint registered; sign in again from the application.");
    return Response.status(302)
        .location(URI.create(start))
        .header(
            "Set-Cookie",
            INTENT_COOKIE
                + "="
                + i.getId()
                + "; Path=/user_management; Max-Age=300; HttpOnly; Secure; SameSite=Lax")
        .build();
  }

  // ------------------------------------------------------------------ callback

  public Response callback(MultivaluedMap<String, String> q) {
    WosAuthRequestEntity r = request(q.getFirst("state"));
    if (r == null)
      return Pages.error(
          400,
          "authorization_request_invalid",
          "This sign-in attempt has expired or was already used. Start again from the application.");
    String error = q.getFirst("error");
    if (error != null) {
      r.setStatus("used");
      return back(r.getRedirectUri(), r.getState(), error, q.getFirst("error_description"));
    }
    // KC 26.8: internal API (keycloak-services). OAuth2CodeParser redeems Keycloak's authorization
    // code in-process, so the bridge needs no client secret and no HTTP call to its own token
    // endpoint (D-08). Revisit when Keycloak offers a public way to redeem a code server-side; the
    // hosted acceptance suite (C2) fails if the signature or the behaviour changes.
    OAuth2CodeParser.ParseResult parsed =
        OAuth2CodeParser.parseCode(
            ctx.session,
            q.getFirst("code"),
            ctx.realm,
            new EventBuilder(ctx.realm, ctx.session, ctx.session.getContext().getConnection()));
    if (parsed.isIllegalCode() || parsed.isExpiredCode() || parsed.getClientSession() == null)
      return Pages.error(
          400,
          "authorization_failed",
          "Sign-in could not be completed. Start again from the application.");
    AuthenticatedClientSessionModel cs = parsed.getClientSession();
    if (!cs.getClient().getClientId().equals(r.getClientId())
        || parsed.getCodeData().getCodeChallenge() == null
        || !parsed.getCodeData().getCodeChallenge().equals(Ids.s256(r.getKcVerifier())))
      return Pages.error(
          400,
          "authorization_failed",
          "Sign-in could not be completed. Start again from the application.");
    UserSessionModel us = cs.getUserSession();
    UserModel user = us.getUser();
    String idpAlias = us.getNote(Details.IDENTITY_PROVIDER);
    IdentityProviderModel idp =
        idpAlias == null ? null : ctx.session.identityProviders().getByAlias(idpAlias);
    r.setUserId(user.getId());
    r.setKcUserSessionId(us.getId());
    r.setIdpAlias(idpAlias);
    r.setAuthMethod(idp != null ? dir.authMethodFor(idp) : firstFactor(us));
    r.setAuthTime((long) us.getStarted());

    new Events(ctx)
        .emit(
            "authentication." + authEventType(r.getAuthMethod()) + "_succeeded",
            io.phasetwo.keycloak.workos.util.Json.obj()
                .with("type", authEventType(r.getAuthMethod()))
                .with("email", user.getEmail())
                .with("status", "succeeded")
                .with("user_id", dir.userId(user))
                .with("ip_address", null)
                .with("user_agent", null),
            null,
            r.getClientId());

    if (FLOW_SSO.equals(r.getFlow())) {
      // Standalone SSO: the profile of whoever the connection authenticated. No membership is made
      // or needed.
      if (idp == null) {
        r.setStatus("used");
        return back(
            r.getRedirectUri(),
            r.getState(),
            "access_denied",
            "The sign-in did not go through a connection.");
      }
      OrganizationModel owner = dir.ownerOrg(idp);
      r.setOrganizationId(owner == null ? null : owner.getId());
      return issue(r, owner);
    }

    // Automatic membership of the domain policy (off unless an organization turns it on).
    new OrgPolicies(ctx).autoJoin(user);

    // An invitation redeemed by the person it was sent to decides the organization.
    if (r.getInvitationId() != null) {
      Invitations invitations = new Invitations(ctx);
      OrganizationModel invited = invitations.redeem(invitations.find(r.getInvitationId()), user);
      if (invited != null) return complete(r, invited);
    }

    OrganizationModel org;
    if (idp != null && Directory.isEnterprise(idp) && dir.ownerOrg(idp) != null) {
      org = dir.ownerOrg(idp);
      if (dir.isMember(org, user) && !dir.isActiveMember(org, user)) {
        // a deactivated member does not get back in through the organization's connection
        r.setStatus("used");
        return back(
            r.getRedirectUri(), r.getState(), "access_denied", "organization_membership_inactive");
      }
      if (!dir.isActiveMember(org, user)) {
        // Just-in-time provisioning (organization JIT setting, implementation spec 5.3): only users
        // on a verified domain of the connection's organization; guests are never provisioned.
        OrgPolicies policies = new OrgPolicies(ctx);
        if (!policies.isDomainMember(org, user.getEmail())) {
          r.setStatus("used");
          return back(
              r.getRedirectUri(),
              r.getState(),
              "access_denied",
              "profile_not_allowed_outside_organization");
        }
        if (!policies.ssoJit(org)) {
          r.setStatus("used");
          return back(
              r.getRedirectUri(),
              r.getState(),
              "access_denied",
              "organization_membership_required");
        }
        new Members(ctx).add(org, user, List.of(new Roles(ctx).defaultRole()), null);
      }
    } else {
      OrganizationModel requested =
          r.getOrganizationId() == null
              ? null
              : dir.orgs().getOrganizationById(ctx.realm, r.getOrganizationId());
      if (requested != null && dir.isActiveMember(requested, user)) {
        org = requested;
      } else {
        List<OrganizationModel> orgs = dir.activeOrgs(user);
        if (orgs.size() > 1) {
          r.setStatus("choose");
          return Pages.organizationPicker(ctx, r, orgs, dir);
        }
        org = orgs.isEmpty() ? null : orgs.get(0);
      }
    }
    return complete(r, org);
  }

  /** The organization picker's form post. */
  public Response chooseOrganization(MultivaluedMap<String, String> form) {
    WosAuthRequestEntity r = request(form.getFirst("request"));
    if (r == null
        || !"choose".equals(r.getStatus())
        || !Ids.safeEquals(form.getFirst("csrf"), r.getCsrf()))
      return Pages.error(
          400,
          "authorization_request_invalid",
          "This sign-in attempt has expired or was already used. Start again from the application.");
    UserModel user = ctx.session.users().getUserById(ctx.realm, r.getUserId());
    OrganizationModel org = dir.orgByPublicId(form.getFirst("organization_id"));
    if (user == null || org == null || !dir.isActiveMember(org, user))
      return Pages.error(
          400, "organization_membership_not_found", "You are not a member of that organization.");
    return complete(r, org);
  }

  private Response complete(WosAuthRequestEntity r, OrganizationModel org) {
    // An organization that requires SSO is entered only through its own connection.
    UserModel signingIn =
        r.getUserId() == null ? null : ctx.session.users().getUserById(ctx.realm, r.getUserId());
    if (org != null && dir.requiresSso(org, signingIn)) {
      boolean viaOwnConnection =
          r.getIdpAlias() != null
              && dir.enterpriseConnections(org).anyMatch(i -> i.getAlias().equals(r.getIdpAlias()));
      if (!viaOwnConnection) {
        String alias =
            dir.enterpriseConnections(org)
                .map(IdentityProviderModel::getAlias)
                .findFirst()
                .orElseThrow();
        r.setStatus("pending");
        r.setOrganizationId(org.getId());
        r.setConnectionAlias(alias);
        r.setKcVerifier(Ids.secret(48));
        URI kc =
            UriBuilder.fromUri(ctx.realmUrl() + "/protocol/openid-connect/auth")
                .queryParam("client_id", r.getClientId())
                .queryParam("redirect_uri", ctx.bridgeCallback())
                .queryParam("response_type", "code")
                .queryParam("scope", "openid")
                .queryParam("state", r.getId())
                .queryParam("code_challenge", Ids.s256(r.getKcVerifier()))
                .queryParam("code_challenge_method", "S256")
                .queryParam("kc_idp_hint", alias)
                .queryParam("prompt", "login")
                .build();
        return Response.status(302).location(kc).build();
      }
    }
    return issue(r, org);
  }

  /**
   * How a hosted sign-in without an identity provider authenticated: Keycloak records the executions that
   * completed in the user session; a passkey or an emailed code among them names the method, otherwise it
   * was the password.
   */
  private String firstFactor(UserSessionModel us) {
    String note = us.getNote(org.keycloak.models.Constants.AUTHENTICATORS_COMPLETED);
    if (note != null) {
      try {
        for (Object id : io.phasetwo.keycloak.workos.util.Json.read(note).keySet()) {
          var ex = ctx.realm.getAuthenticationExecutionById(String.valueOf(id));
          String a = ex == null ? null : ex.getAuthenticator();
          if ("webauthn-authenticator-passwordless".equals(a)) return "Passkey";
          if ("ext-email-otp".equals(a)) return "MagicAuth";
        }
      } catch (Exception e) {
        log.debugf(e, "Could not read the completed authenticators of session %s", us.getId());
      }
    }
    return "Password";
  }

  private static String authEventType(String method) {
    if (method == null) return "password";
    return switch (method) {
      case "SSO" -> "sso";
      case "Password" -> "password";
      case "MagicAuth" -> "magic_auth";
      case "Passkey" -> "passkey";
      default -> "oauth";
    };
  }

  /** Issues the one-time code to the application and ends the request. */
  private Response issue(WosAuthRequestEntity r, OrganizationModel org) {
    String code = Ids.secret(32);
    WosAuthCodeEntity c = new WosAuthCodeEntity();
    c.setCodeHash(Ids.sha256(code));
    c.setRealmId(ctx.realm.getId());
    c.setClientId(r.getClientId());
    c.setRedirectUri(r.getRedirectUri());
    c.setCodeChallenge(r.getCodeChallenge());
    c.setUserId(r.getUserId());
    c.setOrganizationId(org != null ? org.getId() : null);
    c.setAuthMethod(r.getAuthMethod());
    c.setIdpAlias(r.getIdpAlias());
    c.setAuthTime(r.getAuthTime());
    c.setKcUserSessionId(r.getKcUserSessionId());
    c.setFlow(r.getFlow());
    c.setExpiresAt(
        ctx.now()
            + (FLOW_SSO.equals(r.getFlow())
                ? 2 * CODE_LIFETIME_MS
                : CODE_LIFETIME_MS)); // SSO API codes: 10 minutes, as documented
    ctx.em.persist(c);
    ctx.em.flush();
    r.setStatus("used");
    UriBuilder b = UriBuilder.fromUri(r.getRedirectUri()).queryParam("code", code);
    if (r.getState() != null) b.queryParam("state", r.getState());
    return Response.status(302).location(b.build()).build();
  }

  private WosAuthRequestEntity request(String id) {
    WosAuthRequestEntity r = id == null ? null : ctx.em.find(WosAuthRequestEntity.class, id);
    if (r == null || !r.getRealmId().equals(ctx.realm.getId()) || r.getExpiresAt() < ctx.now())
      return null;
    if (!"pending".equals(r.getStatus()) && !"choose".equals(r.getStatus())) return null;
    return r;
  }

  private static Response back(String redirectUri, String state, String error, String description) {
    UriBuilder b = UriBuilder.fromUri(redirectUri).queryParam("error", error);
    if (description != null) b.queryParam("error_description", description);
    if (state != null) b.queryParam("state", state);
    return Response.status(302).location(b.build()).build();
  }

  // ------------------------------------------------------------------ code exchange

  /** The authorization_code grant. {@code confidential} is true when a valid API key was presented. */
  public Map<String, Object> exchange(
      String clientId,
      boolean confidential,
      String code,
      String verifier,
      String ip,
      String ua,
      String invitationToken) {
    if (code == null || code.isBlank()) throw WorkOSException.invalidRequest("Missing code.");
    WosInvitationEntity invitation =
        invitationToken == null ? null : new Invitations(ctx).redeemable(invitationToken);
    WosAuthCodeEntity c =
        ctx.em.find(
            WosAuthCodeEntity.class,
            Ids.sha256(code),
            jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
    // a code of the SSO API is not an AuthKit code (and the other way round, in SsoApi)
    if (c == null
        || !c.getRealmId().equals(ctx.realm.getId())
        || !c.getClientId().equals(clientId)
        || c.getFlow() != null)
      throw WorkOSException.oauth(400, "invalid_grant", "Invalid authorization code.");
    if (c.getUsedAt() != null)
      throw WorkOSException.oauth(
          400, "invalid_grant", "The authorization code has already been used.");
    if (c.getExpiresAt() < ctx.now())
      throw WorkOSException.oauth(400, "invalid_grant", "The authorization code has expired.");
    if (c.getCodeChallenge() != null) {
      if (verifier == null || verifier.isBlank())
        throw WorkOSException.oauth(400, "invalid_grant", "Invalid code verifier.");
      if (!Ids.safeEquals(Ids.s256(verifier), c.getCodeChallenge()))
        throw WorkOSException.oauth(400, "invalid_grant", "Invalid code verifier.");
    } else if (!confidential) {
      // A code issued without PKCE can only be redeemed by a confidential caller.
      throw WorkOSException.oauth(400, "invalid_client", "Invalid client secret.");
    }
    UserModel user = ctx.session.users().getUserById(ctx.realm, c.getUserId());
    if (user == null || !user.isEnabled())
      throw WorkOSException.oauth(400, "invalid_grant", "Invalid authorization code.");
    c.setUsedAt(ctx.now());
    OrganizationModel org =
        c.getOrganizationId() == null
            ? null
            : dir.orgs().getOrganizationById(ctx.realm, c.getOrganizationId());
    OrganizationModel invited = new Invitations(ctx).redeem(invitation, user);
    if (invited != null && !dir.requiresSso(invited, user)) org = invited;
    if (org != null && !dir.isActiveMember(org, user))
      org = null; // membership ended or was deactivated since the code was issued
    return new Sessions(ctx)
        .start(
            clientId,
            new Sessions.Principal(
                user,
                org,
                c.getAuthMethod(),
                c.getAuthTime() == null ? ctx.now() / 1000 : c.getAuthTime(),
                c.getKcUserSessionId(),
                c.getIdpAlias()),
            ip,
            ua,
            c.getImpersonator());
  }
}
