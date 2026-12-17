package io.phasetwo.keycloak.workos.scim;

import fi.metatavu.keycloak.scim.server.ScimErrors;
import fi.metatavu.keycloak.scim.server.filter.ComparisonFilter;
import fi.metatavu.keycloak.scim.server.filter.ScimFilter;
import fi.metatavu.keycloak.scim.server.metadata.UserAttributes;
import fi.metatavu.keycloak.scim.server.model.PatchRequest;
import fi.metatavu.keycloak.scim.server.model.PatchRequestOperationsInner;
import fi.metatavu.keycloak.scim.server.model.User;
import fi.metatavu.keycloak.scim.server.model.UsersList;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimContext;
import fi.metatavu.keycloak.scim.server.organization.OrganizationScimServer;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.DirectoryUsers;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.util.Json;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.keycloak.component.ComponentModel;
import org.keycloak.models.UserModel;

/**
 * SCIM user writes (Directory Sync plan §5.3.2, §5.3.3, D-93). {@code RAW} is the IdP's view of the
 * user: the body of a create or PUT, or the stored view with a PATCH applied by {@link ScimPatch}.
 * Phase Two's server (Metatavu's user code) sees only what it stores on the Keycloak user, and never
 * {@code active}: D-3 keeps the Keycloak user enabled (P2.7b deletes or deactivates the directory
 * user instead). {@code externalId}, which Metatavu does not store, is TwerkOS's: its filter is
 * answered from {@code IDP_ID}, it is unique per directory, and an {@code azure scim v2.0}
 * directory refuses one that is not a GUID, as WorkOS does.
 */
final class ScimUsers {
  /** WorkOS's answer to an Entra ID create without an object ID ({@code entra-to-workos.json}). */
  static final String AZURE_GUID_DETAIL =
      "externalId must be a Microsoft Entra object ID (a GUID) for Azure SCIM v2.0 directories.";

  static final String DUPLICATE_DETAIL = "A user with this externalId already exists";

  private static final Pattern GUID =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  /** keycloak-scim-server 1.10.0.2: {@code UsersController.EMAILS_PATH}, written to the email. */
  private static final Pattern EMAILS_PATH =
      Pattern.compile("^emails(\\[[^\\]]*])?(\\.value)?$", Pattern.CASE_INSENSITIVE);

  private static final String CORE_PREFIX = ScimPatch.CORE_USER + ":";

  private final OrganizationScimServer phasetwo;
  private final UserAttributes attributes;

  /**
   * @param attributes what Metatavu stores for this context ({@code MetadataController}'s user
   *     attributes: the Keycloak user's fields and the user-profile attributes named like a SCIM
   *     path)
   */
  ScimUsers(OrganizationScimServer phasetwo, UserAttributes attributes) {
    this.phasetwo = phasetwo;
    this.attributes = attributes;
  }

  Response create(OrganizationScimContext ctx, User request) {
    Map<String, Object> raw = raw(request);
    Response refused = refuse(ctx, raw, null);
    if (refused != null) return refused;
    // D-3: SCIM never disables the Keycloak user (P2.7b keeps an inactive directory user instead)
    request.setActive(null);
    return ScimIds.created(ctx, raw, phasetwo.createUser(ctx, request));
  }

  Response update(OrganizationScimContext ctx, String userId, User request) {
    Map<String, Object> raw = raw(request);
    Response refused = refuse(ctx, raw, userId);
    if (refused != null) return refused;
    // keycloak-scim-server 1.10.0.2: a PUT writes enabled = active (absent = true); the Keycloak
    // user keeps its own (D-3)
    UserModel user = ctx.getSession().users().getUserById(ctx.getRealm(), userId);
    request.setActive(user == null ? null : user.isEnabled());
    Response r = phasetwo.updateUser(ctx, userId, request);
    if (r.getStatus() / 100 == 2) users(ctx).write(ctx.getOrganizationId(), userId, raw);
    return ScimIds.outbound(ctx, r);
  }

  Response patch(OrganizationScimContext ctx, String userId, PatchRequest request) {
    // the user must be in the directory's scope (Metatavu's check) before TwerkOS writes a row
    Response current = phasetwo.findUser(ctx, userId);
    if (current.getStatus() != 200 || !(current.getEntity() instanceof User now)) return current;
    Map<String, Object> raw;
    List<ScimPatch.Operation> ops;
    try {
      ops = ScimPatch.operations(Json.MAPPER.convertValue(request, MAP));
      raw = ScimPatch.apply(stored(ctx, userId, now), ops);
    } catch (ScimPatch.Invalid e) {
      return ScimErrors.error(Response.Status.BAD_REQUEST, e.scimType(), e.getMessage());
    }
    raw = withoutNulls(raw);
    Response refused = refuse(ctx, raw, userId);
    if (refused != null) return refused;
    PatchRequest forPhaseTwo = forPhaseTwo(request);
    Response r =
        forPhaseTwo.getOperations().isEmpty()
            ? current
            : phasetwo.patchUser(ctx, userId, forPhaseTwo);
    if (r.getStatus() / 100 == 2) users(ctx).write(ctx.getOrganizationId(), userId, raw);
    return ScimIds.outbound(ctx, r);
  }

  /**
   * {@code externalId eq "…"}, answered from {@code IDP_ID} (plan §5.3.3): keycloak-scim-server
   * 1.10.0.2 stores {@code externalId} only with a user-profile attribute, and otherwise answers
   * 500. Returns null for any other filter, which goes to Phase Two's server.
   */
  Response listByExternalId(
      OrganizationScimContext ctx, ScimFilter filter, Integer first, Integer max) {
    if (!(filter instanceof ComparisonFilter cmp)
        || cmp.operator() != ScimFilter.Operator.EQ
        || !"externalId".equalsIgnoreCase(cmp.attribute())
        || attributes.findByScimPath("externalId") != null) return null;
    List<User> found = new ArrayList<>();
    for (WosDirectoryUserEntity e : users(ctx).byIdpId(ctx.getOrganizationId(), cmp.value())) {
      Response r = phasetwo.findUser(ctx, e.getUserId());
      if (r.getStatus() == 200 && r.getEntity() instanceof User u) found.add(u);
    }
    int skip = first == null ? 0 : Math.max(0, first);
    int limit = max == null ? found.size() : Math.max(0, max);
    List<User> page = found.stream().skip(skip).limit(limit).toList();
    UsersList list = new UsersList();
    list.setTotalResults(found.size());
    list.setStartIndex(skip + 1);
    list.setItemsPerPage(page.size());
    list.setResources(new ArrayList<>(page));
    return ScimIds.outbound(ctx, Response.ok(list).build());
  }

  /**
   * The checks WorkOS makes before a write: the azure GUID rule and, for TwerkOS, one directory user
   * per {@code externalId} (D-86). Null when the write may go on.
   */
  private Response refuse(OrganizationScimContext ctx, Map<String, Object> raw, String userId) {
    if (!(raw.get("externalId") instanceof String externalId)) return null;
    ComponentModel c = new Directories(ctx(ctx)).component(ctx.getOrganizationId());
    if (c != null
        && Directories.AZURE.equals(c.get(Directories.TYPE))
        && !GUID.matcher(externalId).matches()) {
      return ScimErrors.invalidValue(AZURE_GUID_DETAIL);
    }
    if (users(ctx).idpIdTaken(ctx.getOrganizationId(), externalId, userId)) {
      return ScimErrors.conflict(DUPLICATE_DETAIL);
    }
    return null;
  }

  /**
   * The IdP's last view of the user, for a PATCH to apply to: the row's {@code RAW}, or, for a user
   * no write has described yet (D-91), what SCIM shows of it.
   */
  private Map<String, Object> stored(OrganizationScimContext ctx, String userId, User now) {
    WosDirectoryUserEntity e = users(ctx).byUser(ctx.getOrganizationId(), userId);
    if (e != null && e.getRaw() != null) return Json.read(e.getRaw());
    Map<String, Object> shown = raw(now);
    shown.remove("active");
    return shown;
  }

  /**
   * The operations Metatavu stores (plan §5.3.2): a path it has a user attribute for, other than
   * {@code active}; from a pathless operation, the keys it stores. The rest live in {@code RAW}
   * only, so Entra ID's default PATCHes ({@code title}, {@code displayName}, the enterprise
   * extension) no longer answer 400.
   */
  PatchRequest forPhaseTwo(PatchRequest request) {
    PatchRequest out = new PatchRequest();
    out.setSchemas(request.getSchemas());
    List<PatchRequestOperationsInner> ops = new ArrayList<>();
    if (request.getOperations() != null) {
      for (PatchRequestOperationsInner op : request.getOperations()) {
        if (op.getPath() == null || op.getPath().isBlank()) {
          if (!(op.getValue() instanceof Map<?, ?> value)) continue;
          Map<String, Object> kept = new LinkedHashMap<>();
          for (Map.Entry<?, ?> e : value.entrySet()) {
            String key = String.valueOf(e.getKey());
            String path = stored(key);
            if (path != null) kept.put(path, e.getValue());
            else if (e.getValue() instanceof Map<?, ?> sub) {
              // {"name": {"givenName": …}}: Metatavu knows name.givenName, not name
              for (Map.Entry<?, ?> s : sub.entrySet()) {
                String subPath = stored(key + "." + s.getKey());
                if (subPath != null) kept.put(subPath, s.getValue());
              }
            }
          }
          if (!kept.isEmpty()) ops.add(copy(op, null, kept));
          continue;
        }
        String path = stored(op.getPath().trim());
        if (path != null) ops.add(copy(op, path, op.getValue()));
      }
    }
    out.setOperations(ops);
    return out;
  }

  /** The path Metatavu knows for a SCIM path it stores, or null. */
  private String stored(String path) {
    String p = path;
    if (p.regionMatches(true, 0, CORE_PREFIX, 0, CORE_PREFIX.length())) {
      p = p.substring(CORE_PREFIX.length());
    }
    if (p.isEmpty() || p.equalsIgnoreCase("active")) return null;
    if (EMAILS_PATH.matcher(p).matches()) return p;
    for (String readOnly : List.of("id", "meta", "schemas", "groups")) {
      if (p.equalsIgnoreCase(readOnly)) return null;
    }
    return attributes.findByScimPath(p) != null ? p : null;
  }

  private static PatchRequestOperationsInner copy(
      PatchRequestOperationsInner op, String path, Object value) {
    PatchRequestOperationsInner out = new PatchRequestOperationsInner();
    out.setOp(op.getOp() == null ? null : op.getOp().toLowerCase(Locale.ROOT));
    out.setPath(path);
    out.setValue(value);
    return out;
  }

  /** A create or PUT body as {@code RAW}: read-only attributes and nulls dropped. */
  static Map<String, Object> raw(User body) {
    if (body == null) return new LinkedHashMap<>();
    return withoutNulls(ScimPatch.replacement(Json.MAPPER.convertValue(body, MAP)));
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> withoutNulls(Map<String, Object> m) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : m.entrySet()) {
      Object v = e.getValue();
      if (v == null) continue;
      if (v instanceof Map<?, ?> nested) v = withoutNulls((Map<String, Object>) nested);
      else if (v instanceof List<?> list) {
        List<Object> items = new ArrayList<>();
        for (Object item : list) {
          if (item == null) continue;
          items.add(item instanceof Map<?, ?> im ? withoutNulls((Map<String, Object>) im) : item);
        }
        v = items;
      }
      out.put(e.getKey(), v);
    }
    return out;
  }

  private static final com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>> MAP =
      new com.fasterxml.jackson.core.type.TypeReference<>() {};

  private static Ctx ctx(OrganizationScimContext ctx) {
    return new Ctx(ctx.getSession(), ctx.getRealm());
  }

  private static DirectoryUsers users(OrganizationScimContext ctx) {
    return new DirectoryUsers(ctx(ctx));
  }
}
