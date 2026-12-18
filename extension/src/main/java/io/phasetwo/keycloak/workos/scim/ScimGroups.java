package io.phasetwo.keycloak.workos.scim;

import fi.metatavu.keycloak.scim.server.ScimErrors;
import fi.metatavu.keycloak.scim.server.ScimPagination;
import fi.metatavu.keycloak.scim.server.attributes.AttributeSelection;
import fi.metatavu.keycloak.scim.server.filter.ComparisonFilter;
import fi.metatavu.keycloak.scim.server.filter.LogicalFilter;
import fi.metatavu.keycloak.scim.server.filter.ScimFilter;
import fi.metatavu.keycloak.scim.server.model.Group;
import fi.metatavu.keycloak.scim.server.model.GroupMembersInner;
import fi.metatavu.keycloak.scim.server.model.PatchRequest;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimContext;
import fi.metatavu.keycloak.scim.server.users.ScimManagedUsers;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.DirectoryGroups;
import io.phasetwo.keycloak.workos.core.DirectoryRoles;
import io.phasetwo.keycloak.workos.core.DirectoryUsers;
import io.phasetwo.keycloak.workos.core.Dsync;
import io.phasetwo.keycloak.workos.core.migration.ScimIdMapping;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryGroupEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationProvider;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.keycloak.models.UserModel;

/**
 * SCIM groups served from TwerkOS's directory groups (Directory Sync plan §5.4, D-1), not from Phase
 * Two's organization roles. The IdP sees {@code scim_group_…} ids, and members by their directory
 * users' {@code scim_user_…} ids. {@code RAW} is the IdP's view of the group without its members: the
 * body of a create or PUT, or the stored view with a PATCH applied by {@link ScimPatch} (members are
 * patched in the same document, then written to the member table).
 *
 * <p>The rules are WorkOS's, from live probes ({@code captures/dsync/workos-groups.json}, D-98;
 * {@code workos-group-identity.json}, D-110): a new group may not take another's identity, its
 * {@code externalId} else its {@code displayName} (so names repeat only among groups with an {@code
 * externalId}), while a rename is never refused; another group's {@code externalId} answers 409
 * {@code uniqueness} on a PUT or PATCH too; a {@code displayName} and member values are non-empty
 * strings; a member id that names no user of this directory is dropped, on a
 * create and on a PATCH; removing a member who is not one succeeds; a member the IdP deactivated
 * stays listed; PATCH answers 204 unless {@code attributes} is given. The {@code displayName} filter
 * is exact (case-sensitive), as on WorkOS.
 */
final class ScimGroups {
  /**
   * Session attribute holding the JSON body of a group create or PUT that came in on WorkOS's URL
   * ({@link WorkOSScimResource}). keycloak-scim-server 1.10.0.2: its {@link Group} has no {@code
   * externalId} and drops unknown keys, so on Phase Two's URL only {@code displayName} and {@code
   * members} reach TwerkOS (D-98).
   */
  static final String BODY_ATTRIBUTE = "workos.scim-group";

  private static final String LIST_RESPONSE = "urn:ietf:params:scim:api:messages:2.0:ListResponse";
  private static final String MEMBERS = "members";

  private final OrganizationScimContext ctx;
  private final String orgId;
  private final DirectoryGroups groups;
  private final DirectoryUsers users;
  private final DirectoryRoles roles;
  private final Ctx c;
  private final Dsync dsync;

  ScimGroups(OrganizationScimContext ctx) {
    this.ctx = ctx;
    this.orgId = ctx.getOrganizationId();
    this.c = new Ctx(ctx.getSession(), ctx.getRealm());
    this.dsync = new Dsync(c);
    this.groups = new DirectoryGroups(c);
    this.users = new DirectoryUsers(c);
    this.roles = new DirectoryRoles(c);
  }

  Response create(Group request) {
    Map<String, Object> body = body(request);
    Map<String, Object> raw = raw(body);
    Response refused = refuse(raw, body, null);
    if (refused != null) return refused;
    WosDirectoryGroupEntity g = groups.create(orgId, raw);
    if (g == null) return ScimErrors.notFound("Directory not found");
    List<WosDirectoryUserEntity> added = new ArrayList<>();
    for (WosDirectoryUserEntity u : resolve(body.get(MEMBERS))) {
      if (groups.addMember(g, u)) added.add(u);
    }
    activate();
    dsync.groupCreated(orgId, g);
    report(g, new Changes(added, List.of()));
    Map<String, Object> json = json(g, AttributeSelection.DEFAULT);
    return Response.created(location(g)).entity(json).build();
  }

  Response list(ScimFilter filter, int first, int max, AttributeSelection selection) {
    Map<String, String> eq = new LinkedHashMap<>();
    // keycloak-scim-server's rule: a filter this server cannot apply lists every group
    if (!equalities(filter, eq)) eq.clear();
    String name = eq.get("displayname");
    String externalId = eq.get("externalid");
    String scimId = eq.get("id");
    List<WosDirectoryGroupEntity> found;
    long total;
    if (eq.containsKey(CONTRADICTION)) {
      found = List.of();
      total = 0;
    } else if (externalId != null) {
      // IDP_ID narrows; only groups the IdP sent this externalId match (an Okta group's IDP_ID is
      // its name). Few groups share one, so they are paged here
      List<WosDirectoryGroupEntity> all = new ArrayList<>();
      for (WosDirectoryGroupEntity g :
          groups.list(orgId, name, externalId, scimId, 0, Integer.MAX_VALUE)) {
        if (externalId.equals(stored(g).get("externalId"))) all.add(g);
      }
      total = all.size();
      found = all.subList(Math.min(first, all.size()), Math.min(first + max, all.size()));
    } else {
      total = groups.count(orgId, name, null, scimId);
      found = groups.list(orgId, name, null, scimId, first, max);
    }
    List<Map<String, Object>> page = new ArrayList<>();
    for (WosDirectoryGroupEntity g : found) page.add(json(g, selection));
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("schemas", List.of(LIST_RESPONSE));
    out.put("totalResults", total);
    out.put("startIndex", ScimPagination.startIndex(first));
    out.put("itemsPerPage", page.size());
    out.put("Resources", page);
    return Response.ok(out).build();
  }

  /** Key of {@link #equalities}' map for two different values of one attribute: nothing matches. */
  private static final String CONTRADICTION = "";

  /**
   * The {@code eq} tests of a filter, joined by {@code and}, by lower-cased attribute name; false
   * when it has anything else.
   */
  private static boolean equalities(ScimFilter filter, Map<String, String> out) {
    if (filter instanceof ComparisonFilter(String attr, ScimFilter.Operator op, String value)
        && op == ScimFilter.Operator.EQ) {
      String a = attr.toLowerCase(Locale.ROOT);
      if (a.startsWith(ScimPatch.CORE_GROUP.toLowerCase(Locale.ROOT) + ":")) {
        a = a.substring(ScimPatch.CORE_GROUP.length() + 1);
      }
      if (!Set.of("displayname", "externalid", "id").contains(a)) return false;
      String previous = out.put(a, value);
      if (previous != null && !previous.equals(value)) out.put(CONTRADICTION, value);
      return true;
    }
    if (filter instanceof LogicalFilter(ScimFilter.Operator op, ScimFilter l, ScimFilter r)
        && op == ScimFilter.Operator.AND) {
      return equalities(l, out) && equalities(r, out);
    }
    return false;
  }

  Response find(String id, AttributeSelection selection) {
    WosDirectoryGroupEntity g = group(id);
    if (g == null) return notFound();
    return Response.ok(json(g, selection)).build();
  }

  /**
   * PUT replaces the group's attributes; its members only when the body names them (Okta's group
   * push sends the whole list), as keycloak-scim-server does. On Phase Two's URL, where the {@code
   * externalId} cannot be read, the stored one is kept.
   */
  Response update(String id, Group request) {
    WosDirectoryGroupEntity g = group(id);
    if (g == null) return notFound();
    Map<String, Object> body = body(request);
    Map<String, Object> raw = raw(body);
    if (!(ctx.getSession().getAttribute(BODY_ATTRIBUTE) instanceof Map)) {
      Object stored = stored(g).get("externalId");
      if (stored != null) raw.put("externalId", stored);
    }
    Response refused = refuse(raw, body, g.getId());
    if (refused != null) return refused;
    Dsync.GroupBefore before = dsync.before(g);
    // an unchanged PUT keeps updated_at, as on WorkOS (D-100)
    if (!raw.equals(stored(g))) groups.write(g, raw);
    Changes changes =
        body.get(MEMBERS) == null ? Changes.NONE : setMembers(g, resolve(body.get(MEMBERS)));
    mapped(g, changes);
    activate();
    dsync.reportGroup(orgId, before, g);
    report(g, changes);
    return Response.ok(json(g, AttributeSelection.DEFAULT)).build();
  }

  /**
   * The PatchOp applied to the stored group with its members as {@code [{value: scim_user_…}]}:
   * Entra ID's one member per {@code add}, {@code members[value eq "…"]} removals, Okta's pathless
   * {@code {id, displayName}} rename, all through {@link ScimPatch}. All or nothing: the result is
   * checked before anything is written.
   */
  Response patch(String id, PatchRequest request, AttributeSelection selection) {
    WosDirectoryGroupEntity g = group(id);
    if (g == null) return notFound();
    Map<String, Object> stored = stored(g);
    Map<String, Object> doc = new LinkedHashMap<>(stored);
    List<Object> current = new ArrayList<>();
    for (WosDirectoryUserEntity u : groups.members(g)) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("value", u.getScimId());
      current.add(m);
    }
    doc.put(MEMBERS, current);
    Map<String, Object> patched;
    try {
      patched = ScimPatch.apply(doc, Json.MAPPER.convertValue(request, ScimUsers.MAP));
    } catch (ScimPatch.Invalid e) {
      return ScimErrors.error(Response.Status.BAD_REQUEST, e.scimType(), e.getMessage());
    }
    Object members = patched.remove(MEMBERS);
    Map<String, Object> raw = ScimUsers.withoutNulls(patched);
    Response refused = refuse(raw, null, g.getId());
    if (refused != null) return refused;
    Dsync.GroupBefore before = dsync.before(g);
    if (!raw.equals(stored)) groups.write(g, raw);
    Changes changes = setMembers(g, resolve(members));
    mapped(g, changes);
    activate();
    dsync.reportGroup(orgId, before, g);
    report(g, changes);
    if (!selection.isExplicit()) return Response.noContent().build();
    return Response.ok(json(g, selection)).build();
  }

  Response delete(String id) {
    WosDirectoryGroupEntity g = group(id);
    if (g == null) return notFound();
    List<WosDirectoryUserEntity> members = g.getRoleSlug() == null ? List.of() : groups.members(g);
    activate();
    // no dsync.group.user_removed for its members, as on WorkOS (D-100)
    dsync.groupDeleted(orgId, g);
    groups.delete(g);
    // its members lose the role it mapped to (plan §5.4)
    roles.recomputeAndReport(org(), members);
    return Response.noContent().build();
  }

  // ---- members

  /** The directory users a write added to a group and removed from it. */
  record Changes(List<WosDirectoryUserEntity> added, List<WosDirectoryUserEntity> removed) {
    static final Changes NONE = new Changes(List.of(), List.of());

    List<WosDirectoryUserEntity> all() {
      List<WosDirectoryUserEntity> out = new ArrayList<>(added);
      out.addAll(removed);
      return out;
    }
  }

  /** The group's members become exactly these directory users. */
  private Changes setMembers(WosDirectoryGroupEntity g, List<WosDirectoryUserEntity> wanted) {
    Set<String> keep = new LinkedHashSet<>();
    for (WosDirectoryUserEntity u : wanted) keep.add(u.getId());
    List<WosDirectoryUserEntity> removed = new ArrayList<>();
    for (WosDirectoryUserEntity u : groups.members(g)) {
      if (!keep.contains(u.getId()) && groups.removeMember(g, u)) removed.add(u);
    }
    List<WosDirectoryUserEntity> added = new ArrayList<>();
    for (WosDirectoryUserEntity u : wanted) if (groups.addMember(g, u)) added.add(u);
    return new Changes(added, removed);
  }

  /**
   * After a write: {@code dsync.group.user_removed}, then {@code user_added}, for each member that
   * really changed (a repeated add or a removal of a non-member sends nothing, as on WorkOS),
   * after the members' roles were recomputed, so that each user shows its new roles (D-100).
   */
  private void report(WosDirectoryGroupEntity g, Changes changes) {
    for (WosDirectoryUserEntity u : changes.removed()) {
      dsync.member(Dsync.GROUP_USER_REMOVED, orgId, g, u);
    }
    for (WosDirectoryUserEntity u : changes.added()) {
      dsync.member(Dsync.GROUP_USER_ADDED, orgId, g, u);
    }
  }

  /**
   * The directory is linked before a group's events, so that {@code dsync.activated} comes first
   * when a group is the IdP's first write, as for a user ({@code ScimUsers}).
   */
  private void activate() {
    String agent = ctx.getSession().getContext().getRequestHeaders().getHeaderString("User-Agent");
    new Directories(c).seen(orgId, agent, true);
  }

  /** The members a write added or removed get the roles their groups now map to (plan §5.4). */
  private void mapped(WosDirectoryGroupEntity g, Changes changes) {
    if (g.getRoleSlug() != null) roles.recomputeAndReport(org(), changes.all());
  }

  /**
   * The directory users a {@code members} value names, each once. A value that names no user of
   * this directory, or one the IdP deleted, is dropped, as WorkOS drops it (D-98).
   */
  private List<WosDirectoryUserEntity> resolve(Object members) {
    Map<String, WosDirectoryUserEntity> out = new LinkedHashMap<>();
    if (!(members instanceof List<?> list)) return new ArrayList<>();
    for (Object item : list) {
      if (!(item instanceof Map<?, ?> m) || !(m.get("value") instanceof String v)) continue;
      WosDirectoryUserEntity u = member(v.strip());
      if (u != null) out.putIfAbsent(u.getId(), u);
    }
    return new ArrayList<>(out.values());
  }

  /**
   * A member reference: a {@code scim_user_…} id of this directory, or the Keycloak ID of a member
   * SCIM manages, which a client provisioned through Phase Two's URL before TwerkOS holds (D-91).
   */
  private WosDirectoryUserEntity member(String value) {
    if (value.isEmpty()) return null;
    WosDirectoryUserEntity e =
        value.startsWith(DirectoryUsers.SCIM_PREFIX + "_")
            ? users.byScimId(orgId, value)
            : users.byUser(orgId, value);
    if (e != null) return ScimIds.removed(e) ? null : e;
    if (value.startsWith(DirectoryUsers.SCIM_PREFIX + "_")) {
      // a migrated directory's id WorkOS gave the IdP, not mapped yet (plan §7.3, D-121)
      if (!new ScimIdMapping(c).resolve(orgId, value, true)) return null;
      e = users.byScimId(orgId, value);
      return e == null || ScimIds.removed(e) ? null : e;
    }
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), value);
    if (user == null || !org().hasMembership(user) || !managed().test(user)) return null;
    return users.ensure(orgId, value, null, null);
  }

  /**
   * The organization's group with this {@code scim_group_…} id; a migrated directory's id WorkOS
   * gave the IdP is first read from WorkOS when no group has it yet (plan §7.3, D-121).
   */
  private WosDirectoryGroupEntity group(String id) {
    WosDirectoryGroupEntity g = groups.byScimId(orgId, id);
    if (g == null && new ScimIdMapping(c).resolve(orgId, id, false)) g = groups.byScimId(orgId, id);
    return g;
  }

  private OrganizationModel org() {
    return ctx.getSession()
        .getProvider(OrganizationProvider.class)
        .getOrganizationById(ctx.getRealm(), orgId);
  }

  private Predicate<UserModel> managed() {
    return ScimManagedUsers.predicate(ctx);
  }

  // ---- bodies

  /**
   * The request as JSON: the body WorkOS's URL kept, else what Metatavu's {@link Group} holds
   * ({@code displayName}, {@code members}, {@code schemas}).
   */
  @SuppressWarnings("unchecked")
  private Map<String, Object> body(Group request) {
    if (ctx.getSession().getAttribute(BODY_ATTRIBUTE) instanceof Map<?, ?> m) {
      return new LinkedHashMap<>((Map<String, Object>) m);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    if (request == null) return out;
    if (request.getSchemas() != null && !request.getSchemas().isEmpty()) {
      out.put("schemas", request.getSchemas());
    }
    out.put("displayName", request.getDisplayName());
    if (request.getMembers() != null) {
      List<Object> members = new ArrayList<>();
      for (GroupMembersInner m : request.getMembers()) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("value", m.getValue());
        members.add(item);
      }
      out.put(MEMBERS, members);
    }
    return out;
  }

  /** The group to keep from a body: read-only keys and members dropped (WorkOS's raw_attributes). */
  private static Map<String, Object> raw(Map<String, Object> body) {
    Map<String, Object> raw = ScimUsers.withoutNulls(ScimPatch.replacement(body));
    raw.keySet().removeIf(k -> k.equalsIgnoreCase(MEMBERS));
    return raw;
  }

  private static Map<String, Object> stored(WosDirectoryGroupEntity g) {
    return g.getRaw() == null ? new LinkedHashMap<>() : Json.read(g.getRaw());
  }

  /**
   * WorkOS's checks before a group is written ({@code workos-scim-requirements.json}, {@code
   * workos-group-identity.json}, D-110), with its answers; null when it may be written. A {@code
   * displayName} is required and may not be empty (a blank one is accepted); {@code externalId} is a
   * string. A new group may not take a group's identity: its {@code externalId}, else its {@code
   * displayName}, so two groups without {@code externalId} may not share a name, while a group with
   * one may take any name. A PUT or PATCH is checked only on {@code externalId} (renames are not
   * checked, as on WorkOS).
   *
   * @param body a create's or PUT's body, whose {@code members} are checked ({@link
   *     #membersRefused}); null for a PATCH
   * @param exceptId the group written; null on a create
   */
  private Response refuse(Map<String, Object> raw, Map<String, Object> body, String exceptId) {
    Object name = raw.get("displayName");
    if (name == null) return ScimErrors.invalidValue("'displayName' is required");
    if (!(name instanceof String s))
      return syntax(ScimUsers.expected("displayName", "string", name));
    if (s.isEmpty()) return ScimErrors.invalidValue(tooShort("displayName"));
    Object ext = raw.get("externalId");
    if (ext != null && !(ext instanceof String)) {
      return syntax(ScimUsers.expected("externalId", "string", ext));
    }
    Response members = body == null ? null : membersRefused(body);
    if (members != null) return members;
    if (exceptId == null) {
      String identity = ext != null ? (String) ext : s;
      if (groups.withIdentity(orgId, identity) != null) {
        return conflict("Another group already exists with this ID '" + identity + "'");
      }
    } else if (groups.otherWithExternalId(orgId, (String) ext, exceptId) != null) {
      return conflict("Another group already exists with this external ID '" + ext + "'");
    }
    return null;
  }

  /**
   * WorkOS's checks of a create's or PUT's {@code members}: an array of objects, each with a {@code
   * value} that is a non-empty string ({@code workos-group-identity.json}, D-110). Null when they
   * hold or the body has no members.
   */
  private static Response membersRefused(Map<String, Object> body) {
    Object members = body.get(MEMBERS);
    if (members == null) return null;
    if (!(members instanceof List<?> list)) {
      return syntax(ScimUsers.expected(MEMBERS, "array", members));
    }
    for (int i = 0; i < list.size(); i++) {
      String path = MEMBERS + "." + i;
      if (!(list.get(i) instanceof Map<?, ?> m)) {
        return syntax(ScimUsers.expected(path, "object", list.get(i)));
      }
      Object value = m.get("value");
      if (value == null) return ScimErrors.invalidValue("'" + path + ".value' is required");
      if (!(value instanceof String v)) {
        return syntax(ScimUsers.expected(path + ".value", "string", value));
      }
      if (v.isEmpty()) return ScimErrors.invalidValue(tooShort(path + ".value"));
    }
    return null;
  }

  private static String tooShort(String path) {
    return "'" + path + "' is string must contain at least 1 character(s)";
  }

  private static Response syntax(String detail) {
    return ScimErrors.error(Response.Status.BAD_REQUEST, "invalidSyntax", detail);
  }

  private static Response conflict(String detail) {
    return ScimErrors.error(Response.Status.CONFLICT, "uniqueness", detail);
  }

  // ---- responses

  /**
   * The group as SCIM shows it, in WorkOS's order: {@code schemas}, {@code externalId}, {@code
   * displayName}, {@code members}, {@code id}, {@code meta}. {@code id}, {@code schemas} and {@code
   * meta} are always returned (RFC 7644 §3.9); members are read only when they will be shown.
   */
  private Map<String, Object> json(WosDirectoryGroupEntity g, AttributeSelection selection) {
    Map<String, Object> raw = stored(g);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("schemas", List.of(ScimPatch.CORE_GROUP));
    if (raw.get("externalId") != null && selection.includes("externalId")) {
      out.put("externalId", raw.get("externalId"));
    }
    if (selection.includes("displayName")) out.put("displayName", g.getName());
    if (selection.includes(MEMBERS)) {
      List<Map<String, Object>> members = new ArrayList<>();
      for (WosDirectoryUserEntity u : groups.members(g)) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("value", u.getScimId());
        m.put("display", display(u));
        members.add(m);
      }
      out.put(MEMBERS, members);
    }
    out.put("id", g.getScimId());
    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put("resourceType", "Group");
    meta.put("created", Json.iso(g.getCreatedAt()));
    meta.put("lastModified", Json.iso(g.getUpdatedAt()));
    meta.put("location", location(g).toString());
    out.put("meta", meta);
    return out;
  }

  /** A member's {@code display}: the IdP's {@code userName}, as WorkOS shows it, else the username. */
  private String display(WosDirectoryUserEntity u) {
    Map<String, Object> raw = u.getRaw() == null ? Map.of() : Json.read(u.getRaw());
    if (raw.get("userName") instanceof String s) return s;
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), u.getUserId());
    return user == null ? null : user.getUsername();
  }

  private URI location(WosDirectoryGroupEntity g) {
    return ctx.getServerBaseUri().resolve("Groups/" + g.getScimId());
  }

  /** Metatavu's answer for a group it cannot find. */
  private static Response notFound() {
    return ScimErrors.notFound("Group not found");
  }
}
