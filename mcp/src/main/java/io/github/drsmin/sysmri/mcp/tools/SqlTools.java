package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;

import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotReports;
import io.github.drsmin.sysmri.core.tuning.SqlRule;
import io.github.drsmin.sysmri.mcp.Tool;
import java.util.List;

/**
 * SQL 튜닝 포인트(D-102) 도구. core {@link SnapshotReports#sqlTuningAnswer} 만 부른다 — 웹 {@code
 * /api/sql-tuning}·결과서 "SQL 튜닝 포인트" 장과 같은 값. 실측 파일은 서버를 띄울 때 {@code --sql-stats} 로 붙는다(도구 인자로 파일
 * 경로를 받지 않는다). DDL 은 {@code --ddl}(D-103).
 */
final class SqlTools {

  private static final int MAX_LIMIT = 300;

  private final SnapshotContext ctx;

  SqlTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(sqlTuning());
  }

  private Tool sqlTuning() {
    return new Tool(
        "sql_tuning",
        "SQL 튜닝 포인트: 모은 SQL(매퍼 XML·JSP·JDBC)에 정적 규칙을 건 소견(findings: 규칙·중요도·확인 수준·SQL 문장 id·위치 파일:줄·"
            + "코드 근거 site(반복문 안 호출)·근거 조각·닿는 화면·거래·실측·왜·권고)과 집계(byLevel·byCertainty·byRule). \"느린 SQL 이 "
            + "어디냐\", \"인덱스 못 타는 조건\", \"${} 쓰는 SQL\", \"N+1\", \"이 거래의 SQL 튜닝 포인트\" 질문에 쓴다. 확인 수준을 답에 꼭 "
            + "밝힌다: 확정(실측) = 운영 실측이 맞음, 확정(문장) = 원문에 그 모양이 있음(영향은 데이터·인덱스에 달림), 추정 = 구조로 미루어 "
            + "본 것이라 실행 계획으로 확인해야 함. measured.sources 가 비면 실측 없이 정적 분석만 한 것이다. ddl 이 비어 있지 않으면 "
            + "DDL 인덱스로 조건 컬럼을 확인한 것이다(index.missing, 근거 끝 \"DDL: …\"). 규칙: "
            + String.join(", ", SqlRule.ids()),
        object(
            List.of(),
            "rule",
            str("이 규칙만(예 like.leading, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "certainty",
            str("이 확인 수준만: measured(확정 실측)·statement(확정 문장)·inferred(추정), 비면 전부"),
            "q",
            str("SQL 문장 id·파일·화면·거래에 든 낱말(예 roleMng, 비면 전부)"),
            "limit",
            integer("소견 행 수", 50, MAX_LIMIT)),
        a ->
            SnapshotReports.sqlTuningAnswer(
                ctx,
                a.string("rule", ""),
                a.string("level", ""),
                a.string("certainty", ""),
                a.string("q", ""),
                a.integer("limit", 50, MAX_LIMIT)));
  }
}
