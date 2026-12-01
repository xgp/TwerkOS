package io.phasetwo.keycloak.workos.resource.dashboard;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Environment;
import io.phasetwo.keycloak.workos.representation.EnvironmentRepresentation;
import io.phasetwo.keycloak.workos.representation.EnvironmentSummaryRepresentation;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.services.resources.admin.AdminAuth;
import org.keycloak.services.resources.admin.fgap.AdminPermissions;

/** The environments a team member may see, for the admin UI's environment switcher (UI-D4). */
public final class EnvironmentSummaries {
  private EnvironmentSummaries() {}

  public static EnvironmentSummaryRepresentation of(
      RealmModel realm, EnvironmentRepresentation env) {
    String name = realm.getDisplayName();
    return EnvironmentSummaryRepresentation.builder()
        .object("environment")
        .id(env.getId())
        .name(name == null || name.isBlank() ? realm.getName() : name)
        .type(env.getType())
        .realm(realm.getName())
        .hostname(env.getHostname())
        .build();
  }

  /**
   * Every realm bound as an environment that the caller can see, by Keycloak's own rule for its
   * realm list (any administrative role in that realm), ordered by name.
   */
  public static List<EnvironmentSummaryRepresentation> visibleTo(
      KeycloakSession session, AdminAuth adminAuth) {
    var realms = AdminPermissions.realms(session, adminAuth);
    return session
        .realms()
        .getRealmsStream()
        .filter(realms::canView)
        .map(
            r -> {
              EnvironmentRepresentation env = new Environment(new Ctx(session, r)).get();
              return env == null || env.getId() == null ? null : of(r, env);
            })
        .filter(Objects::nonNull)
        .sorted(Comparator.comparing(EnvironmentSummaryRepresentation::getName))
        .toList();
  }
}
