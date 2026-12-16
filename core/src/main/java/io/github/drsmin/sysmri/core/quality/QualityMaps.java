package io.github.drsmin.sysmri.core.quality;

import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 코드 품질·테스트 커버리지(D-123) → JSON 지도(MCP {@code code_quality}·웹 {@code /api/quality}·CLI {@code
 * quality --format json})·표. 결과서 장도 같은 행 도우미를 쓴다.
 */
public final class QualityMaps {

  public static final String CERTAINTY_NOTE =
      "확정(실측) = 커버리지 보고서로 실행 여부를 잼 · 확정(문장) = 원문에서 센 값(줄·분기·중복 줄) · 추정 = 시험 호출 그래프·URL·이름으로 이은 것"
          + "(리플렉션·설정으로 부르는 시험은 놓칠 수 있다)";

  public static final String LIMITS =
      "중복은 주석·공백만 다른 복사(1형)만 잡는다. 순환 복잡도는 분기 낱말·연산자를 센 근삿값이다. 시험 연결은 정적이라 실제 실행 경로는 커버리지 보고서(--coverage: JaCoCo·Cobertura·lcov)를 넣어야 확정된다. "
          + "생성 코드·외부 라이브러리 폴더(vendor·third_party·assets/lib)는 뺀다.";

  public static final List<String> TX_HEADER =
      List.of("상태", "거래 처리 메서드", "진입점", "근거", "닿은 시험", "실측", "쓰기", "복잡도", "위치");
  public static final List<String> MODULE_HEADER =
      List.of("모듈", "업무 파일", "업무 줄", "시험 파일", "시험 줄", "시험/업무");
  public static final List<String> METHOD_HEADER = List.of("메서드", "줄", "복잡도", "매개변수", "시험", "위치");
  public static final List<String> DUP_HEADER = List.of("의미 줄", "곳", "자리", "첫 줄");
  public static final List<String> FINDING_HEADER =
      List.of("중요도", "확인 수준", "규칙", "대상", "근거", "덧붙임", "위치");

  private QualityMaps() {}

  public static List<List<String>> txRows(Quality q) {
    List<List<String>> rows = new ArrayList<>();
    for (Quality.Tx t : q.transactions()) {
      rows.add(
          List.of(
              t.state().label(),
              t.name(),
              String.join(", ", t.entries()),
              t.how(),
              String.join(", ", t.tests()),
              t.coverage(),
              t.writes() ? "쓰기" : "",
              t.complexity() == 0 ? "" : String.valueOf(t.complexity()),
              t.location()));
    }
    return rows;
  }

  public static List<List<String>> moduleRows(Quality q) {
    return q.modules().stream()
        .map(
            m ->
                List.of(
                    m.name(),
                    String.valueOf(m.files()),
                    String.valueOf(m.loc()),
                    String.valueOf(m.testFiles()),
                    String.valueOf(m.testLoc()),
                    QualityRun.pct(m.ratio())))
        .toList();
  }

  public static List<List<String>> methodRows(Quality q, int max) {
    return q.complex().stream()
        .limit(max)
        .map(
            m ->
                List.of(
                    m.name(),
                    String.valueOf(m.lines()),
                    String.valueOf(m.complexity()),
                    String.valueOf(m.params()),
                    m.tested(),
                    m.location()))
        .toList();
  }

  public static List<List<String>> dupRows(Quality q) {
    return q.dups().stream()
        .map(
            d ->
                List.of(
                    String.valueOf(d.lines()),
                    String.valueOf(d.at().size()),
                    String.join(", ", d.at()),
                    d.sample()))
        .toList();
  }

  public static List<List<String>> findingRows(Quality q) {
    return q.findings().stream().map(QualityMaps::findingRow).toList();
  }

  static List<String> findingRow(QualityFinding f) {
    return List.of(
        f.level(),
        f.certainty().label(),
        f.rule().title() + (f.variant().isEmpty() ? "" : "(" + f.variant() + ")"),
        f.target(),
        f.evidence(),
        f.note(),
        f.location());
  }

  /** 요약 수치(이름 → 값, 순서 유지). */
  public static Map<String, Object> summary(Quality q) {
    Quality.Summary s = q.summary();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("files", s.files());
    m.put("testFiles", s.testFiles());
    m.put("loc", s.loc());
    m.put("testLoc", s.testLoc());
    m.put("functions", s.functions());
    m.put("avgComplexity", s.avgComplexity());
    m.put("complexOver", s.complexOver());
    m.put("dupBlocks", s.dupBlocks());
    m.put("dupLines", s.dupLines());
    m.put("dupRatio", QualityRun.pct(s.dupRatio()));
    m.put("transactions", q.transactions().size());
    m.put("testedTransactions", q.testedTransactions());
    Map<String, Long> st = new LinkedHashMap<>();
    q.byState().forEach((k, v) -> st.put(k.label(), v));
    m.put("byState", st);
    if (s.executable() >= 0) {
      m.put("coveredLines", s.covered());
      m.put("executableLines", s.executable());
      m.put(
          "lineCoverage",
          QualityRun.pct(s.executable() == 0 ? 0 : (double) s.covered() / s.executable()));
      m.put("coverageReports", q.coverage());
    }
    if (s.skipped() > 0) {
      m.put("skippedFiles", s.skipped());
    }
    return m;
  }

  /**
   * 거르기. 빈 값은 거르지 않는다.
   *
   * @param rule 규칙 id
   * @param level 이 중요도 이상
   * @param certainty 확인 수준
   * @param text 대상·근거·위치에 든 낱말
   */
  public record Filter(String rule, String level, String certainty, String text) {

    public static final Filter ALL = new Filter("", "", "", "");

    Predicate<QualityFinding> findings() {
      Predicate<QualityFinding> keep = f -> true;
      if (has(rule)) {
        QualityRule r = QualityRule.of(rule.trim());
        keep = keep.and(f -> f.rule() == r);
      }
      if (has(level)) {
        int max = Quality.rank(level.trim());
        if (max >= Quality.LEVELS.size()) {
          throw new IllegalArgumentException("level 은 높음·중간·참고(high·medium·info) 중 하나다: " + level);
        }
        keep = keep.and(f -> Quality.rank(f.level()) <= max);
      }
      if (has(certainty)) {
        Certainty c = Certainty.of(certainty.trim());
        keep = keep.and(f -> f.certainty() == c);
      }
      String w = word();
      return w == null
          ? keep
          : keep.and(
              f ->
                  String.join(" ", f.target(), f.evidence(), f.note(), f.location())
                      .toLowerCase(Locale.ROOT)
                      .contains(w));
    }

    Predicate<Quality.Tx> transactions() {
      String w = word();
      return t ->
          w == null
              || (t.name() + " " + t.entries() + " " + t.location() + " " + t.tests())
                  .toLowerCase(Locale.ROOT)
                  .contains(w);
    }

    private String word() {
      return has(text) ? text.trim().toLowerCase(Locale.ROOT) : null;
    }

    private static boolean has(String s) {
      return s != null && !s.isBlank();
    }
  }

  /** 걸러서 답한다(소견·거래 각각 {@code limit} 행까지). */
  public static Map<String, Object> answer(Quality q, Filter filter, int limit) {
    List<QualityFinding> fs = q.findings().stream().filter(filter.findings()).toList();
    List<Quality.Tx> ts = q.transactions().stream().filter(filter.transactions()).toList();
    int n = Math.max(0, limit);
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("summary", summary(q));
    m.put("total", q.findings().size());
    m.put("byLevel", q.byLevel());
    Map<String, Long> byC = new LinkedHashMap<>();
    q.byCertainty().forEach((k, v) -> byC.put(k.label(), v));
    m.put("byCertainty", byC);
    Map<String, Long> byRule = new LinkedHashMap<>();
    q.byRule().forEach((k, v) -> byRule.put(k.id(), v));
    m.put("byRule", byRule);
    m.put("matched", fs.size());
    m.put("findings", fs.stream().limit(n).map(QualityMaps::finding).toList());
    m.put("transactions", ts.stream().limit(n).map(QualityMaps::tx).toList());
    m.put("truncated", fs.size() > n || ts.size() > n);
    m.put("certaintyNote", CERTAINTY_NOTE);
    m.put(
        "limits",
        q.empty()
            ? "코드 품질 사실이 없다 — 코드 품질 분석(D-123) 전 스냅샷이거나 소스 파일(Java·Python·JS)이 없다. 다시 analyze 한다. "
                + LIMITS
            : LIMITS);
    return m;
  }

  static Map<String, Object> finding(QualityFinding f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rule", f.rule().id());
    m.put("title", f.rule().title());
    if (!f.variant().isEmpty()) {
      m.put("variant", f.variant());
    }
    m.put("level", f.level());
    m.put("certainty", f.certainty().label());
    m.put("target", f.target());
    m.put("location", f.location());
    m.put("evidence", f.evidence());
    if (!f.note().isEmpty()) {
      m.put("note", f.note());
    }
    m.put("why", f.rule().why());
    m.put("advice", f.rule().advice());
    return m;
  }

  static Map<String, Object> tx(Quality.Tx t) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("state", t.state().label());
    m.put("handler", t.handler());
    m.put("name", t.name());
    m.put("entries", t.entries());
    if (!t.how().isEmpty()) {
      m.put("how", t.how());
    }
    if (!t.tests().isEmpty()) {
      m.put("tests", t.tests());
    }
    if (!t.coverage().isEmpty()) {
      m.put("coverage", t.coverage());
    }
    m.put("writes", t.writes());
    if (t.complexity() > 0) {
      m.put("complexity", t.complexity());
    }
    m.put("location", t.location());
    return m;
  }

  /** 내보내기 표: 소견 · 거래 시험 · 모듈 · 복잡한 메서드 · 중복 · 규칙. */
  public static List<Sheet> sheets(Quality q) {
    List<Sheet> out = new ArrayList<>();
    out.add(
        new Sheet(
            "품질 소견",
            "소견 " + q.findings().size() + "건 · " + CERTAINTY_NOTE,
            FINDING_HEADER,
            findingRows(q)));
    out.add(new Sheet("거래 시험", "거래 처리 메서드마다 시험이 닿는가", TX_HEADER, txRows(q)));
    out.add(new Sheet("모듈 시험 양", "업무 코드 줄 대비 시험 코드 줄", MODULE_HEADER, moduleRows(q)));
    out.add(new Sheet("복잡한 메서드", "순환 복잡도 상위", METHOD_HEADER, methodRows(q, Integer.MAX_VALUE)));
    out.add(new Sheet("중복 코드", "같은 코드 덩어리(의미 줄 = 주석·공백·괄호 줄 뺀 줄)", DUP_HEADER, dupRows(q)));
    List<List<String>> rules = new ArrayList<>();
    Map<QualityRule, Long> by = q.byRule();
    for (QualityRule r : QualityRule.values()) {
      rules.add(
          List.of(r.id(), r.title(), String.valueOf(by.getOrDefault(r, 0L)), r.why(), r.advice()));
    }
    out.add(new Sheet("품질 규칙", LIMITS, List.of("규칙", "이름", "건수", "왜 문제인가", "권고"), rules));
    return out;
  }
}
