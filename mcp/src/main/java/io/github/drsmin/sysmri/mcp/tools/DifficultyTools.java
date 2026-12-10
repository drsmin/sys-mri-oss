package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.choice;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.next;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;

import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotReports;
import io.github.drsmin.sysmri.mcp.Tool;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import java.util.List;
import java.util.Map;

/**
 * 현대화 난이도 도구(FR-110~114, D-025). core {@link SnapshotReports#difficulty} 만 부른다 — 웹 {@code
 * /api/difficulty} 와 같은 답. 점수는 결정론 계산이다: LLM 은 점수를 정하지 않고 근거(factors)를 읽어 설명만 한다(FR-115).
 */
final class DifficultyTools {

  private static final int MAX_LIMIT = 200;

  private final SnapshotContext ctx;

  DifficultyTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(difficultyScores());
  }

  private Tool difficultyScores() {
    return new Tool(
        "difficulty_scores",
        "현대화 난이도 점수(0~100, 높을수록 어렵다): 거래(진입점 하나)·모듈별 총점과 구성 요소 — 복잡도(경로·메서드·SQL·동적 SQL·쓰기 "
            + "테이블), 비정형(패턴 일치율), 의존성(MCI·거래코드·전문 레이아웃·공유 테이블·공유 코드), 기술 부채(EOL·취약 스택). 기본 "
            + "순서 easy_first 가 곧 현대화 순서 제안(쉬운 것·의존 적은 것 먼저, quickWin=빠른 성과 후보). 모듈의 shared=true 는 여러 거래가 "
            + "지나는 공유 모듈(먼저 바꾸면 영향 큼). entry 를 주면 그 거래의 항목별 근거(개수·점수·내용). \"어디부터 현대화할까\", "
            + "\"가장 어려운 화면은\", \"이 화면은 왜 어렵나\" 질문에 쓴다. 점수는 가중치 파일로 계산한 값이라 답에 weights 판을 밝힌다.",
        object(
            List.of(),
            "scope",
            choice("transaction(거래별) 또는 module(모듈별)", "transaction", "transaction", "module"),
            "order",
            choice(
                "easy_first(현대화 순서) 또는 hard_first(어려운 것부터)",
                "easy_first",
                "easy_first",
                "hard_first"),
            "limit",
            integer("행 수", 20, MAX_LIMIT),
            "entry",
            str("진입점 id 하나(예 jsp:/WEB-INF/jsp/account/balance.jsp) — 그 거래의 항목별 근거"),
            "factors",
            choice("거래 목록에도 항목 근거를 실을까", "false", "false", "true")),
        this::run);
  }

  private Map<String, Object> run(ToolArgs a) {
    String entry = a.string("entry", null);
    Map<String, Object> m =
        SnapshotReports.difficulty(
            ctx,
            a.string("scope", "transaction"),
            a.string("order", "easy_first"),
            a.integer("limit", 20, MAX_LIMIT),
            "true".equals(a.string("factors", "false")),
            entry);
    if (entry != null && !entry.isBlank()) {
      m.put("next", next("get_transaction", "이 거래의 단계·패턴 어긋남", "entry", entry));
    }
    return m;
  }
}
