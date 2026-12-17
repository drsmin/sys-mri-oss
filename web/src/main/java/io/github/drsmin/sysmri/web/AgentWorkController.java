package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.fix.FixDecisionStore;
import io.github.drsmin.sysmri.core.guide.GuideMarkdown;
import io.github.drsmin.sysmri.core.prompt.ModernBrief;
import io.github.drsmin.sysmri.core.prompt.PromptArchive;
import io.github.drsmin.sysmri.core.prompt.PromptBundle;
import io.github.drsmin.sysmri.core.snapshot.SnapshotAgentWork;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.text.EnglishTexts;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 웹 "에이전트 작업" 화면(D-152): 지침 파일(AGENTS.md·CLAUDE.md) 미리 보기·내려받기, 작업 지시서(D-125) 카드·카드별 프롬프트·지난 스냅샷 대비
 * 해소, 판단(오탐·받아들임…) 기록. 판단 쓰기는 예외 목록 쓰기(D-078)와 같은 규칙 — 같은 출처 화면·로그인을 켰으면 편집 역할·판 충돌 거절.
 */
@RestController
@RequestMapping("/api")
class AgentWorkController {

  /** 판단 파일(없으면 판단은 보기만). */
  record Access(Path file) {}

  private final WebSystems systems;
  private final AuthState auth;
  private final FixDecisionStore store;

  AgentWorkController(WebSystems systems, AuthState auth, Access access) {
    this.systems = systems;
    this.auth = auth;
    this.store = access.file() == null ? null : new FixDecisionStore(access.file());
  }

  private SnapshotContext ctx() {
    return systems.current();
  }

  /** 지침 파일 미리 보기(글과 요약). */
  @GetMapping("/agent-guide")
  Map<String, Object> guide(
      @RequestParam(defaultValue = "agents") String file, HttpServletRequest req) {
    return SnapshotAgentWork.guideAnswer(ctx(), GuideMarkdown.Kind.of(file), english(req));
  }

  /** 지침 파일 내려받기(AGENTS.md·CLAUDE.md 이름 그대로). */
  @GetMapping("/agent-guide/download")
  ResponseEntity<byte[]> download(
      @RequestParam(defaultValue = "agents") String file, HttpServletRequest req) {
    GuideMarkdown.Kind k = GuideMarkdown.Kind.of(file);
    byte[] body =
        SnapshotAgentWork.guideMarkdown(ctx(), k, english(req)).getBytes(StandardCharsets.UTF_8);
    HttpHeaders h = new HttpHeaders();
    h.setContentType(new MediaType("text", "markdown", StandardCharsets.UTF_8));
    h.setContentDisposition(
        ContentDisposition.attachment().filename(k.file(), StandardCharsets.UTF_8).build());
    return new ResponseEntity<>(body, h, HttpStatus.OK);
  }

  /**
   * 작업 단위 프롬프트 묶음(D-155) 미리 보기: 목록과 글.
   *
   * @param unit transaction·finding·all
   * @param id 프롬프트 하나(비면 전부)
   */
  @GetMapping("/agent-prompts")
  Map<String, Object> prompts(
      @RequestParam(required = false) String unit,
      @RequestParam(required = false) String area,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String id,
      @RequestParam(defaultValue = "300") int limit,
      HttpServletRequest req)
      throws IOException {
    PromptBundle b = bundle(unit, area, level, id, Math.max(1, Math.min(limit, 2000)), req);
    Map<String, Object> m = PromptArchive.answer(b, true);
    m.put("decisions", store != null);
    return m;
  }

  /** 묶음 내려받기: {@code id} 가 있으면 그 md 하나, 없으면 zip(목차·prompts.json·프롬프트 전부). */
  @GetMapping("/agent-prompts/download")
  ResponseEntity<byte[]> promptsDownload(
      @RequestParam(required = false) String unit,
      @RequestParam(required = false) String area,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String id,
      HttpServletRequest req)
      throws IOException {
    PromptBundle b = bundle(unit, area, level, id, Integer.MAX_VALUE, req);
    HttpHeaders h = new HttpHeaders();
    byte[] body;
    String name;
    if (id != null && !id.isBlank()) {
      if (b.prompts().isEmpty()) {
        return new ResponseEntity<>(new byte[0], HttpStatus.NOT_FOUND);
      }
      PromptBundle.Prompt p = b.prompts().get(0);
      body = p.markdown().getBytes(StandardCharsets.UTF_8);
      name = p.file().substring(p.file().lastIndexOf('/') + 1);
      h.setContentType(new MediaType("text", "markdown", StandardCharsets.UTF_8));
    } else {
      body = PromptArchive.zip(b);
      name = "sysmri-prompts-" + ctx().ref().systemId() + "-" + ctx().ref().snapshotId() + ".zip";
      h.setContentType(MediaType.parseMediaType("application/zip"));
    }
    h.setContentDisposition(
        ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build());
    return new ResponseEntity<>(body, h, HttpStatus.OK);
  }

  private PromptBundle bundle(
      String unit, String area, String level, String id, int limit, HttpServletRequest req)
      throws IOException {
    Map<String, String> decided = store == null ? Map.of() : store.decisions();
    return SnapshotAgentWork.prompts(
        ctx(),
        new SnapshotAgentWork.PromptAsk(area, level, unit, limit, id == null ? "" : id, decided),
        english(req));
  }

  /** 거래별 현대화 브리프(D-156) 미리 보기: 목록과 글(현대화 순서). */
  @GetMapping("/modern-brief")
  Map<String, Object> briefs(
      @RequestParam(required = false) String id,
      @RequestParam(defaultValue = "300") int limit,
      HttpServletRequest req)
      throws IOException {
    Map<String, Object> m = brief(id, Math.max(1, Math.min(limit, 2000)), req).answer(true);
    m.put("decisions", store != null);
    return m;
  }

  /** 브리프 내려받기: {@code id} 가 있으면 그 md 하나, 없으면 zip(목차·briefs.json·브리프 전부). */
  @GetMapping("/modern-brief/download")
  ResponseEntity<byte[]> briefsDownload(
      @RequestParam(required = false) String id, HttpServletRequest req) throws IOException {
    ModernBrief b = brief(id, Integer.MAX_VALUE, req);
    HttpHeaders h = new HttpHeaders();
    byte[] body;
    String name;
    if (id != null && !id.isBlank()) {
      if (b.briefs().isEmpty()) {
        return new ResponseEntity<>(new byte[0], HttpStatus.NOT_FOUND);
      }
      ModernBrief.Brief one = b.briefs().get(0);
      body = one.markdown().getBytes(StandardCharsets.UTF_8);
      name = one.file().substring(one.file().lastIndexOf('/') + 1);
      h.setContentType(new MediaType("text", "markdown", StandardCharsets.UTF_8));
    } else {
      body = b.zip();
      name = "sysmri-briefs-" + ctx().ref().systemId() + "-" + ctx().ref().snapshotId() + ".zip";
      h.setContentType(MediaType.parseMediaType("application/zip"));
    }
    h.setContentDisposition(
        ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build());
    return new ResponseEntity<>(body, h, HttpStatus.OK);
  }

  private ModernBrief brief(String id, int limit, HttpServletRequest req) throws IOException {
    Map<String, String> decided = store == null ? Map.of() : store.decisions();
    return SnapshotAgentWork.briefs(
        ctx(), new SnapshotAgentWork.BriefAsk(limit, id == null ? "" : id, decided), english(req));
  }

  /** 작업 카드. {@code prev} = 견줄 스냅샷 id(비면 띄울 때 붙인 지난 분석, {@code none} 이면 견주지 않음). */
  @GetMapping("/fix-plan")
  Map<String, Object> plan(
      @RequestParam(required = false) String area,
      @RequestParam(required = false) String level,
      @RequestParam(required = false) String prev,
      @RequestParam(defaultValue = "500") int limit,
      @RequestParam(defaultValue = "true") boolean prompts,
      HttpServletRequest req)
      throws IOException {
    SnapshotContext ctx = ctx();
    SnapshotContext before = SnapshotAgentWork.snapshot(ctx, prev);
    if (before == ctx) {
      before = null;
    }
    Map<String, String> decided = store == null ? Map.of() : store.decisions();
    Map<String, Object> m =
        SnapshotAgentWork.fixPlanAnswer(
            ctx,
            new SnapshotAgentWork.PlanAsk(
                area, level, Math.max(1, Math.min(limit, 2000)), before, decided, prompts),
            english(req));
    m.put("previousSnapshot", before == null ? null : before.ref().snapshotId());
    m.put("decisions", decisionState(req));
    return m;
  }

  /**
   * 판단 하나 적기·지우기.
   *
   * @param id 작업 ID
   * @param kind 오탐·받아들임·사람 확인 필요·못 고침, 비면 지운다
   * @param reason 이유
   * @param version 화면이 본 판
   * @param by 변경자(로그인을 켰으면 무시)
   */
  record DecisionBody(String id, String kind, String reason, String version, String by) {}

  @PostMapping("/fix-plan/decisions")
  ResponseEntity<Map<String, Object>> decide(@RequestBody DecisionBody b, HttpServletRequest req)
      throws IOException {
    if (store == null) {
      return error(HttpStatus.FORBIDDEN, EnglishAnswers.say(req, noFileHint()));
    }
    String refused = ExceptionController.sameOrigin(req);
    if (refused == null) {
      refused = roleRefusal(req);
    }
    if (refused != null) {
      return error(HttpStatus.FORBIDDEN, EnglishAnswers.say(req, refused));
    }
    String version;
    try {
      version = store.put(b.id(), b.kind(), b.reason(), changer(req, b.by()), b.version());
    } catch (FixDecisionStore.Conflict e) {
      ResponseEntity<Map<String, Object>> res =
          error(HttpStatus.CONFLICT, EnglishAnswers.say(req, e.getMessage()));
      res.getBody().put("conflict", true);
      res.getBody().put("version", store.version());
      return res;
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("ok", true);
    m.put("version", version);
    return ResponseEntity.ok(m);
  }

  private Map<String, Object> decisionState(HttpServletRequest req) throws IOException {
    Map<String, Object> d = new LinkedHashMap<>();
    d.put("configured", store != null);
    if (store == null) {
      d.put("writable", false);
      d.put("hint", noFileHint());
      return d;
    }
    String role = roleRefusal(req);
    d.put("writable", role == null);
    d.put("file", store.file().getFileName().toString());
    d.put("version", store.version());
    if (role != null) {
      d.put("hint", role);
    }
    return d;
  }

  private static String noFileHint() {
    return "판단 파일 없이 띄웠다 — serve·server 에 --fix-decisions <판단.txt> 를 주면 화면에서 판단을 적는다(--db 로 띄우면 그 옆 fix-decisions.txt)";
  }

  private String roleRefusal(HttpServletRequest req) {
    if (!auth.enabled()) {
      return null;
    }
    if (!(req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal p)) {
      return "로그인이 필요하다";
    }
    return p.editor() ? null : "판단은 편집(editor) 역할만 적는다 — " + p.id() + " 은 보기 전용(viewer)";
  }

  private String changer(HttpServletRequest req, String typed) {
    if (auth.enabled() && req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal p) {
      return p.id();
    }
    return typed;
  }

  private static boolean english(HttpServletRequest r) {
    return EnglishTexts.wantsEnglish(r.getParameter("lang"), r.getHeader("Accept-Language"));
  }

  private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("error", message);
    return ResponseEntity.status(status).body(m);
  }
}
