package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.representation.ApplicationRepresentation;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.RedirectRules;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.keycloak.models.ClientModel;

/**
 * Applications as the admin UI edits them (implementation spec §7): name, redirect and sign-out
 * URIs with their defaults and the UI-D10 rules, the initiate login URI, the application's own
 * sign-up, invitation and password-reset pages, its session lifetimes (Keycloak client attributes
 * the extension's issuer reads first) and its CORS origins (the client's web origins).
 */
public final class Applications {
  public static final String CREATED_ATTR = "workos.created_at";

  private final Ctx ctx;
  private final Clients clients;

  public Applications(Ctx ctx) {
    this.ctx = ctx;
    this.clients = new Clients(ctx);
  }

  public ClientModel require(String clientId) {
    ClientModel c = clients.find(clientId);
    if (c == null) throw WorkOSException.notFound("Application", clientId);
    return c;
  }

  private String defaultClientId() {
    ClientModel d = new Invitations(ctx).defaultApplication();
    return d == null ? null : d.getClientId();
  }

  public List<Map<String, Object>> list(String search) {
    String q = search == null ? "" : search.trim().toLowerCase();
    return ctx.realm
        .getClientsStream()
        .filter(c -> c.isEnabled() && "true".equals(c.getAttribute(Clients.APP_ATTR)))
        .filter(
            c ->
                q.isEmpty()
                    || c.getClientId().toLowerCase().contains(q)
                    || (c.getName() != null && c.getName().toLowerCase().contains(q)))
        .sorted(Comparator.comparing(ClientModel::getClientId))
        .map(this::json)
        .toList();
  }

  private static List<Map<String, Object>> uris(List<String> all, String def) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (String u : all) out.add(Json.obj().with("uri", u).with("default", u.equals(def)));
    return out;
  }

  public Map<String, Object> json(ClientModel c) {
    Long max = Clients.seconds(c, Clients.SESSION_MAX_LIFESPAN);
    Long token = Clients.seconds(c, Clients.ACCESS_TOKEN_LIFESPAN);
    Long idle = Clients.seconds(c, Clients.SESSION_IDLE_TIMEOUT);
    Tokens tokens = new Tokens(ctx);
    String envMax = ctx.realm.getAttribute(WorkOS.CONFIG_SESSION_MAX_SECONDS);
    return Json.obj()
        .with("object", "application")
        .with("client_id", c.getClientId())
        .with("name", c.getName() == null ? c.getClientId() : c.getName())
        .with("default", c.getClientId().equals(defaultClientId()))
        .with("created_at", c.getAttribute(CREATED_ATTR))
        .with("redirect_uris", uris(clients.redirectUris(c), clients.defaultRedirect(c)))
        .with("logout_uris", uris(clients.logoutUris(c), clients.defaultLogout(c)))
        .with("initiate_login_uri", c.getAttribute(Clients.INITIATE_LOGIN_ATTR))
        .with("signup_url", c.getAttribute(Clients.SIGNUP_URL_ATTR))
        .with("invitation_url", c.getAttribute(Clients.INVITATION_URL_ATTR))
        .with("password_reset_url", c.getAttribute(Clients.PASSWORD_RESET_URL_ATTR))
        .with(
            "sessions",
            Json.obj()
                .with("max_session_seconds", max)
                .with("access_token_seconds", token)
                .with("idle_timeout_seconds", idle)
                .with(
                    "environment_max_session_seconds",
                    envMax == null
                        ? Sessions.DEFAULT_MAX_SESSION_MS / 1000
                        : Long.parseLong(envMax))
                .with("environment_access_token_seconds", tokens.lifetimeSeconds()))
        .with("cors_origins", new ArrayList<>(c.getWebOrigins()).stream().sorted().toList())
        .with(
            "rules",
            Json.obj()
                .with("production", clients.production())
                .with("wildcards", clients.wildcards()));
  }

  /** Creates an application with a name; its client ID is a new {@code client_…} ID. */
  public Map<String, Object> create(Map<String, Object> b) {
    String name = b.get("name") instanceof String s ? s.trim() : "";
    if (name.isEmpty()) throw WorkOSException.validation("name", "Enter a name");
    // the default application is the lowest client ID unless one is set: pin it, so that a new
    // application never becomes the default by sorting first
    if (ctx.realm.getAttribute(WorkOS.CONFIG_DEFAULT_CLIENT_ID) == null
        && defaultClientId() != null)
      ctx.realm.setAttribute(WorkOS.CONFIG_DEFAULT_CLIENT_ID, defaultClientId());
    ApplicationRepresentation rep =
        new Environment(ctx).putApplication(ApplicationRepresentation.builder().name(name).build());
    ClientModel c = require(rep.getClientId());
    c.setAttribute(CREATED_ATTR, Json.now());
    return json(c);
  }

  public Map<String, Object> rename(String clientId, Map<String, Object> b) {
    ClientModel c = require(clientId);
    String name = b.get("name") instanceof String s ? s.trim() : "";
    if (name.isEmpty()) throw WorkOSException.validation("name", "Enter a name");
    c.setName(name);
    return json(c);
  }

  /** The default application cannot be deleted (rename it instead). */
  public void delete(String clientId) {
    ClientModel c = require(clientId);
    if (clientId.equals(defaultClientId()))
      throw WorkOSException.coded(
          400,
          "default_application",
          "The default application cannot be deleted. Instead, rename this application to meet your needs.");
    ctx.realm.removeClient(c.getId());
  }

  private List<String[]> uriList(
      Object raw, String field, boolean required, List<String> out, String[] def) {
    List<String[]> errs = new ArrayList<>();
    boolean prod = clients.production(), wild = clients.wildcards();
    if (!(raw instanceof List<?> l)) {
      if (required) errs.add(new String[] {field, "Add at least one URI"});
      return errs;
    }
    int i = 0;
    for (Object o : l) {
      Map<?, ?> m = o instanceof Map<?, ?> x ? x : Map.of("uri", String.valueOf(o));
      String uri = m.get("uri") == null ? null : String.valueOf(m.get("uri")).trim();
      String p = RedirectRules.problem(uri, prod, wild);
      if (p != null) errs.add(new String[] {field + "." + i, message(p)});
      else if (out.contains(uri)) errs.add(new String[] {field + "." + i, "Listed twice"});
      else {
        out.add(uri);
        if (Boolean.TRUE.equals(m.get("default"))) {
          if (uri.contains("*"))
            errs.add(new String[] {field + "." + i, "A wildcard URI cannot be the default"});
          else if (def[0] != null) errs.add(new String[] {field + "." + i, "Only one default"});
          else def[0] = uri;
        }
      }
      i++;
    }
    if (required && out.isEmpty()) errs.add(new String[] {field, "Add at least one URI"});
    if (!out.isEmpty() && def[0] == null) {
      // the first URI that is not a wildcard becomes the default
      def[0] = out.stream().filter(u -> !u.contains("*")).findFirst().orElse(null);
      if (def[0] == null)
        errs.add(new String[] {field, "Add a URI without a wildcard as the default"});
    }
    return errs;
  }

  static String message(String problem) {
    return switch (problem) {
      case "https_required" -> "Production environments accept only https (or http://127.0.0.1)";
      case "wildcard_disabled" ->
          "Wildcards are disabled for production environments on this server";
      case "invalid_wildcard" -> "One * in the left-most label, not on a public suffix";
      default -> "Enter a valid URI";
    };
  }

  private String pageUrl(Map<String, Object> b, String key, List<String[]> errs) {
    Object v = b.get(key);
    if (v == null || String.valueOf(v).isBlank()) return null;
    String uri = String.valueOf(v).trim();
    String p = RedirectRules.problem(uri, clients.production(), false);
    if (p != null || uri.contains("*"))
      errs.add(new String[] {key, message(p == null ? "invalid_uri" : p)});
    return uri;
  }

  /** Saves the redirects group (422 with field errors named {@code redirect_uris.<i>} and so on). */
  public Map<String, Object> setRedirects(String clientId, Map<String, Object> b) {
    ClientModel c = require(clientId);
    List<String> redirects = new ArrayList<>(), logouts = new ArrayList<>();
    String[] rdef = {null}, ldef = {null};
    List<String[]> errs = new ArrayList<>();
    errs.addAll(uriList(b.get("redirect_uris"), "redirect_uris", true, redirects, rdef));
    errs.addAll(uriList(b.get("logout_uris"), "logout_uris", false, logouts, ldef));
    String initiate = pageUrl(b, "initiate_login_uri", errs);
    String signup = pageUrl(b, "signup_url", errs);
    String invite = pageUrl(b, "invitation_url", errs);
    String reset = pageUrl(b, "password_reset_url", errs);
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    c.setAttribute(Clients.REDIRECT_URIS_ATTR, Json.write(redirects));
    c.setAttribute(Clients.LOGOUT_URIS_ATTR, Json.write(logouts));
    set(c, Clients.REDIRECT_DEFAULT_ATTR, rdef[0]);
    set(c, Clients.LOGOUT_DEFAULT_ATTR, ldef[0]);
    set(c, Clients.INITIATE_LOGIN_ATTR, initiate);
    set(c, Clients.SIGNUP_URL_ATTR, signup);
    set(c, Clients.INVITATION_URL_ATTR, invite);
    set(c, Clients.PASSWORD_RESET_URL_ATTR, reset);
    return json(c);
  }

  private static void set(ClientModel c, String attr, String v) {
    if (v == null) c.removeAttribute(attr);
    else c.setAttribute(attr, v);
  }

  private static Long positive(Object v) {
    if (v == null) return null;
    if (v instanceof Number n) return n.longValue();
    try {
      return Long.parseLong(String.valueOf(v).trim());
    } catch (NumberFormatException e) {
      return -1L;
    }
  }

  /**
   * Saves the session lifetimes (seconds; null falls back to the environment) and CORS origins.
   * Each value is positive; the access token does not outlive the session; the inactivity timeout
   * is shorter than the session.
   */
  public Map<String, Object> setSessions(String clientId, Map<String, Object> b) {
    ClientModel c = require(clientId);
    Long max = positive(b.get("max_session_seconds"));
    Long token = positive(b.get("access_token_seconds"));
    Long idle = positive(b.get("idle_timeout_seconds"));
    List<String[]> errs = new ArrayList<>();
    if (max != null && max <= 0)
      errs.add(new String[] {"max_session_seconds", "Must be greater than 0"});
    if (token != null && token <= 0)
      errs.add(new String[] {"access_token_seconds", "Must be greater than 0"});
    if (idle != null && idle <= 0)
      errs.add(new String[] {"idle_timeout_seconds", "Must be greater than 0"});
    String envMaxS = ctx.realm.getAttribute(WorkOS.CONFIG_SESSION_MAX_SECONDS);
    long effectiveMax =
        max != null && max > 0
            ? max
            : envMaxS == null ? Sessions.DEFAULT_MAX_SESSION_MS / 1000 : Long.parseLong(envMaxS);
    if (token != null && token > effectiveMax)
      errs.add(
          new String[] {"access_token_seconds", "The access token cannot outlive the session"});
    if (idle != null && idle >= effectiveMax)
      errs.add(new String[] {"idle_timeout_seconds", "Must be shorter than the maximum session"});
    LinkedHashSet<String> origins = new LinkedHashSet<>();
    if (b.get("cors_origins") instanceof List<?> l) {
      int i = 0;
      for (Object o : l) {
        String origin = String.valueOf(o).trim().replaceAll("/+$", "");
        String p = RedirectRules.problem(origin, clients.production(), false);
        if (p != null
            || origin.contains("*")
            || origin.replaceFirst("^[a-z]+://", "").contains("/"))
          errs.add(
              new String[] {
                "cors_origins." + i, "Enter an origin such as https://app.example.com"
              });
        else origins.add(origin);
        i++;
      }
    }
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    set(c, Clients.SESSION_MAX_LIFESPAN, max == null ? null : String.valueOf(max));
    set(c, Clients.ACCESS_TOKEN_LIFESPAN, token == null ? null : String.valueOf(token));
    set(c, Clients.SESSION_IDLE_TIMEOUT, idle == null ? null : String.valueOf(idle));
    c.setWebOrigins(origins);
    return json(c);
  }
}
