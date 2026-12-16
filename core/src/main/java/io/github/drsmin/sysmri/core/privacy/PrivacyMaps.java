package io.github.drsmin.sysmri.core.privacy;

import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 개인정보 흐름 점검(D-120) → JSON 지도(MCP {@code privacy_flow}·웹 {@code /api/privacy}·CLI {@code privacy
 * --format json})·표. 결과서 장도 같은 행 도우미를 쓴다.
 */
public final class PrivacyMaps {

  public static final String CERTAINTY_NOTE =
      "확정(문장) = 원문 한 줄에 그 모양이 있음(마스킹 없는 출력식·GET 매개변수 이름·전송 호출 안 개인정보 변수) · 추정 = SQL 과 호출 경로에 "
          + "마스킹·암호화 흔적이 보이지 않는다는 것(DB 투명 암호화·화면 공통 마스킹은 모름 — 기관 기준과 대조 필요)";

  public static final String LIMITS =
      "이름·주석 사전으로 개인정보를 판정하고(실제 데이터는 보지 않음) 흐름은 SQL 컬럼 → 호출 그래프 → 진입점까지다. VO 필드를 거쳐 응답 어디에 실리는지, "
          + "프런트에서 마스킹하는지는 따라가지 않는다. 로그로 나가는 개인정보는 code_security 의 log.sensitive 가 다룬다. 법령 문구는 점검 단서이지 법률 판단이 아니다.";

  private PrivacyMaps() {}

  /** 종류별 수 "주민등록번호 2·계좌번호 3 외 2종". */
  public static String kinds(Map<PiiKind, Long> m, int max) {
    String s =
        m.entrySet().stream()
            .limit(max)
            .map(e -> e.getKey().label() + " " + e.getValue())
            .collect(Collectors.joining("·"));
    return m.size() > max ? s + " 외 " + (m.size() - max) + "종" : s;
  }

  static String few(List<String> xs, int max) {
    if (xs.isEmpty()) {
      return "";
    }
    String s = xs.stream().limit(max).collect(Collectors.joining(", "));
    return xs.size() > max ? s + " 외 " + (xs.size() - max) : s;
  }

  public static List<List<String>> columnRows(Privacy p, int entries) {
    return p.columns().stream()
        .sorted(
            java.util.Comparator.comparing((PiiColumn c) -> c.kind()).thenComparing(PiiColumn::key))
        .map(
            c ->
                List.of(
                    c.key(),
                    c.kind().label(),
                    c.kind().category().label(),
                    c.basis(),
                    c.type(),
                    c.stored(),
                    String.valueOf(c.reads()),
                    String.valueOf(c.writes()),
                    c.masked(),
                    few(c.entries(), entries)))
        .toList();
  }

  public static List<List<String>> exposureRows(Privacy p) {
    return p.exposures().stream()
        .map(
            e ->
                List.of(
                    e.entry(),
                    e.kinds().stream().map(PiiKind::label).collect(Collectors.joining(", ")),
                    few(e.columns(), 4),
                    e.unmasked() ? "있음" : ""))
        .toList();
  }

  public static List<List<String>> findingRows(Privacy p, int entries) {
    return p.findings().stream()
        .map(
            f ->
                List.of(
                    f.level(),
                    f.certainty().label(),
                    f.rule().title() + (f.variant().isEmpty() ? "" : "(" + f.variant() + ")"),
                    f.kind().label(),
                    f.location(),
                    f.evidence(),
                    f.note(),
                    f.owner(),
                    few(f.entries(), entries)))
        .toList();
  }

  /**
   * 거르기. 빈 값은 거르지 않는다.
   *
   * @param rule 규칙 id
   * @param kind 종류 id
   * @param level 이 중요도 이상
   * @param certainty 확인 수준(statement·inferred 또는 한글)
   * @param text 위치·근거·컬럼·화면에 든 낱말
   */
  public record Filter(String rule, String kind, String level, String certainty, String text) {

    public static final Filter ALL = new Filter("", "", "", "", "");

    Predicate<PrivacyFinding> findings() {
      Predicate<PrivacyFinding> keep = f -> true;
      if (has(rule)) {
        PrivacyRule r = PrivacyRule.of(rule.trim());
        keep = keep.and(f -> f.rule() == r);
      }
      if (has(kind)) {
        PiiKind k = PiiKind.of(kind.trim());
        keep = keep.and(f -> f.kind() == k);
      }
      if (has(level)) {
        int max = Privacy.rank(level.trim());
        if (max >= Privacy.LEVELS.size()) {
          throw new IllegalArgumentException("level 은 높음·중간·참고(high·medium·info) 중 하나다: " + level);
        }
        keep = keep.and(f -> Privacy.rank(f.level()) <= max);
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
                  low(
                          f.location(),
                          f.evidence(),
                          f.note(),
                          f.owner(),
                          String.join(" ", f.entries()))
                      .contains(w));
    }

    Predicate<PiiColumn> columns() {
      Predicate<PiiColumn> keep = c -> true;
      if (has(kind)) {
        PiiKind k = PiiKind.of(kind.trim());
        keep = keep.and(c -> c.kind() == k);
      }
      String w = word();
      return w == null
          ? keep
          : keep.and(c -> low(c.key(), String.join(" ", c.entries())).contains(w));
    }

    Predicate<Privacy.Exposure> exposures() {
      String w = word();
      return e -> w == null || low(e.entry(), String.join(" ", e.columns())).contains(w);
    }

    private String word() {
      return has(text) ? text.trim().toLowerCase(Locale.ROOT) : null;
    }

    private static boolean has(String s) {
      return s != null && !s.isBlank();
    }

    private static String low(String... parts) {
      return String.join(" ", parts).toLowerCase(Locale.ROOT);
    }
  }

  /** 걸러서 답한다(소견·컬럼·읽는 곳 각각 {@code limit} 행까지). */
  public static Map<String, Object> answer(Privacy p, Filter filter, int limit) {
    List<PrivacyFinding> fs = p.findings().stream().filter(filter.findings()).toList();
    List<PiiColumn> cs = p.columns().stream().filter(filter.columns()).toList();
    List<Privacy.Exposure> es = p.exposures().stream().filter(filter.exposures()).toList();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("scanned", p.scanned());
    m.put("columnsTotal", p.columns().size());
    Map<String, Long> byKind = new LinkedHashMap<>();
    p.columnsByKind().forEach((k, v) -> byKind.put(k.id(), v));
    m.put("columnsByKind", byKind);
    m.put("exposuresTotal", p.exposures().size());
    m.put("total", p.findings().size());
    m.put("byLevel", p.byLevel());
    Map<String, Long> byC = new LinkedHashMap<>();
    p.byCertainty().forEach((k, v) -> byC.put(k.label(), v));
    m.put("byCertainty", byC);
    Map<String, Long> byRule = new LinkedHashMap<>();
    p.byRule().forEach((k, v) -> byRule.put(k.id(), v));
    m.put("byRule", byRule);
    m.put("matched", fs.size());
    int n = Math.max(0, limit);
    m.put("findings", fs.stream().limit(n).map(PrivacyMaps::finding).toList());
    m.put("columns", cs.stream().limit(n).map(PrivacyMaps::column).toList());
    m.put("exposures", es.stream().limit(n).map(PrivacyMaps::exposure).toList());
    m.put("truncated", fs.size() > n || cs.size() > n || es.size() > n);
    m.put("logsInCodeSecurity", p.logs().size());
    m.put("certaintyNote", CERTAINTY_NOTE);
    m.put(
        "limits",
        p.scannedAny()
            ? LIMITS
            : "이 스냅샷은 개인정보 흐름 점검(D-120) 전에 분석해 SQL·DDL 컬럼 흐름만 있다. 다시 분석하면 화면 출력·URL·외부 전송도 걸린다. "
                + LIMITS);
    return m;
  }

  static Map<String, Object> finding(PrivacyFinding f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rule", f.rule().id());
    m.put("title", f.rule().title());
    if (!f.variant().isEmpty()) {
      m.put("variant", f.variant());
    }
    m.put("kind", f.kind().id());
    m.put("kindLabel", f.kind().label());
    m.put("category", f.kind().category().label());
    m.put("level", f.level());
    m.put("certainty", f.certainty().label());
    m.put("location", f.location());
    m.put("evidence", f.evidence());
    if (!f.note().isEmpty()) {
      m.put("note", f.note());
    }
    if (!f.owner().isEmpty()) {
      m.put("owner", f.owner());
    }
    m.put("entries", f.entries());
    m.put("why", f.rule().why());
    m.put("advice", f.rule().advice());
    m.put("law", f.rule().law());
    return m;
  }

  static Map<String, Object> column(PiiColumn c) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("column", c.key());
    m.put("kind", c.kind().id());
    m.put("kindLabel", c.kind().label());
    m.put("category", c.kind().category().label());
    m.put("basis", c.basis());
    if (!c.type().isEmpty()) {
      m.put("type", c.type());
    }
    m.put("stored", c.stored());
    m.put("reads", c.reads());
    m.put("writes", c.writes());
    m.put("masked", c.masked());
    m.put("entries", c.entries().stream().limit(10).toList());
    return m;
  }

  static Map<String, Object> exposure(Privacy.Exposure e) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("entry", e.entry());
    m.put("kinds", e.kinds().stream().map(PiiKind::id).toList());
    m.put("columns", e.columns().stream().limit(10).toList());
    m.put("unmasked", e.unmasked());
    return m;
  }

  /** 내보내기 표: 소견 · 개인정보 지도 · 읽는 곳 · 규칙. */
  public static List<Sheet> sheets(Privacy p) {
    List<Sheet> out = new ArrayList<>();
    out.add(
        new Sheet(
            "개인정보 흐름 소견",
            "소견 " + p.findings().size() + "건 · " + CERTAINTY_NOTE,
            List.of("중요도", "확인 수준", "규칙", "종류", "위치", "근거", "덧붙임", "담은 곳", "화면·거래"),
            findingRows(p, 10)));
    out.add(
        new Sheet(
            "개인정보 지도",
            "개인정보 컬럼 " + p.columns().size() + "개",
            List.of("테이블.컬럼", "종류", "분류", "근거", "타입", "저장 보호", "조회", "쓰기", "표시제한", "읽는 곳"),
            columnRows(p, 10)));
    out.add(
        new Sheet(
            "읽는 곳",
            "개인정보를 읽는 화면·API·거래 " + p.exposures().size() + "곳",
            List.of("화면·API·거래", "종류", "컬럼·필드", "마스킹 없음"),
            exposureRows(p)));
    List<List<String>> rules = new ArrayList<>();
    Map<PrivacyRule, Long> by = p.byRule();
    for (PrivacyRule r : PrivacyRule.values()) {
      rules.add(
          List.of(
              r.id(),
              r.title(),
              String.valueOf(by.getOrDefault(r, 0L)),
              r.why(),
              r.advice(),
              r.law()));
    }
    out.add(
        new Sheet("개인정보 규칙", LIMITS, List.of("규칙", "이름", "건수", "왜 문제인가", "권고", "관련 기준"), rules));
    return out;
  }
}
