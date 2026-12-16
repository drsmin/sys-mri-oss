package io.github.drsmin.sysmri.core.mri;

import static io.github.drsmin.sysmri.core.text.Tr.f;
import static io.github.drsmin.sysmri.core.text.Tr.t;

import io.github.drsmin.sysmri.core.batch.Batch;
import io.github.drsmin.sysmri.core.batch.BatchFinding;
import io.github.drsmin.sysmri.core.batch.BatchMaps;
import io.github.drsmin.sysmri.core.batch.BatchRule;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 결과서 "배치·스케줄" 장과 종합 소견 한 줄(D-121). 배치 작업(스케줄 사실·배치 진입점)이 하나라도 있을 때만 싣는다. */
final class MriBatchChapter {

  static final String TITLE = "배치·스케줄";

  static final String FINDING = "batch";

  private MriBatchChapter() {}

  /** 결과서에 실을 분석 결과(작업이 없으면 null). */
  static Batch of(MriInput in) {
    Batch b = Batch.of(in.graph(), in.criteria().batch(), in.batchHistory());
    return b.empty() ? null : b;
  }

  static Finding finding(Batch b, MriCriteria k) {
    if (b == null || b.findings().isEmpty()) {
      return null;
    }
    long high = b.byLevel().getOrDefault("높음", 0L);
    Map<String, String> v = new LinkedHashMap<>();
    v.put("jobs", String.valueOf(b.jobs().size()));
    v.put("scheduled", String.valueOf(b.scheduled()));
    v.put("count", String.valueOf(b.findings().size()));
    v.put("high", String.valueOf(high));
    v.put("links", String.valueOf(b.links().size()));
    v.put("rules", topRules(b, 3));
    return k.finding(FINDING, high > 0 ? "high" : null, v);
  }

  static String topRules(Batch b, int max) {
    Map<BatchRule, Long> n = b.byRule();
    String out =
        n.entrySet().stream()
            .sorted(
                Map.Entry.<BatchRule, Long>comparingByValue()
                    .reversed()
                    .thenComparing(Map.Entry.comparingByKey()))
            .limit(max)
            .map(e -> e.getKey().title() + " " + e.getValue())
            .collect(Collectors.joining(", "));
    return n.size() > max ? f("{0} 외 {1}종", out, n.size() - max) : out;
  }

  static Chapter chapter(Batch b, int limit, MriCriteria k, int top) {
    if (b == null) {
      return null;
    }
    List<Block> blocks = new ArrayList<>();
    intro(blocks, b, k);
    blocks.add(cards(b));
    blocks.add(new Heading("실행 시각표"));
    blocks.add(
        MriChapters.table(
            "배치 실행 시각표",
            f(
                "0시 ··· 23시 = 그 시(時)에 시작하는 때가 있으면 ■. 붐비는 시간: {0}. 시각 모름 = 원문에 스케줄이 없어 운영 스케줄러에 등록된 것으로 본다.",
                b.scheduled() == 0 ? t("없음") : BatchMaps.busyHours(b, 6)),
            BatchMaps.JOB_HEADER,
            BatchMaps.jobRows(b, 3),
            limit,
            -1));
    if (!b.links().isEmpty()) {
      blocks.add(new Heading("작업 사이 선후 관계"));
      blocks.add(
          MriChapters.table(
              "배치 선후 관계",
              "앞 작업이 쓴 테이블을 뒤 작업이 읽는 쌍. 명시 = 스케줄러 조건·같은 잡 · 시각 = 시작 시각 차이뿐 · 겹침 = 앞 작업이 끝나기 전에 시작 · 역순 = 읽는 쪽이 먼저 돈다.",
              BatchMaps.LINK_HEADER,
              BatchMaps.linkRows(b),
              limit,
              -1));
    }
    if (!b.tables().isEmpty()) {
      blocks.add(new Heading("배치가 닿는 테이블과 온라인"));
      blocks.add(
          MriChapters.table(
              "배치 테이블",
              f("온라인 = 같은 테이블을 쓰거나 읽는 {0}·API·거래 수(배치 진입점 제외).", t(k.voice().term("screen"))),
              BatchMaps.TABLE_HEADER,
              BatchMaps.tableRows(b),
              limit,
              -1));
    }
    if (b.findings().isEmpty()) {
      MriChapters.text(blocks, k.text("batch.none"));
    } else {
      blocks.add(new Heading("규칙별 소견"));
      blocks.add(
          MriChapters.table(
              "배치 규칙별 소견",
              "중요도는 결과서 기준 파일 batch.<규칙>.level(.<갈래>) 로 바꾼다.",
              List.of("규칙", "중요도", "건수", "확인 수준", "왜 문제인가", "권고"),
              ruleRows(b),
              Integer.MAX_VALUE,
              2));
      blocks.add(new Heading("배치·스케줄 소견"));
      String note = "근거는 실행 시각·원문 한 줄·실측 값. 작업 · 상대 = 두 작업 사이 소견.";
      List<List<String>> rows = BatchMaps.findingRows(b);
      if (top > 0) {
        blocks.addAll(MriChapters.brief("배치·스케줄 소견", note, BatchMaps.FINDING_HEADER, rows, top, 0));
      } else {
        blocks.add(MriChapters.table("배치·스케줄 소견", note, BatchMaps.FINDING_HEADER, rows, limit, 0));
      }
    }
    MriChapters.text(blocks, k.text("batch.limits"));
    return new Chapter(TITLE, blocks);
  }

  private static void intro(List<Block> blocks, Batch b, MriCriteria k) {
    Map<String, String> vars = new LinkedHashMap<>();
    vars.put("jobs", String.valueOf(b.jobs().size()));
    vars.put("scheduled", String.valueOf(b.scheduled()));
    vars.put("tables", String.valueOf(b.tables().size()));
    vars.put("links", String.valueOf(b.links().size()));
    vars.put("count", String.valueOf(b.findings().size()));
    vars.put("online", b.onlineHours());
    MriChapters.text(blocks, k.text("batch.intro", vars));
    MriChapters.text(blocks, k.text("batch.certainty"));
    if (b.historyRuns() > 0 || !b.historyUnmatched().isEmpty()) {
      MriChapters.text(
          blocks,
          k.text(
              "batch.history",
              Map.of(
                  "runs",
                  String.valueOf(b.historyRuns()),
                  "unmatched",
                  b.historyUnmatched().isEmpty()
                      ? "없음"
                      : String.join(", ", b.historyUnmatched().stream().limit(10).toList()))));
    }
  }

  private static Cards cards(Batch b) {
    Map<String, Long> lv = b.byLevel();
    Map<Certainty, Long> cs = b.byCertainty();
    long implicit = b.links().stream().filter(l -> !l.kind().equals("명시")).count();
    long online =
        b.tables().stream()
            .filter(t -> !t.writers().isEmpty() && t.onlineWriters() + t.onlineReaders() > 0)
            .count();
    return new Cards(
        List.of(
            new Metric("배치 작업", f("{0}개", b.jobs().size()), f("시각 앎 {0}개", b.scheduled()), "base"),
            new Metric(
                "선후 관계",
                f("{0}쌍", b.links().size()),
                f("시각에만 기댐 {0}쌍", implicit),
                implicit > 0 ? "mid" : "low"),
            new Metric(
                "온라인과 같이 쓰는 테이블", f("{0}개", online), "배치가 쓰고 온라인도 닿음", online > 0 ? "mid" : "low"),
            new Metric(
                "소견",
                f("{0}건", b.findings().size()),
                f("높음 {0}건", lv.get("높음")),
                lv.get("높음") > 0 ? "high" : "base"),
            new Metric(
                Certainty.MEASURED.label(), f("{0}건", cs.get(Certainty.MEASURED)), "실행 이력", "base"),
            new Metric(
                Certainty.INFERRED.label(),
                f("{0}건", cs.get(Certainty.INFERRED)),
                "대조 필요",
                "base")));
  }

  private static List<List<String>> ruleRows(Batch b) {
    Map<String, List<BatchFinding>> g = new LinkedHashMap<>();
    b.findings()
        .forEach(
            f -> g.computeIfAbsent(f.rule().id() + "|" + f.level(), x -> new ArrayList<>()).add(f));
    List<List<String>> rows = new ArrayList<>();
    g.values().stream()
        .sorted(
            (a, c) -> {
              int r = Integer.compare(Batch.rank(a.get(0).level()), Batch.rank(c.get(0).level()));
              return r != 0 ? r : Integer.compare(c.size(), a.size());
            })
        .forEach(
            fs -> {
              BatchRule r = fs.get(0).rule();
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
