package io.phasetwo.keycloak.workos.routing;

import jakarta.annotation.Priority;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.core.UriBuilder;
import jakarta.ws.rs.ext.Provider;
import java.net.URI;
import java.util.List;
import lombok.extern.jbosslog.JBossLog;

/**
 * Pre-matching JAX-RS filter that maps WorkOS root paths ({@code /user_management/...},
 * {@code /sso/jwks/...}, ...) onto the {@code workos} realm resource of the realm whose
 * {@code workos.hostname} attribute equals the request host.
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
          "flag_targets");

  public static final String HOST_ATTRIBUTE = "workos.hostname";
  public static final String ORIGINAL_PATH_PROPERTY = "workos.original-path";

  @Override
  public void filter(ContainerRequestContext ctx) {
    URI uri = ctx.getUriInfo().getRequestUri();
    String path = uri.getRawPath();
    if (path == null || path.length() < 2) return;
    String first = path.substring(1).split("/", 2)[0];
    if (!WORKOS_ROOTS.contains(first)) return;

    String host = uri.getHost();
    String realm = HostRealmResolver.realmNameFor(host);
    if (realm == null) {
      log.debugf("Host %s is not bound to any realm; not rewriting %s", host, path);
      return;
    }
    URI rewritten =
        UriBuilder.fromUri(uri).replacePath("/realms/" + realm + "/workos" + path).build();
    ctx.setProperty(ORIGINAL_PATH_PROPERTY, path);
    ctx.setRequestUri(rewritten);
    log.debugf("Rewrote %s %s%s -> %s", ctx.getMethod(), host, path, rewritten.getRawPath());
  }
}
