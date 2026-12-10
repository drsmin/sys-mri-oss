package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.stack.StackMaps;
import io.github.drsmin.sysmri.core.stack.StackVuln;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.vuln.VulnExceptionEdit;
import io.github.drsmin.sysmri.core.vuln.VulnExceptionStore;
import io.github.drsmin.sysmri.core.vuln.VulnExceptions;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 예외 목록 보기·고치기(D-078). 읽기는 늘 되고, 쓰기는 {@code serve --vuln-exceptions-writable} 로 띄웠을 때만이다. 웹 서버에서 처음
 * 생긴 쓰기라 인증 대신 세 가지로 막는다: 기본 꺼짐, 같은 출처 화면만({@code X-Sysmri-Write} 머리·{@code Origin} 확인 — 다른 사이트가 몰래
 * 보내는 요청을 막는다), 변경 이력. 고친 결과는 파일에 쓰고 판정을 바로 새로 한다.
 */
@RestController
@RequestMapping("/api")
class ExceptionController {

  /** 쓰기 요청이 화면에서 왔다는 머리(다른 사이트 폼·이미지는 이 머리를 붙일 수 없다). */
  static final String WRITE_HEADER = "X-Sysmri-Write";

  private static final int HISTORY_LIMIT = 50;

  private final ExceptionFiles files;
  private final WebSystems systems;

  private final AuthState auth;

  ExceptionController(ExceptionFiles files, WebSystems systems, AuthState auth) {
    this.files = files;
    this.systems = systems;
    this.auth = auth;
  }

  /** 이 요청이 고른 시스템의 스냅샷(D-091). */
  private SnapshotContext ctx() {
    return systems.current();
  }

  /** 로그인을 켰으면 이 사람이 고칠 수 있나(편집 역할). 아니면 거절 이유. 꺼져 있으면 null. */
  private String roleRefusal(HttpServletRequest req) {
    if (!auth.enabled()) {
      return null;
    }
    if (!(req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal p)) {
      return "로그인이 필요하다";
    }
    return p.editor() ? null : "예외 목록은 편집(editor) 역할만 고친다 — " + p.id() + " 은 보기 전용(viewer)";
  }

  /** 쓸 수 있나와 못 쓰면 이유(읽기 전용으로 띄움 · 보기 전용 역할). */
  private void writable(Map<String, Object> m, VulnExceptionStore s, HttpServletRequest req) {
    String role = roleRefusal(req);
    m.put("writable", s.writable() && role == null);
    if (!s.writable()) {
      m.put(
          "hint", "읽기 전용 — 웹에서 고치려면 serve 를 --vuln-exceptions-writable 로 띄운다(파일을 손으로 고쳐도 바로 반영된다)");
    } else if (role != null) {
      m.put("hint", role);
    }
  }

  /** 이력에 남길 변경자: 로그인을 켰으면 로그인한 사람(화면이 보낸 이름은 쓰지 않는다). */
  private String changer(HttpServletRequest req, String typed) {
    if (auth.enabled() && req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal p) {
      return p.id();
    }
    return typed;
  }

  /**
   * 바꿔 달라는 것(화면이 보낸 JSON).
   *
   * @param action add·extend·edit·delete
   * @param file 파일(목록 응답의 path)
   * @param line 줄(add 면 무시)
   * @param version 화면이 본 판
   * @param id 공지
   * @param target 대상
   * @param expires 만료일
   * @param approver 승인자
   * @param reason 사유
   * @param by 변경자
   */
  record ChangeBody(
      String action,
      String file,
      Integer line,
      String version,
      String id,
      String target,
      String expires,
      String approver,
      String reason,
      String by) {}

  /** 예외 줄 전부(파일·줄·상태·붙은 근거 수)와 파일 판·쓰기 가능 여부·최근 이력. */
  @GetMapping("/vuln-exceptions")
  Map<String, Object> list(HttpServletRequest req) throws IOException {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("configured", files.configured());
    if (auth.enabled() && req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal p) {
      m.put("user", p.id());
    }
    if (!files.configured()) {
      m.put("writable", false);
      m.put(
          "hint",
          "예외 목록 없이 띄웠다: serve --vuln-exceptions <은행.tsv>(쓰기는 --vuln-exceptions-writable 도) — 빈 파일은 첫 줄 \"# format = "
              + VulnExceptions.FORMAT
              + "\" 만 두면 된다");
      return m;
    }
    VulnExceptionStore s = files.store();
    writable(m, s, req);
    m.put("today", s.today().toString());
    List<Map<String, Object>> fs = new ArrayList<>();
    for (VulnExceptionStore.FileState f : s.files()) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("path", f.path());
      o.put("version", f.version());
      o.put("history", f.history());
      if (f.error() != null) {
        o.put("error", f.error());
      }
      fs.add(o);
    }
    m.put("files", fs);
    TechStack stack = ctx().techStack();
    Map<String, Integer> hits = new HashMap<>();
    for (StackVuln v : stack.allVulnerabilities()) {
      if (v.exception() != null) {
        hits.merge(v.exception().entry().location(), 1, Integer::sum);
      }
    }
    List<Map<String, Object>> rows = new ArrayList<>();
    for (VulnExceptions.Entry e : s.exceptions().entries()) {
      Map<String, Object> o = StackMaps.exception(s.exceptions().state(e));
      int colon = e.location().lastIndexOf(':');
      o.put("file", e.location().substring(0, colon));
      o.put("line", Integer.parseInt(e.location().substring(colon + 1)));
      o.put("hits", hits.getOrDefault(e.location(), 0));
      rows.add(o);
    }
    m.put("entries", rows);
    List<Map<String, Object>> hs = new ArrayList<>();
    for (VulnExceptionStore.HistoryEntry h : s.history(HISTORY_LIMIT)) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("at", h.at());
      o.put("by", h.by());
      o.put("from", h.from());
      o.put("action", h.action());
      o.put("location", h.location());
      o.put("before", h.before());
      o.put("after", h.after());
      hs.add(o);
    }
    m.put("history", hs);
    return m;
  }

  /** 줄 하나를 더하기·연장·수정·지우기. 판이 다르면 409, 읽기 전용이면 403, 칸이 틀리면 400(파일:줄). */
  @PostMapping("/vuln-exceptions")
  ResponseEntity<Map<String, Object>> change(@RequestBody ChangeBody b, HttpServletRequest req)
      throws IOException {
    if (!files.configured()) {
      return error(
          HttpStatus.FORBIDDEN,
          "예외 목록 없이 띄웠다 — serve --vuln-exceptions <파일> --vuln-exceptions-writable");
    }
    String refused = sameOrigin(req);
    if (refused == null) {
      refused = roleRefusal(req);
    }
    if (refused != null) {
      return error(HttpStatus.FORBIDDEN, refused);
    }
    VulnExceptionStore.Action action;
    try {
      action =
          VulnExceptionStore.Action.valueOf(String.valueOf(b.action()).toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return error(HttpStatus.BAD_REQUEST, "동작은 add·extend·edit·delete 중 하나: " + b.action());
    }
    VulnExceptionEdit.Fields f =
        action == VulnExceptionStore.Action.DELETE
            ? null
            : new VulnExceptionEdit.Fields(
                nz(b.id()), nz(b.target()), nz(b.expires()), nz(b.approver()), nz(b.reason()));
    VulnExceptionStore.Change c =
        new VulnExceptionStore.Change(
            action,
            b.file(),
            b.line() == null ? 0 : b.line(),
            nz(b.version()),
            f,
            changer(req, b.by()));
    VulnExceptionStore.Result r;
    try {
      r = files.store().apply(c, req.getRemoteAddr());
    } catch (IllegalStateException e) {
      return error(HttpStatus.FORBIDDEN, e.getMessage());
    } catch (VulnExceptionStore.Conflict e) {
      ResponseEntity<Map<String, Object>> res = error(HttpStatus.CONFLICT, e.getMessage());
      res.getBody().put("conflict", true);
      res.getBody().put("version", e.current());
      return res;
    }
    files.applied();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("ok", true);
    m.put("version", r.version());
    m.put("location", r.location());
    m.put("entries", r.exceptions().entries().size());
    return ResponseEntity.ok(m);
  }

  /** 같은 출처 화면에서 온 쓰기인가. 아니면 거절 이유. */
  static String sameOrigin(HttpServletRequest req) {
    if (!"1".equals(req.getHeader(WRITE_HEADER))) {
      return "쓰기 요청은 sysmri 화면에서만 받는다(" + WRITE_HEADER + " 머리가 없다)";
    }
    String site = req.getHeader("Sec-Fetch-Site");
    if (site != null && !site.equals("same-origin") && !site.equals("none")) {
      return "다른 사이트에서 온 쓰기 요청이다(Sec-Fetch-Site " + site + ")";
    }
    String origin = req.getHeader("Origin");
    String host = req.getHeader("Host");
    if ("null".equals(origin)) {
      return "출처를 알 수 없는 쓰기 요청이다(Origin null)";
    }
    if (origin != null && host != null) {
      String o = origin.replaceFirst("^https?://", "");
      if (!o.equalsIgnoreCase(host)) {
        return "다른 출처에서 온 쓰기 요청이다(Origin " + origin + ", Host " + host + ")";
      }
    }
    return null;
  }

  private static String nz(String s) {
    return s == null ? "" : s;
  }

  private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("error", message);
    return ResponseEntity.status(status).body(m);
  }
}
