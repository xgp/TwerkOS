package io.phasetwo.twerkos.api;

import io.phasetwo.twerkos.core.ApiKeys;
import io.phasetwo.twerkos.core.Clients;
import io.phasetwo.twerkos.core.Ctx;
import io.phasetwo.twerkos.routing.HostRealmResolver;
import io.phasetwo.twerkos.routing.WorkOSRootPathFilter;
import io.phasetwo.twerkos.util.Ids;
import io.phasetwo.twerkos.util.Json;
import io.phasetwo.twerkos.util.WorkOSException;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.protocol.oidc.OIDCLoginProtocol;
import org.keycloak.services.managers.AppAuthManager;
import org.keycloak.services.managers.AuthenticationManager;

/**
 * Environment setup for operators (not part of the WorkOS API): bind a hostname, register an
 * application, create an API key. Requires a master-realm access token whose user holds the master
 * {@code admin} role. Reached only by its realm path, never through the root-path filter.
 */
public class AdminResource {
  private final KeycloakSession session;
  private final Ctx ctx;

  AdminResource(KeycloakSession session, Ctx ctx) {
    this.session = session;
    this.ctx = ctx;
  }

  private void requireAdmin() {
    RealmModel env = session.getContext().getRealm();
    RealmModel master = session.realms().getRealmByName("master");
    AuthenticationManager.AuthResult auth;
    try {
      session.getContext().setRealm(master);
      auth = new AppAuthManager.BearerTokenAuthenticator(session).setRealm(master).authenticate();
    } finally {
      session.getContext().setRealm(env);
    }
    RoleModel admin = master.getRole("admin");
    if (auth == null || auth.user() == null || admin == null || !auth.user().hasRole(admin)) throw WorkOSException.unauthorized();
  }

  @SuppressWarnings("unchecked")
  private static List<String> list(Object o) { return o == null ? List.of() : (List<String>) o; }

  @PUT @Path("environment") @Consumes(MediaType.APPLICATION_JSON)
  public Response environment(String raw) {
    return Respond.ok(() -> {
      requireAdmin();
      Map<String, Object> b = Json.read(raw);
      String host = String.valueOf(b.get("hostname")).toLowerCase();
      String origin = String.valueOf(b.get("origin"));
      ctx.realm.setAttribute(WorkOSRootPathFilter.HOST_ATTRIBUTE, host);
      ctx.realm.setAttribute("frontendUrl", origin);
      HostRealmResolver.reload(session.getKeycloakSessionFactory());
      return Json.obj().with("realm", ctx.realm.getName()).with("hostname", host).with("origin", origin);
    });
  }

  @POST @Path("applications") @Consumes(MediaType.APPLICATION_JSON)
  public Response application(String raw) {
    return Respond.created(() -> {
      requireAdmin();
      Map<String, Object> b = Json.read(raw);
      String clientId = b.get("client_id") != null ? String.valueOf(b.get("client_id")) : Ids.id("client");
      ClientModel c = session.clients().getClientByClientId(ctx.realm, clientId);
      if (c == null) c = session.clients().addClient(ctx.realm, clientId);
      c.setName(b.get("name") != null ? String.valueOf(b.get("name")) : clientId);
      c.setEnabled(true);
      c.setProtocol(OIDCLoginProtocol.LOGIN_PROTOCOL);
      c.setPublicClient(true); // the bridge redeems Keycloak's code in-process, bound by its own PKCE
      c.setStandardFlowEnabled(true);
      c.setDirectAccessGrantsEnabled(false);
      c.setImplicitFlowEnabled(false);
      c.setRedirectUris(java.util.Set.of(ctx.bridgeCallback()));
      c.setWebOrigins(java.util.Set.of());
      c.setAttribute("pkce.code.challenge.method", "S256");
      c.setAttribute(Clients.APP_ATTR, "true");
      c.setAttribute(Clients.REDIRECT_URIS_ATTR, Json.write(list(b.get("redirect_uris"))));
      c.setAttribute(Clients.LOGOUT_URIS_ATTR, Json.write(list(b.get("logout_redirect_uris"))));
      if (b.get("initiate_login_uri") != null) c.setAttribute(Clients.INITIATE_LOGIN_ATTR, String.valueOf(b.get("initiate_login_uri")));
      return Json.obj().with("client_id", clientId).with("issuer", ctx.issuer(clientId)).with("bridge_callback", ctx.bridgeCallback());
    });
  }

  /** Marks an organization domain verified (hand configuration; DNS verification is not reachable locally). */
  @PUT @Path("organizations/{orgId}/domains/{domain}/verified")
  public Response verifyDomain(@PathParam("orgId") String orgId, @PathParam("domain") String domain) {
    return Respond.ok(() -> {
      requireAdmin();
      var orgs = session.getProvider(io.phasetwo.service.model.OrganizationProvider.class);
      var org = orgs.getOrganizationById(ctx.realm, orgId);
      if (org == null || org.getDomain(domain) == null) throw WorkOSException.notFound("OrganizationDomain", domain);
      org.getDomain(domain).setVerified(true);
      return Json.obj().with("organization", orgId).with("domain", domain).with("verified", true);
    });
  }

  @POST @Path("api_keys") @Consumes(MediaType.APPLICATION_JSON)
  public Response apiKey(String raw) {
    return Respond.created(() -> {
      requireAdmin();
      Object name = Json.read(raw).get("name");
      String value = new ApiKeys(ctx).create(name == null ? "default" : String.valueOf(name));
      return Json.obj().with("value", value);
    });
  }
}
