package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Environment;
import io.phasetwo.keycloak.workos.representation.DashboardPingRepresentation;
import io.phasetwo.keycloak.workos.representation.EnvironmentRepresentation;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.services.resources.admin.AdminEventBuilder;
import org.keycloak.services.resources.admin.fgap.AdminPermissionEvaluator;

/**
 * The admin UI's API for one environment, at {@code /admin/realms/{realm}/workos/dashboard}. It
 * authenticates with Keycloak admin tokens (a team member of the master realm, or an admin of the
 * realm), never with an environment API key, and returns objects in WorkOS's format through the same
 * {@code core} services as the WorkOS API (implementation spec UI-D5, §2).
 *
 * <p>Every route checks one {@link DashboardPermissions} area first. Lists are {@link DashboardList};
 * errors are {@link DashboardError}. The routes are described in {@code openapi/dashboard.yaml}.
 */
@JBossLog
public class DashboardResource {
  private final KeycloakSession session;
  private final RealmModel realm;
  private final DashboardPermissions permissions;
  private final AdminEventBuilder adminEvent;
  private final Ctx ctx;
  private final DashboardCall call;

  public DashboardResource(
      KeycloakSession session,
      RealmModel realm,
      AdminPermissionEvaluator auth,
      AdminEventBuilder adminEvent) {
    this.session = session;
    this.realm = realm;
    this.permissions = new DashboardPermissions(auth);
    this.adminEvent = adminEvent;
    this.ctx = new Ctx(session, realm);
    this.call = new DashboardCall(session, realm, permissions, adminEvent);
    this.call.caller = auth.adminAuth() == null ? null : auth.adminAuth().getUser();
  }

  // Sub-resource locators: each route of the sub-resource checks its own permission area first.

  @Path("organizations")
  public DashboardOrganizations organizations() {
    permissions.requireViewUsers();
    return new DashboardOrganizations(call);
  }

  @Path("invitations")
  public DashboardInvitations invitations() {
    permissions.requireViewUsers();
    return new DashboardInvitations(call);
  }

  /**
   * Settings: roles, permissions, authentication methods, providers and features (each route
   * checks the Settings area; {@link DashboardAuthentication} extends {@link DashboardAuthorization}).
   */
  @Path("")
  public DashboardAuthentication settings() {
    permissions.requireViewRealm();
    return new DashboardAuthentication(call);
  }

  @Path("branding")
  public DashboardBranding branding() {
    permissions.requireViewRealm();
    return new DashboardBranding(call);
  }

  @Path("applications")
  public DashboardApplications applications() {
    permissions.requireViewClients();
    return new DashboardApplications(call);
  }

  @Path("api-keys")
  public DashboardApiKeys apiKeys() {
    permissions.requireViewClients();
    return new DashboardApiKeys(call);
  }

  @Path("events")
  public DashboardEvents events() {
    permissions.requireViewEvents();
    return new DashboardEvents(call);
  }

  @Path("migration")
  public DashboardMigration migration() {
    permissions.requireMigration();
    return new DashboardMigration(call);
  }

  @Path("webhooks")
  public DashboardWebhooks webhooks() {
    permissions.requireViewEvents();
    return new DashboardWebhooks(call);
  }

  @Path("connections")
  public DashboardConnections connections() {
    permissions.requireViewIdentityProviders();
    return new DashboardConnections(call);
  }

  @Path("directories")
  public DashboardDirectories directories() {
    permissions.requireViewIdentityProviders();
    return new DashboardDirectories(call);
  }

  @Path("directory-sync")
  public DashboardDirectorySync directorySync() {
    permissions.requireViewIdentityProviders();
    return new DashboardDirectorySync(call);
  }

  @Path("emails")
  public DashboardEmails emails() {
    permissions.requireViewRealm();
    return new DashboardEmails(call);
  }

  @Path("admin-portal")
  public DashboardAdminPortal adminPortal() {
    permissions.requireViewRealm();
    return new DashboardAdminPortal(call);
  }

  /**
   * Search (P2): users, organizations and connections by name, email or ID. Each kind needs its own
   * read permission; kinds the caller cannot read are left out.
   */
  @GET
  @Path("search")
  @Produces(MediaType.APPLICATION_JSON)
  public jakarta.ws.rs.core.Response search(@jakarta.ws.rs.QueryParam("q") String q) {
    permissions.requireViewRealm();
    var p = permissions.summary();
    return call.read(
        () ->
            new io.phasetwo.keycloak.workos.core.Search(ctx)
                .find(
                    q,
                    Boolean.TRUE.equals(p.get("view_users")),
                    Boolean.TRUE.equals(p.get("view_users")),
                    Boolean.TRUE.equals(p.get("view_identity_providers"))));
  }

  /** The read-only Domains page (dashboard spec §14, implementation spec 9.3). */
  @GET
  @Path("domains")
  @Produces(MediaType.APPLICATION_JSON)
  public jakarta.ws.rs.core.Response domains() {
    permissions.requireViewRealm();
    return call.read(() -> new io.phasetwo.keycloak.workos.core.DeveloperSettings(ctx).domains());
  }

  @Path("users")
  public DashboardUsers users() {
    permissions.requireViewUsers();
    return new DashboardUsers(call);
  }

  /**
   * The environment as the admin UI sees it, and what the caller may do in it. Any team role can
   * read it (all of them hold {@code view-realm}); 404 when the realm is not an environment.
   */
  /**
   * The Overview page: the default application's client ID for the .env block (the API key is
   * created on the API Keys page and shown once), and counts.
   */
  @GET
  @Path("overview")
  @Produces(MediaType.APPLICATION_JSON)
  public jakarta.ws.rs.core.Response overview() {
    permissions.requireViewRealm();
    return call.read(
        () -> {
          var app = new io.phasetwo.keycloak.workos.core.Invitations(ctx).defaultApplication();
          return io.phasetwo.keycloak.workos.util.Json.obj()
              .with("object", "overview")
              .with("default_client_id", app == null ? null : app.getClientId())
              .with("issuer", app == null ? null : ctx.issuer(app.getClientId()))
              .with("api_base_url", ctx.origin())
              .with("counts", new io.phasetwo.keycloak.workos.core.Clients(ctx).counts());
        });
  }

  @GET
  @Path("ping")
  @Produces(MediaType.APPLICATION_JSON)
  public DashboardPingRepresentation ping() {
    permissions.requireViewRealm();
    EnvironmentRepresentation env = new Environment(ctx).get();
    if (env == null)
      throw new NotFoundException(
          String.format("Realm %s is not a WorkOS environment", realm.getName()));
    return DashboardPingRepresentation.builder()
        .object("dashboard_ping")
        .environment(EnvironmentSummaries.of(realm, env))
        .permissions(permissions.summary())
        .build();
  }
}
