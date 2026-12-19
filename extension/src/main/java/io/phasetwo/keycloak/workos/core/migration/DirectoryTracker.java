package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directories;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.core.DirectoryGroups;
import io.phasetwo.keycloak.workos.core.DirectoryRoles;
import io.phasetwo.keycloak.workos.core.DirectoryUsers;
import io.phasetwo.keycloak.workos.core.Emails;
import io.phasetwo.keycloak.workos.core.Hostnames;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationDirectoryEntity;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.keycloak.component.ComponentModel;

/**
 * The directory migration tracker (Directory Sync plan §7.4, §7.5, D-122), as {@link SsoTracker} is
 * for SSO connections. For each directory imported from WorkOS: its SCIM URL on WorkOS and here,
 * the change its IdP admin must make, whether TwerkOS knows the IdP's token, how many imported users
 * and groups have WorkOS's SCIM ids, the message for that admin, and verification.
 *
 * <ul>
 *   <li>{@code not_started}, {@code sent}, {@code url_changed}: set by the operator ({@code sent}
 *       also by sending the message).
 *   <li>{@code verified}: the first authenticated SCIM request arrived here ({@link
 *       Directories#verified}, which also stops the live sync for it, D-118). Never set by hand: a
 *       directory the operator called verified would still be followed from WorkOS.
 * </ul>
 */
public final class DirectoryTracker {
  public static final Set<String> SETTABLE = Set.of("not_started", "sent", "url_changed");

  /** The IdP's WorkOS token is stored ({@code workos} or {@code entered}). */
  public static final String KNOWN = "known";

  /** No token stored, but the IdP's will be checked against WorkOS on its first request (D-119). */
  public static final String CHECKED_ON_FIRST_USE = "checked_on_first_use";

  /** Only tokens TwerkOS generated: the IdP needs one of them and a full sync. */
  public static final String GENERATED = "generated";

  /** No token, and the window for checking one against WorkOS is closed. */
  public static final String UNKNOWN = "unknown";

  /** §7.4's rows: what the IdP admin changes. */
  public static final String CHANGE_NONE = "none";

  public static final String CHANGE_BASE_URL = "base_url";
  public static final String CHANGE_BASE_URL_TOKEN = "base_url_new_token_full_sync";

  private final Ctx ctx;

  public DirectoryTracker(Ctx ctx) {
    this.ctx = ctx;
  }

  public WosMigrationDirectoryEntity row(String directoryId, boolean create) {
    String id = ctx.realm.getId() + "|" + directoryId;
    WosMigrationDirectoryEntity r = ctx.em.find(WosMigrationDirectoryEntity.class, id);
    if (r != null && !ctx.realm.getId().equals(r.getRealmId())) return null;
    if (r == null && create) {
      r = new WosMigrationDirectoryEntity();
      r.setId(id);
      r.setRealmId(ctx.realm.getId());
      r.setDirectoryId(directoryId);
      r.setStatus("not_started");
      r.setUpdatedAt(ctx.now());
      ctx.em.persist(r);
      ctx.em.flush();
    }
    return r;
  }

  /** A migrated directory: its organization and component. */
  public record Migrated(OrganizationModel org, ComponentModel component) {
    String id() {
      return component.get(Directories.ID);
    }
  }

  /** The environment's directories imported from WorkOS (those with a WorkOS SCIM URL). */
  private List<Migrated> migrated() {
    Directory dir = new Directory(ctx);
    List<Migrated> out = new ArrayList<>();
    ctx.realm
        .getComponentsStream()
        .filter(c -> Directories.PROVIDER_ID.equals(c.getProviderId()))
        .filter(c -> c.get(Directories.WORKOS_SCIM_URL) != null && c.get(Directories.ID) != null)
        .forEach(
            c -> {
              OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, c.getId());
              if (o != null) out.add(new Migrated(o, c));
            });
    out.sort(
        Comparator.comparing((Migrated m) -> String.valueOf(dir.orgName(m.org())))
            .thenComparing(Migrated::id));
    return out;
  }

  public Migrated require(String directoryId) {
    Directories dirs = new Directories(ctx);
    String orgId = directoryId == null ? null : dirs.orgIdForId(directoryId);
    ComponentModel c = dirs.component(orgId);
    OrganizationModel o =
        c == null ? null : new Directory(ctx).orgs().getOrganizationById(ctx.realm, orgId);
    if (o == null || c.get(Directories.WORKOS_SCIM_URL) == null)
      throw new Migration.Refused("not_found", "No migrated directory " + directoryId + ".");
    return new Migrated(o, c);
  }

  /** The migrated directories, and WorkOS's directories the import skipped (not SCIM). */
  public Map<String, Object> list() {
    List<Map<String, Object>> data = new ArrayList<>();
    for (Migrated m : migrated()) data.add(json(m));
    List<Map<String, Object>> skipped = new ArrayList<>();
    for (Map<String, Object> i : new Migration(ctx).items("skipped", "directory", 1000))
      skipped.add(Json.obj().with("id", i.get("workos_id")).with("message", i.get("message")));
    return Json.obj().with("object", "list").with("data", data).with("skipped", skipped);
  }

  /** The URL the IdP sends SCIM requests to from now on: this environment's, same segment. */
  public String newUrl(Migrated m) {
    return ctx.origin() + "/scim/v2.0/" + m.component().get(Directories.EXTERNAL_KEY);
  }

  /** The sources of the stored tokens, oldest first, without repeats. */
  private Set<String> sources(Migrated m) {
    Set<String> out = new LinkedHashSet<>();
    List<Map<String, Object>> tokens = new Directories(ctx).tokens(m.org().getId());
    if (tokens != null)
      for (Map<String, Object> t : tokens) out.add(String.valueOf(t.get("source")));
    return out;
  }

  public String tokenStatus(Migrated m) {
    Set<String> sources = sources(m);
    if (sources.contains(Directories.WORKOS) || sources.contains(Directories.ENTERED)) return KNOWN;
    if (!sources.isEmpty()) return GENERATED;
    return Migration.fallbackOpen(new Migration(ctx).row(), ctx.now())
        ? CHECKED_ON_FIRST_USE
        : UNKNOWN;
  }

  /** §7.4: what the IdP admin changes, by where WorkOS's SCIM URL is and whether the token is. */
  public String idpChange(Migrated m, String tokenStatus) {
    if (!KNOWN.equals(tokenStatus) && !CHECKED_ON_FIRST_USE.equals(tokenStatus))
      return CHANGE_BASE_URL_TOKEN;
    String host = null;
    try {
      host = URI.create(m.component().get(Directories.WORKOS_SCIM_URL)).getHost();
    } catch (IllegalArgumentException ignored) {
    }
    // a custom API domain that moves to this environment with DNS: the IdP changes nothing
    return host != null && Hostnames.serves(ctx.realm, host) ? CHANGE_NONE : CHANGE_BASE_URL;
  }

  public String status(Migrated m, WosMigrationDirectoryEntity r) {
    if (Directories.verified(m.component())) return "verified";
    return r == null || r.getStatus() == null ? "not_started" : r.getStatus();
  }

  public Map<String, Object> json(Migrated m) {
    ComponentModel c = m.component();
    String orgId = m.org().getId();
    WosMigrationDirectoryEntity r = row(m.id(), false);
    Directory dir = new Directory(ctx);
    String tokenStatus = tokenStatus(m);
    DirectoryUsers users = new DirectoryUsers(ctx);
    DirectoryGroups groups = new DirectoryGroups(ctx);
    long usersMapped = users.importedCount(orgId, DirectoryUsers.MAPPED);
    long usersUnmapped = users.importedCount(orgId, DirectoryUsers.UNMAPPED);
    long groupsMapped = groups.importedCount(orgId, DirectoryUsers.MAPPED);
    long groupsUnmapped = groups.importedCount(orgId, DirectoryUsers.UNMAPPED);
    String verifiedAt =
        r != null && r.getVerifiedAt() != null
            ? Json.iso(r.getVerifiedAt())
            : Directories.verified(c) ? c.get(Directories.LAST_REQUEST_AT) : null;
    return Json.obj()
        .with("object", "migration_directory")
        .with("id", m.id())
        .with("name", c.get(Directories.NAME))
        .with("type", c.get(Directories.TYPE))
        .with("organization_id", dir.orgId(m.org()))
        .with("organization_name", dir.orgName(m.org()))
        .with("status", status(m, r))
        .with("workos_url", c.get(Directories.WORKOS_SCIM_URL))
        .with("new_url", newUrl(m))
        .with("idp_change", idpChange(m, tokenStatus))
        .with("token_status", tokenStatus)
        .with("token_sources", new ArrayList<>(sources(m)))
        .with("users_mapped", usersMapped)
        .with("users_total", usersMapped + usersUnmapped)
        .with("groups_mapped", groupsMapped)
        .with("groups_total", groupsMapped + groupsUnmapped)
        .with("mapping_running", ScimIdMapping.running(ctx.realm.getId(), orgId))
        .with("contact_email", contact(m.org(), r))
        .with("note", r == null ? null : r.getNote())
        .with("sent_at", r == null ? null : Json.iso(r.getSentAt()))
        .with("verified_at", verifiedAt);
  }

  /**
   * Plan §7.1 (D-123): the group-to-role mappings inferred from the imported memberships, for the
   * operator to confirm, and how many memberships confirming them all would change. Single
   * directory only: it reads every member's roles.
   */
  public Map<String, Object> inferredRoles(Migrated m) {
    DirectoryRoles.Inference inf = new DirectoryRoles(ctx).infer(m.org());
    List<Map<String, Object>> mappings = new ArrayList<>();
    for (DirectoryRoles.Inferred i : inf.mappings())
      mappings.add(
          Json.obj()
              .with("group_id", i.group().getId())
              .with("name", i.group().getName())
              .with("role_slug", i.role())
              .with("members", i.members()));
    return Json.obj()
        .with("mappings", mappings)
        .with("memberships_changed", inf.membershipsChanged());
  }

  /** The tracker row with the IT admin message and the inferred mappings. */
  public Map<String, Object> detail(Migrated m) {
    Map<String, Object> j = json(m);
    j.put("message", message(m));
    j.put("inferred_roles", inferredRoles(m));
    return j;
  }

  /**
   * Confirms inferred mappings ({@code group_ids}), as {@link DirectoryRoles#confirm}: answers the
   * directory's detail with {@code memberships_updated}.
   */
  public Map<String, Object> confirmRoles(String directoryId, Map<String, Object> b) {
    Migrated m = require(directoryId);
    if (!(b.get("group_ids") instanceof List<?> ids)
        || ids.isEmpty()
        || !ids.stream().allMatch(i -> i instanceof String))
      throw new Migration.Refused(
          "invalid_group_ids", "group_ids is a non-empty list of group IDs");
    int changed;
    try {
      changed =
          new DirectoryRoles(ctx).confirm(m.org(), ids.stream().map(String::valueOf).toList());
    } catch (IllegalArgumentException e) {
      throw new Migration.Refused("not_inferred", e.getMessage());
    }
    Map<String, Object> j = detail(m);
    j.put("memberships_updated", changed);
    return j;
  }

  private String contact(OrganizationModel o, WosMigrationDirectoryEntity r) {
    if (r != null && r.getContactEmail() != null) return r.getContactEmail();
    String v = o.getFirstAttribute(Importer.IT_CONTACTS_ATTR);
    return v == null || v.isBlank() ? null : v.split(",")[0].trim();
  }

  /** Sets the status, the contact or the note of a directory. */
  public Map<String, Object> patch(String directoryId, Map<String, Object> b) {
    Migrated m = require(directoryId);
    WosMigrationDirectoryEntity r = row(m.id(), true);
    if (b.containsKey("status")) {
      if (!(b.get("status") instanceof String s) || !SETTABLE.contains(s))
        throw new Migration.Refused(
            "invalid_status",
            "status is one of "
                + String.join(", ", new java.util.TreeSet<>(SETTABLE))
                + "; verified comes from the IdP's first request here");
      r.setStatus(s);
    }
    if (b.containsKey("contact_email")) {
      Object e = b.get("contact_email");
      if (e != null && !(e instanceof String es && es.contains("@")))
        throw new Migration.Refused("invalid_email", "contact_email is an email address");
      r.setContactEmail(e == null ? null : ((String) e).trim());
    }
    if (b.containsKey("note")) {
      Object n = b.get("note");
      String s = n == null ? null : String.valueOf(n);
      r.setNote(s == null ? null : s.substring(0, Math.min(1000, s.length())));
    }
    r.setUpdatedAt(ctx.now());
    return json(m);
  }

  /**
   * The message for the directory's IdP admin: the new URL and what happens to the token. Nothing
   * secret: a token TwerkOS generated goes through the operator's usual secure channel, never this
   * message.
   */
  public String message(Migrated m) {
    Directory dir = new Directory(ctx);
    String org = dir.orgName(m.org());
    String type = String.valueOf(m.component().get(Directories.TYPE)).toLowerCase(Locale.ROOT);
    String tokenStatus = tokenStatus(m);
    String change = idpChange(m, tokenStatus);
    String url = newUrl(m);
    StringBuilder sb = new StringBuilder();
    sb.append("Hello,\n\n")
        .append("We are moving the user provisioning (SCIM) service behind ")
        .append(org)
        .append("'s directory. ");
    if (CHANGE_NONE.equals(change)) {
      sb.append(
          "Its SCIM URL and bearer token stay the same, so nothing changes in your identity provider. Please keep provisioning on.\n\n");
    } else if (CHANGE_BASE_URL.equals(change)) {
      sb.append("One change is needed in your identity provider, and nothing else changes.\n\n")
          .append("Replace the SCIM base URL")
          .append(type.startsWith("azure") ? " (Tenant URL)" : "")
          .append(" with:\n\n    ")
          .append(url)
          .append("\n\n")
          .append(
              "Keep the bearer token (secret token) as it is, and keep provisioning on. Users and groups are not provisioned again.\n\n");
    } else {
      sb.append("Three changes are needed in your identity provider.\n\n")
          .append("1. Replace the SCIM base URL")
          .append(type.startsWith("azure") ? " (Tenant URL)" : "")
          .append(" with:\n\n    ")
          .append(url)
          .append("\n\n")
          .append(
              "2. Replace the bearer token (secret token) with the new one we send you through our usual secure channel.\n\n")
          .append(
              "3. Run a full sync, so that the identity provider matches its users and groups again.\n\n");
    }
    if (!CHANGE_NONE.equals(change)) {
      if (type.startsWith("okta"))
        sb.append(
            "Okta: the application > Provisioning > Integration > Edit > SCIM connector base URL.\n\n");
      else if (type.startsWith("azure"))
        sb.append(
            "Microsoft Entra ID: Enterprise applications > the application > Provisioning > Admin Credentials > Tenant URL.\n\n");
    }
    sb.append("Please reply once it is done. Thank you.\n");
    return sb.toString();
  }

  /** Sends the message to the directory's contact, after the request commits. */
  public Map<String, Object> send(String directoryId) {
    Migrated m = require(directoryId);
    WosMigrationDirectoryEntity r = row(m.id(), true);
    String to = contact(m.org(), r);
    if (to == null)
      throw new Migration.Refused("no_contact", "The directory has no IT contact: add one first.");
    Emails.send(
        ctx,
        null,
        to,
        "workos-migration-sso.ftl",
        "workosMigrationDirectorySubject",
        List.of(new Directory(ctx).orgName(m.org())),
        Map.of("message", message(m)));
    r.setSentAt(ctx.now());
    if ("not_started".equals(r.getStatus()) || r.getStatus() == null) r.setStatus("sent");
    r.setUpdatedAt(ctx.now());
    return json(m);
  }

  /**
   * The first authenticated SCIM request of a migrated directory arrived here ({@code
   * Directories.seen}): verified, with its time.
   */
  public void requestArrived(String directoryId) {
    if (directoryId == null) return;
    WosMigrationDirectoryEntity r = row(directoryId, true);
    if (r == null || r.getVerifiedAt() != null) return;
    r.setStatus("verified");
    r.setVerifiedAt(ctx.now());
    r.setUpdatedAt(ctx.now());
  }

  /**
   * For the cutover checklist (§7.5): directories not verified whose IdP must change its URL (on
   * WorkOS's API host: DNS does not move them), and directories not verified whose IdP's token is
   * not stored (method 3 stops when WorkOS's directory is deleted or the window ends).
   */
  public record Pending(long notVerified, long tokenNotStored) {}

  public Pending pending() {
    long notVerified = 0, noToken = 0;
    for (Migrated m : migrated()) {
      if (Directories.verified(m.component())) continue;
      String tokenStatus = tokenStatus(m);
      if (!CHANGE_NONE.equals(idpChange(m, tokenStatus))) notVerified++;
      if (!KNOWN.equals(tokenStatus)) noToken++;
    }
    return new Pending(notVerified, noToken);
  }
}
