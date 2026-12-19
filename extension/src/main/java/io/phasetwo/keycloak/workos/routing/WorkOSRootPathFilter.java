package io.phasetwo.keycloak.workos.routing;

import jakarta.annotation.Priority;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.core.UriBuilder;
import jakarta.ws.rs.ext.Provider;
import java.net.URI;
import java.util.List;
import java.util.Map;
import lombok.extern.jbosslog.JBossLog;

/**
 * Pre-matching JAX-RS filter that maps WorkOS root paths ({@code /user_management/...},
 * {@code /sso/jwks/...}, ...) onto the {@code workos} realm resource of the realm whose
 * {@code workos.hostname} attribute equals the request host. Under {@code /scim} only WorkOS's SCIM
 * URL {@code /scim/v2.0/{segment}/...} is rewritten (Directory Sync plan §5.2), and idp-wizard's
 * {@code GET /realms/{realm}/orgs/config} goes to the {@code workos} resource (D-130).
 *
 * <p>Requests for any other path, or for a host that is not bound to a realm, are left untouched.
 */
@Provider
@PreMatching
@Priority(5)
@JBossLog
public class WorkOSRootPathFilter implements ContainerRequestFilter {

  /** First path segments that belong to the WorkOS API surface. */
  public static final List<String> WORKOS_ROOTS =
      List.of(
          "user_management",
          "sso",
          "organizations",
          "organization_domains",
          "connections",
          "auth",
          "api_keys",
          "portal",
          "directories",
          "directory_users",
          "directory_groups",
          "events",
          "webhook_endpoints",
          "audit_logs",
          "authorization",
          "widgets",
          "vault",
          "passwordless",
          "feature-flags",
          "sdk",
          "radar",
          "agents",
          "connect",
          "data-integrations",
          "x",
          "oauth2",
          "authkit",
          "flag_rules",
          "flag_targets",
          "scim");

  public static final String ORIGINAL_PATH_PROPERTY = "workos.original-path";

  /** WorkOS's SCIM URL: {@code /scim/v2.0/{segment}} and anything under it (plan §5.2). */
  static final String SCIM_PREFIX = "/scim/v2.0/";

  @Override
  public void filter(ContainerRequestContext ctx) {
    URI uri = ctx.getUriInfo().getRequestUri();
    String path = uri.getRawPath();
    if (path == null || path.length() < 2) return;
    if (wizardOrgsConfig(ctx, uri, path)) return;
    String first = path.substring(1).split("/", 2)[0];
    if (!WORKOS_ROOTS.contains(first)) return;
    // only /scim/v2.0/{segment}/... is WorkOS's; /scim/v2/... and the rest are not routed
    if ("scim".equals(first) && scimSegment(path) == null) return;

    String host = uri.getHost();
    String realm = HostRealmResolver.realmNameFor(host);
    if (realm == null) {
      log.debugf("Host %s is not bound to any realm; not rewriting %s", host, path);
      return;
    }
    // SCIM too goes under /workos (resource/WorkOSRoot#scim, then Metatavu's ScimResources), not to
    // Phase Two's /scim/v2/organizations/...: RESTEasy Reactive records each sub-resource locator's
    // matched URI by cutting the original path by the length of the rewritten remainder, which only
    // works when the remainder is a suffix of the original path (D-84)
    URI rewritten =
        UriBuilder.fromUri(uri).replacePath("/realms/" + realm + "/workos" + path).build();
    ctx.setProperty(ORIGINAL_PATH_PROPERTY, path);
    ctx.setRequestUri(rewritten);
    log.debugf("Rewrote %s %s%s -> %s", ctx.getMethod(), host, path, rewritten.getRawPath());
  }

  /**
   * idp-wizard's read of keycloak-orgs' configuration, {@code GET /realms/{realm}/orgs/config} on the
   * environment's hostname with a token the realm issued to {@code idp-wizard}, goes to
   * {@code /realms/{realm}/workos/orgs/config} (D-130). The token's payload is only read here, to
   * route; the route verifies it. Any other caller still reaches keycloak-orgs.
   */
  private static boolean wizardOrgsConfig(ContainerRequestContext ctx, URI uri, String path) {
    if (!"GET".equals(ctx.getMethod()) || !path.endsWith(ORGS_CONFIG)) return false;
    String realm = HostRealmResolver.realmNameFor(uri.getHost());
    if (realm == null || !path.equals("/realms/" + realm + ORGS_CONFIG)) return false;
    String auth = ctx.getHeaderString("Authorization");
    if (auth == null || !auth.regionMatches(true, 0, "Bearer ", 0, 7)) return false;
    Map<String, Object> claims = payload(auth.substring(7).trim());
    if (claims == null
        || !WIZARD_CLIENT.equals(claims.get("azp"))
        || !(claims.get("iss") instanceof String iss)
        || !iss.endsWith("/realms/" + realm)) return false;
    ctx.setProperty(ORIGINAL_PATH_PROPERTY, path);
    ctx.setRequestUri(
        UriBuilder.fromUri(uri).replacePath("/realms/" + realm + "/workos" + ORGS_CONFIG).build());
    return true;
  }

  static final String ORGS_CONFIG = "/orgs/config";
  static final String WIZARD_CLIENT = "idp-wizard";

  /** A JWT's payload, unverified, or null. */
  static Map<String, Object> payload(String jwt) {
    String[] parts = jwt.split("\\.");
    if (parts.length != 3) return null;
    try {
      return io.phasetwo.keycloak.workos.util.Json.read(
          new String(
              java.util.Base64.getUrlDecoder().decode(parts[1]),
              java.nio.charset.StandardCharsets.UTF_8));
    } catch (RuntimeException e) {
      return null;
    }
  }

  /** The segment of {@code /scim/v2.0/{segment}[/...]}, or null for any other path. */
  static String scimSegment(String path) {
    if (!path.startsWith(SCIM_PREFIX)) return null;
    String segment = path.substring(SCIM_PREFIX.length()).split("/", 2)[0];
    return segment.isEmpty() || segment.equals(".") || segment.equals("..") ? null : segment;
  }
}
