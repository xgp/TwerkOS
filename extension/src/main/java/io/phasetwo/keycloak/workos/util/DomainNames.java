package io.phasetwo.keycloak.workos.util;

import com.google.common.net.InternetDomainName;
import java.util.Set;

/**
 * Validation of an organization domain added from the admin UI (implementation spec §5.1): a
 * hostname, under a public suffix but not a suffix itself, not on a reserved top-level domain, and
 * not a consumer mail domain. The WorkOS API keeps its own, captured, rules.
 */
public final class DomainNames {
  private DomainNames() {}

  /** Mail domains anyone can have an address at; an organization cannot claim them. */
  public static final Set<String> CONSUMER =
      Set.of(
          "gmail.com",
          "googlemail.com",
          "yahoo.com",
          "ymail.com",
          "hotmail.com",
          "outlook.com",
          "live.com",
          "msn.com",
          "icloud.com",
          "me.com",
          "mac.com",
          "aol.com",
          "proton.me",
          "protonmail.com",
          "pm.me",
          "gmx.com",
          "gmx.net",
          "gmx.de",
          "web.de",
          "mail.com",
          "yandex.com",
          "yandex.ru",
          "mail.ru",
          "qq.com",
          "163.com",
          "126.com",
          "zoho.com",
          "fastmail.com",
          "hey.com",
          "tutanota.com");

  /** Top-level domains reserved by RFC 2606 and RFC 6761, which no organization can own. */
  public static final Set<String> RESERVED_TLDS =
      Set.of("example", "test", "invalid", "localhost", "local", "internal", "onion", "home.arpa");

  private static final String LABELS =
      "(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]";

  /** The domain in canonical form: trimmed, lower case, no trailing dot. */
  public static String normalize(String d) {
    if (d == null) return null;
    String s = d.trim().toLowerCase();
    return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
  }

  /**
   * Why the domain cannot be added, as {@code invalid_domain}, {@code reserved_domain},
   * {@code public_suffix} or {@code consumer_domain}; null when it can.
   */
  public static String problem(String raw) {
    String d = normalize(raw);
    if (d == null || d.isEmpty() || !d.matches(LABELS)) return "invalid_domain";
    for (String tld : RESERVED_TLDS)
      if (d.equals(tld) || d.endsWith("." + tld)) return "reserved_domain";
    InternetDomainName n;
    try {
      n = InternetDomainName.from(d);
    } catch (IllegalArgumentException e) {
      return "invalid_domain";
    }
    if (n.isPublicSuffix() || !n.isUnderPublicSuffix()) return "public_suffix";
    if (CONSUMER.contains(d)) return "consumer_domain";
    return null;
  }

  /** The message the admin UI shows under the field. */
  public static String message(String problem) {
    return switch (problem) {
      case "reserved_domain" -> "Reserved domains such as .example and .test cannot be added";
      case "public_suffix" -> "Enter a domain an organization can own, not a public suffix";
      case "consumer_domain" -> "Consumer email domains cannot be added to an organization";
      default -> "Invalid domain";
    };
  }
}
