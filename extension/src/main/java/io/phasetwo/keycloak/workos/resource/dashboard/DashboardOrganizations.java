package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Connections;
import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Invitations;
import io.phasetwo.keycloak.workos.core.Keyset;
import io.phasetwo.keycloak.workos.core.Members;
import io.phasetwo.keycloak.workos.core.OrgPolicies;
import io.phasetwo.keycloak.workos.core.Orgs;
import io.phasetwo.keycloak.workos.core.Portal;
import io.phasetwo.keycloak.workos.core.Roles;
import io.phasetwo.keycloak.workos.core.UserViews;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.keycloak.workos.util.DomainNames;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.UserModel;

/**
 * Organizations in the admin UI (dashboard spec §4, implementation spec §5.1, §5.3–§5.5, §5.8):
 * {@code /dashboard/organizations}. Reads need the Users area's view permission, writes its manage
 * permission (§2.2), checked first in every route.
 */
@Produces(MediaType.APPLICATION_JSON)
public class DashboardOrganizations {
  public static final String DELETE_ORGANIZATION = "DELETE ORGANIZATION";
  public static final String DELETE_DOMAIN = "DELETE DOMAIN";
  private static final int METADATA_MAX = 10;

  private final DashboardCall call;
  private final DashboardPermissions perms;

  public DashboardOrganizations(DashboardCall call) {
    this.call = call;
    this.perms = call.permissions;
  }

  private Directory dir() {
    return new Directory(call.ctx);
  }

  private OrganizationModel org(String id) {
    return dir().requireOrg(id);
  }

  // ------------------------------------------------------------------ organizations

  /** An organization as the list and the detail page show it: the WorkOS object, member count and connections. */
  private Map<String, Object> summary(OrganizationModel o) {
    Directory dir = dir();
    Map<String, Object> j = new LinkedHashMap<>(dir.orgJson(o));
    j.remove("allow_profiles_outside_organization");
    j.put("user_count", new Orgs(call.ctx).memberCount(o));
    j.put("connections", new Connections(call.ctx).ofOrganization(o));
    return j;
  }

  private Map<String, Object> detail(OrganizationModel o) {
    Map<String, Object> j = summary(o);
    j.putAll(new OrgPolicies(call.ctx).json(o));
    j.put("setup_link", new Portal(call.ctx).setupLink(o));
    j.put("environment_methods", new OrgPolicies(call.ctx).environmentMethods());
    return j;
  }

  @GET
  public Response list(
      @QueryParam("search") String search,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    perms.requireViewUsers();
    return call.read(
        () ->
            call.page(
                new Orgs(call.ctx).source(null, search),
                this::summary,
                limit,
                before,
                after,
                order));
  }

  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  public Response create(String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          List<DashboardError.FieldError> errs = new ArrayList<>();
          String name = b.get("name") instanceof String s ? s.trim() : "";
          if (name.isEmpty())
            errs.add(new DashboardError.FieldError("name", "required", "Enter a name"));
          String domain = b.get("domain") instanceof String s && !s.isBlank() ? s : null;
          if (domain != null) {
            String problem = DomainNames.problem(domain);
            if (problem != null)
              errs.add(
                  new DashboardError.FieldError("domain", problem, DomainNames.message(problem)));
          }
          if (!errs.isEmpty()) throw DashboardError.invalid(errs);
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("name", name);
          if (b.get("external_id") instanceof String ext && !ext.isBlank())
            in.put("external_id", ext.trim());
          if (domain != null)
            in.put(
                "domain_data",
                List.of(Map.of("domain", DomainNames.normalize(domain), "state", "verified")));
          Map<String, Object> created = new Orgs(call.ctx).create(in);
          return detail(org((String) created.get("id")));
        });
  }

  @GET
  @Path("{id}")
  public Response get(@PathParam("id") String id) {
    perms.requireViewUsers();
    return call.read(() -> detail(org(id)));
  }

  /**
   * The organization's directory (Directory Sync plan §8.2), filled with TwerkOS's keys when a
   * configuration made elsewhere has none yet; 404 without one. The SSO connections area (D-5).
   */
  @GET
  @Path("{id}/directory")
  public Response directory(@PathParam("id") String id) {
    perms.requireViewIdentityProviders();
    return call.read(
        () -> {
          Map<String, Object> d = new Directories(call.ctx).view(org(id));
          if (d == null) throw WorkOSException.notFound("Directory", id);
          return d;
        });
  }

  /**
   * Sets up a directory in TwerkOS (Directory Sync plan §5.5, §8.2): name (the organization's when
   * blank) and type (D-6); state {@code unlinked} until a token is generated. 409 when the
   * organization already has one. The SSO connections area (D-5).
   */
  @POST
  @Path("{id}/directory")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response createDirectory(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> b = call.body(raw);
          Object name = b.get("name");
          Object type = b.get("type");
          List<DashboardError.FieldError> errs = new ArrayList<>();
          if (name != null && !(name instanceof String))
            errs.add(new DashboardError.FieldError("name", "invalid", "Enter a name"));
          if (type != null && !Directories.TYPES.contains(type))
            errs.add(
                new DashboardError.FieldError(
                    "type", "invalid", "Choose one of " + String.join(", ", Directories.TYPES)));
          if (!errs.isEmpty()) throw DashboardError.invalid(errs);
          Directories dirs = new Directories(call.ctx);
          if (dirs.create(o, (String) name, (String) type) == null)
            throw DashboardError.conflict(
                "directory_exists", "This organization already has a directory");
          return dirs.view(o);
        });
  }

  /** Edit details: name and external ID. */
  @PUT
  @Path("{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response update(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> b = call.body(raw);
          String name = b.get("name") instanceof String s ? s.trim() : "";
          if (name.isEmpty())
            throw DashboardError.invalid(
                List.of(new DashboardError.FieldError("name", "required", "Enter a name")));
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("name", name);
          Object ext = b.get("external_id");
          in.put("external_id", ext instanceof String s && !s.isBlank() ? s.trim() : null);
          new Orgs(call.ctx).update(o, in);
          return detail(o);
        });
  }

  /** Replaces the organization's metadata: at most 10 ASCII pairs, keys ≤ 40, values ≤ 500 characters. */
  @PUT
  @Path("{id}/metadata")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response metadata(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> next = metadataIn(call.body(raw));
          @SuppressWarnings("unchecked")
          Map<String, Object> current = (Map<String, Object>) dir().orgJson(o).get("metadata");
          Map<String, Object> patch = new LinkedHashMap<>();
          for (String k : current.keySet()) if (!next.containsKey(k)) patch.put(k, null);
          patch.putAll(next);
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("metadata", patch);
          new Orgs(call.ctx).update(o, in);
          return detail(o);
        });
  }

  /** Validates a metadata replacement: at most 10 pairs, ASCII keys up to 40 and values up to 500 characters. */
  static Map<String, Object> metadataIn(Map<String, Object> b) {
    if (!(b.get("metadata") instanceof Map<?, ?> md))
      throw DashboardError.invalid(
          List.of(
              new DashboardError.FieldError(
                  "metadata", "invalid", "Metadata must be an object of strings")));
    List<DashboardError.FieldError> errs = new ArrayList<>();
    if (md.size() > METADATA_MAX)
      errs.add(
          new DashboardError.FieldError(
              "metadata", "too_many", "At most " + METADATA_MAX + " pairs"));
    Map<String, Object> next = new LinkedHashMap<>();
    for (Map.Entry<?, ?> e : md.entrySet()) {
      String k = String.valueOf(e.getKey());
      String v = e.getValue() == null ? "" : String.valueOf(e.getValue());
      if (k.isBlank() || k.length() > 40 || !ascii(k))
        errs.add(
            new DashboardError.FieldError(
                "metadata." + k, "invalid_key", "Keys are 1 to 40 ASCII characters"));
      else if (v.length() > 500 || !ascii(v))
        errs.add(
            new DashboardError.FieldError(
                "metadata." + k, "invalid_value", "Values are up to 500 ASCII characters"));
      else next.put(k, v);
    }
    if (!errs.isEmpty()) throw DashboardError.invalid(errs);
    return next;
  }

  private static boolean ascii(String s) {
    return StandardCharsets.US_ASCII.newEncoder().canEncode(s);
  }

  @DELETE
  @Path("{id}")
  @Consumes(MediaType.WILDCARD)
  public Response delete(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          OrganizationModel o = org(id);
          DashboardCall.requireConfirm(call.body(raw), DELETE_ORGANIZATION);
          new Orgs(call.ctx).delete(o);
          return null;
        });
  }

  // ------------------------------------------------------------------ domains

  /** Adds domains, verified at once (WorkOS's dashboard does the same). */
  @POST
  @Path("{id}/domains")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response addDomains(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> b = call.body(raw);
          List<String> domains = new ArrayList<>();
          List<DashboardError.FieldError> errs = new ArrayList<>();
          if (!(b.get("domains") instanceof List<?> l) || l.isEmpty())
            errs.add(new DashboardError.FieldError("domains.0", "required", "Enter a domain"));
          else
            for (int i = 0; i < l.size(); i++) {
              String d = String.valueOf(l.get(i));
              String problem = DomainNames.problem(d);
              if (problem != null)
                errs.add(
                    new DashboardError.FieldError(
                        "domains." + i, problem, DomainNames.message(problem)));
              else if (!domains.contains(DomainNames.normalize(d)))
                domains.add(DomainNames.normalize(d));
            }
          if (!errs.isEmpty()) throw DashboardError.invalid(errs);
          new Orgs(call.ctx).addVerifiedDomains(o, domains);
          return detail(o);
        });
  }

  @DELETE
  @Path("{id}/domains/{domainId}")
  @Consumes(MediaType.WILDCARD)
  public Response deleteDomain(
      @PathParam("id") String id, @PathParam("domainId") String domainId, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.DELETE,
        200,
        () -> {
          OrganizationModel o = org(id);
          Orgs orgs = new Orgs(call.ctx);
          orgs.domainName(o, domainId);
          DashboardCall.requireConfirm(call.body(raw), DELETE_DOMAIN);
          orgs.deleteDomain(domainId);
          return detail(o);
        });
  }

  // ------------------------------------------------------------------ policies

  @PUT
  @Path("{id}/domain-policy")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response domainPolicy(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> b = call.body(raw);
          new OrgPolicies(call.ctx)
              .setDomainPolicy(
                  o,
                  strings(b.get("included_domains")),
                  Boolean.TRUE.equals(b.get("mfa_required")),
                  Boolean.TRUE.equals(b.get("auto_membership")),
                  strings(b.get("allowed_methods")));
          return detail(o);
        });
  }

  @PUT
  @Path("{id}/organization-policy")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response organizationPolicy(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> b = call.body(raw);
          new OrgPolicies(call.ctx)
              .setOrgPolicy(
                  o,
                  new OrgPolicies.OrgPolicy(
                      Boolean.TRUE.equals(b.get("domain_sso_required")),
                      Boolean.TRUE.equals(b.get("guest_sso_required")),
                      Boolean.TRUE.equals(b.get("mfa_required"))));
          return detail(o);
        });
  }

  @PUT
  @Path("{id}/jit")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response jit(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          OrganizationModel o = org(id);
          Object on = call.body(raw).get("sso_jit");
          if (!(on instanceof Boolean flag))
            throw DashboardError.invalid(
                List.of(new DashboardError.FieldError("sso_jit", "required", "true or false")));
          new OrgPolicies(call.ctx).setSsoJit(o, flag);
          return detail(o);
        });
  }

  private static List<String> strings(Object o) {
    if (o == null) return List.of();
    if (!(o instanceof List<?> l))
      throw DashboardError.badRequest("invalid_request", "Expected a list of strings");
    return l.stream().map(String::valueOf).toList();
  }

  // ------------------------------------------------------------------ members

  /**
   * The organization's users: memberships (active, inactive, pending for existing users), and the
   * open invitations of addresses with no account as pending rows (D-31).
   */
  @GET
  @Path("{id}/members")
  public Response members(
      @PathParam("id") String id,
      @QueryParam("search") String search,
      @QueryParam("statuses") List<String> statuses,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    perms.requireViewUsers();
    return call.read(
        () -> {
          OrganizationModel o = org(id);
          Members members = new Members(call.ctx);
          Set<String> wanted =
              statuses == null || statuses.isEmpty()
                  ? Set.of("active", "inactive", "pending")
                  : Members.statuses(statuses);
          Keyset.Source<Object> src =
              wanted.contains("pending")
                  ? Keyset.merge(
                      members.source(null, o, wanted, search),
                      members.invitedWithoutAccount(o, search))
                  : Keyset.merge(members.source(null, o, wanted, search), Keyset.of(List.of()));
          UserViews views = new UserViews(call.ctx);
          return call.page(
              src,
              item -> {
                if (item instanceof Members.Item it) {
                  Map<String, Object> j = members.dashboardJson(it);
                  j.put("user", views.userJson(it.user()));
                  j.put("email", it.user().getEmail());
                  j.put("invitation_id", it.pending() == null ? null : it.pending().getId());
                  return j;
                }
                return members.invitedJson(
                    o, (io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity) item);
              },
              limit,
              before,
              after,
              order);
        });
  }

  /** Adds existing users as active members with the default role. Users who are members already are skipped. */
  @POST
  @Path("{id}/members")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response addMembers(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          OrganizationModel o = org(id);
          List<String> userIds = strings(call.body(raw).get("user_ids"));
          if (userIds.isEmpty())
            throw DashboardError.invalid(
                List.of(new DashboardError.FieldError("user_ids", "required", "Choose a user")));
          Members members = new Members(call.ctx);
          String orgId = dir().orgId(o);
          List<Map<String, Object>> out = new ArrayList<>();
          for (String uid : userIds) {
            UserModel u = dir().requireUser(uid);
            // a removed membership (D-129) is not a member: Members.create makes it anew
            if (dir().isMember(o, u)) continue;
            out.add(members.create(Map.of("user_id", uid, "organization_id", orgId)));
          }
          return Json.obj().with("object", "list").with("data", out);
        });
  }

  @PUT
  @Path("{id}/members/{membershipId}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response updateMember(
      @PathParam("id") String id, @PathParam("membershipId") String mid, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          requireMemberOf(id, mid);
          List<String> slugs = strings(call.body(raw).get("role_slugs"));
          if (slugs.isEmpty())
            throw DashboardError.invalid(
                List.of(new DashboardError.FieldError("role_slugs", "required", "Choose a role")));
          Map<String, Object> in = new LinkedHashMap<>();
          if (slugs.size() == 1) in.put("role_slug", slugs.get(0));
          else in.put("role_slugs", slugs);
          return new Members(call.ctx).update(mid, in);
        });
  }

  @POST
  @Path("{id}/members/{membershipId}/deactivate")
  public Response deactivate(@PathParam("id") String id, @PathParam("membershipId") String mid) {
    perms.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        200,
        () -> {
          requireMemberOf(id, mid);
          return new Members(call.ctx).setStatus(mid, false);
        });
  }

  @POST
  @Path("{id}/members/{membershipId}/reactivate")
  public Response reactivate(@PathParam("id") String id, @PathParam("membershipId") String mid) {
    perms.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        200,
        () -> {
          requireMemberOf(id, mid);
          return new Members(call.ctx).setStatus(mid, true);
        });
  }

  /** Removes a membership; for a pending row, revokes the invitation it stands for. */
  @DELETE
  @Path("{id}/members/{membershipId}")
  public Response removeMember(@PathParam("id") String id, @PathParam("membershipId") String mid) {
    perms.requireManageUsers();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          OrganizationModel o = org(id);
          Invitations invitations = new Invitations(call.ctx);
          // a directory's pending member has a membership as well as its invitation (D-128): that
          // membership is removed as any, so a directory-managed one is refused
          var pending =
              dir().membershipInternal(mid) == null ? invitations.pendingByMembershipId(mid) : null;
          if (pending != null && o.getId().equals(pending.getOrgId())) {
            invitations.revoke(pending.getId());
            return null;
          }
          requireMemberOf(id, mid);
          new Members(call.ctx).delete(mid);
          return null;
        });
  }

  private void requireMemberOf(String orgPublicId, String membershipId) {
    Object[] m = dir().requireMembership(membershipId);
    if (!dir().orgId((OrganizationModel) m[0]).equals(orgPublicId))
      throw io.phasetwo.keycloak.workos.util.WorkOSException.notFound(
          "UserOrganizationMembership", membershipId);
  }

  // ------------------------------------------------------------------ invitations

  @GET
  @Path("{id}/invitations")
  public Response invitations(
      @PathParam("id") String id,
      @QueryParam("search") String search,
      @QueryParam("limit") Integer limit,
      @QueryParam("before") String before,
      @QueryParam("after") String after,
      @QueryParam("order") String order) {
    perms.requireViewUsers();
    return call.read(
        () -> {
          OrganizationModel o = org(id);
          Invitations inv = new Invitations(call.ctx);
          String email = search == null || search.isBlank() ? null : search.trim().toLowerCase();
          return call.page(
              inv.source(email, o), i -> withoutToken(inv.json(i)), limit, before, after, order);
        });
  }

  /** Invites by email for the default application (as WorkOS's dashboard does). */
  @POST
  @Path("{id}/invitations")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response invite(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> b = call.body(raw);
          String email = b.get("email") instanceof String s ? s.trim().toLowerCase() : "";
          if (!Users.validEmail(email))
            throw DashboardError.invalid(
                List.of(
                    new DashboardError.FieldError(
                        "email", "invalid", "Enter a valid email address")));
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("email", email);
          in.put("organization_id", dir().orgId(o));
          if (b.get("role_slug") instanceof String r && !r.isBlank()) in.put("role_slug", r);
          if (b.get("expires_in_days") != null) in.put("expires_in_days", b.get("expires_in_days"));
          return withoutToken(new Invitations(call.ctx).send(in));
        });
  }

  static Map<String, Object> withoutToken(Map<String, Object> invitation) {
    Map<String, Object> j = new LinkedHashMap<>(invitation);
    j.remove("token");
    j.remove("accept_invitation_url");
    return j;
  }

  /** The roles a member of this organization can hold, by the priority that applies there. */
  private Map<String, Object> rolesJson(OrganizationModel o) {
    Roles roles = new Roles(call.ctx);
    roles.mirrorInto(o);
    String def = roles.defaultRole();
    List<String> priority = roles.effectivePriority(o);
    List<Map<String, Object>> data = new ArrayList<>();
    for (Map<String, Object> r : roles.rolesOf(o))
      data.add(DashboardAuthorization.withPriority(r, priority, def));
    data.sort(java.util.Comparator.comparingInt(r -> (Integer) r.get("priority")));
    return Json.obj()
        .with("object", "list")
        .with("data", data)
        .with("multiple_roles", roles.multipleRoles())
        .with("own_priority", roles.orgPriority(o) != null);
  }

  @GET
  @Path("{id}/roles")
  public Response roles(@PathParam("id") String id) {
    perms.requireViewUsers();
    return call.read(() -> rolesJson(org(id)));
  }

  // ------------------------------------------------------------------ custom roles (step 5)

  /** Create custom role: the slug starts with org-; permissions optional. Settings area (§2.2). */
  @POST
  @Path("{id}/roles")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response createRole(@PathParam("id") String id, String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> b = call.body(raw);
          Roles roles = new Roles(call.ctx);
          Map<String, Object> in = new LinkedHashMap<>();
          in.put("slug", b.get("slug"));
          in.put("name", b.get("name"));
          in.put("description", b.get("description"));
          Map<String, Object> r = roles.createOrgRole(o, in);
          List<String> ps = strings(b.get("permissions"));
          if (!ps.isEmpty())
            r = roles.changeOrgRolePermissions(o, (String) r.get("slug"), ps, "set");
          return r;
        });
  }

  @PUT
  @Path("{id}/roles/{slug}")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response updateRole(
      @PathParam("id") String id, @PathParam("slug") String slug, String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          OrganizationModel o = org(id);
          Map<String, Object> b = call.body(raw);
          Roles roles = new Roles(call.ctx);
          Map<String, Object> in = new LinkedHashMap<>();
          if (b.get("name") != null) in.put("name", b.get("name"));
          if (b.containsKey("description")) in.put("description", b.get("description"));
          Map<String, Object> r = roles.updateOrgRole(o, slug, in);
          if (b.containsKey("permissions"))
            r = roles.changeOrgRolePermissions(o, slug, strings(b.get("permissions")), "set");
          return r;
        });
  }

  /** Deletes a custom role; its holders move to the default role. */
  @DELETE
  @Path("{id}/roles/{slug}")
  public Response deleteRole(@PathParam("id") String id, @PathParam("slug") String slug) {
    perms.requireManageRealm();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          new Roles(call.ctx).deleteOrgRoleMovingHolders(org(id), slug);
          return null;
        });
  }

  /** The organization's own priority list: every role a member can hold there, highest first. */
  @PUT
  @Path("{id}/roles-priority")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response rolePriority(@PathParam("id") String id, String raw) {
    perms.requireManageRealm();
    return call.write(
        OperationType.UPDATE,
        200,
        () -> {
          OrganizationModel o = org(id);
          new Roles(call.ctx).setOrgPriority(o, strings(call.body(raw).get("slugs")));
          return rolesJson(o);
        });
  }

  // ------------------------------------------------------------------ setup link (Admin Portal)

  // ------------------------------------------------------------------ connections (spec 5.7)

  /**
   * Configure manually: a one-time Admin Portal link that opens idp-wizard at the picked provider
   * and protocol for this organization. The SPA opens it in a new tab.
   */
  @POST
  @Path("{id}/connections/setup")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response connectionSetup(@PathParam("id") String id, String raw) {
    perms.requireManageIdentityProviders();
    return call.write(
        OperationType.ACTION,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          return new Portal(call.ctx)
              .connectionSetup(
                  org(id),
                  b.get("provider") == null ? null : String.valueOf(b.get("provider")),
                  b.get("protocol") == null ? null : String.valueOf(b.get("protocol")));
        });
  }

  @GET
  @Path("{id}/setup-link")
  public Response setupLink(@PathParam("id") String id) {
    perms.requireViewUsers();
    return call.read(() -> new Portal(call.ctx).setupLink(org(id)));
  }

  /** Creates the setup link; the response is the only time the link is shown. */
  @POST
  @Path("{id}/setup-link")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response createSetupLink(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.CREATE,
        201,
        () ->
            new Portal(call.ctx).createSetupLink(org(id), strings(call.body(raw).get("intents"))));
  }

  @DELETE
  @Path("{id}/setup-link")
  public Response revokeSetupLink(@PathParam("id") String id) {
    perms.requireManageUsers();
    return call.write(
        OperationType.DELETE,
        204,
        () -> {
          if (!new Portal(call.ctx).revokeSetupLink(org(id)))
            throw DashboardError.of(404, "not_found", "This organization has no setup link", null);
          return null;
        });
  }

  /** Emails the active setup link to an IT contact. */
  @POST
  @Path("{id}/setup-link/invite")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response inviteContact(@PathParam("id") String id, String raw) {
    perms.requireManageUsers();
    return call.write(
        OperationType.ACTION,
        200,
        () -> {
          OrganizationModel o = org(id);
          String email = String.valueOf(call.body(raw).getOrDefault("email", "")).trim();
          if (!Users.validEmail(email))
            throw DashboardError.invalid(
                List.of(
                    new DashboardError.FieldError(
                        "email", "invalid", "Enter a valid email address")));
          Portal portal = new Portal(call.ctx);
          portal.inviteContact(o, email);
          return portal.setupLink(o);
        });
  }
}
