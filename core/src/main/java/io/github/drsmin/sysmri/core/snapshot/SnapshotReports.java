package io.github.drsmin.sysmri.core.snapshot;

import io.github.drsmin.sysmri.core.difficulty.DifficultyMaps;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.mri.MriReport;
import io.github.drsmin.sysmri.core.mri.MriReports;
import io.github.drsmin.sysmri.core.query.CrudMatrix;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.report.ChangeRequest;
import io.github.drsmin.sysmri.core.report.ChangeRequests;
import io.github.drsmin.sysmri.core.report.GitDiff;
import io.github.drsmin.sysmri.core.report.ImpactReport;
import io.github.drsmin.sysmri.core.report.ImpactReports;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 스냅샷 위의 변경 영향도 리포트·CRUD 매트릭스(D-024). MCP {@code change_impact}·{@code crud_matrix} 와 웹 API 가 이것만
 * 부른다 — 입력 해석(변경 목록·git diff)과 머리 정보가 소비자마다 달라지지 않게. Git diff 는 원문 루트({@code --root}·{@code
 * --src})에서 돈다.
 */
public final class SnapshotReports {

  private SnapshotReports() {}

  /**
   * @param changes 변경요청(형식은 {@link ChangeRequests})
   * @param base 비교 기준 커밋. null 이면 git diff 없음
   * @param head 비교 대상 커밋. null 이면 작업 트리
   * @throws IllegalArgumentException 입력이 없거나, base 가 있는데 원문 루트가 없다
   * @throws UncheckedIOException git 실패
   */
  public static ImpactReport report(
      SnapshotContext ctx, List<String> changes, String base, String head, QueryOptions o) {
    List<ChangeRequest> reqs = new ArrayList<>(new ChangeRequests(ctx.graph()).resolveAll(changes));
    boolean diff = base != null && !base.isBlank();
    if (diff) {
      if (ctx.sourceRoot() == null) {
        throw new IllegalArgumentException(
            "base·head 비교는 원문 루트(--root 또는 --src)가 git 저장소 안에 있어야 한다");
      }
      try {
        String text = GitDiff.run(ctx.sourceRoot(), base, head);
        reqs.addAll(GitDiff.toRequests(ctx.graph(), GitDiff.parse(text)));
      } catch (IOException e) {
        throw new UncheckedIOException(e.getMessage(), e);
      }
    } else if (head != null && !head.isBlank()) {
      throw new IllegalArgumentException("head 는 base 와 함께 쓴다");
    }
    if (reqs.isEmpty()) {
      throw new IllegalArgumentException("변경이 없다: changes 또는 base(·head)를 넣는다");
    }
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", ctx.ref().systemId());
    meta.put("스냅샷", ctx.ref().snapshotId());
    if (diff) {
      meta.put("비교", base + " → " + (head == null || head.isBlank() ? "(작업 트리)" : head));
    }
    return new ImpactReports(ctx.query(), ctx.classification()).build(reqs, o, meta);
  }

  /**
   * 현대화 난이도(D-025) — MCP {@code difficulty_scores} 와 웹 {@code /api/difficulty} 가 같은 답을 내게 여기서만 인자를
   * 푼다.
   *
   * @param scope {@code transaction}(기본)·{@code module}
   * @param order {@code easy_first}(기본, 현대화 순서)·{@code hard_first}
   * @param limit 돌려줄 행 수
   * @param factors 거래마다 항목 근거를 실을까
   * @param entry 진입점 하나만(주면 그 거래와 항목 근거, scope·order 무시)
   * @throws IllegalArgumentException 모르는 scope·order, 없는 진입점
   */
  public static Map<String, Object> difficulty(
      SnapshotContext ctx, String scope, String order, int limit, boolean factors, String entry) {
    DifficultyResult r = ctx.difficulty();
    if (entry != null && !entry.isBlank()) {
      TransactionScore t =
          r.find(entry)
              .orElseThrow(
                  () ->
                      new IllegalArgumentException(
                          "그 진입점의 거래가 없다: " + entry + " — entry 없이 불러 목록을 본다"));
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("weights", r.weights().version());
      m.put("rules", r.rules());
      m.put("transactionCount", r.transactions().size());
      m.put("transaction", DifficultyMaps.transaction(t, true));
      m.put("formula", DifficultyMaps.formula(r.weights()));
      return m;
    }
    return DifficultyMaps.scores(r, scope(scope), order(order), limit, factors);
  }

  private static DifficultyMaps.Scope scope(String s) {
    if (s == null || s.isBlank() || s.equals("transaction")) {
      return DifficultyMaps.Scope.TRANSACTION;
    }
    if (s.equals("module")) {
      return DifficultyMaps.Scope.MODULE;
    }
    throw new IllegalArgumentException("scope 는 transaction·module 중 하나: " + s);
  }

  private static DifficultyMaps.Order order(String s) {
    if (s == null || s.isBlank() || s.equals("easy_first")) {
      return DifficultyMaps.Order.EASY_FIRST;
    }
    if (s.equals("hard_first")) {
      return DifficultyMaps.Order.HARD_FIRST;
    }
    throw new IllegalArgumentException("order 는 easy_first·hard_first 중 하나: " + s);
  }

  /** CRUD 매트릭스(처음 부를 때 계산 — 스냅샷이 읽기 전용이라 신뢰도 하한별로 한 번). */
  public static CrudMatrix crud(SnapshotContext ctx, QueryOptions o) {
    return ctx.crudMatrix(o);
  }

  /**
   * 시스템 분석(MRI) 결과서(D-063) — 웹 내려받기와 CLI 가 같은 입력으로 만든다. CRUD 는 후보(낮음)까지 넣는다.
   *
   * @param extra 표지에 더할 머리 정보(작성 기관 등). 시스템·스냅샷 뒤에 붙는다
   * @param limit 표 하나의 행 상한
   */
  public static MriReport mri(
      SnapshotContext ctx, Map<String, String> extra, String title, int limit) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", ctx.ref().systemId());
    meta.put("스냅샷", ctx.ref().snapshotId());
    if (ctx.sourceRoot() != null) {
      meta.put("원문 루트", ctx.sourceRoot().toString());
    }
    meta.putAll(extra);
    return MriReports.build(mriInput(ctx, meta), title, limit);
  }

  /**
   * 분량(D-100)을 정해서: {@code detail} = auto(null·빈 값)·summary·standard·full. {@code sheets} 면 xlsx·md
   * 용(summary 도 standard 로 — 전체 표가 목적).
   */
  public static MriReport mri(
      SnapshotContext ctx,
      Map<String, String> extra,
      String title,
      int limit,
      String detail,
      boolean sheets) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", ctx.ref().systemId());
    meta.put("스냅샷", ctx.ref().snapshotId());
    if (ctx.sourceRoot() != null) {
      meta.put("원문 루트", ctx.sourceRoot().toString());
    }
    meta.putAll(extra);
    io.github.drsmin.sysmri.core.mri.MriInput in = mriInput(ctx, meta);
    io.github.drsmin.sysmri.core.mri.MriDetail d = MriReports.detail(in, detail);
    return MriReports.build(in, title, limit, sheets ? d.forSheets() : d);
  }

  /** 지난 분석 대비(D-074) — 웹 요약 화면. 지난 분석을 붙이지 않았으면 null. */
  public static io.github.drsmin.sysmri.core.mri.MriDiff mriDiff(SnapshotContext ctx) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", ctx.ref().systemId());
    meta.put("스냅샷", ctx.ref().snapshotId());
    return MriReports.diff(mriInput(ctx, meta));
  }

  /**
   * 지난 분석 대비(D-074·D-075)를 답 모양으로 — 웹 {@code /api/mri-diff} 와 MCP {@code mri_diff} 가 같은 답을 낸다.
   *
   * @param area 이 분야만(비면 전부)
   * @param limit 항목 변화 행 상한
   */
  public static Map<String, Object> mriDiffAnswer(SnapshotContext ctx, String area, int limit) {
    io.github.drsmin.sysmri.core.mri.MriDiff d = mriDiff(ctx);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("available", d != null);
    if (d == null) {
      body.put("hint", "지난 분석이 붙지 않았다 — 띄울 때 --prev <지난 스냅샷.db | 지난 원문 폴더 | 지난 결과서 요지 파일> 를 준다");
      return body;
    }
    if (area != null
        && !area.isBlank()
        && !io.github.drsmin.sysmri.core.mri.MriDiff.AREAS.contains(area)) {
      throw new IllegalArgumentException(
          "area 는 " + io.github.drsmin.sysmri.core.mri.MriDiff.AREAS + " 중 하나: " + area);
    }
    body.put("previous", d.previous());
    body.put("current", d.current());
    body.put("method", d.fromDigest() ? "digest" : "recomputed");
    if (!d.ruleGaps().isEmpty()) {
      body.put(
          "ruleGaps",
          d.ruleGaps().stream()
              .map(g -> Map.of("rule", g.get(0), "previous", g.get(1), "current", g.get(2)))
              .toList());
      body.put("ruleAffectedAreas", d.ruleAffectedAreas());
    }
    body.put(
        "metrics",
        d.metrics().stream()
            .map(
                m ->
                    Map.of(
                        "label", m.label(),
                        "before", m.before(),
                        "after", m.after(),
                        "delta", m.delta()))
            .toList());
    java.util.List<Map<String, Object>> areas = new java.util.ArrayList<>();
    for (String a : io.github.drsmin.sysmri.core.mri.MriDiff.AREAS) {
      if (!d.in(a).isEmpty()) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("area", a);
        m.put("added", d.count(a, io.github.drsmin.sysmri.core.mri.MriDiff.Kind.ADDED));
        m.put("removed", d.count(a, io.github.drsmin.sysmri.core.mri.MriDiff.Kind.REMOVED));
        m.put("changed", d.count(a, io.github.drsmin.sysmri.core.mri.MriDiff.Kind.CHANGED));
        areas.add(m);
      }
    }
    body.put("areas", areas);
    var changes =
        d.changes().stream()
            .filter(c -> area == null || area.isBlank() || c.area().equals(area))
            .toList();
    body.put(
        "changes",
        changes.stream()
            .limit(Math.max(0, limit))
            .map(
                c ->
                    Map.of(
                        "area", c.area(),
                        "kind", c.kind().label(),
                        "item", c.item(),
                        "before", c.before(),
                        "after", c.after()))
            .toList());
    body.put("total", changes.size());
    body.put("truncated", changes.size() > limit);
    return body;
  }

  /** 이 스냅샷의 결과서 요지(D-075) 텍스트 — 웹 내려받기. */
  public static String mriDigest(SnapshotContext ctx, Map<String, String> extra) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", ctx.ref().systemId());
    meta.put("스냅샷", ctx.ref().snapshotId());
    meta.putAll(extra);
    return io.github.drsmin.sysmri.core.mri.MriDigest.of(plain(ctx, meta)).write();
  }

  /** 여러 회차 추이(D-077) — 웹 요약·MCP. 추이 회차를 붙이지 않았으면 null. */
  public static io.github.drsmin.sysmri.core.mri.MriTrend mriTrend(SnapshotContext ctx) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", ctx.ref().systemId());
    meta.put("스냅샷", ctx.ref().snapshotId());
    meta.put("작성일", java.time.LocalDate.now().toString());
    return MriReports.trend(mriInput(ctx, meta));
  }

  /**
   * 여러 회차 추이(D-077)를 답 모양으로 — 웹 {@code /api/mri-trend} 와 MCP {@code mri_trend} 가 같은 답을 낸다.
   *
   * @param series 이 지표만(비면 전부)
   */
  public static Map<String, Object> mriTrendAnswer(SnapshotContext ctx, String series) {
    return mriTrendAnswer(ctx, series, null, TREND_TX_LIMIT);
  }

  /** 거래 난이도 추이(D-079) 행 기본 상한(웹·MCP). */
  public static final int TREND_TX_LIMIT = 30;

  /**
   * @param series 이 지표만(비면 전부)
   * @param transaction 이 거래만(이름 또는 화면 열쇠, 비면 전부 — 마지막 회차 점수 높은 순으로 {@code limit} 개)
   * @param limit 거래 행 상한
   */
  public static Map<String, Object> mriTrendAnswer(
      SnapshotContext ctx, String series, String transaction, int limit) {
    io.github.drsmin.sysmri.core.mri.MriTrend t = mriTrend(ctx);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("available", t != null);
    if (t == null) {
      body.put(
          "hint", "추이 회차가 붙지 않았다 — 띄울 때 --trend <지난 결과서 요지 파일들(쉼표) | 요지 폴더> 를 준다(이번 포함 3회차 이상)");
      return body;
    }
    if (series != null && !series.isBlank() && t.series(series) == null) {
      throw new IllegalArgumentException(
          "series 는 "
              + t.series().stream()
                  .map(io.github.drsmin.sysmri.core.mri.MriTrend.Series::name)
                  .toList()
              + " 중 하나: "
              + series);
    }
    java.util.List<String> cols = t.columns();
    java.util.List<Map<String, Object>> rounds = new java.util.ArrayList<>();
    for (int i = 0; i < t.rounds().size(); i++) {
      var r = t.rounds().get(i);
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("round", i + 1);
      m.put("column", cols.get(i));
      m.put("label", r.label());
      m.put("date", r.date());
      m.put("target", r.target());
      m.put("current", r.current());
      if (i > 0) {
        var st = t.steps().get(i - 1);
        m.put("added", st.added());
        m.put("removed", st.removed());
        m.put("changed", st.changed());
        m.put("changedAreas", st.areas());
        if (!st.ruleGaps().isEmpty()) {
          m.put(
              "ruleGaps",
              st.ruleGaps().stream()
                  .map(g -> Map.of("rule", g.get(0), "previous", g.get(1), "current", g.get(2)))
                  .toList());
          m.put("ruleAffectedAreas", st.ruleAreas());
        }
      }
      rounds.add(m);
    }
    body.put("rounds", rounds);
    body.put("ruleBreaks", t.hasRuleBreaks());
    body.put(
        "series",
        t.series().stream()
            .filter(s -> series == null || series.isBlank() || s.name().equals(series))
            .map(
                s -> {
                  Map<String, Object> m = new LinkedHashMap<>();
                  m.put("name", s.name());
                  m.put("unit", s.unit());
                  java.util.List<String> values = new java.util.ArrayList<>();
                  for (int i = 0; i < t.rounds().size(); i++) {
                    values.add(s.text(i));
                  }
                  m.put("values", values);
                  m.put("delta", s.delta());
                  return m;
                })
            .toList());
    trendTransactions(body, t, transaction, limit);
    return body;
  }

  /** 거래 난이도 추이(D-079): 거래마다 회차별 점수·등급·처음 대비. */
  private static void trendTransactions(
      Map<String, Object> body,
      io.github.drsmin.sysmri.core.mri.MriTrend t,
      String transaction,
      int limit) {
    boolean one = transaction != null && !transaction.isBlank();
    var all =
        t.transactions().stream()
            .filter(x -> !one || x.name().equals(transaction) || x.key().equals(transaction))
            .toList();
    if (one && all.isEmpty()) {
      throw new IllegalArgumentException(
          "transaction 은 거래 이름이나 화면 열쇠여야 한다(예: "
              + t.transactions().stream()
                  .limit(3)
                  .map(io.github.drsmin.sysmri.core.mri.MriTrend.Transaction::name)
                  .toList()
              + "): "
              + transaction);
    }
    body.put("transactionsTotal", all.size());
    body.put(
        "transactions",
        all.stream()
            .limit(Math.max(1, limit))
            .map(
                x -> {
                  Map<String, Object> m = new LinkedHashMap<>();
                  m.put("key", x.key());
                  m.put("name", x.name());
                  java.util.List<String> values = new java.util.ArrayList<>();
                  for (int i = 0; i < t.rounds().size(); i++) {
                    values.add(x.series().text(i));
                  }
                  m.put("values", values);
                  m.put("grades", x.grades().stream().map(g -> g == null ? "-" : g).toList());
                  m.put("delta", x.series().delta());
                  m.put("gradeChange", x.gradeChange());
                  return m;
                })
            .toList());
  }

  /**
   * SQL 튜닝 포인트(D-102) — MCP {@code sql_tuning}·웹 {@code /api/sql-tuning} 의 같은 답.
   *
   * @see io.github.drsmin.sysmri.core.tuning.SqlTuningMaps#answer
   */
  public static Map<String, Object> sqlTuningAnswer(
      SnapshotContext ctx, String rule, String level, String certainty, String text, int limit) {
    return io.github.drsmin.sysmri.core.tuning.SqlTuningMaps.answer(
        ctx.sqlTuning(), rule, level, certainty, text, limit);
  }

  /** 코드 보안 점검(D-119) — 스냅샷 그래프와 결과서 기준({@code sast.*})으로. */
  public static io.github.drsmin.sysmri.core.security.Sast sast(SnapshotContext ctx) {
    return io.github.drsmin.sysmri.core.security.Sast.of(ctx.graph(), ctx.mriCriteria().sast());
  }

  /**
   * 코드 보안 점검(D-119) — MCP {@code code_security}·웹 {@code /api/sast} 의 같은 답.
   *
   * @see io.github.drsmin.sysmri.core.security.SastMaps#answer
   */
  public static Map<String, Object> sastAnswer(
      SnapshotContext ctx, String rule, String level, String certainty, String text, int limit) {
    return sastAnswer(
        ctx,
        new io.github.drsmin.sysmri.core.security.SastMaps.Filter(
            rule, level, certainty, text, null),
        limit);
  }

  /** 코드 보안 점검 — 도구 거르기까지(D-144: sys-mri·SpotBugs·overlap·external). */
  public static Map<String, Object> sastAnswer(
      SnapshotContext ctx,
      io.github.drsmin.sysmri.core.security.SastMaps.Filter filter,
      int limit) {
    return io.github.drsmin.sysmri.core.security.SastMaps.answer(sast(ctx), filter, limit);
  }

  /** 개인정보 흐름 점검(D-120) — 스냅샷 그래프와 결과서 기준({@code privacy.*})으로. */
  public static io.github.drsmin.sysmri.core.privacy.Privacy privacy(SnapshotContext ctx) {
    return io.github.drsmin.sysmri.core.privacy.Privacy.of(
        ctx.graph(), ctx.mriCriteria().privacy());
  }

  /** 개인정보 흐름(D-120) — MCP {@code privacy_flow}·웹 {@code /api/privacy} 의 같은 답. */
  public static Map<String, Object> privacyAnswer(
      SnapshotContext ctx,
      io.github.drsmin.sysmri.core.privacy.PrivacyMaps.Filter filter,
      int limit) {
    return io.github.drsmin.sysmri.core.privacy.PrivacyMaps.answer(privacy(ctx), filter, limit);
  }

  /** 배치·스케줄 분석(D-121) — 스냅샷 그래프와 결과서 기준({@code batch.*})으로(실행 이력은 CLI {@code --batch-history}). */
  public static io.github.drsmin.sysmri.core.batch.Batch batch(SnapshotContext ctx) {
    return io.github.drsmin.sysmri.core.batch.Batch.of(ctx.graph(), ctx.mriCriteria().batch());
  }

  /** 배치·스케줄(D-121) — MCP {@code batch_schedule}·웹 {@code /api/batch} 의 같은 답. */
  public static Map<String, Object> batchAnswer(
      SnapshotContext ctx, io.github.drsmin.sysmri.core.batch.BatchMaps.Filter filter, int limit) {
    return io.github.drsmin.sysmri.core.batch.BatchMaps.answer(batch(ctx), filter, limit);
  }

  /** 인프라·설정 분석(D-122) — 스냅샷 그래프와 결과서 기준({@code infra.*})으로. */
  public static io.github.drsmin.sysmri.core.infra.Infra infra(SnapshotContext ctx) {
    return io.github.drsmin.sysmri.core.infra.Infra.of(
        ctx.graph(), io.github.drsmin.sysmri.core.infra.InfraConfig.of(ctx.mriCriteria()));
  }

  /** 인프라·설정(D-122) — MCP {@code infra_config}·웹 {@code /api/infra} 의 같은 답. */
  public static Map<String, Object> infraAnswer(
      SnapshotContext ctx, io.github.drsmin.sysmri.core.infra.InfraMaps.Filter filter, int limit) {
    return io.github.drsmin.sysmri.core.infra.InfraMaps.answer(infra(ctx), filter, limit);
  }

  /** 코드 품질·테스트(D-123) — 스냅샷 그래프와 결과서 기준({@code quality.*})으로(커버리지는 CLI {@code --coverage}). */
  public static io.github.drsmin.sysmri.core.quality.Quality quality(SnapshotContext ctx) {
    return io.github.drsmin.sysmri.core.quality.Quality.of(
        ctx.graph(),
        io.github.drsmin.sysmri.core.quality.QualityConfig.of(ctx.mriCriteria()),
        ctx.coverage());
  }

  /** 코드 품질·테스트(D-123) — MCP {@code code_quality}·웹 {@code /api/quality} 의 같은 답. */
  public static Map<String, Object> qualityAnswer(
      SnapshotContext ctx,
      io.github.drsmin.sysmri.core.quality.QualityMaps.Filter filter,
      int limit) {
    return io.github.drsmin.sysmri.core.quality.QualityMaps.answer(quality(ctx), filter, limit);
  }

  /** 담당자·지식 분포(D-127) — 띄울 때 붙인 형상 이력으로(없으면 빈 결과). */
  public static io.github.drsmin.sysmri.core.contrib.Contrib contrib(SnapshotContext ctx) {
    return contrib(ctx, null, null);
  }

  /**
   * 사람별 기여 요약 기간·그 자리 별칭(D-138)을 얹어 — 띄울 때 모은 이력은 그대로 두고 요청마다 다시 센다(git 을 다시 부르지 않는다).
   *
   * @param period null 이면 띄울 때 준 기간(--period)
   * @param aliases null·빈 값이면 띄울 때 별칭 표만
   */
  public static io.github.drsmin.sysmri.core.contrib.Contrib contrib(
      SnapshotContext ctx,
      io.github.drsmin.sysmri.core.contrib.ContribPeriod period,
      io.github.drsmin.sysmri.core.contrib.ContribAuthors aliases) {
    io.github.drsmin.sysmri.core.contrib.ContribInput in = ctx.contrib().withAliases(aliases);
    if (period != null) {
      in = in.withPeriod(period);
    }
    return io.github.drsmin.sysmri.core.mri.MriContrib.of(
        plain(ctx, new LinkedHashMap<>()).withContrib(in));
  }

  /** 담당자·지식 분포(D-127) — MCP {@code code_ownership}·웹 {@code /api/contrib} 의 같은 답. */
  public static Map<String, Object> contribAnswer(
      SnapshotContext ctx,
      io.github.drsmin.sysmri.core.contrib.ContribMaps.Filter filter,
      int limit) {
    return contribAnswer(ctx, filter, limit, null, null);
  }

  /** 기간·별칭을 얹은 답(D-138). */
  public static Map<String, Object> contribAnswer(
      SnapshotContext ctx,
      io.github.drsmin.sysmri.core.contrib.ContribMaps.Filter filter,
      int limit,
      io.github.drsmin.sysmri.core.contrib.ContribPeriod period,
      io.github.drsmin.sysmri.core.contrib.ContribAuthors aliases) {
    return io.github.drsmin.sysmri.core.contrib.ContribMaps.answer(
        contrib(ctx, period, aliases), filter, limit);
  }

  /** 시스템 규모(D-128) — 스냅샷 그래프와 결과서 기준({@code size.*})으로. */
  public static io.github.drsmin.sysmri.core.size.Size size(SnapshotContext ctx) {
    return io.github.drsmin.sysmri.core.size.Size.of(
        ctx.graph(), io.github.drsmin.sysmri.core.size.SizeConfig.of(ctx.mriCriteria()));
  }

  /** 시스템 규모(D-128) — MCP {@code system_size}·웹 {@code /api/size} 의 같은 답. */
  public static Map<String, Object> sizeAnswer(
      SnapshotContext ctx, io.github.drsmin.sysmri.core.size.SizeMaps.Filter filter, int limit) {
    return io.github.drsmin.sysmri.core.size.SizeMaps.answer(size(ctx), filter, limit);
  }

  private static MriInput mriInput(SnapshotContext ctx, Map<String, String> meta) {
    MriInput in =
        plain(ctx, meta)
            .withTrend(ctx.mriTrend())
            .withAgentTraces(ctx.agentTraces())
            .withCoverage(ctx.coverage())
            .withContrib(ctx.contrib());
    if (ctx.sqlTuningInReport()) {
      in = in.withSqlTuning(ctx.sqlTuning());
    }
    if (ctx.previousDigest() != null) {
      return in.withPreviousDigest(ctx.previousDigest());
    }
    SnapshotContext p = ctx.previous();
    if (p == null) {
      return in;
    }
    MriInput prev = plain(p, ctx.previousMeta());
    if (ctx.sqlTuningInReport()) {
      // 지난 분석도 같은 규칙·DDL 로(실측은 이번 것만 — 지난 그래프에 맞출 근거가 없다)
      prev =
          prev.withSqlTuning(
              io.github.drsmin.sysmri.core.tuning.SqlTuning.of(
                  p.graph(),
                  prev.crud(),
                  io.github.drsmin.sysmri.core.tuning.SqlStats.none(),
                  ctx.sqlSchema(),
                  ctx.mriCriteria().sqlTuning()));
    }
    return in.withPrevious(prev);
  }

  /**
   * 코드 에이전트 작업 지시서(D-125) — MCP {@code fix_plan}. 결과서와 같은 입력(기준·실측·SQL 튜닝)으로, 원문 루트를 알면 찾을 줄도 싣는다.
   *
   * @param area 분야 목록(쉼표, 비면 전부)
   * @param level 이 중요도 이상(비면 전부)
   */
  public static Map<String, Object> fixPlanAnswer(
      SnapshotContext ctx, String area, String level, int limit) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", ctx.ref().systemId());
    meta.put("스냅샷", ctx.ref().snapshotId());
    meta.put(
        "src",
        ctx.sourceRoot() != null
            ? "--src " + ctx.sourceRoot()
            : "--db <스냅샷 저장소> --snapshot " + ctx.ref().snapshotId());
    MriInput in = plain(ctx, meta).withAgentTraces(ctx.agentTraces()).withCoverage(ctx.coverage());
    if (ctx.sqlTuningInReport()) {
      in = in.withSqlTuning(ctx.sqlTuning());
    }
    io.github.drsmin.sysmri.core.fix.FixPlan p =
        io.github.drsmin.sysmri.core.fix.FixPlan.of(in, meta)
            .filter(io.github.drsmin.sysmri.core.fix.FixArea.parse(area), level);
    return io.github.drsmin.sysmri.core.fix.FixJson.answer(
        p,
        ctx.sourceRoot() == null
            ? io.github.drsmin.sysmri.core.fix.FixSource.none()
            : io.github.drsmin.sysmri.core.fix.FixSource.of(ctx.sourceRoot()),
        limit);
  }

  private static MriInput plain(SnapshotContext ctx, Map<String, String> meta) {
    return new MriInput(
            ctx.graph(),
            ctx.classification(),
            ctx.techStack(),
            ctx.difficulty(),
            ctx.crudMatrix(MriReports.CRUD_OPTIONS),
            meta)
        .withCriteria(ctx.mriCriteria());
  }
}
