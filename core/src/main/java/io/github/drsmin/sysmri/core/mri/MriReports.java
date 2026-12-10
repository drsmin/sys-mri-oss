package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.pattern.Classification;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.Confidence;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.stack.StackItem;
import io.github.drsmin.sysmri.core.stack.TechStack;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 분석 결과 → 결과서(D-063). 소견은 규칙으로만 만든다(같은 입력 → 같은 문장): EOL 스택, 비정형·미분류 거래, 데이터 쓰기 집중, 낮은 신뢰도 연결, 난이도
 * 등급·빠른 성과. 장의 내용은 {@link MriChapters}.
 */
public final class MriReports {

  /** 기본 제목. */
  public static final String TITLE = "시스템 분석(MRI) 결과서";

  /** 표 하나의 기본 행 상한(넘으면 잘라 "외 N건"을 적고, 전체는 xlsx). */
  public static final int DEFAULT_LIMIT = 60;

  /** CRUD 매트릭스 질의 옵션: 후보까지, 경로 수 제한 없이(웹 내려받기·CLI 와 같다). */
  public static final QueryOptions CRUD_OPTIONS =
      new QueryOptions(10, Confidence.LOW, 100_000, Set.of());

  /** 지난 분석 대비 장 제목(D-074). */
  public static final String DIFF_TITLE = "지난 분석 대비";

  /** 지난 분석 대비 소견의 규칙 이름(이 소견 자체는 비교에서 뺀다). */
  static final String DIFF_FINDING = "diff";

  /** 분석 추이 소견의 규칙 이름(D-079, 이 소견도 비교에서 뺀다). */
  static final String TREND_FINDING = "trend";

  private MriReports() {}

  /** 기본 제목·행 상한으로. */
  public static MriReport build(MriInput in) {
    return build(in, TITLE, DEFAULT_LIMIT);
  }

  /**
   * @param title 표지 제목(비면 {@link #TITLE})
   * @param limit 표 하나의 행 상한(1 이상)
   */
  public static MriReport build(MriInput in, String title, int limit) {
    return build(in, title, limit, MriDetail.FULL);
  }

  /** 결과서 분량(D-100)을 정해서. {@code auto} 는 {@link #detail(MriInput, String)}. */
  public static MriReport build(MriInput in, String title, int limit, MriDetail detail) {
    MriChapters ch = new MriChapters(in, Math.max(1, limit), detail);
    int top = detail.brief() ? MriDetail.TOP : 0;
    List<Metric> metrics = metrics(in);
    List<Finding> findings = findings(in);
    if (in.tuning() != null) {
      findings = append(findings, MriSqlChapter.finding(in.tuning(), in.criteria()));
    }
    io.github.drsmin.sysmri.core.security.Sast sast = MriSastChapter.of(in);
    io.github.drsmin.sysmri.core.agent.AgentTuning agents = agents(in);
    if (agents != null) {
      findings = append(findings, MriAgentChapter.finding(agents, in.criteria()));
      findings = append(findings, MriAgentGuard.finding(agents, in.criteria()));
    }
    MriDiff diff = diff(in, metrics, findings);
    if (diff != null) {
      findings = append(findings, MriDiffChapter.finding(diff, in.criteria()));
    }
    MriTrend trend = MriTrend.of(in, metrics, findings);
    if (trend != null) {
      findings = append(findings, MriTrendChapter.finding(trend, in.criteria()));
    }
    List<Chapter> chapters = new ArrayList<>();
    io.github.drsmin.sysmri.core.size.Size size = MriSizeChapter.of(in); // 시스템 규모(D-128)
    chapters.add(ch.overview(size));
    chapters.add(ch.summary(metrics, findings));
    if (diff != null) {
      chapters.add(MriDiffChapter.of(diff, Math.max(1, limit), in.criteria(), top));
    }
    if (trend != null) {
      chapters.add(MriTrendChapter.of(trend, Math.max(1, limit), in.criteria(), top));
    }
    MriSizeChapter.add(chapters, size, Math.max(1, limit), in.criteria(), detail); // 기술 스택 앞
    body(
        ch,
        chapters,
        detail,
        in.tuning() == null
            ? null
            : MriSqlChapter.of(in.tuning(), Math.max(1, limit), in.criteria(), top),
        security(
            MriSastChapter.chapter(sast, Math.max(1, limit), in.criteria(), top),
            MriPrivacyChapter.chapter(
                MriPrivacyChapter.of(in), Math.max(1, limit), in.criteria(), top),
            MriBatchChapter.chapter(MriBatchChapter.of(in), Math.max(1, limit), in.criteria(), top),
            MriInfraChapter.chapter(MriInfraChapter.of(in), Math.max(1, limit), in.criteria(), top),
            MriQualityChapter.chapter(
                MriQualityChapter.of(in), Math.max(1, limit), in.criteria(), top)),
        agents == null ? null : MriAgentChapter.of(agents, Math.max(1, limit), in.criteria(), top));
    addContrib(chapters, in, limit, top);
    return new MriReport(
        title == null || title.isBlank() ? TITLE : title,
        in.meta(),
        metrics,
        findings,
        chapters,
        in.criteria());
  }

  /** 담당자·지식 분포는 요약 분량에서도 싣는다(이력을 붙였다 = 보려는 것, D-141) — 부록 앞. */
  private static void addContrib(List<Chapter> chapters, MriInput in, int limit, int top) {
    Chapter contrib =
        MriContrib.chapter(MriContrib.ofReport(in), Math.max(1, limit), in.criteria(), top);
    if (contrib != null) {
      chapters.add(chapters.size() - 1, contrib);
    }
  }

  /** 있는 분석 세트 장만(코드 보안·개인정보·배치). */
  private static List<Chapter> security(Chapter... cs) {
    return java.util.Arrays.stream(cs).filter(java.util.Objects::nonNull).toList();
  }

  /** 본 장들(D-100 분량). SQL 튜닝 장(D-102)은 CRUD 바로 뒤 — 같은 SQL 을 성능 쪽에서 본다. */
  /** 에이전트 구조와 튜닝 포인트(D-108). 에이전트·모델 설정이 없으면 null(장·소견 없음). */
  static io.github.drsmin.sysmri.core.agent.AgentTuning agents(MriInput in) {
    io.github.drsmin.sysmri.core.agent.AgentTuning t =
        io.github.drsmin.sysmri.core.agent.AgentTuning.of(
            in.graph(), in.criteria().agentTuning(), in.agentTraces());
    return t.isEmpty() ? null : t;
  }

  private static void body(
      MriChapters ch,
      List<Chapter> out,
      MriDetail detail,
      Chapter sql,
      List<Chapter> security,
      Chapter agent) {
    if (detail == MriDetail.SUMMARY) {
      out.add(ch.stack());
    } else {
      out.addAll(List.of(ch.stack(), ch.structure(), ch.flows(), ch.patterns(), ch.data()));
    }
    if (sql != null) {
      out.add(sql);
    }
    if (detail != MriDetail.SUMMARY) {
      out.addAll(
          security); // 코드 보안(D-119)·개인정보 흐름(D-120)·배치(D-121)·인프라(D-122)·품질(D-123) — SQL 튜닝 다음
    }
    if (agent != null) {
      out.add(agent);
    }
    if (detail != MriDetail.SUMMARY) {
      out.add(ch.difficulty());
    }
    out.add(ch.appendix());
  }

  /**
   * 결과서 분량(D-100): {@code auto}(비면 auto)·{@code summary}·{@code standard}·{@code full}. auto 는 거래
   * 수로 정한다.
   */
  public static MriDetail detail(MriInput in, String value) {
    int n = Math.max(in.patterns().transactions().size(), in.difficulty().transactions().size());
    return MriDetail.resolve(value, n);
  }

  /** 지난 분석이 붙어 있으면 비교(D-074), 없으면 null. */
  static MriDiff diff(MriInput in, List<Metric> metrics, List<Finding> findings) {
    MriDigest cur = MriDigest.of(in, metrics, findings);
    if (in.previousDigest() != null) {
      return MriDiff.of(in.previousDigest(), cur, true);
    }
    return in.previous() == null ? null : MriDiff.of(MriDigest.of(in.previous()), cur, false);
  }

  /** 추이(D-077)만(웹 요약·MCP·CLI {@code mri-trend}). 추이 회차가 없으면 null. */
  public static MriTrend trend(MriInput in) {
    return MriTrend.of(in);
  }

  /** 추이 장(D-077)을 따로(CLI {@code mri-trend} 가 요지만으로 만들 때). */
  public static Chapter trendChapter(MriTrend t, int limit) {
    return trendChapter(t, limit, MriCriteria.defaults());
  }

  /** 추이 장을 결과서 기준(장 문장 {@code text.trend.*}, D-083)으로. */
  public static Chapter trendChapter(MriTrend t, int limit, MriCriteria k) {
    return MriTrendChapter.of(t, Math.max(1, limit), k);
  }

  /** 추이 그림(D-077) — 결과서와 같은 그림. */
  public static MriFigure trendFigure(MriTrend t) {
    return MriTrendChapter.figure(t);
  }

  /** 지난 분석 대비 비교만(웹 요약·CLI {@code mri-diff}). 지난 분석이 없으면 null. */
  public static MriDiff diff(MriInput in) {
    return in.hasPrevious() ? diff(in, metrics(in), findings(in)) : null;
  }

  /** 소견 하나를 더해 다시 정렬한다. 기준에서 꺼 두어 null 이면 그대로. */
  private static List<Finding> append(List<Finding> fs, Finding f) {
    if (f == null) {
      return fs;
    }
    List<Finding> out = new ArrayList<>(fs);
    out.add(f);
    return sorted(out);
  }

  static long count(MriInput in, NodeKind k) {
    return in.graph().nodes().values().stream()
        .filter(n -> n.kind() == k && !TechStack.isStackNode(n))
        .count();
  }

  /** 소스 노드가 나온 파일 수(스택 근거 노드는 뺀다). */
  static int files(MriInput in) {
    Set<String> files = new TreeSet<>();
    for (CodeNode n : in.graph().nodes().values()) {
      if (!TechStack.isStackNode(n)) {
        String f = MriChapters.fileOf(n.location());
        if (!f.isEmpty()) {
          files.add(f);
        }
      }
    }
    return files.size();
  }

  static long lowEdges(MriInput in) {
    return in.graph().edges().stream().filter(e -> Confidence.of(e) == Confidence.LOW).count();
  }

  /** 지표 카드 표시(말투 D-110): 진입점 카드 이름, 거래코드가 없으면 그 카드를 뺀다. 요지·비교의 지표 이름은 그대로. */
  static List<Metric> cards(MriInput in, List<Metric> metrics) {
    List<Metric> out = new ArrayList<>();
    for (Metric m : metrics) {
      if (m.label().equals("거래코드") && in.crud().transactions().isEmpty()) {
        continue;
      }
      out.add(
          m.label().equals("화면·진입점")
              ? new Metric(in.criteria().voice().term("card.entry"), m.value(), m.note(), m.tone())
              : m);
    }
    return out;
  }

  static List<Metric> metrics(MriInput in) {
    MriCriteria k = in.criteria();
    Classification c = in.patterns();
    DifficultyResult d = in.difficulty();
    int flagged = in.stack().flagged().size();
    int irregular = c.irregularPercent();
    List<Metric> m = new ArrayList<>();
    m.add(new Metric("분석 파일", String.valueOf(files(in)), k.metricNote("files", Map.of()), "base"));
    m.add(
        new Metric(
            "화면·진입점",
            String.valueOf(count(in, NodeKind.ENTRYPOINT)),
            k.metricNote("entrypoints", Map.of()),
            "base"));
    m.add(
        new Metric(
            "거래코드",
            String.valueOf(in.crud().transactions().size()),
            k.metricNote("transactions", Map.of()),
            "base"));
    m.add(
        new Metric(
            "테이블",
            String.valueOf(count(in, NodeKind.TABLE)),
            k.metricNote("tables", Map.of()),
            "base"));
    m.add(
        new Metric(
            "지원 종료·구식 기술",
            flagged + "건",
            k.metricNote(
                "stack",
                Map.of(
                    "count",
                    String.valueOf(flagged),
                    "total",
                    String.valueOf(in.stack().items().size()))),
            flagged > 0 ? "high" : "low"));
    if (count(in, NodeKind.TABLE) == 0 && !c.transactions().isEmpty()) {
      // 테이블이 없는 시스템(파일·외부 API 로 일함, D-126): 표준 패턴은 데이터 접근 계층을 전제로 하니 비율을 내지 않는다
      m.add(new Metric("비정형 거래", "해당 없음", k.metricNote("nodata", Map.of()), "base"));
    } else {
      m.add(
          new Metric(
              "비정형 거래",
              irregular + "%",
              k.metricNote(
                  "irregular",
                  Map.of(
                      "percent",
                      String.valueOf(irregular),
                      "high",
                      String.valueOf(k.irregularHigh()))),
              irregular >= k.irregularHigh() ? "high" : irregular > 0 ? "mid" : "low"));
    }
    m.add(
        new Metric(
            "현대화 난이도",
            d.score() + "점",
            k.metricNote(
                "difficulty",
                Map.of("score", String.valueOf(d.score()), "grade", k.grade(d.score()))),
            k.tone(d.score())));
    long quick = d.transactions().stream().filter(TransactionScore::quickWin).count();
    m.add(
        new Metric(
            "빠른 성과 후보",
            quick + "건",
            k.metricNote("quick", Map.of("count", String.valueOf(quick))),
            quick > 0 ? "low" : "mid"));
    return m;
  }

  /** 주요 소견(높음 → 중간 → 참고). */
  static List<Finding> findings(MriInput in) {
    List<Finding> out = new ArrayList<>();
    stackFinding(in, out);
    vulnFinding(in, out);
    expiringFinding(in, out);
    patternFindings(in, out);
    dataFinding(in, out);
    difficultyFindings(in, out);
    MriFront.hits(in.graph()).forEach(h -> add(out, in, h.key(), null, h.vars()));
    Finding sast = MriSastChapter.finding(MriSastChapter.of(in), in.criteria()); // D-119
    if (sast != null) {
      out.add(sast);
    }
    Finding pii = MriPrivacyChapter.finding(MriPrivacyChapter.of(in), in.criteria()); // D-120
    if (pii != null) {
      out.add(pii);
    }
    Finding batch = MriBatchChapter.finding(MriBatchChapter.of(in), in.criteria()); // D-121
    if (batch != null) {
      out.add(batch);
    }
    Finding infra = MriInfraChapter.finding(MriInfraChapter.of(in), in.criteria()); // D-122
    if (infra != null) {
      out.add(infra);
    }
    Finding quality = MriQualityChapter.finding(MriQualityChapter.of(in), in.criteria()); // D-123
    if (quality != null) {
      out.add(quality);
    }
    Finding contrib = MriContrib.finding(MriContrib.ofReport(in), in.criteria()); // D-127
    if (contrib != null) {
      out.add(contrib);
    }
    long low = lowEdges(in);
    if (low > 0) {
      add(out, in, "confidence.low", null, Map.of("count", String.valueOf(low)));
    }
    return sorted(out);
  }

  /** 기준(D-076)으로 소견 하나를 만들어 더한다. 기준에서 꺼 두었으면 더하지 않는다. */
  private static void add(
      List<Finding> out, MriInput in, String key, String variant, Map<String, String> vars) {
    Finding f = in.criteria().finding(key, variant, vars);
    if (f != null) {
      out.add(f);
    }
  }

  private static List<Finding> sorted(List<Finding> out) {
    List<Finding> sorted = new ArrayList<>();
    for (String level : MriCriteria.LEVELS) {
      out.stream().filter(f -> f.level().equals(level)).forEach(sorted::add);
    }
    return sorted;
  }

  private static void stackFinding(MriInput in, List<Finding> out) {
    List<StackItem> flagged = in.stack().flagged();
    if (flagged.isEmpty()) {
      return;
    }
    String names = flagged.stream().map(StackItem::label).collect(Collectors.joining(", "));
    boolean eol =
        flagged.stream().anyMatch(i -> i.eol().stream().anyMatch(e -> e.status().equals("EOL")));
    add(
        out,
        in,
        "stack.flagged",
        eol ? "eol" : null,
        Map.of("count", String.valueOf(flagged.size()), "names", names));
  }

  /** 번들과 맞은 취약점(D-066): 치명·높음이 있으면 높음, 아니면 중간. */
  private static void vulnFinding(MriInput in, List<Finding> out) {
    var vs = in.stack().vulnerabilities();
    var excepted = in.stack().exceptedVulnerabilities();
    if (vs.isEmpty()) {
      if (!excepted.isEmpty()) {
        add(out, in, "vuln.excepted", null, Map.of("excepted", exceptedNote(in)));
      }
      return;
    }
    Map<String, Long> bySev = new LinkedHashMap<>();
    for (String sev : List.of("CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN")) {
      long n =
          vs.stream()
              .filter(v -> v.match().advisory().severity().equals(sev))
              .map(v -> v.match().advisory().id())
              .distinct()
              .count();
      if (n > 0) {
        bySev.put(sev, n);
      }
    }
    String counts =
        bySev.entrySet().stream()
            .map(e -> MriChapters.SEVERITY.get(e.getKey()) + " " + e.getValue())
            .collect(Collectors.joining("·"));
    String libs =
        vs.stream()
            .map(v -> v.name() + " " + v.match().version())
            .distinct()
            .collect(Collectors.joining(", "));
    boolean severe = bySev.containsKey("CRITICAL") || bySev.containsKey("HIGH");
    add(
        out,
        in,
        "vuln",
        severe ? "severe" : null,
        Map.of(
            "total",
            String.valueOf(bySev.values().stream().mapToLong(Long::longValue).sum()),
            "counts",
            counts,
            "libs",
            libs,
            "asOf",
            String.valueOf(in.stack().vulnAsOf()),
            "notes",
            newSince(in)
                + (excepted.isEmpty() ? "" : " " + exceptedNote(in) + "은 뺐다.")
                + expiredNote(in)));
  }

  /** 예외 처리된 공지 수와 만료 임박 수(D-070). */
  private static String exceptedNote(MriInput in) {
    var ex = in.stack().exceptedVulnerabilities();
    long ids = ex.stream().map(v -> v.match().advisory().id()).distinct().count();
    long soon =
        ex.stream()
            .filter(v -> v.exception().expiresSoon())
            .map(v -> v.match().advisory().id())
            .distinct()
            .count();
    return "예외 처리된 공지 "
        + ids
        + "건"
        + (soon > 0 ? "(" + soon + "건은 " + in.stack().exceptions().soonDays() + "일 안에 만료)" : "");
  }

  /** 가리고 있는 은행 예외가 곧 만료(D-080). 없으면 싣지 않는다 — 그래서 임박이 없으면 결과서가 그대로다. */
  private static void expiringFinding(MriInput in, List<Finding> out) {
    var soon = in.stack().expiringExceptions();
    if (soon.isEmpty()) {
      return;
    }
    String names =
        soon.stream()
                .limit(5)
                .map(
                    x ->
                        x.entry().id()
                            + " "
                            + x.entry().target()
                            + " "
                            + x.entry().expires()
                            + "("
                            + x.daysLeft()
                            + "일)")
                .collect(Collectors.joining(", "))
            + (soon.size() > 5 ? " 외 " + (soon.size() - 5) + "줄" : "");
    long covers = soon.stream().mapToLong(x -> in.stack().coveredBy(x.entry())).sum();
    add(
        out,
        in,
        "vuln.expiring",
        null,
        Map.of(
            "count",
            String.valueOf(soon.size()),
            "days",
            String.valueOf(in.stack().exceptions().soonDays()),
            "first",
            soon.get(0).entry().expires().toString(),
            "names",
            names,
            "covers",
            String.valueOf(covers)));
  }

  /** 예외가 만료돼 다시 넣은 공지(D-070). 없으면 빈 값. */
  private static String expiredNote(MriInput in) {
    String ids =
        in.stack().vulnerabilities().stream()
            .filter(v -> v.exception() != null)
            .map(v -> v.match().advisory().primaryId())
            .distinct()
            .collect(Collectors.joining(", "));
    return ids.isEmpty() ? "" : " 예외가 만료돼 다시 넣은 공지: " + ids + ".";
  }

  /** 지난 번들 대비 새로 걸린 공지(D-068). 없거나 지난 번들이 없으면 빈 값. */
  private static String newSince(MriInput in) {
    var vc = in.stack().vulnChanges();
    if (!vc.available()) {
      return "";
    }
    var fresh = vc.changes(io.github.drsmin.sysmri.core.stack.VulnChanges.Kind.NEW);
    if (fresh.isEmpty()) {
      return " 지난 번들(기준일 " + vc.previous().asOf() + ") 뒤 새로 걸린 것은 없다.";
    }
    return " 그중 지난 번들(기준일 "
        + vc.previous().asOf()
        + ") 뒤 새로 걸린 공지 "
        + fresh.stream()
            .map(c -> c.vuln().match().advisory().primaryId())
            .distinct()
            .collect(Collectors.joining(", "))
        + ".";
  }

  private static void patternFindings(MriInput in, List<Finding> out) {
    if (count(in, NodeKind.TABLE) == 0) {
      return; // 테이블이 없는 시스템은 계층 패턴 소견을 내지 않는다(D-126)
    }
    Classification c = in.patterns();
    int total = c.transactions().size();
    int threshold = c.rules().threshold();
    List<Transaction> queue = c.reviewQueue(threshold);
    if (total > 0 && !queue.isEmpty()) {
      add(
          out,
          in,
          "pattern.irregular",
          c.irregularPercent() >= in.criteria().irregularHigh() ? "high" : null,
          Map.of(
              "total", String.valueOf(total),
              "count", String.valueOf(queue.size()),
              "percent", String.valueOf(c.irregularPercent()),
              "names", names(queue, 4)));
    }
    List<Transaction> none = c.unclassified();
    if (!none.isEmpty()) {
      add(
          out,
          in,
          "pattern.unclassified",
          null,
          Map.of("count", String.valueOf(none.size()), "names", names(none, 4)));
    }
  }

  private static void dataFinding(MriInput in, List<Finding> out) {
    CrudMatrix m = in.crud();
    Map<String, Integer> writers = new LinkedHashMap<>();
    for (CrudMatrix.Row r : m.transactions()) {
      // 칸 지도는 Map.copyOf(실행마다 순서가 다르다) — 이름 순으로 돌아 같은 수면 이름 순이 되게 한다
      new java.util.TreeMap<>(r.cells())
          .forEach(
              (table, cell) -> {
                if (cell.crud().matches(".*[CUD].*")) {
                  writers.merge(table, 1, Integer::sum);
                }
              });
    }
    if (writers.isEmpty()) {
      return;
    }
    String list =
        writers.entrySet().stream()
            .sorted(
                Map.Entry.<String, Integer>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .map(e -> e.getKey().replaceFirst("^table:", "") + "(" + e.getValue() + ")")
            .collect(Collectors.joining(", "));
    add(out, in, "data.writers", null, Map.of("list", list));
  }

  private static void difficultyFindings(MriInput in, List<Finding> out) {
    DifficultyResult d = in.difficulty();
    if (d.transactions().isEmpty()) {
      return;
    }
    MriCriteria k = in.criteria();
    List<TransactionScore> hard =
        d.transactions().stream().filter(t -> t.score() >= k.gradeHigh()).toList();
    if (!hard.isEmpty()) {
      add(
          out,
          in,
          "difficulty.hard",
          null,
          Map.of(
              "top", k.gradeNames().get(2),
              "high", String.valueOf(k.gradeHigh()),
              "count", String.valueOf(hard.size()),
              "names", scoreNames(hard)));
    }
    List<TransactionScore> quick =
        d.transactions().stream().filter(TransactionScore::quickWin).toList();
    if (!quick.isEmpty()) {
      add(
          out,
          in,
          "difficulty.quick",
          null,
          Map.of("count", String.valueOf(quick.size()), "names", scoreNames(quick)));
    }
  }

  private static String names(List<Transaction> ts, int max) {
    String s = ts.stream().limit(max).map(Transaction::name).collect(Collectors.joining(", "));
    return ts.size() > max ? s + " 외 " + (ts.size() - max) + "건" : s;
  }

  private static String scoreNames(List<TransactionScore> ts) {
    String s =
        ts.stream()
            .limit(4)
            .map(t -> t.name() + " " + t.score() + "점")
            .collect(Collectors.joining(", "));
    return ts.size() > 4 ? s + " 외 " + (ts.size() - 4) + "건" : s;
  }
}
