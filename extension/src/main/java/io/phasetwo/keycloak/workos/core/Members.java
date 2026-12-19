package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationMemberModel;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.UserModel;

/**
 * Organization memberships: Phase Two memberships plus WorkOS's status (NS-11). {@code inactive} is
 * the member attribute {@code workos.status}; {@code pending} is derived from an open invitation of
 * an existing user and has no Phase Two membership yet.
 */
public final class Members {
  /** The roles a directory's deprovisioning replaced with the default role, for its reactivation (D-129). */
  static final String ROLES_BEFORE_ATTR = "workos.roles_before_deprovision";

  private final Ctx ctx;
  private final Directory dir;
  private final Roles roles;
  private final Events events;

  public Members(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
    this.roles = new Roles(ctx);
    this.events = new Events(ctx);
  }

  /** A membership row of a list: an actual member, or a pending one standing for an invitation. */
  public record Item(OrganizationModel org, UserModel user, WosInvitationEntity pending) {}

  private static Map<String, Object> eventData(Map<String, Object> json) {
    return Events.without(json, "organization_name", "user");
  }

  private void emit(String name, OrganizationModel o, UserModel u) {
    events.emit(name, eventData(dir.membershipJson(o, u)), o.getId(), null);
  }

  void emitDeleted(OrganizationModel o, UserModel u) {
    // a removed membership was reported deleted already (D-129)
    if (dir.removed(o, u)) return;
    emit("organization_membership.deleted", o, u);
  }

  @SuppressWarnings("unchecked")
  private List<String> rolesIn(Map<String, Object> b) {
    boolean one = b.get("role_slug") != null, many = b.get("role_slugs") != null;
    if (one && many)
      throw new WorkOSException(
          422,
          Json.obj()
              .with("code", "invalid_request_parameters")
              .with(
                  "message",
                  "The role_slug parameter cannot be used when role_slugs is provided."));
    if (many) {
      if (!roles.multipleRoles())
        throw new WorkOSException(
            422,
            Json.obj()
                .with("code", "multiple_roles_not_enabled")
                .with("message", "Multiple roles is not enabled for this environment."));
      if (!(b.get("role_slugs") instanceof List<?> l) || l.isEmpty()) throw Roles.invalidRole(422);
      return ((List<Object>) l).stream().map(String::valueOf).distinct().toList();
    }
    return one ? List.of(String.valueOf(b.get("role_slug"))) : null;
  }

  public Map<String, Object> create(Map<String, Object> b) {
    List<String[]> errs = new ArrayList<>();
    if (!(b.get("user_id") instanceof String s) || s.isBlank())
      errs.add(new String[] {"user_id_string_required", "User Id must be a non-empty string."});
    if (!(b.get("organization_id") instanceof String s2) || s2.isBlank())
      errs.add(
          new String[] {
            "organization_id_string_required", "Organization Id must be a non-empty string."
          });
    if (!errs.isEmpty()) throw WorkOSException.invalidParameters(errs);
    String userId = (String) b.get("user_id"), orgId = (String) b.get("organization_id");
    List<String> given = rolesIn(b);
    OrganizationModel o = dir.requireOrg(orgId);
    UserModel u = dir.userByPublicId(userId);
    if (u == null)
      throw new WorkOSException(
          404,
          Json.obj()
              .with("code", "entities_not_found")
              .with("ids", List.of(userId, orgId))
              .with("message", "Multiple resources not found."));
    List<String> slugs = given != null ? given : List.of(roles.defaultRole());
    roles.mirrorInto(o);
    for (String s : slugs) roles.validateRole(o, s, 422);
    if (new Invitations(ctx).pendingFor(o, u.getEmail()) != null
        || (o.hasMembership(u) && "pending".equals(dir.status(o, u)))) throw pendingStatus();
    if (dir.removed(o, u)) {
      revive(o, u, null);
      roles.mirrorInto(o);
      roles.setRoles(o, u, slugs, 422);
      emit("organization_membership.created", o, u);
      return dir.membershipJson(o, u);
    }
    if (o.hasMembership(u)) {
      // WorkOS answers with the existing membership; one that was inactive becomes active with the
      // given or default role
      boolean inactive = "inactive".equals(dir.status(o, u));
      if (inactive) o.getMembershipDetails(u).removeAttribute(Directory.STATUS_ATTR);
      if (inactive || given != null) {
        roles.setRoles(o, u, slugs, 422);
        dir.touchMembership(o, u);
        emit("organization_membership.updated", o, u);
      }
      return dir.membershipJson(o, u);
    }
    return add(o, u, slugs, null);
  }

  /** WorkOS's answer to reactivating a pending membership. */
  private static WorkOSException pendingStatus() {
    return WorkOSException.coded(
        400,
        "cannot_reactivate_pending_organization_membership",
        "Pending organization memberships cannot be reactivated. The invite must be accepted instead.");
  }

  /** Creates the Phase Two membership with these roles. Used by create and by invitation acceptance. */
  Map<String, Object> add(
      OrganizationModel o, UserModel u, List<String> slugs, String membershipId) {
    o.grantMembership(u);
    if (membershipId != null) dir.assignMembershipId(o, u, membershipId);
    roles.mirrorInto(o);
    roles.setRoles(o, u, slugs, 422);
    emit("organization_membership.created", o, u);
    return dir.membershipJson(o, u);
  }

  public Map<String, Object> get(String id) {
    if (dir.membershipInternal(id) == null) {
      WosInvitationEntity i = new Invitations(ctx).pendingByMembershipId(id);
      UserModel u = i == null ? null : dir.userByEmail(i.getEmail());
      OrganizationModel o =
          u == null || i.getOrgId() == null
              ? null
              : dir.orgs().getOrganizationById(ctx.realm, i.getOrgId());
      if (o != null) return json(new Item(o, u, i));
    }
    Object[] m = dir.requireMembership(id);
    return dir.membershipJson((OrganizationModel) m[0], (UserModel) m[1]);
  }

  public Map<String, Object> update(String id, Map<String, Object> b) {
    Object[] m = dir.requireMembership(id);
    OrganizationModel o = (OrganizationModel) m[0];
    UserModel u = (UserModel) m[1];
    List<String> given = rolesIn(b);
    if (given != null) {
      roles.setRoles(o, u, given, 422);
      dir.touchMembership(o, u);
      emit("organization_membership.updated", o, u);
    }
    return dir.membershipJson(o, u);
  }

  public void delete(String id) {
    Object[] m = dir.requireMembership(id);
    OrganizationModel o = (OrganizationModel) m[0];
    UserModel u = (UserModel) m[1];
    if (dir.directoryManaged(o, u)) throw directoryManaged();
    remove(o, u);
  }

  /**
   * A removed membership (D-129) made again: a new membership for WorkOS, with a new ID ({@code id}
   * or a new one), active, not directory-managed, no roles kept. Emits nothing. False when the
   * membership is not removed.
   */
  boolean revive(OrganizationModel o, UserModel u, String id) {
    if (!dir.removed(o, u)) return false;
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    for (String k :
        List.of(
            Directory.STATUS_ATTR,
            Directory.DIRECTORY_INVITED_ATTR,
            Directory.DIRECTORY_MANAGED_ATTR,
            Directory.DIRECTORY_ID_ATTR,
            Directory.DIRECTORY_ADOPTED_ATTR,
            ROLES_BEFORE_ATTR)) mm.removeAttribute(k);
    dir.renewMembershipId(o, u, id);
    dir.touchMembership(o, u);
    return true;
  }

  /** Removes the membership, with {@code organization_membership.deleted}. */
  private void remove(OrganizationModel o, UserModel u) {
    dir.touchMembership(o, u);
    Map<String, Object> data = eventData(dir.membershipJson(o, u));
    o.revokeMembership(u);
    new Cleanup(ctx).membershipRemoved(o.getId(), u.getId());
    events.emit("organization_membership.deleted", data, o.getId(), null);
  }

  /**
   * Directory Sync's deprovisioning (D-3, D-129), as WorkOS's Directory Provisioning documents it: an
   * active membership becomes inactive, the user's sessions in the organization end and its roles
   * are reset to the default role (the roles it had are kept for its reactivation); a pending one
   * is deleted ({@code organization_membership.deleted}) with its invitation revoked. One event.
   * Returns true when the membership changed.
   */
  public boolean deprovision(OrganizationModel o, UserModel u) {
    if (o == null || u == null || !o.hasMembership(u)) return false;
    String status = dir.status(o, u);
    if ("pending".equals(status)) {
      // deleted for WorkOS, kept underneath for Phase Two's SCIM scope (Directory.REMOVED)
      new Invitations(ctx).revokeFor(o, u);
      dir.touchMembership(o, u);
      Map<String, Object> data = eventData(dir.membershipJson(o, u));
      OrganizationMemberModel mm = o.getMembershipDetails(u);
      mm.setSingleAttribute(Directory.STATUS_ATTR, Directory.REMOVED);
      mm.removeAttribute(Directory.DIRECTORY_INVITED_ATTR);
      events.emit("organization_membership.deleted", data, o.getId(), null);
      return true;
    }
    if (!"active".equals(status)) return false;
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    mm.setSingleAttribute(Directory.STATUS_ATTR, "inactive");
    List<String> had = roles.rolesOf(o, u);
    mm.setSingleAttribute(ROLES_BEFORE_ATTR, Json.write(had));
    List<String> reset = List.of(roles.defaultRole());
    if (!new java.util.HashSet<>(had).equals(new java.util.HashSet<>(reset)))
      roles.setRoles(o, u, reset, 422);
    dir.touchMembership(o, u);
    new Cleanup(ctx).endSessions(u.getId(), o.getId());
    emit("organization_membership.updated", o, u);
    return true;
  }

  /**
   * Directory Sync (D-129): a directory's new membership for a user who has none (made anew after
   * the IdP removed a pending member): the default role, directory-managed, pending when {@code
   * pending}. Emits nothing; the caller applies the directory's mappings, reports it and invites.
   */
  public void grantForDirectory(
      OrganizationModel o, UserModel u, String directoryId, boolean pending) {
    if (!revive(o, u, null)) o.grantMembership(u);
    roles.mirrorInto(o);
    roles.setRoles(o, u, List.of(roles.defaultRole()), 422);
    manage(o, u, directoryId);
    if (pending) markPending(o, u);
  }

  /** Deactivate: the member stays in Phase Two with their roles, marked inactive; their sessions in this organization end. */
  public Map<String, Object> setStatus(String id, boolean active) {
    Object[] m = dir.requireMembership(id);
    OrganizationModel o = (OrganizationModel) m[0];
    UserModel u = (UserModel) m[1];
    if ("pending".equals(dir.status(o, u))) throw pendingStatus();
    setStatus(o, u, active);
    return dir.membershipJson(o, u);
  }

  /**
   * As {@link #setStatus(String, boolean)} for a member: also Directory Sync's deactivation and
   * reactivation (D-3). Nothing happens for someone who is not a member or already has the status.
   *
   * <p>A directory's member who has not accepted its invitation (D-128): deactivating a pending
   * membership revokes the invitation and makes it inactive; reactivating it makes it pending again
   * with a new invitation, not active; a pending membership asked to be active keeps waiting for
   * the invitation (a new one is sent if none is open).
   */
  public boolean setStatus(OrganizationModel o, UserModel u, boolean active) {
    if (!dir.isMember(o, u)) return false;
    String status = dir.status(o, u);
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    if ("pending".equals(status)) {
      // a directory's pending member asked to be active keeps waiting for its invitation (D-128)
      if (active) new Invitations(ctx).forDirectoryMember(o, u);
      return false;
    }
    boolean isActive = "active".equals(status);
    if (isActive == active) return false;
    if (active) {
      mm.removeAttribute(Directory.STATUS_ATTR);
      // the roles a directory's deprovisioning reset (D-129), then the directory's mappings
      String before = mm.getFirstAttribute(ROLES_BEFORE_ATTR);
      if (before != null) {
        mm.removeAttribute(ROLES_BEFORE_ATTR);
        List<String> had;
        try {
          @SuppressWarnings("unchecked")
          List<String> read = Json.MAPPER.readValue(before, List.class);
          had = read;
        } catch (Exception e) {
          had = List.of();
        }
        if (!had.isEmpty()) roles.setRoles(o, u, had, 422);
        new DirectoryRoles(ctx).recompute(o, new DirectoryUsers(ctx).byUser(o.getId(), u.getId()));
      }
    } else mm.setSingleAttribute(Directory.STATUS_ATTR, "inactive");
    dir.touchMembership(o, u);
    if (!active) new Cleanup(ctx).endSessions(u.getId(), o.getId());
    emit("organization_membership.updated", o, u);
    return true;
  }

  /**
   * Directory Sync (D-128): the membership a directory just made is pending until the user accepts
   * the directory's invitation, which the caller sends ({@link Invitations#forDirectoryMember}) once
   * the membership is reported. Emits nothing.
   */
  public void markPending(OrganizationModel o, UserModel u) {
    if (o == null || u == null || !o.hasMembership(u)) return;
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    mm.setSingleAttribute(Directory.STATUS_ATTR, "pending");
    mm.setSingleAttribute(Directory.DIRECTORY_INVITED_ATTR, "true");
    dir.touchMembership(o, u);
  }

  /**
   * Directory Sync (D-128): a directory's pending member becomes active without the invitation (its
   * email's domain is now one of the organization's verified domains); the invitation is revoked.
   * Emits {@code organization_membership.updated}; false when the membership was not pending.
   */
  public boolean activateInvited(OrganizationModel o, UserModel u) {
    if (o == null || u == null || !o.hasMembership(u) || !"pending".equals(dir.status(o, u)))
      return false;
    new Invitations(ctx).revokeFor(o, u);
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    mm.removeAttribute(Directory.STATUS_ATTR);
    mm.removeAttribute(Directory.DIRECTORY_INVITED_ATTR);
    dir.touchMembership(o, u);
    emit("organization_membership.updated", o, u);
    return true;
  }

  /**
   * WorkOS's answer to deleting a directory-managed membership (the emulator's message; production's
   * was not captured, D-95).
   */
  static WorkOSException directoryManaged() {
    return WorkOSException.coded(
        422,
        "organization_membership_directory_managed",
        "A directory-managed organization membership cannot be deleted. Remove the user from the directory instead.");
  }

  /**
   * Directory Sync (plan §5.3.3, D-95): a SCIM write made the member a directory user of this
   * directory, so the membership is {@code directory_managed}. Emits nothing; returns true when the
   * membership was not managed by this directory before, for the caller to report.
   */
  public boolean manage(OrganizationModel o, UserModel u, String directoryId) {
    if (o == null || u == null || !o.hasMembership(u)) return false;
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    boolean was =
        "true".equals(mm.getFirstAttribute(Directory.DIRECTORY_MANAGED_ATTR))
            && java.util.Objects.equals(
                directoryId, mm.getFirstAttribute(Directory.DIRECTORY_ID_ATTR));
    if (was) return false;
    mm.setSingleAttribute(Directory.DIRECTORY_MANAGED_ATTR, "true");
    if (directoryId != null) mm.setSingleAttribute(Directory.DIRECTORY_ID_ATTR, directoryId);
    else mm.removeAttribute(Directory.DIRECTORY_ID_ATTR);
    dir.touchMembership(o, u);
    return true;
  }

  /**
   * Directory Sync (D-112): marks whether the organization's directory adopted the member (a user it
   * did not create) or owns their profile. Emits nothing.
   */
  public void setAdopted(OrganizationModel o, UserModel u, boolean adopted) {
    if (o == null || u == null || !o.hasMembership(u)) return;
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    if (adopted) mm.setSingleAttribute(Directory.DIRECTORY_ADOPTED_ATTR, "true");
    else mm.removeAttribute(Directory.DIRECTORY_ADOPTED_ATTR);
  }

  /** True when the organization's directory adopted the member and may not write their profile. */
  public static boolean adopted(OrganizationModel o, UserModel u) {
    if (o == null || u == null || !o.hasMembership(u)) return false;
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    return mm != null && "true".equals(mm.getFirstAttribute(Directory.DIRECTORY_ADOPTED_ATTR));
  }

  /**
   * The directory that managed the membership was deleted (plan §5.5, D-101): it is no longer
   * {@code directory_managed} and keeps its status and roles. No event: WorkOS emits no {@code
   * organization_membership} events when a directory is deleted (D-129). False when it was not
   * managed.
   */
  public boolean unmanage(OrganizationModel o, UserModel u) {
    if (!dir.directoryManaged(o, u)) return false;
    OrganizationMemberModel mm = o.getMembershipDetails(u);
    mm.removeAttribute(Directory.DIRECTORY_MANAGED_ATTR);
    mm.removeAttribute(Directory.DIRECTORY_ID_ATTR);
    dir.touchMembership(o, u);
    return true;
  }

  /** {@code organization_membership.created} for a membership a SCIM create made. */
  public void emitCreated(OrganizationModel o, UserModel u) {
    emit("organization_membership.created", o, u);
  }

  /** {@code organization_membership.updated}, for a membership a SCIM write made directory-managed. */
  public void emitUpdated(OrganizationModel o, UserModel u) {
    emit("organization_membership.updated", o, u);
  }

  public Map<String, Object> json(Item it) {
    if (it.pending() == null) return dir.membershipJson(it.org(), it.user());
    WosInvitationEntity i = it.pending();
    List<String> slugs = Invitations.roleSlugs(i);
    return dir.membershipJson(
        i.getMembershipId(),
        it.org(),
        it.user(),
        "pending",
        slugs.isEmpty() ? List.of(roles.defaultRole()) : slugs,
        Json.iso(i.getCreatedAt()),
        Json.iso(i.getCreatedAt()));
  }

  /**
   * The admin UI's membership (plan §8.1): {@link #json} plus {@code directory_id}, the directory
   * that manages it (null when none does), and {@code role_from_directory}, true when that directory
   * maps groups to roles and so decides the membership's roles (D-99).
   */
  public Map<String, Object> dashboardJson(Item it) {
    Map<String, Object> j = new LinkedHashMap<>(json(it));
    String directoryId = null;
    boolean fromDirectory = false;
    if (it.pending() == null && Boolean.TRUE.equals(j.get("directory_managed"))) {
      String orgId = it.org().getId();
      ComponentModel c = new Directories(ctx).component(orgId);
      directoryId = c == null ? null : c.get(Directories.ID);
      fromDirectory = new DirectoryRoles(ctx).inUse(orgId);
    }
    j.put("directory_id", directoryId);
    j.put("role_from_directory", fromDirectory);
    return j;
  }

  public static Set<String> statuses(List<String> raw) {
    Set<String> out = new LinkedHashSet<>();
    if (raw != null)
      for (String s : raw) for (String x : s.split(",")) if (!x.isBlank()) out.add(x.trim());
    for (String s : out)
      if (!Set.of("active", "inactive", "pending").contains(s))
        throw WorkOSException.validation(
            "statuses",
            "each value in statuses must be one of the following values: active, inactive, pending");
    if (out.isEmpty()) out.add("active");
    return out;
  }

  /** Memberships by creation time, of a user and/or an organization, in the wanted statuses. */
  public Keyset.Source<Item> source(UserModel user, OrganizationModel org, Set<String> statuses) {
    return source(user, org, statuses, null);
  }

  /** As above, narrowed to members whose email, first or last name contains {@code search}. */
  public Keyset.Source<Item> source(
      UserModel user, OrganizationModel org, Set<String> statuses, String search) {
    String q = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase() + "%";
    boolean wantActive = statuses.contains("active"),
        wantInactive = statuses.contains("inactive"),
        wantPending = statuses.contains("pending");
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String publicId) {
        String internal = dir.membershipInternal(publicId);
        if (internal != null) {
          String[] p = internal.split(":", 2);
          List<Object[]> r =
              ctx.em
                  .createQuery(
                      "select m.createdAt, m.id from OrganizationMemberEntity m where m.organization.id = :o and m.userId = :u",
                      Object[].class)
                  .setParameter("o", p[0])
                  .setParameter("u", p[1])
                  .getResultList();
          return r.isEmpty()
              ? null
              : new Keyset.Key(((Date) r.get(0)[0]).getTime(), (String) r.get(0)[1]);
        }
        WosInvitationEntity i = new Invitations(ctx).pendingByMembershipId(publicId);
        return i == null ? null : new Keyset.Key(i.getCreatedAt(), i.getMembershipId());
      }

      @Override
      public List<Keyset.Row<Item>> fetch(Keyset.Key bound, boolean asc, int n) {
        List<Keyset.Row<Item>> out = new ArrayList<>();
        if (wantActive || wantInactive || wantPending) {
          Map<String, Object> p = new HashMap<>();
          p.put("r", ctx.realm.getId());
          p.put("admin", Directory.P2_ADMIN_PREFIX + "%");
          String where =
              "m.organization.realmId = :r and not exists (select 1 from UserEntity x where x.id = m.userId and x.username like :admin)";
          if (user != null) {
            where += " and m.userId = :u";
            p.put("u", user.getId());
          }
          if (org != null) {
            where += " and m.organization.id = :o";
            p.put("o", org.getId());
          }
          String statusIs =
              "exists (select 1 from OrganizationMemberAttributeEntity a where a.organizationMember = m and a.name = '"
                  + Directory.STATUS_ATTR
                  + "' and a.value = '%s')";
          String inactive = statusIs.formatted("inactive");
          // a directory's member who has not accepted its invitation (D-128)
          String pending = statusIs.formatted("pending");
          if (q != null) {
            where +=
                " and exists (select 1 from UserEntity s where s.id = m.userId and (lower(s.email) like :q or lower(s.firstName) like :q or lower(s.lastName) like :q))";
            p.put("q", q);
          }
          // a removed membership is gone for WorkOS (D-129)
          where += " and not " + statusIs.formatted(Directory.REMOVED);
          List<String> any = new ArrayList<>();
          if (wantActive) any.add("not " + inactive + " and not " + pending);
          if (wantInactive) any.add(inactive);
          if (wantPending) any.add(pending);
          if (any.size() < 3) where += " and ((" + String.join(") or (", any) + "))";
          for (Object[] r :
              Keyset.query(
                  ctx.em,
                  "select m.createdAt, m.id, m.userId, m.organization.id from OrganizationMemberEntity m",
                  where,
                  "m.createdAt",
                  "m.id",
                  p,
                  bound == null ? null : new Date(bound.t()),
                  bound == null ? null : bound.id(),
                  asc,
                  n)) {
            OrganizationModel o =
                org != null ? org : dir.orgs().getOrganizationById(ctx.realm, (String) r[3]);
            UserModel u =
                user != null ? user : ctx.session.users().getUserById(ctx.realm, (String) r[2]);
            if (o != null && u != null)
              out.add(
                  new Keyset.Row<>(
                      new Item(o, u, null),
                      new Keyset.Key(((Date) r[0]).getTime(), (String) r[1])));
          }
        }
        if (wantPending) {
          Map<String, Object> p = new HashMap<>();
          p.put("r", ctx.realm.getId());
          p.put("now", ctx.now());
          String where =
              "i.realmId = :r and i.state = 'pending' and i.expiresAt > :now and i.orgId is not null and u.realmId = :r and u.email = i.email";
          if (user != null) {
            where += " and u.id = :u";
            p.put("u", user.getId());
          }
          if (org != null) {
            where += " and i.orgId = :o";
            p.put("o", org.getId());
          }
          if (q != null) {
            where +=
                " and (lower(u.email) like :q or lower(u.firstName) like :q or lower(u.lastName) like :q)";
            p.put("q", q);
          }
          for (Object[] r :
              Keyset.query(
                  ctx.em,
                  "select i, u.id from WosInvitationEntity i, UserEntity u",
                  where,
                  "i.createdAt",
                  "i.membershipId",
                  p,
                  bound == null ? null : bound.t(),
                  bound == null ? null : bound.id(),
                  asc,
                  n)) {
            WosInvitationEntity i = (WosInvitationEntity) r[0];
            OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, i.getOrgId());
            UserModel u = ctx.session.users().getUserById(ctx.realm, (String) r[1]);
            if (o != null && u != null && !o.hasMembership(u))
              out.add(
                  new Keyset.Row<>(
                      new Item(o, u, i), new Keyset.Key(i.getCreatedAt(), i.getMembershipId())));
          }
          Comparator<Keyset.Row<Item>> c =
              Comparator.<Keyset.Row<Item>>comparingLong(x -> x.key().t())
                  .thenComparing(x -> x.key().id());
          out.sort(asc ? c : c.reversed());
          if (out.size() > n) return new ArrayList<>(out.subList(0, n));
        }
        return out;
      }
    };
  }

  /**
   * Open invitations of an organization for addresses with no account yet (D-31: no user exists
   * before acceptance). The admin UI lists them as pending rows of the organization's users; the key
   * is the membership ID the invitation will give.
   */
  public Keyset.Source<WosInvitationEntity> invitedWithoutAccount(
      OrganizationModel org, String search) {
    String q = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase() + "%";
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String publicId) {
        WosInvitationEntity i = new Invitations(ctx).pendingByMembershipId(publicId);
        return i == null || !org.getId().equals(i.getOrgId())
            ? null
            : new Keyset.Key(i.getCreatedAt(), i.getMembershipId());
      }

      @Override
      public List<Keyset.Row<WosInvitationEntity>> fetch(Keyset.Key bound, boolean asc, int n) {
        Map<String, Object> p = new HashMap<>();
        p.put("r", ctx.realm.getId());
        p.put("o", org.getId());
        p.put("now", ctx.now());
        String where =
            "i.realmId = :r and i.orgId = :o and i.state = 'pending' and i.expiresAt > :now and not exists (select 1 from UserEntity u where u.realmId = :r and u.email = i.email)";
        if (q != null) {
          where += " and lower(i.email) like :q";
          p.put("q", q);
        }
        List<Keyset.Row<WosInvitationEntity>> out = new ArrayList<>();
        for (Object[] r :
            Keyset.query(
                ctx.em,
                "select i from WosInvitationEntity i",
                where,
                "i.createdAt",
                "i.membershipId",
                p,
                bound == null ? null : bound.t(),
                bound == null ? null : bound.id(),
                asc,
                n)) {
          WosInvitationEntity i = (WosInvitationEntity) r[0];
          out.add(new Keyset.Row<>(i, new Keyset.Key(i.getCreatedAt(), i.getMembershipId())));
        }
        return out;
      }
    };
  }

  /** A pending row of an invited address with no account, with a membership's fields (user null). */
  public Map<String, Object> invitedJson(OrganizationModel o, WosInvitationEntity i) {
    List<String> slugs = Invitations.roleSlugs(i);
    List<String> rs = slugs.isEmpty() ? List.of(roles.defaultRole()) : slugs;
    return Json.obj()
        .with("object", "organization_membership")
        .with("id", i.getMembershipId())
        .with("organization_id", dir.orgId(o))
        .with("organization_name", dir.orgName(o))
        .with("user_id", null)
        .with("status", "pending")
        .with("role", Json.obj().with("slug", rs.get(0)))
        .with("roles", rs.stream().map(r -> (Object) Json.obj().with("slug", r)).toList())
        .with("created_at", Json.iso(i.getCreatedAt()))
        .with("updated_at", Json.iso(i.getUpdatedAt()))
        .with("user", null)
        .with("email", i.getEmail())
        .with("invitation_id", i.getId());
  }

  // ------------------------------------------------------------------ migration import

  /**
   * Creates or updates a membership from a WorkOS organization membership, keeping its ID, roles
   * and status (migration import). A {@code pending} membership is not a member in TwerkOS (D-31):
   * it is carried by its invitation, which takes the membership's ID; this records nothing and
   * returns a note.
   *
   * @return notes (roles the environment does not have, a pending membership); empty when all
   *     carried over
   */
  public List<String> importMembership(Map<String, Object> w) {
    String id = Params.str(w, "id");
    OrganizationModel o = dir.orgByPublicId(Params.str(w, "organization_id"));
    UserModel u = dir.userByPublicId(Params.str(w, "user_id"));
    if (id == null) throw new IllegalArgumentException("a membership needs an id");
    if (o == null)
      throw new IllegalArgumentException(
          "organization " + Params.str(w, "organization_id") + " is not imported");
    if (u == null)
      throw new IllegalArgumentException("user " + Params.str(w, "user_id") + " is not imported");
    String status = Params.str(w, "status");
    List<String> notes = new ArrayList<>();
    if ("pending".equals(status)) {
      if (o.hasMembership(u)) importDelete(o, u);
      notes.add("pending: carried by the organization's invitation for " + u.getEmail());
      return notes;
    }
    String existing = dir.membershipInternal(id);
    if (existing != null && !existing.equals(o.getId() + ":" + u.getId()))
      throw new io.phasetwo.keycloak.workos.core.migration.ImportConflict(
          "membership " + id + " belongs to another organization or user");
    if (!o.hasMembership(u)) o.grantMembership(u);
    OrganizationMemberModel m = o.getMembershipDetails(u);
    String held = m.getFirstAttribute(Directory.MEMBERSHIP_ID_ATTR);
    if (held != null && !held.equals(id)) {
      dir.forgetId("membership", o.getId() + ":" + u.getId());
      m.removeAttribute(Directory.MEMBERSHIP_ID_ATTR);
    }
    dir.assignMembershipId(o, u, id);
    dir.membershipId(o, u); // indexes it
    roles.mirrorInto(o);
    List<String> slugs = new ArrayList<>();
    if (w.get("roles") instanceof List<?> rs)
      for (Object r : rs)
        if (r instanceof Map<?, ?> rm && rm.get("slug") != null)
          slugs.add(String.valueOf(rm.get("slug")));
    if (slugs.isEmpty() && w.get("role") instanceof Map<?, ?> rm && rm.get("slug") != null)
      slugs.add(String.valueOf(rm.get("slug")));
    if (slugs.isEmpty()) slugs.add(roles.defaultRole());
    List<String> missing = roles.importMemberRoles(o, u, slugs);
    if (!missing.isEmpty())
      notes.add("roles not in this environment: " + String.join(", ", missing));
    if ("inactive".equals(status)) m.setSingleAttribute(Directory.STATUS_ATTR, "inactive");
    else m.removeAttribute(Directory.STATUS_ATTR);
    if (Params.str(w, "updated_at") != null)
      m.setSingleAttribute(Directory.UPDATED_AT_ATTR, Params.str(w, "updated_at"));
    return notes;
  }

  /** Removes a membership that WorkOS deleted (migration sync): no event. */
  public void importDelete(OrganizationModel o, UserModel u) {
    dir.forgetId("membership", o.getId() + ":" + u.getId());
    o.revokeMembership(u);
  }
}
