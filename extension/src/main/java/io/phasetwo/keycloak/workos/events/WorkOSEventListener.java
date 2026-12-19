package io.phasetwo.keycloak.workos.events;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Events;
import io.phasetwo.keycloak.workos.core.OrgPolicies;
import io.phasetwo.keycloak.workos.core.Reconcile;
import io.phasetwo.service.model.OrganizationModel;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.events.Details;
import org.keycloak.events.Event;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.admin.AdminEvent;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;

/**
 * Adopts and reports changes made outside the WorkOS API. It runs inside the transaction of the
 * change it hears about, so what it writes commits or rolls back with that change.
 *
 * <p>What it cannot hear is listed in docs/supported-operations.md ("coverage leaks"): Phase Two
 * paths that raise no Keycloak event (research appendix C §A10).
 */
@JBossLog
public class WorkOSEventListener implements EventListenerProvider {
  private final KeycloakSession session;

  public WorkOSEventListener(KeycloakSession session) {
    this.session = session;
  }

  @Override
  public void close() {}

  private Ctx ctx(String realmId) {
    RealmModel realm = realmId == null ? null : session.realms().getRealm(realmId);
    return WorkOSEventListenerFactory.isEnvironment(realm) ? new Ctx(session, realm) : null;
  }

  private static String seg(String path, String name) {
    if (path == null) return null;
    Matcher m = Pattern.compile("(?:^|/)" + name + "/([^/?]+)").matcher(path);
    return m.find() ? m.group(1) : null;
  }

  /**
   * keycloak-scim-server 1.10.0.2: {@code AdminEventController} sends its events with {@code
   * authDetails.userId = "SCIM_CLIENT"} and no client.
   */
  static boolean fromScim(AdminEvent e) {
    return e.getAuthDetails() != null
        && "SCIM_CLIENT".equals(e.getAuthDetails().getUserId())
        && e.getAuthDetails().getClientId() == null;
  }

  /** The user a membership event without a user in its path names in its details, or null. */
  private String detailUser(Ctx ctx, AdminEvent e) {
    if (e.getDetails() == null) return null;
    String name = e.getDetails().get(UserModel.USERNAME);
    UserModel u = name == null ? null : session.users().getUserByUsername(ctx.realm, name);
    String email = e.getDetails().get(UserModel.EMAIL);
    if (u == null && email != null) u = session.users().getUserByEmail(ctx.realm, email);
    return u == null ? null : u.getId();
  }

  // ------------------------------------------------------------------ user events (self-service,
  // sign-up, Phase Two)

  @Override
  public void onEvent(Event e) {
    try {
      if (WorkOSEventListenerFactory.viaApi(session)) return;
      Ctx ctx = ctx(e.getRealmId());
      if (ctx == null
          || e.getError() != null
              && e.getType() != org.keycloak.events.EventType.CUSTOM_REQUIRED_ACTION_ERROR) return;
      Directory dir = new Directory(ctx);
      UserModel u =
          e.getUserId() == null ? null : session.users().getUserById(ctx.realm, e.getUserId());
      switch (e.getType()) {
        case REGISTER -> {
          if (u != null && !Directory.isInternal(u)) {
            ssoEmailVerified(ctx, dir, u, e);
            dir.userId(u);
            new Events(ctx).emit("user.created", dir.userJson(u));
          }
        }
        case UPDATE_PROFILE, UPDATE_EMAIL, VERIFY_EMAIL -> {
          if (u != null && !Directory.isInternal(u)) {
            dir.touchUser(u);
            new Events(ctx).emit("user.updated", dir.userJson(u));
          }
        }
        // Phase Two's /orgs/me/invitations accept and reject raise only this user event (appendix C
        // §A10)
        case CUSTOM_REQUIRED_ACTION, CUSTOM_REQUIRED_ACTION_ERROR -> {
          String orgId = e.getDetails() == null ? null : e.getDetails().get("org_id");
          if (orgId != null) Reconcile.invitationsLater(session, ctx.realm.getId(), orgId);
        }
        default -> {}
      }
    } catch (Exception x) {
      log.warnf(x, "WorkOS listener: user event %s", e.getType());
    }
  }

  /**
   * A user made by a first sign-in through an organization's connection, with an email on a verified
   * domain of that organization, has a verified email, whether or not the connection trusts the
   * IdP's emails (D-131): the connections TwerkOS makes do, idp-wizard's do not, and the API answers
   * the same for both.
   */
  private void ssoEmailVerified(Ctx ctx, Directory dir, UserModel u, Event e) {
    String alias = e.getDetails() == null ? null : e.getDetails().get(Details.IDENTITY_PROVIDER);
    if (alias == null || u.isEmailVerified() || u.getEmail() == null) return;
    IdentityProviderModel idp = session.identityProviders().getByAlias(alias);
    if (idp == null || !Directory.isEnterprise(idp)) return;
    OrganizationModel o = dir.ownerOrg(idp);
    if (o != null && new OrgPolicies(ctx).isDomainMember(o, u.getEmail())) u.setEmailVerified(true);
  }

  // ------------------------------------------------------------------ admin events (admin console,
  // Phase Two API and portal)

  @Override
  public void onEvent(AdminEvent e, boolean includeRepresentation) {
    try {
      if (WorkOSEventListenerFactory.viaApi(session)) return;
      Ctx ctx = ctx(e.getRealmId());
      if (ctx == null || e.getError() != null) return;
      String type = e.getResourceTypeAsString(), path = e.getResourcePath();
      OperationType op = e.getOperationType();
      log.debugf("admin event %s %s %s", type, op, path);
      Directory dir = new Directory(ctx);
      Events events = new Events(ctx);
      Reconcile rec = new Reconcile(ctx);
      // Phase Two's API: orgs/{id}/…; its SCIM server: organizations/{id}/members[/{uid}]
      String orgId = seg(path, "orgs");
      if (orgId == null) orgId = seg(path, "organizations");
      OrganizationModel o = orgId == null ? null : dir.orgs().getOrganizationById(ctx.realm, orgId);
      switch (type == null ? "" : type) {
        case "USER" -> {
          if (path == null || !path.matches("users/[^/]+")) return;
          UserModel u = session.users().getUserById(ctx.realm, seg(path, "users"));
          if (u == null || Directory.isInternal(u)) return;
          if (op == OperationType.CREATE) {
            dir.userId(u);
            events.emit("user.created", dir.userJson(u));
          } else if (op == OperationType.UPDATE) {
            dir.touchUser(u);
            events.emit("user.updated", dir.userJson(u));
          }
        }
        case "ORGANIZATION" -> {
          if (op == OperationType.CREATE) rec.newOrganizations();
          else if (op == OperationType.UPDATE && o != null) {
            dir.touchOrg(o);
            events.emit(
                "organization.updated",
                Events.without(dir.orgJson(o), "allow_profiles_outside_organization"),
                o.getId(),
                null);
          }
        }
        case "ORGANIZATION_MEMBERSHIP" -> {
          if (o == null) return;
          if (fromScim(e)) {
            // scim/ScimUsers reports a SCIM membership itself, directory-managed and with the
            // directory user's custom attributes, which do not exist yet here (D-95); Phase Two
            // still drops the new member's invitations
            if (op == OperationType.CREATE) rec.invitations(o);
            return;
          }
          String userId = seg(path, "members");
          if (userId == null && op == OperationType.CREATE) userId = detailUser(ctx, e);
          if (userId == null) return;
          if (op == OperationType.CREATE) rec.memberAdded(o, userId);
          else if (op == OperationType.DELETE) rec.memberRemoved(o, userId);
        }
        case "ORGANIZATION_ROLE_MAPPING" -> {
          String userId = seg(path, "users");
          UserModel u =
              o == null || userId == null ? null : session.users().getUserById(ctx.realm, userId);
          if (u != null && !Directory.isInternal(u) && dir.isMember(o, u)) {
            dir.touchMembership(o, u);
            events.emit(
                "organization_membership.updated",
                Events.without(dir.membershipJson(o, u), "organization_name", "user"),
                o.getId(),
                null);
          }
        }
        case "ORGANIZATION_ROLE" -> {
          if (o != null) rec.role(o, seg(path, "roles"), op);
        }
        case "INVITATION" -> {
          if (o != null) rec.invitations(o);
        }
        case "DOMAIN" -> {
          String domain = seg(path, "domains");
          if (o != null
              && domain != null
              && o.getDomain(domain) != null
              && o.getDomain(domain).isVerified()) {
            dir.domainRow(o, domain).setUpdatedAt(ctx.now());
            events.emit("organization_domain.verified", dir.domainJson(o, domain), o.getId(), null);
          }
        }
        case "IDENTITY_PROVIDER" -> {
          String alias = seg(path, "instances");
          if (op == OperationType.DELETE && alias != null && path.matches(".*instances/[^/]+"))
            rec.connectionRemoved(alias);
        }
        default -> {}
      }
    } catch (Exception x) {
      log.warnf(
          x,
          "WorkOS listener: admin event %s %s",
          e.getResourceTypeAsString(),
          e.getOperationType());
    }
  }
}
