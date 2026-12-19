package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.migration.ImportConflict;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import io.phasetwo.service.model.DomainModel;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;

/**
 * Directory users, the rows of {@code WOS_DIRECTORY_USER} (Directory Sync plan §5.3). Each has two
 * ids, as WorkOS keeps them: {@code scim_user_…}, which the IdP stores and every SCIM response
 * names, and {@code directory_user_…}, the REST API's (§5.3.1). Every lookup is scoped to the
 * environment and the organization whose directory it is.
 */
@JBossLog
public final class DirectoryUsers {
  public static final String SCIM_PREFIX = "scim_user";
  public static final String ID_PREFIX = "directory_user";

  public static final String ACTIVE = "active";

  /** Deactivated by the IdP with {@code dsync-inactive-users = keep}: WorkOS's state (D-3). */
  public static final String INACTIVE = "inactive";

  /**
   * Deactivated by the IdP with {@code dsync-inactive-users = delete} (the default): the directory
   * user is deleted for the WorkOS API, while SCIM still shows the IdP its resource with {@code
   * active: false}, as WorkOS does (D-94). {@code active: true} brings it back with a new {@code
   * directory_user_…} id.
   */
  public static final String DELETED = "deleted";

  /**
   * Deleted by the IdP ({@code DELETE /Users/{id}}): gone from SCIM too (404, as WorkOS). The row is
   * kept so that SCIM does not show the Keycloak user, still an inactive member, as a new directory
   * user; a create for the same user replaces it with new ids (D-94).
   */
  public static final String REMOVED = "removed";

  private final Ctx ctx;

  public DirectoryUsers(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The organization's directory user with this {@code scim_user_…} id, or null. */
  public WosDirectoryUserEntity byScimId(String orgId, String scimId) {
    if (orgId == null || scimId == null) return null;
    return ctx.em
        .createQuery(
            "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.scimId = :s",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("s", scimId)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  /** The organization's directory user for this Keycloak user, or null. */
  public WosDirectoryUserEntity byUser(String orgId, String userId) {
    if (orgId == null || userId == null) return null;
    return ctx.em
        .createQuery(
            "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.userId = :u",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("u", userId)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  /**
   * The organization's directory users whose {@code IDP_ID} is exactly this SCIM {@code externalId}
   * (RFC 7643: {@code caseExact}). WorkOS does not keep it unique, so there may be several (D-94).
   */
  public List<WosDirectoryUserEntity> byIdpId(String orgId, String idpId) {
    if (orgId == null || idpId == null) return List.of();
    return ctx.em
        .createQuery(
            "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.idpId = :i order by e.createdAt, e.id",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("i", idpId)
        .getResultList();
  }

  /**
   * The directory's users whose {@code userName} is this one, case-insensitively, oldest first
   * (the {@code userName eq} filter, D-126). Deleted rows are the caller's to leave out.
   */
  public List<WosDirectoryUserEntity> byUserName(String orgId, String userName) {
    String v = lower(userName);
    if (orgId == null || v == null) return List.of();
    return ctx.em
        .createQuery(
            "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.userName = :v order by e.createdAt, e.id",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("v", v)
        .getResultList();
  }

  /** Whether this environment keeps a deactivated directory user ({@code keep}, D-3). */
  public boolean keepsInactive() {
    return "keep".equals(ctx.realm.getAttribute(WorkOS.CONFIG_DSYNC_INACTIVE_USERS));
  }

  /**
   * The IdP deactivated the user (D-3): {@link #INACTIVE} with {@code keep}, else {@link #DELETED}.
   * Returns whether the state changed.
   */
  public boolean deactivate(WosDirectoryUserEntity e) {
    if (e == null || !ACTIVE.equals(e.getState())) return false;
    e.setState(keepsInactive() ? INACTIVE : DELETED);
    touch(e);
    return true;
  }

  /**
   * The IdP reactivated the user: an {@link #INACTIVE} one becomes active with its id, a {@link
   * #DELETED} one is a new directory user, with a new {@code directory_user_…} id and the same SCIM
   * id, as WorkOS does (Phase 0.8, D-94). Returns the active row, or null when nothing changed.
   */
  public WosDirectoryUserEntity reactivate(WosDirectoryUserEntity e) {
    if (e == null) return null;
    if (INACTIVE.equals(e.getState())) {
      e.setState(ACTIVE);
      touch(e);
      return e;
    }
    if (DELETED.equals(e.getState())) return replace(e, e.getScimId());
    return null;
  }

  /** The IdP deleted the SCIM resource: {@link #REMOVED}, and out of every group (D-98). */
  public void remove(WosDirectoryUserEntity e) {
    if (e == null || REMOVED.equals(e.getState())) return;
    e.setState(REMOVED);
    touch(e);
    new DirectoryGroups(ctx).removeEverywhere(e.getId());
  }

  /**
   * A create for a user whose resource the IdP deleted: a new directory user with new ids, as on
   * WorkOS, where a create after a {@code DELETE} answers a new {@code scim_user_…} id (D-94).
   */
  public WosDirectoryUserEntity recreate(WosDirectoryUserEntity e) {
    return replace(e, Ids.id(SCIM_PREFIX));
  }

  /** The row again as a new active directory user (the id is the primary key: a new row). */
  private WosDirectoryUserEntity replace(WosDirectoryUserEntity e, String scimId) {
    WosDirectoryUserEntity n = new WosDirectoryUserEntity();
    n.setId(Ids.id(ID_PREFIX));
    n.setScimId(scimId);
    n.setRealmId(e.getRealmId());
    n.setOrgId(e.getOrgId());
    n.setDirectoryId(e.getDirectoryId());
    n.setUserId(e.getUserId());
    n.setIdpId(e.getIdpId());
    n.setState(ACTIVE);
    n.setRaw(e.getRaw());
    n.setUserName(e.getUserName());
    n.setEmail(e.getEmail());
    n.setCustomAttributes(e.getCustomAttributes());
    if (scimId.equals(e.getScimId())) n.setImported(e.getImported());
    long now = ctx.now();
    n.setCreatedAt(now);
    n.setUpdatedAt(now);
    // the unique keys (directory, user) and (directory, SCIM id) are the old row's
    ctx.em.remove(e);
    ctx.em.flush();
    ctx.em.persist(n);
    ctx.em.flush();
    DirectoryGroups groups = new DirectoryGroups(ctx);
    // a reactivation keeps the SCIM id and the groups; a create after DELETE has neither (D-98)
    if (scimId.equals(e.getScimId())) groups.moveMember(e.getId(), n.getId());
    else groups.removeEverywhere(e.getId());
    log.debugf("Directory user %s replaced by %s in %s", e.getId(), n.getId(), ctx.realm.getName());
    return n;
  }

  private void touch(WosDirectoryUserEntity e) {
    e.setUpdatedAt(Math.max(ctx.now(), e.getUpdatedAt() == null ? 0 : e.getUpdatedAt()));
    ctx.em.flush();
  }

  /**
   * The IdP wrote the user (a PUT or PATCH, plan §5.3.2): {@code RAW} becomes its new view, and
   * {@code IDP_ID}, {@code CUSTOM_ATTRIBUTES} and {@code UPDATED_AT} follow it. Makes the row when
   * the user has none yet (D-91).
   */
  public WosDirectoryUserEntity write(String orgId, String userId, Map<String, Object> raw) {
    WosDirectoryUserEntity e = ensure(orgId, userId, null, null);
    if (e == null) return null;
    ComponentModel c = new Directories(ctx).component(orgId);
    e.setRaw(Json.write(raw));
    keys(e, raw);
    e.setIdpId(raw.get("externalId") instanceof String s ? s : null);
    e.setCustomAttributes(Json.write(DirectoryUserFields.customAttributes(raw, mappings(c))));
    e.setUpdatedAt(Math.max(ctx.now(), e.getUpdatedAt() == null ? 0 : e.getUpdatedAt()));
    // an imported user the IdP wrote through TwerkOS holds the SCIM id TwerkOS answered (D-117)
    if (UNMAPPED.equals(e.getImported())) e.setImported(null);
    ctx.em.flush();
    return e;
  }

  /**
   * The organization's directory user for this Keycloak user, made with new ids when it has none
   * (D-91): on a create, and for a user SCIM shows that no row describes yet (provisioned through
   * Phase Two's URL before TwerkOS, or adopted). {@code raw} is the IdP's JSON, or null.
   */
  public WosDirectoryUserEntity ensure(String orgId, String userId, String raw, String idpId) {
    WosDirectoryUserEntity e = byUser(orgId, userId);
    if (e != null) return e;
    ComponentModel c = new Directories(ctx).ensure(orgId);
    if (c == null) return null;
    long now = ctx.now();
    e = new WosDirectoryUserEntity();
    e.setId(Ids.id(ID_PREFIX));
    e.setScimId(Ids.id(SCIM_PREFIX));
    e.setRealmId(ctx.realm.getId());
    e.setOrgId(orgId);
    e.setDirectoryId(c.get(Directories.ID));
    e.setUserId(userId);
    e.setIdpId(idpId);
    e.setState(ACTIVE);
    e.setRaw(raw);
    if (raw != null) {
      Map<String, Object> view = Json.read(raw);
      keys(e, view);
      e.setCustomAttributes(Json.write(DirectoryUserFields.customAttributes(view, mappings(c))));
    }
    e.setCreatedAt(now);
    e.setUpdatedAt(now);
    ctx.em.persist(e);
    ctx.em.flush();
    log.debugf(
        "Directory user %s (%s) for user %s in directory %s of %s",
        e.getId(), e.getScimId(), userId, e.getDirectoryId(), ctx.realm.getName());
    return e;
  }

  // ------------------------------------------------------------------ migration import

  /** {@code IMPORTED}: an imported row whose SCIM id is a placeholder (D-117). */
  public static final String UNMAPPED = "unmapped";

  /** {@code IMPORTED}: an imported row whose SCIM id is WorkOS's (plan §7.3). */
  public static final String MAPPED = "mapped";

  /**
   * Imports a WorkOS directory user ({@code GET /directories/{id}/users}, plan §7.2) with its id,
   * {@code idp_id}, state, times and {@code custom_attributes}. The environment user is the one
   * with its email (Directory Provisioning made it an AuthKit user, which the {@code users} step
   * imported) when the organization has it as a member or the email is on one of its verified
   * domains, as a SCIM create takes an existing user (D-112); otherwise a new user, whose profile
   * the directory owns (D-2). The membership is granted when missing (inactive for an inactive
   * directory user, with WorkOS's roles), made {@code directory_managed}, and the user gets {@code
   * scim-managed}. {@code RAW} is a SCIM user built from WorkOS's fields until WorkOS's SCIM record is
   * read (§7.3), and the SCIM id a placeholder ({@link #UNMAPPED}). No event.
   *
   * @return notes (roles the environment does not have)
   * @throws io.phasetwo.keycloak.workos.core.migration.ImportConflict when the email belongs to a
   *     user the directory may not take, or the id or user is another directory user's
   */
  public List<String> importUser(Map<String, Object> w) {
    String id = Params.str(w, "id");
    String directoryId = Params.str(w, "directory_id");
    if (id == null || directoryId == null)
      throw new IllegalArgumentException("a directory user needs an id and a directory_id");
    Directory dir = new Directory(ctx);
    String orgId = new Directories(ctx).orgIdForId(directoryId);
    OrganizationModel o = orgId == null ? null : dir.orgs().getOrganizationById(ctx.realm, orgId);
    if (o == null) throw new IllegalArgumentException("directory " + directoryId + " not imported");
    WosDirectoryUserEntity e = ctx.em.find(WosDirectoryUserEntity.class, id);
    if (e != null && !(ctx.realm.getId().equals(e.getRealmId()) && orgId.equals(e.getOrgId())))
      throw new ImportConflict("directory user " + id + " belongs to another directory");
    String email = lower(Params.str(w, "email"));
    UserModel u = e == null ? null : ctx.session.users().getUserById(ctx.realm, e.getUserId());
    boolean made = false;
    if (u == null) {
      if (email == null)
        throw new IllegalArgumentException("a directory user without an email has no user (D-2)");
      u = dir.userByEmail(email);
      if (u == null) u = ctx.session.users().getUserByUsername(ctx.realm, email);
      if (u != null && !takeable(o, u))
        throw new ImportConflict(
            "the email " + email + " belongs to a user outside organization " + dir.orgId(o));
      if (u == null) {
        u = ctx.session.users().addUser(ctx.realm, email);
        u.setEnabled(true);
        u.setEmail(email);
        u.setFirstName(Params.str(w, "first_name"));
        u.setLastName(Params.str(w, "last_name"));
        // the organization whose directory made the user owns its profile (D-112)
        u.setSingleAttribute(Directory.DIRECTORY_ORG_ATTR, orgId);
        made = true;
      }
    }
    WosDirectoryUserEntity other = byUser(orgId, u.getId());
    if (other != null && !other.getId().equals(id)) {
      if (!(REMOVED.equals(other.getState()) || DELETED.equals(other.getState())))
        throw new ImportConflict(
            "user " + email + " is directory user " + other.getId() + " of this directory already");
      // WorkOS made the user again with a new id (a create after a delete, or a reactivation under
      // its default of deleting deactivated users, D-94); (directory, user) is unique: the old row
      // goes
      new DirectoryGroups(ctx).removeEverywhere(other.getId());
      ctx.em.remove(other);
      ctx.em.flush();
    }
    List<String> notes = new ArrayList<>();
    boolean active = !INACTIVE.equals(Params.str(w, "state"));
    if (!o.hasMembership(u)) {
      o.grantMembership(u);
      dir.membershipId(o, u);
      List<String> slugs = new ArrayList<>();
      if (w.get("roles") instanceof List<?> rs)
        for (Object r : rs)
          if (r instanceof Map<?, ?> rm && rm.get("slug") != null)
            slugs.add(String.valueOf(rm.get("slug")));
      if (slugs.isEmpty()) slugs.add(new Roles(ctx).defaultRole());
      List<String> missing = new Roles(ctx).importMemberRoles(o, u, slugs);
      if (!missing.isEmpty())
        notes.add("roles not in this environment: " + String.join(", ", missing));
      if (!active) o.getMembershipDetails(u).setSingleAttribute(Directory.STATUS_ATTR, INACTIVE);
    }
    RoleModel scimManaged = ctx.realm.getRole(Environment.SCIM_MANAGED_ROLE);
    if (scimManaged != null && !u.hasRole(scimManaged)) u.grantRole(scimManaged);
    Members members = new Members(ctx);
    members.setAdopted(o, u, !orgId.equals(u.getFirstAttribute(Directory.DIRECTORY_ORG_ATTR)));
    members.manage(o, u, directoryId);
    boolean fresh = e == null;
    if (fresh) {
      e = new WosDirectoryUserEntity();
      e.setId(id);
      e.setScimId(Ids.id(SCIM_PREFIX));
      e.setRealmId(ctx.realm.getId());
      e.setOrgId(orgId);
      e.setDirectoryId(directoryId);
      e.setUserId(u.getId());
      e.setImported(UNMAPPED);
    }
    e.setState(active ? ACTIVE : INACTIVE);
    e.setIdpId(Params.str(w, "idp_id"));
    // WorkOS's SCIM record, once read (§7.3), describes the user better than its REST fields
    if (!MAPPED.equals(e.getImported())) {
      Map<String, Object> raw = scimUser(w, email, active);
      e.setRaw(Json.write(raw));
      keys(e, raw);
    }
    e.setCustomAttributes(
        Json.write(w.get("custom_attributes") instanceof Map<?, ?> m ? m : Map.of()));
    long now = ctx.now();
    e.setCreatedAt(epoch(Params.str(w, "created_at"), fresh ? now : e.getCreatedAt()));
    e.setUpdatedAt(epoch(Params.str(w, "updated_at"), now));
    if (fresh) ctx.em.persist(e);
    ctx.em.flush();
    log.debugf(
        "Directory user %s imported for user %s (%s) in %s",
        id, u.getId(), made ? "made" : "matched", ctx.realm.getName());
    return notes;
  }

  /**
   * Plan §7.3's id mapping: WorkOS's SCIM record of a user ({@code GET {workos_scim_url}/Users}),
   * read with the IdP's token, names the imported row it describes, which takes WorkOS's {@code
   * scim_user_…} id (the one the IdP holds) and the record as {@code RAW} ({@code id} and {@code meta}
   * dropped), and becomes {@link #MAPPED} (D-121). Only {@link #UNMAPPED} rows of the organization
   * are candidates: by {@code externalId} (= {@code IDP_ID}), else among rows without an {@code
   * IDP_ID} by {@code userName}, then by the chosen email, case-insensitively; several candidates
   * at a step are narrowed by the next, and a match that stays ambiguous maps nothing. {@code
   * CUSTOM_ATTRIBUTES} stay as WorkOS computed them. Returns whether a row was mapped.
   */
  public boolean mapScim(String orgId, Map<String, Object> scim) {
    if (!(scim.get("id") instanceof String id) || !id.startsWith(SCIM_PREFIX + "_")) return false;
    if (byScimId(orgId, id) != null) return false;
    String ext = scim.get("externalId") instanceof String s && !s.isBlank() ? s : null;
    String userName = lower(scim.get("userName") instanceof String s ? s : null);
    String email = lower(DirectoryUserFields.email(scim));
    List<WosDirectoryUserEntity> found = ext == null ? List.of() : unmapped(orgId, "e.idpId", ext);
    if (found.isEmpty()) {
      // a row with another IDP_ID is another of the IdP's users, whatever its name or email
      found =
          unmapped(orgId, "e.userName", userName).stream()
              .filter(e -> e.getIdpId() == null || e.getIdpId().isBlank())
              .toList();
      if (found.isEmpty())
        found =
            unmapped(orgId, "e.email", email).stream()
                .filter(e -> e.getIdpId() == null || e.getIdpId().isBlank())
                .toList();
    }
    if (found.size() > 1 && userName != null) {
      List<WosDirectoryUserEntity> n =
          found.stream().filter(e -> userName.equals(e.getUserName())).toList();
      if (!n.isEmpty()) found = n;
    }
    if (found.size() > 1 && email != null) {
      List<WosDirectoryUserEntity> n =
          found.stream().filter(e -> email.equals(e.getEmail())).toList();
      if (!n.isEmpty()) found = n;
    }
    if (found.size() != 1) {
      if (found.size() > 1)
        log.debugf(
            "SCIM user %s matches %d imported directory users in %s; not mapped",
            id, found.size(), ctx.realm.getName());
      return false;
    }
    WosDirectoryUserEntity e = found.get(0);
    Map<String, Object> raw = new java.util.LinkedHashMap<>(scim);
    raw.remove("id");
    raw.remove("meta");
    raw.remove("groups");
    e.setScimId(id);
    e.setRaw(Json.write(raw));
    keys(e, raw);
    if ((e.getIdpId() == null || e.getIdpId().isBlank()) && ext != null) e.setIdpId(ext);
    e.setImported(MAPPED);
    ctx.em.flush();
    log.debugf("Directory user %s mapped to %s in %s", e.getId(), id, ctx.realm.getName());
    return true;
  }

  /** How many of the organization's imported directory users still have a placeholder SCIM id. */
  public long unmappedCount(String orgId) {
    return importedCount(orgId, UNMAPPED);
  }

  /** How many of the organization's directory users have {@code IMPORTED} = {@code value}. */
  public long importedCount(String orgId, String value) {
    return ctx.em
        .createQuery(
            "select count(e) from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.imported = :i",
            Long.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("i", value)
        .getSingleResult();
  }

  private List<WosDirectoryUserEntity> unmapped(String orgId, String column, String value) {
    if (value == null) return List.of();
    return ctx.em
        .createQuery(
            "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.imported = :i and e.state <> :removed and "
                + column
                + " = :v order by e.createdAt, e.id",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("i", UNMAPPED)
        .setParameter("removed", REMOVED)
        .setParameter("v", value)
        .getResultList();
  }

  /**
   * The live sync found the directory user gone from WorkOS (plan §7.2): {@link #REMOVED} and out of
   * every group, as a SCIM {@code DELETE} leaves it. The membership is the {@code
   * organization_membership.*} events' to change. Returns whether there was such a user.
   */
  public boolean importRemove(String orgId, String id) {
    WosDirectoryUserEntity e = id == null ? null : ctx.em.find(WosDirectoryUserEntity.class, id);
    if (e == null || !ctx.realm.getId().equals(e.getRealmId()) || !e.getOrgId().equals(orgId))
      return false;
    remove(e);
    return true;
  }

  /**
   * Whether an import may take an existing user as a directory user (D-112's rule): a member of the
   * organization, or a user whose email is on one of its verified domains. Never a service account.
   */
  private static boolean takeable(OrganizationModel o, UserModel u) {
    if (u.getServiceAccountClientLink() != null) return false;
    if (o.hasMembership(u)) return true;
    String email = u.getEmail();
    int at = email == null ? -1 : email.lastIndexOf('@');
    if (at < 0) return false;
    DomainModel d = o.getDomain(email.substring(at + 1).toLowerCase(Locale.ROOT));
    return d != null && d.isVerified();
  }

  /**
   * A SCIM user for {@code RAW} from WorkOS's REST fields (D-117): {@code externalId}, {@code
   * userName} (WorkOS's {@code username}, else the email), {@code name}, the email as the primary
   * work email, {@code title} and {@code active}, so that the API shows what WorkOS showed.
   */
  static Map<String, Object> scimUser(Map<String, Object> w, String email, boolean active) {
    Map<String, Object> raw = new java.util.LinkedHashMap<>();
    raw.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:User"));
    if (Params.str(w, "idp_id") != null) raw.put("externalId", Params.str(w, "idp_id"));
    String userName = Params.str(w, "username");
    raw.put("userName", userName != null ? userName : email);
    Map<String, Object> name = new java.util.LinkedHashMap<>();
    if (Params.str(w, "first_name") != null) name.put("givenName", Params.str(w, "first_name"));
    if (Params.str(w, "last_name") != null) name.put("familyName", Params.str(w, "last_name"));
    if (Params.str(w, "name") != null) name.put("formatted", Params.str(w, "name"));
    if (!name.isEmpty()) raw.put("name", name);
    if (email != null)
      raw.put("emails", List.of(Map.of("value", email, "primary", true, "type", "work")));
    if (Params.str(w, "job_title") != null) raw.put("title", Params.str(w, "job_title"));
    raw.put("active", active);
    return raw;
  }

  static long epoch(String iso, Long fallback) {
    try {
      if (iso != null) return java.time.Instant.parse(iso).toEpochMilli();
    } catch (RuntimeException ex) {
      // WorkOS's own timestamps; a bad one falls back
    }
    return fallback == null ? 0 : fallback;
  }

  /**
   * The custom attribute mappings for a directory: the environment's {@code
   * dsync-custom-attributes} with the directory's overrides (plan §5.3.2, D-92). A stored setting
   * that no longer parses counts as none, with a warning, so that SCIM keeps working.
   */
  public List<DirectoryUserFields.Mapping> mappings(ComponentModel directory) {
    List<DirectoryUserFields.Mapping> env = List.of();
    try {
      env =
          DirectoryUserFields.parse(
              ctx.realm.getAttribute(WorkOS.CONFIG_DSYNC_CUSTOM_ATTRIBUTES), false);
    } catch (IllegalArgumentException ex) {
      log.warnf("Ignoring dsync-custom-attributes of %s: %s", ctx.realm.getName(), ex.getMessage());
    }
    if (directory == null) return env;
    try {
      return DirectoryUserFields.merge(
          env, DirectoryUserFields.parse(directory.get(Directories.CUSTOM_ATTRIBUTES), true));
    } catch (IllegalArgumentException ex) {
      log.warnf(
          "Ignoring the custom attribute overrides of directory %s: %s",
          directory.get(Directories.ID), ex.getMessage());
      return env;
    }
  }

  /** The lookup copies of {@code RAW}'s {@code userName} and the chosen email, lowercased (D-109). */
  private static void keys(WosDirectoryUserEntity e, Map<String, Object> raw) {
    e.setUserName(lower(raw.get("userName") instanceof String u ? u : null));
    e.setEmail(lower(DirectoryUserFields.email(raw)));
  }

  /** WorkOS compares {@code userName} and emails case-insensitively (D-109). */
  public static String lower(String s) {
    return s == null || s.isBlank() ? null : s.trim().toLowerCase(Locale.ROOT);
  }

  /**
   * Another of the directory's users with this {@code userName}, case-insensitively: deactivated
   * ones count, users the IdP deleted do not, as on WorkOS (D-109). Null when none.
   *
   * @param userId the Keycloak user being written, who does not count; null on a create
   */
  public WosDirectoryUserEntity userNameHolder(String orgId, String userName, String userId) {
    return holder(orgId, "e.userName", lower(userName), userId, "e.state <> :s", REMOVED);
  }

  /**
   * Another of the directory's active users with this email, case-insensitively; a deactivated
   * user's email is free, as on WorkOS (D-109). Null when none.
   */
  public WosDirectoryUserEntity emailHolder(String orgId, String email, String userId) {
    return holder(orgId, "e.email", lower(email), userId, "e.state = :s", ACTIVE);
  }

  private WosDirectoryUserEntity holder(
      String orgId, String column, String value, String userId, String stateRule, String state) {
    if (orgId == null || value == null) return null;
    var q =
        ctx.em
            .createQuery(
                "select e from WosDirectoryUserEntity e where e.realmId = :r and e.orgId = :o and "
                    + column
                    + " = :v and "
                    + stateRule
                    + (userId == null ? "" : " and e.userId <> :u")
                    + " order by e.createdAt, e.id",
                WosDirectoryUserEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("o", orgId)
            .setParameter("v", value)
            .setParameter("s", state);
    if (userId != null) q.setParameter("u", userId);
    return q.setMaxResults(1).getResultStream().findFirst().orElse(null);
  }

  /**
   * Start-up back-fill of the lookup columns for rows written before they existed (D-109),
   * idempotent. Returns the number of rows filled.
   */
  public int backfillKeys() {
    List<WosDirectoryUserEntity> rows =
        ctx.em
            .createQuery(
                "select e from WosDirectoryUserEntity e where e.realmId = :r and e.raw is not null"
                    + " and e.userName is null and e.email is null",
                WosDirectoryUserEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList();
    int n = 0;
    for (WosDirectoryUserEntity e : rows) {
      keys(e, Json.read(e.getRaw()));
      if (e.getUserName() != null || e.getEmail() != null) n++;
    }
    ctx.em.flush();
    return n;
  }

  /**
   * The directory user's fields from {@code idp_id} to {@code custom_attributes}, in WorkOS's order
   * ({@link DirectoryUserFields#fields}), read from {@code RAW} and the stored {@code
   * CUSTOM_ATTRIBUTES}.
   */
  public static Map<String, Object> fields(WosDirectoryUserEntity e) {
    Map<String, Object> raw = e.getRaw() == null ? Map.of() : Json.read(e.getRaw());
    Map<String, Object> custom =
        e.getCustomAttributes() == null ? Map.of() : Json.read(e.getCustomAttributes());
    Map<String, Object> out = DirectoryUserFields.fields(raw, custom);
    // the column is the write's answer to the IdP's externalId (D-86)
    if (out.get("idp_id") == null) out.put("idp_id", e.getIdpId());
    return out;
  }
}
