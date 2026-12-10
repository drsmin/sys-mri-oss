package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;

import io.github.drsmin.sysmri.core.mri.MriDiff;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotReports;
import io.github.drsmin.sysmri.mcp.Tool;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import java.util.List;

/**
 * 결과서 "지난 분석 대비"(D-074·D-075)·"분석 추이"(D-077) 도구. core {@link SnapshotReports#mriDiffAnswer}·{@link
 * SnapshotReports#mriTrendAnswer} 만 부른다 — 웹 {@code /api/mri-diff}·{@code /api/mri-trend} 와 같은 답. 지난
 * 분석·추이 회차는 서버를 띄울 때 {@code --prev}·{@code --trend} 로 붙는다(도구 인자로 파일 경로를 받지 않는다).
 */
final class MriTools {

  private static final int MAX_LIMIT = 500;

  private final SnapshotContext ctx;

  MriTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(mriDiff(), mriTrend());
  }

  private Tool mriTrend() {
    return new Tool(
        "mri_trend",
        "여러 회차 분석 추이(결과서 \"분석 추이\" 장과 같은 값): 회차(rounds: 작성일 순, 마지막이 이번 분석·앞 회차 대비 추가·삭제·변경 수·"
            + "ruleGaps)와 지표별 회차 값(series: 분석 파일·화면·진입점·거래코드·테이블·지원 종료·구식 기술·비정형 거래·현대화 난이도·빠른 성과 "
            + "후보·모듈 수·취약 기술·높음 소견, values 는 회차 순, delta 는 처음 대비)와 거래별 난이도 추이(transactions: 화면·진입점마다 "
            + "회차별 점수·등급·처음 대비·등급 변화, 마지막 회차 점수 높은 순 limit 개, transactionsTotal 은 전체 수). \"분기마다 난이도가 줄고 "
            + "있나\", \"취약 기술이 언제 늘었나\", \"계좌 이체 거래가 언제 어려워졌나\" 질문에 쓴다. 값은 각 회차 결과서가 그때 규칙 판으로 계산한 것이라, ruleGaps 가 있는 회차의 변화에는 규칙 탓이 섞일 수 "
            + "있으니 답에 그 사실을 밝힌다. available=false 면 서버에 추이 회차가 없다(hint).",
        object(
            List.of(),
            "series",
            str("이 지표만(비면 전부, 예: 현대화 난이도)"),
            "transaction",
            str("이 거래만(거래 이름 또는 화면 열쇠, 비면 전부)"),
            "limit",
            integer("거래 행 수", SnapshotReports.TREND_TX_LIMIT, MAX_LIMIT)),
        a ->
            SnapshotReports.mriTrendAnswer(
                ctx,
                a.string("series", ""),
                a.string("transaction", ""),
                a.integer("limit", SnapshotReports.TREND_TX_LIMIT, MAX_LIMIT)));
  }

  private Tool mriDiff() {
    return new Tool(
        "mri_diff",
        "지난 분석 대비(결과서 3장과 같은 비교): 지표 변화(metrics)·분야별 추가·삭제·변경 수(areas)·항목 변화(changes: 분야·구분·항목·지난·"
            + "이번). 분야는 모듈·화면·진입점·거래코드·테이블·데이터 접근(CRUD)·거래 패턴·현대화 난이도·기술 스택·주요 소견. \"지난번보다 뭐가 "
            + "바뀌었나\", \"새로 생긴 화면·테이블은\", \"새 소견은\" 질문에 쓴다. method=recomputed 면 지난 그래프를 이번 규칙으로 다시 계산한 것이라 "
            + "변화는 원문 변화뿐이고, method=digest 면 지난 결과서 요지 파일과 견준 것이다 — ruleGaps 가 있으면 규칙 판이 달라 "
            + "ruleAffectedAreas 분야의 변화에 규칙 탓이 섞일 수 있으니 답에 그 사실을 밝힌다. available=false 면 서버에 지난 분석이 없다(hint).",
        object(
            List.of(),
            "area",
            str("이 분야만(비면 전부): " + String.join(" · ", MriDiff.AREAS)),
            "limit",
            integer("항목 변화 행 수", 100, MAX_LIMIT)),
        this::run);
  }

  private java.util.Map<String, Object> run(ToolArgs a) {
    return SnapshotReports.mriDiffAnswer(
        ctx, a.string("area", ""), a.integer("limit", 100, MAX_LIMIT));
  }
}
