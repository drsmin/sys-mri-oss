package io.github.drsmin.sysmri.app.cli;

import io.github.drsmin.sysmri.web.WebAuth;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;

/** {@code serve}·{@code server} 의 웹 로그인 옵션(FR-76, D-090). 아무것도 안 주면 꺼짐(지금까지와 같다). */
final class WebAuthOptions {

  private WebAuthOptions() {}

  static WebAuth parse(Args a) {
    Path users = users(a);
    String header = a.get("auth-proxy-header");
    String from = a.get("auth-proxy-from");
    if ((header == null) != (from == null)) {
      throw new CliException(
          "--auth-proxy-header 와 --auth-proxy-from 은 함께 준다(믿는 프록시 주소에서 온 머리만 믿는다)");
    }
    if (users == null && header == null) {
      if (a.get("session-idle") != null
          || a.flag("auth-secure-cookie")
          || a.get("auth-proxy-role") != null) {
        throw new CliException("로그인 옵션은 --users <계정 파일> 또는 --auth-proxy-header 와 함께 준다");
      }
      return WebAuth.OFF;
    }
    int idle = a.intValue("session-idle", (int) WebAuth.DEFAULT_IDLE.toMinutes());
    if (idle <= 0) {
      throw new CliException("--session-idle 은 1분 이상이다: " + idle);
    }
    try {
      WebAuth.Proxy proxy =
          header == null ? null : proxy(header, from, a.get("auth-proxy-role", "viewer"));
      return new WebAuth(users, Duration.ofMinutes(idle), a.flag("auth-secure-cookie"), proxy);
    } catch (IllegalArgumentException e) {
      throw new CliException(e.getMessage(), e);
    }
  }

  private static Path users(Args a) {
    if (a.get("users") == null) {
      return null;
    }
    Path users = Path.of(a.get("users"));
    if (!Files.isRegularFile(users)) {
      throw new CliException(
          "계정 파일이 없다: "
              + users
              + " — sysmri users add --users "
              + users
              + " --id <아이디> --role editor 로 만든다");
    }
    return users;
  }

  private static WebAuth.Proxy proxy(String header, String from, String role) {
    return new WebAuth.Proxy(
        header,
        Arrays.stream(from.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList(),
        "none".equals(role) ? null : WebAuth.Role.of(role));
  }

  /** 띄울 때 한 줄 안내. */
  static String notice(WebAuth auth, boolean local) {
    StringBuilder b =
        new StringBuilder("웹 로그인 켜짐(D-090): ").append(String.join("·", auth.methods()));
    if (auth.users() != null) {
      b.append(" 계정 ").append(auth.users());
    }
    if (auth.proxy() != null) {
      b.append(" · SSO 머리 ")
          .append(auth.proxy().header())
          .append(" ← ")
          .append(String.join(",", auth.proxy().from()));
    }
    b.append(" · 유휴 ").append(auth.idle().toMinutes()).append("분");
    if (auth.users() != null && !auth.secureCookie() && !local) {
      b.append(". 비밀번호가 평문 HTTP 로 오가지 않게 앞단에 TLS(HTTPS) 를 두고 --auth-secure-cookie 를 준다");
    }
    return b.toString();
  }
}
