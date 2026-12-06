package io.phasetwo.keycloak.workos.resource;

import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Environment;
import io.phasetwo.keycloak.workos.core.Environments;
import io.phasetwo.keycloak.workos.core.Hostnames;
import io.phasetwo.keycloak.workos.core.Orgs;
import io.phasetwo.keycloak.workos.core.Purge;
import io.phasetwo.keycloak.workos.core.Reconcile;
import io.phasetwo.keycloak.workos.core.TeamRoles;
import io.phasetwo.keycloak.workos.representation.ApiKeyRepresentation;
import io.phasetwo.keycloak.workos.representation.ApplicationRepresentation;
import io.phasetwo.keycloak.workos.representation.ConfigRepresentation;
import io.phasetwo.keycloak.workos.representation.EnvironmentRepresentation;
import io.phasetwo.keycloak.workos.representation.EnvironmentSummaryRepresentation;
import io.phasetwo.keycloak.workos.resource.dashboard.DashboardCall;
import io.phasetwo.keycloak.workos.resource.dashboard.DashboardList;
import io.phasetwo.keycloak.workos.resource.dashboard.DashboardResource;
import io.phasetwo.keycloak.workos.resource.dashboard.DashboardTeam;
import io.phasetwo.keycloak.workos.resource.dashboard.EnvironmentSummaries;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.events.admin.OperationType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;
import org.keycloak.services.ErrorResponse;
import org.keycloak.services.resources.admin.AdminEventBuilder;
import org.keycloak.services.resources.admin.fgap.AdminPermissionEvaluator;
import org.keycloak.services.resources.admin.fgap.AdminPermissions;

/**
 * The operator API of an environment, at {@code /admin/realms/{realm}/workos}. It is not part of
 * the WorkOS API: it sets up what the WorkOS dashboard would (the environment's hostname, its
 * settings, applications and API keys) and runs maintenance on demand.
 *
 * <p>Reads need {@code view-realm}, writes {@code manage-realm}, on the realm in the URL. Every
 * write raises an admin event.
 */
@JBossLog
public class WorkOSAdminResource {
  private final KeycloakSession session;
  private final RealmModel realm;
  private final AdminPermissionEvaluator auth;
  private final AdminEventBuilder adminEvent;
  private final Ctx ctx;

  public WorkOSAdminResource(
      KeycloakSession session,
      RealmModel realm,
      AdminPermissionEvaluator auth,
      AdminEventBuilder adminEvent) {
    this.session = session;
    this.realm = realm;
    this.auth = auth;
    this.adminEvent = adminEvent;
    this.ctx = new Ctx(session, realm);
  }

  private void event(WorkOSResourceType type, OperationType op, Object representation) {
    adminEvent
        .resource(type.name())
        .operation(op)
        .resourcePath(session.getContext().getUri())
        .representation(representation)
        .success();
  }

  private RuntimeException badRequest(IllegalArgumentException e) {
    session.getTransactionManager().setRollbackOnly();
    return ErrorResponse.error(e.getMessage(), Response.Status.BAD_REQUEST);
  }

  // ------------------------------------------------------------------ environment

  /** The realm's binding as an environment; 404 when it is not one. */
  @GET
  @Path("environment")
  @Produces(MediaType.APPLICATION_JSON)
  public EnvironmentRepresentation getEnvironment() {
    auth.realm().requireViewRealm();
    EnvironmentRepresentation env = new Environment(ctx).get();
    if (env == null)
      throw new NotFoundException(
          String.format("Realm %s is not a WorkOS environment", realm.getName()));
    return env;
  }

  /** Binds the realm to a hostname and prepares it as an environment. Safe to repeat. */
  @PUT
  @Path("environment")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response putEnvironment(@Valid @NotNull EnvironmentRepresentation body) {
    auth.realm().requireManageRealm();
    if (body == null) throw new BadRequestException("A body is required");
    try {
      EnvironmentRepresentation env =
          new Environment(ctx).bind(body.getHostname(), body.getOrigin(), body.getName());
      event(WorkOSResourceType.WORKOS_ENVIRONMENT, OperationType.UPDATE, env);
      return Response.noContent().build();
    } catch (IllegalArgumentException e) {
      throw badRequest(e);
    }
  }

  // ------------------------------------------------------------------ hostnames

  /** The primary hostname, its aliases and the issuer host. */
  @GET
  @Path("hostnames")
  @Produces(MediaType.APPLICATION_JSON)
  public Map<String, Object> getHostnames() {
    auth.realm().requireViewRealm();
    if (new Environment(ctx).get() == null)
      throw new NotFoundException(
          String.format("Realm %s is not a WorkOS environment", realm.getName()));
    return new Hostnames(ctx).json();
  }

  /**
   * Replaces the aliases and the issuer host: {@code {"aliases": [...], "issuer_host": ...}}. An
   * alias may not be a hostname another environment answers on.
   */
  @PUT
  @Path("hostnames")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  @SuppressWarnings("unchecked")
  public Map<String, Object> putHostnames(Map<String, Object> body) {
    auth.realm().requireManageRealm();
    if (body == null) throw new BadRequestException("A body is required");
    try {
      Object a = body.get("aliases");
      if (a != null && !(a instanceof java.util.List))
        throw new IllegalArgumentException("aliases is a list of hostnames");
      Object ih = body.get("issuer_host");
      if (ih != null && !(ih instanceof String))
        throw new IllegalArgumentException("issuer_host is a hostname");
      Map<String, Object> out = new Hostnames(ctx).put((java.util.List<String>) a, (String) ih);
      event(WorkOSResourceType.WORKOS_HOSTNAMES, OperationType.UPDATE, out);
      return out;
    } catch (ClassCastException e) {
      throw badRequest(new IllegalArgumentException("aliases is a list of hostnames"));
    } catch (IllegalArgumentException e) {
      throw badRequest(e);
    }
  }

  // ------------------------------------------------------------------ migration

  /**
   * Migration from WorkOS, for scripted migrations (migration plan §8): the admin UI's routes,
   * mirrored. Needs {@code manage-users} and {@code manage-realm} (plan O-7).
   */
  @Path("migration")
  public io.phasetwo.keycloak.workos.resource.dashboard.DashboardMigration migration() {
    var perms = new io.phasetwo.keycloak.workos.resource.dashboard.DashboardPermissions(auth);
    perms.requireMigration();
    return new io.phasetwo.keycloak.workos.resource.dashboard.DashboardMigration(
        new DashboardCall(session, realm, perms, adminEvent));
  }

  // ------------------------------------------------------------------ settings

  /** The environment's settings that are set. None of them is a secret, so none is masked. */
  @GET
  @Path("config")
  @Produces(MediaType.APPLICATION_JSON)
  public ConfigRepresentation getConfig() {
    auth.realm().requireViewRealm();
    return new ConfigRepresentation(new Environment(ctx).config());
  }

  /** Sets the given settings. A null value removes a key; keys that are absent stay as they are. */
  @PUT
  @Path("config")
  @Consumes(MediaType.APPLICATION_JSON)
  public Response putConfig(@Valid @NotNull ConfigRepresentation body) {
    auth.realm().requireManageRealm();
    if (body == null || body.getConfig() == null)
      throw new BadRequestException("A body with 'config' is required");
    try {
      new Environment(ctx).putConfig(body.getConfig());
      event(WorkOSResourceType.WORKOS_CONFIG, OperationType.UPDATE, body);
      return Response.noContent().build();
    } catch (IllegalArgumentException e) {
      throw badRequest(e);
    }
  }

  /** Removes every setting, which returns the environment to the defaults. */
  @DELETE
  @Path("config")
  public Response deleteConfig() {
    auth.realm().requireManageRealm();
    new Environment(ctx).clearConfig();
    event(WorkOSResourceType.WORKOS_CONFIG, OperationType.DELETE, null);
    return Response.noContent().build();
  }

  // ------------------------------------------------------------------ applications and API keys

  /** Creates an application, or updates the one with the given client ID. */
  @POST
  @Path("applications")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response createApplication(@Valid @NotNull ApplicationRepresentation body) {
    auth.realm().requireManageRealm();
    if (body == null) throw new BadRequestException("A body is required");
    ApplicationRepresentation app = new Environment(ctx).putApplication(body);
    adminEvent
        .resource(WorkOSResourceType.WORKOS_APPLICATION.name())
        .operation(OperationType.CREATE)
        .resourcePath(session.getContext().getUri(), app.getClientId())
        .representation(app)
        .success();
    return Response.created(
            session.getContext().getUri().getAbsolutePathBuilder().path(app.getClientId()).build())
        .entity(app)
        .build();
  }

  /**
   * Creates an API key. The response is the only place its value appears: the server keeps a hash.
   * With a {@code value}, imports that key instead ({@code sk_live_} or {@code sk_test_} and 32 or
   * more letters or digits, as a migrated WorkOS environment's apps use it); the response then
   * carries no value.
   */
  @POST
  @Path("api-keys")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response createApiKey(ApiKeyRepresentation body) {
    auth.realm().requireManageRealm();
    String name = body == null || body.getName() == null ? "default" : body.getName();
    ApiKeyRepresentation key;
    if (body != null && body.getValue() != null) {
      try {
        var imported = new ApiKeys(ctx).importKey(name, body.getValue());
        key = ApiKeyRepresentation.builder().id(imported.getId()).name(imported.getName()).build();
      } catch (IllegalArgumentException e) {
        throw badRequest(e);
      }
    } else key = new ApiKeys(ctx).create(name);
    // the admin event carries the key's id and name, never its value
    adminEvent
        .resource(WorkOSResourceType.WORKOS_API_KEY.name())
        .operation(OperationType.CREATE)
        .resourcePath(session.getContext().getUri(), key.getId())
        .representation(ApiKeyRepresentation.builder().id(key.getId()).name(name).build())
        .success();
    return Response.created(
            session.getContext().getUri().getAbsolutePathBuilder().path(key.getId()).build())
        .entity(key)
        .build();
  }

  // ------------------------------------------------------------------ admin UI

  /** The admin UI's API for this environment (implementation spec UI-D5). */
  @Path("dashboard")
  public DashboardResource dashboard() {
    auth.realm().requireViewRealm();
    return new DashboardResource(session, realm, auth, adminEvent);
  }

  /**
   * The environments the caller can see, for the admin UI's switcher (UI-D4). Answers only on the
   * master realm, where team members sign in: {@code /admin/realms/master/workos/environments}.
   */
  @GET
  @Path("environments")
  @Produces(MediaType.APPLICATION_JSON)
  public DashboardList<EnvironmentSummaryRepresentation> environments() {
    if (!Config.getAdminRealm().equals(realm.getName()))
      throw new NotFoundException("Environments are listed on the admin realm only");
    // Keycloak has already authenticated an admin token of this realm. As Keycloak's own realm list
    // does, the list is filtered per realm (any administrative role there); a team member without
    // one gets an empty list, not 403.
    return DashboardList.of(EnvironmentSummaries.visibleTo(session, auth.adminAuth()), null, null);
  }

  /**
   * The team of the admin UI (dashboard spec §15): its summary, members and Activity Log. Answers
   * only on the admin realm; 403 for a caller who holds no team role.
   */
  @Path("team")
  public DashboardTeam team() {
    if (!Config.getAdminRealm().equals(realm.getName()))
      throw new NotFoundException("The team is on the admin realm only");
    return new DashboardTeam(session, realm, auth, adminEvent);
  }

  /**
   * Creates an environment (admin UI, step 10): a realm bound as an environment. Admin realm only;
   * needs {@code create-realm}. Body {@code {name, type, hostname, origin?, realm?}}.
   */
  @POST
  @Path("environments")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response createEnvironment(String raw) {
    if (!Config.getAdminRealm().equals(realm.getName()))
      throw new NotFoundException("Environments are created on the admin realm only");
    AdminPermissions.realms(session, auth.adminAuth()).requireCreateRealm();
    DashboardCall call = new DashboardCall(session, realm, null, adminEvent);
    return call.write(
        OperationType.CREATE,
        201,
        () -> {
          Map<String, Object> b = call.body(raw);
          java.util.function.Function<String, String> s =
              k -> b.get(k) == null ? null : String.valueOf(b.get(k));
          EnvironmentRepresentation env =
              Environments.create(
                  session,
                  s.apply("name"),
                  s.apply("realm"),
                  s.apply("type"),
                  s.apply("hostname"),
                  s.apply("origin"));
          RealmModel created = session.realms().getRealmByName(env.getRealm());
          // the first environment of an empty team makes its creator the team's first Admin (D-68)
          UserModel caller = auth.adminAuth().getUser();
          RoleModel admin = realm.getRole(TeamRoles.ADMIN);
          if (admin != null
              && TeamRoles.memberCount(session, realm) == 0
              && !TeamRoles.isMember(realm, caller)) caller.grantRole(admin);
          return EnvironmentSummaries.of(created, env);
        });
  }

  // ------------------------------------------------------------------ maintenance

  /**
   * Marks an organization domain verified by hand, for domains whose DNS the environment cannot
   * reach. {@code orgId} is the Phase Two organization ID.
   */
  @PUT
  @Path("organizations/{orgId}/domains/{domain}/verified")
  public Response verifyDomain(
      @PathParam("orgId") String orgId, @PathParam("domain") String domain) {
    auth.realm().requireManageRealm();
    if (!new Orgs(ctx).verifyByHand(orgId, domain))
      throw new NotFoundException(
          String.format("Domain %s of organization %s not found", domain, orgId));
    event(
        WorkOSResourceType.WORKOS_ORGANIZATION_DOMAIN,
        OperationType.UPDATE,
        Map.of("organization", orgId, "domain", domain, "verified", true));
    return Response.noContent().build();
  }

  /** Runs the purge now and returns how many rows of each kind it deleted. */
  @POST
  @Path("purge")
  @Produces(MediaType.APPLICATION_JSON)
  public Map<String, Integer> purge() {
    auth.realm().requireManageRealm();
    return Purge.run(session);
  }

  /** Settles invitations and organizations against Phase Two now, rather than at the next timer run. */
  @POST
  @Path("reconcile")
  public Response reconcile() {
    auth.realm().requireManageRealm();
    Reconcile rec = new Reconcile(ctx);
    rec.allInvitations();
    rec.newOrganizations();
    return Response.noContent().build();
  }
}
