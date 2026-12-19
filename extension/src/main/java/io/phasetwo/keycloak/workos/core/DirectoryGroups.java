package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.core.migration.ImportConflict;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryGroupEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryGroupMemberEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import jakarta.persistence.TypedQuery;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.component.ComponentModel;

/**
 * Directory groups, the rows of {@code WOS_DIRECTORY_GROUP} and {@code WOS_DIRECTORY_GROUP_MEMBER}
 * (Directory Sync plan §5.4, D-1). Like a directory user, a group has a {@code scim_group_…} id for
 * the IdP and a {@code directory_group_…} id for the REST API. Its members are directory users of
 * the same directory. Every lookup is scoped to the environment and the organization.
 */
@JBossLog
public final class DirectoryGroups {
  public static final String SCIM_PREFIX = "scim_group";
  public static final String ID_PREFIX = "directory_group";

  private final Ctx ctx;

  public DirectoryGroups(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The organization's group with this {@code scim_group_…} id, or null. */
  public WosDirectoryGroupEntity byScimId(String orgId, String scimId) {
    if (orgId == null || scimId == null) return null;
    return query("e.scimId = :s", orgId)
        .setParameter("s", scimId)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  /** The organization's group with this {@code directory_group_…} id, or null. */
  public WosDirectoryGroupEntity byId(String orgId, String id) {
    if (orgId == null || id == null) return null;
    WosDirectoryGroupEntity e = ctx.em.find(WosDirectoryGroupEntity.class, id);
    return e != null && ctx.realm.getId().equals(e.getRealmId()) && orgId.equals(e.getOrgId())
        ? e
        : null;
  }

  /**
   * The organization's groups, oldest first, as WorkOS lists them; {@code name}, {@code idpId} and
   * {@code scimId} narrow to exact matches when not null.
   */
  public List<WosDirectoryGroupEntity> list(
      String orgId, String name, String idpId, String scimId, int first, int max) {
    return where(
            ctx.em.createQuery(
                "select e from WosDirectoryGroupEntity e where "
                    + clause(name, idpId, scimId)
                    + " order by e.createdAt, e.id",
                WosDirectoryGroupEntity.class),
            orgId,
            name,
            idpId,
            scimId)
        .setFirstResult(first)
        .setMaxResults(max)
        .getResultList();
  }

  /**
   * A group for the admin UI: ids, name, {@code idp_id}, the mapped role (plan §5.4) and the member
   * count (members the API shows). The list pages through {@link DsyncApi#dashboardGroups}.
   */
  public Map<String, Object> view(WosDirectoryGroupEntity g) {
    Map<String, Object> j = new LinkedHashMap<>();
    j.put("object", "directory_group");
    j.put("id", g.getId());
    j.put("directory_id", g.getDirectoryId());
    j.put("idp_id", g.getIdpId());
    j.put("name", g.getName());
    j.put("role_slug", g.getRoleSlug());
    j.put("members", members(g).stream().filter(Dsync::visible).count());
    j.put("created_at", Json.iso(g.getCreatedAt()));
    j.put("updated_at", Json.iso(g.getUpdatedAt()));
    return j;
  }

  /** How many groups {@link #list} would give without paging. */
  public long count(String orgId, String name, String idpId, String scimId) {
    return where(
            ctx.em.createQuery(
                "select count(e) from WosDirectoryGroupEntity e where "
                    + clause(name, idpId, scimId),
                Long.class),
            orgId,
            name,
            idpId,
            scimId)
        .getSingleResult();
  }

  private static String clause(String name, String idpId, String scimId) {
    return "e.realmId = :r and e.orgId = :o"
        + (name == null ? "" : " and e.name = :n")
        + (idpId == null ? "" : " and e.idpId = :i")
        + (scimId == null ? "" : " and e.scimId = :s");
  }

  private <T> TypedQuery<T> where(
      TypedQuery<T> q, String orgId, String name, String idpId, String scimId) {
    q.setParameter("r", ctx.realm.getId()).setParameter("o", orgId);
    if (name != null) q.setParameter("n", name);
    if (idpId != null) q.setParameter("i", idpId);
    if (scimId != null) q.setParameter("s", scimId);
    return q;
  }

  /**
   * Another group of the organization whose SCIM {@code externalId} is this one, or null: WorkOS
   * refuses such a group with 409 (D-98). A group sent without one (Okta) has none, whatever its
   * {@code IDP_ID}.
   */
  public WosDirectoryGroupEntity otherWithExternalId(
      String orgId, String externalId, String exceptId) {
    if (externalId == null) return null;
    for (WosDirectoryGroupEntity e :
        query("e.idpId = :i", orgId).setParameter("i", externalId).getResultList()) {
      if (e.getId().equals(exceptId)) continue;
      Map<String, Object> raw = e.getRaw() == null ? Map.of() : Json.read(e.getRaw());
      if (externalId.equals(raw.get("externalId"))) return e;
    }
    return null;
  }

  /**
   * A group of the organization whose identity is this one, or null: WorkOS refuses a new group
   * with another's identity with 409 (D-110). A group's identity is its current {@code externalId},
   * else its current {@code displayName}, compared exactly. Unlike {@code IDP_ID}, it follows a
   * rename.
   */
  public WosDirectoryGroupEntity withIdentity(String orgId, String identity) {
    if (identity == null) return null;
    for (WosDirectoryGroupEntity e :
        query("(e.idpId = :i or e.name = :i)", orgId).setParameter("i", identity).getResultList()) {
      if (identity.equals(identity(e))) return e;
    }
    return null;
  }

  /** The group's identity: its {@code externalId}, else its name (D-110). */
  public static String identity(WosDirectoryGroupEntity e) {
    Map<String, Object> raw = e.getRaw() == null ? Map.of() : Json.read(e.getRaw());
    return raw.get("externalId") instanceof String s ? s : e.getName();
  }

  private TypedQuery<WosDirectoryGroupEntity> query(String cond, String orgId) {
    return ctx.em
        .createQuery(
            "select e from WosDirectoryGroupEntity e where e.realmId = :r and e.orgId = :o and "
                + cond,
            WosDirectoryGroupEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId);
  }

  /**
   * A new group with new ids, as the IdP described it ({@code raw}, without members). Null when
   * the organization has no directory.
   */
  public WosDirectoryGroupEntity create(String orgId, Map<String, Object> raw) {
    ComponentModel c = new Directories(ctx).ensure(orgId);
    if (c == null) return null;
    long now = ctx.now();
    WosDirectoryGroupEntity e = new WosDirectoryGroupEntity();
    e.setId(Ids.id(ID_PREFIX));
    e.setScimId(Ids.id(SCIM_PREFIX));
    e.setRealmId(ctx.realm.getId());
    e.setOrgId(orgId);
    e.setDirectoryId(c.get(Directories.ID));
    e.setCreatedAt(now);
    fill(e, raw, now);
    ctx.em.persist(e);
    ctx.em.flush();
    log.debugf(
        "Directory group %s (%s) in directory %s of %s",
        e.getId(), e.getScimId(), e.getDirectoryId(), ctx.realm.getName());
    return e;
  }

  /**
   * The IdP wrote the group: {@code RAW}, {@code NAME} and {@code IDP_ID} follow it. An imported
   * group the IdP wrote through TwerkOS holds the SCIM id TwerkOS answered (D-117).
   */
  public void write(WosDirectoryGroupEntity e, Map<String, Object> raw) {
    fill(e, raw, Math.max(ctx.now(), e.getUpdatedAt() == null ? 0 : e.getUpdatedAt()));
    if (DirectoryUsers.UNMAPPED.equals(e.getImported())) e.setImported(null);
    ctx.em.flush();
  }

  /**
   * Imports a WorkOS directory group ({@code GET /directories/{id}/groups}, plan §7.2) with its id,
   * {@code idp_id}, name and times, and its members exactly as {@code member_ids} lists them
   * (WorkOS's {@code directory_user_…} ids, read with {@code ?group=}). {@code RAW} is a SCIM group
   * built from the name, with the {@code idp_id} as {@code externalId} when it is not the name
   * (WorkOS uses the name for a group sent without one), and the SCIM id a placeholder until §7.3
   * maps it (D-117). No event.
   *
   * @return notes (members not imported)
   */
  public List<String> importGroup(Map<String, Object> w) {
    String id = Params.str(w, "id");
    String directoryId = Params.str(w, "directory_id");
    if (id == null || directoryId == null)
      throw new IllegalArgumentException("a directory group needs an id and a directory_id");
    String orgId = new Directories(ctx).orgIdForId(directoryId);
    if (orgId == null)
      throw new IllegalArgumentException("directory " + directoryId + " not imported");
    WosDirectoryGroupEntity e = ctx.em.find(WosDirectoryGroupEntity.class, id);
    if (e != null && !(ctx.realm.getId().equals(e.getRealmId()) && orgId.equals(e.getOrgId())))
      throw new ImportConflict("directory group " + id + " belongs to another directory");
    boolean fresh = e == null;
    long now = ctx.now();
    if (fresh) {
      e = new WosDirectoryGroupEntity();
      e.setId(id);
      e.setScimId(Ids.id(SCIM_PREFIX));
      e.setRealmId(ctx.realm.getId());
      e.setOrgId(orgId);
      e.setDirectoryId(directoryId);
      e.setImported(DirectoryUsers.UNMAPPED);
    }
    String name = Params.str(w, "name");
    String idpId = Params.str(w, "idp_id");
    e.setName(name);
    e.setIdpId(idpId != null ? idpId : name);
    if (!DirectoryUsers.MAPPED.equals(e.getImported())) {
      Map<String, Object> raw = new LinkedHashMap<>();
      raw.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:Group"));
      if (idpId != null && !idpId.equals(name)) raw.put("externalId", idpId);
      raw.put("displayName", name);
      e.setRaw(Json.write(raw));
    }
    e.setCreatedAt(
        DirectoryUsers.epoch(Params.str(w, "created_at"), fresh ? now : e.getCreatedAt()));
    e.setUpdatedAt(DirectoryUsers.epoch(Params.str(w, "updated_at"), now));
    if (fresh) ctx.em.persist(e);
    ctx.em.flush();
    List<String> notes = new ArrayList<>();
    Set<String> wanted = new LinkedHashSet<>();
    if (w.get("member_ids") instanceof List<?> l) for (Object m : l) wanted.add(String.valueOf(m));
    for (WosDirectoryUserEntity m : members(e)) if (!wanted.contains(m.getId())) removeMember(e, m);
    List<String> missing = new ArrayList<>();
    for (String m : wanted) {
      WosDirectoryUserEntity u = ctx.em.find(WosDirectoryUserEntity.class, m);
      if (u == null || !ctx.realm.getId().equals(u.getRealmId()) || !orgId.equals(u.getOrgId()))
        missing.add(m);
      else addMember(e, u);
    }
    if (!missing.isEmpty()) notes.add("members not imported: " + String.join(", ", missing));
    log.debugf("Directory group %s imported in %s", id, ctx.realm.getName());
    return notes;
  }

  /**
   * Plan §7.3's id mapping for a group: WorkOS's SCIM record ({@code GET {workos_scim_url}/Groups})
   * names the {@link DirectoryUsers#UNMAPPED} row with its {@code externalId} as {@code IDP_ID}, or,
   * for a group sent without one, the row whose {@code IDP_ID} or name is its {@code displayName}
   * (WorkOS's {@code idp_id} is the name the group was made with, D-100). The row takes WorkOS's
   * {@code scim_group_…} id and the record without {@code id}, {@code meta} and {@code members} as
   * {@code RAW}; members stay as imported (D-121). Returns whether a row was mapped.
   */
  public boolean mapScim(String orgId, Map<String, Object> scim) {
    if (!(scim.get("id") instanceof String id) || !id.startsWith(SCIM_PREFIX + "_")) return false;
    if (byScimId(orgId, id) != null) return false;
    String ext = scim.get("externalId") instanceof String s && !s.isBlank() ? s : null;
    String name = scim.get("displayName") instanceof String s ? s : null;
    List<WosDirectoryGroupEntity> found;
    if (ext != null) found = unmapped(orgId, "e.idpId = :v", ext);
    else {
      found = unmapped(orgId, "e.idpId = :v", name);
      if (found.isEmpty()) found = unmapped(orgId, "e.name = :v", name);
      // an imported group with an externalId of its own is another group of the same name
      found = found.stream().filter(e -> !(stored(e).get("externalId") instanceof String)).toList();
    }
    if (found.size() != 1) {
      if (found.size() > 1)
        log.debugf(
            "SCIM group %s matches %d imported directory groups in %s; not mapped",
            id, found.size(), ctx.realm.getName());
      return false;
    }
    WosDirectoryGroupEntity e = found.get(0);
    Map<String, Object> raw = new LinkedHashMap<>(scim);
    raw.remove("id");
    raw.remove("meta");
    raw.remove("members");
    e.setScimId(id);
    e.setRaw(Json.write(raw));
    if (name != null) e.setName(name);
    e.setImported(DirectoryUsers.MAPPED);
    ctx.em.flush();
    log.debugf("Directory group %s mapped to %s in %s", e.getId(), id, ctx.realm.getName());
    return true;
  }

  /** How many of the organization's imported groups still have a placeholder SCIM id. */
  public long unmappedCount(String orgId) {
    return importedCount(orgId, DirectoryUsers.UNMAPPED);
  }

  /** How many of the organization's directory groups have {@code IMPORTED} = {@code value}. */
  public long importedCount(String orgId, String value) {
    return ctx.em
        .createQuery(
            "select count(e) from WosDirectoryGroupEntity e where e.realmId = :r and e.orgId = :o"
                + " and e.imported = :i",
            Long.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("o", orgId)
        .setParameter("i", value)
        .getSingleResult();
  }

  private List<WosDirectoryGroupEntity> unmapped(String orgId, String cond, String value) {
    if (value == null) return List.of();
    return query("e.imported = :i and " + cond, orgId)
        .setParameter("i", DirectoryUsers.UNMAPPED)
        .setParameter("v", value)
        .getResultList();
  }

  private static Map<String, Object> stored(WosDirectoryGroupEntity e) {
    return e.getRaw() == null ? Map.of() : Json.read(e.getRaw());
  }

  /**
   * The live sync found the directory group gone from WorkOS (plan §7.2): it and its members go, as
   * a SCIM {@code DELETE} of the group does. No event. Returns whether there was such a group.
   */
  public boolean importDelete(String orgId, String id) {
    WosDirectoryGroupEntity e = byId(orgId, id);
    if (e == null) return false;
    delete(e);
    return true;
  }

  /** Marks the group changed (its members), as WorkOS's {@code meta.lastModified} does. */
  public void touch(WosDirectoryGroupEntity e) {
    e.setUpdatedAt(Math.max(ctx.now(), e.getUpdatedAt() == null ? 0 : e.getUpdatedAt()));
    ctx.em.flush();
  }

  /**
   * {@code IDP_ID} is the {@code externalId}, or the {@code displayName} when the IdP sends none, as
   * WorkOS does for Okta's groups (Phase 0.8). Without an {@code externalId} it is kept from the
   * create: WorkOS's {@code idp_id} does not follow a rename (D-100).
   */
  private static void fill(WosDirectoryGroupEntity e, Map<String, Object> raw, long now) {
    String name = raw.get("displayName") instanceof String s ? s : null;
    e.setName(name);
    if (raw.get("externalId") instanceof String s) e.setIdpId(s);
    else if (e.getIdpId() == null) e.setIdpId(name);
    e.setRaw(Json.write(raw));
    e.setUpdatedAt(now);
  }

  /** Deletes the group and its members. */
  public void delete(WosDirectoryGroupEntity e) {
    ctx.em
        .createQuery(
            "delete from WosDirectoryGroupMemberEntity m where m.realmId = :r and m.groupId = :g")
        .setParameter("r", ctx.realm.getId())
        .setParameter("g", e.getId())
        .executeUpdate();
    ctx.em.remove(e);
    ctx.em.flush();
  }

  /**
   * The group's members, in the order they joined: directory users of any state but {@code
   * removed}, as WorkOS still lists a member the IdP deactivated (D-98).
   */
  public List<WosDirectoryUserEntity> members(WosDirectoryGroupEntity g) {
    return ctx.em
        .createQuery(
            "select u from WosDirectoryGroupMemberEntity m, WosDirectoryUserEntity u"
                + " where m.realmId = :r and m.groupId = :g and u.id = m.directoryUserId"
                + " and u.realmId = :r and u.orgId = :o and u.state <> :removed"
                + " order by m.createdAt, u.id",
            WosDirectoryUserEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("g", g.getId())
        .setParameter("o", g.getOrgId())
        .setParameter("removed", DirectoryUsers.REMOVED)
        .getResultList();
  }

  /** The groups the directory user is a member of, in the order it joined them. */
  public List<WosDirectoryGroupEntity> groupsOf(WosDirectoryUserEntity u) {
    return ctx.em
        .createQuery(
            "select g from WosDirectoryGroupMemberEntity m, WosDirectoryGroupEntity g"
                + " where m.realmId = :r and m.directoryUserId = :u and g.id = m.groupId"
                + " and g.realmId = :r and g.orgId = :o"
                + " order by m.createdAt, g.id",
            WosDirectoryGroupEntity.class)
        .setParameter("r", ctx.realm.getId())
        .setParameter("u", u.getId())
        .setParameter("o", u.getOrgId())
        .getResultList();
  }

  /** Adds the directory user to the group; returns false when it was a member already. */
  public boolean addMember(WosDirectoryGroupEntity g, WosDirectoryUserEntity u) {
    WosDirectoryGroupMemberEntity.Key key =
        new WosDirectoryGroupMemberEntity.Key(g.getId(), u.getId());
    if (ctx.em.find(WosDirectoryGroupMemberEntity.class, key) != null) return false;
    WosDirectoryGroupMemberEntity m = new WosDirectoryGroupMemberEntity();
    m.setGroupId(g.getId());
    m.setDirectoryUserId(u.getId());
    m.setRealmId(ctx.realm.getId());
    m.setCreatedAt(ctx.now());
    ctx.em.persist(m);
    ctx.em.flush();
    return true;
  }

  /** Removes the directory user from the group; returns false when it was not a member. */
  public boolean removeMember(WosDirectoryGroupEntity g, WosDirectoryUserEntity u) {
    WosDirectoryGroupMemberEntity m =
        ctx.em.find(
            WosDirectoryGroupMemberEntity.class,
            new WosDirectoryGroupMemberEntity.Key(g.getId(), u.getId()));
    if (m == null || !ctx.realm.getId().equals(m.getRealmId())) return false;
    ctx.em.remove(m);
    ctx.em.flush();
    return true;
  }

  /**
   * A directory user's new id (a reactivation, D-94): its group memberships go with it, so the
   * groups the IdP put it in still list it under the same SCIM id.
   */
  public void moveMember(String fromDirectoryUserId, String toDirectoryUserId) {
    // the directory user's id is half the key: new rows, not an update
    for (WosDirectoryGroupMemberEntity old :
        ctx.em
            .createQuery(
                "select m from WosDirectoryGroupMemberEntity m"
                    + " where m.realmId = :r and m.directoryUserId = :from",
                WosDirectoryGroupMemberEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("from", fromDirectoryUserId)
            .getResultList()) {
      WosDirectoryGroupMemberEntity m = new WosDirectoryGroupMemberEntity();
      m.setGroupId(old.getGroupId());
      m.setDirectoryUserId(toDirectoryUserId);
      m.setRealmId(old.getRealmId());
      m.setCreatedAt(old.getCreatedAt());
      ctx.em.remove(old);
      ctx.em.persist(m);
    }
    ctx.em.flush();
  }

  /** The IdP deleted the user's SCIM resource: it leaves every group (D-98). */
  public void removeEverywhere(String directoryUserId) {
    ctx.em
        .createQuery(
            "delete from WosDirectoryGroupMemberEntity m"
                + " where m.realmId = :r and m.directoryUserId = :u")
        .setParameter("r", ctx.realm.getId())
        .setParameter("u", directoryUserId)
        .executeUpdate();
  }
}
