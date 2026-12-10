package io.github.drsmin.sysmri.web;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * 웹 로그인 비밀번호 해시(FR-76, D-090). JDK 의 PBKDF2-HMAC-SHA256 만 쓴다(외부 라이브러리 없음). 저장 모양은 {@code
 * pbkdf2-sha256$반복$소금(base64)$해시(base64)} — 반복 수를 함께 적으니 나중에 올려도 옛 줄은 그대로 맞는다.
 */
public final class Passwords {

  /** 저장 모양 머리. */
  public static final String SCHEME = "pbkdf2-sha256";

  /** 기본 반복 수(OWASP 권고 PBKDF2-HMAC-SHA256 600,000). */
  public static final int DEFAULT_ITERATIONS = 600_000;

  /** 받아들이는 가장 작은 반복 수(손으로 낮춘 줄을 막는다). */
  static final int MIN_ITERATIONS = 10_000;

  private static final int SALT_BYTES = 16;
  private static final int HASH_BITS = 256;
  private static final SecureRandom RANDOM = new SecureRandom();

  private Passwords() {}

  /** 기본 반복 수로 해시한다. */
  public static String hash(char[] password) {
    return hash(password, DEFAULT_ITERATIONS);
  }

  /** 반복 수를 정해 해시한다(시험은 작게). */
  public static String hash(char[] password, int iterations) {
    if (iterations < MIN_ITERATIONS) {
      throw new IllegalArgumentException("반복 수는 " + MIN_ITERATIONS + " 이상이다: " + iterations);
    }
    byte[] salt = new byte[SALT_BYTES];
    RANDOM.nextBytes(salt);
    Base64.Encoder b64 = Base64.getEncoder().withoutPadding();
    return SCHEME
        + "$"
        + iterations
        + "$"
        + b64.encodeToString(salt)
        + "$"
        + b64.encodeToString(derive(password, salt, iterations, HASH_BITS));
  }

  /** 저장 모양이 맞는지(값은 보지 않는다). 틀리면 이유, 맞으면 null. */
  static String malformed(String encoded) {
    String[] p = encoded.split("\\$", -1);
    if (p.length != 4 || !SCHEME.equals(p[0])) {
      return "해시는 " + SCHEME + "$반복$소금$해시 모양이다(sysmri users 로 만든다)";
    }
    try {
      if (Integer.parseInt(p[1]) < MIN_ITERATIONS) {
        return "반복 수가 " + MIN_ITERATIONS + " 보다 작다: " + p[1];
      }
      Base64.getDecoder().decode(p[2]);
      if (Base64.getDecoder().decode(p[3]).length < 16) {
        return "해시가 너무 짧다";
      }
    } catch (IllegalArgumentException e) {
      return "해시 칸을 읽지 못했다: " + e.getMessage();
    }
    return null;
  }

  /** 비밀번호가 맞는가. 비교는 길이·내용과 무관하게 같은 시간(MessageDigest.isEqual). */
  public static boolean verify(char[] password, String encoded) {
    if (encoded == null || malformed(encoded) != null) {
      return false;
    }
    String[] p = encoded.split("\\$", -1);
    byte[] salt = Base64.getDecoder().decode(p[2]);
    byte[] want = Base64.getDecoder().decode(p[3]);
    byte[] got = derive(password, salt, Integer.parseInt(p[1]), want.length * 8);
    return MessageDigest.isEqual(want, got);
  }

  private static byte[] derive(char[] password, byte[] salt, int iterations, int bits) {
    PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, bits);
    try {
      return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
      throw new IllegalStateException("PBKDF2WithHmacSHA256 을 쓸 수 없다: " + e.getMessage(), e);
    } finally {
      spec.clearPassword();
    }
  }
}
