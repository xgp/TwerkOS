package io.phasetwo.keycloak.workos.core;

import jakarta.persistence.EntityManager;
import java.net.URI;
import org.keycloak.connections.jpa.JpaConnectionProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/** Per-request context: the Keycloak session, the environment's realm and its public origin. */
public final class Ctx {
  public final KeycloakSession session;
  public final RealmModel realm;
  public final EntityManager em;

  public Ctx(KeycloakSession session) {
    this(session, session.getContext().getRealm());
  }

  /** For work outside a request to this environment (the listener, the timers). */
  public Ctx(KeycloakSession session, RealmModel realm) {
    this.session = session;
    this.realm = realm;
    this.em = session.getProvider(JpaConnectionProvider.class).getEntityManager();
  }

  /** The environment's public origin, e.g. https://env-a.localhost:8443 (from the realm Frontend URL). */
  public String origin() {
    String fe = realm.getAttribute("frontendUrl");
    if (fe != null && !fe.isBlank()) {
      URI u = URI.create(fe);
      // an issuer host (migration, core/Hostnames) replaces the host, keeping the scheme; it names
      // its own port, if any
      String ih = Hostnames.issuerHost(realm);
      return u.getScheme() + "://" + (ih != null ? ih : u.getAuthority());
    }
    URI base = session.getContext().getUri().getBaseUri();
    return base.getScheme() + "://" + base.getAuthority();
  }

  /**
   * Issuer of session access tokens: {origin}/user_management/{client_id}, or WorkOS's own {@code
   * https://api.workos.com} when the environment is in legacy issuer mode (a migrated environment
   * whose apps check that value).
   */
  public String issuer(String clientId) {
    if (io.phasetwo.keycloak.workos.WorkOS.ISSUER_MODE_LEGACY.equals(
        realm.getAttribute(io.phasetwo.keycloak.workos.WorkOS.CONFIG_ISSUER_MODE)))
      return io.phasetwo.keycloak.workos.WorkOS.LEGACY_ISSUER;
    return origin() + "/user_management/" + clientId;
  }

  /** Base URL of this realm's Keycloak endpoints on the environment host. */
  public String realmUrl() {
    return origin() + "/realms/" + realm.getName();
  }

  /** Where the hosted bridge receives Keycloak's authorization response. */
  public String bridgeCallback() {
    return realmUrl() + "/workos/callback";
  }

  public long now() {
    return System.currentTimeMillis();
  }
}
