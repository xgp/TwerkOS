package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Users;
import io.phasetwo.keycloak.workos.util.Json;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.keycloak.credential.CredentialModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.PasswordCredentialModel;

/**
 * Password hashes from a WorkOS export (plan §6.5), stored as Keycloak password credentials without
 * a policy check:
 *
 * <ul>
 *   <li>{@code $2a$}, {@code $2b$}, {@code $2y$}: algorithm {@code bcrypt} (keycloak-bcrypt, D-69),
 *       the cost as the iterations; Keycloak rehashes to the realm default at the first sign-in.
 *   <li>{@code $argon2id$} (PHC): Keycloak's {@code argon2}, with the PHC parameters.
 *   <li>{@code $pbkdf2-sha256$}, {@code $pbkdf2-sha512$} (PHC, {@code i=} iterations): Keycloak's
 *       {@code pbkdf2-sha256} and {@code pbkdf2-sha512}.
 *   <li>anything else ({@code $scrypt$}, {@code $firebase-scrypt$}, WorkOS's own wrappers): not
 *       stored; the user is left to the WorkOS password fallback.
 * </ul>
 */
public final class PasswordHashes {
  public static final String BCRYPT = "bcrypt";
  public static final String ARGON2ID = "argon2id";
  public static final String PBKDF2 = "pbkdf2";
  public static final String UNSUPPORTED = "unsupported";

  private static final Pattern BCRYPT_RE =
      Pattern.compile("^\\$2[aby]\\$(\\d{2})\\$[./A-Za-z0-9]{53}$");
  private static final Pattern ARGON2_RE =
      Pattern.compile(
          "^\\$argon2id\\$v=(\\d+)\\$m=(\\d+),t=(\\d+),p=(\\d+)\\$([A-Za-z0-9+/]+=*)\\$([A-Za-z0-9+/]+=*)$");
  private static final Pattern PBKDF2_RE =
      Pattern.compile(
          "^\\$pbkdf2-(sha256|sha512)\\$i=(\\d+)(?:,l=\\d+)?\\$([A-Za-z0-9+/.]+=*)\\$([A-Za-z0-9+/.]+=*)$");

  private PasswordHashes() {}

  /** The format of an exported hash: bcrypt, argon2id, pbkdf2 or unsupported. */
  public static String format(String hash) {
    if (hash == null) return UNSUPPORTED;
    if (BCRYPT_RE.matcher(hash).matches()) return BCRYPT;
    if (ARGON2_RE.matcher(hash).matches()) return ARGON2ID;
    if (PBKDF2_RE.matcher(hash).matches()) return PBKDF2;
    return UNSUPPORTED;
  }

  /** {@code credentialData} and {@code secretData} of the Keycloak credential, or null. */
  public record Credential(String credentialData, String secretData) {}

  /** Decodes a supported hash into the credential Keycloak's hash provider reads; null otherwise. */
  public static Credential credential(String hash) {
    if (hash == null) return null;
    Matcher m = BCRYPT_RE.matcher(hash);
    if (m.matches())
      return new Credential(
          Json.write(Map.of("hashIterations", Integer.parseInt(m.group(1)), "algorithm", "bcrypt")),
          Json.write(Map.of("value", hash)));
    m = ARGON2_RE.matcher(hash);
    if (m.matches()) {
      int v = Integer.parseInt(m.group(1));
      String version = v == 0x13 ? "1.3" : v == 0x10 ? "1.0" : null;
      if (version == null) return null;
      byte[] salt = b64(m.group(5));
      byte[] digest = b64(m.group(6));
      Map<String, Object> add = new LinkedHashMap<>();
      add.put("type", List.of("id"));
      add.put("version", List.of(version));
      add.put("hashLength", List.of(Integer.toString(digest.length)));
      add.put("memory", List.of(m.group(2)));
      add.put("parallelism", List.of(m.group(4)));
      Map<String, Object> data = new LinkedHashMap<>();
      data.put("hashIterations", Integer.parseInt(m.group(3)));
      data.put("algorithm", "argon2");
      data.put("additionalParameters", add);
      return new Credential(
          Json.write(data),
          Json.write(
              Map.of(
                  "value", Base64.getEncoder().encodeToString(digest),
                  "salt", Base64.getEncoder().encodeToString(salt),
                  "additionalParameters", Map.of())));
    }
    m = PBKDF2_RE.matcher(hash);
    if (m.matches()) {
      byte[] salt = b64(m.group(3).replace('.', '+'));
      byte[] digest = b64(m.group(4).replace('.', '+'));
      return new Credential(
          Json.write(
              Map.of(
                  "hashIterations",
                  Integer.parseInt(m.group(2)),
                  "algorithm",
                  "pbkdf2-" + m.group(1),
                  "additionalParameters",
                  Map.of())),
          Json.write(
              Map.of(
                  "value", Base64.getEncoder().encodeToString(digest),
                  "salt", Base64.getEncoder().encodeToString(salt),
                  "additionalParameters", Map.of())));
    }
    return null;
  }

  private static byte[] b64(String s) {
    String p = s;
    while (p.length() % 4 != 0) p += "=";
    return Base64.getDecoder().decode(p);
  }

  /**
   * Stores the hash as the user's password, replacing any password the user had. The credential's
   * creation time is also the user's fallback mark, so the WorkOS fallback keeps covering a password
   * changed on WorkOS after the export, and stops once TwerkOS sets a password (D-71).
   *
   * @return the format, {@link #UNSUPPORTED} when nothing was stored
   */
  public static String store(Ctx ctx, UserModel u, String hash) {
    Credential c = credential(hash);
    long now = ctx.now();
    if (c == null) {
      markPending(ctx, u);
      return UNSUPPORTED;
    }
    CredentialModel cm = new CredentialModel();
    cm.setType(PasswordCredentialModel.TYPE);
    cm.setCredentialData(c.credentialData());
    cm.setSecretData(c.secretData());
    cm.setCreatedDate(now);
    PasswordCredentialModel pm = PasswordCredentialModel.createFromCredentialModel(cm);
    CredentialModel existing =
        u.credentialManager()
            .getStoredCredentialsByTypeStream(PasswordCredentialModel.TYPE)
            .findFirst()
            .orElse(null);
    if (existing != null) {
      pm.setId(existing.getId());
      u.credentialManager().updateStoredCredential(pm);
    } else u.credentialManager().createStoredCredential(pm);
    u.setSingleAttribute(Users.PASSWORD_PENDING_ATTR, Long.toString(now));
    return format(hash);
  }

  /** Lets the WorkOS fallback cover the user: no hash, or a hash that may be out of date (D-71). */
  public static void markPending(Ctx ctx, UserModel u) {
    CredentialModel existing =
        u.credentialManager()
            .getStoredCredentialsByTypeStream(PasswordCredentialModel.TYPE)
            .findFirst()
            .orElse(null);
    // a password TwerkOS already set is newer than anything WorkOS holds
    String mark = u.getFirstAttribute(Users.PASSWORD_PENDING_ATTR);
    if (existing != null && existing.getCreatedDate() != null) {
      if (mark == null) return;
      try {
        if (existing.getCreatedDate() > Long.parseLong(mark)) return;
      } catch (NumberFormatException ignored) {
        return;
      }
    }
    if (mark == null) u.setSingleAttribute(Users.PASSWORD_PENDING_ATTR, Long.toString(ctx.now()));
  }
}
