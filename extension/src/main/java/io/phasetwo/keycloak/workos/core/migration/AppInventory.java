package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.ApiKeys;
import io.phasetwo.keycloak.workos.core.Clients;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosApiKeyEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationAppEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookEndpointEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.keycloak.models.ClientModel;

/**
 * The applications inventory (plan Phase 6): every integration that talks to WorkOS today, and what
 * each must change. Derived entries: each application (client ID), each imported webhook endpoint,
 * one "Events API consumers" entry; and entries the operator adds. Each entry's checklist is
 * computed from the environment (API host, imported key, issuer mode, redirect URIs, webhook
 * secret, Events cursor, Connect, refresh tokens); manual items are ticked by the operator. "Last
 * seen on TwerkOS" comes only from requests TwerkOS served (plan O-6): the imported key's last use
 * and the newest session for the client ID.
 */
public final class AppInventory {
  public static final List<String> KINDS =
      List.of(
          "node_sdk",
          "python_sdk",
          "go_sdk",
          "ruby_sdk",
          "php_sdk",
          "java_sdk",
          "dotnet_sdk",
          "custom_api",
          "custom_oidc",
          "authkit_hosted",
          "workos_connect",
          "webhook_receiver",
          "events_consumer");

  private static final Set<String> SDK =
      Set.of(
          "node_sdk",
          "python_sdk",
          "go_sdk",
          "ruby_sdk",
          "php_sdk",
          "java_sdk",
          "dotnet_sdk",
          "custom_api");

  private final Ctx ctx;

  public AppInventory(Ctx ctx) {
    this.ctx = ctx;
  }

  private WosMigrationAppEntity manual(String id) {
    WosMigrationAppEntity a = ctx.em.find(WosMigrationAppEntity.class, id);
    return a != null && ctx.realm.getId().equals(a.getRealmId()) ? a : null;
  }

  private Map<String, Object> checks(String id) {
    WosMigrationAppEntity a = manual(id);
    if (a == null || a.getChecks() == null) return new LinkedHashMap<>();
    try {
      return new LinkedHashMap<>(Json.read(a.getChecks()));
    } catch (Exception e) {
      return new LinkedHashMap<>();
    }
  }

  /** Every entry with its checklist and readiness. */
  public List<Map<String, Object>> list() {
    List<Map<String, Object>> out = new ArrayList<>();
    for (ClientModel c :
        ctx.session
            .clients()
            .getClientsStream(ctx.realm)
            .filter(c -> "true".equals(c.getAttribute(Clients.APP_ATTR)))
            .toList()) {
      String id = "client:" + c.getClientId();
      WosMigrationAppEntity a = manual(id);
      String kind = a != null && a.getKind() != null ? a.getKind() : "node_sdk";
      out.add(
          entry(
              id,
              c.getName() == null ? c.getClientId() : c.getName(),
              kind,
              c.getClientId(),
              true));
    }
    for (WosWebhookEndpointEntity w :
        ctx.em
            .createQuery(
                "select w from WosWebhookEndpointEntity w where w.realmId = :r order by w.createdAt",
                WosWebhookEndpointEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList())
      out.add(entry("webhook:" + w.getId(), w.getUrl(), "webhook_receiver", null, true));
    out.add(entry("events", "Events API consumers", "events_consumer", null, true));
    for (WosMigrationAppEntity a :
        ctx.em
            .createQuery(
                "select a from WosMigrationAppEntity a where a.realmId = :r and a.name is not null order by a.createdAt",
                WosMigrationAppEntity.class)
            .setParameter("r", ctx.realm.getId())
            .getResultList())
      if (!a.getId().contains(":") && !"events".equals(a.getId()))
        out.add(entry(a.getId(), a.getName(), a.getKind(), a.getClientId(), false));
    return out;
  }

  public long count(String status) {
    return list().stream().filter(e -> status.equals(e.get("status"))).count();
  }

  private Map<String, Object> entry(
      String id, String name, String kind, String clientId, boolean derived) {
    List<Map<String, Object>> items = checklist(id, kind, clientId);
    String status = "ok";
    for (Map<String, Object> i : items) {
      Object s = i.get("status");
      if ("blocking".equals(s)) status = "blocking";
      else if ("note".equals(s) && !"blocking".equals(status)) status = "note";
    }
    return Json.obj()
        .with("object", "migration_app")
        .with("id", id)
        .with("name", name)
        .with("kind", kind)
        .with("client_id", clientId)
        .with("derived", derived)
        .with("last_seen_at", Json.iso(lastSeen(kind, clientId)))
        .with("status", status)
        .with("checks", items);
  }

  private static Map<String, Object> check(
      String id, String label, String status, boolean manual, Boolean done) {
    return Json.obj()
        .with("id", id)
        .with("label", label)
        .with("status", status)
        .with("manual", manual)
        .with("done", done);
  }

  /** The checklist of one entry, computed from the environment and the operator's ticks. */
  List<Map<String, Object>> checklist(String id, String kind, String clientId) {
    Map<String, Object> ticks = checks(id);
    WosMigrationEntity m = new Migration(ctx).row();
    boolean keyImported =
        m != null
            && Boolean.TRUE.equals(Migration.settings(m).get("accept_key"))
            && m.getSourceKeyEnc() != null
            && new ApiKeys(ctx).findByValue(new Migration(ctx).key(m)) != null;
    boolean legacyIssuer =
        WorkOS.ISSUER_MODE_LEGACY.equals(ctx.realm.getAttribute(WorkOS.CONFIG_ISSUER_MODE));
    List<Map<String, Object>> out = new ArrayList<>();
    java.util.function.BiFunction<String, String, Map<String, Object>> manual =
        (cid, label) -> {
          boolean done = Boolean.TRUE.equals(ticks.get(cid));
          return check(cid, label, done ? "ok" : "note", true, done);
        };
    if (SDK.contains(kind) || "authkit_hosted".equals(kind) || "custom_oidc".equals(kind)) {
      out.add(
          manual.apply(
              "api_host",
              "API base host: the app reaches this server (custom API domain moved, or the SDK's API hostname set)"));
      out.add(
          keyImported
              ? check("api_key", "API key: the WorkOS key is accepted here", "ok", false, null)
              : manual.apply(
                  "api_key", "API key: swap WORKOS_API_KEY for a key of this environment"));
      out.add(
          check(
              "issuer",
              legacyIssuer
                  ? "Issuer: legacy mode, tokens carry https://api.workos.com as WorkOS's did"
                  : "Issuer: tokens carry {origin}/user_management/{client_id}; an app pinned to https://api.workos.com needs WORKOS_ISSUER changed or legacy issuer mode",
              legacyIssuer ? "ok" : "note",
              false,
              null));
      if (clientId != null) {
        ClientModel c = ctx.session.clients().getClientByClientId(ctx.realm, clientId);
        String redirects = c == null ? null : c.getAttribute(Clients.REDIRECT_URIS_ATTR);
        boolean has = redirects != null && redirects.length() > 2;
        out.add(
            check(
                "redirect_uris",
                "Redirect URIs copied from the WorkOS dashboard",
                has ? "ok" : "blocking",
                false,
                null));
      }
      out.add(
          check(
              "refresh_tokens",
              "Users sign in again: WorkOS sessions and refresh tokens cannot be carried over",
              "note",
              false,
              null));
    }
    switch (kind) {
      case "workos_connect" ->
          out.add(
              check(
                  "connect",
                  "WorkOS Connect (/oauth2/* on the AuthKit domain) is not served by TwerkOS yet",
                  "blocking",
                  false,
                  null));
      case "webhook_receiver" -> {
        out.add(
            check(
                "webhook_secret",
                "Signing secret: kept from WorkOS, the receiver needs no change",
                "ok",
                false,
                null));
        out.add(
            check(
                "webhook_events",
                "Some WorkOS event types are not sent by TwerkOS (see the endpoint's notes)",
                "note",
                false,
                null));
      }
      case "events_consumer" ->
          out.add(
              manual.apply(
                  "events_cursor",
                  "Events API consumers: reset the stored cursor at cutover; event IDs start again"));
      default -> {}
    }
    return out;
  }

  private Long lastSeen(String kind, String clientId) {
    Long t = null;
    if (SDK.contains(kind) || "authkit_hosted".equals(kind) || "custom_oidc".equals(kind)) {
      WosMigrationEntity m = new Migration(ctx).row();
      if (m != null && m.getSourceKeyEnc() != null) {
        WosApiKeyEntity k = new ApiKeys(ctx).findByValue(new Migration(ctx).key(m));
        if (k != null) t = k.getLastUsedAt();
      }
    }
    if (clientId != null) {
      Long s =
          ctx.em
              .createQuery(
                  "select max(s.createdAt) from WosSessionEntity s where s.realmId = :r and s.clientId = :c",
                  Long.class)
              .setParameter("r", ctx.realm.getId())
              .setParameter("c", clientId)
              .getSingleResult();
      if (s != null && (t == null || s > t)) t = s;
    }
    return t;
  }

  /** Adds an integration by hand. */
  public Map<String, Object> add(Map<String, Object> b) {
    String name = b.get("name") instanceof String s && !s.isBlank() ? s.trim() : null;
    String kind = b.get("kind") instanceof String s ? s : null;
    if (name == null) throw new Migration.Refused("invalid_name", "name is required");
    if (!KINDS.contains(kind))
      throw new Migration.Refused("invalid_kind", "kind is one of " + String.join(", ", KINDS));
    WosMigrationAppEntity a = new WosMigrationAppEntity();
    a.setId(Ids.id("app"));
    a.setRealmId(ctx.realm.getId());
    a.setName(name.length() > 255 ? name.substring(0, 255) : name);
    a.setKind(kind);
    a.setClientId(b.get("client_id") instanceof String s && !s.isBlank() ? s.trim() : null);
    a.setChecks("{}");
    a.setCreatedAt(ctx.now());
    ctx.em.persist(a);
    ctx.em.flush();
    return find(a.getId());
  }

  public Map<String, Object> find(String id) {
    return list().stream()
        .filter(e -> id.equals(e.get("id")))
        .findFirst()
        .orElseThrow(() -> new Migration.Refused("not_found", "No integration " + id + "."));
  }

  /** Ticks manual items ({@code checks: {id: true}}) or changes a derived entry's kind. */
  public Map<String, Object> patch(String id, Map<String, Object> b) {
    find(id);
    WosMigrationAppEntity a = manual(id);
    if (a == null) {
      a = new WosMigrationAppEntity();
      a.setId(id);
      a.setRealmId(ctx.realm.getId());
      a.setChecks("{}");
      a.setCreatedAt(ctx.now());
      ctx.em.persist(a);
    }
    if (b.get("kind") instanceof String k) {
      if (!KINDS.contains(k))
        throw new Migration.Refused("invalid_kind", "kind is one of " + String.join(", ", KINDS));
      a.setKind(k);
    }
    if (b.get("checks") instanceof Map<?, ?> c) {
      Map<String, Object> ticks = checks(id);
      c.forEach((k, v) -> ticks.put(String.valueOf(k), Boolean.TRUE.equals(v)));
      a.setChecks(Json.write(ticks));
    }
    ctx.em.flush();
    return find(id);
  }
}
