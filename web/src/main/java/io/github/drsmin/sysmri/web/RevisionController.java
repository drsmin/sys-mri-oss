package io.github.drsmin.sysmri.web;

import io.github.drsmin.sysmri.core.revision.GitRevisions;
import io.github.drsmin.sysmri.core.revision.RevisionJobs;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.core.store.SnapshotInfo;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 웹에서 브랜치·태그·커밋을 골라 분석하기(D-130). 기본 꺼짐 — {@code serve|server --branch-analysis} 로 켠다. 켜도 git 은 원문
 * 루트의 저장소를 읽기만 하고, 고른 리비전은 작업 폴더에 따로 꺼내 분석해 같은 스냅샷 저장소에 {@code git-<이름>-<커밋>} 으로 둔다. 맡기기(POST)는 예외
 * 목록 쓰기(D-078)와 같은 규칙: 같은 출처 화면({@code X-Sysmri-Write})·로그인을 켰으면 편집(editor) 역할만.
 */
@RestController
@RequestMapping("/api")
class RevisionController {

  /** 켜졌으면 작업 관리자, 꺼졌으면 null 을 담는다(빈은 null 일 수 없다). */
  record Access(RevisionJobs jobs) {}

  private final Access access;
  private final WebSystems systems;
  private final AuthState auth;

  RevisionController(Access access, WebSystems systems, AuthState auth) {
    this.access = access;
    this.systems = systems;
    this.auth = auth;
  }

  /** 맡길 때 화면이 보내는 것. */
  record SubmitBody(String rev, Boolean force) {}

  /** 기준 시스템(브랜치 분석 스냅샷을 보고 있어도 그 앞 시스템). */
  private String baseId() {
    return SnapshotSystems.baseOf(systems.currentId());
  }

  /** 브랜치·태그 목록과 작업·지난 브랜치 분석. 꺼져 있으면 git 을 부르지 않고 켜는 법만. */
  @GetMapping("/revisions")
  Map<String, Object> list(HttpServletRequest req) {
    Map<String, Object> m = head(req);
    if (access.jobs() == null) {
      return m;
    }
    String base = baseId();
    SnapshotContext ctx = systems.all().get(base);
    m.put("system", base);
    m.put("current", ctx.ref().snapshotId());
    if (ctx.sourceRoot() == null) {
      m.put("available", false);
      m.put("hint", "원문 루트가 없어 저장소를 모른다 — serve 를 --root <git 원문 폴더> 로 띄운다");
      return m;
    }
    try {
      GitRevisions.Repo repo = GitRevisions.open(ctx.sourceRoot());
      List<GitRevisions.Ref> refs = GitRevisions.refs(repo);
      Map<String, String> saved = savedByCommit(ctx);
      m.put("available", true);
      m.put("repo", repoMap(repo));
      List<Map<String, Object>> rows = new ArrayList<>();
      for (GitRevisions.Ref r : refs) {
        rows.add(refMap(r, saved));
      }
      m.put("refs", rows);
      m.put("truncated", refs.size() >= GitRevisions.MAX_REFS);
    } catch (IOException e) {
      m.put("available", false);
      m.put("hint", e.getMessage());
    }
    m.put("saved", savedList(ctx, base));
    m.put("jobs", jobs(ctx));
    return m;
  }

  /** 작업 상태만(화면이 돌고 있는 동안 되풀이해 묻는다 — git 을 부르지 않는다). */
  @GetMapping("/revision-jobs")
  Map<String, Object> jobsOnly() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("enabled", access.jobs() != null);
    if (access.jobs() != null) {
      SnapshotContext ctx = systems.all().get(baseId());
      m.put("jobs", jobs(ctx));
      m.put("busy", access.jobs().busy());
    }
    return m;
  }

  /** 분석을 맡긴다. 202 와 작업. */
  @PostMapping("/revisions")
  ResponseEntity<Map<String, Object>> submit(
      @RequestBody(required = false) SubmitBody b, HttpServletRequest req) {
    if (access.jobs() == null) {
      return error(HttpStatus.FORBIDDEN, "브랜치 분석이 꺼져 있다 — serve 를 --branch-analysis 로 띄운다");
    }
    String refused = ExceptionController.sameOrigin(req);
    if (refused == null) {
      refused = roleRefusal(req);
    }
    if (refused != null) {
      return error(HttpStatus.FORBIDDEN, refused);
    }
    String base = baseId();
    SnapshotContext ctx = systems.all().get(base);
    try {
      RevisionJobs.Job job =
          access
              .jobs()
              .submit(
                  ctx,
                  b == null ? null : b.rev(),
                  b != null && Boolean.TRUE.equals(b.force()),
                  user(req),
                  (j, ref) ->
                      systems
                          .all()
                          .addSnapshot(base, ref.snapshotId(), j.revision().label(), j.root()));
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("job", jobMap(job));
      return ResponseEntity.status(HttpStatus.ACCEPTED).body(m);
    } catch (IllegalArgumentException e) {
      return error(HttpStatus.BAD_REQUEST, e.getMessage());
    } catch (IllegalStateException e) {
      return error(HttpStatus.CONFLICT, e.getMessage());
    } catch (IOException e) {
      return error(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
    }
  }

  private Map<String, Object> head(HttpServletRequest req) {
    Map<String, Object> m = new LinkedHashMap<>();
    boolean on = access.jobs() != null;
    m.put("enabled", on);
    String role = roleRefusal(req);
    m.put("writable", on && role == null);
    if (!on) {
      m.put(
          "hint",
          "브랜치 분석이 꺼져 있다 — serve(또는 server)를 --branch-analysis 로 띄우면 이 화면에서 브랜치를 골라 분석한다. 지금은 CLI 로"
              + " 그 브랜치를 체크아웃해 analyze --out <같은 .db> --snapshot <id> 로 저장하면 스냅샷 비교에서 고를 수 있다");
    } else if (role != null) {
      m.put("hint", role);
    }
    return m;
  }

  /** 로그인을 켰으면 편집 역할인가. 아니면 거절 이유. 꺼져 있으면 null. */
  private String roleRefusal(HttpServletRequest req) {
    if (!auth.enabled()) {
      return null;
    }
    if (!(req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal p)) {
      return "로그인이 필요하다";
    }
    return p.editor() ? null : "브랜치 분석은 편집(editor) 역할만 맡긴다 — " + p.id() + " 은 보기 전용(viewer)";
  }

  private String user(HttpServletRequest req) {
    return auth.enabled() && req.getAttribute(AuthState.ATTR) instanceof AuthState.Principal p
        ? p.id()
        : null;
  }

  private List<Map<String, Object>> jobs(SnapshotContext ctx) {
    List<Map<String, Object>> l = new ArrayList<>();
    for (RevisionJobs.Job j : access.jobs().jobs(ctx.ref().systemId())) {
      l.add(jobMap(j));
    }
    return l;
  }

  private Map<String, Object> jobMap(RevisionJobs.Job j) {
    Map<String, Object> m = j.toMap();
    if (j.state() == RevisionJobs.State.DONE) {
      m.put("open", baseId() + SnapshotSystems.SNAPSHOT_SEPARATOR + j.snapshot());
    }
    return m;
  }

  private static Map<String, Object> repoMap(GitRevisions.Repo r) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("top", r.top().toString());
    m.put("prefix", r.prefix());
    m.put("head", r.head());
    m.put("headRef", r.headRef());
    return m;
  }

  private static Map<String, Object> refMap(GitRevisions.Ref r, Map<String, String> saved) {
    Map<String, Object> o = new LinkedHashMap<>();
    o.put("kind", r.kind());
    o.put("name", r.name());
    o.put("sha", r.sha());
    o.put("date", r.time() == 0 ? null : Instant.ofEpochSecond(r.time()).toString());
    o.put("subject", r.subject());
    String snap = saved.get(r.sha().length() >= 8 ? r.sha().substring(0, 8) : r.sha());
    if (snap != null) {
      o.put("snapshot", snap);
    }
    return o;
  }

  /** 저장해 둔 {@code git-…} 스냅샷: 커밋 앞 8자리 → 스냅샷 id(가장 늦게 저장한 것). */
  private static Map<String, String> savedByCommit(SnapshotContext ctx) {
    Map<String, String> m = new HashMap<>();
    for (SnapshotInfo s : gitSnapshots(ctx)) {
      String id = s.ref().snapshotId();
      int dash = id.lastIndexOf('-');
      if (dash > 0) {
        m.put(id.substring(dash + 1), id);
      }
    }
    return m;
  }

  private static List<Map<String, Object>> savedList(SnapshotContext ctx, String base) {
    List<Map<String, Object>> l = new ArrayList<>();
    for (SnapshotInfo s : gitSnapshots(ctx)) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put("snapshot", s.ref().snapshotId());
      o.put("savedAt", s.savedAt().toString());
      o.put("nodes", s.nodeCount());
      o.put("edges", s.edgeCount());
      o.put("open", base + SnapshotSystems.SNAPSHOT_SEPARATOR + s.ref().snapshotId());
      l.add(o);
    }
    return l;
  }

  /** 이 시스템의 브랜치 분석 스냅샷(저장 시각 순). */
  private static List<SnapshotInfo> gitSnapshots(SnapshotContext ctx) {
    List<SnapshotInfo> l = new ArrayList<>();
    for (SnapshotInfo s : ctx.store().snapshots(ctx.ref().systemId())) {
      if (s.ref().snapshotId().startsWith(RevisionJobs.PREFIX)) {
        l.add(s);
      }
    }
    l.sort(java.util.Comparator.comparing(SnapshotInfo::savedAt));
    return l;
  }

  private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("error", message);
    return ResponseEntity.status(status).body(m);
  }
}
