package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;

import io.github.drsmin.sysmri.core.size.SizeMaps;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotReports;
import io.github.drsmin.sysmri.mcp.Tool;
import java.util.List;

/**
 * 시스템 규모(D-128) 도구. core {@link SnapshotReports#sizeAnswer} 만 부른다 — 웹 {@code /api/size}·결과서 "시스템
 * 규모" 장과 같은 값.
 */
final class SizeTools {

  private static final int MAX_LIMIT = 500;

  private final SnapshotContext ctx;

  SizeTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(systemSize());
  }

  private Tool systemSize() {
    return new Tool(
        "system_size",
        "시스템 규모: 소스량(summary·languages: 언어별 파일·전체/코드/주석/빈 줄, 시험·생성·들여온 코드는 따로), 모듈별 규모(modules), "
            + "기능 수(summary.features: 화면·API·거래코드·배치·처리 단위·테이블·SQL·클래스·메서드), 기능점수 근사(summary.functionPoints: "
            + "SW사업 대가산정 가이드 간이법 가중치로 EI·EO·EQ·ILF·EIF 수와 FP, 단가 × 보정 = 개발원가 참고값), 처리 단위별 근거(units), 테이블별 ILF·EIF(data). "
            + "\"소스 몇 줄\", \"화면·거래 몇 개\", \"기능점수\", \"사업 규모·개발비 가늠\" 질문에 쓴다. 기능점수·원가는 추정이라고 함께 말한다(limits).",
        object(
            List.of(),
            "kind",
            str("처리 단위 종류만: 화면·API·거래코드·배치(비면 전부)"),
            "type",
            str("기능 유형만: EI·EO·EQ·NONE(비면 전부)"),
            "q",
            str("처리 이름·부르는 곳·위치·테이블에 든 낱말(비면 전부)"),
            "limit",
            integer("처리 단위·테이블 행 수", 50, MAX_LIMIT)),
        a ->
            SnapshotReports.sizeAnswer(
                ctx,
                new SizeMaps.Filter(a.string("kind", ""), a.string("type", ""), a.string("q", "")),
                a.integer("limit", 50, MAX_LIMIT)));
  }
}
