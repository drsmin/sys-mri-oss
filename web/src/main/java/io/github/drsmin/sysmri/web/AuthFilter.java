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
 * 로그인을 켰을 때 {@code /api/*} 앞에서 누구인지 본다(FR-76, D-090). 로그인 안 했으면 401 — 화면이 로그인 칸을 띄운다. 화면
 * 파일(HTML·JS)은 데이터가 없어 그대로 주고, {@code /mcp} 는 따로 MCP 토큰으로 막는다.
 */
final class AuthFilter extends OncePerRequestFilter {

  /** 로그인 전에도 부르는 것. */
  static final Set<String> OPEN = Set.of("/api/me", "/api/login", "/api/logout");

  private final AuthState auth;

  AuthFilter(AuthState auth) {
    this.auth = auth;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws ServletException, IOException {
    AuthState.Resolved r = auth.resolve(req);
    if (r.principal() != null) {
      req.setAttribute(AuthState.ATTR, r.principal());
    }
    String path = req.getRequestURI().substring(req.getContextPath().length());
    if (r.principal() != null || OPEN.contains(path)) {
      chain.doFilter(req, res);
      return;
    }
    res.setStatus(r.refused() != null ? 403 : 401);
    res.setContentType("application/json;charset=UTF-8");
    res.setHeader("Cache-Control", "no-store");
    String msg = EnglishAnswers.say(req, r.refused() != null ? r.refused() : "로그인이 필요하다");
    res.getOutputStream()
        .write(
            ("{\"error\":\""
                    + msg.replace("\\", "\\\\").replace("\"", "\\\"")
                    + "\",\"login\":true}")
                .getBytes(StandardCharsets.UTF_8));
  }
}
