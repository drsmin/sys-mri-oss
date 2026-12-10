package io.github.drsmin.sysmri.core.privacy;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 개인정보 흐름·마스킹 점검(D-120) 판정. 그래프의 SQL·테이블 컬럼({@code sql.columns})·DDL 주석({@code table.comments})으로
 * 개인정보 컬럼을 찾고, 그 컬럼을 읽고 쓰는 SQL 에서 호출을 거슬러 화면·API·거래까지 잇는다. 길 위의 마스킹·암호화(SQL 함수·타입 핸들러·코드의 호출, 언어
 * 플러그인이 실은 {@link PiiScan} 사실)를 보아 빠진 곳을 소견으로 낸다. 화면 출력·URL 전달·외부 전송 사실은 그대로 소견이 된다. 로그로 나가는 개인정보는
 * 코드 보안 점검의 "로그 민감값" 소견이 이미 다루므로 여기서는 건수만 잇는다. 같은 그래프·같은 기준 → 같은 소견.
 *
 * @param findings 소견(중요도 → 확인 수준 → 규칙 → 위치 순)
 * @param columns 개인정보 컬럼(테이블·컬럼 순)
 * @param exposures 개인정보를 읽는 화면·API·거래(무거운 종류 → 이름 순)
 * @param scanned 언어 → 원문 사실을 주운 파일 수(비면 D-120 전 그래프 — SQL·DDL 판정만)
 * @param logs 코드 보안 점검 "로그 민감값" 소견 중 개인정보 이름이 든 위치
 */
public record Privacy(
    List<PrivacyFinding> findings,
    List<PiiColumn> columns,
    List<Exposure> exposures,
    Map<String, Integer> scanned,
    List<String> logs) {

  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /**
   * 개인정보를 읽는 화면·API·거래 하나.
   *
   * @param entry 이름
   * @param kinds 종류
   * @param columns 테이블.컬럼(SQL 로 읽은 것) 또는 필드 이름(화면 출력)
   * @param unmasked 마스킹 없이 나가는 것이 있나
   */
  public record Exposure(
      String entry, List<PiiKind> kinds, List<String> columns, boolean unmasked) {
    public Exposure {
      kinds = List.copyOf(kinds);
      columns = List.copyOf(columns);
    }
  }

  public Privacy {
    findings = List.copyOf(findings);
    columns = List.copyOf(columns);
    exposures = List.copyOf(exposures);
    scanned = Map.copyOf(new TreeMap<>(scanned));
    logs = List.copyOf(logs);
  }

  public static Privacy of(CodeGraph graph, PrivacyConfig cfg) {
    return of(graph, cfg, Map.of());
  }

  /**
   * @param ddl 원문 밖 DDL 의 컬럼 타입·주석({@link PiiDdl#load}, 없으면 빈 지도)
   */
  public static Privacy of(
      CodeGraph graph, PrivacyConfig cfg, Map<String, Map<String, PiiDdl.Column>> ddl) {
    return new PrivacyRun(graph, cfg, ddl).run();
  }

  public boolean scannedAny() {
    return !scanned.isEmpty();
  }

  public int files() {
    return scanned.values().stream().mapToInt(Integer::intValue).sum();
  }

  public static int rank(String level) {
    int i = LEVELS.indexOf(level);
    return i < 0 ? LEVELS.size() : i;
  }

  public Map<String, Long> byLevel() {
    Map<String, Long> m = new LinkedHashMap<>();
    LEVELS.forEach(l -> m.put(l, 0L));
    findings.forEach(f -> m.merge(f.level(), 1L, Long::sum));
    return m;
  }

  public Map<Certainty, Long> byCertainty() {
    Map<Certainty, Long> m = new LinkedHashMap<>();
    m.put(Certainty.STATEMENT, 0L);
    m.put(Certainty.INFERRED, 0L);
    findings.forEach(f -> m.merge(f.certainty(), 1L, Long::sum));
    return m;
  }

  public Map<PrivacyRule, Long> byRule() {
    Map<PrivacyRule, Long> m = new TreeMap<>();
    findings.forEach(f -> m.merge(f.rule(), 1L, Long::sum));
    return m;
  }

  public Map<PiiKind, Long> columnsByKind() {
    Map<PiiKind, Long> m = new TreeMap<>();
    columns.forEach(c -> m.merge(c.kind(), 1L, Long::sum));
    return m;
  }

  /** 아무것도 찾지 못했나(컬럼·소견·사실 모두 없음). */
  public boolean empty() {
    return findings.isEmpty() && columns.isEmpty() && exposures.isEmpty();
  }
}
