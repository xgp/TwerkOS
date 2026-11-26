package io.phasetwo.keycloak.workos.resource;

import com.google.auto.service.AutoService;
import io.phasetwo.keycloak.workos.WorkOS;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.services.resources.admin.AdminEventBuilder;
import org.keycloak.services.resources.admin.ext.AdminRealmResourceProvider;
import org.keycloak.services.resources.admin.ext.AdminRealmResourceProviderFactory;
import org.keycloak.services.resources.admin.fgap.AdminPermissionEvaluator;

/** Mounts the operator API at {@code /admin/realms/{realm}/workos}. */
@AutoService(AdminRealmResourceProviderFactory.class)
public class WorkOSAdminResourceProvider
    implements AdminRealmResourceProviderFactory, AdminRealmResourceProvider {
  public static final String ID = WorkOS.PROVIDER_ID;

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public AdminRealmResourceProvider create(KeycloakSession session) {
    return this;
  }

  @Override
  public Object getResource(
      KeycloakSession session,
      RealmModel realm,
      AdminPermissionEvaluator auth,
      AdminEventBuilder adminEvent) {
    return new WorkOSAdminResource(session, realm, auth, adminEvent);
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {}

  @Override
  public void close() {}
}
