package io.phasetwo.keycloak.workos.events;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.core.Cleanup;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.Events;
import io.phasetwo.keycloak.workos.resource.Api;
import io.phasetwo.keycloak.workos.routing.WorkOSRootPathFilter;
import io.phasetwo.service.model.OrganizationModel;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventListenerProviderFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;

/**
 * Registers the listener that keeps this extension in step with changes made outside the WorkOS API
 * (NS-02): the Keycloak admin console, Phase Two's API and portal, account self-service.
 *
 * <p>Two mechanisms, because neither covers everything:
 * <ul>
 *   <li>Keycloak and Phase Two <b>model events</b> (user removed, organization removed) fire for every
 *       deletion whatever caused it, so cleanup hangs on them and needs no realm configuration.
 *   <li>The realm <b>event listener</b> {@code workos} (enabled by the environment setup call) sees
 *       admin and user events, from which out-of-band creations and changes are adopted and reported.
 * </ul>
 */
@AutoService(EventListenerProviderFactory.class)
@JBossLog
public class WorkOSEventListenerFactory implements EventListenerProviderFactory {
  public static final String ID = "workos";

  @Override
  public EventListenerProvider create(KeycloakSession session) {
    return new WorkOSEventListener(session);
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void close() {}

  @Override
  public String getId() {
    return ID;
  }

  static boolean isEnvironment(RealmModel realm) {
    String h = realm == null ? null : realm.getAttribute(WorkOSRootPathFilter.HOST_ATTRIBUTE);
    return h != null && !h.isBlank();
  }

  /** True when the change in progress is this extension's own API call, which reports its own events. */
  static boolean viaApi(KeycloakSession session) {
    return session.getAttribute(Api.API_WRITE_ATTR) != null;
  }

  @Override
  public void postInit(KeycloakSessionFactory factory) {
    factory.register(
        event -> {
          try {
            if (event instanceof UserModel.UserRemovedEvent e && isEnvironment(e.getRealm())) {
              Ctx ctx = new Ctx(e.getKeycloakSession(), e.getRealm());
              UserModel u = e.getUser();
              if (!viaApi(e.getKeycloakSession())
                  && !Directory.isInternal(u)
                  && u.getFirstAttribute(Directory.ID_ATTR) != null)
                new Events(ctx)
                    .emit(
                        "user.deleted", Events.without(new Directory(ctx).userJson(u), "metadata"));
              new Cleanup(ctx).userRemoved(u.getId());
            } else if (event instanceof OrganizationModel.OrganizationRemovedEvent e
                && isEnvironment(e.getRealm())) {
              Ctx ctx = new Ctx(e.getKeycloakSession(), e.getRealm());
              OrganizationModel o = e.getOrganization();
              if (!viaApi(e.getKeycloakSession()))
                new Events(ctx)
                    .emit(
                        "organization.deleted",
                        Events.without(
                            new Directory(ctx).orgJson(o), "allow_profiles_outside_organization"),
                        o.getId(),
                        null);
              new Cleanup(ctx).organizationRemoved(o.getId());
            } else if (event instanceof RealmModel.RealmRemovedEvent e) {
              // an environment that is deleted takes all of its rows with it
              var em =
                  e.getKeycloakSession()
                      .getProvider(org.keycloak.connections.jpa.JpaConnectionProvider.class)
                      .getEntityManager();
              for (Class<?> c :
                  new io.phasetwo.keycloak.workos.model.jpa.WorkOSEntityProvider().getEntities())
                em.createQuery("delete from " + c.getSimpleName() + " x where x.realmId = :r")
                    .setParameter("r", e.getRealm().getId())
                    .executeUpdate();
            }
          } catch (Exception x) {
            log.warn("WorkOS cleanup after a model event failed", x);
          }
        });
  }
}
