package io.phasetwo.keycloak.workos.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Identifiers in WorkOS's format ({@code prefix_} + 26-character ULID) and opaque secrets. */
public final class Ids {
  private static final char[] CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
  private static final SecureRandom RNG = new SecureRandom();

  private Ids() {}

  /** A ULID: 48-bit millisecond timestamp then 80 random bits, Crockford base32, 26 chars. */
  public static String ulid() {
    long time = System.currentTimeMillis();
    byte[] rnd = new byte[10];
    RNG.nextBytes(rnd);
    char[] out = new char[26];
    for (int i = 9; i >= 0; i--) {
      out[i] = CROCKFORD[(int) (time & 31)];
      time >>>= 5;
    }
    // 80 random bits -> 16 chars
    java.math.BigInteger r = new java.math.BigInteger(1, rnd);
    for (int i = 25; i >= 10; i--) {
      out[i] = CROCKFORD[r.intValue() & 31];
      r = r.shiftRight(5);
    }
    return new String(out);
  }

  public static String id(String prefix) {
    return prefix + "_" + ulid();
  }

  /**
   * The millisecond time in an id's ULID ({@code prefix_} then 26 Crockford base32 characters), or
   * null when it is not one. WorkOS reads a cursor this way on some lists (D-101).
   */
  public static Long ulidTime(String id) {
    if (id == null) return null;
    String u = id.substring(id.lastIndexOf('_') + 1).toUpperCase(java.util.Locale.ROOT);
    if (u.length() != 26) return null;
    long t = 0;
    for (int i = 0; i < 26; i++) {
      int v = new String(CROCKFORD).indexOf(u.charAt(i));
      if (v < 0 || (i == 0 && v > 7)) return null;
      if (i < 10) t = (t << 5) | v;
    }
    return t;
  }

  private static long lastTime = -1;
  private static java.math.BigInteger lastRandom;
  private static final java.math.BigInteger RANDOM_LIMIT = java.math.BigInteger.ONE.shiftLeft(80);

  /**
   * A monotonic ULID (the ULID specification's variant): within one millisecond, or when the clock
   * goes back, the random part of the last one plus one, so that ids made one after the other sort in
   * that order. For events, which are listed by time then id (D-96).
   */
  public static synchronized String monotonicUlid() {
    long time = System.currentTimeMillis();
    if (time <= lastTime && lastRandom != null) {
      time = lastTime;
      lastRandom = lastRandom.add(java.math.BigInteger.ONE);
      if (lastRandom.compareTo(RANDOM_LIMIT) >= 0) {
        // 2^80 ids in one millisecond: move to the next
        time = lastTime + 1;
        lastRandom = java.math.BigInteger.ZERO;
      }
    } else {
      byte[] rnd = new byte[10];
      RNG.nextBytes(rnd);
      // the top bit clear leaves room to count up within the millisecond
      rnd[0] &= 0x7f;
      lastRandom = new java.math.BigInteger(1, rnd);
    }
    lastTime = time;
    return encode(time, lastRandom);
  }

  public static String monotonicId(String prefix) {
    return prefix + "_" + monotonicUlid();
  }

  private static String encode(long time, java.math.BigInteger random) {
    char[] out = new char[26];
    for (int i = 9; i >= 0; i--) {
      out[i] = CROCKFORD[(int) (time & 31)];
      time >>>= 5;
    }
    java.math.BigInteger r = random;
    for (int i = 25; i >= 10; i--) {
      out[i] = CROCKFORD[r.intValue() & 31];
      r = r.shiftRight(5);
    }
    return new String(out);
  }

  /** Random URL-safe secret of the given byte length. */
  public static String secret(int bytes) {
    byte[] b = new byte[bytes];
    RNG.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  /** Random base62 string. */
  public static String base62(int len) {
    String a = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    StringBuilder sb = new StringBuilder(len);
    for (int i = 0; i < len; i++) sb.append(a.charAt(RNG.nextInt(a.length())));
    return sb.toString();
  }

  /** Six-digit one-time code. */
  public static String digits6() {
    return String.format("%06d", RNG.nextInt(1_000_000));
  }

  public static String sha256(String s) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /** Constant-time string comparison. */
  public static boolean safeEquals(String a, String b) {
    if (a == null || b == null) return false;
    return MessageDigest.isEqual(
        a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }

  /** RFC 7636 S256 transform. */
  public static String s256(String verifier) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return Base64.getUrlEncoder()
          .withoutPadding()
          .encodeToString(md.digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
