package io.github.drsmin.sysmri.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인·로그아웃·누구인가(FR-76, D-090). 로그인을 켜지 않았으면 {@code /api/me} 는 {@code auth: off} 만 준다. */
@RestController
@RequestMapping("/api")
class AuthController {

  /**
   * 로그인 칸.
   *
   * @param id 아이디
   * @param password 비밀번호
   */
  record LoginBody(String id, String password) {}

  private final AuthState auth;

  AuthController(AuthState auth) {
    this.auth = auth;
  }

  /** 로그인 방식과 지금 사람. */
  @GetMapping("/me")
  Map<String, Object> me(HttpServletRequest req, HttpServletResponse res) {
    res.setHeader("Cache-Control", "no-store");
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("auth", auth.enabled() ? "on" : "off");
    if (!auth.enabled()) {
      return m;
    }
    m.put("methods", auth.config().methods());
    m.put("idleMinutes", auth.config().idle().toMinutes());
    if (req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal p) {
      m.put("user", p.id());
      m.put("role", p.role().key());
      m.put("via", p.via());
    }
    return m;
  }

  /** 아이디·비밀번호로 로그인하고 세션 쿠키(HttpOnly·SameSite=Strict)를 준다. */
  @PostMapping("/login")
  ResponseEntity<Map<String, Object>> login(
      @RequestBody LoginBody b, HttpServletRequest req, HttpServletResponse res) {
    res.setHeader("Cache-Control", "no-store");
    if (!auth.enabled()) {
      return error(HttpStatus.NOT_FOUND, "로그인을 켜지 않았다(serve --users <계정 파일>)");
    }
    String refused = ExceptionController.sameOrigin(req);
    if (refused != null) {
      return error(HttpStatus.FORBIDDEN, refused);
    }
    char[] pw = b.password() == null ? new char[0] : b.password().toCharArray();
    AuthState.Login l = auth.login(b.id(), pw);
    java.util.Arrays.fill(pw, '\0');
    if (l.token() == null) {
      return error(
          l.locked()
              ? HttpStatus.TOO_MANY_REQUESTS
              : auth.passwordLogin() ? HttpStatus.UNAUTHORIZED : HttpStatus.BAD_REQUEST,
          l.error());
    }
    res.addHeader("Set-Cookie", auth.cookie(l.token(), req.isSecure(), false));
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("user", l.principal().id());
    m.put("role", l.principal().role().key());
    m.put("via", l.principal().via());
    return ResponseEntity.ok(m);
  }

  /** 세션을 끝내고 쿠키를 지운다. */
  @PostMapping("/logout")
  ResponseEntity<Map<String, Object>> logout(HttpServletRequest req, HttpServletResponse res) {
    String refused = ExceptionController.sameOrigin(req);
    if (refused != null) {
      return error(HttpStatus.FORBIDDEN, refused);
    }
    auth.logout(req);
    res.addHeader("Set-Cookie", auth.cookie("", req.isSecure(), true));
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("ok", true);
    return ResponseEntity.ok(m);
  }

  private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("error", message);
    return ResponseEntity.status(status).body(m);
  }
}
