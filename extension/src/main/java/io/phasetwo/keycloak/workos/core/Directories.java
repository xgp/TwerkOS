package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.component.ComponentModel;

/**
 * Directory Sync's directories (plan §5.5). A directory is the organization's SCIM {@link
 * ComponentModel} (keycloak-orgs 0.211: one per organization, id equal to the organization ID,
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
  /** keycloak-orgs 0.211: {@code DefaultScimConfigurationProvider}'s component provider id. */
  public static final String PROVIDER_ID = "Organization SCIM";

  public static final String ID = "workos.directory.id";
  public static final String EXTERNAL_KEY = "workos.directory.external_key";
  public static final String NAME = "workos.directory.name";
  public static final String TYPE = "workos.directory.type";
  public static final String STATE = "workos.directory.state";
  public static final String CREATED_AT = "workos.directory.created_at";
  public static final String UPDATED_AT = "workos.directory.updated_at";
  public static final String LAST_REQUEST_AT = "workos.directory.last_request_at";

  /** TwerkOS's own tokens (P2.3); here only to tell whether a directory has a credential. */
  public static final String TOKEN = "workos.directory.token";

  /** keycloak-orgs 0.211: {@code ComponentScimConfig}'s keys. */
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

  /** keycloak-orgs 0.211: {@code DefaultScimConfigurationProvider}'s component provider type. */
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
   * the component only when something changed. Returns true when this request linked it (P2.9
   * emits {@code dsync.activated} there).
   */
  public boolean seen(String orgId, String userAgent, boolean write) {
    ComponentModel cached = component(orgId);
    if (cached == null) return false;
    ComponentModel c = new ComponentModel(cached);
    long now = ctx.now();
    boolean changed = fill(c, orgId, now);
    Change ch = observe(c, userAgent, write, now);
    if (changed || ch != Change.NONE) {
      ctx.realm.updateComponent(c);
      log.debugf(
          "Directory %s of organization %s in %s: %s",
          c.get(ID), orgId, ctx.realm.getName(), changed ? "filled" : ch);
    }
    return ch == Change.LINKED;
  }

  /**
   * Makes the organization's directory in TwerkOS (plan §5.5): the SCIM component as keycloak-orgs
   * 0.211's {@code DefaultScimConfigurationProvider} makes it, with Phase Two's settings for a
   * WorkOS directory and TwerkOS's keys, state {@code unlinked} and no token. Null when the
   * organization already has a SCIM configuration (the caller answers 409). {@code name} blank
   * means the organization's name; {@code type} is one of {@link #TYPES}.
   */
  public ComponentModel create(OrganizationModel o, String name, String type) {
    String orgId = o.getId();
    if (ctx.realm.getComponent(orgId) != null) return null;
    ComponentModel c = new ComponentModel();
    // keycloak-orgs 0.211: the component's id is the organization's, its parent the realm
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
    c.put(STATE, UNLINKED);
    fill(c, orgId, ctx.now());
    ctx.realm.addComponentModel(c);
    log.debugf(
        "Directory %s made for organization %s in %s", c.get(ID), orgId, ctx.realm.getName());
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
    if (c == null) return null;
    return Json.obj()
        .with("object", "directory")
        .with("id", c.get(ID))
        .with("organization_id", new Directory(ctx).orgId(o))
        .with("name", c.get(NAME))
        .with("external_key", c.get(EXTERNAL_KEY))
        .with("type", c.get(TYPE))
        .with("state", state(c))
        .with("created_at", c.get(CREATED_AT))
        .with("updated_at", c.get(UPDATED_AT));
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
    return j;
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
    if (!c.getConfig().getOrDefault(TOKEN, List.of()).isEmpty()) return true;
    if ("KEYCLOAK".equals(c.get(P2_AUTH_MODE))) return true;
    return "EXTERNAL".equals(c.get(P2_AUTH_MODE))
        && (notBlank(c.get(P2_SHARED_SECRET))
            || notBlank(c.get(P2_JWKS_URI))
            || notBlank(c.get(P2_BASIC_PASSWORD)));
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
