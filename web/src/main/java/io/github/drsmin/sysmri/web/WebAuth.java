package io.github.drsmin.sysmri.web;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 웹 로그인 설정(FR-76, D-090). 둘 다 없으면({@link #OFF}) 지금까지와 같이 인증 없이 돈다. MCP 토큰({@code /mcp})과는 따로다.
 *
 * @param users 내장 계정 파일({@link UserFile}). null 이면 비밀번호 로그인 없음
 * @param idle 세션 유휴 만료
 * @param secureCookie 세션 쿠키에 Secure 를 늘 붙인다(앞단 TLS 종단 뒤에서). 아니어도 HTTPS 요청이면 붙인다
 * @param proxy 앞단 SSO·프록시가 넘기는 사용자 머리. null 이면 쓰지 않음
 */
public record WebAuth(Path users, Duration idle, boolean secureCookie, Proxy proxy) {

  /** 기본 유휴 만료. */
  public static final Duration DEFAULT_IDLE = Duration.ofMinutes(30);

  /** 로그인을 켜지 않음. */
  public static final WebAuth OFF = new WebAuth(null, DEFAULT_IDLE, false, null);

  /** 역할. 보기 전용과 편집(예외 목록 고치기). */
  public enum Role {
    VIEWER,
    EDITOR;

    /** 파일·옵션의 이름(viewer·editor). */
    public String key() {
      return name().toLowerCase(Locale.ROOT);
    }

    /** viewer·editor → 역할. 모르면 IllegalArgumentException. */
    public static Role of(String s) {
      for (Role r : values()) {
        if (r.key().equals(s == null ? "" : s.trim().toLowerCase(Locale.ROOT))) {
          return r;
        }
      }
      throw new IllegalArgumentException("역할은 viewer·editor 중 하나: " + s);
    }
  }

  /**
   * 신뢰 프록시 사용자 머리(은행 SSO 연동). 정해 둔 주소에서 온 요청만 머리를 믿는다 — 다른 곳에서 온 같은 머리는 버린다.
   *
   * @param header 사용자 아이디 머리(예: {@code X-Remote-User})
   * @param from 믿는 프록시 주소(IP 또는 CIDR)
   * @param defaultRole 계정 파일에 없는 사용자의 역할. null 이면 계정 파일에 있는 사람만 들인다
   */
  public record Proxy(String header, List<String> from, Role defaultRole) {

    public Proxy {
      Objects.requireNonNull(header, "header");
      if (header.isBlank()) {
        throw new IllegalArgumentException("사용자 머리 이름이 비었다");
      }
      from = List.copyOf(from);
      if (from.isEmpty()) {
        throw new IllegalArgumentException("믿는 프록시 주소가 없다(--auth-proxy-from <IP|CIDR>[,…])");
      }
      for (String f : from) {
        Cidr.parse(f);
      }
    }

    /** 이 주소에서 온 요청이면 머리를 믿는다. */
    boolean trusts(String remoteAddr) {
      for (String f : from) {
        if (Cidr.parse(f).contains(remoteAddr)) {
          return true;
        }
      }
      return false;
    }
  }

  public WebAuth {
    Objects.requireNonNull(idle, "idle");
    if (idle.isNegative() || idle.isZero()) {
      throw new IllegalArgumentException("유휴 만료는 0 보다 커야 한다: " + idle);
    }
  }

  /** 로그인을 켰나. */
  public boolean enabled() {
    return users != null || proxy != null;
  }

  /** 켠 방식 이름(password·proxy). */
  public List<String> methods() {
    List<String> m = new ArrayList<>();
    if (users != null) {
      m.add("password");
    }
    if (proxy != null) {
      m.add("proxy");
    }
    return m;
  }

  /** IP 또는 CIDR 하나(숫자 주소만 — 이름 풀이를 하지 않는다). */
  record Cidr(byte[] net, int bits) {

    static Cidr parse(String s) {
      String t = s.trim();
      int slash = t.indexOf('/');
      byte[] a = literal(slash < 0 ? t : t.substring(0, slash));
      int bits = a.length * 8;
      if (slash >= 0) {
        try {
          bits = Integer.parseInt(t.substring(slash + 1));
        } catch (NumberFormatException e) {
          throw new IllegalArgumentException("CIDR 길이를 읽지 못했다: " + s, e);
        }
        if (bits < 0 || bits > a.length * 8) {
          throw new IllegalArgumentException("CIDR 길이가 범위 밖이다: " + s);
        }
      }
      return new Cidr(a, bits);
    }

    boolean contains(String addr) {
      byte[] b;
      try {
        b = literal(addr);
      } catch (IllegalArgumentException e) {
        return false;
      }
      if (b.length != net.length) {
        return false;
      }
      for (int i = 0; i < bits; i++) {
        int mask = 0x80 >> (i % 8);
        if ((b[i / 8] & mask) != (net[i / 8] & mask)) {
          return false;
        }
      }
      return true;
    }

    private static byte[] literal(String s) {
      String t = s.trim();
      if (t.startsWith("[") && t.endsWith("]")) {
        t = t.substring(1, t.length() - 1);
      }
      if (!t.matches("[0-9.]+|[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*")) {
        throw new IllegalArgumentException("숫자 IP 주소가 아니다: " + s);
      }
      try {
        return InetAddress.getByName(t).getAddress();
      } catch (UnknownHostException e) {
        throw new IllegalArgumentException("IP 주소를 읽지 못했다: " + s, e);
      }
    }
  }
}
