package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosIdMapEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgRoleEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.InvitationModel;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.UserModel;

/**
 * Brings this extension's state in line with changes made in Phase Two or the Keycloak admin console
 * (NS-02, NS-10): assigns WorkOS IDs, mirrors roles into new organizations, adopts and settles
 * invitations, and writes the events the WorkOS API would have written.
 */
@JBossLog
public final class Reconcile {
  private final Ctx ctx;
  private final Directory dir;
  private final Events events;

  public Reconcile(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
    this.events = new Events(ctx);
  }

  /** Organizations made in Phase Two: a shadow row (ID, creation time), the environment roles, an event. */
  public void newOrganizations() {
    List<String> missing =
        ctx.em
            .createQuery(
                "select o.id from ExtOrganizationEntity o where o.realmId = :r and not exists (select 1 from WosOrgEntity w where w.orgId = o.id)",
                String.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList();
    for (String id : missing) {
      OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, id);
      if (o == null) continue;
      dir.shadow(o);
      new Roles(ctx).mirrorInto(o);
      for (String d : o.getDomains()) dir.domainRow(o, d);
      events.emit(
          "organization.created",
          Events.without(dir.orgJson(o), "allow_profiles_outside_organization"),
          o.getId(),
          null);
    }
  }

  public void memberAdded(OrganizationModel o, String userId) {
    UserModel u = ctx.session.users().getUserById(ctx.realm, userId);
    if (u == null || Directory.isInternal(u) || !o.hasMembership(u)) return;
    events.emit(
        "organization_membership.created",
        Events.without(dir.membershipJson(o, u), "organization_name", "user"),
        o.getId(),
        null);
    invitations(o); // Phase Two deletes the email's invitations when a member is added
  }

  /** The Phase Two membership is already gone: report it from what is known here, end the member's sessions there, drop the ID. */
  public void memberRemoved(OrganizationModel o, String userId) {
    UserModel u = ctx.session.users().getUserById(ctx.realm, userId);
    String id =
        ctx.em
            .createQuery(
                "select e.publicId from WosIdMapEntity e where e.realmId = :r and e.kind = 'membership' and e.internalId = :i",
                String.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("i", o.getId() + ":" + userId)
            .getResultStream()
            .findFirst()
            .orElse(null);
    if (u != null && !Directory.isInternal(u) && id != null) {
      String now = Json.iso(ctx.now());
      events.emit(
          "organization_membership.deleted",
          Events.without(
              dir.membershipJson(
                  id, o, u, "active", List.of(new Roles(ctx).defaultRole()), now, now),
              "organization_name",
              "user"),
          o.getId(),
          null);
    }
    new Cleanup(ctx).membershipRemoved(o.getId(), userId);
  }

  /** A role made, changed or removed in Phase Two: an organization role unless it mirrors an environment role or is one of Phase Two's own. */
  public void role(OrganizationModel o, String slug, OperationType op) {
    if (slug == null) return;
    Roles roles = new Roles(ctx);
    if (op == OperationType.DELETE) {
      for (WosOrgRoleEntity e :
          ctx.em
              .createQuery(
                  "select r from WosOrgRoleEntity r where r.orgId = :o and r.slug = :s",
                  WosOrgRoleEntity.class)
              .setParameter("o", o.getId())
              .setParameter("s", slug)
              .getResultList()) {
        events.emit(
            "organization_role.deleted",
            Json.obj()
                .with("name", e.name)
                .with("slug", e.slug)
                .with("object", "organization_role")
                .with("created_at", Json.iso(e.createdAt))
                .with("updated_at", Json.iso(ctx.now()))
                .with("description", e.description)
                .with(
                    "permissions",
                    Json.read("{\"p\":" + (e.permissions == null ? "[]" : e.permissions) + "}")
                        .get("p"))
                .with("organization_id", dir.orgId(o))
                .with("resource_type_slug", "organization"),
            o.getId(),
            null);
        ctx.em.remove(e);
      }
      return;
    }
    if (!roles.isOrgRole(o, slug)) return;
    Map<String, Object> j = roles.orgRoleJson(o, slug); // adopts it on first sight
    events.emit(
        op == OperationType.CREATE ? "organization_role.created" : "organization_role.updated",
        Json.obj()
            .with("name", j.get("name"))
            .with("slug", slug)
            .with("object", "organization_role")
            .with("created_at", j.get("created_at"))
            .with("updated_at", j.get("updated_at"))
            .with("description", j.get("description"))
            .with("permissions", j.get("permissions"))
            .with("organization_id", dir.orgId(o))
            .with("resource_type_slug", "organization"),
        o.getId(),
        null);
  }

  public void connectionRemoved(String alias) {
    WosIdMapEntity e =
        ctx.em
            .createQuery(
                "select e from WosIdMapEntity e where e.realmId = :r and e.kind = 'connection' and e.internalId = :i",
                WosIdMapEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("i", alias)
            .getResultStream()
            .findFirst()
            .orElse(null);
    if (e == null) return;
    events.emit(
        "connection.deleted",
        Json.obj()
            .with("object", "connection")
            .with("id", e.getPublicId())
            .with("name", alias)
            .with("state", "inactive"));
    ctx.em.remove(e);
  }

  /**
   * NS-10 for one organization.
   * <ul>
   *   <li>A Phase Two invitation with no row here was made in Phase Two: it is adopted (ID, token, 7-day expiry).
   *   <li>A mirrored invitation whose Phase Two row is gone was resolved in Phase Two. If its email is now a
   *       member, it was accepted there: marked accepted, unless it had expired, in which case the membership
   *       is removed and the refusal logged. Otherwise it was deleted there: marked revoked.
   * </ul>
   */
  public void invitations(OrganizationModel o) {
    Invitations inv = new Invitations(ctx);
    Roles roles = new Roles(ctx);
    for (InvitationModel p2 : o.getInvitationsStream().toList()) {
      boolean known =
          ctx.em
                  .createQuery(
                      "select count(i) from WosInvitationEntity i where i.p2InvitationId = :p",
                      Long.class)
                  .setParameter("p", p2.getId())
                  .getSingleResult()
              > 0;
      if (known || p2.getEmail() == null) continue;
      List<String> slugs = new ArrayList<>();
      for (String r : p2.getRoles())
        if (roles.envRole(r) != null || roles.isOrgRole(o, r)) slugs.add(r);
      if (slugs.isEmpty()) slugs.add(roles.defaultRole());
      UserModel inviter = p2.getInviter();
      WosInvitationEntity i =
          inv.newRow(
              p2.getEmail().toLowerCase(),
              o,
              inviter == null || Directory.isInternal(inviter) ? null : inviter,
              slugs,
              ctx.now() + Invitations.DEFAULT_DAYS * 86_400_000L);
      i.p2InvitationId = p2.getId();
      events.emit(
          "invitation.created",
          Events.without(inv.json(i), "token", "accept_invitation_url"),
          o.getId(),
          null);
    }
    for (WosInvitationEntity i :
        ctx.em
            .createQuery(
                "select i from WosInvitationEntity i where i.realmId = :r and i.orgId = :o and i.state = 'pending' and i.p2InvitationId is not null",
                WosInvitationEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("o", o.getId())
            .getResultList()) {
      if (o.getInvitation(i.p2InvitationId) != null) continue;
      i.p2InvitationId = null;
      UserModel u = dir.userByEmail(i.email);
      if (u != null && o.hasMembership(u)) {
        if (i.expiresAt < ctx.now()) {
          log.warnf(
              "Invitation %s to %s had expired when it was accepted through Phase Two; the membership of user %s in organization %s is removed",
              i.id, i.email, u.getId(), o.getId());
          o.revokeMembership(u);
          new Cleanup(ctx).membershipRemoved(o.getId(), u.getId());
          continue; // it reads as expired
        }
        dir.assignMembershipId(o, u, i.membershipId);
        i.state = "accepted";
        i.acceptedAt = ctx.now();
        i.acceptedUserId = u.getId();
        i.updatedAt = ctx.now();
        events.emit(
            "invitation.accepted",
            Events.without(inv.json(i), "token", "accept_invitation_url"),
            o.getId(),
            null);
        events.emit(
            "organization_membership.created",
            Events.without(dir.membershipJson(o, u), "organization_name", "user"),
            o.getId(),
            null);
      } else if (i.expiresAt >= ctx.now()) {
        inv.markRevoked(i);
      }
    }
  }

  private static final java.util.concurrent.ScheduledExecutorService LATER =
      java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
          r -> {
            Thread t = new Thread(r, "workos-reconcile");
            t.setDaemon(true);
            return t;
          });

  /**
   * Settles an organization's invitations shortly after the request that is running now has committed.
   * Needed for Phase Two's /orgs/me/invitations: it raises its event from a nested transaction that cannot
   * see the change it reports, so reconciling inside the listener would find nothing to do.
   */
  public static void invitationsLater(
      org.keycloak.models.KeycloakSessionFactory factory, String realmId, String orgId) {
    for (long delay : new long[] {300, 3000})
      LATER.schedule(
          () -> {
            try {
              org.keycloak.models.utils.KeycloakModelUtils.runJobInTransaction(
                  factory,
                  s -> {
                    org.keycloak.models.RealmModel realm = s.realms().getRealm(realmId);
                    if (realm == null) return;
                    s.getContext().setRealm(realm);
                    Ctx c = new Ctx(s, realm);
                    OrganizationModel o = new Directory(c).orgs().getOrganizationById(realm, orgId);
                    if (o != null) new Reconcile(c).invitations(o);
                  });
            } catch (Throwable e) {
              log.warn("Deferred invitation reconciliation failed", e);
            }
          },
          delay,
          java.util.concurrent.TimeUnit.MILLISECONDS);
  }

  /** The safety net for Phase Two paths that raise no event: settles every organization that has a mirrored invitation. */
  public void allInvitations() {
    for (String orgId :
        ctx.em
            .createQuery(
                "select distinct i.orgId from WosInvitationEntity i where i.realmId = :r and i.state = 'pending' and i.p2InvitationId is not null",
                String.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList()) {
      OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, orgId);
      if (o != null) invitations(o);
    }
  }
}
