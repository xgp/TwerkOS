package io.phasetwo.keycloak.workos.policy;

import com.google.auto.service.AutoService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.policy.PasswordPolicyProvider;
import org.keycloak.policy.PasswordPolicyProviderFactory;
import org.keycloak.policy.PolicyError;

/**
 * Password policy {@code workos-pwned}: rejects passwords that appear in Have I Been Pwned's
 * breach corpus (admin UI implementation spec §4.2, owner decision §11.4).
 *
 * <p>k-anonymity: only the first five hex characters of the password's SHA-1 leave the server;
 * the range response is matched locally. The request has a two-second timeout and the policy
 * <b>fails open</b>: when the service cannot be reached the password is accepted and a warning is
 * logged. The base URL is the SPI setting {@code pwned-url}
 * ({@code KC_SPI_PASSWORD_POLICY_WORKOS_PWNED_PWNED_URL}), so tests point it at a stub.
 */
@JBossLog
@AutoService(PasswordPolicyProviderFactory.class)
public class PwnedPasswordPolicyProviderFactory
    implements PasswordPolicyProviderFactory, PasswordPolicyProvider {
  public static final String ID = "workos-pwned";
  public static final String MESSAGE = "workosPasswordPwned";
  public static final String DEFAULT_URL = "https://api.pwnedpasswords.com";
  private static final Duration TIMEOUT = Duration.ofSeconds(2);

  private String baseUrl = DEFAULT_URL;
  private HttpClient http;

  /** The upper-case hex SHA-1 of the password. */
  public static String sha1(String password) {
    try {
      byte[] d =
          MessageDigest.getInstance("SHA-1").digest(password.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().withUpperCase().formatHex(d);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Whether the password is in the corpus: GET {@code <base>/range/<prefix>} and look for the rest
   * of the hash in the answer. Null when the service could not be asked (fail open).
   */
  public static Boolean breached(HttpClient http, String baseUrl, String password) {
    String hash = sha1(password);
    String prefix = hash.substring(0, 5), suffix = hash.substring(5);
    try {
      HttpResponse<String> r =
          http.send(
              HttpRequest.newBuilder(URI.create(baseUrl + "/range/" + prefix))
                  .timeout(TIMEOUT)
                  .header("Add-Padding", "true")
                  .header("User-Agent", "keycloak-workos-compat")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      if (r.statusCode() != 200) {
        log.warnf(
            "Breached-password check unavailable (HTTP %d); password accepted", r.statusCode());
        return null;
      }
      for (String line : r.body().split("\\R")) {
        int colon = line.indexOf(':');
        if (colon == 40 - 5 && line.regionMatches(true, 0, suffix, 0, suffix.length())) {
          String count = line.substring(colon + 1).trim();
          if (!count.equals("0")) return true; // padding entries have a count of 0
        }
      }
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.warn("Breached-password check interrupted; password accepted");
      return null;
    } catch (Exception e) {
      log.warnf("Breached-password check unavailable (%s); password accepted", e.toString());
      return null;
    }
  }

  @Override
  public PolicyError validate(RealmModel realm, UserModel user, String password) {
    return validate((String) null, password);
  }

  @Override
  public PolicyError validate(String user, String password) {
    if (password == null || password.isEmpty()) return null;
    return Boolean.TRUE.equals(breached(http, baseUrl, password)) ? new PolicyError(MESSAGE) : null;
  }

  @Override
  public Object parseConfig(String value) {
    return null;
  }

  @Override
  public PasswordPolicyProvider create(KeycloakSession session) {
    return this;
  }

  @Override
  public void init(Config.Scope config) {
    String url = config.get("pwned-url");
    if (url != null && !url.isBlank()) baseUrl = url.replaceAll("/+$", "");
    http =
        HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
  }

  @Override
  public void postInit(KeycloakSessionFactory factory) {}

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public String getDisplayName() {
    return "Reject breached passwords (Have I Been Pwned)";
  }

  @Override
  public String getConfigType() {
    return null;
  }

  @Override
  public String getDefaultConfigValue() {
    return null;
  }

  @Override
  public boolean isMultiplSupported() {
    return false;
  }

  @Override
  public void close() {}
}
