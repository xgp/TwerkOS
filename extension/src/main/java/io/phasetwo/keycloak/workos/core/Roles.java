package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgRoleEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPermissionEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.model.OrganizationRoleModel;
import io.phasetwo.service.resource.OrganizationAdminAuth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;

/**
 * Roles and permissions (NS-06, NS-07).
 *
 * <ul>
 *   <li><b>Environment role</b>: a Keycloak realm role marked {@code workos.role=true}. Its display
 *       name, ID, timestamps and permission slugs are role attributes. It is mirrored as a
 *       same-named Phase Two organization role in every organization, and a membership holds it
 *       through Phase Two's own role mapping, so Phase Two's portal and token mappers see it too.
 *   <li><b>Organization role</b>: a Phase Two organization role that mirrors no environment role
 *       and is not one of Phase Two's eleven administrative roles. Its name, ID and permissions are
 *       in WOS_ORG_ROLE.
 *   <li><b>Permission</b>: a row of the environment's catalogue, WOS_PERMISSION.
 * </ul>
 */
public final class Roles {
  public static final String MARK = "workos.role";
  public static final String NAME = "workos.name";
  public static final String ID = "workos.id";
  public static final String PERMISSIONS = "workos.permissions";
  public static final String CREATED = "workos.created_at";
  public static final String UPDATED = "workos.updated_at";
  // keycloak-orgs 0.197: the built-in organization roles are a constant of a resource class, not
  // of the model. They are hidden from the WorkOS roles API (D-33).
  private static final Set<String> P2_ADMIN_ROLES = Set.of(OrganizationAdminAuth.DEFAULT_ORG_ROLES);
  private static final String SLUG = "[a-z0-9]+(?:[-_][a-z0-9]+)*";
  private static final String PERMISSION_SLUG = "[a-z0-9*]+(?:[-_:.][a-z0-9*]+)*";

  private final Ctx ctx;
  private final Events events;

  public Roles(Ctx ctx) {
    this.ctx = ctx;
    this.events = new Events(ctx);
  }

  // ------------------------------------------------------------------ environment roles

  public String defaultRole() {
    String v = ctx.realm.getAttribute(WorkOS.CONFIG_DEFAULT_ROLE);
    return v == null || v.isBlank() ? "member" : v;
  }

  public boolean multipleRoles() {
    return !"false".equalsIgnoreCase(ctx.realm.getAttribute(WorkOS.CONFIG_MULTIPLE_ROLES));
  }

  public static boolean isEnvRole(RoleModel r) {
    return r != null && !r.isClientRole() && "true".equals(r.getFirstAttribute(MARK));
  }

  public RoleModel envRole(String slug) {
    RoleModel r = slug == null ? null : ctx.realm.getRole(slug);
    return isEnvRole(r) ? r : null;
  }

  /** Environment roles by priority: oldest first, the default role last. */
  public List<RoleModel> envRoles() {
    String def = defaultRole();
    return ctx.session
        .roles()
        .getRealmRolesStream(ctx.realm)
        .filter(Roles::isEnvRole)
        .sorted(
            Comparator.comparing((RoleModel r) -> r.getName().equals(def))
                .thenComparing(r -> created(r))
                .thenComparing(RoleModel::getName))
        .collect(Collectors.toList());
  }

  private static String created(RoleModel r) {
    String c = r.getFirstAttribute(CREATED);
    return c == null ? "" : c;
  }

  /** Every environment has its default role, as every WorkOS environment has {@code member}. */
  public void ensureDefaultRole() {
    String def = defaultRole();
    if (envRole(def) == null && ctx.realm.getRole(def) == null)
      newEnvRole(def, "Member", "The default user role");
  }

  private RoleModel newEnvRole(String slug, String name, String description) {
    RoleModel r = ctx.realm.addRole(slug);
    String now = io.phasetwo.keycloak.workos.util.Json.now();
    r.setDescription(description);
    r.setSingleAttribute(MARK, "true");
    r.setSingleAttribute(NAME, name);
    r.setSingleAttribute(ID, Ids.id("role"));
    r.setSingleAttribute(CREATED, now);
    r.setSingleAttribute(UPDATED, now);
    r.setAttribute(PERMISSIONS, List.of());
    return r;
  }

  public Map<String, Object> createEnvRole(Map<String, Object> b) {
    String slug = Params.strict(b, "slug"), name = Params.strict(b, "name");
    List<String[]> errs = new ArrayList<>();
    if (slug == null || !slug.matches(SLUG))
      errs.add(
          new String[] {
            "slug",
            "Slug must contain only lowercase letters, numbers, hyphens and underscores, and cannot have leading, trailing, or consecutive separators."
          });
    if (name == null || name.isBlank()) errs.add(new String[] {"name", "name should not be empty"});
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    if (ctx.realm.getRole(slug) != null)
      throw new WorkOSException(
          409,
          Json.obj()
              .with("code", "role_slug_conflict")
              .with("message", "Role slug already in use"));
    RoleModel r = newEnvRole(slug, name, Params.str(b, "description"));
    mirrorEverywhere(slug, r.getDescription());
    events.emit("role.created", roleEvent(r));
    return envRoleJson(r);
  }

  public RoleModel requireEnvRole(String slug) {
    RoleModel r = envRole(slug);
    if (r == null) throw WorkOSException.notFound("Role", slug);
    return r;
  }

  public Map<String, Object> updateEnvRole(String slug, Map<String, Object> b) {
    RoleModel r = requireEnvRole(slug);
    if (b.containsKey("name") && b.get("name") != null)
      r.setSingleAttribute(NAME, Params.strict(b, "name"));
    if (b.containsKey("description")) r.setDescription(Params.str(b, "description"));
    touch(r);
    events.emit("role.updated", roleEvent(r));
    return envRoleJson(r);
  }

  public Map<String, Object> setEnvRolePermissions(
      String slug, List<String> permissions, boolean add) {
    RoleModel r = requireEnvRole(slug);
    for (String p : permissions) requirePermissionSlug(p);
    LinkedHashSet<String> next = new LinkedHashSet<>(add ? permissionsOf(r) : List.of());
    next.addAll(permissions);
    r.setAttribute(PERMISSIONS, new ArrayList<>(next));
    events.emit("role.updated", roleEvent(r));
    return envRoleJson(r);
  }

  private static void touch(RoleModel r) {
    r.setSingleAttribute(UPDATED, io.phasetwo.keycloak.workos.util.Json.now());
  }

  public static List<String> permissionsOf(RoleModel r) {
    return r.getAttributeStream(PERMISSIONS).filter(s -> !s.isBlank()).collect(Collectors.toList());
  }

  public Map<String, Object> envRoleJson(RoleModel r) {
    String id = r.getFirstAttribute(ID);
    if (id == null) {
      id = Ids.id("role");
      r.setSingleAttribute(ID, id);
    }
    String name = r.getFirstAttribute(NAME);
    return Json.obj()
        .with("object", "role")
        .with("id", id)
        .with("description", r.getDescription())
        .with("name", name == null ? r.getName() : name)
        .with("slug", r.getName())
        .with("type", "EnvironmentRole")
        .with("resource_type_slug", "organization")
        .with("permissions", permissionsOf(r))
        .with("created_at", r.getFirstAttribute(CREATED))
        .with(
            "updated_at",
            r.getFirstAttribute(UPDATED) != null
                ? r.getFirstAttribute(UPDATED)
                : r.getFirstAttribute(CREATED));
  }

  private Map<String, Object> roleEvent(RoleModel r) {
    Map<String, Object> j = envRoleJson(r);
    return Json.obj()
        .with("slug", j.get("slug"))
        .with("object", "role")
        .with("created_at", j.get("created_at"))
        .with("updated_at", j.get("updated_at"))
        .with("permissions", j.get("permissions"))
        .with("resource_type_slug", "organization");
  }

  // ------------------------------------------------------------------ mirroring into organizations

  private void mirrorEverywhere(String slug, String description) {
    new Directory(ctx)
        .orgs()
        .searchForOrganizationStream(ctx.realm, Map.of(), null, null, Optional.empty(), false)
        .forEach(o -> mirror(o, slug, description));
  }

  private static void mirror(OrganizationModel o, String slug, String description) {
    if (o.getRoleByName(slug) == null) {
      OrganizationRoleModel r = o.addRole(slug);
      if (description != null) r.setDescription(description);
    }
  }

  /** Gives an organization the Phase Two role of every environment role (new organizations, and ones made in Phase Two). */
  public void mirrorInto(OrganizationModel o) {
    ensureDefaultRole();
    for (RoleModel r : envRoles()) mirror(o, r.getName(), r.getDescription());
  }

  // ------------------------------------------------------------------ organization roles

  public boolean isOrgRole(OrganizationModel o, String slug) {
    return slug != null
        && !P2_ADMIN_ROLES.contains(slug)
        && envRole(slug) == null
        && o.getRoleByName(slug) != null;
  }

  private WosOrgRoleEntity orgRoleRow(OrganizationModel o, String slug) {
    WosOrgRoleEntity e =
        ctx.em
            .createQuery(
                "select r from WosOrgRoleEntity r where r.orgId = :o and r.slug = :s",
                WosOrgRoleEntity.class)
            .setParameter("o", o.getId())
            .setParameter("s", slug)
            .getResultStream()
            .findFirst()
            .orElse(null);
    if (e == null) {
      // a role made in Phase Two (portal, API): adopted with no permissions
      OrganizationRoleModel pr = o.getRoleByName(slug);
      e = new WosOrgRoleEntity();
      e.setId(Ids.id("role"));
      e.setRealmId(ctx.realm.getId());
      e.setOrgId(o.getId());
      e.setSlug(slug);
      e.setName(slug);
      e.setDescription(pr == null ? null : pr.getDescription());
      e.setPermissions("[]");
      e.setCreatedAt(ctx.now());
      e.setUpdatedAt(ctx.now());
      ctx.em.persist(e);
      ctx.em.flush();
    }
    return e;
  }

  @SuppressWarnings("unchecked")
  private static List<String> list(String json) {
    try {
      return json == null
          ? new ArrayList<>()
          : new ArrayList<>(Json.MAPPER.readValue(json, List.class));
    } catch (Exception e) {
      return new ArrayList<>();
    }
  }

  public Map<String, Object> orgRoleJson(OrganizationModel o, String slug) {
    WosOrgRoleEntity e = orgRoleRow(o, slug);
    return Json.obj()
        .with("object", "role")
        .with("id", e.getId())
        .with("description", e.getDescription())
        .with("name", e.getName())
        .with("slug", e.getSlug())
        .with("type", "OrganizationRole")
        .with("resource_type_slug", "organization")
        .with("permissions", list(e.getPermissions()))
        .with("created_at", Json.iso(e.getCreatedAt()))
        .with("updated_at", Json.iso(e.getUpdatedAt()));
  }

  private Map<String, Object> orgRoleEvent(OrganizationModel o, String slug) {
    Map<String, Object> j = orgRoleJson(o, slug);
    return Json.obj()
        .with("name", j.get("name"))
        .with("slug", slug)
        .with("object", "organization_role")
        .with("created_at", j.get("created_at"))
        .with("updated_at", j.get("updated_at"))
        .with("description", j.get("description"))
        .with("permissions", j.get("permissions"))
        .with("organization_id", new Directory(ctx).orgId(o))
        .with("resource_type_slug", "organization");
  }

  /** Environment roles first, then the organization's own, as WorkOS lists them. */
  public List<Map<String, Object>> rolesOf(OrganizationModel o) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (RoleModel r : envRoles()) out.add(envRoleJson(r));
    o.getRolesStream()
        .map(OrganizationRoleModel::getName)
        .filter(n -> isOrgRole(o, n))
        .sorted()
        .forEach(n -> out.add(orgRoleJson(o, n)));
    return out;
  }

  public Map<String, Object> createOrgRole(OrganizationModel o, Map<String, Object> b) {
    String slug = Params.strict(b, "slug"), name = Params.strict(b, "name");
    List<String[]> errs = new ArrayList<>();
    if (slug == null || !slug.startsWith("org-") || !slug.matches(SLUG))
      errs.add(
          new String[] {
            "slug",
            "Slug must be prefixed with 'org-', contain only lowercase letters, numbers, hyphens and underscores, and cannot have leading, trailing, or consecutive separators."
          });
    if (name == null || name.isBlank()) errs.add(new String[] {"name", "name should not be empty"});
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    if (o.getRoleByName(slug) != null || ctx.realm.getRole(slug) != null)
      throw new WorkOSException(
          409,
          Json.obj()
              .with("code", "organization_role_slug_conflict")
              .with("message", "Role slug already in use"));
    OrganizationRoleModel pr = o.addRole(slug);
    pr.setDescription(Params.str(b, "description"));
    WosOrgRoleEntity e = orgRoleRow(o, slug);
    e.setName(name);
    e.setDescription(Params.str(b, "description"));
    events.emit("organization_role.created", orgRoleEvent(o, slug), o.getId(), null);
    return orgRoleJson(o, slug);
  }

  /** A role readable through the organization: its own, or an environment role. */
  public Map<String, Object> getRoleThroughOrg(OrganizationModel o, String slug) {
    RoleModel env = envRole(slug);
    if (env != null) return envRoleJson(env);
    if (!isOrgRole(o, slug)) throw WorkOSException.notFound("Organization Role", slug);
    return orgRoleJson(o, slug);
  }

  private void requireOrgRole(OrganizationModel o, String slug) {
    if (!isOrgRole(o, slug)) throw WorkOSException.notFound("Organization Role", slug);
  }

  public Map<String, Object> updateOrgRole(
      OrganizationModel o, String slug, Map<String, Object> b) {
    requireOrgRole(o, slug);
    WosOrgRoleEntity e = orgRoleRow(o, slug);
    if (b.get("name") != null) e.setName(Params.strict(b, "name"));
    if (b.containsKey("description")) {
      e.setDescription(Params.str(b, "description"));
      o.getRoleByName(slug).setDescription(e.getDescription());
    }
    e.setUpdatedAt(ctx.now());
    events.emit("organization_role.updated", orgRoleEvent(o, slug), o.getId(), null);
    return orgRoleJson(o, slug);
  }

  /** @param mode "set", "add" or "remove" */
  public Map<String, Object> changeOrgRolePermissions(
      OrganizationModel o, String slug, List<String> permissions, String mode) {
    requireOrgRole(o, slug);
    WosOrgRoleEntity e = orgRoleRow(o, slug);
    LinkedHashSet<String> next =
        new LinkedHashSet<>("set".equals(mode) ? List.of() : list(e.getPermissions()));
    if ("remove".equals(mode)) next.removeAll(permissions);
    else {
      for (String p : permissions) requirePermissionSlug(p);
      next.addAll(permissions);
    }
    e.setPermissions(Json.write(new ArrayList<>(next)));
    events.emit("organization_role.updated", orgRoleEvent(o, slug), o.getId(), null);
    return orgRoleJson(o, slug);
  }

  public void deleteOrgRole(OrganizationModel o, String slug) {
    requireOrgRole(o, slug);
    OrganizationRoleModel pr = o.getRoleByName(slug);
    if (pr.getUserMappingsStream().findAny().isPresent())
      throw new WorkOSException(
          409,
          Json.obj()
              .with(
                  "message",
                  "Role '" + slug + "' cannot be deleted because it has user role assignments.")
              .with("code", "role_has_assignments"));
    Map<String, Object> ev = orgRoleEvent(o, slug);
    ctx.em.remove(orgRoleRow(o, slug));
    o.removeRole(slug);
    events.emit("organization_role.deleted", ev, o.getId(), null);
  }

  // ------------------------------------------------------------------ a member's roles

  /** The member's WorkOS roles, highest priority first. Phase Two's administrative roles are never included. */
  public List<String> rolesOf(OrganizationModel o, UserModel u) {
    Set<String> held =
        o.getRolesByUserStream(u).map(OrganizationRoleModel::getName).collect(Collectors.toSet());
    List<String> out = new ArrayList<>();
    for (RoleModel r : envRoles()) if (held.contains(r.getName())) out.add(r.getName());
    String def = defaultRole();
    if (out.remove(def)) { // org roles outrank the default role
      held.stream().filter(n -> isOrgRole(o, n)).sorted().forEach(out::add);
      out.add(def);
    } else held.stream().filter(n -> isOrgRole(o, n)).sorted().forEach(out::add);
    if (out.isEmpty())
      out.add(def); // a member with no role reads as the default role, as before (D-21)
    return out;
  }

  /** Replaces the member's WorkOS roles. Unknown roles, and roles of another organization, are invalid_role. */
  public void setRoles(OrganizationModel o, UserModel u, List<String> slugs, int invalidStatus) {
    if (slugs == null || slugs.isEmpty()) throw invalidRole(invalidStatus);
    for (String s : slugs)
      if (s == null || (envRole(s) == null && !isOrgRole(o, s))) throw invalidRole(invalidStatus);
    for (OrganizationRoleModel held : o.getRolesByUserStream(u).toList()) {
      String n = held.getName();
      if (!slugs.contains(n) && (envRole(n) != null || isOrgRole(o, n))) held.revokeRole(u);
    }
    for (String s : slugs) {
      RoleModel env = envRole(s);
      if (env != null) mirror(o, s, env.getDescription());
      OrganizationRoleModel r = o.getRoleByName(s);
      if (!r.hasRole(u)) r.grantRole(u);
    }
  }

  public void validateRole(OrganizationModel o, String slug, int invalidStatus) {
    if (slug == null || (envRole(slug) == null && (o == null || !isOrgRole(o, slug))))
      throw invalidRole(invalidStatus);
  }

  public static WorkOSException invalidRole(int status) {
    return new WorkOSException(
        status, Json.obj().with("code", "invalid_role").with("message", "The role is invalid."));
  }

  /** Union of the roles' permission slugs, in role order. */
  public List<String> permissions(OrganizationModel o, List<String> slugs) {
    LinkedHashSet<String> out = new LinkedHashSet<>();
    for (String s : slugs) {
      RoleModel env = envRole(s);
      if (env != null) out.addAll(permissionsOf(env));
      else if (isOrgRole(o, s)) out.addAll(list(orgRoleRow(o, s).getPermissions()));
    }
    return new ArrayList<>(out);
  }

  // ------------------------------------------------------------------ permissions catalogue

  public WosPermissionEntity permission(String slug) {
    return slug == null
        ? null
        : ctx.em
            .createQuery(
                "select p from WosPermissionEntity p where p.realmId = :r and p.slug = :s",
                WosPermissionEntity.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("s", slug)
            .getResultStream()
            .findFirst()
            .orElse(null);
  }

  private void requirePermissionSlug(String slug) {
    if (permission(slug) == null)
      throw new WorkOSException(
          422,
          Json.obj()
              .with("code", "invalid_permission_slug")
              .with("message", "Permission not found: '" + slug + "'."));
  }

  public WosPermissionEntity requirePermission(String slug) {
    WosPermissionEntity p = permission(slug);
    if (p == null) throw WorkOSException.notFound("Permission", slug);
    return p;
  }

  public static Map<String, Object> permissionJson(WosPermissionEntity p) {
    return Json.obj()
        .with("object", "permission")
        .with("id", p.getId())
        .with("slug", p.getSlug())
        .with("name", p.getName())
        .with("description", p.getDescription())
        .with("system", false)
        .with("resource_type_slug", "organization")
        .with("created_at", Json.iso(p.getCreatedAt()))
        .with("updated_at", Json.iso(p.getUpdatedAt()));
  }

  public Map<String, Object> createPermission(Map<String, Object> b) {
    String slug = Params.strict(b, "slug"), name = Params.strict(b, "name");
    List<String[]> errs = new ArrayList<>();
    if (slug == null || !slug.matches(PERMISSION_SLUG))
      errs.add(
          new String[] {
            "slug",
            "Slug must contain only lowercase letters, numbers, hyphens, underscores, colons, periods, and asterisks, and cannot have leading, trailing, or consecutive separators."
          });
    if (name == null || name.isBlank()) errs.add(new String[] {"name", "name should not be empty"});
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    if (permission(slug) != null)
      throw new WorkOSException(
          409,
          Json.obj()
              .with("code", "permission_slug_conflict")
              .with("message", "Permission slug already in use."));
    WosPermissionEntity p = new WosPermissionEntity();
    p.setId(Ids.id("permission"));
    p.setRealmId(ctx.realm.getId());
    p.setSlug(slug);
    p.setName(name);
    p.setDescription(Params.str(b, "description"));
    p.setCreatedAt(ctx.now());
    p.setUpdatedAt(ctx.now());
    ctx.em.persist(p);
    ctx.em.flush();
    events.emit("permission.created", permissionJson(p));
    return permissionJson(p);
  }

  public Map<String, Object> updatePermission(String slug, Map<String, Object> b) {
    WosPermissionEntity p = requirePermission(slug);
    if (b.get("name") != null) p.setName(Params.strict(b, "name"));
    if (b.containsKey("description")) p.setDescription(Params.str(b, "description"));
    p.setUpdatedAt(ctx.now());
    events.emit("permission.updated", permissionJson(p));
    return permissionJson(p);
  }

  /** Deletes a permission and takes it off every role that had it. */
  public void deletePermission(String slug) {
    WosPermissionEntity p = requirePermission(slug);
    for (RoleModel r : envRoles()) {
      List<String> ps = permissionsOf(r);
      if (ps.remove(slug)) r.setAttribute(PERMISSIONS, ps);
    }
    for (WosOrgRoleEntity e :
        ctx.em
            .createQuery(
                "select r from WosOrgRoleEntity r where r.realmId = :r", WosOrgRoleEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList()) {
      List<String> ps = list(e.getPermissions());
      if (ps.remove(slug)) e.setPermissions(Json.write(ps));
    }
    p.setUpdatedAt(ctx.now());
    events.emit("permission.deleted", permissionJson(p));
    ctx.em.remove(p);
  }

  /** One page of the environment's permissions, in the WorkOS list envelope. */
  public Object permissionsPage(String limit, String before, String after, String order) {
    return Keyset.page(
        new Keyset.Source<WosPermissionEntity>() {
          @Override
          public Keyset.Key cursor(String id) {
            WosPermissionEntity p = ctx.em.find(WosPermissionEntity.class, id);
            return p == null || !ctx.realm.getId().equals(p.getRealmId())
                ? null
                : new Keyset.Key(p.getCreatedAt(), p.getId());
          }

          @Override
          public List<Keyset.Row<WosPermissionEntity>> fetch(Keyset.Key bound, boolean asc, int n) {
            Map<String, Object> params = new HashMap<>();
            params.put("r", ctx.realm.getId());
            List<Keyset.Row<WosPermissionEntity>> out = new ArrayList<>();
            for (Object[] r :
                Keyset.query(
                    ctx.em,
                    "select p from WosPermissionEntity p",
                    "p.realmId = :r",
                    "p.createdAt",
                    "p.id",
                    params,
                    bound == null ? null : bound.t(),
                    bound == null ? null : bound.id(),
                    asc,
                    n)) {
              WosPermissionEntity p = (WosPermissionEntity) r[0];
              out.add(new Keyset.Row<>(p, new Keyset.Key(p.getCreatedAt(), p.getId())));
            }
            return out;
          }
        },
        Roles::permissionJson,
        limit,
        before,
        after,
        order);
  }
}
