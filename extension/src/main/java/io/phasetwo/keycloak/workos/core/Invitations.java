package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.resource.Api;
import io.phasetwo.keycloak.workos.resource.Keyset;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.InvitationModel;
import io.phasetwo.service.model.OrganizationModel;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.email.EmailTemplateProvider;
import org.keycloak.models.ClientModel;
import org.keycloak.models.UserModel;
import org.keycloak.storage.adapter.InMemoryUserAdapter;

/**
 * Invitations (NS-09, NS-10). WOS_INVITATION is the record: token (hash for lookup, ciphertext for
 * display), expiry, state, inviter, roles. While an invitation to an organization is pending, a
 * Phase Two invitation row mirrors it, so Phase Two's portal shows it; the row is removed on accept,
 * revoke or expiry. Acceptance creates the Phase Two membership with the invitation's roles.
 */
@JBossLog
public final class Invitations {
  public static final String INVITATION_URL_ATTR = "workos.invitation_url";
  public static final int DEFAULT_DAYS = 7;

  private final Ctx ctx;
  private final Directory dir;
  private final Events events;

  public Invitations(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
    this.events = new Events(ctx);
  }

  @SuppressWarnings("unchecked")
  public static List<String> roleSlugs(WosInvitationEntity i) {
    try {
      return i.roleSlugs == null
          ? List.of()
          : (List<String>) Json.MAPPER.readValue(i.roleSlugs, List.class);
    } catch (Exception e) {
      return List.of();
    }
  }

  public String state(WosInvitationEntity i) {
    return "pending".equals(i.state) && i.expiresAt != null && i.expiresAt < ctx.now()
        ? "expired"
        : i.state;
  }

  // ------------------------------------------------------------------ lookups

  public WosInvitationEntity find(String id) {
    WosInvitationEntity i = id == null ? null : ctx.em.find(WosInvitationEntity.class, id);
    return i != null && ctx.realm.getId().equals(i.realmId) ? i : null;
  }

  public WosInvitationEntity require(String id) {
    WosInvitationEntity i = find(id);
    if (i == null) throw WorkOSException.notFound("Invite", id);
    return i;
  }

  /** By token, in this environment only. A token of another environment is unknown here. */
  public WosInvitationEntity byToken(String token) {
    if (token == null || token.isBlank()) return null;
    return ctx.em
        .createQuery(
            "select i from WosInvitationEntity i where i.tokenHash = :h and i.realmId = :r",
            WosInvitationEntity.class)
        .setParameter("h", Ids.sha256(token))
        .setParameter("r", ctx.realm.getId())
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  /** The open invitation of this email to this organization (null organization: to the application), or null. */
  public WosInvitationEntity pendingFor(OrganizationModel o, String email) {
    if (email == null) return null;
    String q =
        "select i from WosInvitationEntity i where i.realmId = :r and i.email = :e and i.state = 'pending' and i.expiresAt > :now and "
            + (o == null ? "i.orgId is null" : "i.orgId = :o");
    var query =
        ctx.em
            .createQuery(q, WosInvitationEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("e", email.trim().toLowerCase())
            .setParameter("now", ctx.now());
    if (o != null) query.setParameter("o", o.getId());
    return query.getResultStream().findFirst().orElse(null);
  }

  public WosInvitationEntity pendingByMembershipId(String membershipId) {
    if (membershipId == null) return null;
    return ctx.em
        .createQuery(
            "select i from WosInvitationEntity i where i.realmId = :r and i.membershipId = :m and i.state = 'pending' and i.expiresAt > :now",
            WosInvitationEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("m", membershipId)
        .setParameter("now", ctx.now())
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  public Map<String, Object> json(WosInvitationEntity i) {
    OrganizationModel o =
        i.orgId == null ? null : dir.orgs().getOrganizationById(ctx.realm, i.orgId);
    UserModel inviter =
        i.inviterUserId == null
            ? null
            : ctx.session.users().getUserById(ctx.realm, i.inviterUserId);
    UserModel accepted =
        i.acceptedUserId == null
            ? null
            : ctx.session.users().getUserById(ctx.realm, i.acceptedUserId);
    String token = Crypto.decrypt(ctx.session, ctx.realm, i.tokenEnc);
    List<String> slugs = roleSlugs(i);
    return Json.obj()
        .with("object", "invitation")
        .with("id", i.id)
        .with("email", i.email)
        .with("state", state(i))
        .with("accepted_at", Json.iso(i.acceptedAt))
        .with("revoked_at", Json.iso(i.revokedAt))
        .with("expires_at", Json.iso(i.expiresAt))
        .with("organization_id", o == null ? null : dir.orgId(o))
        .with("inviter_user_id", inviter == null ? null : dir.userId(inviter))
        .with("accepted_user_id", accepted == null ? null : dir.userId(accepted))
        .with("role_slug", slugs.isEmpty() ? null : slugs.get(0))
        .with("created_at", Json.iso(i.createdAt))
        .with("updated_at", Json.iso(i.updatedAt))
        .with("token", token)
        .with("accept_invitation_url", token == null ? null : acceptUrl(token));
  }

  private Map<String, Object> eventData(WosInvitationEntity i) {
    return Events.without(json(i), "token", "accept_invitation_url");
  }

  /**
   * Where the invitation email points. With {@code workos.invitation_url} set on the environment, the
   * application's own page ({@code ?invitation_token=}); otherwise this server's {@code /user_management/invite},
   * which remembers the token and sends the browser to the application's sign-in endpoint.
   */
  public String acceptUrl(String token) {
    String app = ctx.realm.getAttribute(INVITATION_URL_ATTR);
    if (app != null && !app.isBlank())
      return app + (app.contains("?") ? "&" : "?") + "invitation_token=" + token;
    ClientModel c = defaultApplication();
    return ctx.origin()
        + "/user_management/invite?invitation_token="
        + token
        + (c == null ? "" : "&client_id=" + c.getClientId());
  }

  public ClientModel defaultApplication() {
    String id = ctx.realm.getAttribute("workos.default_client_id");
    Clients clients = new Clients(ctx);
    if (id != null && clients.find(id) != null) return clients.find(id);
    return ctx.realm
        .getClientsStream()
        .filter(c -> c.isEnabled() && "true".equals(c.getAttribute(Clients.APP_ATTR)))
        .min(Comparator.comparing(ClientModel::getClientId))
        .orElse(null);
  }

  // ------------------------------------------------------------------ send, resend, revoke

  public Map<String, Object> send(Map<String, Object> b) {
    String email =
        b.get("email") == null ? null : String.valueOf(b.get("email")).trim().toLowerCase();
    if (!Users.validEmail(email))
      throw Api.invalidParameters("email_required", "Email must be a valid email address.");
    OrganizationModel o =
        b.get("organization_id") == null
            ? null
            : dir.requireOrg(String.valueOf(b.get("organization_id")));
    UserModel inviter =
        b.get("inviter_user_id") == null
            ? null
            : dir.requireUser(String.valueOf(b.get("inviter_user_id")));
    int days = DEFAULT_DAYS;
    if (b.get("expires_in_days") != null) {
      try {
        days = Integer.parseInt(String.valueOf(b.get("expires_in_days")));
      } catch (NumberFormatException e) {
        days = 0;
      }
      if (days < 1)
        throw new WorkOSException(
            400,
            Json.obj()
                .with("message", "Expires in days must be greater than 1.")
                .with("code", "expires_in_days_too_short"));
      if (days > 30)
        throw new WorkOSException(
            400,
            Json.obj()
                .with("message", "Expires in days must be less than or equal to 30.")
                .with("code", "expires_in_days_too_long"));
    }
    Roles roles = new Roles(ctx);
    List<String> slugs = List.of();
    if (o != null) {
      roles.mirrorInto(o);
      String slug =
          b.get("role_slug") == null ? roles.defaultRole() : String.valueOf(b.get("role_slug"));
      roles.validateRole(o, slug, 400);
      slugs = List.of(slug);
    }
    UserModel existing = dir.userByEmail(email);
    if (o != null) {
      if (pendingFor(o, email) != null)
        throw new WorkOSException(
            400,
            Json.obj()
                .with("message", "Email already invited to organization.")
                .with("code", "email_already_invited_to_organization"));
      if (existing != null && o.hasMembership(existing))
        throw new WorkOSException(
            400,
            Json.obj()
                .with("message", "User already a member of organization.")
                .with("code", "user_already_organization_member"));
    } else {
      if (pendingFor(null, email) != null)
        throw new WorkOSException(
            400,
            Json.obj()
                .with("message", "Email already invited.")
                .with("code", "email_already_invited"));
      if (existing != null)
        throw new WorkOSException(
            400,
            Json.obj().with("message", "User already exists.").with("code", "user_already_exists"));
    }
    WosInvitationEntity i = newRow(email, o, inviter, slugs, ctx.now() + days * 86_400_000L);
    if (o != null) mirror(i, o, inviter, slugs);
    mail(i, o, inviter);
    events.emit("invitation.created", eventData(i), i.orgId, null);
    return json(i);
  }

  WosInvitationEntity newRow(
      String email, OrganizationModel o, UserModel inviter, List<String> slugs, long expiresAt) {
    String token = Ids.base62(25);
    WosInvitationEntity i = new WosInvitationEntity();
    i.id = Ids.id("invitation");
    i.realmId = ctx.realm.getId();
    i.email = email;
    i.orgId = o == null ? null : o.getId();
    i.state = "pending";
    i.tokenHash = Ids.sha256(token);
    i.tokenEnc = Crypto.encrypt(ctx.session, ctx.realm, token);
    i.expiresAt = expiresAt;
    i.inviterUserId = inviter == null ? null : inviter.getId();
    i.roleSlugs = Json.write(slugs);
    i.membershipId = o == null ? null : Ids.id("om");
    i.createdAt = ctx.now();
    i.updatedAt = ctx.now();
    ctx.em.persist(i);
    return i;
  }

  /** The Phase Two row that mirrors a pending invitation. Phase Two allows one per organization and email. */
  private void mirror(
      WosInvitationEntity i, OrganizationModel o, UserModel inviter, List<String> slugs) {
    o.revokeInvitations(
        i.email); // a leftover Phase Two row for this email would break its unique key
    ctx.em.flush();
    InvitationModel m = o.addInvitation(i.email, inviter != null ? inviter : dir.internalUser());
    m.setRoles(slugs);
    m.setUrl(acceptUrl(Crypto.decrypt(ctx.session, ctx.realm, i.tokenEnc)));
    m.setSingleAttribute("workos.id", i.id);
    i.p2InvitationId = m.getId();
  }

  void unmirror(WosInvitationEntity i) {
    if (i.p2InvitationId == null || i.orgId == null) return;
    OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, i.orgId);
    if (o != null && o.getInvitation(i.p2InvitationId) != null)
      o.revokeInvitation(i.p2InvitationId);
    i.p2InvitationId = null;
  }

  private void mail(WosInvitationEntity i, OrganizationModel o, UserModel inviter) {
    if (ctx.realm.getSmtpConfig() == null || ctx.realm.getSmtpConfig().isEmpty()) return;
    try {
      UserModel to = dir.userByEmail(i.email);
      if (to == null) {
        InMemoryUserAdapter mem =
            new InMemoryUserAdapter(ctx.session, ctx.realm, "invitee-" + i.id);
        mem.setEmail(i.email);
        mem.setUsername(i.email);
        to = mem;
      }
      String target =
          o != null
              ? dir.orgName(o)
              : (ctx.realm.getDisplayName() != null
                  ? ctx.realm.getDisplayName()
                  : ctx.realm.getName());
      Map<String, Object> attrs = new HashMap<>();
      attrs.put("link", acceptUrl(Crypto.decrypt(ctx.session, ctx.realm, i.tokenEnc)));
      attrs.put("target", target);
      attrs.put(
          "expires",
          DateTimeFormatter.ofPattern("d MMMM uuuu")
              .withZone(ZoneOffset.UTC)
              .format(Instant.ofEpochMilli(i.expiresAt)));
      if (inviter != null)
        attrs.put(
            "inviterName",
            inviter.getFirstName() != null
                ? (inviter.getFirstName()
                    + (inviter.getLastName() != null ? " " + inviter.getLastName() : ""))
                : inviter.getEmail());
      ctx.session
          .getProvider(EmailTemplateProvider.class)
          .setRealm(ctx.realm)
          .setUser(to)
          .send("workosInvitationSubject", List.of(target), "workos-invitation.ftl", attrs);
    } catch (Exception e) {
      log.warnf(e, "Could not send invitation %s", i.id);
    }
  }

  public Map<String, Object> resend(String id) {
    WosInvitationEntity i = require(id);
    switch (state(i)) {
      case "accepted" ->
          throw new WorkOSException(
              400,
              Json.obj()
                  .with("message", "Invite has already been accepted.")
                  .with("code", "invite_accepted"));
      case "revoked" ->
          throw new WorkOSException(
              400,
              Json.obj()
                  .with("message", "Invite has been revoked.")
                  .with("code", "invite_revoked"));
      case "expired" ->
          throw new WorkOSException(
              400,
              Json.obj().with("message", "Invite has expired.").with("code", "invite_expired"));
      default -> {}
    }
    i.updatedAt = ctx.now();
    mail(
        i,
        i.orgId == null ? null : dir.orgs().getOrganizationById(ctx.realm, i.orgId),
        i.inviterUserId == null
            ? null
            : ctx.session.users().getUserById(ctx.realm, i.inviterUserId));
    events.emit("invitation.resent", eventData(i), i.orgId, null);
    return json(i);
  }

  public Map<String, Object> revoke(String id) {
    WosInvitationEntity i = require(id);
    if (!"pending".equals(state(i)))
      throw new WorkOSException(
          400,
          Json.obj().with("message", "Invite is not pending.").with("code", "invite_not_pending"));
    markRevoked(i);
    return json(i);
  }

  void markRevoked(WosInvitationEntity i) {
    unmirror(i);
    i.state = "revoked";
    i.revokedAt = ctx.now();
    i.updatedAt = ctx.now();
    events.emit("invitation.revoked", eventData(i), i.orgId, null);
  }

  // ------------------------------------------------------------------ acceptance

  /** POST /invitations/{id}/accept: accepts for the user with the invitation's email, creating that user if there is none. */
  public Map<String, Object> accept(String id) {
    WosInvitationEntity i = require(id);
    switch (state(i)) {
      case "accepted" ->
          throw new WorkOSException(
              400,
              Json.obj()
                  .with(
                      "message",
                      "Invite has an accepted user ID but is still pending authentication.")
                  .with("code", "invite_has_accepted_user_id"));
      case "pending" -> {}
      default ->
          throw new WorkOSException(
              400,
              Json.obj().with("message", "Invite is not valid.").with("code", "invalid_invite"));
    }
    UserModel u = dir.userByEmail(i.email);
    if (u == null) {
      u = ctx.session.users().addUser(ctx.realm, i.email);
      u.setEmail(i.email);
      u.setEnabled(true);
      u.setEmailVerified(false);
      dir.userId(u);
      events.emit("user.created", dir.userJson(u));
    }
    acceptFor(i, u);
    return json(i);
  }

  /** Marks the invitation accepted by this user and, for an organization invitation, creates the membership with its roles. */
  public OrganizationModel acceptFor(WosInvitationEntity i, UserModel u) {
    OrganizationModel o =
        i.orgId == null ? null : dir.orgs().getOrganizationById(ctx.realm, i.orgId);
    unmirror(i);
    ctx.em.flush();
    if (o != null) {
      List<String> slugs = roleSlugs(i);
      if (slugs.isEmpty()) slugs = List.of(new Roles(ctx).defaultRole());
      if (!o.hasMembership(u)) new Members(ctx).add(o, u, slugs, i.membershipId);
      else if ("inactive".equals(dir.status(o, u)))
        o.getMembershipDetails(u).removeAttribute(Directory.STATUS_ATTR);
    }
    i.state = "accepted";
    i.acceptedAt = ctx.now();
    i.acceptedUserId = u.getId();
    i.updatedAt = ctx.now();
    events.emit("invitation.accepted", eventData(i), i.orgId, null);
    return o;
  }

  /** What a sign-in may do with an invitation token it was given. */
  public record Redeemable(WosInvitationEntity invitation) {}

  /**
   * Checks an invitation token offered to a sign-in grant, before the credentials are spent on it.
   * Unknown token: 404 "Invite not found" (captured). Used, revoked or expired: 400 invitation_invalid.
   */
  public WosInvitationEntity redeemable(String token) {
    WosInvitationEntity i = byToken(token);
    if (i == null) throw WorkOSException.notFound("Invite", token);
    if (!"pending".equals(state(i)))
      throw WorkOSException.oauth(
          400,
          "invitation_invalid",
          "The invitation is not found, expired, or has already been used.");
    return i;
  }

  /**
   * Redeems for the signed-in user if the invitation is theirs. An invitation addressed to another
   * email is left untouched and the sign-in goes on without it, as real WorkOS does (captured).
   * Accepting through the invited address proves the mailbox, so the email counts as verified.
   */
  public OrganizationModel redeem(WosInvitationEntity i, UserModel u) {
    if (i == null
        || u.getEmail() == null
        || !u.getEmail().equalsIgnoreCase(i.email)
        || !"pending".equals(state(i))) return null;
    if (!u.isEmailVerified()) u.setEmailVerified(true);
    return acceptFor(i, u);
  }

  // ------------------------------------------------------------------ list

  public Keyset.Source<WosInvitationEntity> source(String email, OrganizationModel org) {
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String publicId) {
        WosInvitationEntity i = find(publicId);
        return i == null ? null : new Keyset.Key(i.createdAt, i.id);
      }

      @Override
      public List<Keyset.Row<WosInvitationEntity>> fetch(Keyset.Key bound, boolean asc, int n) {
        Map<String, Object> p = new HashMap<>();
        p.put("r", ctx.realm.getId());
        String where = "i.realmId = :r";
        if (email != null) {
          where += " and i.email = :e";
          p.put("e", email.trim().toLowerCase());
        }
        if (org != null) {
          where += " and i.orgId = :o";
          p.put("o", org.getId());
        }
        List<Keyset.Row<WosInvitationEntity>> out = new ArrayList<>();
        for (Object[] r :
            Keyset.query(
                ctx.em,
                "select i from WosInvitationEntity i",
                where,
                "i.createdAt",
                "i.id",
                p,
                bound == null ? null : bound.t(),
                bound == null ? null : bound.id(),
                asc,
                n)) {
          WosInvitationEntity i = (WosInvitationEntity) r[0];
          out.add(new Keyset.Row<>(i, new Keyset.Key(i.createdAt, i.id)));
        }
        return out;
      }
    };
  }
}
