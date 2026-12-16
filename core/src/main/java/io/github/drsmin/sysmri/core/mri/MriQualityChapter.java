package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.quality.Quality;
import io.github.drsmin.sysmri.core.quality.QualityConfig;
import io.github.drsmin.sysmri.core.quality.QualityFinding;
import io.github.drsmin.sysmri.core.quality.QualityMaps;
import io.github.drsmin.sysmri.core.quality.QualityRule;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 결과서 "코드 품질·테스트" 장과 종합 소견 한 줄(D-123). 품질 사실이 있을 때만 싣는다. */
final class MriQualityChapter {

  static final String TITLE = "코드 품질·테스트";

  static final String FINDING = "quality";

  private static final int COMPLEX_ROWS = 15;

  private MriQualityChapter() {}

  /** 결과서에 실을 분석 결과(사실이 없으면 null). */
  static Quality of(MriInput in) {
    Quality q = Quality.of(in.graph(), QualityConfig.of(in.criteria()), in.coverage());
    return q.empty() ? null : q;
  }

  static Finding finding(Quality q, MriCriteria k) {
    if (q == null || q.findings().isEmpty()) {
      return null;
    }
    long high = q.byLevel().getOrDefault("높음", 0L);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("transactions", String.valueOf(q.transactions().size()));
    v.put("tested", String.valueOf(q.testedTransactions()));
    v.put("untested", String.valueOf(q.transactions().size() - q.testedTransactions()));
    v.put("count", String.valueOf(q.findings().size()));
    v.put("high", String.valueOf(high));
    v.put("rules", topRules(q, 3));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  static String topRules(Quality q, int max) {
    Map<QualityRule, Long> n = q.byRule();
    String out =
        n.entrySet().stream()
            .sorted(
                Map.Entry.<QualityRule, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .limit(max)
            .map(e -> e.getKey().title() + " " + e.getValue())
            .collect(Collectors.joining(", "));
    return n.size() > max ? f("{0} 외 {1}종", out, n.size() - max) : out;
  }

  static Chapter chapter(Quality q, int limit, MriCriteria k, int top) {
    if (q == null) {
      return null;
    }
    List<Block> blocks = new ArrayList<>();
    Map<String, String> vars = new LinkedHashMap<>();
    vars.put("files", String.valueOf(q.summary().files()));
    vars.put("tests", String.valueOf(q.summary().testFiles()));
    vars.put("loc", String.valueOf(q.summary().loc()));
    vars.put("functions", String.valueOf(q.summary().functions()));
    vars.put("transactions", String.valueOf(q.transactions().size()));
    vars.put("count", String.valueOf(q.findings().size()));
    MriChapters.text(blocks, k.text("quality.intro", vars));
    MriChapters.text(blocks, k.text("quality.certainty"));
    blocks.add(cards(q));
    table(
        blocks,
        "거래별 시험",
        "거래 처리 메서드(진입점이 부르는 것)에 시험이 닿는가. 근거 = 호출·AS-IS 회귀 테스트·URL·이름·간접·커버리지.",
        QualityMaps.TX_HEADER,
        QualityMaps.txRows(q),
        limit);
    table(
        blocks,
        "모듈 시험 양",
        "빈 줄·주석을 뺀 코드 줄. Maven·Gradle 모듈이 아니면 (전체).",
        QualityMaps.MODULE_HEADER,
        QualityMaps.moduleRows(q),
        limit);
    table(
        blocks,
        "복잡한 메서드",
        "순환 복잡도 상위. 시험 = 시험 호출 그래프가 닿는가.",
        QualityMaps.METHOD_HEADER,
        QualityMaps.methodRows(q, COMPLEX_ROWS),
        limit);
    table(
        blocks,
        "중복 코드",
        "같은 코드 덩어리. 의미 줄 = 주석·공백·괄호만 있는 줄을 뺀 줄.",
        QualityMaps.DUP_HEADER,
        QualityMaps.dupRows(q),
        limit);
    findings(blocks, q, k, limit, top);
    MriChapters.text(blocks, k.text("quality.limits"));
    return new Chapter(TITLE, blocks);
  }

  private static void findings(List<Block> blocks, Quality q, MriCriteria k, int limit, int top) {
    if (q.findings().isEmpty()) {
      MriChapters.text(blocks, k.text("quality.none"));
      return;
    }
    blocks.add(new Heading("규칙별 소견"));
    blocks.add(
        MriChapters.table(
            "코드 품질 규칙별 소견",
            "중요도는 결과서 기준 파일 quality.<규칙>.level(.<갈래>) 로 바꾼다.",
            List.of("규칙", "중요도", "건수", "확인 수준", "왜 문제인가", "권고"),
            ruleRows(q),
            Integer.MAX_VALUE,
            2));
    blocks.add(new Heading("코드 품질 소견"));
    String note = "대상 = 클래스·메서드·거래(← 진입점)·모듈·중복 덩어리.";
    List<List<String>> rows = QualityMaps.findingRows(q);
    if (top > 0) {
      blocks.addAll(MriChapters.brief("코드 품질 소견", note, QualityMaps.FINDING_HEADER, rows, top, 0));
    } else {
      blocks.add(MriChapters.table("코드 품질 소견", note, QualityMaps.FINDING_HEADER, rows, limit, 0));
    }
  }

  private static void table(
      List<Block> blocks,
      String title,
      String note,
      List<String> header,
      List<List<String>> rows,
      int limit) {
    if (rows.isEmpty()) {
      return;
    }
    blocks.add(new Heading(title));
    blocks.add(MriChapters.table(title, note, header, rows, limit, -1));
  }

  private static Cards cards(Quality q) {
    Map<String, Long> lv = q.byLevel();
    Quality.Summary s = q.summary();
    List<Metric> ms = new ArrayList<>();
    ms.add(
        new Metric(
            "시험 닿은 거래",
            q.testedTransactions() + "/" + q.transactions().size(),
            f("시험 파일 {0}개", s.testFiles()),
            q.testedTransactions() < q.transactions().size() ? "high" : "base"));
    ms.add(
        new Metric(
            "평균 복잡도", String.valueOf(s.avgComplexity()), f("기준 넘음 {0}", s.complexOver()), "base"));
    ms.add(
        new Metric(
            "중복 코드",
            f("{0}곳", s.dupBlocks()),
            f("업무 코드의 {0}%", Math.round(s.dupRatio() * 1000) / 10.0),
            "base"));
    if (s.executable() >= 0) {
      ms.add(
          new Metric(
              "줄 커버리지(실측)",
              (s.executable() == 0 ? 0 : Math.round(s.covered() * 1000.0 / s.executable()) / 10.0)
                  + "%",
              f("{0}/{1}줄", s.covered(), s.executable()),
              "base"));
    }
    ms.add(
        new Metric(
            "소견",
            f("{0}건", q.findings().size()),
            f("높음 {0}건", lv.get("높음")),
            lv.get("높음") > 0 ? "high" : "base"));
    return new Cards(ms);
  }

  private static List<List<String>> ruleRows(Quality q) {
    Map<String, List<QualityFinding>> g = new LinkedHashMap<>();
    q.findings()
        .forEach(
            f -> g.computeIfAbsent(f.rule().id() + "|" + f.level(), x -> new ArrayList<>()).add(f));
    List<List<String>> rows = new ArrayList<>();
    g.values().stream()
        .sorted(
            (a, c) -> {
              int r =
                  Integer.compare(Quality.rank(a.get(0).level()), Quality.rank(c.get(0).level()));
              return r != 0 ? r : Integer.compare(c.size(), a.size());
            })
        .forEach(
            fs -> {
              QualityRule r = fs.get(0).rule();
              Map<Certainty, Long> by = new TreeMap<>();
              fs.forEach(f -> by.merge(f.certainty(), 1L, Long::sum));
              rows.add(
                  List.of(
                      r.title(),
                      fs.get(0).level(),
                      String.valueOf(fs.size()),
                      by.entrySet().stream()
                          .map(e -> t(e.getKey().label()) + " " + e.getValue())
                          .collect(Collectors.joining("·")),
                      r.why(),
                      r.advice()));
            });
    return rows;
  }
}
