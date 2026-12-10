package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.next;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;

import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.PatternMaps;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.mcp.Tool;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import java.util.List;
import java.util.Map;

/**
 * 거래 패턴 도구(FR-80~86, D-021): 패턴 통계·거래 하나·검토 대기열. core {@code PatternClassifier} 를 감싸기만 하고 모양은 core
 * {@link PatternMaps}. 읽기 전용이다 — 변형 승인·패턴 등록·예외 표시는 사람이 CLI({@code sysmri review})로 한다(FR-84·87).
 */
final class PatternTools {

  private static final int MAX_LIMIT = 100;

  private final SnapshotContext ctx;

  PatternTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(listPatterns(), getTransaction(), listReviewQueue());
  }

  private Tool listPatterns() {
    return new Tool(
        "list_patterns",
        "시스템의 거래 패턴 한눈에: 정식 패턴(단계 순서)별 거래 수·완전 일치 수·평균 일치율, 미분류 거래, 비정형 비율, 검토 대기 수. "
            + "\"이 시스템은 어떤 구조로 짜였나\", \"정형/비정형 비율은\" 같은 질문의 첫 호출. 비정형을 찾으려면 list_review_queue.",
        object(List.of(), "system", str("시스템 id. 이 서버는 스냅샷 하나만 보므로 생략한다")),
        this::runList);
  }

  private Map<String, Object> runList(ToolArgs a) {
    checkSystem(a);
    Map<String, Object> m = PatternMaps.patterns(ctx.classification(), 10);
    m.put(
        "next",
        next(
            "list_review_queue",
            "표준에서 벗어난 거래(검토 대기열)",
            "threshold",
            ctx.classification().rules().threshold()));
    return m;
  }

  private Tool getTransaction() {
    return new Tool(
        "get_transaction",
        "거래 하나(진입점 화면·URL)가 표준 패턴을 따르는지: 관측 단계 순서, 분류 패턴과 기대 단계, 일치율, 어긋난 단계(누락·추가·순서 — 노드와 "
            + "파일:줄), 단계마다 판정 근거, 끝점 테이블·CRUD, 대표 경로. entry 는 노드 id(jsp:/WEB-INF/…)나 화면 파일 이름·화면 이름 일부.",
        object(List.of("entry"), "entry", str("진입점 id 또는 그 일부(예 balance.jsp, TR0201, 잔액 조회)")),
        this::runTransaction);
  }

  private Map<String, Object> runTransaction(ToolArgs a) {
    String entry = ctx.classifier().resolveEntry(a.string("entry"));
    Transaction t =
        ctx.classification().find(entry).orElseGet(() -> ctx.classifier().classify(entry));
    Map<String, Object> m = PatternMaps.transaction(t, ctx.classification().rules().threshold());
    if (!t.flows().isEmpty()) {
      m.put("next", next("trace_flow", "경로 전체와 홉별 근거", "entry", entry));
    }
    return m;
  }

  private Tool listReviewQueue() {
    return new Tool(
        "list_review_queue",
        "검토 대기열(FR-83): 표준 패턴에서 벗어난 비정형 거래 — 미분류, 필수 단계 누락(일치율과 상관없이), 일치율 < threshold. 일치율 낮은 순. "
            + "\"표준 흐름에서 벗어난 화면·거래를 찾아줘\" 질문은 이것 한 번으로 답한다 — 항목마다 어긋난 단계·관측 단계 순서·단계별 파일:줄(steps)·"
            + "끝점 테이블 CRUD 가 이미 있다. 판정 근거(어떤 규칙이 맞았나)·대표 경로까지 필요할 때만 get_transaction. 사람이 예외로 표시한 거래는 빠진다.",
        object(
            List.of(),
            "threshold",
            integer("일치율 임계값(%). 기본은 규칙 파일 값(보통 80)", 80, 100),
            "limit",
            integer("결과 상한", 20, MAX_LIMIT)),
        this::runQueue);
  }

  private Map<String, Object> runQueue(ToolArgs a) {
    Classification c = ctx.classification();
    int threshold = a.integer("threshold", c.rules().threshold(), 100);
    int limit = a.integer("limit", 20, MAX_LIMIT);
    List<Transaction> queue = c.reviewQueue(threshold);
    Map<String, Object> m = PatternMaps.queue(c, threshold, limit);
    m.put(
        "howToResolve",
        "검토는 사람이 한다: sysmri review approve <entry>(허용 변형) · review register <id>(새 정식 패턴) · review except <entry>(의도된 비정형)");
    if (!queue.isEmpty()) {
      m.put("next", next("get_transaction", "어긋난 단계의 노드·파일:줄", "entry", queue.get(0).entry()));
    }
    return m;
  }

  private void checkSystem(ToolArgs a) {
    if (a.has("system") && !a.string("system").equals(ctx.ref().systemId())) {
      throw new IllegalArgumentException(
          "이 서버는 시스템 " + ctx.ref().systemId() + " 스냅샷만 본다: " + a.string("system"));
    }
  }
}
