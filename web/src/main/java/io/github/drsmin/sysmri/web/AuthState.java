package io.github.drsmin.sysmri.web;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 로그인 상태(FR-76, D-090): 세션(메모리, 서버를 다시 띄우면 다시 로그인)·실패 횟수 잠금·누구인지 알아내기. 세션 값은 32바이트 난수라 맞혀 볼 수 없고,
 * 로그인할 때마다 새로 준다(세션 고정 공격 방지).
 */
final class AuthState {

  /** 세션 쿠키 이름. */
  static final String COOKIE = "sysmri_session";

  /** 요청 속성: 로그인한 사람({@link Principal}). */
  static final String ATTR = "sysmri.principal";

  /** 써도 마지막 로그인에서 이만큼 지나면 다시 로그인. */
  static final Duration ABSOLUTE = Duration.ofHours(12);

  /** 이만큼 연달아 틀리면 잠근다. */
  static final int MAX_FAILURES = 5;

  /** 잠그는 시간. */
  static final Duration LOCK = Duration.ofMinutes(5);

  private static final int MAX_SESSIONS = 10_000;
  private static final SecureRandom RANDOM = new SecureRandom();

  /** 없는 아이디도 같은 시간이 걸리게 대신 맞춰 볼 해시(처음 쓸 때 만든다). */
  private static final class Dummy {
    static final String HASH = Passwords.hash("sysmri-dummy".toCharArray());
  }

  /** 누구인가. via 는 password(로그인)·proxy(SSO 머리). systems 는 볼 수 있는 시스템(D-091), null 이면 모두. */
  record Principal(String id, WebAuth.Role role, String via, Set<String> systems) {
    Principal(String id, WebAuth.Role role, String via) {
      this(id, role, via, null);
    }

    boolean editor() {
      return role == WebAuth.Role.EDITOR;
    }

    boolean sees(String system) {
      // 브랜치 분석 스냅샷(D-130) <시스템>@<스냅샷> 은 앞 시스템을 볼 수 있으면 본다
      return systems == null
          || systems.contains(io.github.drsmin.sysmri.core.snapshot.SnapshotSystems.baseOf(system));
    }
  }

  /** 알아낸 결과. 둘 다 null 이면 로그인 안 함, refused 는 SSO 사용자를 들이지 않는 이유. */
  record Resolved(Principal principal, String refused) {}

  /** 로그인 결과. 실패면 token 이 null 이고 error·locked. */
  record Login(String token, Principal principal, String error, boolean locked) {}

  private static final class Session {
    final Principal principal;
    final Instant created;
    volatile Instant seen;

    Session(Principal principal, Instant now) {
      this.principal = principal;
      this.created = now;
      this.seen = now;
    }
  }

  private record Failures(int count, Instant lockedUntil) {}

  private final WebAuth config;
  private final UserFile users;
  private final Clock clock;
  private final Map<String, Session> sessions = new ConcurrentHashMap<>();
  private final Map<String, Failures> failures = new ConcurrentHashMap<>();

  AuthState(WebAuth config, UserFile users, Clock clock) {
    this.config = config;
    this.users = users;
    this.clock = clock;
  }

  WebAuth config() {
    return config;
  }

  boolean enabled() {
    return config.enabled();
  }

  boolean passwordLogin() {
    return users != null && config.users() != null;
  }

  /** 이 요청은 누구인가. 신뢰 프록시의 사용자 머리가 쿠키보다 앞선다. */
  Resolved resolve(HttpServletRequest req) {
    WebAuth.Proxy p = config.proxy();
    if (p != null) {
      String who = req.getHeader(p.header());
      if (who != null && !who.isBlank() && p.trusts(req.getRemoteAddr())) {
        return proxyUser(who.trim(), p);
      }
    }
    String token = token(req);
    Session s = token == null ? null : sessions.get(token);
    if (s == null) {
      return new Resolved(null, null);
    }
    Instant now = clock.instant();
    if (expired(s, now)) {
      sessions.remove(token);
      return new Resolved(null, null);
    }
    s.seen = now;
    return new Resolved(s.principal, null);
  }

  private Resolved proxyUser(String who, WebAuth.Proxy p) {
    if (!UserFile.validId(who)) {
      return new Resolved(null, "SSO 사용자 아이디 모양이 아니다(영문·숫자·._@- 64자까지)");
    }
    UserFile.User u = users == null ? null : refreshed().find(who);
    if (u != null) {
      return new Resolved(new Principal(u.id(), u.role(), "proxy", u.systems()), null);
    }
    if (p.defaultRole() == null) {
      return new Resolved(null, "계정 파일에 없는 SSO 사용자다: " + who);
    }
    return new Resolved(new Principal(who, p.defaultRole(), "proxy"), null);
  }

  /** 아이디·비밀번호로 로그인. */
  Login login(String id, char[] password) {
    if (!passwordLogin()) {
      return new Login(null, null, "비밀번호 로그인을 켜지 않았다(SSO 로만 들어온다)", false);
    }
    String key = id == null ? "" : id.toLowerCase(Locale.ROOT);
    Instant now = clock.instant();
    Failures f = failures.get(key);
    if (f != null && f.lockedUntil() != null && now.isBefore(f.lockedUntil())) {
      return new Login(null, null, "여러 번 틀려 잠갔다 — " + LOCK.toMinutes() + "분 뒤에 다시", true);
    }
    UserFile.User u = refreshed().find(id);
    boolean ok =
        Passwords.verify(password, u == null || u.hash() == null ? Dummy.HASH : u.hash())
            && u != null
            && u.hash() != null;
    if (!ok) {
      fail(key, f, now);
      return new Login(null, null, "아이디나 비밀번호가 틀렸다", false);
    }
    failures.remove(key);
    Principal pr = new Principal(u.id(), u.role(), "password", u.systems());
    String token = newToken();
    sweep(now);
    sessions.put(token, new Session(pr, now));
    return new Login(token, pr, null, false);
  }

  private void fail(String key, Failures f, Instant now) {
    int n =
        (f == null || (f.lockedUntil() != null && !now.isBefore(f.lockedUntil())) ? 0 : f.count())
            + 1;
    if (failures.size() > MAX_SESSIONS) {
      failures.clear();
    }
    failures.put(key, new Failures(n, n >= MAX_FAILURES ? now.plus(LOCK) : null));
  }

  /** 세션을 끝낸다. */
  void logout(HttpServletRequest req) {
    String t = token(req);
    if (t != null) {
      sessions.remove(t);
    }
  }

  /** 살아 있는 세션 수(시험·상태). */
  int sessions() {
    return sessions.size();
  }

  private UserFile refreshed() {
    try {
      users.refresh();
    } catch (IOException e) {
      throw new UncheckedIOException("계정 파일을 다시 읽지 못했다: " + e.getMessage(), e);
    }
    return users;
  }

  private boolean expired(Session s, Instant now) {
    return now.isAfter(s.seen.plus(config.idle())) || now.isAfter(s.created.plus(ABSOLUTE));
  }

  private void sweep(Instant now) {
    sessions.values().removeIf(s -> expired(s, now));
    while (sessions.size() >= MAX_SESSIONS) {
      sessions.entrySet().stream()
          .min(Comparator.comparing(e -> e.getValue().seen))
          .ifPresent(e -> sessions.remove(e.getKey()));
    }
  }

  private static String token(HttpServletRequest req) {
    Cookie[] cs = req.getCookies();
    if (cs == null) {
      return null;
    }
    for (Cookie c : cs) {
      if (COOKIE.equals(c.getName()) && !c.getValue().isBlank()) {
        return c.getValue();
      }
    }
    return null;
  }

  private static String newToken() {
    byte[] b = new byte[32];
    RANDOM.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  /** 세션 쿠키 머리 값. maxAge 0 이면 지우기. */
  String cookie(String value, boolean secureRequest, boolean clear) {
    return COOKIE
        + "="
        + (clear ? "" : value)
        + "; Path=/; HttpOnly; SameSite=Strict"
        + (clear ? "; Max-Age=0" : "")
        + (config.secureCookie() || secureRequest ? "; Secure" : "");
  }
}
