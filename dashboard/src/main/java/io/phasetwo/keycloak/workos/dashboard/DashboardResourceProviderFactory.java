package io.phasetwo.keycloak.workos.dashboard;

import com.google.auto.service.AutoService;
import java.util.List;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.models.ClientModel;
import org.keycloak.models.ClientScopeModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.models.utils.PostMigrationEvent;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.services.managers.ClientManager;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.services.resource.RealmResourceProviderFactory;

/**
 * Serves the TwerkOS admin UI at {@code /realms/master/twerkos/} (implementation spec UI-D1) and
 * provisions its public OIDC client {@code twerkos} in the admin realm.
 */
@JBossLog
@AutoService(RealmResourceProviderFactory.class)
public class DashboardResourceProviderFactory implements RealmResourceProviderFactory {
  public static final String ID = "twerkos";
  public static final String CLIENT_ID = "twerkos";
  public static final String THEME = "twerkos-dashboard";
  static final String ADMIN_API_SCOPE = "kc-admin-api";

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public RealmResourceProvider create(KeycloakSession session) {
    return new DashboardResourceProvider(session);
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {
    factory.register(
        event -> {
          if (event instanceof PostMigrationEvent)
            KeycloakModelUtils.runJobInTransaction(
                factory, DashboardResourceProviderFactory::provision);
        });
  }

  /**
   * Creates the admin UI's client in the admin realm if it is missing. Never resets an existing
   * client: an operator may have tightened it.
   */
  static void provision(KeycloakSession session) {
    RealmModel master = session.realms().getRealmByName(Config.getAdminRealm());
    if (master == null) return;
    ClientModel existing = master.getClientByClientId(CLIENT_ID);
    if (existing != null) {
      ensureAdminApiScope(master, existing);
      return;
    }
    String base = "/realms/" + master.getName() + "/" + ID + "/";
    ClientRepresentation rep = new ClientRepresentation();
    rep.setClientId(CLIENT_ID);
    rep.setName("TwerkOS admin UI");
    rep.setDescription("The admin UI's single-page app (public client, code flow with PKCE).");
    rep.setProtocol("openid-connect");
    rep.setPublicClient(true);
    rep.setStandardFlowEnabled(true);
    rep.setImplicitFlowEnabled(false);
    rep.setDirectAccessGrantsEnabled(false);
    rep.setServiceAccountsEnabled(false);
    rep.setFullScopeAllowed(true);
    rep.setRootUrl("${authBaseUrl}");
    rep.setBaseUrl(base);
    rep.setRedirectUris(List.of(base + "*"));
    rep.setWebOrigins(List.of("+"));
    rep.setAttributes(
        java.util.Map.of("pkce.code.challenge.method", "S256", "post.logout.redirect.uris", "+"));
    ClientModel c = ClientManager.createClient(session, master, rep);
    ensureAdminApiScope(master, c);
    log.infof("Created the admin UI client %s in realm %s", c.getClientId(), master.getName());
  }

  /**
   * Keycloak 26.8's admin API accepts only tokens whose audience is the admin API, which the
   * {@code kc-admin-api} client scope adds (as it does for {@code admin-cli}). Without it every admin
   * call answers 401. Adding a missing required scope is not a reset of the client.
   */
  static void ensureAdminApiScope(RealmModel master, ClientModel c) {
    ClientScopeModel scope =
        master
            .getClientScopesStream()
            .filter(s -> ADMIN_API_SCOPE.equals(s.getName()))
            .findFirst()
            .orElse(null);
    if (scope == null) {
      log.warnf(
          "Client scope %s not found in %s; the admin UI cannot call the admin API",
          ADMIN_API_SCOPE, master.getName());
      return;
    }
    if (!c.getClientScopes(true).containsKey(ADMIN_API_SCOPE)) c.addClientScope(scope, true);
  }

  @Override
  public void close() {}
}
