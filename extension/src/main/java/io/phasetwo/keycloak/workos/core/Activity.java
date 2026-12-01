package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.events.EventStoreProvider;
import org.keycloak.events.admin.AdminEvent;
import org.keycloak.events.admin.AdminEventQuery;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.services.resources.admin.AdminAuth;
import org.keycloak.services.resources.admin.fgap.AdminPermissions;

/**
 * The team's Activity Log (dashboard spec §15, implementation spec 9.4): Keycloak admin events of the
 * master realm and of every environment, newest first, limited to the realms whose events the caller
 * may view. The admin UI maps each to a WorkOS-style action name.
 */
public final class Activity {
  /** Admin events are kept this long on every environment (Keycloak's admin-event expiration). */
  public static final long RETENTION_SECONDS = 90L * 24 * 3600;

  private final KeycloakSession session;
  private final AdminAuth auth;

  public Activity(KeycloakSession session, AdminAuth auth) {
    this.session = session;
    this.auth = auth;
  }

  /** Turns on admin events with details and the 90-day expiration, if they are off. Idempotent. */
  public static void enable(RealmModel realm) {
    if (!realm.isAdminEventsEnabled()) realm.setAdminEventsEnabled(true);
    if (!realm.isAdminEventsDetailsEnabled()) realm.setAdminEventsDetailsEnabled(true);
    if (realm.getAttribute("adminEventsExpiration") == null)
      realm.setAttribute("adminEventsExpiration", String.valueOf(RETENTION_SECONDS));
  }

  /** The realms whose admin events the caller may view: master, then the environments. */
  public List<RealmModel> realms() {
    var visible = AdminPermissions.realms(session, auth);
    List<RealmModel> out = new ArrayList<>();
    session
        .realms()
        .getRealmsStream()
        .filter(visible::canView)
        .filter(
            r ->
                r.getName().equals(org.keycloak.Config.getAdminRealm())
                    || r.getAttribute(WorkOS.CONFIG_HOSTNAME) != null)
        .filter(r -> AdminPermissions.evaluator(session, r, auth).realm().canViewEvents())
        .forEach(out::add);
    return out;
  }

  /** One page of entries before {@code before} (epoch millis; null: now), within the range. */
  public Map<String, Object> page(String realmName, Long from, Long to, Long before, int limit) {
    EventStoreProvider store = session.getProvider(EventStoreProvider.class);
    List<AdminEvent> all = new ArrayList<>();
    Map<String, RealmModel> byId = new HashMap<>();
    for (RealmModel r : realms()) {
      if (realmName != null && !realmName.equals(r.getName())) continue;
      byId.put(r.getId(), r);
      AdminEventQuery q = store.createAdminQuery().realm(r.getId()).orderByDescTime();
      if (from != null) q.fromTime(from);
      Long upper = before != null ? Long.valueOf(before - 1) : to;
      if (to != null && upper != null) upper = Math.min(upper, to);
      if (upper != null) q.toTime(upper);
      q.firstResult(0).maxResults(limit + 1);
      q.getResultStream().forEach(all::add);
    }
    all.sort(Comparator.comparingLong(AdminEvent::getTime).reversed());
    boolean more = all.size() > limit;
    List<AdminEvent> pageEvents = more ? all.subList(0, limit) : all;
    List<Map<String, Object>> data = new ArrayList<>();
    for (AdminEvent e : pageEvents) data.add(json(e, byId.get(e.getRealmId())));
    String after =
        more && !pageEvents.isEmpty()
            ? String.valueOf(pageEvents.get(pageEvents.size() - 1).getTime())
            : null;
    return Json.obj()
        .with("object", "list")
        .with("data", data)
        .with("list_metadata", Json.obj().with("before", null).with("after", after));
  }

  private Map<String, Object> json(AdminEvent e, RealmModel realm) {
    var a = e.getAuthDetails();
    Map<String, Object> actor = Json.obj();
    String source = "api";
    if (a != null) {
      RealmModel authRealm =
          a.getRealmId() == null ? null : session.realms().getRealm(a.getRealmId());
      UserModel u =
          authRealm == null || a.getUserId() == null
              ? null
              : session.users().getUserById(authRealm, a.getUserId());
      ClientModel c =
          authRealm == null || a.getClientId() == null
              ? null
              : session.clients().getClientById(authRealm, a.getClientId());
      actor.put("id", a.getUserId());
      actor.put("email", u == null ? null : u.getEmail());
      actor.put("name", u == null ? null : u.getUsername());
      actor.put("ip_address", a.getIpAddress());
      String clientId = c == null ? null : c.getClientId();
      actor.put("client_id", clientId);
      if (Team.CLIENT_ID.equals(clientId)) source = "dashboard";
      else if ("security-admin-console".equals(clientId)) source = "admin_console";
    }
    Object representation = null;
    if (e.getRepresentation() != null)
      try {
        representation = Json.MAPPER.readValue(e.getRepresentation(), Object.class);
      } catch (Exception x) {
        representation = e.getRepresentation();
      }
    String env = realm == null ? null : realm.getAttribute(WorkOS.CONFIG_ENVIRONMENT_ID);
    return Json.obj()
        .with("object", "activity")
        .with("id", e.getId())
        .with("operation", e.getOperationType() == null ? null : e.getOperationType().name())
        .with("resource_type", e.getResourceTypeAsString())
        .with("resource_path", e.getResourcePath())
        .with("realm", realm == null ? null : realm.getName())
        .with("environment_id", env)
        .with(
            "environment_name",
            realm == null || env == null ? null : new Environment(new Ctx(session, realm)).name())
        .with("source", source)
        .with("actor", actor)
        .with("error", e.getError())
        .with("representation", representation)
        .with("created_at", Json.iso(e.getTime()));
  }
}
