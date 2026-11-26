package io.phasetwo.keycloak.workos.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.keycloak.crypto.Algorithm;
import org.keycloak.crypto.KeyUse;
import org.keycloak.crypto.KeyWrapper;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;

/**
 * Encryption at rest for values the protocol makes us show again (invitation tokens, webhook
 * secrets, stored idempotent responses). AES-256-GCM with a key derived from the realm's active
 * HS512 secret; the key ID is stored with the ciphertext, so rotating the realm key keeps old values
 * readable while the old key is still passive.
 */
public final class Crypto {
  private static final SecureRandom RNG = new SecureRandom();

  private Crypto() {}

  private static byte[] derive(KeyWrapper k) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      md.update("twerkos-at-rest-v1".getBytes(StandardCharsets.UTF_8));
      return md.digest(k.getSecretKey().getEncoded());
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public static String encrypt(KeycloakSession session, RealmModel realm, String plain) {
    if (plain == null) return null;
    try {
      KeyWrapper k = session.keys().getActiveKey(realm, KeyUse.SIG, Algorithm.HS512);
      byte[] iv = new byte[12];
      RNG.nextBytes(iv);
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(
          Cipher.ENCRYPT_MODE, new SecretKeySpec(derive(k), "AES"), new GCMParameterSpec(128, iv));
      byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
      Base64.Encoder b = Base64.getUrlEncoder().withoutPadding();
      return k.getKid() + "." + b.encodeToString(iv) + "." + b.encodeToString(ct);
    } catch (Exception e) {
      throw new IllegalStateException("encryption failed", e);
    }
  }

  /** Returns null when the value cannot be decrypted (key gone, value tampered with). */
  public static String decrypt(KeycloakSession session, RealmModel realm, String enc) {
    if (enc == null) return null;
    try {
      String[] p = enc.split("\\.");
      if (p.length != 3) return null;
      KeyWrapper k = session.keys().getKey(realm, p[0], KeyUse.SIG, Algorithm.HS512);
      if (k == null || k.getSecretKey() == null) return null;
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(
          Cipher.DECRYPT_MODE,
          new SecretKeySpec(derive(k), "AES"),
          new GCMParameterSpec(128, Base64.getUrlDecoder().decode(p[1])));
      return new String(c.doFinal(Base64.getUrlDecoder().decode(p[2])), StandardCharsets.UTF_8);
    } catch (Exception e) {
      return null;
    }
  }

  public static String hmacSha256Hex(String secret, String message) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return java.util.HexFormat.of()
          .formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
