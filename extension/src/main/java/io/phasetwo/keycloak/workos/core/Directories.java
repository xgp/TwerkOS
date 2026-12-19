package io.phasetwo.keycloak.workos.core;

import fi.metatavu.keycloak.scim.server.authentication.ExternalSharedSecretVerifier;
import io.phasetwo.keycloak.workos.core.migration.ImportConflict;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import io.phasetwo.service.model.OrganizationModel;
import io.phasetwo.service.util.Argon2idEncoder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.component.ComponentModel;

/**
 * Directory Sync's directories (plan §5.5). A directory is the organization's SCIM {@link
 * ComponentModel} (keycloak-orgs 0.210: one per organization, id equal to the organization ID,
 * provider {@code Organization SCIM}); TwerkOS keeps its own {@code workos.directory.*} keys on it,
 * which Phase Two's configuration updates leave alone.
 *
 * <p>A component made elsewhere (idp-wizard, the Phase Two console, the orgs API) gets its keys on
 * the first authenticated SCIM request ({@link #seen}). Its id and {@code external_key} are indexed
 * in {@code WOS_ID_MAP} (kinds {@link #ID_KIND} and {@link #KEY_KIND}, internal id the organization
 * ID); a lookup holds only while the component still carries that id or key, so a configuration
 * removed and made again does not answer on its old key.
 */
@JBossLog
public final class Directories {
  /** keycloak-orgs 0.210: {@code DefaultScimConfigurationProvider}'s component provider id. */
  public static final String PROVIDER_ID = "Organization SCIM";

  public static final String ID = "workos.directory.id";
  public static final String EXTERNAL_KEY = "workos.directory.external_key";
  public static final String NAME = "workos.directory.name";
  public static final String TYPE = "workos.directory.type";
  public static final String STATE = "workos.directory.state";
  public static final String CREATED_AT = "workos.directory.created_at";
  public static final String UPDATED_AT = "workos.directory.updated_at";
  public static final String LAST_REQUEST_AT = "workos.directory.last_request_at";

  /**
   * A migrated directory's SCIM URL on WorkOS ({@code {api}/scim/v2.0/{external_key}}, Phase 0.1),
   * set by {@link #importDirectory}: the token check of plan §7.3 asks it (D-4, D-119). Absent on a
   * directory made in TwerkOS.
   */
  public static final String WORKOS_SCIM_URL = "workos.directory.workos_scim_url";

  /**
   * The directory's custom attribute mapping overrides, JSON {@code [{name, path}]} over the
   * environment's {@code dsync-custom-attributes} ({@link DirectoryUserFields#merge}).
   */
  public static final String CUSTOM_ATTRIBUTES = "workos.directory.custom_attributes";

  /**
   * TwerkOS's bearer tokens, one JSON value each: {@code id}, {@code hash} (Argon2id PHC), {@code
   * suffix}, {@code created_at}, {@code source}.
   */
  public static final String TOKEN = "workos.directory.token";

  /** WorkOS lets a directory have two tokens at most. */
  public static final int TOKEN_LIMIT = 2;

  /** WorkOS's bearer tokens: {@code se_} then 25 base62 characters (Phase 0.2). */
  static final String TOKEN_PREFIX = "se_";

  static final int TOKEN_LENGTH = 25;

  /** WorkOS's {@code dsync.token.created} carries the token's last three characters (Phase 0.2). */
  static final int SUFFIX_LENGTH = 3;

  public static final String GENERATED = "generated";
  public static final String ENTERED = "entered";
  public static final String WORKOS = "workos";

  /** keycloak-orgs 0.210: {@code ComponentScimConfig}'s keys. */
  static final String P2_ENABLED = "ENABLED";

  static final String P2_AUTH_MODE = "SCIM_AUTHENTICATION_MODE";
  static final String P2_SHARED_SECRET = "SCIM_EXTERNAL_SHARED_SECRET";
  static final String P2_JWKS_URI = "SCIM_EXTERNAL_JWKS_URI";
  static final String P2_BASIC_PASSWORD = "SCIM_BASIC_AUTH_PASSWORD";
  static final String P2_EMAIL_AS_USERNAME = "SCIM_EMAIL_AS_USERNAME";
  static final String P2_LINK_IDP = "SCIM_LINK_IDP";
  static final String P2_MANAGE_ALL_USERS = "SCIM_MANAGE_ALL_USERS";
  static final String P2_ADOPT_FEDERATED_USERS = "SCIM_ADOPT_FEDERATED_USERS";
  static final String P2_ORGANIZATION_ID = "ORGANIZATION_ID";

  /** keycloak-orgs 0.210: {@code DefaultScimConfigurationProvider}'s component provider type. */
  static final String PROVIDER_TYPE = "org.keycloak.storage.UserStorageProvider";

  public static final String ID_KIND = "directory";
  public static final String KEY_KIND = Directory.DIRECTORY_KEY_KIND;

  public static final String GENERIC = "generic scim v2.0";
  public static final String OKTA = "okta scim v2.0";
  public static final String AZURE = "azure scim v2.0";

  /** The types a directory made in TwerkOS can be given (D-6). */
  public static final List<String> TYPES = List.of(GENERIC, OKTA, AZURE);

  public static final String UNLINKED = "unlinked";
  public static final String VALIDATING = "validating";
  public static final String LINKED = "linked";

  /** Okta's SCIM client names itself so on every request (Phase 0.8, D-6). */
  static final String OKTA_USER_AGENT = "Okta SCIM Client";

  /** {@code last_request_at} is written at most this often (D-87). */
  static final long LAST_REQUEST_EVERY_MS = 5 * 60_000L;

  private final Ctx ctx;

  public Directories(Ctx ctx) {
    this.ctx = ctx;
  }

  /** The organization's SCIM component, or null. Keycloak's cached copy: never change it. */
  public ComponentModel component(String orgId) {
    ComponentModel c = orgId == null ? null : ctx.realm.getComponent(orgId);
    return c != null && PROVIDER_ID.equals(c.getProviderId()) ? c : null;
  }

  /** The organization ID of this environment's directory with this {@code external_key}, or null. */
  public String orgIdForKey(String key) {
    return lookup(KEY_KIND, EXTERNAL_KEY, key);
  }

  /** The organization ID of this environment's directory with this {@code directory_…} id, or null. */
  public String orgIdForId(String id) {
    return lookup(ID_KIND, ID, id);
  }

  private String lookup(String kind, String componentKey, String value) {
    String orgId = new Directory(ctx).internalId(kind, value);
    ComponentModel c = component(orgId);
    return c != null && value.equals(c.get(componentKey)) ? orgId : null;
  }

  /**
   * Records an authenticated SCIM request to the organization's directory: fills its keys on first
   * sight, turns it {@code linked} on its first successful write, corrects a generic directory to
   * Okta's type while it is not yet linked (D-6), and notes the time of the request (D-87). Writes
   * the component only when something changed. Returns true when this request linked it, and then
   * emits {@code dsync.activated} (plan §5.7).
   */
  public boolean seen(String orgId, String userAgent, boolean write) {
    ComponentModel cached = component(orgId);
    if (cached == null) return false;
    ComponentModel c = new ComponentModel(cached);
    long now = ctx.now();
    boolean first = !verified(cached);
    boolean changed = fill(c, orgId, now);
    Change ch = observe(c, userAgent, write, now);
    // a migrated directory's first request at TwerkOS: the tracker's verified (plan §7.5, D-122)
    if (first && verified(c) && c.get(WORKOS_SCIM_URL) != null)
      new io.phasetwo.keycloak.workos.core.migration.DirectoryTracker(ctx)
          .requestArrived(c.get(ID));
    if (changed || ch != Change.NONE) {
      ctx.realm.updateComponent(c);
      log.debugf(
          "Directory %s of organization %s in %s: %s",
          c.get(ID), orgId, ctx.realm.getName(), changed ? "filled" : ch);
    }
    if (ch != Change.LINKED) return false;
    new Dsync(ctx).activated(new Directory(ctx).orgs().getOrganizationById(ctx.realm, orgId), c);
    return true;
  }

  /**
   * Makes the organization's directory in TwerkOS (plan §5.5): the SCIM component as keycloak-orgs
   * 0.210's {@code DefaultScimConfigurationProvider} makes it, with Phase Two's settings for a
   * WorkOS directory and TwerkOS's keys, state {@code unlinked} and no token. Null when the
   * organization already has a SCIM configuration (the caller answers 409). {@code name} blank
   * means the organization's name; {@code type} is one of {@link #TYPES}.
   */
  public ComponentModel create(OrganizationModel o, String name, String type) {
    if (ctx.realm.getComponent(o.getId()) != null) return null;
    ComponentModel c = component(o, name, type);
    c.put(STATE, UNLINKED);
    fill(c, o.getId(), ctx.now());
    ctx.realm.addComponentModel(c);
    log.debugf(
        "Directory %s made for organization %s in %s", c.get(ID), o.getId(), ctx.realm.getName());
    return c;
  }

  /** Whether a WorkOS directory type is one TwerkOS serves: the SCIM types (plan §7.2). */
  public static boolean scimType(String type) {
    return type != null && type.endsWith("scim v2.0");
  }

  /**
   * Whether the directory has had an authenticated SCIM request at TwerkOS ({@code
   * last_request_at}, written only by {@link #seen}). For a migrated directory this is the tracker's
   * {@code verified}: the IdP talks to TwerkOS, which is its source from then on, and the live sync
   * stops following WorkOS for it (plan §7.2, §7.5, D-118).
   */
  public static boolean verified(ComponentModel c) {
    return c != null && c.get(LAST_REQUEST_AT) != null;
  }

  /**
   * Imports a WorkOS directory (migration, plan §7.2) as the organization's SCIM component, with
   * WorkOS's id, {@code external_key}, name, type, state and times, Phase Two's settings as {@link
   * #create} gives them, enabled, and no token (§7.3 learns it). A re-run updates the name, type,
   * state and times. No event. Only SCIM types: the caller skips the others.
   *
   * @throws io.phasetwo.keycloak.workos.core.migration.ImportConflict when the organization has
   *     another SCIM configuration, or the id or key names another directory
   */
  public ComponentModel importDirectory(OrganizationModel o, Map<String, Object> w) {
    String id = Params.str(w, "id");
    String key = Params.str(w, "external_key");
    if (id == null || key == null)
      throw new IllegalArgumentException("a directory needs an id and an external_key");
    String orgId = o.getId();
    String byId = orgIdForId(id), byKey = orgIdForKey(key);
    if ((byId != null && !byId.equals(orgId)) || (byKey != null && !byKey.equals(orgId)))
      throw new ImportConflict(
          "directory " + id + " or its external_key belongs to another organization");
    ComponentModel cached = ctx.realm.getComponent(orgId);
    boolean made = cached == null;
    ComponentModel c;
    if (made) c = component(o, null, null);
    else if (PROVIDER_ID.equals(cached.getProviderId()) && id.equals(cached.get(ID)))
      c = new ComponentModel(cached);
    else throw new ImportConflict("the organization already has another SCIM configuration");
    c.put(ID, id);
    c.put(EXTERNAL_KEY, key);
    String name = Params.str(w, "name");
    c.put(NAME, name != null ? name : new Directory(ctx).orgName(o));
    c.put(TYPE, Params.str(w, "type"));
    String state = Params.str(w, "state");
    c.put(STATE, List.of(UNLINKED, VALIDATING, LINKED).contains(state) ? state : LINKED);
    String created = Params.str(w, "created_at");
    String updated = Params.str(w, "updated_at");
    if (created != null) c.put(CREATED_AT, created);
    if (updated != null) c.put(UPDATED_AT, updated);
    // WorkOS answers a directory's SCIM on its API host with the external_key as segment (Phase
    // 0.1); that a directory set up on a custom domain answers there too is unchecked (D-119)
    c.put(
        WORKOS_SCIM_URL,
        io.phasetwo.keycloak.workos.core.migration.WorkOSClient.baseUrl() + "/scim/v2.0/" + key);
    // indexes the id and the key (both set)
    fill(c, orgId, ctx.now());
    if (made) ctx.realm.addComponentModel(c);
    else ctx.realm.updateComponent(c);
    // the id map's keys are global: another environment may hold WorkOS's id already
    if (!orgId.equals(orgIdForId(id)) || !orgId.equals(orgIdForKey(key)))
      throw new ImportConflict(
          "directory " + id + " or its external_key is used by another environment");
    log.debugf("Directory %s imported for organization %s in %s", id, orgId, ctx.realm.getName());
    return c;
  }

  /** The SCIM component {@link #create} and {@link #importDirectory} make, without TwerkOS's ids. */
  private ComponentModel component(OrganizationModel o, String name, String type) {
    String orgId = o.getId();
    ComponentModel c = new ComponentModel();
    // keycloak-orgs 0.210: the component's id is the organization's, its parent the realm
    c.setId(orgId);
    c.setParentId(ctx.realm.getId());
    c.setName(PROVIDER_ID);
    c.setProviderId(PROVIDER_ID);
    c.setProviderType(PROVIDER_TYPE);
    c.put(P2_ORGANIZATION_ID, orgId);
    c.put(P2_ENABLED, "true");
    // TwerkOS checks its own tokens before Phase Two's shared secret (P2.3)
    c.put(P2_AUTH_MODE, "EXTERNAL");
    c.put(P2_EMAIL_AS_USERNAME, "true");
    c.put(P2_LINK_IDP, String.valueOf(!new Connections(ctx).ofOrganization(o).isEmpty()));
    c.put(P2_MANAGE_ALL_USERS, "false");
    c.put(P2_ADOPT_FEDERATED_USERS, "true");
    if (name != null && !name.isBlank()) c.put(NAME, name.trim());
    c.put(TYPE, type != null ? type : GENERIC);
    return c;
  }

  /** The organization's directory with its keys filled (written if they were missing), or null. */
  public ComponentModel ensure(String orgId) {
    ComponentModel cached = component(orgId);
    if (cached == null) return null;
    ComponentModel c = new ComponentModel(cached);
    if (fill(c, orgId, ctx.now())) ctx.realm.updateComponent(c);
    return c;
  }

  /**
   * The directory as the WorkOS API shows it (plan §6 field order, as WorkOS answered in Phase
   * 0.2), or null when the organization has no SCIM configuration.
   */
  public Map<String, Object> json(OrganizationModel o) {
    ComponentModel c = ensure(o.getId());
    return c == null ? null : json(o, c);
  }

  /** As {@link #json(OrganizationModel)}, from a component with its keys filled. */
  Map<String, Object> json(OrganizationModel o, ComponentModel c) {
    Json.Obj j =
        Json.obj()
            .with("object", "directory")
            .with("id", c.get(ID))
            .with("organization_id", new Directory(ctx).orgId(o))
            .with("name", c.get(NAME))
            .with("external_key", c.get(EXTERNAL_KEY))
            .with("type", c.get(TYPE))
            .with("state", state(c))
            .with("created_at", c.get(CREATED_AT))
            .with("updated_at", c.get(UPDATED_AT));
    // WorkOS adds the organization's domain last, pending or verified, and leaves the key out when
    // it has none (captures/dsync/workos-directory-domain.json); the first by creation here
    String domain = firstDomain(o);
    return domain == null ? j : j.with("domain", domain);
  }

  /** The organization's first domain by creation (then by name), or null when it has none. */
  private String firstDomain(OrganizationModel o) {
    Directory dir = new Directory(ctx);
    String first = null;
    String firstAt = null;
    for (String d : new java.util.TreeSet<>(o.getDomains())) {
      String at = String.valueOf(dir.domainJson(o, d).get("created_at"));
      if (first == null || at.compareTo(firstAt) < 0) {
        first = d;
        firstAt = at;
      }
    }
    return first;
  }

  // the WorkOS API (plan §6)

  /**
   * {@code GET /directories}: the environment's directories, read from the realm's SCIM components
   * (filled on first sight), paged in memory with WorkOS's absolute cursors (D-101). {@code
   * organizationId} is a WorkOS {@code org_…} id; {@code search} matches part of the name or the
   * type, in any case; {@code domain} (deprecated) one of the organization's domains.
   */
  public Map<String, Object> list(
      String organizationId,
      String search,
      String domain,
      String limit,
      String before,
      String after,
      String order) {
    Directory dir = new Directory(ctx);
    String orgFilter = null;
    if (organizationId != null) {
      OrganizationModel o = dir.orgByPublicId(organizationId);
      if (o == null)
        return Keyset.absolutePage(
            List.<Keyset.Row<Map<String, Object>>>of(), m -> m, limit, before, after, order);
      orgFilter = o.getId();
    }
    String s = search == null || search.isBlank() ? null : search.trim().toLowerCase();
    String dom = domain == null || domain.isBlank() ? null : domain.trim().toLowerCase();
    List<Keyset.Row<Map<String, Object>>> rows = new ArrayList<>();
    for (ComponentModel cached : components()) {
      String orgId = cached.getId();
      if (orgFilter != null && !orgFilter.equals(orgId)) continue;
      OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, orgId);
      if (o == null) continue;
      if (dom != null && o.getDomains().stream().noneMatch(dom::equalsIgnoreCase)) continue;
      ComponentModel c = ensure(orgId);
      Map<String, Object> j = json(o, c);
      if (s != null
          && !String.valueOf(j.get("name")).toLowerCase().contains(s)
          && !String.valueOf(j.get("type")).toLowerCase().contains(s)) continue;
      rows.add(new Keyset.Row<>(j, new Keyset.Key(time(c.get(CREATED_AT)), c.get(ID))));
    }
    Map<String, Object> page = Keyset.absolutePage(rows, m -> m, limit, before, after, order);
    // WorkOS sends both spellings on this list (captures/dsync/workos-directories.json)
    page.put("listMetadata", page.get("list_metadata"));
    return page;
  }

  /** {@code GET /directories/{id}}: the directory, or 404 {@code entity_not_found}. */
  public Map<String, Object> get(String id) {
    String orgId = id == null ? null : orgIdForId(id);
    OrganizationModel o =
        orgId == null ? null : new Directory(ctx).orgs().getOrganizationById(ctx.realm, orgId);
    Map<String, Object> j = o == null ? null : json(o);
    if (j == null) throw io.phasetwo.keycloak.workos.util.WorkOSException.notFound("Directory", id);
    return j;
  }

  /**
   * {@code DELETE /directories/{id}} (plan §5.5): {@code dsync.deleted}, then the SCIM component,
   * the directory users, groups and their memberships go. The organization memberships stay, with
   * their status and roles, no longer {@code directory_managed} (each with {@code
   * organization_membership.updated}); the Keycloak users stay; no {@code dsync.user.deleted} or
   * {@code dsync.group.*} events (D-101).
   */
  public void delete(String id) {
    String orgId = id == null ? null : orgIdForId(id);
    Directory dir = new Directory(ctx);
    OrganizationModel o = orgId == null ? null : dir.orgs().getOrganizationById(ctx.realm, orgId);
    if (o == null) throw io.phasetwo.keycloak.workos.util.WorkOSException.notFound("Directory", id);
    ComponentModel c = ensure(orgId);
    new Dsync(ctx).deleted(o, c);
    Members members = new Members(ctx);
    for (String userId :
        ctx.em
            .createQuery(
                "select distinct d.userId from WosDirectoryUserEntity d where d.realmId = :r and d.orgId = :o",
                String.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("o", orgId)
            .getResultList()) {
      org.keycloak.models.UserModel u = ctx.session.users().getUserById(ctx.realm, userId);
      if (u != null) members.unmanage(o, u);
    }
    new Cleanup(ctx).directoryRemoved(orgId);
    ctx.realm.removeComponent(component(orgId));
    log.debugf("Directory %s of organization %s in %s deleted", id, orgId, ctx.realm.getName());
  }

  /** The realm's organization SCIM components (Keycloak's cached copies). */
  private List<ComponentModel> components() {
    return ctx.realm
        .getComponentsStream()
        .filter(c -> PROVIDER_ID.equals(c.getProviderId()))
        .toList();
  }

  private static long time(String iso) {
    try {
      return iso == null ? 0 : Instant.parse(iso).toEpochMilli();
    } catch (Exception e) {
      return 0;
    }
  }

  /** The admin UI's view: the directory, its last request and its two endpoint URLs. */
  public Map<String, Object> view(OrganizationModel o) {
    Map<String, Object> j = json(o);
    if (j == null) return null;
    ComponentModel c = component(o.getId());
    j.put("last_request_at", c.get(LAST_REQUEST_AT));
    j.put("enabled", c.get(P2_ENABLED, true));
    j.put("scim_url", ctx.origin() + "/scim/v2.0/" + j.get("external_key"));
    j.put("phasetwo_scim_url", ctx.realmUrl() + "/scim/v2/organizations/" + o.getId());
    j.put("email_as_username", c.get(P2_EMAIL_AS_USERNAME, false));
    j.put("link_idp", c.get(P2_LINK_IDP, false));
    j.put("adopt_federated_users", c.get(P2_ADOPT_FEDERATED_USERS, false));
    j.put("manage_all_users", c.get(P2_MANAGE_ALL_USERS, false));
    j.put("custom_attributes", customAttributes(c.get(CUSTOM_ATTRIBUTES)));
    j.put(
        "user_count",
        ctx.em
            .createQuery(
                "select count(d) from WosDirectoryUserEntity d where d.realmId = :r and d.orgId = :o"
                    + " and d.state in :s",
                Long.class)
            .setParameter("r", ctx.realm.getId())
            .setParameter("o", o.getId())
            .setParameter("s", List.of(DirectoryUsers.ACTIVE, DirectoryUsers.INACTIVE))
            .getSingleResult());
    j.put("group_count", new DirectoryGroups(ctx).count(o.getId(), null, null, null));
    return j;
  }

  /** The admin UI's switches of {@link #update}, with Phase Two's component key of each. */
  public static final Map<String, String> SWITCHES =
      Map.of(
          "enabled", P2_ENABLED,
          "email_as_username", P2_EMAIL_AS_USERNAME,
          "link_idp", P2_LINK_IDP,
          "adopt_federated_users", P2_ADOPT_FEDERATED_USERS,
          "manage_all_users", P2_MANAGE_ALL_USERS);

  /**
   * Changes a directory from the admin UI (plan §8.1, Settings and Attributes tabs): {@code name}
   * and {@code type} (a change moves {@code updated_at}, as on WorkOS), Phase Two's switches of
   * {@link #SWITCHES}, and {@code custom_attributes}, the directory's mapping overrides ({@code
   * null} or an empty list for none). The values are checked by the caller, except the overrides,
   * which {@link DirectoryUserFields#parse} checks. Stored custom attributes of existing directory
   * users follow on their next SCIM write. Null when the organization has no directory.
   *
   * @throws IllegalArgumentException for overrides that do not parse
   */
  public Map<String, Object> update(OrganizationModel o, Map<String, Object> changes) {
    ComponentModel c = ensure(o.getId());
    if (c == null) return null;
    boolean touched = false;
    for (String k : List.of("name", "type")) {
      if (!changes.containsKey(k)) continue;
      String v = ((String) changes.get(k)).trim();
      String key = "name".equals(k) ? NAME : TYPE;
      if (!v.equals(c.get(key))) {
        c.put(key, v);
        touched = true;
      }
    }
    if (touched) c.put(UPDATED_AT, Json.iso(ctx.now()));
    SWITCHES.forEach(
        (field, key) -> {
          if (changes.containsKey(field)) c.put(key, String.valueOf(changes.get(field)));
        });
    if (changes.containsKey("custom_attributes")) {
      Object v = changes.get("custom_attributes");
      String json = v == null ? null : Json.write(v);
      DirectoryUserFields.parse(json, true);
      if (v == null || (v instanceof List<?> l && l.isEmpty()))
        c.getConfig().remove(CUSTOM_ATTRIBUTES);
      else c.put(CUSTOM_ATTRIBUTES, json);
    }
    ctx.realm.updateComponent(c);
    log.debugf(
        "Directory %s of organization %s in %s changed", c.get(ID), o.getId(), ctx.realm.getName());
    return view(o);
  }

  /** A directory's stored overrides as a list ({@code []} for none or for a value that no longer parses). */
  private static Object customAttributes(String json) {
    if (json == null || json.isBlank()) return List.of();
    try {
      return Json.MAPPER.readValue(json, List.class);
    } catch (Exception e) {
      return List.of();
    }
  }

  /** Gives a component without TwerkOS's keys a directory id, key, name, type, state and times. */
  boolean fill(ComponentModel c, String orgId, long now) {
    Directory dir = new Directory(ctx);
    if (c.get(ID) != null && c.get(EXTERNAL_KEY) != null) {
      // indexed when filled; again here for a component that arrived some other way
      dir.indexId(ID_KIND, orgId, c.get(ID));
      dir.indexId(KEY_KIND, orgId, c.get(EXTERNAL_KEY));
      return false;
    }
    OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, orgId);
    String id = c.get(ID) != null ? c.get(ID) : Ids.id("directory");
    String key = c.get(EXTERNAL_KEY) != null ? c.get(EXTERNAL_KEY) : newExternalKey();
    // a configuration removed and made again: its old id and key no longer name it
    dir.reindex(ID_KIND, orgId, id);
    dir.reindex(KEY_KIND, orgId, key);
    c.put(ID, id);
    c.put(EXTERNAL_KEY, key);
    if (c.get(NAME) == null) c.put(NAME, o != null ? dir.orgName(o) : orgId);
    if (c.get(TYPE) == null) c.put(TYPE, GENERIC);
    if (c.get(STATE) == null) c.put(STATE, hasCredential(c) ? VALIDATING : UNLINKED);
    String t = Json.iso(now);
    if (c.get(CREATED_AT) == null) c.put(CREATED_AT, t);
    if (c.get(UPDATED_AT) == null) c.put(UPDATED_AT, t);
    return true;
  }

  enum Change {
    NONE,
    TOUCHED,
    TYPED,
    LINKED
  }

  /** The changes one authenticated request makes to a filled component (no I/O; unit-tested). */
  static Change observe(ComponentModel c, String userAgent, boolean write, long now) {
    Change ch = Change.NONE;
    String t = Json.iso(now);
    if (!LINKED.equals(c.get(STATE))) {
      if (GENERIC.equals(c.get(TYPE))
          && userAgent != null
          && userAgent.startsWith(OKTA_USER_AGENT)) {
        c.put(TYPE, OKTA);
        c.put(UPDATED_AT, t);
        ch = Change.TYPED;
      }
      if (write) {
        c.put(STATE, LINKED);
        c.put(UPDATED_AT, t);
        ch = Change.LINKED;
      }
    }
    if (stale(c.get(LAST_REQUEST_AT), now)) {
      c.put(LAST_REQUEST_AT, t);
      if (ch == Change.NONE) ch = Change.TOUCHED;
    }
    return ch;
  }

  static boolean stale(String lastRequestAt, long now) {
    if (lastRequestAt == null) return true;
    try {
      return now - Instant.parse(lastRequestAt).toEpochMilli() >= LAST_REQUEST_EVERY_MS;
    } catch (Exception e) {
      return true;
    }
  }

  /** Whether the organization has a directory that nothing can authenticate to yet (D-88). */
  public boolean withoutCredential(String orgId) {
    ComponentModel c = component(orgId);
    return c != null && !hasCredential(c);
  }

  /** Whether the directory can be authenticated to: a TwerkOS token, or one of Phase Two's. */
  static boolean hasCredential(ComponentModel c) {
    return hasTokens(c) || hasPhaseTwoCredential(c);
  }

  /** A migrated directory's SCIM URL on WorkOS, or null (a directory made in TwerkOS). */
  public String workosScimUrl(String orgId) {
    ComponentModel c = component(orgId);
    return c == null ? null : c.get(WORKOS_SCIM_URL);
  }

  /** How many TwerkOS tokens the organization's directory has. */
  public int tokenCount(String orgId) {
    ComponentModel c = component(orgId);
    return c == null ? 0 : c.getConfig().getOrDefault(TOKEN, List.of()).size();
  }

  /** Whether the organization's directory has a TwerkOS token. */
  public boolean hasTokens(String orgId) {
    ComponentModel c = component(orgId);
    return c != null && hasTokens(c);
  }

  static boolean hasTokens(ComponentModel c) {
    return !c.getConfig().getOrDefault(TOKEN, List.of()).isEmpty();
  }

  /** Whether Phase Two's own check (Metatavu's) has something to check a request against. */
  public boolean hasPhaseTwoCredential(String orgId) {
    ComponentModel c = component(orgId);
    return c != null && hasPhaseTwoCredential(c);
  }

  static boolean hasPhaseTwoCredential(ComponentModel c) {
    if ("KEYCLOAK".equals(c.get(P2_AUTH_MODE))) return true;
    return "EXTERNAL".equals(c.get(P2_AUTH_MODE))
        && (notBlank(c.get(P2_SHARED_SECRET))
            || notBlank(c.get(P2_JWKS_URI))
            || notBlank(c.get(P2_BASIC_PASSWORD)));
  }

  // tokens (plan §5.5)

  /** A token just made: its JSON as the admin UI shows it, and the bearer value, shown only once. */
  public record GeneratedToken(Map<String, Object> json, String value) {}

  /** Thrown when a directory already has {@link #TOKEN_LIMIT} tokens. */
  public static final class TokenLimitException extends RuntimeException {
    public TokenLimitException() {
      super("A directory has two tokens at most: revoke one first");
    }
  }

  /**
   * Makes a bearer token for the organization's directory and stores only its Argon2id hash. A
   * directory that was {@code unlinked} becomes {@code validating}, as on WorkOS (Phase 0.2). Null
   * when the organization has no directory.
   *
   * @throws TokenLimitException when it already has {@link #TOKEN_LIMIT}
   */
  public GeneratedToken generateToken(String orgId) {
    return addToken(orgId, TOKEN_PREFIX + Ids.base62(TOKEN_LENGTH), GENERATED);
  }

  /** Stores a bearer token learned elsewhere ({@code entered} or {@code workos}, plan §7.3). */
  public GeneratedToken addToken(String orgId, String value, String source) {
    ComponentModel cached = component(orgId);
    if (cached == null) return null;
    ComponentModel c = new ComponentModel(cached);
    long now = ctx.now();
    fill(c, orgId, now);
    List<String> stored = new ArrayList<>(c.getConfig().getOrDefault(TOKEN, List.of()));
    if (stored.size() >= TOKEN_LIMIT) throw new TokenLimitException();
    String t = Json.iso(now);
    Map<String, Object> token = new LinkedHashMap<>();
    token.put("id", Ids.id("directory_token"));
    // keycloak-orgs 0.210: the encoder Phase Two hashes its own SCIM secrets with
    token.put("hash", Argon2idEncoder.encode(value));
    token.put("suffix", value.substring(Math.max(0, value.length() - SUFFIX_LENGTH)));
    token.put("created_at", t);
    token.put("source", source);
    stored.add(Json.write(token));
    c.getConfig().put(TOKEN, stored);
    if (UNLINKED.equals(c.get(STATE))) c.put(STATE, VALIDATING);
    c.put(UPDATED_AT, t);
    ctx.realm.updateComponent(c);
    log.debugf(
        "Token %s made for directory %s in %s (%s)",
        token.get("id"), c.get(ID), ctx.realm.getName(), source);
    Map<String, Object> json = tokenJson(c, token);
    new Dsync(ctx).token(Dsync.TOKEN_CREATED, orgId, json);
    return new GeneratedToken(json, value);
  }

  /** The directory's tokens as the admin UI shows them (no hash), oldest first. */
  public List<Map<String, Object>> tokens(String orgId) {
    ComponentModel c = ensure(orgId);
    if (c == null) return null;
    return storedTokens(c).stream().map(t -> tokenJson(c, t)).toList();
  }

  /**
   * Removes one token by its {@code directory_token_…} id, with {@code dsync.token.revoked}; false
   * when there is none.
   */
  public boolean revokeToken(String orgId, String tokenId) {
    ComponentModel cached = component(orgId);
    if (cached == null) return false;
    Map<String, Object> revoked =
        storedTokens(cached).stream()
            .filter(t -> tokenId.equals(t.get("id")))
            .findFirst()
            .orElse(null);
    if (revoked == null) return false;
    List<String> stored = cached.getConfig().getOrDefault(TOKEN, List.of());
    List<String> kept =
        stored.stream().filter(s -> !tokenId.equals(Json.read(s).get("id"))).toList();
    ComponentModel c = new ComponentModel(cached);
    if (kept.isEmpty()) c.getConfig().remove(TOKEN);
    else c.getConfig().put(TOKEN, new ArrayList<>(kept));
    c.put(UPDATED_AT, Json.iso(ctx.now()));
    ctx.realm.updateComponent(c);
    log.debugf("Token %s of directory %s in %s revoked", tokenId, c.get(ID), ctx.realm.getName());
    new Dsync(ctx).token(Dsync.TOKEN_REVOKED, orgId, tokenJson(c, revoked));
    return true;
  }

  /**
   * Whether the bearer value matches one of the directory's TwerkOS tokens. keycloak-scim-server
   * 1.10.0.2: checked with Metatavu's own verifier for Phase Two's shared secret, so a token and
   * that secret are compared the same way.
   */
  public boolean tokenMatches(String orgId, String value) {
    return tokenSource(orgId, value) != null;
  }

  /**
   * The {@code source} of the directory's TwerkOS token the bearer value matches ({@code
   * generated}, {@code entered} or {@code workos}), or null when it matches none.
   */
  public String tokenSource(String orgId, String value) {
    ComponentModel c = component(orgId);
    if (c == null || value == null || value.isEmpty()) return null;
    for (Map<String, Object> t : storedTokens(c)) {
      if (!(t.get("hash") instanceof String hash)) continue;
      try {
        if (new ExternalSharedSecretVerifier(ctx.session, hash).verify(value))
          return t.get("source") instanceof String s ? s : GENERATED;
      } catch (RuntimeException e) {
        log.warnf("Token %s of directory %s has an unreadable hash", t.get("id"), c.get(ID));
      }
    }
    return null;
  }

  private static List<Map<String, Object>> storedTokens(ComponentModel c) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (String s : c.getConfig().getOrDefault(TOKEN, List.of())) {
      try {
        out.add(Json.read(s));
      } catch (IllegalArgumentException e) {
        log.warnf("Directory %s has a token that is not JSON", c.get(ID));
      }
    }
    return out;
  }

  /** WorkOS's {@code directory_token} (as in {@code dsync.token.created}) plus its source. */
  private Map<String, Object> tokenJson(ComponentModel c, Map<String, Object> t) {
    OrganizationModel o = new Directory(ctx).orgs().getOrganizationById(ctx.realm, c.getId());
    return Json.obj()
        .with("object", "directory_token")
        .with("id", t.get("id"))
        .with("directory_id", c.get(ID))
        .with("organization_id", o == null ? null : new Directory(ctx).orgId(o))
        .with("token_suffix", t.get("suffix"))
        .with("source", t.get("source"))
        .with("created_at", t.get("created_at"));
  }

  /**
   * The state the API shows: the stored one, or {@code unlinked} while Phase Two's {@code ENABLED}
   * is false (plan §5.5).
   */
  public static String state(ComponentModel c) {
    if (!c.get(P2_ENABLED, true)) return UNLINKED;
    String s = c.get(STATE);
    return s != null ? s : hasCredential(c) ? VALIDATING : UNLINKED;
  }

  /** 16 random alphanumeric characters, as WorkOS mints a directory's {@code external_key}. */
  public static String newExternalKey() {
    return Ids.base62(16);
  }

  private static boolean notBlank(String s) {
    return s != null && !s.isBlank();
  }
}
