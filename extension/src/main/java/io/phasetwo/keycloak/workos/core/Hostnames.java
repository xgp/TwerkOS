package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.routing.HostRealmResolver;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.keycloak.models.RealmModel;

/**
 * The hostnames an environment answers on: its primary hostname (the binding, {@code
 * _providerConfig.workos.hostname}) and any aliases (migration plan Phase 1). An alias is a
 * hostname a migrated WorkOS environment used, such as its custom API domain or the host of its
 * SSO URLs, so that apps and IdPs keep the URLs they have. The issuer host picks which of them the
 * environment names in tokens and in the URLs it hands out.
 */
public final class Hostnames {
  /** host or host:port, lower case; labels of letters, digits and hyphens. */
  private static final Pattern HOST =
      Pattern.compile(
          "^(?=.{1,253}(:|$))([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*(:[0-9]{1,5})?$");

  private final Ctx ctx;

  public Hostnames(Ctx ctx) {
    this.ctx = ctx;
  }

  public static String primary(RealmModel realm) {
    String h = realm.getAttribute(WorkOS.CONFIG_HOSTNAME);
    return h == null || h.isBlank() ? null : h.toLowerCase(Locale.ROOT);
  }

  public static List<String> aliases(RealmModel realm) {
    String v = realm.getAttribute(WorkOS.CONFIG_HOSTNAME_ALIASES);
    List<String> out = new ArrayList<>();
    if (v == null || v.isBlank()) return out;
    for (String s : v.split(",")) if (!s.isBlank()) out.add(s.trim().toLowerCase(Locale.ROOT));
    return out;
  }

  /** Every hostname the environment answers on, primary first. */
  public static List<String> all(RealmModel realm) {
    List<String> out = new ArrayList<>();
    String p = primary(realm);
    if (p == null) return out;
    out.add(p);
    out.addAll(aliases(realm));
    return out;
  }

  /** True when {@code host} (from a request URI, without port) is one of the environment's. */
  public static boolean serves(RealmModel realm, String host) {
    if (host == null) return false;
    String h = host.toLowerCase(Locale.ROOT);
    for (String n : all(realm)) if (stripPort(n).equals(h)) return true;
    return false;
  }

  /** The host the issuer and handed-out URLs use, or null for the primary origin. */
  public static String issuerHost(RealmModel realm) {
    String v = realm.getAttribute(WorkOS.CONFIG_ISSUER_HOST);
    return v == null || v.isBlank() ? null : v.toLowerCase(Locale.ROOT);
  }

  static String stripPort(String host) {
    int i = host.lastIndexOf(':');
    return i < 0 ? host : host.substring(0, i);
  }

  /** {@code {object, primary, aliases, issuer_host}}. */
  public Map<String, Object> json() {
    return Json.obj()
        .with("object", "hostnames")
        .with("primary", primary(ctx.realm))
        .with("aliases", aliases(ctx.realm))
        .with("issuer_host", issuerHost(ctx.realm));
  }

  /**
   * Replaces the aliases and the issuer host. The primary hostname is the binding and is changed
   * through {@code PUT environment}.
   *
   * @throws IllegalArgumentException for a malformed hostname, a hostname another environment
   *     answers on, or an issuer host that is not one of the environment's hostnames
   */
  public Map<String, Object> put(List<String> aliases, String issuerHost) {
    String primary = primary(ctx.realm);
    if (primary == null) throw new IllegalArgumentException("the realm is not an environment");
    Set<String> clean = new LinkedHashSet<>();
    for (String a : aliases == null ? List.<String>of() : aliases) {
      if (a == null || a.isBlank()) continue;
      String h = a.trim().toLowerCase(Locale.ROOT);
      if (!HOST.matcher(h).matches())
        throw new IllegalArgumentException("not a hostname: " + a.trim());
      if (stripPort(h).equals(stripPort(primary))) continue;
      clean.add(h);
    }
    if (clean.size() > 20) throw new IllegalArgumentException("at most 20 aliases");
    for (RealmModel r : ctx.session.realms().getRealmsStream().toList()) {
      if (r.getId().equals(ctx.realm.getId())) continue;
      for (String other : all(r))
        for (String h : clean)
          if (stripPort(other).equals(stripPort(h)))
            throw new IllegalArgumentException("hostname " + h + " is used by another environment");
    }
    String ih = issuerHost == null || issuerHost.isBlank() ? null : issuerHost.trim();
    if (ih != null) {
      ih = ih.toLowerCase(Locale.ROOT);
      if (!stripPort(ih).equals(stripPort(primary)) && !clean.contains(ih))
        throw new IllegalArgumentException("issuer_host must be the primary hostname or an alias");
      if (stripPort(ih).equals(stripPort(primary))) ih = null; // the default
    }
    if (clean.isEmpty()) ctx.realm.removeAttribute(WorkOS.CONFIG_HOSTNAME_ALIASES);
    else ctx.realm.setAttribute(WorkOS.CONFIG_HOSTNAME_ALIASES, String.join(",", clean));
    if (ih == null) ctx.realm.removeAttribute(WorkOS.CONFIG_ISSUER_HOST);
    else ctx.realm.setAttribute(WorkOS.CONFIG_ISSUER_HOST, ih);
    HostRealmResolver.reloadAfterCommit(ctx.session);
    return json();
  }

  /** True when another environment answers on {@code host}: a primary hostname may not take it. */
  public static boolean takenAsAlias(Ctx ctx, String host) {
    for (RealmModel r : ctx.session.realms().getRealmsStream().toList()) {
      if (r.getId().equals(ctx.realm.getId())) continue;
      for (String a : aliases(r))
        if (stripPort(a).equals(stripPort(host.toLowerCase()))) return true;
    }
    return false;
  }
}
