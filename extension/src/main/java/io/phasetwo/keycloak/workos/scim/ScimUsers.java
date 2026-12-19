package io.phasetwo.keycloak.workos.scim;

import fi.metatavu.keycloak.scim.server.ScimErrors;
import fi.metatavu.keycloak.scim.server.consts.ScimRoles;
import fi.metatavu.keycloak.scim.server.filter.ComparisonFilter;
import fi.metatavu.keycloak.scim.server.filter.ScimFilter;
import fi.metatavu.keycloak.scim.server.metadata.UserAttributes;
import fi.metatavu.keycloak.scim.server.model.PatchRequest;
import fi.metatavu.keycloak.scim.server.model.PatchRequestOperationsInner;
import fi.metatavu.keycloak.scim.server.model.User;
import fi.metatavu.keycloak.scim.server.model.UsersList;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimContext;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServer;
import fi.metatavu.keycloak.scim.server.users.ScimUserAdoption;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.DirectoryRoles;
import io.phasetwo.keycloak.workos.core.DirectoryUserFields;
import io.phasetwo.keycloak.workos.core.DirectoryUsers;
import io.phasetwo.keycloak.workos.core.Dsync;
import io.phasetwo.keycloak.workos.core.Invitations;
import io.phasetwo.keycloak.workos.core.Members;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.DomainModel;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;

/**
 * SCIM user writes (Directory Sync plan §5.3.2, §5.3.3, D-93, D-94). {@code RAW} is the IdP's view
 * of the user: the body of a create or PUT, or the stored view with a PATCH applied by {@link
 * ScimPatch}. Phase Two's server (Metatavu's user code) sees only what it stores on the Keycloak
 * user, and never {@code active}: D-3 keeps the Keycloak user enabled and deletes or deactivates the
 * directory user and its membership instead; {@code DELETE} does the same and hides the resource
 * from SCIM. {@code externalId}, which Metatavu does not store, is TwerkOS's: its filter is answered
 * from {@code IDP_ID}, and an {@code azure scim v2.0} directory refuses one that is not a GUID and
 * an {@code okta scim v2.0} directory one that is not an Okta user ID, a missing one included, as
 * WorkOS does (D-113).
 */
final class ScimUsers {
  /** WorkOS's answer to an Entra ID create without an object ID ({@code entra-to-workos.json}). */
  static final String AZURE_GUID_DETAIL =
      "externalId must be a Microsoft Entra object ID (a GUID) for Azure SCIM v2.0 directories.";

  private static final Pattern GUID =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  /** WorkOS's answer to an Okta write without an Okta user ID ({@code workos-okta-external-id}). */
  static final String OKTA_USER_ID_DETAIL =
      "externalId must be an Okta user ID (e.g. `00u...`) for Okta SCIM v2.0 directories.";

  /** An Okta user ID as WorkOS checks it: {@code 00u} and 17 letters or digits (D-113). */
  private static final Pattern OKTA_USER_ID = Pattern.compile("^00u[A-Za-z0-9]{17}$");

  private static boolean matches(Pattern p, Object value) {
    return value instanceof String s && p.matcher(s).matches();
  }

  /** keycloak-scim-server 1.10.0.2: {@code UsersController.EMAILS_PATH}, written to the email. */
  private static final Pattern EMAILS_PATH =
      Pattern.compile("^emails(\\[[^\\]]*])?(\\.value)?$", Pattern.CASE_INSENSITIVE);

  private static final String CORE_PREFIX = ScimPatch.CORE_USER + ":";

  /** Session attribute: a create or PUT body on WorkOS's URL, as JSON ({@code WorkOSScimResource}). */
  static final String BODY_ATTRIBUTE = "workos.scim-user-body";

  /** Session attribute: set when that body did not convert to Metatavu's {@code User}. */
  static final String UNREADABLE_ATTRIBUTE = "workos.scim-user-unreadable";

  private final OrganizationScimServer phasetwo;
  private final UserAttributes attributes;

  /**
   * @param attributes what Metatavu stores for this context ({@code MetadataController}'s user
   *     attributes: the Keycloak user's fields and the user-profile attributes named like a SCIM
   *     path)
   */
  ScimUsers(OrganizationScimServer phasetwo, UserAttributes attributes) {
    this.phasetwo = phasetwo;
    this.attributes = attributes;
  }

  Response create(OrganizationScimContext ctx, User request) {
    Map<String, Object> raw = raw(request);
    Response refused = refuse(ctx, raw, Write.CREATE, null);
    if (refused != null) return refused;
    WosDirectoryUserEntity same = sameAzureUser(ctx, raw);
    if (same != null) return replacedByCreate(ctx, same.getUserId(), request);
    refused = taken(ctx, raw, null);
    if (refused != null) return refused;
    namedByEmail(ctx, request, raw);
    WosDirectoryUserEntity deleted = removedRow(ctx, request);
    if (deleted != null) return createAgain(ctx, deleted, request, raw);
    // an address the environment already has (D-112): adopted when the organization already has the
    // user or owns the email's domain, unless Phase Two's own adoption takes them
    UserModel existing = existingUser(ctx, request);
    if (existing != null && !phaseTwoAdopts(ctx, existing, request) && adoptable(ctx, existing))
      return adopt(ctx, existing, raw);
    // an adopted member (SCIM_ADOPT_FEDERATED_USERS) keeps their membership: no created event
    UserModel before = userNamed(ctx, request.getUserName());
    boolean wasMember = before != null && org(ctx).hasMembership(before);
    // D-3: SCIM never disables the Keycloak user; the directory user holds active
    request.setActive(null);
    Response r = phasetwo.createUser(ctx, request);
    if (r.getStatus() / 100 != 2 || !(r.getEntity() instanceof User u) || u.getId() == null)
      return r;
    // the new user's directory user, whose RAW is the request (D-91); a row it already had (an
    // adopted member seen before) takes the request as the IdP's write
    Dsync.Before shown = before(ctx, u.getId());
    users(ctx).write(ctx.getOrganizationId(), u.getId(), raw);
    // the membership Phase Two's create made is reported here, directory-managed and with the
    // directory user's custom attributes; the listener leaves SCIM's own admin event alone (D-95)
    OrganizationModel o = org(ctx);
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), u.getId());
    // the organization whose directory made the user owns its profile (D-112)
    if (before == null) user.setSingleAttribute(Directory.DIRECTORY_ORG_ATTR, o.getId());
    Members members = new Members(ctx(ctx));
    boolean managed = members.manage(o, user, directoryId(ctx));
    // an adopted member's roles become the directory's when it maps groups (plan §5.4)
    managed |= mapRoles(ctx, u.getId());
    // a new user off the organization's verified domains is a pending member until they accept
    // the directory's invitation, as WorkOS's Directory Provisioning does (D-128)
    boolean invite = !wasMember && before == null && !onVerifiedDomain(o, user.getEmail());
    if (invite) members.markPending(o, user);
    if (!wasMember) members.emitCreated(o, user);
    else if (managed) members.emitUpdated(o, user);
    lifecycle(ctx, u.getId(), raw);
    if (invite && "pending".equals(new Directory(ctx(ctx)).status(o, user)))
      new Invitations(ctx(ctx)).forDirectoryMember(o, user);
    report(ctx, u.getId(), shown);
    return ScimIds.outbound(ctx, r);
  }

  /**
   * On an {@code azure scim v2.0} directory, the SCIM user a create names by its {@code externalId}
   * (Entra ID's object ID), active or deactivated, not deleted by the IdP; null elsewhere or when
   * there is none. WorkOS answers such a create as a PUT to that user (D-116).
   */
  private static WosDirectoryUserEntity sameAzureUser(
      OrganizationScimContext ctx, Map<String, Object> raw) {
    if (!Directories.AZURE.equals(type(ctx)) || !(raw.get("externalId") instanceof String id))
      return null;
    for (WosDirectoryUserEntity e : users(ctx).byIdpId(ctx.getOrganizationId(), id)) {
      if (!ScimIds.removed(e)) return e;
    }
    return null;
  }

  /**
   * An Azure create for a user the directory has (D-116): the body replaces the user's as a PUT
   * does, with a PUT's checks, events and reactivation (a deactivated user active again, with a new
   * {@code directory_user_…} id, back in its groups), and WorkOS's 201 with the same SCIM id.
   */
  private Response replacedByCreate(OrganizationScimContext ctx, String userId, User request) {
    request.setId(null);
    Response r = replace(ctx, userId, request);
    if (r.getStatus() != 200 || !(r.getEntity() instanceof User u)) return ScimIds.outbound(ctx, r);
    // the location is rebuilt by ScimIds
    Response created =
        Response.status(Response.Status.CREATED)
            .location(ctx.getServerBaseUri().resolve("Users/" + userId))
            .entity(u)
            .build();
    return ScimIds.outbound(ctx, created);
  }

  /**
   * The one Keycloak user a create names, by {@code userName} and by the email Metatavu would give
   * it, as Metatavu's adoption looks for it; null when there is none, or when the two name different
   * users (Metatavu's 409 stands).
   */
  private static UserModel existingUser(OrganizationScimContext ctx, User request) {
    String name = request.getUserName();
    if (name == null || name.isBlank()) return null;
    RealmModel realm = ctx.getRealm();
    UserModel byUsername = ctx.getSession().users().getUserByUsername(realm, name);
    String email =
        request.getEmails() != null && !request.getEmails().isEmpty()
            ? request.getEmails().getFirst().getValue()
            : ctx.getConfig().getEmailAsUsername() ? name : null;
    UserModel byEmail =
        email != null && !realm.isDuplicateEmailsAllowed()
            ? ctx.getSession().users().getUserByEmail(realm, email)
            : null;
    // keycloak-scim-server 1.10.0.2: the same rule as its create's adoption
    return ScimUserAdoption.singleConflict(byUsername, byEmail);
  }

  /**
   * keycloak-scim-server 1.10.0.2: Phase Two's {@code SCIM_ADOPT_FEDERATED_USERS} adopts a member
   * linked to one of the organization's identity providers under the identity the request names
   * ({@code OrganizationScimServer.createUser}); its create then takes the user, writing the profile
   * as the SSO login would have.
   */
  private static boolean phaseTwoAdopts(OrganizationScimContext ctx, UserModel u, User request) {
    return ctx.getConfig().getAdoptFederatedUsers()
        && ctx.isMember(u)
        && ScimUserAdoption.findQualifyingLink(
                ctx, u, alias -> ctx.getIdentityProviderAliases().contains(alias), request)
            .isPresent();
  }

  /**
   * Whether a create may take an existing Keycloak user as the directory user (D-112): the
   * organization already has the user as a member (a deleted directory's user, an invited or
   * signed-up member), or the user's email is on one of the organization's verified domains, where
   * WorkOS's Directory Provisioning adds the user as an active member. Anyone else stays refused:
   * an IdP must not claim an account of the environment by naming its email. Service accounts never.
   */
  private static boolean adoptable(OrganizationScimContext ctx, UserModel u) {
    if (u.getServiceAccountClientLink() != null) return false;
    OrganizationModel o = org(ctx);
    // a user this organization's directory made, whose pending membership the IdP's removal
    // deleted (D-129), is the organization's to provision again
    return new Directory(ctx(ctx)).isMember(o, u)
        || onVerifiedDomain(o, u.getEmail())
        || o.getId().equals(u.getFirstAttribute(Directory.DIRECTORY_ORG_ATTR));
  }

  /** Whether the email's domain is one of the organization's verified domains (D-112, D-128). */
  private static boolean onVerifiedDomain(OrganizationModel o, String email) {
    int at = email == null ? -1 : email.lastIndexOf('@');
    if (at < 0) return false;
    DomainModel d = o.getDomain(email.substring(at + 1).toLowerCase(Locale.ROOT));
    return d != null && d.isVerified();
  }

  /**
   * A create that takes an existing Keycloak user (D-112): the user becomes this directory's user,
   * a member of its organization if not already (directory-managed, visible to SCIM through {@code
   * scim-managed}), as WorkOS links a directory user to the AuthKit user with its email. The Keycloak
   * user's profile (names, email, username) and identity provider links are left as they are, and
   * unless the organization's directory made the user, its later writes reach only the directory
   * user ({@link Members#adopted}). An inactive membership becomes active with an active directory
   * user. 201 as a create.
   */
  private Response adopt(OrganizationScimContext ctx, UserModel user, Map<String, Object> raw) {
    OrganizationModel o = org(ctx);
    String userId = user.getId();
    Members members = new Members(ctx(ctx));
    boolean wasMember = new Directory(ctx(ctx)).isMember(o, user);
    boolean pending = !wasMember && !onVerifiedDomain(o, user.getEmail());
    // a new membership, or a removed one made again (D-129)
    if (!wasMember) members.grantForDirectory(o, user, directoryId(ctx), false);
    RoleModel scimManaged = ctx.getRealm().getRole(ScimRoles.SCIM_MANAGED_ROLE);
    if (scimManaged != null && !user.hasRole(scimManaged)) user.grantRole(scimManaged);
    members.setAdopted(
        o, user, !o.getId().equals(user.getFirstAttribute(Directory.DIRECTORY_ORG_ATTR)));
    Dsync.Before shown = before(ctx, userId);
    users(ctx).write(ctx.getOrganizationId(), userId, raw);
    boolean managed = members.manage(o, user, directoryId(ctx));
    // off the verified domains: pending with an invitation, as a new user (D-128)
    if (pending) members.markPending(o, user);
    managed |= mapRoles(ctx, userId);
    if (!wasMember) {
      members.emitCreated(o, user);
      if (pending) new Invitations(ctx(ctx)).forDirectoryMember(o, user);
    } else {
      boolean changed =
          !Boolean.FALSE.equals(ScimPatch.active(raw)) && members.setStatus(o, user, true);
      if (managed && !changed) members.emitUpdated(o, user);
    }
    lifecycle(ctx, userId, raw);
    report(ctx, userId, shown);
    Response found = phasetwo.findUser(ctx, userId);
    if (found.getStatus() != 200) return found;
    // the location is rebuilt by ScimIds
    Response created =
        Response.status(Response.Status.CREATED)
            .location(ctx.getServerBaseUri().resolve("Users/" + userId))
            .entity(found.getEntity())
            .build();
    return ScimIds.outbound(ctx, created);
  }

  /**
   * A create for a user whose SCIM resource the IdP deleted, who is still an (inactive) member: a
   * new directory user with new ids and the membership active again, as on WorkOS, where the same
   * create answers 201 with a new {@code scim_user_…} id (D-94). Metatavu's create would answer 409
   * for the existing Keycloak user, so its update stores the attributes instead.
   */
  private Response createAgain(
      OrganizationScimContext ctx,
      WosDirectoryUserEntity row,
      User request,
      Map<String, Object> raw) {
    String userId = row.getUserId();
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), userId);
    request.setActive(user.isEnabled());
    request.setId(null);
    // an adopted user's profile is not the directory's to write (D-112)
    Response r =
        Members.adopted(org(ctx), user)
            ? phasetwo.findUser(ctx, userId)
            : phasetwo.updateUser(ctx, userId, request);
    if (r.getStatus() / 100 != 2 || !(r.getEntity() instanceof User u)) return r;
    users(ctx).recreate(row);
    users(ctx).write(ctx.getOrganizationId(), userId, raw);
    Members members = new Members(ctx(ctx));
    if (!new Directory(ctx(ctx)).isMember(org(ctx), user)) {
      // removed while pending, which deleted the membership (D-129): provisioned as anew
      provisionAgain(ctx, user);
      lifecycle(ctx, userId, raw);
    } else {
      boolean managed = members.manage(org(ctx), user, directoryId(ctx));
      // the deleted directory user left its groups: the default role, when the directory maps
      // groups
      managed |= mapRoles(ctx, userId);
      boolean changed = members.setStatus(org(ctx), user, true);
      changed |= lifecycle(ctx, userId, raw);
      if (managed && !changed) members.emitUpdated(org(ctx), user);
    }
    // the API did not show the removed directory user: the new one is created
    report(ctx, userId, null);
    // the location is rebuilt by ScimIds
    Response created =
        Response.status(Response.Status.CREATED)
            .location(ctx.getServerBaseUri().resolve("Users/" + userId))
            .entity(u)
            .build();
    return ScimIds.outbound(ctx, created);
  }

  /**
   * The directory user the IdP deleted ({@link DirectoryUsers#REMOVED}) for the user a create names
   * by {@code userName} (Phase Two's {@code SCIM_EMAIL_AS_USERNAME}: the username or the email), or
   * null.
   */
  private WosDirectoryUserEntity removedRow(OrganizationScimContext ctx, User request) {
    UserModel u = userNamed(ctx, request.getUserName());
    if (u == null) return null;
    WosDirectoryUserEntity e = users(ctx).byUser(ctx.getOrganizationId(), u.getId());
    return ScimIds.removed(e) ? e : null;
  }

  /**
   * keycloak-scim-server 1.10.0.2: with {@code SCIM_EMAIL_AS_USERNAME} (every directory made in
   * TwerkOS), Metatavu stores {@code userName} as the Keycloak user's email and username and refuses
   * one that is not an address ({@code OrganizationScimServer.createUser}/{@code updateUser}).
   * WorkOS takes any {@code userName} beside an email (scim-bridge's {@code ACME\jdoe}, D-108), so
   * Metatavu's copy of such a request names the user by WorkOS's choice of email, without {@code
   * emails}. {@code RAW} keeps the IdP's {@code userName}. A request with no address WorkOS would
   * choose is passed on as it is, for Metatavu's 400.
   *
   * <p>Metatavu's copy never carries {@code emails} with that option (D-109): Metatavu stores only
   * {@code userName} then, but its create checks the realm for {@code emails[0]} ({@code
   * AbstractScimServer.validateCreateUserConflicts}), refusing a user whose address another user
   * has only in {@code RAW}, and its PUT refuses {@code emails} that differ from {@code userName},
   * which WorkOS accepts. WorkOS's own email rule is {@link #taken}.
   */
  private static void namedByEmail(
      OrganizationScimContext ctx, User request, Map<String, Object> raw) {
    if (!ctx.getConfig().getEmailAsUsername()) return;
    if (!isAddress(request.getUserName())) {
      String email = DirectoryUserFields.email(raw);
      if (!isAddress(email)) return;
      request.setUserName(email);
    }
    request.setEmails(null);
  }

  /** keycloak-scim-server 1.10.0.2: {@code AbstractScimServer.isValidEmail}. */
  private static boolean isAddress(String s) {
    if (s == null || s.isBlank()) return false;
    try {
      new InternetAddress(s).validate();
      return true;
    } catch (AddressException e) {
      return false;
    }
  }

  /** The Keycloak user a SCIM {@code userName} names: by username, then by email; or null. */
  private static UserModel userNamed(OrganizationScimContext ctx, String name) {
    if (name == null || name.isBlank()) return null;
    UserModel u = ctx.getSession().users().getUserByUsername(ctx.getRealm(), name);
    return u != null ? u : ctx.getSession().users().getUserByEmail(ctx.getRealm(), name);
  }

  /**
   * After a successful PUT or PATCH: the membership becomes directory-managed (a member first seen
   * by a list, D-91, whom the IdP now writes), then follows {@code active}. One {@code
   * organization_membership.updated} either way.
   */
  private void written(OrganizationScimContext ctx, String userId, Map<String, Object> raw) {
    Dsync.Before before = before(ctx, userId);
    users(ctx).write(ctx.getOrganizationId(), userId, raw);
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), userId);
    Members members = new Members(ctx(ctx));
    boolean managed = members.manage(org(ctx), user, directoryId(ctx));
    managed |= mapRoles(ctx, userId);
    boolean changed = lifecycle(ctx, userId, raw);
    // a pending member whose email's domain the organization has since verified (D-128)
    OrganizationModel o = org(ctx);
    if (onVerifiedDomain(o, user.getEmail())) changed |= members.activateInvited(o, user);
    if (managed && !changed) members.emitUpdated(o, user);
    report(ctx, userId, before);
  }

  /**
   * The membership's roles from the directory's group mappings (plan §5.4), before the write's one
   * membership event, which reports them. Returns true when they changed.
   */
  private static boolean mapRoles(OrganizationScimContext ctx, String userId) {
    return new DirectoryRoles(ctx(ctx))
        .recompute(org(ctx), users(ctx).byUser(ctx.getOrganizationId(), userId));
  }

  /** The user's directory user as the WorkOS API showed it before a write (plan §5.7), or null. */
  private static Dsync.Before before(OrganizationScimContext ctx, String userId) {
    return new Dsync(ctx(ctx)).before(users(ctx).byUser(ctx.getOrganizationId(), userId));
  }

  /**
   * After a successful write: the directory is linked first, so that {@code dsync.activated} comes
   * before the first user's event, as on WorkOS; then the user's one {@code dsync.user.*} event
   * ({@link Dsync#reportUser}, D-96).
   */
  private static void report(OrganizationScimContext ctx, String userId, Dsync.Before before) {
    String agent = ctx.getSession().getContext().getRequestHeaders().getHeaderString("User-Agent");
    new Directories(ctx(ctx)).seen(ctx.getOrganizationId(), agent, true);
    new Dsync(ctx(ctx))
        .reportUser(
            ctx.getOrganizationId(), before, users(ctx).byUser(ctx.getOrganizationId(), userId));
  }

  /** The directory's {@code directory_…} id, filled on the request's first sight (D-87). */
  private static String directoryId(OrganizationScimContext ctx) {
    ComponentModel c = new Directories(ctx(ctx)).component(ctx.getOrganizationId());
    return c == null ? null : c.get(Directories.ID);
  }

  Response update(OrganizationScimContext ctx, String userId, User request) {
    return ScimIds.outbound(ctx, replace(ctx, userId, request));
  }

  /** A PUT, its response not yet rewritten by {@link ScimIds#outbound}. */
  private Response replace(OrganizationScimContext ctx, String userId, User request) {
    Map<String, Object> raw = raw(request);
    WosDirectoryUserEntity row = users(ctx).byUser(ctx.getOrganizationId(), userId);
    String scimId = row != null && row.getScimId() != null ? row.getScimId() : userId;
    Response refused = refuse(ctx, raw, Write.PUT, scimId);
    if (refused == null) refused = taken(ctx, raw, userId);
    if (refused != null) return refused;
    namedByEmail(ctx, request, raw);
    // keycloak-scim-server 1.10.0.2: a PUT writes enabled = active (absent = true); the Keycloak
    // user keeps its own (D-3)
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), userId);
    request.setActive(user == null ? null : user.isEnabled());
    // an adopted user's profile is not the directory's to write: RAW only (D-112)
    Response r =
        Members.adopted(org(ctx), user)
            ? phasetwo.findUser(ctx, userId)
            : phasetwo.updateUser(ctx, userId, request);
    if (r.getStatus() / 100 == 2) written(ctx, userId, raw);
    return r;
  }

  /**
   * {@code DELETE /Users/{id}}: as WorkOS, the SCIM resource is gone (404 after) and the directory
   * user is deleted; the membership stays, inactive, with the user's sessions in the organization
   * ended, and the Keycloak user is kept (plan §5.3.3, D-94). Phase Two's delete, which removes the
   * membership, is not called.
   */
  Response delete(OrganizationScimContext ctx, String userId) {
    // the user must be in the directory's scope (Metatavu's check), as for any other write
    Response current = phasetwo.findUser(ctx, userId);
    if (current.getStatus() != 200) return current;
    DirectoryUsers users = users(ctx);
    WosDirectoryUserEntity e = users.ensure(ctx.getOrganizationId(), userId, null, null);
    if (e == null) return current;
    Dsync.Before before = new Dsync(ctx(ctx)).before(e);
    users.remove(e);
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), userId);
    new Members(ctx(ctx)).deprovision(org(ctx), user);
    report(ctx, userId, before);
    return Response.noContent().build();
  }

  /**
   * D-3: the directory user follows the IdP's {@code active} after a write. {@code false} on an
   * active user deletes it (or, with {@code keep}, makes it inactive), deactivates the membership
   * and ends the user's sessions in the organization; {@code true} on a deactivated one brings both
   * back (a deleted one with a new {@code directory_user_…} id). The Keycloak user is never told.
   * An {@code okta scim v2.0} directory's {@code false} removes the SCIM user as {@code DELETE}
   * does, whatever {@code dsync-inactive-users} says, as WorkOS does (D-114, D-115). Returns true
   * when the membership's status changed (and its updated event was emitted).
   */
  private boolean lifecycle(OrganizationScimContext ctx, String userId, Map<String, Object> raw) {
    Boolean active = ScimPatch.active(raw);
    if (active == null) return false;
    DirectoryUsers users = users(ctx);
    WosDirectoryUserEntity e = users.byUser(ctx.getOrganizationId(), userId);
    if (e == null || ScimIds.removed(e)) return false;
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), userId);
    Members members = new Members(ctx(ctx));
    if (!active && Directories.OKTA.equals(type(ctx))) {
      users.remove(e);
      return members.deprovision(org(ctx), user);
    }
    boolean changed = active ? users.reactivate(e) != null : users.deactivate(e);
    if (!changed) return false;
    if (!active) return members.deprovision(org(ctx), user);
    if (!new Directory(ctx(ctx)).isMember(org(ctx), user)) return provisionAgain(ctx, user);
    return members.setStatus(org(ctx), user, true);
  }

  /**
   * A user the directory has again whose membership is gone (D-129: the IdP removed them while
   * pending, which deletes the membership): a new directory-managed membership, pending with a new
   * invitation off the organization's verified domains, as for a new user (D-128). Returns true.
   */
  private boolean provisionAgain(OrganizationScimContext ctx, UserModel user) {
    OrganizationModel o = org(ctx);
    boolean pending = !onVerifiedDomain(o, user.getEmail());
    Members members = new Members(ctx(ctx));
    members.grantForDirectory(o, user, directoryId(ctx), pending);
    mapRoles(ctx, user.getId());
    members.emitCreated(o, user);
    if (pending) new Invitations(ctx(ctx)).forDirectoryMember(o, user);
    return true;
  }

  /** The directory's type ({@code okta scim v2.0}, …), or null. */
  private static String type(OrganizationScimContext ctx) {
    ComponentModel c = new Directories(ctx(ctx)).component(ctx.getOrganizationId());
    return c == null ? null : c.get(Directories.TYPE);
  }

  private static OrganizationModel org(OrganizationScimContext ctx) {
    return ctx.getSession()
        .getProvider(OrganizationProvider.class)
        .getOrganizationById(ctx.getRealm(), ctx.getOrganizationId());
  }

  Response patch(OrganizationScimContext ctx, String userId, PatchRequest request) {
    // the user must be in the directory's scope (Metatavu's check) before TwerkOS writes a row
    Response current = phasetwo.findUser(ctx, userId);
    if (current.getStatus() != 200 || !(current.getEntity() instanceof User now)) return current;
    Map<String, Object> raw;
    List<ScimPatch.Operation> ops;
    try {
      ops = ScimPatch.operations(Json.MAPPER.convertValue(request, MAP));
      raw = ScimPatch.apply(stored(ctx, userId, now), ops);
    } catch (ScimPatch.Invalid e) {
      return ScimErrors.error(Response.Status.BAD_REQUEST, e.scimType(), e.getMessage());
    }
    raw = withoutNulls(raw);
    Response refused = refuse(ctx, raw, Write.PATCH, null);
    if (refused == null) refused = taken(ctx, raw, userId);
    if (refused != null) return refused;
    PatchRequest forPhaseTwo = forPhaseTwo(request);
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), userId);
    // an adopted user's profile is not the directory's to write: RAW only (D-112)
    Response r =
        forPhaseTwo.getOperations().isEmpty() || Members.adopted(org(ctx), user)
            ? current
            : phasetwo.patchUser(ctx, userId, forPhaseTwo);
    if (r.getStatus() / 100 == 2) written(ctx, userId, raw);
    return ScimIds.outbound(ctx, r);
  }

  /**
   * {@code externalId eq "…"}, answered from {@code IDP_ID} (plan §5.3.3): keycloak-scim-server
   * 1.10.0.2 stores {@code externalId} only with a user-profile attribute, and otherwise answers
   * 500. {@code userName eq "…"}, answered from the directory user's {@code userName},
   * case-insensitively (D-126): Metatavu would answer from the Keycloak username, which is the
   * user's email when the IdP's {@code userName} is not an address (D-108), so it found such a user
   * by email and not by its {@code userName}, the reverse of WorkOS. Returns null for any other
   * filter, which goes to Phase Two's server.
   */
  Response listByExternalId(
      OrganizationScimContext ctx, ScimFilter filter, Integer first, Integer max) {
    if (!(filter instanceof ComparisonFilter cmp) || cmp.operator() != ScimFilter.Operator.EQ)
      return null;
    List<WosDirectoryUserEntity> rows;
    if ("externalId".equalsIgnoreCase(cmp.attribute())
        && attributes.findByScimPath("externalId") == null)
      rows = users(ctx).byIdpId(ctx.getOrganizationId(), cmp.value());
    else if ("userName".equalsIgnoreCase(cmp.attribute()))
      rows = users(ctx).byUserName(ctx.getOrganizationId(), cmp.value());
    else return null;
    List<User> found = new ArrayList<>();
    for (WosDirectoryUserEntity e : rows) {
      if (ScimIds.removed(e)) continue;
      Response r = phasetwo.findUser(ctx, e.getUserId());
      if (r.getStatus() == 200 && r.getEntity() instanceof User u) found.add(u);
    }
    int skip = first == null ? 0 : Math.max(0, first);
    int limit = max == null ? found.size() : Math.max(0, max);
    List<User> page = found.stream().skip(skip).limit(limit).toList();
    UsersList list = new UsersList();
    list.setTotalResults(found.size());
    list.setStartIndex(skip + 1);
    list.setItemsPerPage(page.size());
    list.setResources(new ArrayList<>(page));
    return ScimIds.outbound(ctx, Response.ok(list).build());
  }

  /** The write a check is for: WorkOS answers a missing email differently on each (D-108). */
  enum Write {
    CREATE,
    PUT,
    PATCH
  }

  /**
   * The checks WorkOS makes before a write ({@code workos-scim-requirements.json}, D-108): the body's
   * JSON types (WorkOS's URL, which keeps the body), a {@code userName}, an email WorkOS can take
   * ({@link DirectoryUserFields#hasUsableEmail}), and the azure GUID and Okta user ID rules. WorkOS does not keep
   * {@code externalId} unique (D-94). Null when the write may go on.
   *
   * @param scimId the user's SCIM id, named in a PUT's 404
   */
  private Response refuse(
      OrganizationScimContext ctx, Map<String, Object> raw, Write write, String scimId) {
    if (write != Write.PATCH) {
      Object body = ctx.getSession().getAttribute(BODY_ATTRIBUTE);
      String typeError = body instanceof Map<?, ?> m ? typeError(m) : null;
      if (typeError != null) {
        return ScimErrors.error(Response.Status.BAD_REQUEST, "invalidSyntax", typeError);
      }
      if (ctx.getSession().getAttribute(UNREADABLE_ATTRIBUTE) != null) {
        return ScimErrors.error(
            Response.Status.BAD_REQUEST,
            "invalidSyntax",
            "The request body is not a SCIM User resource");
      }
    }
    Object userName = raw.get("userName");
    boolean named = userName instanceof String s && !s.isBlank();
    if (write == Write.PATCH) {
      if (!named || !DirectoryUserFields.hasUsableEmail(raw)) {
        return ScimErrors.invalidValue("Required attributes missing");
      }
    } else {
      if (!(userName instanceof String)) return ScimErrors.invalidValue("'userName' is required");
      if (!named) return ScimErrors.invalidValue("Required attributes missing: username");
      if (!DirectoryUserFields.hasUsableEmail(raw)) {
        // WorkOS answers a full replacement without an email as if the user were not there
        return write == Write.CREATE
            ? ScimErrors.invalidValue("Required attributes missing: emails")
            : ScimErrors.error(Response.Status.NOT_FOUND, null, "User '" + scimId + "' not found");
      }
    }
    // the IdP's own user ID, required by the directory's type (D-113); a missing one is refused too
    String type = type(ctx);
    Object externalId = raw.get("externalId");
    if (Directories.AZURE.equals(type) && !matches(GUID, externalId)) {
      return ScimErrors.invalidValue(AZURE_GUID_DETAIL);
    }
    if (Directories.OKTA.equals(type) && !matches(OKTA_USER_ID, externalId)) {
      return ScimErrors.invalidValue(OKTA_USER_ID_DETAIL);
    }
    return null;
  }

  /**
   * WorkOS's uniqueness rules ({@code workos-scim-uniqueness.json}, D-109), on a create, PUT or PATCH
   * and so on a reactivation: no other user of the directory has this {@code userName},
   * case-insensitively, deactivated users included and users the IdP deleted left out; and, when the
   * user is active after the write, no other active user has its email ({@link
   * DirectoryUserFields#email}, WorkOS's choice; other entries of {@code emails} do not count). 409
   * {@code uniqueness} with WorkOS's detail, naming the {@code userName} as sent and the email
   * lowercased. Null when the write may go on.
   *
   * @param userId the Keycloak user written; null on a create
   */
  private static Response taken(
      OrganizationScimContext ctx, Map<String, Object> raw, String userId) {
    DirectoryUsers users = users(ctx);
    String orgId = ctx.getOrganizationId();
    if (raw.get("userName") instanceof String name
        && users.userNameHolder(orgId, name, userId) != null) {
      return ScimErrors.error(
          Response.Status.CONFLICT,
          "uniqueness",
          "Another user already exists with this username '" + name + "'");
    }
    if (Boolean.FALSE.equals(ScimPatch.active(raw))) return null;
    String email = DirectoryUserFields.email(raw);
    if (email != null && users.emailHolder(orgId, email, userId) != null) {
      return ScimErrors.error(
          Response.Status.CONFLICT,
          "uniqueness",
          "Another user already exists with this email '" + email + "'");
    }
    return null;
  }

  /**
   * WorkOS's schema errors for a create or PUT body ({@code workos-scim-requirements.json}): {@code
   * active} a boolean (Entra ID's {@code "False"} comes only in PATCHes, D-90), {@code emails} an
   * array, the name parts strings. Null when the types are right; a null value counts as absent.
   */
  static String typeError(Map<?, ?> body) {
    Object active = body.get("active");
    if (active != null && !(active instanceof Boolean))
      return expected("active", "boolean", active);
    Object emails = body.get("emails");
    if (emails != null && !(emails instanceof List<?>)) return expected("emails", "array", emails);
    if (body.get("name") instanceof Map<?, ?> name) {
      for (String part : List.of("givenName", "familyName")) {
        Object v = name.get(part);
        if (v != null && !(v instanceof String)) return expected("name." + part, "string", v);
      }
    }
    return null;
  }

  /** WorkOS's detail for a value of the wrong JSON type, {@code scimType} {@code invalidSyntax}. */
  static String expected(String path, String type, Object value) {
    String received =
        value instanceof String
            ? "string"
            : value instanceof Number
                ? "number"
                : value instanceof Boolean
                    ? "boolean"
                    : value instanceof List<?> ? "array" : "object";
    return "'" + path + "' is expected " + type + ", received " + received;
  }

  /**
   * The IdP's last view of the user, for a PATCH to apply to: the row's {@code RAW}, or, for a user
   * no write has described yet (D-91), what SCIM shows of it.
   */
  private Map<String, Object> stored(OrganizationScimContext ctx, String userId, User now) {
    WosDirectoryUserEntity e = users(ctx).byUser(ctx.getOrganizationId(), userId);
    if (e != null && e.getRaw() != null) return Json.read(e.getRaw());
    Map<String, Object> shown = raw(now);
    shown.remove("active");
    return shown;
  }

  /**
   * The operations Metatavu stores (plan §5.3.2): a path it has a user attribute for, other than
   * {@code active}; from a pathless operation, the keys it stores. The rest live in {@code RAW}
   * only, so Entra ID's default PATCHes ({@code title}, {@code displayName}, the enterprise
   * extension) no longer answer 400.
   */
  PatchRequest forPhaseTwo(PatchRequest request) {
    PatchRequest out = new PatchRequest();
    out.setSchemas(request.getSchemas());
    List<PatchRequestOperationsInner> ops = new ArrayList<>();
    if (request.getOperations() != null) {
      for (PatchRequestOperationsInner op : request.getOperations()) {
        if (op.getPath() == null || op.getPath().isBlank()) {
          if (!(op.getValue() instanceof Map<?, ?> value)) continue;
          Map<String, Object> kept = new LinkedHashMap<>();
          for (Map.Entry<?, ?> e : value.entrySet()) {
            String key = String.valueOf(e.getKey());
            String path = stored(key);
            if (path != null) kept.put(path, e.getValue());
            else if (e.getValue() instanceof Map<?, ?> sub) {
              // {"name": {"givenName": …}}: Metatavu knows name.givenName, not name
              for (Map.Entry<?, ?> s : sub.entrySet()) {
                String subPath = stored(key + "." + s.getKey());
                if (subPath != null) kept.put(subPath, s.getValue());
              }
            }
          }
          if (!kept.isEmpty()) ops.add(copy(op, null, kept));
          continue;
        }
        String path = stored(op.getPath().trim());
        if (path != null) ops.add(copy(op, path, op.getValue()));
      }
    }
    out.setOperations(ops);
    return out;
  }

  /** The path Metatavu knows for a SCIM path it stores, or null. */
  private String stored(String path) {
    String p = path;
    if (p.regionMatches(true, 0, CORE_PREFIX, 0, CORE_PREFIX.length())) {
      p = p.substring(CORE_PREFIX.length());
    }
    if (p.isEmpty() || p.equalsIgnoreCase("active")) return null;
    if (EMAILS_PATH.matcher(p).matches()) return p;
    for (String readOnly : List.of("id", "meta", "schemas", "groups")) {
      if (p.equalsIgnoreCase(readOnly)) return null;
    }
    return attributes.findByScimPath(p) != null ? p : null;
  }

  private static PatchRequestOperationsInner copy(
      PatchRequestOperationsInner op, String path, Object value) {
    PatchRequestOperationsInner out = new PatchRequestOperationsInner();
    out.setOp(op.getOp() == null ? null : op.getOp().toLowerCase(Locale.ROOT));
    out.setPath(path);
    out.setValue(value);
    return out;
  }

  /** A create or PUT body as {@code RAW}: read-only attributes and nulls dropped. */
  static Map<String, Object> raw(User body) {
    if (body == null) return new LinkedHashMap<>();
    return withoutNulls(ScimPatch.replacement(Json.MAPPER.convertValue(body, MAP)));
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> withoutNulls(Map<String, Object> m) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : m.entrySet()) {
      Object v = e.getValue();
      if (v == null) continue;
      if (v instanceof Map<?, ?> nested) v = withoutNulls((Map<String, Object>) nested);
      else if (v instanceof List<?> list) {
        List<Object> items = new ArrayList<>();
        for (Object item : list) {
          if (item == null) continue;
          items.add(item instanceof Map<?, ?> im ? withoutNulls((Map<String, Object>) im) : item);
        }
        v = items;
      }
      out.put(e.getKey(), v);
    }
    return out;
  }

  static final com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>> MAP =
      new com.fasterxml.jackson.core.type.TypeReference<>() {};

  private static Ctx ctx(OrganizationScimContext ctx) {
    return new Ctx(ctx.getSession(), ctx.getRealm());
  }

  private static DirectoryUsers users(OrganizationScimContext ctx) {
    return new DirectoryUsers(ctx(ctx));
  }
}
