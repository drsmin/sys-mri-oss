package io.github.drsmin.sysmri.core.batch;

import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 배치·스케줄 분석(D-121) → JSON 지도(MCP {@code batch_schedule}·웹 {@code /api/batch}·CLI {@code batch
 * --format json})·표. 결과서 장도 같은 행 도우미를 쓴다.
 */
public final class BatchMaps {

  public static final String CERTAINTY_NOTE =
      "확정(실측) = 실행 이력의 실제 시작·끝으로 확인 · 확정(문장) = 원문에 그 모양이 있음(청크 1·재시작 막음·잘못된 cron) · 추정 = 시각표와 호출 그래프로 미루어 본 것"
          + "(한 번 실행을 batch.window.minutes 분으로 봄 — 운영 스케줄러 등록·실행 이력과 대조 필요)";

  public static final String LIMITS =
      "원문에 적힌 스케줄만 본다(운영 스케줄러에만 있는 등록·선후 조건은 그 정의 파일이나 실행 이력을 넣어야 보인다). 작업 → 테이블은 호출 그래프의 SQL 까지라 동적 SQL·"
          + "저장 프로시저 안 테이블은 놓친다. 휴일·말일 달력, 처리 건수, 잠금 단위는 모른다.";

  private BatchMaps() {}

  static String few(List<String> xs, int max) {
    return BatchRules.few(xs, max);
  }

  /** 실행 시각표 행: 작업 · 종류 · 언제 · 0~23시 막대 · 쓰는 · 읽는 · 실측 · 앞 작업. */
  public static List<List<String>> jobRows(Batch b, int tables) {
    List<List<String>> rows = new ArrayList<>();
    for (BatchJob j : b.jobs()) {
      rows.add(
          List.of(
              j.name(),
              kindLabel(j.kind()),
              j.when(),
              j.cron() != null && j.cron().ok() ? j.cron().bar() : "",
              few(j.writes(), tables),
              few(j.reads(), tables),
              stats(j.stats()),
              few(j.after(), 3),
              j.location()));
    }
    return rows;
  }

  static String stats(BatchHistory.Stats s) {
    if (s == null) {
      return "";
    }
    return s.runs()
        + "번 · p95 "
        + BatchRules.mins(s.p95())
        + (s.failed() > 0 ? " · 실패 " + s.failed() : "");
  }

  private static final Map<String, String> KIND_LABELS =
      Map.ofEntries(
          Map.entry(SchedFact.K_SCHEDULED, "Spring @Scheduled"),
          Map.entry(SchedFact.K_TASK_XML, "Spring task XML"),
          Map.entry(SchedFact.K_QUARTZ, "Quartz"),
          Map.entry(SchedFact.K_JOB, "Spring Batch 잡"),
          Map.entry(SchedFact.K_CRONTAB, "crontab"),
          Map.entry(SchedFact.K_K8S, "K8s CronJob"),
          Map.entry(SchedFact.K_CONTROLM, "Control-M"),
          Map.entry(SchedFact.K_CELERY, "Celery beat"),
          Map.entry(SchedFact.K_APSCHEDULER, "APScheduler"),
          Map.entry(SchedFact.K_SCHEDULE_PY, "schedule"),
          Map.entry(SchedFact.K_NODE_CRON, "node-cron"),
          Map.entry(SchedFact.K_NEST, "Nest @Cron"),
          Map.entry("entry", "배치 진입점"));

  public static String kindLabel(String kind) {
    return KIND_LABELS.getOrDefault(kind, kind);
  }

  public static List<List<String>> linkRows(Batch b) {
    return b.links().stream()
        .map(
            l ->
                List.of(
                    l.from(),
                    l.to(),
                    few(l.tables(), 4),
                    l.kind(),
                    l.gap() < 0 ? "" : l.gap() + "분"))
        .toList();
  }

  public static List<List<String>> tableRows(Batch b) {
    return b.tables().stream()
        .map(
            t ->
                List.of(
                    t.table(),
                    few(t.writers(), 3),
                    few(t.readers(), 3),
                    t.onlineWriters() + t.onlineReaders() == 0
                        ? ""
                        : "쓰기 " + t.onlineWriters() + " · 읽기 " + t.onlineReaders(),
                    few(t.onlineSample(), 3)))
        .toList();
  }

  public static List<List<String>> findingRows(Batch b) {
    return b.findings().stream()
        .map(
            f ->
                List.of(
                    f.level(),
                    f.certainty().label(),
                    f.rule().title() + (f.variant().isEmpty() ? "" : "(" + f.variant() + ")"),
                    f.job() + (f.other().isEmpty() ? "" : " · " + f.other()),
                    few(f.tables(), 4),
                    f.evidence(),
                    f.note(),
                    f.location()))
        .toList();
  }

  /** 시간대별 시작 작업 수 한 줄 "02시 5 · 03시 2". */
  public static String busyHours(Batch b, int max) {
    int[] h = b.perHour();
    List<Integer> order = new ArrayList<>();
    for (int i = 0; i < 24; i++) {
      if (h[i] > 0) {
        order.add(i);
      }
    }
    order.sort((x, y) -> h[y] != h[x] ? Integer.compare(h[y], h[x]) : Integer.compare(x, y));
    List<String> out = new ArrayList<>();
    for (int i : order.stream().limit(max).toList()) {
      out.add(String.format(Locale.ROOT, "%02d시 %d", i, h[i]));
    }
    return String.join(" · ", out);
  }

  /**
   * 거르기. 빈 값은 거르지 않는다.
   *
   * @param rule 규칙 id
   * @param level 이 중요도 이상
   * @param certainty 확인 수준
   * @param text 작업·테이블·근거에 든 낱말
   */
  public record Filter(String rule, String level, String certainty, String text) {

    public static final Filter ALL = new Filter("", "", "", "");

    Predicate<BatchFinding> findings() {
      Predicate<BatchFinding> keep = f -> true;
      if (has(rule)) {
        BatchRule r = BatchRule.of(rule.trim());
        keep = keep.and(f -> f.rule() == r);
      }
      if (has(level)) {
        int max = Batch.rank(level.trim());
        if (max >= Batch.LEVELS.size()) {
          throw new IllegalArgumentException("level 은 높음·중간·참고(high·medium·info) 중 하나다: " + level);
        }
        keep = keep.and(f -> Batch.rank(f.level()) <= max);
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
                          f.job(),
                          f.other(),
                          String.join(" ", f.tables()),
                          f.evidence(),
                          f.note(),
                          f.location())
                      .contains(w));
    }

    Predicate<BatchJob> jobs() {
      String w = word();
      return j ->
          w == null
              || low(
                      j.name(),
                      j.kind(),
                      j.location(),
                      String.join(" ", j.reads()),
                      String.join(" ", j.writes()),
                      String.join(" ", j.targets()))
                  .contains(w);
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

  /** 걸러서 답한다(작업·소견·선후 관계 각각 {@code limit} 행까지). */
  public static Map<String, Object> answer(Batch b, Filter filter, int limit) {
    List<BatchFinding> fs = b.findings().stream().filter(filter.findings()).toList();
    List<BatchJob> js = b.jobs().stream().filter(filter.jobs()).toList();
    boolean all = filter.text() == null || filter.text().isBlank();
    java.util.Set<String> names = new java.util.HashSet<>();
    js.forEach(j -> names.add(j.name()));
    List<Batch.Link> ls =
        b.links().stream().filter(l -> names.contains(l.from()) || names.contains(l.to())).toList();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("facts", b.facts());
    m.put("jobsTotal", b.jobs().size());
    m.put("scheduled", b.scheduled());
    m.put("onlineHours", b.onlineHours());
    m.put("busyHours", busyHours(b, 6));
    m.put("total", b.findings().size());
    m.put("byLevel", b.byLevel());
    Map<String, Long> byC = new LinkedHashMap<>();
    b.byCertainty().forEach((k, v) -> byC.put(k.label(), v));
    m.put("byCertainty", byC);
    Map<String, Long> byRule = new LinkedHashMap<>();
    b.byRule().forEach((k, v) -> byRule.put(k.id(), v));
    m.put("byRule", byRule);
    m.put("matched", fs.size());
    int n = Math.max(0, limit);
    m.put("findings", fs.stream().limit(n).map(BatchMaps::finding).toList());
    m.put("jobs", js.stream().limit(n).map(BatchMaps::job).toList());
    m.put("links", ls.stream().limit(n).map(BatchMaps::link).toList());
    m.put(
        "tables",
        b.tables().stream()
            .filter(
                t ->
                    all
                        || t.writers().stream().anyMatch(names::contains)
                        || t.readers().stream().anyMatch(names::contains))
            .limit(n)
            .map(BatchMaps::table)
            .toList());
    m.put("truncated", fs.size() > n || js.size() > n || ls.size() > n);
    if (b.historyRuns() > 0 || !b.historyUnmatched().isEmpty()) {
      m.put("historyRuns", b.historyRuns());
      m.put("historyUnmatched", b.historyUnmatched());
    }
    m.put("certaintyNote", CERTAINTY_NOTE);
    m.put(
        "limits",
        b.facts() > 0
            ? LIMITS
            : "이 스냅샷은 배치·스케줄 분석(D-121) 전에 분석해 배치 진입점만 있다(실행 시각 없음). 다시 분석하면 스케줄 정의도 걸린다. "
                + LIMITS);
    return m;
  }

  static Map<String, Object> finding(BatchFinding f) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("rule", f.rule().id());
    m.put("title", f.rule().title());
    if (!f.variant().isEmpty()) {
      m.put("variant", f.variant());
    }
    m.put("level", f.level());
    m.put("certainty", f.certainty().label());
    m.put("job", f.job());
    if (!f.other().isEmpty()) {
      m.put("other", f.other());
    }
    m.put("tables", f.tables());
    m.put("location", f.location());
    m.put("evidence", f.evidence());
    if (!f.note().isEmpty()) {
      m.put("note", f.note());
    }
    m.put("why", f.rule().why());
    m.put("advice", f.rule().advice());
    return m;
  }

  static Map<String, Object> job(BatchJob j) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", j.name());
    m.put("kind", j.kind());
    m.put("kindLabel", kindLabel(j.kind()));
    m.put("when", j.when());
    if (j.cron() != null) {
      m.put("expression", j.cron().text());
      if (j.cron().ok()) {
        m.put("runsPerDay", j.cron().perDay());
        m.put("hours", j.cron().bar());
      }
    }
    m.put("writes", j.writes());
    m.put("reads", j.reads());
    if (!j.after().isEmpty()) {
      m.put("after", j.after());
    }
    m.put("targets", j.targets().stream().limit(10).toList());
    if (!j.unresolved().isEmpty()) {
      m.put("unresolved", j.unresolved());
    }
    if (!j.lock().isEmpty()) {
      m.put("lock", j.lock());
    }
    if (j.stats() != null) {
      BatchHistory.Stats s = j.stats();
      Map<String, Object> st = new LinkedHashMap<>();
      st.put("runs", s.runs());
      st.put("failed", s.failed());
      st.put("p50Minutes", s.p50());
      st.put("p95Minutes", s.p95());
      st.put("maxMinutes", s.max());
      m.put("measured", st);
    }
    m.put("location", j.location());
    return m;
  }

  static Map<String, Object> link(Batch.Link l) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("from", l.from());
    m.put("to", l.to());
    m.put("tables", l.tables());
    m.put("kind", l.kind());
    if (l.gap() >= 0) {
      m.put("gapMinutes", l.gap());
    }
    return m;
  }

  static Map<String, Object> table(Batch.TableUse t) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("table", t.table());
    m.put("batchWriters", t.writers());
    m.put("batchReaders", t.readers());
    m.put("onlineWriters", t.onlineWriters());
    m.put("onlineReaders", t.onlineReaders());
    if (!t.onlineSample().isEmpty()) {
      m.put("onlineSample", t.onlineSample());
    }
    return m;
  }

  public static final List<String> JOB_HEADER =
      List.of("작업", "종류", "언제", "0시 ··· 23시", "쓰는 테이블", "읽는 테이블", "실측", "앞 작업(명시)", "위치");
  public static final List<String> LINK_HEADER =
      List.of("앞(쓰는) 작업", "뒤(읽는) 작업", "테이블", "묶임", "시작 차이");
  public static final List<String> TABLE_HEADER = List.of("테이블", "쓰는 배치", "읽는 배치", "온라인", "온라인 예");
  public static final List<String> FINDING_HEADER =
      List.of("중요도", "확인 수준", "규칙", "작업", "테이블", "근거", "덧붙임", "위치");

  /** 내보내기 표: 소견 · 실행 시각표 · 선후 관계 · 테이블 · 규칙. */
  public static List<Sheet> sheets(Batch b) {
    List<Sheet> out = new ArrayList<>();
    out.add(
        new Sheet(
            "배치 소견",
            "소견 " + b.findings().size() + "건 · " + CERTAINTY_NOTE,
            FINDING_HEADER,
            findingRows(b)));
    out.add(
        new Sheet(
            "실행 시각표",
            Tr.f("작업 {0}개 · 붐비는 시간 {1}", b.jobs().size(), busyHours(b, 6)).strip(),
            JOB_HEADER,
            jobRows(b, 10)));
    out.add(
        new Sheet("선후 관계", "같은 테이블을 쓰고 읽는 작업 " + b.links().size() + "쌍", LINK_HEADER, linkRows(b)));
    out.add(
        new Sheet(
            "배치 테이블",
            "배치가 닿는 테이블 " + b.tables().size() + "개 · 온라인 " + b.onlineHours(),
            TABLE_HEADER,
            tableRows(b)));
    List<List<String>> rules = new ArrayList<>();
    Map<BatchRule, Long> by = b.byRule();
    for (BatchRule r : BatchRule.values()) {
      rules.add(
          List.of(r.id(), r.title(), String.valueOf(by.getOrDefault(r, 0L)), r.why(), r.advice()));
    }
    out.add(new Sheet("배치 규칙", LIMITS, List.of("규칙", "이름", "건수", "왜 문제인가", "권고"), rules));
    return out;
  }
}
