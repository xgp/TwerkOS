package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthFactorEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosChallengeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOneTimeCodeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPendingAuthEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.keycloak.common.ClientConnection;
import org.keycloak.models.UserCredentialModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.PasswordCredentialModel;
import org.keycloak.services.managers.BruteForceProtector;

/**
 * Headless sign-in for a backend caller holding the environment API key.
 *
 * <p>Design (docs/decisions.md D-08): the grants are answered directly against Keycloak's credential,
 * user and brute-force models, not by driving a Keycloak authentication flow. WorkOS lets the caller
 * choose the method per call and reports each missing step as an error carrying a
 * {@code pending_authentication_token}; this class holds that state machine:
 *
 * <pre>
 * primary credential (password | magic auth)
 *   -> email unverified?       403 email_verification_required  -> email-verification grant
 *   -> verified TOTP factor?   403 mfa_challenge                -> mfa-totp grant
 *   -> several memberships?    403 organization_selection_required -> organization-selection grant
 *   -> session
 * </pre>
 *
 * A pending token is valid only for the grant of the step that issued it, for 10 minutes, once.
 */
public final class Headless {
  public static final long PENDING_LIFETIME_MS = 10 * 60_000;
  public static final String STEP_EMAIL = "email_verification";
  public static final String STEP_MFA = "mfa_challenge";
  public static final String STEP_ORG = "organization_selection";

  private final Ctx ctx;
  private final Directory dir;
  private final Sessions sessions;

  public Headless(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
    this.sessions = new Sessions(ctx);
  }

  public record Caller(String clientId, String ip, String userAgent, ClientConnection connection) {}

  // ---------------- primary grants ----------------

  public Map<String, Object> password(
      Caller c, String email, String password, String invitationToken) {
    if (email == null || email.isBlank() || password == null)
      throw WorkOSException.invalidRequest("Missing email or password.");
    // an invitation token is checked before the credentials: unknown is 404, spent is
    // invitation_invalid (captured)
    WosInvitationEntity invitation =
        invitationToken == null ? null : new Invitations(ctx).redeemable(invitationToken);
    UserModel user = dir.userByEmail(email);
    WorkOSException invalid =
        WorkOSException.coded(
            400, "invalid_credentials", "Invalid credentials for '" + email.trim() + "'.");
    if (user == null) {
      authEvent(c, "password", false, email, null, invalid);
      throw invalid;
    }
    // KC 26.8: internal API (keycloak-services). The headless password grant has no
    // authentication flow, so Keycloak's brute-force lock is consulted and fed directly: a
    // headless sign-in then locks and counts exactly as a hosted one. Covered by the headless
    // acceptance suite ("repeated wrong passwords").
    BruteForceProtector bf = ctx.session.getProvider(BruteForceProtector.class);
    boolean bfOn = ctx.realm.isBruteForceProtected();
    // A disabled or locked user gets the same answer as a wrong password, and the password is not
    // evaluated.
    if (!user.isEnabled()) throw invalid;
    if (bfOn
        && (bf.isTemporarilyDisabled(ctx.session, ctx.realm, user)
            || bf.isPermanentlyLockedOut(ctx.session, ctx.realm, user))) throw invalid;
    boolean ok = user.credentialManager().isValid(UserCredentialModel.password(password));
    if (!ok) {
      if (bfOn)
        bf.failedLogin(
            ctx.realm,
            user,
            c.connection(),
            ctx.session.getContext().getUri(),
            Set.of(PasswordCredentialModel.TYPE));
      authEvent(c, "password", false, email, user, invalid);
      throw invalid;
    }
    if (bfOn)
      bf.successfulLogin(
          ctx.realm,
          user,
          c.connection(),
          ctx.session.getContext().getUri(),
          Set.of(PasswordCredentialModel.TYPE));
    requireNoSso(user, email);
    authEvent(c, "password", true, email, user, null);
    OrganizationModel invited = new Invitations(ctx).redeem(invitation, user);
    return continueSignIn(c, user, "Password", ctx.now() / 1000, invited);
  }

  /** authentication.<type>_succeeded / _failed, shaped as captured. */
  private void authEvent(
      Caller c, String type, boolean ok, String email, UserModel user, WorkOSException error) {
    Json.Obj d = Json.obj().with("type", type).with("email", email == null ? null : email.trim());
    if (!ok && error != null)
      d.with(
          "error",
          Json.obj()
              .with("code", error.body().get("code"))
              .with("message", error.body().get("message")));
    d.with("status", ok ? "succeeded" : "failed")
        .with("user_id", user == null ? null : dir.userId(user))
        .with("ip_address", c.ip())
        .with("user_agent", c.userAgent());
    new Events(ctx)
        .emit("authentication." + type + (ok ? "_succeeded" : "_failed"), d, null, c.clientId());
  }

  public Map<String, Object> magicAuth(
      Caller c, String email, String code, String invitationToken) {
    if (email == null || email.isBlank() || code == null)
      throw WorkOSException.invalidRequest("Missing email or code.");
    WosInvitationEntity invitation =
        invitationToken == null ? null : new Invitations(ctx).redeemable(invitationToken);
    UserModel user = dir.userByEmail(email);
    if (user == null) throw WorkOSException.notFound("MagicAuth", email.trim());
    if (!user.isEnabled())
      throw WorkOSException.coded(400, "invalid_one_time_code", "Invalid one-time code");
    try {
      new OneTimeCodes(ctx).verify(user, OneTimeCodes.MAGIC_AUTH, code);
    } catch (WorkOSException e) {
      authEvent(c, "magic_auth", false, email, user, e);
      throw e;
    }
    // Redeeming a Magic Auth code proves the mailbox.
    if (!user.isEmailVerified()) user.setEmailVerified(true);
    requireNoSso(user, email);
    authEvent(c, "magic_auth", true, email, user, null);
    OrganizationModel invited = new Invitations(ctx).redeem(invitation, user);
    return continueSignIn(c, user, "MagicAuth", ctx.now() / 1000, invited);
  }

  /** Issues a Magic Auth code; creates the user (unverified) when the email has none. */
  public Map<String, Object> createMagicAuth(String email, String invitationToken) {
    if (email == null || email.isBlank())
      throw WorkOSException.coded(422, "invalid_request_parameters", "email is required");
    WosInvitationEntity invitation =
        invitationToken == null ? null : new Invitations(ctx).redeemable(invitationToken);
    UserModel user = dir.userByEmail(email);
    if (user == null) {
      String e = email.trim().toLowerCase();
      user = ctx.session.users().addUser(ctx.realm, e);
      user.setEmail(e);
      user.setEmailVerified(false);
      user.setEnabled(true);
      dir.userId(user);
      new Events(ctx).emit("user.created", dir.userJson(user));
    }
    // real WorkOS accepts the invitation when the code is issued for the invited address (captured)
    new Invitations(ctx).redeem(invitation, user);
    OneTimeCodes codes = new OneTimeCodes(ctx);
    WosOneTimeCodeEntity code = codes.issue(user, OneTimeCodes.MAGIC_AUTH);
    return codes.magicAuthJson(code, dir, user);
  }

  // ---------------- step grants ----------------

  public Map<String, Object> emailVerification(Caller c, String pendingToken, String code) {
    if (pendingToken == null || code == null)
      throw WorkOSException.invalidRequest("Missing pending_authentication_token or code.");
    WosPendingAuthEntity p = pending(c, pendingToken, STEP_EMAIL);
    UserModel user = userOf(p);
    new OneTimeCodes(ctx).verify(user, OneTimeCodes.EMAIL_VERIFICATION, code);
    user.setEmailVerified(true);
    p.setUsedAt(ctx.now());
    return continueSignIn(c, user, p.getAuthMethod(), p.getAuthTime(), carried(p));
  }

  public Map<String, Object> totp(Caller c, String pendingToken, String challengeId, String code) {
    if (pendingToken == null || challengeId == null || code == null)
      throw WorkOSException.invalidRequest(
          "Missing pending_authentication_token, authentication_challenge_id or code.");
    WosPendingAuthEntity p = pending(c, pendingToken, STEP_MFA);
    UserModel user = userOf(p);
    Factors factors = new Factors(ctx);
    WosChallengeEntity ch = factors.findChallenge(challengeId);
    if (!ch.getUserId().equals(user.getId()))
      throw WorkOSException.coded(
          400,
          "user_mismatch",
          "The authentication challenge does not belong to the user being authenticated.");
    if (!factors.verify(ch, code))
      throw WorkOSException.coded(
          400,
          "invalid_one_time_code",
          "Invalid one-time code for authentication challenge '" + ch.getId() + "'.");
    p.setUsedAt(ctx.now());
    return afterMfa(c, user, p.getAuthMethod(), p.getAuthTime(), carried(p));
  }

  public Map<String, Object> organizationSelection(
      Caller c, String pendingToken, String orgPublicId) {
    if (pendingToken == null || orgPublicId == null)
      throw WorkOSException.invalidRequest(
          "Missing pending_authentication_token or organization_id.");
    WosPendingAuthEntity p = pending(c, pendingToken, STEP_ORG);
    UserModel user = userOf(p);
    OrganizationModel org = dir.orgByPublicId(orgPublicId);
    if (org != null
        && dir.isMember(org, user)
        && !dir.isActiveMember(org, user)) // an inactive membership, as captured from real WorkOS
    throw WorkOSException.coded(
          400,
          "invalid_organization_id",
          "The user for pending authentication "
              + pendingToken
              + " does not belong to the organization '"
              + orgPublicId
              + "'.");
    if (org == null || !dir.isActiveMember(org, user))
      throw WorkOSException.oauth(
          400, "organization_membership_not_found", "User is not a member of the organization.");
    if (dir.requiresSso(org, user)) throw ssoRequired(user, List.of(org));
    p.setUsedAt(ctx.now());
    return sessions.start(
        c.clientId(),
        new Sessions.Principal(user, org, p.getAuthMethod(), p.getAuthTime(), null, null),
        c.ip(),
        c.userAgent());
  }

  // ---------------- state machine ----------------

  /** The organization an accepted invitation put this sign-in into, carried across step-ups in the pending row. */
  private OrganizationModel carried(WosPendingAuthEntity p) {
    Object id = p.getData() == null ? null : Json.read(p.getData()).get("organization");
    return id == null ? null : dir.orgs().getOrganizationById(ctx.realm, String.valueOf(id));
  }

  private Map<String, Object> continueSignIn(
      Caller c, UserModel user, String method, long authTime) {
    return continueSignIn(c, user, method, authTime, null);
  }

  private Map<String, Object> continueSignIn(
      Caller c, UserModel user, String method, long authTime, OrganizationModel invited) {
    if (!user.isEmailVerified()) {
      WosOneTimeCodeEntity ev = new OneTimeCodes(ctx).issue(user, OneTimeCodes.EMAIL_VERIFICATION);
      String token = newPending(c, user, STEP_EMAIL, method, authTime, invited);
      throw new WorkOSException(
          403,
          Json.obj()
              .with("code", "email_verification_required")
              .with("message", "Email ownership must be verified before authentication.")
              .with("pending_authentication_token", token)
              .with("email_verification_id", ev.getId())
              .with(
                  "email",
                  user.getEmail())); // no user object: real WorkOS sends none here (captured; D-27)
    }
    List<WosAuthFactorEntity> factors = new Factors(ctx).verified(user);
    if (!factors.isEmpty()) {
      String token = newPending(c, user, STEP_MFA, method, authTime, invited);
      Factors f = new Factors(ctx);
      throw new WorkOSException(
          403,
          Json.obj()
              .with("code", "mfa_challenge")
              .with("message", "The user must complete an MFA challenge to finish authenticating.")
              .with("pending_authentication_token", token)
              .with(
                  "authentication_factors",
                  factors.stream().map(x -> f.factorJson(x, false)).toList())
              .with("user", dir.userJson(user)));
    }
    return afterMfa(c, user, method, authTime, invited);
  }

  private Map<String, Object> afterMfa(
      Caller c, UserModel user, String method, long authTime, OrganizationModel invited) {
    new OrgPolicies(ctx).autoJoin(user); // domain policy, off unless an organization turns it on
    // an invitation accepted in this sign-in decides the organization (captured: the session is in
    // the invitation's organization)
    if (invited != null && dir.isActiveMember(invited, user) && !dir.requiresSso(invited, user))
      return sessions.start(
          c.clientId(),
          new Sessions.Principal(user, invited, method, authTime, null, null),
          c.ip(),
          c.userAgent());
    List<OrganizationModel> orgs = dir.activeOrgs(user);
    if (orgs.size() > 1) {
      String token = newPending(c, user, STEP_ORG, method, authTime, null);
      throw new WorkOSException(
          403,
          Json.obj()
              .with("code", "organization_selection_required")
              .with(
                  "message", "The user must choose an organization to finish their authentication.")
              .with("pending_authentication_token", token)
              .with(
                  "organizations",
                  orgs.stream()
                      .map(o -> Json.obj().with("id", dir.orgId(o)).with("name", dir.orgName(o)))
                      .toList())
              .with("user", dir.userJson(user)));
    }
    OrganizationModel org = orgs.isEmpty() ? null : orgs.get(0);
    if (org != null && dir.requiresSso(org, user)) throw ssoRequired(user, List.of(org));
    return sessions.start(
        c.clientId(),
        new Sessions.Principal(user, org, method, authTime, null, null),
        c.ip(),
        c.userAgent());
  }

  private String newPending(
      Caller c,
      UserModel user,
      String step,
      String method,
      long authTime,
      OrganizationModel invited) {
    String token = Ids.secret(32);
    WosPendingAuthEntity p = new WosPendingAuthEntity();
    p.setTokenHash(Ids.sha256(token));
    p.setRealmId(ctx.realm.getId());
    p.setClientId(c.clientId());
    p.setUserId(user.getId());
    p.setStep(step);
    p.setAuthMethod(method);
    p.setAuthTime(authTime);
    if (invited != null) p.setData(Json.write(Map.of("organization", invited.getId())));
    p.setCreatedAt(ctx.now());
    p.setExpiresAt(ctx.now() + PENDING_LIFETIME_MS);
    ctx.em.persist(p);
    ctx.em.flush();
    return token;
  }

  /**
   * Loads a pending token for this grant. A token of another environment, another client, an
   * expired or spent token, or one issued for a different step is refused and left as it was.
   */
  private WosPendingAuthEntity pending(Caller c, String token, String step) {
    WosPendingAuthEntity p = ctx.em.find(WosPendingAuthEntity.class, Ids.sha256(token));
    WorkOSException refused =
        new WorkOSException(
            400,
            Json.obj()
                .with(
                    "message", "The pending_authentication_token is not valid for this request."));
    if (p == null
        || !p.getRealmId().equals(ctx.realm.getId())
        || !p.getClientId().equals(c.clientId())) throw refused;
    if (p.getUsedAt() != null || p.getExpiresAt() < ctx.now()) throw refused;
    if (!p.getStep().equals(step)) throw refused;
    return p;
  }

  private UserModel userOf(WosPendingAuthEntity p) {
    UserModel u = ctx.session.users().getUserById(ctx.realm, p.getUserId());
    if (u == null || !u.isEnabled())
      throw new WorkOSException(
          400,
          Json.obj()
              .with("message", "The pending_authentication_token is not valid for this request."));
    return u;
  }

  // ---------------- SSO policy ----------------

  /**
   * Password and Magic Auth sign-in are refused (sso_required) when an organization that requires
   * SSO covers the user: its verified domain matches the email (domain policy), or it is the user's
   * only organization. A user with several organizations signs in and is refused only if they then
   * select an SSO-only organization.
   */
  private void requireNoSso(UserModel user, String email) {
    Set<OrganizationModel> covering = new LinkedHashSet<>();
    String domain =
        email.contains("@") ? email.substring(email.indexOf('@') + 1).trim().toLowerCase() : null;
    // one organization per verified domain; a domain verified by several (out of band, NS-14)
    // routes to none
    OrganizationModel byDomain = domain == null ? null : dir.orgForVerifiedDomain(domain);
    if (byDomain != null && dir.requiresSso(byDomain, user)) covering.add(byDomain);
    List<OrganizationModel> orgs = dir.activeOrgs(user);
    if (orgs.size() == 1 && dir.requiresSso(orgs.get(0), user)) covering.add(orgs.get(0));
    if (!covering.isEmpty()) throw ssoRequired(user, new ArrayList<>(covering));
  }

  private WorkOSException ssoRequired(UserModel user, List<OrganizationModel> orgs) {
    List<String> conns =
        orgs.stream()
            .flatMap(dir::enterpriseConnections)
            .map(dir::connectionId)
            .distinct()
            .collect(Collectors.toList());
    // 400, as real WorkOS answers a password or Magic Auth grant for an SSO-covered user (captured;
    // D-27)
    return new WorkOSException(
        400,
        Json.obj()
            .with("error", "sso_required")
            .with(
                "error_description",
                "User must authenticate using one of the matching connections.")
            .with("connection_ids", conns)
            .with("email", user.getEmail()));
  }
}
