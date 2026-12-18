package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.UserModel;

/**
 * Directory Sync's events (plan §5.7): {@code dsync.activated}, {@code dsync.user.*} and {@code
 * dsync.token.*}, built with the WorkOS API's field order (§6) and emitted through {@link
 * Events#emit} in the caller's transaction, so a SCIM write that fails emits nothing. Payloads are
 * the ones WorkOS sent in Phase 0.2 and 0.8 ({@code .dev/captures/dsync/}).
 */
public final class Dsync {
  public static final String ACTIVATED = "dsync.activated";
  public static final String USER_CREATED = "dsync.user.created";
  public static final String USER_UPDATED = "dsync.user.updated";
  public static final String USER_DELETED = "dsync.user.deleted";
  public static final String TOKEN_CREATED = "dsync.token.created";
  public static final String TOKEN_REVOKED = "dsync.token.revoked";

  /** Fields left out of {@code previous_attributes}: they change on every write. */
  private static final Set<String> NOT_COMPARED = Set.of("updated_at", "raw_attributes");

  private final Ctx ctx;

  public Dsync(Ctx ctx) {
    this.ctx = ctx;
  }

  // the directory

  /**
   * {@code dsync.activated}: the directory as the API shows it, without {@code domain}, with {@code
   * domains} as {@code [{object, id, domain}]}, and {@code state} as the event's {@code active}
   * (REST's {@code linked}, plan §5.7).
   */
  public void activated(OrganizationModel o, ComponentModel c) {
    if (o == null || c == null) return;
    Map<String, Object> d = new Directories(ctx).json(o, c);
    Map<String, Object> data = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : d.entrySet()) {
      data.put(e.getKey(), e.getKey().equals("state") ? eventState(c) : e.getValue());
      if (e.getKey().equals("state")) data.put("domains", domains(o));
    }
    new Events(ctx).emit(ACTIVATED, data, o.getId(), null);
  }

  /** A directory's state in an event: {@code active} once linked, else {@code inactive}. */
  static String eventState(ComponentModel c) {
    return Directories.LINKED.equals(Directories.state(c)) ? "active" : "inactive";
  }

  private List<Object> domains(OrganizationModel o) {
    Directory dir = new Directory(ctx);
    List<Object> out = new ArrayList<>();
    for (String d : new java.util.TreeSet<>(o.getDomains())) {
      Map<String, Object> j = dir.domainJson(o, d);
      out.add(
          Json.obj()
              .with("object", "organization_domain")
              .with("id", j.get("id"))
              .with("domain", d));
    }
    return out;
  }

  // tokens

  /** {@code dsync.token.created} or {@code revoked}: the token as WorkOS sends it (no source). */
  public void token(String name, String orgInternalId, Map<String, Object> token) {
    new Events(ctx).emit(name, Events.without(token, "source"), orgInternalId, null);
  }

  // directory users

  /**
   * A directory user as the WorkOS API shows it (plan §6): {@code object, id, directory_id,
   * organization_id, idp_id, email, first_name, last_name, name, job_title, username, emails, state,
   * raw_attributes, custom_attributes, created_at, updated_at, roles, role}. {@code roles} are the
   * membership's (the environment's default role for a user who is not a member).
   */
  public Map<String, Object> userJson(WosDirectoryUserEntity e) {
    Directory dir = new Directory(ctx);
    OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, e.getOrgId());
    UserModel u = ctx.session.users().getUserById(ctx.realm, e.getUserId());
    List<String> roles =
        o != null && u != null && o.hasMembership(u)
            ? dir.roles(o, u)
            : List.of(new Roles(ctx).defaultRole());
    Map<String, Object> fields = DirectoryUsers.fields(e);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("object", "directory_user");
    out.put("id", e.getId());
    out.put("directory_id", e.getDirectoryId());
    out.put("organization_id", o == null ? null : dir.orgId(o));
    for (Map.Entry<String, Object> f : fields.entrySet()) {
      if (f.getKey().equals("custom_attributes")) {
        out.put("state", userState(e));
        out.put("raw_attributes", Map.of());
      }
      out.put(f.getKey(), f.getValue());
    }
    out.put("created_at", Json.iso(e.getCreatedAt()));
    out.put("updated_at", Json.iso(e.getUpdatedAt()));
    out.put("roles", roles.stream().map(r -> (Object) Json.obj().with("slug", r)).toList());
    out.put("role", Json.obj().with("slug", roles.get(0)));
    return out;
  }

  /** {@code inactive} for a user kept with {@code keep} (D-3), else {@code active}. */
  static String userState(WosDirectoryUserEntity e) {
    return DirectoryUsers.INACTIVE.equals(e.getState()) ? "inactive" : "active";
  }

  /** Whether the WorkOS API shows this directory user ({@code active} or {@code inactive}, D-94). */
  public static boolean visible(WosDirectoryUserEntity e) {
    return e != null
        && (DirectoryUsers.ACTIVE.equals(e.getState())
            || DirectoryUsers.INACTIVE.equals(e.getState()));
  }

  /** A directory user before a SCIM write: its id, its API JSON and its {@code RAW}; or null. */
  public record Before(String id, Map<String, Object> json, String raw) {}

  /** The snapshot {@link #reportUser} compares with; null when the API does not show the user. */
  public Before before(WosDirectoryUserEntity e) {
    return visible(e) ? new Before(e.getId(), userJson(e), e.getRaw()) : null;
  }

  /**
   * After a SCIM write of one user, the one {@code dsync.user.*} event WorkOS sends for it (Phase
   * 0.2, 0.8; D-96): {@code created} when the API did not show the user before and does now (a new
   * directory user, or a deleted one brought back with a new id); {@code deleted} when it showed it
   * and no longer does, with the user as it was ({@code state} unchanged) and the write's fields;
   * {@code updated}, with {@code previous_attributes}, when the IdP's view or a field changed.
   * Nothing for a write that changed nothing, or for a user the API shows neither before nor after.
   */
  public void reportUser(String orgId, Before before, WosDirectoryUserEntity after) {
    boolean shown = visible(after);
    Events events = new Events(ctx);
    if (before == null) {
      if (shown) events.emit(USER_CREATED, userJson(after), orgId, null);
      return;
    }
    if (!shown || !before.id().equals(after.getId())) {
      Map<String, Object> gone =
          after != null && before.id().equals(after.getId())
              ? userJson(after)
              : new LinkedHashMap<>(before.json());
      gone.put("state", before.json().get("state"));
      events.emit(USER_DELETED, gone, orgId, null);
      if (shown) events.emit(USER_CREATED, userJson(after), orgId, null);
      return;
    }
    Map<String, Object> now = userJson(after);
    Map<String, Object> previous = previousAttributes(before.json(), now);
    if (previous.isEmpty() && Objects.equals(before.raw(), after.getRaw())) return;
    now.put("previous_attributes", previous);
    events.emit(USER_UPDATED, now, orgId, null);
  }

  /**
   * {@code previous_attributes} (plan §5.7): the earlier value of every root field that changed,
   * {@code null} for one the earlier snapshot lacked, and for {@code custom_attributes} the earlier
   * value of each attribute that changed, under {@code custom_attributes}. {@code updated_at} and
   * {@code raw_attributes} are not compared.
   */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> previousAttributes(
      Map<String, Object> before, Map<String, Object> after) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : after.entrySet()) {
      String k = e.getKey();
      if (NOT_COMPARED.contains(k)) continue;
      Object was = before.get(k);
      if (k.equals("custom_attributes")
          && e.getValue() instanceof Map<?, ?> now
          && (was == null || was instanceof Map<?, ?>)) {
        Map<String, Object> old = was == null ? Map.of() : (Map<String, Object>) was;
        Map<String, Object> diff = new LinkedHashMap<>();
        Set<Object> keys = new LinkedHashSet<>(old.keySet());
        keys.addAll(now.keySet());
        for (Object a : keys) {
          if (!Objects.equals(old.get(a), now.get(a))) diff.put(String.valueOf(a), old.get(a));
        }
        if (!diff.isEmpty()) out.put(k, diff);
        continue;
      }
      if (!Objects.equals(was, e.getValue())) out.put(k, was);
    }
    return out;
  }
}
