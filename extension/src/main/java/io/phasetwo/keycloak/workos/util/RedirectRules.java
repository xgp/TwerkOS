package io.phasetwo.keycloak.workos.util;

import com.google.common.net.InternetDomainName;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The redirect, sign-out and CORS rules of the admin UI (implementation spec UI-D10), as WorkOS
 * documents them:
 *
 * <ul>
 *   <li>staging accepts {@code http}, {@code localhost} and wildcards;
 *   <li>production accepts only {@code https}, except {@code http://127.0.0.1} and {@code [::1]} on
 *       any port (RFC 8252);
 *   <li>a wildcard is one {@code *} in the left-most host label, with an optional prefix or suffix,
 *       matching {@code [A-Za-z0-9_-]+} within that one label, never on a public suffix; a port
 *       wildcard only on loopback.
 * </ul>
 *
 * Matching never crosses a label, never follows userinfo, and compares the scheme, port, path and
 * query exactly; Keycloak's own redirect check stays exact (the bridge callback).
 */
public final class RedirectRules {
  private RedirectRules() {}

  private static final Pattern LABEL_CHARS = Pattern.compile("[A-Za-z0-9_-]+");

  public static boolean isLoopback(String host) {
    return "127.0.0.1".equals(host) || "[::1]".equals(host) || "::1".equals(host);
  }

  /**
   * Why a URI cannot be registered: {@code invalid_uri}, {@code https_required},
   * {@code wildcard_disabled}, {@code invalid_wildcard}; null when it can.
   */
  public static String problem(String raw, boolean production, boolean wildcards) {
    if (raw == null || raw.isBlank() || raw.contains(" ")) return "invalid_uri";
    String s = raw.trim();
    boolean wild = s.contains("*");
    String probe = s.replace("*", "wildcard-x");
    URI u;
    try {
      u = new URI(probe.replace(":wildcard-x", ":1"));
    } catch (Exception e) {
      return "invalid_uri";
    }
    if (u.getScheme() == null || u.getRawAuthority() == null || u.getHost() == null)
      return "invalid_uri";
    if (u.getRawUserInfo() != null || u.getRawFragment() != null) return "invalid_uri";
    String scheme = u.getScheme().toLowerCase(Locale.ROOT);
    String host = u.getHost().toLowerCase(Locale.ROOT);
    if (!scheme.equals("https") && !scheme.equals("http")) {
      // native-app schemes (com.example.app://callback) are allowed when they are not web schemes
      if (scheme.equals("javascript") || scheme.equals("data") || scheme.equals("file"))
        return "invalid_uri";
    } else if (production && scheme.equals("http") && !isLoopback(host)) return "https_required";
    if (!wild) return null;
    if (!wildcards) return "wildcard_disabled";
    if (s.indexOf('*') != s.lastIndexOf('*')) return "invalid_wildcard";
    String authority = authorityOf(s);
    int portSep = authority.lastIndexOf(':');
    boolean portWild = portSep > 0 && authority.substring(portSep + 1).equals("*");
    if (portWild) return isLoopback(host) ? null : "invalid_wildcard";
    String rawHost =
        portSep > 0 && !authority.endsWith("]") ? authority.substring(0, portSep) : authority;
    int star = rawHost.indexOf('*');
    if (star < 0) return "invalid_wildcard"; // a wildcard outside the host
    int dot = rawHost.indexOf('.');
    if (dot < 0 || star > dot) return "invalid_wildcard"; // only in the left-most label
    String rest = rawHost.substring(dot + 1).toLowerCase(Locale.ROOT);
    try {
      InternetDomainName d = InternetDomainName.from(rest);
      if (d.isPublicSuffix() || !d.isUnderPublicSuffix()) {
        if (!"localhost".equals(rest) && !rest.endsWith(".localhost")) return "invalid_wildcard";
      }
    } catch (IllegalArgumentException e) {
      return "invalid_wildcard";
    }
    return null;
  }

  /**
   * A CORS origin as it is stored (the scheme, host and port, no trailing slash, no path, no
   * wildcard), or null when {@code raw} is not one. Used by the admin UI's application settings
   * and the operator API's {@code cors_origins}.
   */
  public static String corsOrigin(String raw, boolean production) {
    if (raw == null) return null;
    String origin = raw.trim().replaceAll("/+$", "");
    if (problem(origin, production, false) != null
        || origin.contains("*")
        || origin.replaceFirst("^[a-z]+://", "").contains("/")) return null;
    return origin;
  }

  private static String authorityOf(String s) {
    int start = s.indexOf("://") + 3;
    int end = s.length();
    for (char c : new char[] {'/', '?', '#'}) {
      int i = s.indexOf(c, start);
      if (i >= 0 && i < end) end = i;
    }
    return s.substring(start, end);
  }

  /**
   * Whether {@code uri} is allowed by the registered {@code pattern}: equal, or matching its
   * wildcard when wildcards are on. Scheme, port, path and query must match exactly.
   */
  public static boolean matches(String pattern, String uri, boolean wildcards) {
    if (pattern == null || uri == null) return false;
    if (pattern.equals(uri)) return true;
    if (!wildcards || !pattern.contains("*")) return false;
    URI u;
    try {
      u = new URI(uri);
    } catch (Exception e) {
      return false;
    }
    String uAuth = u.getRawAuthority();
    if (uAuth == null || uAuth.contains("@") || u.getScheme() == null) return false;
    int ps = pattern.indexOf("://");
    if (ps < 0 || !pattern.substring(0, ps).equalsIgnoreCase(u.getScheme())) return false;
    String pAuth = authorityOf(pattern);
    String pTail = pattern.substring(ps + 3 + pAuth.length());
    String uTail =
        (u.getRawPath() == null ? "" : u.getRawPath())
            + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
    if (!pTail.equals(uTail)) return false;
    // the host and port as written: java.net.URI gives no host for labels with "_"
    int colon = uAuth.endsWith("]") ? -1 : uAuth.lastIndexOf(':');
    String uHostRaw = colon < 0 ? uAuth : uAuth.substring(0, colon);
    String uPortStr = colon < 0 ? "" : uAuth.substring(colon + 1);
    // port wildcard (loopback only)
    if (pAuth.endsWith(":*")) {
      String pHost = pAuth.substring(0, pAuth.length() - 2);
      return isLoopback(uHostRaw) && pHost.equalsIgnoreCase(uHostRaw) && uPortStr.matches("[0-9]+");
    }
    int pPort = pAuth.lastIndexOf(':');
    String pHost = pPort > 0 ? pAuth.substring(0, pPort) : pAuth;
    String pPortStr = pPort > 0 ? pAuth.substring(pPort + 1) : "";
    if (!pPortStr.equals(uPortStr)) return false;
    String uHost = uHostRaw.toLowerCase(Locale.ROOT);
    pHost = pHost.toLowerCase(Locale.ROOT);
    int dot = pHost.indexOf('.');
    String pLabel = pHost.substring(0, dot), pRest = pHost.substring(dot);
    if (!uHost.endsWith(pRest)) return false;
    String uLabel = uHost.substring(0, uHost.length() - pRest.length());
    if (uLabel.contains(".") || uLabel.contains("%")) return false; // one label only
    int star = pLabel.indexOf('*');
    String prefix = pLabel.substring(0, star), suffix = pLabel.substring(star + 1);
    if (!uLabel.startsWith(prefix) || !uLabel.endsWith(suffix)) return false;
    if (uLabel.length() < prefix.length() + suffix.length() + 1) return false;
    String middle = uLabel.substring(prefix.length(), uLabel.length() - suffix.length());
    return LABEL_CHARS.matcher(middle).matches();
  }
}
