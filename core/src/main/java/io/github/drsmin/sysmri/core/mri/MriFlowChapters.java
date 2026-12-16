package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.difficulty.Component;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.ModuleScore;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.mri.MriReport.Bar;
import io.github.drsmin.sysmri.core.mri.MriReport.Bars;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.FlowLine;
import io.github.drsmin.sysmri.core.mri.MriReport.FlowStep;
import io.github.drsmin.sysmri.core.mri.MriReport.Flows;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Table;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.Flow;
import io.github.drsmin.sysmri.core.pattern.PatternDef;
import io.github.drsmin.sysmri.core.pattern.Step;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.TraceResult;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** 결과서의 장(D-063): 거래 흐름·거래 패턴·데이터 접근·현대화 난이도, 그리고 종합 소견의 단계 제안. */
final class MriFlowChapters {

  static final Map<Transaction.Level, String> LEVEL =
      Map.of(
          Transaction.Level.FULL, "완전",
          Transaction.Level.VARIANT, "변형",
          Transaction.Level.PARTIAL, "부분",
          Transaction.Level.NONE, "미분류");

  private static final Map<Transaction.Reason, String> REASON =
      Map.of(
          Transaction.Reason.NO_FLOW, "테이블까지 이어진 경로 없음",
          Transaction.Reason.UNCLASSIFIED, "맞는 패턴 없음",
          Transaction.Reason.MISSING_REQUIRED, "필수 단계 누락",
          Transaction.Reason.LOW_RATE, "일치율 낮음");

  private final MriInput in;
  private final int limit;
  private final MriDetail detail;
  private MriGroups groups;

  MriFlowChapters(MriInput in, int limit) {
    this(in, limit, MriDetail.FULL);
  }

  MriFlowChapters(MriInput in, int limit, MriDetail detail) {
    this.in = in;
    this.limit = limit;
    this.detail = detail;
  }

  /** 업무 묶음(D-100) — 간추린 결과서에서만 계산한다. */
  MriGroups groups() {
    if (groups == null) {
      groups = MriGroups.of(in);
    }
    return groups;
  }

  /** 단계 표시 이름(결과서 말투 D-110). */
  static String stage(MriInput in, String code) {
    return in.criteria().voice().stage(code);
  }

  /** 진입점을 부르는 말(Java 는 화면). */
  private String screen() {
    return t(in.criteria().voice().term("screen"));
  }

  /** 거래코드가 하나라도 있나(없으면 거래코드 열·장을 뺀다). */
  private boolean hasCodes() {
    return !in.crud().transactions().isEmpty();
  }

  // ── 5. 거래 흐름 ──

  Chapter flows() {
    Classification c = in.patterns();
    List<Block> b = new ArrayList<>();
    MriChapters.text(
        b,
        in.criteria()
            .text("flows.intro", Map.of("transactions", String.valueOf(c.transactions().size()))));
    MriReport.Diagram map = MriFlowMap.build(in);
    if (map != null) {
      b.add(map);
    }
    List<List<String>> rows = new ArrayList<>();
    boolean codes = hasCodes();
    for (Transaction t : c.transactions()) {
      List<String> r = new ArrayList<>(List.of(t.name(), MriChapters.fileOf(t.location())));
      if (codes) {
        r.add(codes(t));
      }
      r.addAll(
          List.of(
              t.pattern() == null ? "-" : t.pattern().id(),
              t(LEVEL.get(t.level())) + " " + t.rate() + "%",
              tables(t)));
      rows.add(r);
    }
    List<String> header = new ArrayList<>(List.of(screen(), "위치"));
    if (codes) {
      header.add(in.criteria().voice().term("tx"));
    }
    header.addAll(List.of("패턴", "일치", "테이블 CRUD"));
    if (detail.brief()) {
      return briefFlows(c, b, header, rows);
    }
    b.add(MriChapters.table("거래 목록", in.criteria().text("flows.table.note"), header, rows, limit));
    b.add(new Heading("거래별 대표 흐름"));
    List<FlowLine> lines = new ArrayList<>();
    for (Transaction t : c.transactions().subList(0, Math.min(limit, c.transactions().size()))) {
      for (Flow f : t.flows()) {
        lines.add(line(t, f));
      }
    }
    b.add(new Flows(lines));
    return new Chapter("거래 흐름", b);
  }

  /**
   * 간추린 거래 흐름(D-100): 거래 목록은 xlsx·md 로만, 흐름은 패턴마다 일치율이 가장 높은 거래 하나(미분류는 하나)를 대표로. 거래별 흐름 전체도
   * xlsx·md 로.
   */
  private Chapter briefFlows(
      Classification c, List<Block> b, List<String> header, List<List<String>> rows) {
    MriChapters.text(
        b,
        Tr.f(
            "거래 {0}건을 한 줄씩 늘어놓지 않는다. 업무 묶음별 집계는 2장 '업무 묶음 한눈에', 거래별 목록은 xlsx '거래 목록' 시트에 있다.",
            c.transactions().size()));
    b.add(MriChapters.sheetOnly("거래 목록", in.criteria().text("flows.table.note"), header, rows));
    b.add(new Heading("패턴별 대표 흐름"));
    Map<String, Transaction> best = new LinkedHashMap<>();
    for (Transaction t : c.transactions()) {
      if (t.flows().isEmpty()) {
        continue;
      }
      String key = t.pattern() == null ? "~" : t.pattern().id();
      Transaction cur = best.get(key);
      if (cur == null || t.rate() > cur.rate()) {
        best.put(key, t);
      }
    }
    List<FlowLine> lines = new ArrayList<>();
    best.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .limit(MriDetail.TOP)
        .forEach(e -> lines.add(line(e.getValue(), e.getValue().flows().get(0))));
    MriChapters.text(b, "패턴마다 일치율이 가장 높은 거래 하나의 흐름이다(미분류는 하나). 거래별 흐름 전체는 xlsx '거래별 대표 흐름' 시트.");
    b.add(new Flows(lines));
    List<FlowLine> all = new ArrayList<>();
    for (Transaction t : c.transactions()) {
      for (Flow f : t.flows()) {
        all.add(line(t, f));
      }
    }
    b.add(new MriReport.SheetOnly(MriSheets.flowSheet(all)));
    return new Chapter("거래 흐름", b);
  }

  private FlowLine line(Transaction t, Flow f) {
    List<FlowStep> steps = new ArrayList<>();
    for (Step s : f.steps()) {
      String name =
          s.stage().startsWith("{") && !f.codes().isEmpty()
              ? String.join(", ", f.codes())
              : shortName(s.ref());
      steps.add(new FlowStep(stage(in, s.stage()), name));
    }
    String sub =
        Tr.f(
            "{0} · 경로 {1}개",
            f.match() == null ? t("미분류") : f.match().pattern().id() + " " + f.rate() + "%",
            f.paths());
    return new FlowLine(t.name(), sub, steps);
  }

  /** 노드 이름: 메서드면 {@code 클래스.메서드}, 테이블·SQL 은 이름, 화면은 파일 이름. */
  private String shortName(String ref) {
    CodeNode n = in.graph().nodes().get(ref);
    if (ref.startsWith("python:") && n != null) {
      return n.name();
    }
    if (ref.startsWith("java:")) {
      String s = ref.substring(5);
      int hash = s.indexOf('#');
      String cls = hash < 0 ? s : s.substring(0, hash);
      String simple = cls.substring(cls.lastIndexOf('.') + 1);
      return hash < 0 ? simple : simple + "." + s.substring(hash + 1);
    }
    if (n != null && n.location() != null && (ref.startsWith("jsp:") || ref.contains(".xml"))) {
      String f = MriChapters.fileOf(n.location());
      return f.substring(f.lastIndexOf('/') + 1);
    }
    return n == null ? ref : n.name();
  }

  private static String codes(Transaction t) {
    Set<String> s = new TreeSet<>();
    t.flows().forEach(f -> s.addAll(f.codes()));
    return s.isEmpty() ? "-" : String.join(", ", s);
  }

  private static String tables(Transaction t) {
    return t.endpoints().stream().map(MriFlowChapters::endpoint).collect(Collectors.joining(", "));
  }

  private static String endpoint(TraceResult.Endpoint e) {
    String table = e.table().startsWith("table:") ? e.table().substring(6) : e.table();
    return table + " " + e.crud() + (e.confidence().name().equals("LOW") ? "?" : "");
  }

  // ── 6. 거래 패턴 ──

  Chapter patterns() {
    Classification c = in.patterns();
    int threshold = c.rules().threshold();
    List<Block> b = new ArrayList<>();
    MriChapters.text(
        b,
        in.criteria()
            .text(
                "patterns.intro",
                Map.of(
                    "irregular",
                    String.valueOf(c.irregularPercent()),
                    "review",
                    String.valueOf(c.reviewQueue(threshold).size()))));
    int total = c.transactions().size();
    List<Bar> bars = new ArrayList<>();
    List<List<String>> rows = new ArrayList<>();
    for (Classification.PatternStat s : c.stats()) {
      PatternDef p = s.pattern();
      if (!in.criteria().voice().shows(p.id(), s.transactions())) {
        continue; // 이 시스템 언어의 패턴이 아니고 쓰이지도 않았다(D-110)
      }
      bars.add(
          new Bar(
              p.id() + " " + in.criteria().voice().pattern(p.id(), p.name()),
              s.transactions(),
              total,
              MriChapters.pctTx(s.transactions(), total),
              "base"));
      rows.add(
          List.of(
              p.id(),
              in.criteria().voice().pattern(p.id(), p.name()),
              p.stages().stream()
                  .map(st -> stage(in, st.name()) + (st.optional() ? "?" : ""))
                  .collect(Collectors.joining(" → ")),
              String.valueOf(s.transactions()),
              s.transactions() == 0 ? "-" : s.averageRate() + "%"));
    }
    int none = c.unclassified().size();
    bars.add(new Bar("미분류", none, total, MriChapters.pctTx(none, total), "high"));
    b.add(new Bars("패턴별 거래 수", bars));
    b.add(
        MriChapters.table(
            "패턴 정의",
            in.criteria().text("patterns.table.note"),
            List.of("ID", "패턴", "단계", "거래", "평균"),
            rows,
            limit));
    b.add(new Heading("검토 대상"));
    if (detail.brief()) {
      b.addAll(reviewRows(c, threshold));
    } else {
      b.add(reviewTable(c, threshold));
    }
    return new Chapter("거래 패턴", b);
  }

  private Table reviewTable(Classification c, int threshold) {
    return MriChapters.table(
        "검토 대상 거래",
        in.criteria().text("patterns.review.note"),
        List.of(screen(), "위치", "가까운 패턴", "일치율", "사유", "관측 단계"),
        reviewData(c, threshold),
        limit);
  }

  /** 간추린 검토 대상(D-100): 업무 묶음별 수를 먼저, 거래는 상위 {@link MriDetail#TOP} 건. */
  private List<Block> reviewRows(Classification c, int threshold) {
    List<Block> out = new ArrayList<>();
    List<Transaction> queue = c.reviewQueue(threshold);
    if (!queue.isEmpty()) {
      List<Bar> bars = new ArrayList<>();
      MriGroups.collect(queue, t -> groups().of(t.location()))
          .forEach(
              (g, ts) ->
                  bars.add(new Bar(g, ts.size(), queue.size(), Tr.f("{0}건", ts.size()), "mid")));
      out.add(new Bars("업무 묶음별 검토 대상", bars.subList(0, Math.min(limit, bars.size()))));
    }
    out.addAll(
        MriChapters.brief(
            "검토 대상 거래",
            in.criteria().text("patterns.review.note"),
            List.of(screen(), "위치", "가까운 패턴", "일치율", "사유", "관측 단계"),
            reviewData(c, threshold),
            Math.min(MriDetail.TOP, limit),
            -1));
    return out;
  }

  private List<List<String>> reviewData(Classification c, int threshold) {
    List<List<String>> rows = new ArrayList<>();
    for (Transaction t : c.reviewQueue(threshold)) {
      Flow worst = t.flows().isEmpty() ? null : t.flows().get(0);
      rows.add(
          List.of(
              t.name(),
              MriChapters.fileOf(t.location()),
              t.pattern() == null ? "-" : t.pattern().id(),
              t.rate() + "%",
              t.reasons(threshold).stream().map(REASON::get).collect(Collectors.joining(", ")),
              worst == null
                  ? "-"
                  : worst.stageNames().stream()
                      .map(x -> stage(in, x))
                      .collect(Collectors.joining(" → "))));
    }
    return rows;
  }

  // ── 7. 데이터 접근 ──

  Chapter data() {
    CrudMatrix m = in.crud();
    List<Block> b = new ArrayList<>();
    MriChapters.text(
        b,
        in.criteria()
            .text(
                "data.intro",
                Map.of(
                    "tables",
                    String.valueOf(m.tables().size()),
                    "screens",
                    String.valueOf(m.screens().size()),
                    "transactions",
                    String.valueOf(m.transactions().size()))));
    if (detail.brief()) {
      return briefData(m, b);
    }
    b.add(matrix(Tr.f("{0} × 테이블 CRUD", screen()), m.screens(), m.tables()));
    if (hasCodes()) {
      b.add(matrix("거래코드 × 테이블 CRUD", m.transactions(), m.tables()));
    }
    b.add(new Heading("테이블별 사용"));
    List<List<String>> rows = useRows(m);
    List<String> header =
        new ArrayList<>(List.of("테이블", Tr.f("읽는 {0}", screen()), Tr.f("쓰는 {0}", screen())));
    if (hasCodes()) {
      header.add("쓰는 거래코드");
    }
    b.add(
        MriChapters.table("테이블별 사용", in.criteria().text("data.tables.note"), header, rows, limit));
    return new Chapter("데이터 접근(CRUD)", b);
  }

  private List<List<String>> useRows(CrudMatrix m) {
    List<List<String>> rows = new ArrayList<>();
    for (String table : m.tables()) {
      List<String> r =
          new ArrayList<>(
              List.of(
                  short6(table),
                  String.valueOf(users(m.screens(), table, "R")),
                  String.valueOf(users(m.screens(), table, "[CUD]"))));
      if (hasCodes()) {
        r.add(String.join(", ", writers(m.transactions(), table)));
      }
      rows.add(r);
    }
    return rows;
  }

  private void briefMatrices(CrudMatrix m, List<Block> b) {
    MriChapters.text(
        b,
        Tr.f(
            "{0} × 테이블 CRUD 매트릭스({0} {1} × 테이블 {2})는 본문에 싣지 않고 xlsx '{0} × 테이블 CRUD' 시트에 둔다. 본문은 테이블마다 몇 개 업무 묶음이 읽고 쓰는지를 센다 — 여러 묶음이 함께 쓰는 테이블은 업무 단위로 나누어 옮기기 어렵다.",
            screen(), m.screens().size(), m.tables().size()));
    b.add(matrixSheet(Tr.f("{0} × 테이블 CRUD", screen()), m.screens(), m.tables()));
    if (hasCodes()) {
      b.add(matrixSheet("거래코드 × 테이블 CRUD", m.transactions(), m.tables()));
    }
  }

  /**
   * 간추린 데이터 접근(D-100): 화면 × 테이블 매트릭스는 xlsx·md 로만. 본문은 쓰는 업무 묶음이 많은 테이블(여러 업무가 함께 쓰는 = 현대화 때 나누기
   * 어려운) 순으로 상위 몇 개.
   */
  private Chapter briefData(CrudMatrix m, List<Block> b) {
    briefMatrices(m, b);
    b.add(new Heading("테이블별 사용"));
    record Use(String table, long read, long write, List<String> groups, List<String> codes) {}
    List<Use> uses = new ArrayList<>();
    for (String table : m.tables()) {
      TreeSet<String> gs = new TreeSet<>();
      for (CrudMatrix.Row r : m.screens()) {
        CrudMatrix.Cell cell = r.cells().get(table);
        if (cell != null && cell.crud().matches(".*[CUD].*")) {
          gs.add(groups().of(r.location()));
        }
      }
      uses.add(
          new Use(
              short6(table),
              users(m.screens(), table, "R"),
              users(m.screens(), table, "[CUD]"),
              List.copyOf(gs),
              writers(m.transactions(), table)));
    }
    uses.sort(
        (x, y) ->
            x.groups().size() != y.groups().size()
                ? Integer.compare(y.groups().size(), x.groups().size())
                : x.write() != y.write()
                    ? Long.compare(y.write(), x.write())
                    : x.read() != y.read()
                        ? Long.compare(y.read(), x.read())
                        : x.table().compareTo(y.table()));
    boolean codes = !m.transactions().isEmpty();
    List<List<String>> rows = new ArrayList<>();
    for (Use u : uses) {
      List<String> row =
          new ArrayList<>(
              List.of(
                  u.table(),
                  String.valueOf(u.read()),
                  String.valueOf(u.write()),
                  u.groups().isEmpty()
                      ? "-"
                      : u.groups().size() + " (" + names(u.groups(), 4) + ")"));
      if (codes) {
        row.add(names(u.codes(), 3));
      }
      rows.add(row);
    }
    List<String> header =
        new ArrayList<>(
            List.of("테이블", Tr.f("읽는 {0}", screen()), Tr.f("쓰는 {0}", screen()), "쓰는 업무 묶음"));
    if (codes) {
      header.add("쓰는 거래코드");
    }
    b.addAll(
        MriChapters.brief(
            "테이블별 사용",
            Tr.f("쓰는 업무 묶음이 많은 순. 읽는·쓰는 = {0} 수.", screen()),
            header,
            rows,
            Math.min(MriDetail.TOP * 2, limit),
            -1));
    return new Chapter("데이터 접근(CRUD)", b);
  }

  private static String names(List<String> xs, int max) {
    if (xs.isEmpty()) {
      return "";
    }
    String s = String.join(", ", xs.subList(0, Math.min(max, xs.size())));
    return xs.size() > max ? Tr.f("{0} 외 {1}", s, xs.size() - max) : s;
  }

  private MriReport.SheetOnly matrixSheet(
      String caption, List<CrudMatrix.Row> rows, List<String> tables) {
    Table t = matrix(caption, rows, tables);
    return new MriReport.SheetOnly(
        new io.github.drsmin.sysmri.core.report.Sheet(
            caption, "", t.sheet().header(), matrixRows(rows, tables)));
  }

  private static List<List<String>> matrixRows(List<CrudMatrix.Row> rows, List<String> tables) {
    List<List<String>> out = new ArrayList<>();
    for (CrudMatrix.Row r : rows) {
      List<String> row = new ArrayList<>(List.of(rowId(r.id()), r.name()));
      for (String t : tables) {
        CrudMatrix.Cell c = r.cells().get(t);
        row.add(c == null ? "" : c.crud() + (c.candidate() ? "?" : ""));
      }
      out.add(row);
    }
    return out;
  }

  private Table matrix(String caption, List<CrudMatrix.Row> rows, List<String> tables) {
    List<String> header = new ArrayList<>(List.of("ID", "이름"));
    tables.forEach(t -> header.add(short6(t)));
    List<List<String>> out = new ArrayList<>();
    for (CrudMatrix.Row r : rows) {
      List<String> row = new ArrayList<>(List.of(rowId(r.id()), r.name()));
      for (String t : tables) {
        CrudMatrix.Cell c = r.cells().get(t);
        row.add(c == null ? "" : c.crud() + (c.candidate() ? "?" : ""));
      }
      out.add(row);
    }
    return MriChapters.table(caption, "", header, out, limit);
  }

  private static String rowId(String id) {
    int colon = id.indexOf(':');
    String s = colon < 0 ? id : id.substring(colon + 1);
    return s.substring(s.lastIndexOf('/') + 1);
  }

  private static String short6(String table) {
    return table.startsWith("table:") ? table.substring(6) : table;
  }

  private static long users(List<CrudMatrix.Row> rows, String table, String regex) {
    return rows.stream()
        .map(r -> r.cells().get(table))
        .filter(c -> c != null && c.crud().matches(".*" + regex + ".*"))
        .count();
  }

  private static List<String> writers(List<CrudMatrix.Row> rows, String table) {
    return rows.stream()
        .filter(
            r -> r.cells().get(table) != null && r.cells().get(table).crud().matches(".*[CUD].*"))
        .map(CrudMatrix.Row::id)
        .toList();
  }

  // ── 8. 현대화 난이도 ──

  Chapter difficulty(List<MriReport.Metric> cards) {
    DifficultyResult d = in.difficulty();
    List<Block> b = new ArrayList<>();
    b.add(new MriReport.Cards(cards));
    MriChapters.text(
        b,
        in.criteria()
            .text(
                "difficulty.intro",
                Map.of(
                    "score", String.valueOf(d.score()), "grade", in.criteria().grade(d.score()))));
    if (detail.brief()) {
      return briefDifficulty(d, b);
    }
    List<Bar> bars = new ArrayList<>();
    for (TransactionScore t :
        d.transactions().subList(0, Math.min(limit, d.transactions().size()))) {
      bars.add(
          new Bar(
              t.rank() + ". " + t.name(),
              t.score(),
              100,
              Tr.f("{0}점", t.score()) + (t.quickWin() ? t(" · 빠른 성과") : ""),
              in.criteria().tone(t.score())));
    }
    b.add(new Bars("거래별 난이도(현대화 순서)", bars));
    b.add(ranking(d));
    b.add(new Heading("모듈별 난이도"));
    b.add(modules(d));
    b.add(new Heading("거래별 주요 근거"));
    b.add(factors(d));
    return new Chapter("현대화 난이도", b);
  }

  /** 간추린 현대화 난이도(D-100): 업무 묶음별 평균 막대, 모듈별 난이도, 어려운 거래 상위 몇 건의 근거. 거래별 순위·근거 전체는 xlsx·md. */
  private Chapter briefDifficulty(DifficultyResult d, List<Block> b) {
    List<Bar> bars = new ArrayList<>();
    MriGroups.collect(d.transactions(), t -> groups().of(t.location()))
        .forEach(
            (g, ts) -> {
              int avg =
                  (int)
                      Math.round(ts.stream().mapToInt(TransactionScore::score).average().orElse(0));
              int max = ts.stream().mapToInt(TransactionScore::score).max().orElse(0);
              bars.add(
                  new Bar(
                      g,
                      avg,
                      100,
                      Tr.f("평균 {0}점 · 최고 {1}점 · 거래 {2}", avg, max, ts.size()),
                      in.criteria().tone(avg)));
            });
    bars.sort(
        (x, y) ->
            x.value() != y.value()
                ? Integer.compare(y.value(), x.value())
                : x.label().compareTo(y.label()));
    b.add(new Bars("업무 묶음별 난이도(평균, 높은 순)", bars.subList(0, Math.min(limit, bars.size()))));
    Table ranking = ranking(d);
    b.add(
        new MriReport.SheetOnly(
            new io.github.drsmin.sysmri.core.report.Sheet(
                "거래별 난이도", "", ranking.sheet().header(), rankingRows(d))));
    b.add(new Heading("모듈별 난이도"));
    b.add(modules(d));
    b.add(new Heading("어려운 거래의 주요 근거"));
    List<TransactionScore> hard = new ArrayList<>(d.transactions());
    hard.sort(
        (x, y) ->
            x.score() != y.score()
                ? Integer.compare(y.score(), x.score())
                : Integer.compare(x.rank(), y.rank()));
    b.addAll(
        MriChapters.brief(
            "거래별 주요 근거",
            in.criteria().text("difficulty.evidence.note") + t(" 총점 높은 순."),
            List.of(screen(), "총점", "주요 항목", "비고"),
            factorRows(hard),
            Math.min(MriDetail.TOP, limit),
            1));
    return new Chapter("현대화 난이도", b);
  }

  private Table ranking(DifficultyResult d) {
    List<String> header = new ArrayList<>(List.of("순서", screen(), "패턴", "총점"));
    for (Component c : Component.values()) {
      header.add(c.label());
    }
    header.add("빠른 성과");
    return MriChapters.table("거래별 난이도", "", header, rankingRows(d), limit, 3);
  }

  private static List<List<String>> rankingRows(DifficultyResult d) {
    List<List<String>> rows = new ArrayList<>();
    for (TransactionScore t : d.transactions()) {
      List<String> r =
          new ArrayList<>(
              List.of(
                  String.valueOf(t.rank()),
                  t.name(),
                  t.pattern() == null ? "-" : t.pattern(),
                  String.valueOf(t.score())));
      for (Component c : Component.values()) {
        r.add(String.valueOf(t.component(c)));
      }
      r.add(t.quickWin() ? "●" : "");
      rows.add(r);
    }
    return rows;
  }

  private Table modules(DifficultyResult d) {
    List<String> header = new ArrayList<>(List.of("모듈", "총점"));
    for (Component c : Component.values()) {
      header.add(c.label());
    }
    header.addAll(List.of("거래", "최저~최고"));
    List<List<String>> rows = new ArrayList<>();
    for (ModuleScore m : d.modules()) {
      List<String> r = new ArrayList<>(List.of(m.module(), String.valueOf(m.score())));
      for (Component c : Component.values()) {
        r.add(String.valueOf(m.components().getOrDefault(c, 0)));
      }
      r.add(String.valueOf(m.transactions()));
      r.add(m.min() + "~" + m.max());
      rows.add(r);
    }
    return MriChapters.table("모듈별 난이도", "", header, rows, limit, 1);
  }

  private Table factors(DifficultyResult d) {
    return MriChapters.table(
        "거래별 주요 근거",
        in.criteria().text("difficulty.evidence.note"),
        List.of(screen(), "총점", "주요 항목", "비고"),
        factorRows(d.transactions()),
        limit);
  }

  private static List<List<String>> factorRows(List<TransactionScore> ts) {
    List<List<String>> rows = new ArrayList<>();
    for (TransactionScore t : ts) {
      String top =
          t.factors().stream()
              .filter(f -> f.points() > 0)
              .sorted((a, b) -> Integer.compare(b.points(), a.points()))
              .limit(4)
              .map(f -> f.label() + " " + f.count() + "→" + f.points())
              .collect(Collectors.joining(", "));
      rows.add(List.of(t.name(), String.valueOf(t.score()), top, String.join(" ", t.notes())));
    }
    return rows;
  }

  // ── 종합 소견의 단계 제안 ──

  /** 1단계 = 빠른 성과, 3단계 = 총점 phase.hard 이상, 2단계 = 나머지(이름·경계는 결과서 기준 D-076). */
  private Map<String, List<TransactionScore>> phases() {
    List<String> names = in.criteria().phaseNames();
    int hard = in.criteria().phaseHard();
    Map<String, List<TransactionScore>> m = new LinkedHashMap<>();
    names.forEach(n -> m.put(n, new ArrayList<>()));
    for (TransactionScore t : in.difficulty().transactions()) {
      int i;
      if (t.quickWin()) {
        i = 0;
      } else if (t.score() >= hard) {
        i = 2;
      } else {
        i = 1;
      }
      m.get(names.get(i)).add(t);
    }
    return m;
  }

  String phaseText() {
    return in.criteria().phaseText();
  }

  Table phaseTable() {
    List<List<String>> rows = new ArrayList<>();
    for (Map.Entry<String, List<TransactionScore>> e : phases().entrySet()) {
      List<TransactionScore> ts = e.getValue();
      rows.add(
          List.of(
              e.getKey(),
              String.valueOf(ts.size()),
              ts.isEmpty() ? "-" : phaseNames(ts),
              patternsOf(ts)));
    }
    return MriChapters.table(
        "현대화 단계", "", List.of("단계", "거래 수", "거래(총점)", "패턴"), rows, Integer.MAX_VALUE);
  }

  /** 단계의 거래(총점). 간추린 결과서는 앞 {@link #PHASE_NAMES} 건만 적고 "외 N건"(D-100). */
  private String phaseNames(List<TransactionScore> ts) {
    int max = detail.brief() ? PHASE_NAMES : Integer.MAX_VALUE;
    String s =
        ts.stream()
            .limit(max)
            .map(t -> t.name() + "(" + t.score() + ")")
            .collect(Collectors.joining(", "));
    return ts.size() > max ? Tr.f("{0} 외 {1}건", s, ts.size() - max) : s;
  }

  private static final int PHASE_NAMES = 5;

  private static String patternsOf(List<TransactionScore> ts) {
    Set<String> s = new TreeSet<>();
    ts.forEach(t -> s.add(t.pattern() == null ? "미분류" : t.pattern()));
    return s.isEmpty() ? "-" : String.join(", ", s);
  }
}
