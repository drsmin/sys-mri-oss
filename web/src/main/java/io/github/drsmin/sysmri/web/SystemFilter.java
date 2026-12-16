package io.github.drsmin.sysmri.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code /api/*} 앞에서 시스템을 고른다(D-091): {@code ?system=} 이 있으면 그것, 없으면 그 사람의 기본. 모르는 시스템은 404, 계정 파일이
 * 막은 시스템은 403. 로그인({@link AuthFilter}) 다음에 돈다.
 */
final class SystemFilter extends OncePerRequestFilter {

  /** 시스템과 상관없는 것. */
  static final Set<String> FREE = Set.of("/api/me", "/api/login", "/api/logout", "/api/systems");

  /** 실행 화면(D-139) — 시스템을 고르지 않는다. */
  static final String LAUNCH = "/api/launch/";

  private final WebSystems systems;

  SystemFilter(WebSystems systems) {
    this.systems = systems;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    String path = req.getRequestURI().substring(req.getContextPath().length());
    if (FREE.contains(path) || path.startsWith(LAUNCH)) {
      chain.doFilter(req, res);
      return;
    }
    if (systems.all().isEmpty()) {
      // 실행 화면(D-139)으로 띄워 아직 분석한 것이 없다 — 화면은 이 표시를 보고 실행 화면으로 간다
      refuse(req, res, 409, "아직 분석한 시스템이 없다 — 실행 화면(#/run)에서 소스 폴더를 골라 분석한다");
      return;
    }
    AuthState.Principal p =
        req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal x ? x : null;
    String asked = req.getParameter(WebSystems.PARAM);
    String id = asked == null || asked.isBlank() ? systems.defaultFor(p) : asked.strip();
    if (id == null) {
      refuse(req, res, 403, "볼 수 있는 시스템이 없다 — 계정 파일의 시스템 칸을 확인한다");
      return;
    }
    if (!systems.all().has(id)) {
      refuse(req, res, 404, "모르는 시스템: " + id + ". 있는 것: " + systems.visible(p));
      return;
    }
    if (p != null && !p.sees(id)) {
      refuse(req, res, 403, "시스템 " + id + " 을 볼 권한이 없다");
      return;
    }
    req.setAttribute(WebSystems.ATTR, id);
    chain.doFilter(req, res);
  }

  private static void refuse(HttpServletRequest req, HttpServletResponse res, int status, String ko)
      throws IOException {
    String msg = EnglishAnswers.say(req, ko);
    res.setStatus(status);
    res.setContentType("application/json;charset=UTF-8");
    res.setHeader("Cache-Control", "no-store");
    res.getOutputStream()
        .write(
            ("{\"error\":\"" + msg.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}")
                .getBytes(StandardCharsets.UTF_8));
  }
}
