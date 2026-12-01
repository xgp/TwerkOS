package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.authentication.actiontoken.execactions.ExecuteActionsActionToken;
import org.keycloak.common.util.Time;
import org.keycloak.email.EmailException;
import org.keycloak.email.EmailTemplateProvider;
import org.keycloak.models.ClientModel;
import org.keycloak.models.Constants;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.models.credential.OTPCredentialModel;
import org.keycloak.services.resources.LoginActionsService;

/**
 * The team of the admin UI (dashboard spec §15, implementation spec §10): master-realm users holding
 * one of the {@link TeamRoles}. Invitations are Keycloak users with the {@code UPDATE_PASSWORD} and
 * {@code VERIFY_EMAIL} required actions and Keycloak's execute-actions email, valid 7 days. At least
 * one Admin always remains.
 */
@JBossLog
public final class Team {
  /** The admin UI's public client in the master realm (UI-D2). */
  public static final String CLIENT_ID = "twerkos";

  public static final int INVITE_LIFESPAN_SECONDS = 7 * 24 * 3600;
  public static final int MAX_INVITES = 6;

  /** When the member was invited (epoch millis), on the master user. */
  static final String INVITED_AT = "workos.team.invited-at";

  static final List<String> INVITE_ACTIONS =
      List.of(
          UserModel.RequiredAction.UPDATE_PASSWORD.name(),
          UserModel.RequiredAction.VERIFY_EMAIL.name());

  private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

  public static final Map<String, String> LABELS =
      Map.of(
          TeamRoles.ADMIN, "Admin",
          TeamRoles.DEVELOPER, "Developer",
          TeamRoles.SANDBOX_DEVELOPER, "Sandbox Developer",
          TeamRoles.SUPPORT, "Support",
          TeamRoles.SUPPORT_VIEWER, "Support Viewer");

  private final KeycloakSession session;
  private final RealmModel master;

  public Team(KeycloakSession session, RealmModel master) {
    this.session = session;
    this.master = master;
  }

  // ------------------------------------------------------------------ members

  /** The team role a user holds directly, or null. The highest one when several are held. */
  public String roleOf(UserModel u) {
    for (String r : TeamRoles.ROLES.keySet()) {
      RoleModel role = master.getRole(r);
      if (role != null && u.hasDirectRole(role)) return r;
    }
    return null;
  }

  public List<Map<String, Object>> members() {
    Set<String> seen = new LinkedHashSet<>();
    List<UserModel> users = new ArrayList<>();
    for (String r : TeamRoles.ROLES.keySet()) {
      RoleModel role = master.getRole(r);
      if (role == null) continue;
      session
          .users()
          .getRoleMembersStream(master, role)
          .filter(u -> seen.add(u.getId()))
          .forEach(users::add);
    }
    users.sort(Comparator.comparing(u -> u.getEmail() == null ? u.getUsername() : u.getEmail()));
    return users.stream().map(this::json).toList();
  }

  public Map<String, Object> json(UserModel u) {
    String role = roleOf(u);
    String name =
        String.join(
                " ",
                List.of(
                        u.getFirstName() == null ? "" : u.getFirstName(),
                        u.getLastName() == null ? "" : u.getLastName())
                    .stream()
                    .filter(s -> !s.isBlank())
                    .toList())
            .trim();
    Long lastActive =
        session
            .sessions()
            .getUserSessionsStream(master, u)
            .map(UserSessionModel::getLastSessionRefresh)
            .max(Integer::compare)
            .map(t -> t * 1000L)
            .orElse(null);
    return Json.obj()
        .with("object", "team_member")
        .with("id", u.getId())
        .with("email", u.getEmail())
        .with("name", name.isEmpty() ? null : name)
        .with("role", role)
        .with("role_label", role == null ? null : LABELS.get(role))
        .with("mfa", u.credentialManager().isConfiguredFor(OTPCredentialModel.TYPE))
        .with("status", status(u))
        .with("invited_at", invitedAt(u) == null ? null : Json.iso(invitedAt(u)))
        .with("last_active_at", lastActive == null ? null : Json.iso(lastActive))
        .with(
            "created_at",
            u.getCreatedTimestamp() == null ? null : Json.iso(u.getCreatedTimestamp()));
  }

  private static Long invitedAt(UserModel u) {
    String v = u.getFirstAttribute(INVITED_AT);
    try {
      return v == null ? null : Long.valueOf(v);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** {@code active}, or {@code invited} until the invitation is accepted, {@code expired} after 7 days. */
  static String status(UserModel u) {
    Long at = invitedAt(u);
    boolean pending = u.getRequiredActionsStream().anyMatch(INVITE_ACTIONS::contains);
    if (at == null || !pending) return "active";
    return System.currentTimeMillis() - at > INVITE_LIFESPAN_SECONDS * 1000L
        ? "expired"
        : "invited";
  }

  public UserModel require(String id) {
    UserModel u = id == null ? null : session.users().getUserById(master, id);
    if (u == null || roleOf(u) == null) throw WorkOSException.notFound("Team member", id);
    return u;
  }

  private static String requireRole(String role) {
    if (role == null || !TeamRoles.ROLES.containsKey(role))
      throw WorkOSException.validation("role", "Pick a team role");
    return role;
  }

  /**
   * Invites up to six people with one role. An address that is already a team member is refused; an
   * address of a master user without a team role is given the role (no email).
   *
   * @param adminUiUrl where the email's link leads after the actions ({@code …/realms/master/twerkos/})
   */
  public List<Map<String, Object>> invite(List<String> emails, String role, String adminUiUrl) {
    requireRole(role);
    List<String> clean = new ArrayList<>();
    for (String e : emails == null ? List.<String>of() : emails) {
      String x = e == null ? "" : e.trim().toLowerCase();
      if (!x.isEmpty() && !clean.contains(x)) clean.add(x);
    }
    if (clean.isEmpty()) throw WorkOSException.validation("emails", "Enter at least one email");
    if (clean.size() > MAX_INVITES)
      throw WorkOSException.validation("emails", "Invite up to 6 team members at a time");
    for (String e : clean)
      if (!EMAIL.matcher(e).matches())
        throw WorkOSException.validation("emails", e + " is not an email address");
    RoleModel teamRole = master.getRole(role);
    if (teamRole == null) throw WorkOSException.validation("role", "No environment exists yet");
    List<Map<String, Object>> out = new ArrayList<>();
    for (String e : clean) {
      UserModel u = session.users().getUserByEmail(master, e);
      if (u == null) u = session.users().getUserByUsername(master, e);
      if (u != null && roleOf(u) != null)
        throw new WorkOSException(
            409,
            Json.obj()
                .with("code", "already_member")
                .with("message", e + " is already a member of the team"));
      boolean fresh = u == null;
      if (fresh) {
        u = session.users().addUser(master, e);
        u.setEmail(e);
        u.setEnabled(true);
        u.setEmailVerified(false);
        for (String a : INVITE_ACTIONS) u.addRequiredAction(a);
        u.setSingleAttribute(INVITED_AT, String.valueOf(System.currentTimeMillis()));
      }
      u.grantRole(teamRole);
      if (fresh) sendInvitation(u, adminUiUrl);
      out.add(json(u));
    }
    return out;
  }

  /** Sends the invitation again with a fresh 7-day link, for a member who has not accepted. */
  public Map<String, Object> resend(String id, String adminUiUrl) {
    UserModel u = require(id);
    if ("active".equals(status(u)))
      throw new WorkOSException(
          409,
          Json.obj()
              .with("code", "already_accepted")
              .with("message", "This member has accepted the invitation"));
    u.setSingleAttribute(INVITED_AT, String.valueOf(System.currentTimeMillis()));
    sendInvitation(u, adminUiUrl);
    return json(u);
  }

  /**
   * Keycloak's execute-actions email, as its admin API sends it, after the request commits.
   *
   * <p>KC 26.8: {@link ExecuteActionsActionToken} and {@link LoginActionsService#actionTokenProcessor}
   * are keycloak-services classes; the admin API's {@code execute-actions-email} builds the link the
   * same way. The token is made here, in the request, because its URL is the request's.
   */
  private void sendInvitation(UserModel u, String adminUiUrl) {
    ClientModel client = session.clients().getClientByClientId(master, CLIENT_ID);
    String clientId = client == null ? Constants.ACCOUNT_MANAGEMENT_CLIENT_ID : CLIENT_ID;
    String redirect = client == null ? null : adminUiUrl;
    int expiration = Time.currentTime() + INVITE_LIFESPAN_SECONDS;
    ExecuteActionsActionToken token =
        new ExecuteActionsActionToken(
            u.getId(), u.getEmail(), expiration, INVITE_ACTIONS, redirect, clientId);
    var uri = session.getContext().getUri();
    String link =
        LoginActionsService.actionTokenProcessor(uri)
            .queryParam("key", token.serialize(session, master, uri))
            .build(master.getName())
            .toString();
    String realmId = master.getId();
    String userId = u.getId();
    Background.afterCommit(
        session,
        s -> {
          RealmModel realm = s.realms().getRealm(realmId);
          UserModel user = realm == null ? null : s.users().getUserById(realm, userId);
          if (user == null) return;
          s.getContext().setRealm(realm);
          try {
            s.getProvider(EmailTemplateProvider.class)
                .setAttribute(Constants.TEMPLATE_ATTR_REQUIRED_ACTIONS, INVITE_ACTIONS)
                .setRealm(realm)
                .setUser(user)
                .sendExecuteActions(link, TimeUnit.SECONDS.toMinutes(INVITE_LIFESPAN_SECONDS));
          } catch (EmailException e) {
            log.warnf(e, "Could not send the team invitation to user %s", userId);
          }
        });
  }

  private long admins(String exceptUserId) {
    RoleModel admin = master.getRole(TeamRoles.ADMIN);
    if (admin == null) return 0;
    return session
        .users()
        .getRoleMembersStream(master, admin)
        .filter(u -> !u.getId().equals(exceptUserId))
        .filter(UserModel::isEnabled)
        // an Admin who has not accepted the invitation cannot sign in yet
        .filter(u -> "active".equals(status(u)))
        .count();
  }

  private void requireAnotherAdmin(UserModel u) {
    if (TeamRoles.ADMIN.equals(roleOf(u)) && admins(u.getId()) == 0)
      throw new WorkOSException(
          409,
          Json.obj()
              .with("code", "last_admin")
              .with("message", "The team needs at least one Admin"));
  }

  public Map<String, Object> changeRole(String id, String role) {
    UserModel u = require(id);
    requireRole(role);
    if (role.equals(roleOf(u))) return json(u);
    if (!TeamRoles.ADMIN.equals(role)) requireAnotherAdmin(u);
    RoleModel next = master.getRole(role);
    if (next == null) throw WorkOSException.validation("role", "No environment exists yet");
    for (String r : TeamRoles.ROLES.keySet()) {
      RoleModel old = master.getRole(r);
      if (old != null && u.hasDirectRole(old)) u.deleteRoleMapping(old);
    }
    u.grantRole(next);
    return json(u);
  }

  /** Removes the member's authenticator apps; they enrol again where MFA is required. */
  public Map<String, Object> resetMfa(String id) {
    UserModel u = require(id);
    u.credentialManager()
        .getStoredCredentialsByTypeStream(OTPCredentialModel.TYPE)
        .toList()
        .forEach(c -> u.credentialManager().removeStoredCredentialById(c.getId()));
    return json(u);
  }

  /**
   * Revoke access: the member's email must be typed. The team role goes and their sessions end. A
   * member who never accepted the invitation is deleted.
   */
  public Map<String, Object> revoke(String id, String confirmEmail) {
    UserModel u = require(id);
    if (u.getEmail() == null
        || !u.getEmail().equalsIgnoreCase(Objects.toString(confirmEmail, "").trim()))
      throw WorkOSException.validation("confirm", "Type the member's email to confirm");
    requireAnotherAdmin(u);
    Map<String, Object> before = json(u);
    for (String r : TeamRoles.ROLES.keySet()) {
      RoleModel role = master.getRole(r);
      if (role != null && u.hasDirectRole(role)) u.deleteRoleMapping(role);
    }
    session
        .sessions()
        .getUserSessionsStream(master, u)
        .toList()
        .forEach(s -> session.sessions().removeUserSession(master, s));
    if (!"active".equals(before.get("status"))) session.users().removeUser(master, u);
    return before;
  }

  // ------------------------------------------------------------------ settings

  /** The team's name (the master realm display name) and the Admin Portal support email. */
  public Map<String, Object> settings(List<RealmModel> environments) {
    String dn = master.getDisplayName();
    String support =
        environments.stream()
            .map(r -> r.getAttribute(WorkOS.CONFIG_PORTAL_SUPPORT_EMAIL))
            .filter(Objects::nonNull)
            .findFirst()
            .orElse(null);
    return Json.obj()
        .with("object", "team_settings")
        .with("name", dn == null || dn.isBlank() ? master.getName() : dn)
        .with("support_email", support);
  }

  public void rename(String name) {
    if (name == null || name.isBlank()) throw WorkOSException.validation("name", "Enter a name");
    if (name.trim().length() > 255)
      throw WorkOSException.validation("name", "At most 255 characters");
    master.setDisplayName(name.trim());
  }

  static Map<String, Object> roles() {
    Map<String, Object> m = new LinkedHashMap<>();
    TeamRoles.ROLES.forEach((k, v) -> m.put(k, LABELS.get(k)));
    return m;
  }
}
